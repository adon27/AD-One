package com.adone.app.feature.assistant.domain

import com.adone.app.core.util.Validate

/** Field-level validation errors for the reminder form; all null means valid. */
data class ReminderFormErrors(val title: String? = null, val date: String? = null, val time: String? = null) {
    val ok get() = title == null && date == null && time == null
}

/** Pure rules for user reminders (unit tested). Days are epoch days, minutes are minutes of the day. */
object ReminderRules {
    const val MAX_TITLE = 120
    const val MAX_NOTE = 500
    const val MAX_INBOX = 500

    /** True when (day, minute) is strictly after "now". */
    fun isFuture(day: Long, minute: Int, nowDay: Long, nowMinute: Int): Boolean =
        day > nowDay || (day == nowDay && minute > nowMinute)

    /**
     * Validates the reminder form. A reminder that will be pending ([active]) and does not repeat must be
     * in the future; a repeating one may start in the past (it is advanced to its next occurrence), and a
     * completed one keeps whatever time it had.
     */
    fun validate(title: String, day: Long?, minute: Int?, repeat: String, nowDay: Long, nowMinute: Int, active: Boolean = true): ReminderFormErrors {
        val titleError = Validate.name(title, "Title", max = MAX_TITLE)
        val dateError = if (day == null) "Pick a date" else null
        val timeError = when {
            minute == null || minute !in 0..1439 -> "Pick a time"
            day == null -> null
            active && repeat == "NONE" && !isFuture(day, minute, nowDay, nowMinute) -> "Pick a time in the future"
            else -> null
        }
        return ReminderFormErrors(titleError, dateError, timeError)
    }

    /**
     * A completed reminder can be switched back to pending as-is only when it would still fire:
     * its time is ahead, or it repeats (then it continues from its next occurrence). Otherwise the
     * user has to choose a new time first.
     */
    fun canReopenDirectly(triggerAt: Long, repeat: String, now: Long): Boolean = repeat != "NONE" || triggerAt > now

    fun validateInboxText(text: String): String? = Validate.name(text, "Text", max = MAX_INBOX)

    /** Splits captured text into a short title and, when it had to be cut, the full text as notes. */
    fun titleAndNotes(text: String, maxTitle: Int = MAX_TITLE): Pair<String, String> {
        val clean = text.trim()
        val firstLine = clean.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        return if (clean.length <= maxTitle && firstLine == clean) clean to ""
        else firstLine.take(maxTitle).trim() to clean
    }
}
