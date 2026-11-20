package com.adone.app.core.reminders

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** Pure recurrence arithmetic (unit tested). Repeat values match core.database.entity.Repeat / Recurrence. */
object Recur {
    private fun step(t: ZonedDateTime, repeat: String, n: Long): ZonedDateTime? = when (repeat) {
        "DAILY" -> t.plusDays(n)
        "WEEKLY" -> t.plusWeeks(n)
        // plusMonths/plusYears clamp to the last valid day (31 Jan + 1 month = 28/29 Feb) relative to the ORIGINAL date.
        "MONTHLY" -> t.plusMonths(n)
        "YEARLY" -> t.plusYears(n)
        else -> null
    }

    /**
     * First occurrence strictly after [after] for a series anchored at [anchor].
     * Returns null for non-repeating series. Stepping is always computed from the anchor so
     * month-end dates do not drift (31st stays the 31st whenever the month has one).
     */
    fun nextAfter(anchor: Long, repeat: String, after: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val start = Instant.ofEpochMilli(anchor).atZone(zone)
        if (step(start, repeat, 1) == null) return null
        if (anchor > after) return anchor
        // Estimate how many periods have elapsed, then walk forward the last few steps.
        val approxDays = when (repeat) { "DAILY" -> 1L; "WEEKLY" -> 7L; "MONTHLY" -> 31L; else -> 366L }
        var n = ((after - anchor) / (approxDays * 86_400_000L)).coerceAtLeast(0)
        while (true) {
            val candidate = step(start, repeat, n)!!.toInstant().toEpochMilli()
            if (candidate > after) return candidate
            n++
        }
    }

    /** All occurrence start times of a series within [from, to), capped at [limit]. Includes the anchor itself. */
    fun occurrencesBetween(
        anchor: Long, repeat: String, from: Long, to: Long,
        zone: ZoneId = ZoneId.systemDefault(), limit: Int = 400,
    ): List<Long> {
        if (anchor >= to) return emptyList()
        if (repeat == "NONE" || step(Instant.ofEpochMilli(anchor).atZone(zone), repeat, 1) == null) {
            return if (anchor >= from) listOf(anchor) else emptyList()
        }
        val out = ArrayList<Long>()
        var t: Long? = if (anchor >= from) anchor else nextAfter(anchor, repeat, from - 1, zone)
        while (t != null && t < to && out.size < limit) {
            out += t
            t = nextAfter(anchor, repeat, t, zone)
        }
        return out
    }
}
