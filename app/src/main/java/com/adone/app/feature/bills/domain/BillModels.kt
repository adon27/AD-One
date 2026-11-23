package com.adone.app.feature.bills.domain

import java.time.LocalDate

/** How often a bill comes round. */
object Cycle {
    const val WEEKLY = "WEEKLY"
    const val MONTHLY = "MONTHLY"
    const val QUARTERLY = "QUARTERLY"
    const val HALF_YEARLY = "HALF_YEARLY"
    const val YEARLY = "YEARLY"
    const val CUSTOM = "CUSTOM"
    val all = listOf(WEEKLY, MONTHLY, QUARTERLY, HALF_YEARLY, YEARLY, CUSTOM)

    const val MAX_CUSTOM_DAYS = 3650

    fun label(cycle: String): String = when (cycle) {
        WEEKLY -> "Weekly"
        MONTHLY -> "Monthly"
        QUARTERLY -> "Every 3 months"
        HALF_YEARLY -> "Every 6 months"
        YEARLY -> "Yearly"
        CUSTOM -> "Custom"
        else -> "Monthly"
    }

    fun describe(cycle: String, customDays: Int): String =
        if (cycle == CUSTOM) "Every $customDays days" else label(cycle)
}

/**
 * A recurring payment. Dates are epoch days, amounts are minor units (paise).
 * [anchorDay] is the day of the month the bill really falls on (1..31, or 0 for "the day of [nextDue]"):
 * a bill due on the 31st moves to the 28th in February and back to the 31st in March.
 */
