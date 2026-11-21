package com.adone.app.feature.upi.data

import com.adone.app.core.database.dao.AccountDao
import com.adone.app.core.database.dao.FinCategoryDao
import com.adone.app.core.database.dao.TransactionDao
import com.adone.app.core.database.dao.UpiPaymentDao
import com.adone.app.core.database.entity.Account
import com.adone.app.core.database.entity.FinCategory
import com.adone.app.core.database.entity.Transaction
import com.adone.app.core.database.entity.TxType
import com.adone.app.core.database.entity.UpiPayment
import com.adone.app.core.database.entity.UpiStatus
import com.adone.app.core.di.AppContainer
import com.adone.app.core.ui.Routes
import com.adone.app.core.util.Dates
import com.adone.app.feature.upi.domain.UpiLink
import com.adone.app.feature.upi.domain.UpiOutcome
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.security.SecureRandom

class UpiRepository(
    private val payments: UpiPaymentDao,
    private val transactions: TransactionDao,
    private val accounts: AccountDao,
    private val categories: FinCategoryDao,
) {
    constructor(c: AppContainer) : this(c.db.upiPaymentDao(), c.db.transactionDao(), c.db.accountDao(), c.db.finCategoryDao())

    private val random = SecureRandom()

    fun observePayments(): Flow<List<UpiPayment>> = payments.observeAll()

    /** Finance accounts that can be chosen for logging (archived ones are left out). */
    fun observeAccounts(): Flow<List<Account>> = accounts.observeAll().map { list -> list.filter { !it.archived } }

    fun observeExpenseCategories(): Flow<List<FinCategory>> = categories.observeAll().map { list -> list.filter { it.kind == TxType.EXPENSE } }

    /** Ids of payments whose Finance transaction still exists. */
    fun observeLoggedIds(): Flow<Set<String>> =
        transactions.observeBySourceModule(SOURCE).map { list -> list.mapNotNull { it.sourceId }.toSet() }

    suspend fun get(id: String): UpiPayment? = payments.get(id)

    /** Records the payment as handed over (INITIATED) with a fresh reference, before the UPI app is opened. */
    suspend fun createInitiated(
        payeeVpa: String, payeeName: String, amountMinor: Long, note: String, accountId: String?, categoryId: String?,
    ): UpiPayment {
        var ref = UpiLink.newTxnRef(System.currentTimeMillis(), random)
        while (payments.getByRef(ref) != null) ref = UpiLink.newTxnRef(System.currentTimeMillis(), random)
        val payment = UpiPayment(
            payeeVpa = payeeVpa, payeeName = payeeName, amountMinor = amountMinor, note = note, date = Dates.today(),
            status = UpiStatus.INITIATED, txnRef = ref, accountId = accountId, categoryId = categoryId,
        )
        payments.save(payment)
        return payment
    }

    /** Stores what the UPI app reported. A reported success is logged in Finance when an account was chosen. */
    suspend fun applyOutcome(paymentId: String, outcome: UpiOutcome): UpiPayment? {
        val payment = payments.get(paymentId) ?: return null
        val updated = payment.copy(status = outcome.status, upiTxnId = outcome.txnId.ifBlank { outcome.approvalRef }.take(100))
        payments.save(updated)
        return if (outcome.status == UpiStatus.SUCCESS) log(updated) else updated
    }

    /** The user says the payment went through. */
    suspend fun markPaid(paymentId: String): UpiPayment? {
        val payment = payments.get(paymentId) ?: return null
        val updated = payment.copy(status = UpiStatus.SUCCESS)
        payments.save(updated)
        return log(updated)
    }

    /** The user says the payment did not go through: any Finance transaction logged for it is removed. */
    suspend fun markNotPaid(paymentId: String): UpiPayment? {
        val payment = payments.get(paymentId) ?: return null
        removeTransaction(payment)
        val updated = payment.copy(status = UpiStatus.FAILED, transactionId = null)
        payments.save(updated)
        return updated
    }

    /** The user is not sure: keep it open so it can be settled later from the history. */
    suspend fun markUnconfirmed(paymentId: String) {
        val payment = payments.get(paymentId) ?: return
        if (payment.status == UpiStatus.INITIATED) payments.save(payment.copy(status = UpiStatus.UNCONFIRMED))
    }

    suspend fun delete(paymentId: String) {
        val payment = payments.get(paymentId) ?: return
        removeTransaction(payment)
        payments.softDelete(paymentId)
    }

    private suspend fun linked(payment: UpiPayment): Transaction? =
        payment.transactionId?.let { transactions.get(it) } ?: transactions.getBySource(SOURCE, payment.id)

    private suspend fun removeTransaction(payment: UpiPayment) {
        linked(payment)?.let { transactions.softDelete(it.id) }
    }

    /** Creates the Finance EXPENSE for a paid payment once; needs an account that still exists. */
    private suspend fun log(payment: UpiPayment): UpiPayment {
        val existing = linked(payment)
        if (existing != null) {
            if (payment.transactionId == existing.id) return payment
            return payment.copy(transactionId = existing.id).also { payments.save(it) }
        }
        val accountId = payment.accountId ?: return payment
        if (accounts.get(accountId) == null) return payment
        val categoryId = payment.categoryId?.takeIf { categories.get(it) != null }
        val who = payment.payeeName.ifBlank { payment.payeeVpa }
        val tx = Transaction(
            accountId = accountId, type = TxType.EXPENSE, amountMinor = payment.amountMinor, categoryId = categoryId,
            note = listOf("UPI to $who", payment.note).filter { it.isNotBlank() }.joinToString(" · ").take(200),
            date = payment.date, sourceModule = SOURCE, sourceId = payment.id,
        )
        transactions.save(tx)
        return payment.copy(transactionId = tx.id).also { payments.save(it) }
    }

    companion object {
        /** `sourceModule` of Finance transactions logged for UPI payments. */
        const val SOURCE = Routes.UPI
    }
}
