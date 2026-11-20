package com.adone.app.feature.shopping.domain

import java.math.BigDecimal
import java.math.RoundingMode

/** The part of a shopping item the arithmetic needs. Prices are per unit, in minor units. */
data class LineItem(val quantity: Double, val unitPriceMinor: Long, val checked: Boolean)

data class ListTotals(
    val total: Int = 0,
    val checked: Int = 0,
    /** Estimated cost of every item. */
    val estimateAllMinor: Long = 0,
    /** Estimated cost of the items still to buy. */
    val estimateUncheckedMinor: Long = 0,
) {
    val remaining get() = total - checked
    val progress: Float get() = ShoppingMath.progress(checked, total)
}

/** Shopping list arithmetic (unit tested). Money stays in Long minor units; quantities may be fractional. */
object ShoppingMath {
    const val MAX_QUANTITY = 100_000.0

    /** quantity × unit price, rounded half-up to a whole minor unit. Negative or invalid input counts as zero. */
    fun lineTotal(quantity: Double, unitPriceMinor: Long): Long {
        if (quantity.isNaN() || quantity.isInfinite() || quantity <= 0 || unitPriceMinor <= 0) return 0
        return BigDecimal.valueOf(quantity).multiply(BigDecimal.valueOf(unitPriceMinor)).setScale(0, RoundingMode.HALF_UP).toLong()
    }

    fun totals(items: List<LineItem>): ListTotals {
        var checked = 0
        var all = 0L
        var unchecked = 0L
        for (item in items) {
            val line = lineTotal(item.quantity, item.unitPriceMinor)
            all += line
            if (item.checked) checked++ else unchecked += line
        }
        return ListTotals(total = items.size, checked = checked, estimateAllMinor = all, estimateUncheckedMinor = unchecked)
    }

    /** Share of items checked off (0..1); an empty list is 0. */
    fun progress(checked: Int, total: Int): Float =
        if (total <= 0) 0f else (checked.toFloat() / total).coerceIn(0f, 1f)

    /** "2", "1.5", "0.25" — at most three decimals, no trailing zeros. */
    fun formatQuantity(quantity: Double): String {
        if (quantity.isNaN() || quantity.isInfinite()) return "0"
        val scaled = BigDecimal.valueOf(quantity).setScale(3, RoundingMode.HALF_UP).stripTrailingZeros()
        return if (scaled.signum() == 0) "0" else scaled.toPlainString()
    }

    /** Parses a quantity typed by the user; null when it is not a finite number. */
    fun parseQuantity(text: String): Double? =
        text.trim().toDoubleOrNull()?.takeIf { !it.isNaN() && !it.isInfinite() }

    /** Error for a quantity field: required, numeric, at most [MAX_QUANTITY], and > 0 (or ≥ 0 when [allowZero]). */
    fun quantityError(text: String, label: String = "Quantity", allowZero: Boolean = false): String? {
        if (text.isBlank()) return "$label is required"
        val n = parseQuantity(text) ?: return "$label must be a number"
        return when {
            n < 0 -> "$label cannot be negative"
            n == 0.0 && !allowZero -> "$label must be greater than zero"
            n > MAX_QUANTITY -> "$label is too large"
            else -> null
        }
    }
}

enum class StockLevel(val label: String?) { OUT("Out of stock"), LOW("Low stock"), OK(null) }

enum class ExpiryState { NONE, EXPIRED, EXPIRING, FRESH }

/** Home inventory status (unit tested). Dates are epoch days. */
object Stock {
    const val EXPIRY_WINDOW_DAYS = 7

    /** OUT at zero; LOW when a minimum is set and the quantity is at or below it. */
    fun level(quantity: Double, minQuantity: Double): StockLevel = when {
        quantity <= 0.0 -> StockLevel.OUT
        minQuantity > 0.0 && quantity <= minQuantity -> StockLevel.LOW
        else -> StockLevel.OK
    }

    fun isLow(quantity: Double, minQuantity: Double): Boolean = level(quantity, minQuantity) != StockLevel.OK

    fun expiry(expiryDate: Long?, today: Long): ExpiryState = when {
        expiryDate == null -> ExpiryState.NONE
        expiryDate < today -> ExpiryState.EXPIRED
        expiryDate - today <= EXPIRY_WINDOW_DAYS -> ExpiryState.EXPIRING
        else -> ExpiryState.FRESH
    }

    /** True for expired items and items expiring within [EXPIRY_WINDOW_DAYS] days. */
    fun needsAttention(expiryDate: Long?, today: Long): Boolean =
        expiry(expiryDate, today).let { it == ExpiryState.EXPIRED || it == ExpiryState.EXPIRING }

    fun expiryLabel(expiryDate: Long?, today: Long): String? = when (expiry(expiryDate, today)) {
        ExpiryState.NONE, ExpiryState.FRESH -> null
        ExpiryState.EXPIRED -> "Expired"
        ExpiryState.EXPIRING -> when (val days = expiryDate!! - today) {
            0L -> "Expires today"
            1L -> "Expires tomorrow"
            else -> "Expires in $days days"
        }
    }

    /** Quantity after a +/− step; never below zero. */
    fun adjust(quantity: Double, delta: Double): Double {
        val next = BigDecimal.valueOf(quantity).add(BigDecimal.valueOf(delta)).toDouble()
        return if (next < 0.0) 0.0 else next
    }
}

enum class ChoreDue { OVERDUE, TODAY, UPCOMING }

/** Chore scheduling (unit tested). Dates are epoch days; interval 0 means a one-off chore. */
object ChoreSchedule {
    const val MAX_INTERVAL_DAYS = 3650
    const val REMINDER_MINUTE_OF_DAY = 9 * 60

    fun isOneOff(intervalDays: Int): Boolean = intervalDays <= 0

    /** Next due date after the chore was done on [doneOn]; null for a one-off chore (it is finished). */
    fun nextDue(doneOn: Long, intervalDays: Int): Long? = if (isOneOff(intervalDays)) null else doneOn + intervalDays

    fun dueState(nextDueDate: Long, today: Long): ChoreDue = when {
        nextDueDate < today -> ChoreDue.OVERDUE
        nextDueDate == today -> ChoreDue.TODAY
        else -> ChoreDue.UPCOMING
    }

    fun dueLabel(nextDueDate: Long, today: Long): String = when (dueState(nextDueDate, today)) {
        ChoreDue.OVERDUE -> (today - nextDueDate).let { if (it == 1L) "Overdue by 1 day" else "Overdue by $it days" }
        ChoreDue.TODAY -> "Due today"
        ChoreDue.UPCOMING -> (nextDueDate - today).let { if (it == 1L) "Due tomorrow" else "Due in $it days" }
    }

    fun intervalLabel(intervalDays: Int): String = when {
        isOneOff(intervalDays) -> "One-off"
        intervalDays == 1 -> "Every day"
        intervalDays == 7 -> "Every week"
        else -> "Every $intervalDays days"
    }

    fun intervalError(text: String): String? {
        if (text.isBlank()) return "Enter 0 for a one-off chore"
        val n = text.trim().toIntOrNull() ?: return "Repeat interval must be a whole number"
        return if (n !in 0..MAX_INTERVAL_DAYS) "Repeat interval must be between 0 and $MAX_INTERVAL_DAYS days" else null
    }
}
