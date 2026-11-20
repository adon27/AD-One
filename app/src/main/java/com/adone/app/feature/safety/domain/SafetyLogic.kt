package com.adone.app.feature.safety.domain

import com.adone.app.core.database.entity.CheckinStatus
import java.util.Locale

/** Check-in timer arithmetic (unit tested). Instants are epoch millis. */
object CheckinLogic {
    const val MIN_MINUTES = 5
    const val MAX_MINUTES = 1440
    const val MAX_LABEL = 60

    enum class Phase { ACTIVE, OVERDUE, CONFIRMED, MISSED }

    fun deadline(startedAt: Long, minutes: Int): Long = startedAt + minutes * 60_000L

    /** Milliseconds left until the deadline, never negative. */
    fun remainingMillis(deadlineAt: Long, now: Long): Long = (deadlineAt - now).coerceAtLeast(0)

    /**
     * ACTIVE while the timer runs; OVERDUE when the deadline has passed but the alarm has not marked the
     * check-in MISSED yet; otherwise the stored final status.
     */
    fun phase(status: String, deadlineAt: Long, now: Long): Phase = when (status) {
        CheckinStatus.CONFIRMED -> Phase.CONFIRMED
        CheckinStatus.MISSED -> Phase.MISSED
        else -> if (now >= deadlineAt) Phase.OVERDUE else Phase.ACTIVE
    }

    /** Share (0..1) of the timer that has elapsed. */
    fun progress(startedAt: Long, deadlineAt: Long, now: Long): Float {
        val total = deadlineAt - startedAt
        if (total <= 0) return 1f
        return ((now - startedAt).toFloat() / total).coerceIn(0f, 1f)
    }

    /** "1:05:09" or "05:09". Partial seconds are rounded up so the display reaches 00:00 exactly at the deadline. */
    fun formatCountdown(remainingMillis: Long): String {
        val totalSeconds = (remainingMillis.coerceAtLeast(0) + 999) / 1000
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%02d:%02d", m, s)
    }

    fun labelError(label: String): String? = when {
        label.isBlank() -> "Label is required"
        label.trim().length > MAX_LABEL -> "Label must be at most $MAX_LABEL characters"
        else -> null
    }

    fun durationError(text: String): String? {
        if (text.isBlank()) return "Duration is required"
        val n = text.trim().toIntOrNull() ?: return "Duration must be a whole number of minutes"
        return if (n !in MIN_MINUTES..MAX_MINUTES) "Duration must be between $MIN_MINUTES and $MAX_MINUTES minutes" else null
    }
}

/** Builds the SOS text message (unit tested). */
object SosMessage {
    const val MAX_LENGTH = 300
    const val DEFAULT_TEXT = "I need help. This is my last known location:"

    fun textError(text: String): String? = when {
        text.isBlank() -> "SOS message is required"
        text.trim().length > MAX_LENGTH -> "SOS message must be at most $MAX_LENGTH characters"
        else -> null
    }

    fun mapsLink(latitude: Double, longitude: Double): String =
        String.format(Locale.US, "https://maps.google.com/?q=%.6f,%.6f", latitude, longitude)

    private fun validCoordinates(latitude: Double, longitude: Double) =
        !latitude.isNaN() && !longitude.isNaN() && latitude in -90.0..90.0 && longitude in -180.0..180.0

    /** SOS text followed by a maps link when a usable location is known. A blank text falls back to the default. */
    fun build(text: String, latitude: Double?, longitude: Double?): String {
        val base = text.trim().ifEmpty { DEFAULT_TEXT }
        return if (latitude != null && longitude != null && validCoordinates(latitude, longitude)) {
            base + " " + mapsLink(latitude, longitude)
        } else {
            base
        }
    }
}

/** Phone number clean-up for dial / SMS intents (unit tested). */
object PhoneList {
    /** Keeps digits and a leading '+'; drops spaces, dashes and brackets. */
    fun normalize(phone: String): String {
        val t = phone.trim()
        val digits = t.filter { it.isDigit() }
        return if (t.startsWith("+") && digits.isNotEmpty()) "+$digits" else digits
    }

    /** Normalised, non-empty, de-duplicated numbers in the given (priority) order. */
    fun recipients(phones: List<String>): List<String> = phones.map(::normalize).filter { it.isNotEmpty() }.distinct()

    /** Recipient part of an `smsto:` URI — numbers separated by ';'. */
    fun smsRecipients(phones: List<String>): String = recipients(phones).joinToString(";")
}
