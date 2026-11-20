package com.adone.app.core.util

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** Date helpers. Calendar dates are epoch days (Long); instants are epoch millis (Long). */
object Dates {
    fun zone(): ZoneId = ZoneId.systemDefault()

    fun today(): Long = LocalDate.now().toEpochDay()
    fun date(epochDay: Long): LocalDate = LocalDate.ofEpochDay(epochDay)

    fun toMillis(epochDay: Long, minuteOfDay: Int = 0): Long =
        date(epochDay).atTime(LocalTime.of((minuteOfDay / 60).coerceIn(0, 23), (minuteOfDay % 60).coerceIn(0, 59)))
            .atZone(zone()).toInstant().toEpochMilli()

    fun dateTime(millis: Long): LocalDateTime = Instant.ofEpochMilli(millis).atZone(zone()).toLocalDateTime()
    fun epochDayOf(millis: Long): Long = dateTime(millis).toLocalDate().toEpochDay()
    fun minuteOfDayOf(millis: Long): Int = dateTime(millis).let { it.hour * 60 + it.minute }

    fun startOfDayMillis(epochDay: Long): Long = toMillis(epochDay, 0)
    fun endOfDayMillis(epochDay: Long): Long = startOfDayMillis(epochDay + 1) - 1

    fun monthKey(epochDay: Long): Int = date(epochDay).let { it.year * 100 + it.monthValue }
    fun monthKey(ym: YearMonth): Int = ym.year * 100 + ym.monthValue
    fun yearMonth(monthKey: Int): YearMonth = YearMonth.of(monthKey / 100, monthKey % 100)
    fun monthStart(ym: YearMonth): Long = ym.atDay(1).toEpochDay()
    fun monthEnd(ym: YearMonth): Long = ym.atEndOfMonth().toEpochDay()

    fun weekStart(epochDay: Long): Long = date(epochDay).with(DayOfWeek.MONDAY).toEpochDay()

    /** Bit index used by Habit.daysMask: Monday = 0 … Sunday = 6. */
    fun dayBit(epochDay: Long): Int = date(epochDay).dayOfWeek.value - 1

    private val dateFmt = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    private val shortFmt = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
    private val dayFmt = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.getDefault())
    private val timeFmt = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
    private val monthFmt = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())

    fun formatDate(epochDay: Long): String = date(epochDay).format(dateFmt)
    fun formatShort(epochDay: Long): String = date(epochDay).format(shortFmt)
    fun formatDay(epochDay: Long): String = date(epochDay).format(dayFmt)
    fun formatMonth(ym: YearMonth): String = ym.format(monthFmt)
    fun formatTime(minuteOfDay: Int): String = LocalTime.of((minuteOfDay / 60) % 24, minuteOfDay % 60).format(timeFmt)
    fun formatDateTime(millis: Long): String = dateTime(millis).let { "${it.toLocalDate().format(dateFmt)}, ${it.toLocalTime().format(timeFmt)}" }
    fun formatTimeOf(millis: Long): String = dateTime(millis).toLocalTime().format(timeFmt)

    /** "Today", "Tomorrow", "Yesterday", "in 5 days", "3 days ago" or a date. */
    fun relative(epochDay: Long, today: Long = today()): String = when (val d = epochDay - today) {
        0L -> "Today"
        1L -> "Tomorrow"
        -1L -> "Yesterday"
        in 2..14 -> "in $d days"
        in -14..-2 -> "${-d} days ago"
        else -> formatDate(epochDay)
    }

    fun formatDuration(minutes: Int): String = when {
        minutes < 60 -> "${minutes}m"
        minutes % 60 == 0 -> "${minutes / 60}h"
        else -> "${minutes / 60}h ${minutes % 60}m"
    }
}
