package com.adone.app.feature.receipts.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.camera.Images
import com.adone.app.core.database.entity.Account
import com.adone.app.core.database.entity.FinCategory
import com.adone.app.core.database.entity.Receipt
import com.adone.app.core.database.entity.ReceiptItem
import com.adone.app.core.database.entity.newId
import com.adone.app.core.ocr.TextReader
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Money
import com.adone.app.feature.receipts.data.ReceiptsRepository
import com.adone.app.feature.receipts.domain.Confidence
import com.adone.app.feature.receipts.domain.ItemDraft
import com.adone.app.feature.receipts.domain.ItemFormErrors
import com.adone.app.feature.receipts.domain.ReceiptDraft
import com.adone.app.feature.receipts.domain.ReceiptForm
import com.adone.app.feature.receipts.domain.ReceiptFormErrors
import com.adone.app.feature.receipts.domain.ReceiptParser
import com.adone.app.core.util.userMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// ───────────────────────── list ─────────────────────────

data class ReceiptsUiState(
    val loading: Boolean = true,
    val receipts: List<Receipt> = emptyList(),
    /** Item names per receipt id, for search and the "n items" label. */
    val itemNames: Map<String, List<String>> = emptyMap(),
    val loggedIds: Set<String> = emptySet(),
)

class ReceiptsViewModel(private val repo: ReceiptsRepository) : ViewModel() {
    val state: StateFlow<ReceiptsUiState> =
        combine(repo.observeReceipts(), repo.observeAllItems(), repo.observeLoggedIds()) { receipts, items, logged ->
            ReceiptsUiState(false, receipts, items.groupBy({ it.receiptId }, { it.name }), logged)
        }.stateInVm(viewModelScope, ReceiptsUiState())

    fun delete(id: String) = viewModelScope.launch { repo.delete(id) }
}

// ───────────────────────── one saved receipt ─────────────────────────

data class ReceiptViewState(
    val loading: Boolean = true,
    val receipt: Receipt? = null,
    val items: List<ReceiptItem> = emptyList(),
    val photo: File? = null,
    val logged: Boolean = false,
)

class ReceiptViewViewModel(private val repo: ReceiptsRepository, receiptId: String) : ViewModel() {
    val state: StateFlow<ReceiptViewState> =
        combine(repo.observeReceipt(receiptId), repo.observeItems(receiptId), repo.observeLoggedIds()) { receipt, items, logged ->
            ReceiptViewState(false, receipt, items, receipt?.let { repo.photo(it) }, receiptId in logged)
        }.stateInVm(viewModelScope, ReceiptViewState())

    fun delete(id: String, onDone: () -> Unit) = viewModelScope.launch { repo.delete(id); onDone() }
}

// ───────────────────────── review / edit ─────────────────────────

enum class EditPhase { LOADING, READING, READY, SAVING, SAVED, NOT_FOUND }

data class ReceiptEditState(
    val phase: EditPhase = EditPhase.LOADING,
    val isNew: Boolean = true,
    val draft: ReceiptDraft = ReceiptDraft(),
    /** Fields the parser guessed or did not find; cleared for a field once the user edits it. */
    val flags: Map<String, Confidence> = emptyMap(),
    val errors: ReceiptFormErrors = ReceiptFormErrors(),
    val rawText: String = "",
    val photo: File? = null,
    /** Plain message about what the text recognition did, shown at the top of the review screen. */
    val notice: String = "",
    val accountId: String = "",
    val categoryId: String = "",
    val savedId: String? = null,
)

class ReceiptEditViewModel(private val repo: ReceiptsRepository, private val receiptId: String, tempName: String) : ViewModel() {
    private val _state = MutableStateFlow(ReceiptEditState())
    val state: StateFlow<ReceiptEditState> = _state.asStateFlow()

    val accounts: StateFlow<List<Account>> = repo.observeAccounts().stateInVm(viewModelScope, emptyList())
    val categories: StateFlow<List<FinCategory>> = repo.observeExpenseCategories().stateInVm(viewModelScope, emptyList())

    private var existing: Receipt? = null
    private var tempPhoto: File? = null

