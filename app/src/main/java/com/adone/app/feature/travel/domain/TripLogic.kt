package com.adone.app.feature.travel.domain

enum class TripPhase { UPCOMING, ONGOING, PAST }

/**
 * Where a trip stands relative to today.
 * [daysUntilStart] is 0 unless the trip is upcoming; [dayNumber] (1-based) is 0 unless it is ongoing.
 */
data class TripStatus(val phase: TripPhase, val daysUntilStart: Long, val dayNumber: Long, val totalDays: Long)

/** Spend against an optional trip budget. A budget of 0 means "no budget set". */
data class TripBudget(val budgetMinor: Long, val spentMinor: Long) {
    val hasBudget: Boolean get() = budgetMinor > 0
    val remainingMinor: Long get() = budgetMinor - spentMinor
    val over: Boolean get() = hasBudget && spentMinor > budgetMinor
    val fraction: Float
        get() = if (!hasBudget) 0f else (spentMinor.toDouble() / budgetMinor.toDouble()).toFloat().coerceIn(0f, 1f)
}

data class PackingProgress(val packed: Int, val total: Int) {
    val fraction: Float get() = if (total <= 0) 0f else packed.toFloat() / total
    val complete: Boolean get() = total > 0 && packed >= total
}

/** Pure trip arithmetic (unit tested). Dates are epoch days, amounts minor units. */
object TripLogic {
    const val REMINDER_MINUTE = 9 * 60

    fun status(startDate: Long, endDate: Long, today: Long): TripStatus {
        val end = maxOf(startDate, endDate)
        val total = end - startDate + 1
        return when {
            today < startDate -> TripStatus(TripPhase.UPCOMING, startDate - today, 0, total)
            today > end -> TripStatus(TripPhase.PAST, 0, 0, total)
            else -> TripStatus(TripPhase.ONGOING, 0, today - startDate + 1, total)
        }
    }

    fun statusText(s: TripStatus): String = when (s.phase) {
        TripPhase.UPCOMING -> if (s.daysUntilStart == 1L) "Starts tomorrow" else "Starts in ${s.daysUntilStart} days"
        TripPhase.ONGOING -> "Ongoing · day ${s.dayNumber} of ${s.totalDays}"
        TripPhase.PAST -> "Ended"
    }

    fun budget(budgetMinor: Long, spentMinor: Long): TripBudget =
        TripBudget(budgetMinor.coerceAtLeast(0), spentMinor.coerceAtLeast(0))

    fun packing(packedFlags: List<Boolean>): PackingProgress = PackingProgress(packedFlags.count { it }, packedFlags.size)

    /** The reminder fires the day before the trip starts. */
    fun reminderDay(startDate: Long): Long = startDate - 1

    fun inRange(date: Long, startDate: Long, endDate: Long): Boolean = date in startDate..endDate

    /** Error for the end date of a trip, or null when the range is valid. */
    fun endDateError(startDate: Long?, endDate: Long?): String? = when {
        endDate == null -> "End date is required"
        startDate != null && endDate < startDate -> "End date cannot be before the start date"
        else -> null
    }
}