data class Bill(
    val id: String,
    val name: String,
    val amountMinor: Long,
    val category: String = "",
    val cycle: String = Cycle.MONTHLY,
    val customDays: Int = 30,
    val nextDue: Long,
    val anchorDay: Int = 0,
    val method: String = "",
    val autoPay: Boolean = false,
    val notes: String = "",
    val active: Boolean = true,
    /** Days before the due date to remind; -1 = no reminder. */
    val remindDays: Int = 3,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

/** One time a bill was paid. [dueDate] is the due date that payment settled. */
data class BillPayment(
    val id: String,
    val billId: String,
    val dueDate: Long,
    val paidOn: Long,
    val amountMinor: Long,
    /** True when the payment was also written to Finance as an expense. */
    val inFinance: Boolean = false,
)

data class BillsData(val bills: List<Bill> = emptyList(), val payments: List<BillPayment> = emptyList())

enum class BillStatus(val label: String) { OVERDUE("Overdue"), DUE_SOON("Due soon"), LATER("Later"), PAUSED("Paused") }

data class BillTotals(val perMonthMinor: Long, val perYearMinor: Long)

object BillMath {
    const val SOON_DAYS = 7

    /** Size limits of the store; the form enforces the text ones while typing. */
    const val MAX_BILLS = 300
    const val MAX_PAYMENTS = 3000
    const val MAX_NAME = 60
    const val MAX_CATEGORY = 40
    const val MAX_METHOD = 60
    const val MAX_NOTES = 500
    const val MAX_REMIND_DAYS = 60

    private fun anchorOf(due: Long, anchorDay: Int): Int =
        if (anchorDay in 1..31) anchorDay else LocalDate.ofEpochDay(due).dayOfMonth

    /** The due date after [due]. Month-based cycles keep the bill's own day of the month where the month has it. */
    fun nextDue(due: Long, cycle: String, customDays: Int = 30, anchorDay: Int = 0): Long {
        fun months(n: Long): Long {
            val first = LocalDate.ofEpochDay(due).withDayOfMonth(1).plusMonths(n)
            return first.withDayOfMonth(minOf(anchorOf(due, anchorDay), first.lengthOfMonth())).toEpochDay()
        }
        return when (cycle) {
            Cycle.WEEKLY -> due + 7
            Cycle.QUARTERLY -> months(3)
            Cycle.HALF_YEARLY -> months(6)
            Cycle.YEARLY -> months(12)
            Cycle.CUSTOM -> due + customDays.coerceIn(1, Cycle.MAX_CUSTOM_DAYS)
            else -> months(1)
        }
    }

    fun nextDue(bill: Bill): Long = nextDue(bill.nextDue, bill.cycle, bill.customDays, bill.anchorDay)

    private fun divRound(a: Long, b: Long): Long = (a + b / 2) / b

    /** What the bill costs over a year of 365 days. */
    fun perYearMinor(bill: Bill): Long = when (bill.cycle) {
        Cycle.WEEKLY -> divRound(bill.amountMinor * 365, 7)
        Cycle.QUARTERLY -> bill.amountMinor * 4
        Cycle.HALF_YEARLY -> bill.amountMinor * 2
        Cycle.YEARLY -> bill.amountMinor
        Cycle.CUSTOM -> divRound(bill.amountMinor * 365, bill.customDays.coerceIn(1, Cycle.MAX_CUSTOM_DAYS).toLong())
        else -> bill.amountMinor * 12
    }

    fun perMonthMinor(bill: Bill): Long = divRound(perYearMinor(bill), 12)

    /** Paused bills cost nothing. */
    fun totals(bills: List<Bill>): BillTotals {
        val year = bills.filter { it.active }.sumOf { perYearMinor(it) }
        return BillTotals(perMonthMinor = divRound(year, 12), perYearMinor = year)
    }

    fun status(bill: Bill, today: Long): BillStatus = when {
        !bill.active -> BillStatus.PAUSED
        bill.nextDue < today -> BillStatus.OVERDUE
        bill.nextDue <= today + SOON_DAYS -> BillStatus.DUE_SOON
        else -> BillStatus.LATER
    }

    /** Active bills by next due date (soonest first), then paused ones by name. */
    fun sorted(bills: List<Bill>): List<Bill> =
        bills.filter { it.active }.sortedWith(compareBy<Bill> { it.nextDue }.thenBy { it.name.lowercase() }) +
            bills.filter { !it.active }.sortedBy { it.name.lowercase() }

    fun paymentsFor(data: BillsData, billId: String): List<BillPayment> =
        data.payments.filter { it.billId == billId }.sortedWith(compareByDescending<BillPayment> { it.dueDate }.thenByDescending { it.paidOn })

    /** Adds or replaces a bill. A new bill beyond [MAX_BILLS] is not added (the same data is returned). */
    fun upsert(data: BillsData, bill: Bill): BillsData {
        val exists = data.bills.any { it.id == bill.id }
        if (!exists && data.bills.size >= MAX_BILLS) return data
        return data.copy(bills = if (exists) data.bills.map { if (it.id == bill.id) bill else it } else data.bills + bill)
    }

    /** Removes the bill and its payment history. */
    fun delete(data: BillsData, billId: String): BillsData =
        if (data.bills.none { it.id == billId }) data
        else BillsData(data.bills.filter { it.id != billId }, data.payments.filter { it.billId != billId })

    /**
     * Records a payment for the bill's current due date and moves the due date on by one cycle.
     * Returns the same data when the bill does not exist or the amount is not a valid amount.
     */
    fun markPaid(data: BillsData, billId: String, paymentId: String, paidOn: Long, amountMinor: Long, inFinance: Boolean, now: Long): BillsData {
        val bill = data.bills.firstOrNull { it.id == billId } ?: return data
        if (amountMinor < 0 || amountMinor > com.adone.app.core.util.Money.MAX_MINOR) return data
        if (data.payments.any { it.id == paymentId }) return data
        val payment = BillPayment(paymentId, billId, dueDate = bill.nextDue, paidOn = paidOn, amountMinor = amountMinor, inFinance = inFinance)
        val advanced = bill.copy(nextDue = nextDue(bill), updatedAt = now)
        return BillsData(
            bills = data.bills.map { if (it.id == billId) advanced else it },
            // The oldest payments make room when the history is full.
            payments = (data.payments + payment).takeLast(MAX_PAYMENTS),
        )
    }

    /**
     * Removes a payment from the history. When it was the bill's latest payment and the due date has not been
     * changed since, the due date goes back to the one that payment had settled.
     */
    fun removePayment(data: BillsData, paymentId: String, now: Long): BillsData {
        val payment = data.payments.firstOrNull { it.id == paymentId } ?: return data
        val rest = data.payments.filter { it.id != paymentId }
        val bill = data.bills.firstOrNull { it.id == payment.billId }
        val latest = rest.none { it.billId == payment.billId && it.dueDate > payment.dueDate }
        val revert = bill != null && latest &&
            nextDue(payment.dueDate, bill.cycle, bill.customDays, bill.anchorDay) == bill.nextDue
        return BillsData(
            bills = if (revert) data.bills.map { if (it.id == payment.billId) it.copy(nextDue = payment.dueDate, updatedAt = now) else it } else data.bills,
            payments = rest,
        )
    }

    /** Case-insensitive search over names, categories, payment methods and notes. */
    fun search(bills: List<Bill>, query: String, limit: Int): List<Bill> {
        val q = query.trim().lowercase()
        if (q.isEmpty() || limit <= 0) return emptyList()
        return bills.filter { b -> listOf(b.name, b.category, b.method, b.notes).any { it.lowercase().contains(q) } }.take(limit)
    }
}
