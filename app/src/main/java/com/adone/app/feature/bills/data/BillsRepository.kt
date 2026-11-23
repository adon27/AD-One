package com.adone.app.feature.bills.data

import android.content.Context
import com.adone.app.core.database.AppDatabase
import com.adone.app.core.database.entity.Account
import com.adone.app.core.database.entity.Transaction
import com.adone.app.core.database.entity.TxType
import com.adone.app.core.database.entity.newId
import com.adone.app.core.datastore.SettingsStore
import com.adone.app.core.di.AppContainer
import com.adone.app.core.reminders.ReminderCenter
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Money
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.bills.domain.Bill
import com.adone.app.feature.bills.domain.BillMath
import com.adone.app.feature.bills.domain.BillsData
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** What happened when a bill was marked paid. */
data class PaidResult(val saved: Boolean, val addedToFinance: Boolean)

/**
 * Bills & Subscriptions: the JSON store, one reminder per active bill and, when the user asks for it, an
 * expense in Finance for a payment. Finance is reached only through the shared database DAOs.
 *
 * Functions that write throw IOException when the file cannot be saved; the view model reports that.
 */
class BillsRepository(
    private val context: Context,
    private val reminders: ReminderCenter,
    private val db: AppDatabase,
    private val settings: SettingsStore,
) {
    constructor(c: AppContainer) : this(c.appContext, c.reminderCenter, c.db, c.settings)

    private val store = BillsStore.store

    fun observe(): Flow<BillsData> = store.observe(context)

    /** Finance accounts a payment can be booked to (archived ones are left out). */
    fun observeAccounts(): Flow<List<Account>> = db.accountDao().observeAll().map { list -> list.filter { !it.archived }.take(100) }

    /** False when the list is full and the bill could not be added. */
    suspend fun save(bill: Bill): Boolean {
        val after = store.update(context) { BillMath.upsert(it, bill) }
        val saved = after.bills.firstOrNull { it.id == bill.id } ?: return false
        syncReminder(saved, afterPayment = false)
        return true
    }

    suspend fun delete(billId: String) {
        store.update(context) { BillMath.delete(it, billId) }
        safelyOrNull { reminders.clearFor(MODULE, billId) }
    }

    suspend fun setActive(billId: String, active: Boolean) {
        val after = store.update(context) { data ->
            if (data.bills.none { it.id == billId && it.active != active }) data
            else data.copy(bills = data.bills.map { if (it.id == billId) it.copy(active = active, updatedAt = System.currentTimeMillis()) else it })
        }
        after.bills.firstOrNull { it.id == billId }?.let { syncReminder(it, afterPayment = false) }
    }

    /**
     * Records the payment and moves the bill to its next due date. With [financeAccountId] the payment is
     * also added to Finance as an expense of that account; if that part fails the payment is still recorded.
     */
    suspend fun markPaid(billId: String, paidOn: Long, amountMinor: Long, financeAccountId: String?): PaidResult {
        val bill = store.read(context).bills.firstOrNull { it.id == billId } ?: return PaidResult(false, false)
        if (amountMinor < 0 || amountMinor > Money.MAX_MINOR) return PaidResult(false, false)
        val paymentId = newId()
        val inFinance = financeAccountId != null && amountMinor > 0 &&
            safelyOrNull { addToFinance(bill, paymentId, paidOn, amountMinor, financeAccountId) } == true
        val after = try {
            store.update(context) { BillMath.markPaid(it, billId, paymentId, paidOn, amountMinor, inFinance, System.currentTimeMillis()) }
        } catch (e: java.io.IOException) {
            // The payment was not recorded, so its Finance entry must not stay behind either.
            if (inFinance) safelyOrNull { removeFromFinance(paymentId) }
            throw e
        }
        val saved = after.payments.any { it.id == paymentId }
        if (!saved && inFinance) safelyOrNull { removeFromFinance(paymentId) }
        after.bills.firstOrNull { it.id == billId }?.let { syncReminder(it, afterPayment = true) }
        return PaidResult(saved, saved && inFinance)
    }

    /** Takes a payment out of the history (and out of Finance when it was added there). */
    suspend fun removePayment(paymentId: String) {
        val before = store.read(context)
        val payment = before.payments.firstOrNull { it.id == paymentId } ?: return
        val after = store.update(context) { BillMath.removePayment(it, paymentId, System.currentTimeMillis()) }
        if (payment.inFinance) safelyOrNull { removeFromFinance(paymentId) }
        after.bills.firstOrNull { it.id == payment.billId }?.let { syncReminder(it, afterPayment = false) }
    }

    private suspend fun addToFinance(bill: Bill, paymentId: String, paidOn: Long, amountMinor: Long, accountId: String): Boolean {
        val account = db.accountDao().get(accountId) ?: return false
        if (account.archived) return false
        // A Finance category with the bill's category name is used when there is one; otherwise none.
        val category = if (bill.category.isBlank()) null else db.finCategoryDao().getAll()
            .firstOrNull { it.kind == TxType.EXPENSE && it.name.equals(bill.category, ignoreCase = true) }
        db.transactionDao().save(
            Transaction(
                accountId = account.id, type = TxType.EXPENSE, amountMinor = amountMinor, categoryId = category?.id,
                note = "Bill: ${bill.name}".take(200), date = paidOn, sourceModule = MODULE, sourceId = paymentId,
            )
        )
        return true
    }

    private suspend fun removeFromFinance(paymentId: String) {
        db.transactionDao().getBySource(MODULE, paymentId)?.let { db.transactionDao().softDelete(it.id) }
    }

    /** One reminder per bill, [Bill.remindDays] days before the due date at nine in the morning. */
    private suspend fun syncReminder(bill: Bill, afterPayment: Boolean) {
        safelyOrNull {
            if (!bill.active || bill.remindDays < 0) {
                reminders.clearFor(MODULE, bill.id)
                return@safelyOrNull
            }
            val symbol = safelyOrNull { settings.settings.first().currencySymbol } ?: "₹"
            val today = Dates.today()
            val ifPast = when {
                bill.nextDue < today -> null
                // Just paid: the next bill is not news yet, so the catch-up reminder waits for tomorrow morning.
                afterPayment -> if (today + 1 <= bill.nextDue) Dates.toMillis(today + 1, REMINDER_MINUTE) else null
                // The reminder day has passed but the bill is still to come: say so now rather than never.
                else -> System.currentTimeMillis() + 60_000
            }
            reminders.setFor(
                MODULE, bill.id,
                title = "${bill.name}: ${Money.format(bill.amountMinor, symbol)} due ${Dates.formatShort(bill.nextDue)}",
                note = if (bill.autoPay) "Auto-pay is on. Check that the payment went through." else "Pay it, then mark it paid in AD ONE.",
                triggerAt = Dates.toMillis(bill.nextDue - bill.remindDays, REMINDER_MINUTE),
                ifPast = ifPast,
            )
        }
    }

    companion object {
        /** Route of the feature; also the `sourceModule` of its reminders and Finance entries. */
        const val MODULE = "bills"
        const val REMINDER_MINUTE = 9 * 60
    }
}
