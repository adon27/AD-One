package com.adone.app.feature.receipts.data

import com.adone.app.core.camera.Images
import com.adone.app.core.database.dao.AccountDao
import com.adone.app.core.database.dao.FinCategoryDao
import com.adone.app.core.database.dao.ReceiptDao
import com.adone.app.core.database.dao.ReceiptItemDao
import com.adone.app.core.database.dao.TransactionDao
import com.adone.app.core.database.entity.Account
import com.adone.app.core.database.entity.FinCategory
import com.adone.app.core.database.entity.Receipt
import com.adone.app.core.database.entity.ReceiptItem
import com.adone.app.core.database.entity.Transaction
import com.adone.app.core.database.entity.TxType
import com.adone.app.core.di.AppContainer
import com.adone.app.core.files.FileStore
import com.adone.app.core.ui.Routes
import com.adone.app.core.util.Money
import com.adone.app.feature.receipts.domain.ReceiptDraft
import com.adone.app.feature.receipts.domain.ReceiptForm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File

class ReceiptsRepository(
    private val receipts: ReceiptDao,
    private val items: ReceiptItemDao,
    private val transactions: TransactionDao,
    private val accounts: AccountDao,
    private val categories: FinCategoryDao,
    private val fileStore: FileStore,
) {
    constructor(c: AppContainer) : this(c.db.receiptDao(), c.db.receiptItemDao(), c.db.transactionDao(), c.db.accountDao(), c.db.finCategoryDao(), c.fileStore)

    fun observeReceipts(): Flow<List<Receipt>> = receipts.observeAll()
    fun observeAllItems(): Flow<List<ReceiptItem>> = items.observeAll()
    fun observeReceipt(id: String): Flow<Receipt?> = receipts.observe(id)
    fun observeItems(receiptId: String): Flow<List<ReceiptItem>> = items.observeForReceipt(receiptId)
    fun observeAccounts(): Flow<List<Account>> = accounts.observeAll().map { list -> list.filter { !it.archived } }
    fun observeExpenseCategories(): Flow<List<FinCategory>> = categories.observeAll().map { list -> list.filter { it.kind == TxType.EXPENSE } }

    /** Ids of receipts whose Finance transaction still exists. */
    fun observeLoggedIds(): Flow<Set<String>> =
        transactions.observeBySourceModule(SOURCE).map { list -> list.mapNotNull { it.sourceId }.toSet() }

    suspend fun get(id: String): Receipt? = receipts.get(id)
    suspend fun itemsOf(id: String): List<ReceiptItem> = items.getForReceipt(id)
    suspend fun linkedTransaction(receipt: Receipt): Transaction? =
        receipt.transactionId?.let { transactions.get(it) } ?: transactions.getBySource(SOURCE, receipt.id)

    fun tempDir(): File = fileStore.dir(FileStore.Area.TEMP)

    /** A captured or picked photo waiting in the temporary folder, or null when the name is not usable. */
    fun tempPhoto(name: String): File? =
        if (name.isBlank()) null else runCatching { fileStore.file(FileStore.Area.TEMP, name) }.getOrNull()?.takeIf { it.isFile }

    fun photo(receipt: Receipt): File? =
        if (receipt.imageFile.isBlank()) null else runCatching { fileStore.file(FileStore.Area.RECEIPTS, receipt.imageFile) }.getOrNull()?.takeIf { it.isFile }

    /** Moves a temporary photo into the private receipts folder (re-encoded upright, at most 2000 px). Returns its name or "". */
    private suspend fun keepPhoto(temp: File): String = withContext(Dispatchers.IO) {
        val target = fileStore.newFile(FileStore.Area.RECEIPTS, "jpg")
        try {
            val bitmap = Images.loadUpright(temp, 2000)
            if (bitmap != null) {
                try { Images.saveJpeg(bitmap, target, 88) } finally { bitmap.recycle() }
            } else {
                temp.copyTo(target, overwrite = true)
            }
            temp.delete()
            target.name
        } catch (e: kotlinx.coroutines.CancellationException) {
            target.delete()
            throw e
        } catch (e: Throwable) {
            // Throwable: a huge or crafted photo fails with OutOfMemoryError (P2SEC-05). The receipt is still saved, without a photo.
            target.delete()
            ""
        }
    }

    /**
     * Saves a validated draft as a receipt with its items. [tempPhoto] is moved into the receipts folder.
     * With [accountId] set, a Finance EXPENSE mirroring the total is created or updated; with null, a previously
     * logged one is removed. Returns the receipt id.
     */
    suspend fun save(existing: Receipt?, draft: ReceiptDraft, rawText: String, tempPhoto: File?, accountId: String?, categoryId: String?): String {
        val imageFile = if (tempPhoto != null) keepPhoto(tempPhoto) else existing?.imageFile.orEmpty()
        val totalMinor = Money.parse(draft.total) ?: 0L
        val merchant = draft.merchant.trim()
        var receipt = (existing ?: Receipt(merchant = merchant, date = draft.date ?: 0L)).copy(
            merchant = merchant, address = draft.address.trim(), phone = draft.phone.trim(), gstin = draft.gstin.trim().uppercase(),
            receiptNumber = draft.receiptNumber.trim(), date = draft.date ?: 0L, minuteOfDay = draft.minuteOfDay,
            subtotalMinor = Money.parse(draft.subtotal) ?: 0L, taxMinor = Money.parse(draft.tax) ?: 0L,
            discountMinor = Money.parse(draft.discount) ?: 0L, totalMinor = totalMinor,
            paymentMethod = draft.paymentMethod, note = draft.note.trim(), rawText = rawText, imageFile = imageFile,
        )

        // Finance
        val linked = linkedTransaction(receipt)
        val account = accountId?.let { accounts.get(it) }
        if (account == null) {
            linked?.let { transactions.softDelete(it.id) }
            receipt = receipt.copy(transactionId = null)
        } else {
            val category = categoryId?.takeIf { categories.get(it) != null }
            val note = "Receipt: $merchant".take(200)
            val tx = linked?.copy(accountId = account.id, amountMinor = totalMinor, categoryId = category, date = receipt.date, note = note)
                ?: Transaction(
                    accountId = account.id, type = TxType.EXPENSE, amountMinor = totalMinor, categoryId = category, note = note,
                    date = receipt.date, sourceModule = SOURCE, sourceId = receipt.id,
                )
            transactions.save(tx)
            receipt = receipt.copy(transactionId = tx.id)
        }
        receipts.save(receipt)

        // Items: keep the rows that are still there, tombstone the rest.
        val stored = items.getForReceipt(receipt.id).associateBy { it.id }
        val keptIds = HashSet<String>()
        draft.items.forEachIndexed { index, d ->
            val row = (stored[d.key] ?: ReceiptItem(id = d.key, receiptId = receipt.id, name = d.name.trim())).copy(
                receiptId = receipt.id, position = index, name = d.name.trim(),
                quantity = ReceiptForm.parseQuantity(d.quantity) ?: 1.0,
                unitPriceMinor = Money.parse(d.unitPrice) ?: 0L, amountMinor = Money.parse(d.amount) ?: 0L,
            )
            keptIds.add(row.id)
            items.save(row)
        }
        stored.keys.filter { it !in keptIds }.forEach { items.softDelete(it) }
        return receipt.id
    }

    /** Soft-deletes the receipt, its items and the linked Finance transaction, and deletes the photo file. */
    suspend fun delete(receiptId: String) {
        val receipt = receipts.get(receiptId) ?: return
        linkedTransaction(receipt)?.let { transactions.softDelete(it.id) }
        items.softDeleteByReceipt(receiptId, System.currentTimeMillis())
        receipts.softDelete(receiptId)
        if (receipt.imageFile.isNotBlank()) withContext(Dispatchers.IO) { fileStore.delete(FileStore.Area.RECEIPTS, receipt.imageFile) }
    }

    companion object {
        /** `sourceModule` of Finance transactions logged for receipts. */
        const val SOURCE = Routes.RECEIPTS
    }
}