    init {
        viewModelScope.launch {
            try {
                when {
                    receiptId.isNotEmpty() -> loadExisting()
                    else -> {
                        val photo = repo.tempPhoto(tempName)
                        if (photo != null) readPhoto(photo) else _state.update {
                            it.copy(
                                phase = EditPhase.READY, draft = ReceiptDraft(date = Dates.today()),
                                notice = if (tempName.isNotEmpty()) "The photo is no longer available. You can still type the receipt in." else "",
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Whatever the photo or the recogniser did, the screen must leave "reading": fall back to an empty form
                // for a new receipt; an existing one that cannot be loaded is reported as not found rather than shown blank.
                _state.update {
                    if (receiptId.isNotEmpty()) it.copy(phase = EditPhase.NOT_FOUND)
                    else it.copy(phase = EditPhase.READY, draft = ReceiptDraft(date = Dates.today()), notice = e.userMessage("The photo could not be read. Type the receipt in by hand."))
                }
            }
        }
    }

    private suspend fun loadExisting() {
        val receipt = repo.get(receiptId)
        if (receipt == null) { _state.update { it.copy(phase = EditPhase.NOT_FOUND) }; return }
        existing = receipt
        val tx = repo.linkedTransaction(receipt)
        val draft = ReceiptDraft(
            merchant = receipt.merchant, address = receipt.address, phone = receipt.phone, gstin = receipt.gstin,
            receiptNumber = receipt.receiptNumber, date = receipt.date, minuteOfDay = receipt.minuteOfDay,
            subtotal = Money.editable(receipt.subtotalMinor), tax = Money.editable(receipt.taxMinor),
            discount = Money.editable(receipt.discountMinor), total = Money.editable(receipt.totalMinor),
            paymentMethod = receipt.paymentMethod, note = receipt.note,
            items = repo.itemsOf(receipt.id).map {
                ItemDraft(
                    it.id, it.name, ReceiptForm.quantityText(it.quantity), Money.editable(it.unitPriceMinor),
                    if (it.amountMinor == 0L) "0" else Money.editable(it.amountMinor),
                )
            },
        )
        _state.update {
            it.copy(
                phase = EditPhase.READY, isNew = false, draft = draft, rawText = receipt.rawText, photo = repo.photo(receipt),
                accountId = tx?.accountId.orEmpty(), categoryId = tx?.categoryId.orEmpty(),
            )
        }
    }

    /** On-device text recognition and parsing, off the main thread. Cancelled when the screen is left. */
    private suspend fun readPhoto(photo: File) {
        tempPhoto = photo
        _state.update { it.copy(phase = EditPhase.READING, photo = photo) }
        val today = Dates.today()
        val rows: List<String>? = withContext(Dispatchers.Default) {
            val bitmap = withContext(Dispatchers.IO) { runCatching { Images.loadUpright(photo, 2000) }.getOrNull() } ?: return@withContext null
            try { TextReader.rows(TextReader.read(bitmap)) } catch (e: CancellationException) { throw e } catch (e: Throwable) { emptyList() } finally { bitmap.recycle() }
        }
        val parsed = withContext(Dispatchers.Default) { ReceiptParser.parse(rows.orEmpty(), today) }
        val (draft, flags) = ReceiptForm.fromParsed(parsed, today) { newId() }
        val notice = when {
            rows == null -> "The photo could not be opened. Type the receipt in by hand."
            rows.isEmpty() -> "No text could be read from this photo. Type the receipt in by hand, or go back and take a sharper photo."
            else -> "This was read by on-device text recognition, which is not perfect. Compare every field with the paper before you save." +
                (if (parsed.gstin.value.isNotEmpty() && !parsed.gstinValid) " The GSTIN's check digit does not match, so a character was probably misread." else "") +
                (if (parsed.taxIncludedInPrices) " The item prices on this receipt appear to include the tax." else "")
        }
        _state.update { it.copy(phase = EditPhase.READY, draft = draft, flags = flags, rawText = rows.orEmpty().joinToString("\n"), notice = notice) }
    }

    /** Applies an edit to the draft and stops highlighting [field]. */
    fun edit(field: String? = null, change: ReceiptDraft.() -> ReceiptDraft) =
        _state.update { it.copy(draft = it.draft.change(), flags = if (field == null) it.flags else it.flags - field) }

    fun setAccount(id: String) = _state.update { it.copy(accountId = id, categoryId = if (id.isEmpty()) "" else it.categoryId) }
    fun setCategory(id: String) = _state.update { it.copy(categoryId = id) }

    fun validateItem(name: String, quantity: String, unitPrice: String, amount: String): ItemFormErrors =
        ReceiptForm.validateItem(name, quantity, unitPrice, amount)

    /** Adds ([key] null) or replaces an item. Returns the validation result; changes nothing when invalid. */
    fun saveItem(key: String?, name: String, quantity: String, unitPrice: String, amount: String): ItemFormErrors {
        val errors = validateItem(name, quantity, unitPrice, amount)
        if (!errors.ok) return errors
        val item = ItemDraft(key ?: newId(), name.trim(), quantity.trim(), unitPrice.trim(), amount.trim())
        edit { copy(items = if (key == null) items + item else items.map { if (it.key == key) item else it }) }
        return errors
    }

    fun removeItem(key: String) = edit { copy(items = items.filter { it.key != key }) }

    fun moveItem(key: String, delta: Int) = edit {
        val from = items.indexOfFirst { it.key == key }
        val to = from + delta
        if (from < 0 || to !in items.indices) this
        else copy(items = items.toMutableList().apply { add(to, removeAt(from)) })
    }

    /** Validates and saves. The screen leaves when [ReceiptEditState.phase] becomes SAVED. */
    fun save() {
        val s = _state.value
        if (s.phase != EditPhase.READY) return
        val errors = ReceiptForm.validate(s.draft, Dates.today())
        if (!errors.ok) { _state.update { it.copy(errors = errors) }; return }
        _state.update { it.copy(errors = errors, phase = EditPhase.SAVING) }
        viewModelScope.launch {
            try {
                val id = repo.save(existing, s.draft, s.rawText, tempPhoto, s.accountId.ifEmpty { null }, s.categoryId.ifEmpty { null })
                tempPhoto = null
                _state.update { it.copy(phase = EditPhase.SAVED, savedId = id) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Back to the form with everything the user typed, instead of a spinner that never ends.
                _state.update { it.copy(phase = EditPhase.READY, notice = e.userMessage("The receipt could not be saved. Please try again.")) }
            }
        }
    }

    override fun onCleared() {
        // A photo that was never saved with a receipt is not kept.
        tempPhoto?.let { file -> runCatching { file.delete() } }
    }
}
