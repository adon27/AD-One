package com.adone.app.feature.vehicle.domain

enum class DocState { EXPIRED, EXPIRING_SOON, VALID }

/** [daysLeft] is negative once the document has expired. */
data class DocStatus(val state: DocState, val daysLeft: Long)

/** Pure document and vehicle rules (unit tested). Dates are epoch days. */
object DocRules {
    const val REMINDER_MINUTE = 9 * 60
    const val MAX_REMIND_DAYS = 365
    const val MIN_YEAR = 1900

    /** A document is valid through its expiry date; it is "expiring soon" inside the reminder window. */
    fun status(expiryDate: Long, remindDaysBefore: Int, today: Long): DocStatus {
        val left = expiryDate - today
        val state = when {
            left < 0 -> DocState.EXPIRED
            left <= remindDaysBefore.coerceAtLeast(0) -> DocState.EXPIRING_SOON
            else -> DocState.VALID
        }
        return DocStatus(state, left)
    }

    fun statusText(s: DocStatus): String = when {
        s.daysLeft < -1 -> "Expired ${-s.daysLeft} days ago"
        s.daysLeft == -1L -> "Expired yesterday"
        s.daysLeft == 0L -> "Expires today"
        s.daysLeft == 1L -> "Expires tomorrow"
        s.state == DocState.EXPIRING_SOON -> "Expiring soon · ${s.daysLeft} days left"
        else -> "Valid · ${s.daysLeft} days left"
    }

    /** Day on which the expiry reminder fires. */
    fun reminderDay(expiryDate: Long, remindDaysBefore: Int): Long = expiryDate - remindDaysBefore.coerceIn(0, MAX_REMIND_DAYS)

    /** Error for a model year typed by the user, or null when blank or plausible. */
    fun yearError(value: String, currentYear: Int): String? {
        if (value.isBlank()) return null
        val y = value.trim().toIntOrNull() ?: return "Year must be a whole number"
        return if (y < MIN_YEAR || y > currentYear + 1) "Year must be between $MIN_YEAR and ${currentYear + 1}" else null
    }
}
