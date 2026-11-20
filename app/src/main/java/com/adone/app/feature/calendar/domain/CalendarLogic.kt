package com.adone.app.feature.calendar.domain

import com.adone.app.core.reminders.Recur
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId

/** One concrete occurrence of an event (recurring events have many). Times are epoch millis. */
data class Occurrence(val eventId: String, val start: Long, val end: Long)

/** Field-level errors of the event date/time inputs; all null means valid. */
data class EventTimeErrors(val start: String? = null, val end: String? = null) {
    val ok get() = start == null && end == null
}

/** Pure calendar arithmetic (unit tested). Dates are epoch days, instants are epoch millis. */
object CalendarLogic {
    const val MAX_EVENT_DAYS = 366L

    /** Reminder choices offered by the event form: minutes before the start, null = no reminder. */
    val reminderOptions: List<Int?> = listOf(null, 0, 10, 30, 60, 1440)

    fun reminderLabel(minutesBefore: Int?): String = when (minutesBefore) {
        null -> "None"
        0 -> "At time of event"
        1440 -> "1 day before"
        60 -> "1 hour before"
        else -> "$minutesBefore minutes before"
    }

    fun recurrenceLabel(recurrence: String): String = when (recurrence) {
        "DAILY" -> "Every day"
        "WEEKLY" -> "Every week"
        "MONTHLY" -> "Every month"
        "YEARLY" -> "Every year"
        else -> "Does not repeat"
    }

    fun reminderTrigger(startMillis: Long, minutesBefore: Int): Long = startMillis - minutesBefore.coerceAtLeast(0) * 60_000L

    private fun dayOf(millis: Long, zone: ZoneId): Long = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate().toEpochDay()

    private fun startOfDay(epochDay: Long, zone: ZoneId): Long =
        LocalDate.ofEpochDay(epochDay).atStartOfDay(zone).toInstant().toEpochMilli()

    private fun at(epochDay: Long, minuteOfDay: Int, zone: ZoneId): Long =
        LocalDate.ofEpochDay(epochDay).atTime(LocalTime.of(minuteOfDay / 60, minuteOfDay % 60)).atZone(zone).toInstant().toEpochMilli()

    /** Validates the date/time inputs of the event form. The end may equal the start but never precede it. */
    fun validateTimes(allDay: Boolean, startDay: Long?, startMinute: Int?, endDay: Long?, endMinute: Int?): EventTimeErrors {
        val startError = when {
            startDay == null -> "Pick a start date"
            !allDay && (startMinute == null || startMinute !in 0..1439) -> "Pick a start time"
            else -> null
        }
        val endError = when {
            endDay == null -> "Pick an end date"
            !allDay && (endMinute == null || endMinute !in 0..1439) -> "Pick an end time"
            startError != null -> null
            endDay < startDay!! -> "End must not be before the start"
            !allDay && endDay == startDay && endMinute!! < startMinute!! -> "End must not be before the start"
            endDay - startDay > MAX_EVENT_DAYS -> "An event can last at most $MAX_EVENT_DAYS days"
            else -> null
        }
        return EventTimeErrors(startError, endError)
    }

    /**
     * Converts valid form inputs to (startMillis, endMillis). All-day events span whole days:
     * from the first instant of the start day to the last millisecond of the end day.
     */
    fun toRange(allDay: Boolean, startDay: Long, startMinute: Int, endDay: Long, endMinute: Int, zone: ZoneId = ZoneId.systemDefault()): Pair<Long, Long> =
        if (allDay) startOfDay(startDay, zone) to startOfDay(endDay + 1, zone) - 1
        else at(startDay, startMinute.coerceIn(0, 1439), zone) to at(endDay, endMinute.coerceIn(0, 1439), zone)

    /**
     * Occurrences of one event that overlap [from, to). Every occurrence keeps the duration of the
     * original event (all-day events keep their number of whole days, even across DST changes).
     */
    fun occurrences(
        eventId: String, start: Long, end: Long, allDay: Boolean, recurrence: String,
        from: Long, to: Long, zone: ZoneId = ZoneId.systemDefault(),
    ): List<Occurrence> {
        if (to <= from) return emptyList()
        val safeEnd = maxOf(start, end)
        val duration = safeEnd - start
        val spanDays = dayOf(safeEnd, zone) - dayOf(start, zone)
        // An occurrence that began up to one duration (plus DST slack) before the window may still reach into it.
        val starts = Recur.occurrencesBetween(start, recurrence, from - duration - 3_600_000L, to, zone)
        return starts.map { s ->
            val e = if (allDay) startOfDay(dayOf(s, zone) + spanDays + 1, zone) - 1 else s + duration
            Occurrence(eventId, s, e)
        }.filter { it.start < to && it.end >= from }
    }

    /** Calendar days an occurrence touches. A timed event ending exactly at midnight does not count the next day. */
    fun daysCovered(o: Occurrence, zone: ZoneId = ZoneId.systemDefault()): LongRange {
        val first = dayOf(o.start, zone)
        val last = dayOf(if (o.end > o.start) o.end - 1 else o.end, zone)
        return first..maxOf(first, last)
    }

    /** Groups occurrences by each day they touch within [fromDay, toDay]; every list is sorted by start time. */
    fun groupByDay(occurrences: List<Occurrence>, fromDay: Long, toDay: Long, zone: ZoneId = ZoneId.systemDefault()): Map<Long, List<Occurrence>> {
        val out = sortedMapOf<Long, MutableList<Occurrence>>()
        for (o in occurrences.sortedWith(compareBy({ it.start }, { it.end }, { it.eventId }))) {
            val days = daysCovered(o, zone)
            for (day in maxOf(days.first, fromDay)..minOf(days.last, toDay)) out.getOrPut(day) { ArrayList() }.add(o)
        }
        return out
    }

    /**
     * Month grid with Monday as the first column: a list of weeks, each with exactly 7 cells.
     * Cells outside the month are null.
     */
    fun monthGrid(month: YearMonth): List<List<Long?>> {
        val lead = month.atDay(1).dayOfWeek.value - 1
        val cells = ArrayList<Long?>(42)
        repeat(lead) { cells.add(null) }
        for (d in 1..month.lengthOfMonth()) cells.add(month.atDay(d).toEpochDay())
        while (cells.size % 7 != 0) cells.add(null)
        return cells.chunked(7)
    }

    /** Spoken description of a month cell, so markers never rely on colour alone. */
    fun dayMarkerDescription(events: Int, tasks: Int): String {
        val parts = buildList {
            if (events > 0) add("$events event${if (events == 1) "" else "s"}")
            if (tasks > 0) add("$tasks task${if (tasks == 1) "" else "s"} due")
        }
        return if (parts.isEmpty()) "nothing scheduled" else parts.joinToString(", ")
    }
}
