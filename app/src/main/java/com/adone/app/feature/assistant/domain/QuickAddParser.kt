package com.adone.app.feature.assistant.domain

import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/** What the quick-add box understood. Produced by fixed rules only — nothing is guessed silently. */
sealed interface QuickAddResult {
    /**
     * A complete reminder. [rolledToTomorrow] is set when only a time of day was given and that time has
     * already passed today; [notice] explains any other adjustment that was made.
     */
    data class Parsed(
        val title: String,
        val dateTime: LocalDateTime,
        val repeat: String,
        val rolledToTomorrow: Boolean = false,
        val notice: String? = null,
    ) : QuickAddResult

    /** No time of day could be extracted. [date] and [repeat] carry whatever was understood. */
    data class NoTime(val title: String, val date: LocalDate? = null, val repeat: String = "NONE") : QuickAddResult

    /** The text cannot become a reminder as written (impossible date, time already passed, nothing to remember…). */
    data class Invalid(val reason: String) : QuickAddResult
}

/**
 * Deterministic parser for one-line reminders such as "call mom tomorrow 6pm", "pay rent on 5 dec at 9:30",
 * "in 45 min check oven", "every monday 9am standup" or "dentist 14/12 15:00".
 *
 * Rules, in order: relative offsets ("in 2 hours"), repetition ("every day", "weekly"), a date
 * (today / tomorrow / weekday / "5 dec" / "dec 5" / dd/mm[/yyyy] / dd-mm-yyyy / yyyy-mm-dd, day first),
 * then a time of day ("6pm", "6:30 pm", "18:30", "at 9", "noon"). Whatever is left is the title.
 * "Now" is always passed in, so the result never depends on the system clock.
 */
object QuickAddParser {
    const val MAX_TITLE = 120

    private val WEEKDAYS = mapOf(
        "monday" to DayOfWeek.MONDAY, "tuesday" to DayOfWeek.TUESDAY, "wednesday" to DayOfWeek.WEDNESDAY,
        "thursday" to DayOfWeek.THURSDAY, "friday" to DayOfWeek.FRIDAY, "saturday" to DayOfWeek.SATURDAY,
        "sunday" to DayOfWeek.SUNDAY,
    )

    /** Short weekday names are ordinary words too ("sat", "sun", "wed"), so they only count after on / next / this / every. */
    private val WEEKDAYS_SHORT = mapOf(
        "mon" to DayOfWeek.MONDAY, "tue" to DayOfWeek.TUESDAY, "tues" to DayOfWeek.TUESDAY, "wed" to DayOfWeek.WEDNESDAY,
        "thu" to DayOfWeek.THURSDAY, "thur" to DayOfWeek.THURSDAY, "thurs" to DayOfWeek.THURSDAY, "fri" to DayOfWeek.FRIDAY,
        "sat" to DayOfWeek.SATURDAY, "sun" to DayOfWeek.SUNDAY,
    )

    private val MONTHS = mapOf(
        "jan" to 1, "january" to 1, "feb" to 2, "february" to 2, "mar" to 3, "march" to 3, "apr" to 4, "april" to 4,
        "may" to 5, "jun" to 6, "june" to 6, "jul" to 7, "july" to 7, "aug" to 8, "august" to 8,
        "sep" to 9, "sept" to 9, "september" to 9, "oct" to 10, "october" to 10, "nov" to 11, "november" to 11,
        "dec" to 12, "december" to 12,
    )

    private val MINUTE_UNITS = setOf("m", "min", "mins", "minute", "minutes")
    private val HOUR_UNITS = setOf("h", "hr", "hrs", "hour", "hours")
    private val DAY_UNITS = setOf("d", "day", "days")
    private val WEEK_UNITS = setOf("w", "wk", "wks", "week", "weeks")
    private val MERIDIEMS = setOf("am", "pm", "a.m.", "p.m.", "a.m", "p.m")

    private val TIME = Regex("""^(\d{1,2})(?:([:.])(\d{2}))?(am|pm|a\.m\.?|p\.m\.?)?$""")
    private val SLASH_DATE = Regex("""^(\d{1,2})/(\d{1,2})(?:/(\d{4}|\d{2}))?$""")
    private val DASH_DATE = Regex("""^(\d{1,2})-(\d{1,2})-(\d{4})$""")
    private val ISO_DATE = Regex("""^(\d{4})-(\d{1,2})-(\d{1,2})$""")
    private val DAY_NUMBER = Regex("""^(\d{1,2})(?:st|nd|rd|th)?$""")
    private val YEAR = Regex("""^(20\d{2})$""")
    private val COMPACT_OFFSET = Regex("""^(\d{1,5})([a-z]+)$""")

    private class Tokens(text: String) {
        val raw: List<String> = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val lc: List<String> = raw.map { it.lowercase(Locale.ROOT).trim(',', ';', '!', '?') }
        val used = BooleanArray(raw.size)
        val size get() = raw.size
        fun free(i: Int) = i in 0 until size && !used[i]
        fun at(i: Int): String? = if (free(i)) lc[i] else null
        fun use(vararg idx: Int) = idx.forEach { if (it in 0 until size) used[it] = true }
        /** Consumes the word directly before [i] when it is one of [words] (e.g. the "at" in "at 6pm"). */
        fun usePrefix(i: Int, words: Set<String>) { if (at(i - 1) in words) use(i - 1) }
    }

    private sealed interface DateSpec {
        data class Exact(val date: LocalDate, val text: String) : DateSpec
        data class DayMonth(val day: Int, val month: Int) : DateSpec
        data class Weekday(val day: DayOfWeek, val strictlyAfterToday: Boolean) : DateSpec
        data class Offset(val days: Long) : DateSpec
    }

    private class Failure(val reason: String) : Exception()

    fun parse(input: String, now: LocalDateTime): QuickAddResult {
        if (input.isBlank()) return QuickAddResult.Invalid("Type what you want to be reminded about.")
        val t = Tokens(input)
        val today = now.toLocalDate()
        val nowMinute = now.truncatedTo(ChronoUnit.MINUTES)

        // "remind me to …" is filler.
        if (t.at(0) == "remind" && t.at(1) == "me") { t.use(0, 1); if (t.at(2) == "to") t.use(2) }

        return try {
            var relativeMinutes: Long? = null
            var dateSpec: DateSpec? = null
            val offset = takeOffset(t)
            if (offset != null) {
                if (offset.second) dateSpec = DateSpec.Offset(offset.first) else relativeMinutes = offset.first
            }
            val (repeat, repeatDay) = takeRepeat(t)
            if (repeatDay != null && dateSpec == null) dateSpec = DateSpec.Weekday(repeatDay, strictlyAfterToday = false)

            var time: LocalTime? = null
            if (relativeMinutes == null) {
                if (dateSpec == null) dateSpec = takeDate(t)
                time = takeTime(t)
            }
            val title = title(t)

            if (relativeMinutes == null && dateSpec == null && time == null && repeat == "NONE") {
                return QuickAddResult.NoTime(title.ifBlank { input.trim().take(MAX_TITLE) })
            }
            if (title.isBlank()) return QuickAddResult.Invalid("Add a few words about what to remember.")
            if (relativeMinutes != null) {
                return QuickAddResult.Parsed(title, nowMinute.plusMinutes(relativeMinutes), repeat)
            }
            if (time == null) return QuickAddResult.NoTime(title, dateSpec?.let { resolveDate(it, null, now) }?.first, repeat)

            if (dateSpec == null) {
                // A bare time of day: today if it is still ahead, otherwise tomorrow — and say so.
                val candidate = today.atTime(time)
                return if (candidate.isAfter(now)) QuickAddResult.Parsed(title, candidate, repeat)
                else QuickAddResult.Parsed(title, candidate.plusDays(1), repeat, rolledToTomorrow = true)
            }
            val (date, notice) = resolveDate(dateSpec, time, now)
            val dateTime = date.atTime(time)
            if (!dateTime.isAfter(now)) {
                return QuickAddResult.Invalid(if (date == today) "That time has already passed today." else "That date is in the past.")
            }
            QuickAddResult.Parsed(title, dateTime, repeat, notice = notice)
        } catch (f: Failure) {
            QuickAddResult.Invalid(f.reason)
        }
    }

    /** Returns (amount, isDays): minutes when isDays is false, whole days when true. */
    private fun takeOffset(t: Tokens): Pair<Long, Boolean>? {
        for (i in 0 until t.size) {
            if (t.at(i) != "in") continue
            val a = t.at(i + 1) ?: continue
            val b = t.at(i + 2)
            // "in half an hour"
            if (a == "half" && (b == "an" || b == "a") && t.at(i + 3) in HOUR_UNITS) { t.use(i, i + 1, i + 2, i + 3); return 30L to false }
            // "in an hour", "in a week"
            if ((a == "a" || a == "an") && b != null) {
                offsetOf(1, b)?.let { t.use(i, i + 1, i + 2); return it }
            }
            // "in 45 min"
            val n = a.toLongOrNull()
            if (n != null && b != null) {
                offsetOf(n, b)?.let { t.use(i, i + 1, i + 2); return it }
            }
            // "in 45min", "in 2h"
            COMPACT_OFFSET.matchEntire(a)?.let { m ->
                offsetOf(m.groupValues[1].toLong(), m.groupValues[2])?.let { t.use(i, i + 1); return it }
            }
        }
        return null
    }

    private fun offsetOf(n: Long, unit: String): Pair<Long, Boolean>? {
        if (n <= 0) return null
        return when {
            unit in MINUTE_UNITS && n <= 100_000 -> n to false
            unit in HOUR_UNITS && n <= 10_000 -> n * 60 to false
            unit in DAY_UNITS && n <= 3_650 -> n to true
            unit in WEEK_UNITS && n <= 520 -> n * 7 to true
            else -> null
        }
    }

    private fun takeRepeat(t: Tokens): Pair<String, DayOfWeek?> {
        for (i in 0 until t.size) {
            val w = t.at(i) ?: continue
            if (w == "every" || w == "each") {
                val next = t.at(i + 1) ?: continue
                val simple = when (next) { "day" -> "DAILY"; "week" -> "WEEKLY"; "month" -> "MONTHLY"; "year" -> "YEARLY"; else -> null }
                if (simple != null) { t.use(i, i + 1); return simple to null }
                val weekday = WEEKDAYS[next] ?: WEEKDAYS_SHORT[next]
                if (weekday != null) { t.use(i, i + 1); return "WEEKLY" to weekday }
                continue
            }
            val single = when (w) {
                "daily", "everyday" -> "DAILY"
                "weekly" -> "WEEKLY"
                "monthly" -> "MONTHLY"
                "yearly", "annually" -> "YEARLY"
                else -> null
            }
            if (single != null) { t.use(i); return single to null }
        }
        return "NONE" to null
    }

    private fun takeDate(t: Tokens): DateSpec? {
        for (i in 0 until t.size) {
            val w = t.at(i) ?: continue
            val prev = t.at(i - 1)
            when (w) {
                "today" -> { t.use(i); return DateSpec.Offset(0) }
                "tomorrow", "tmrw", "tmr" -> { t.use(i); return DateSpec.Offset(1) }
                // Recognised so that it is rejected as a past date instead of leaking into the title.
                "yesterday" -> { t.use(i); return DateSpec.Offset(-1) }
            }
            val weekday = WEEKDAYS[w] ?: WEEKDAYS_SHORT[w]?.takeIf { prev == "on" || prev == "next" || prev == "this" }
            if (weekday != null) {
                t.use(i)
                t.usePrefix(i, setOf("on", "next", "this"))
                return DateSpec.Weekday(weekday, strictlyAfterToday = prev == "next")
            }
            SLASH_DATE.matchEntire(w)?.let { m ->
                t.use(i); t.usePrefix(i, setOf("on"))
                val (d, mo, y) = m.destructured
                if (y.isEmpty()) return dayMonth(d.toInt(), mo.toInt(), w)
                return DateSpec.Exact(exact(if (y.length == 2) 2000 + y.toInt() else y.toInt(), mo.toInt(), d.toInt(), w), w)
            }
            DASH_DATE.matchEntire(w)?.let { m ->
                t.use(i); t.usePrefix(i, setOf("on"))
                val (d, mo, y) = m.destructured
                return DateSpec.Exact(exact(y.toInt(), mo.toInt(), d.toInt(), w), w)
            }
            ISO_DATE.matchEntire(w)?.let { m ->
                t.use(i); t.usePrefix(i, setOf("on"))
                val (y, mo, d) = m.destructured
                return DateSpec.Exact(exact(y.toInt(), mo.toInt(), d.toInt(), w), w)
            }
            // "5 dec", "5th december [2027]"
            val dayNumber = DAY_NUMBER.matchEntire(w)?.groupValues?.get(1)?.toInt()
            val monthAfter = t.at(i + 1)?.let { MONTHS[it] }
            if (dayNumber != null && monthAfter != null) {
                t.use(i, i + 1); t.usePrefix(i, setOf("on"))
                return withOptionalYear(t, i + 2, dayNumber, monthAfter, "${t.raw[i]} ${t.raw[i + 1]}")
            }
            // "dec 5", "december 5th [2027]" — but not "may 5 pm", where the number is a time.
            val month = MONTHS[w]
            val dayAfter = t.at(i + 1)?.let { DAY_NUMBER.matchEntire(it)?.groupValues?.get(1)?.toInt() }
            if (month != null && dayAfter != null && t.at(i + 2) !in MERIDIEMS) {
                t.use(i, i + 1); t.usePrefix(i, setOf("on"))
                return withOptionalYear(t, i + 2, dayAfter, month, "${t.raw[i]} ${t.raw[i + 1]}")
            }
        }
        return null
    }

    private fun withOptionalYear(t: Tokens, yearIndex: Int, day: Int, month: Int, text: String): DateSpec {
        val year = t.at(yearIndex)?.let { YEAR.matchEntire(it)?.groupValues?.get(1)?.toInt() }
        if (year != null) {
            t.use(yearIndex)
            return DateSpec.Exact(exact(year, month, day, "$text $year"), "$text $year")
        }
        return dayMonth(day, month, text)
    }

    private fun exact(year: Int, month: Int, day: Int, text: String): LocalDate =
        try { LocalDate.of(year, month, day) } catch (e: DateTimeException) { throw Failure("\"$text\" is not a real date.") }

    /** A day and month without a year; 29 Feb is accepted because some year has it. */
    private fun dayMonth(day: Int, month: Int, text: String): DateSpec {
        exact(2000, month, day, text)
        return DateSpec.DayMonth(day, month)
    }

    private fun takeTime(t: Tokens): LocalTime? {
        for (i in 0 until t.size) {
            val w = t.at(i) ?: continue
            when (w) {
                "noon", "midday" -> { t.use(i); t.usePrefix(i, setOf("at", "@")); return LocalTime.NOON }
                "midnight" -> { t.use(i); t.usePrefix(i, setOf("at", "@")); return LocalTime.MIDNIGHT }
            }
            val m = TIME.matchEntire(w) ?: continue
            val hour = m.groupValues[1].toInt()
            val separator = m.groupValues[2]
            val minute = m.groupValues[3].ifEmpty { "0" }.toInt()
            var meridiem = m.groupValues[4].replace(".", "")
            var meridiemIndex = -1
            if (meridiem.isEmpty() && t.at(i + 1) in MERIDIEMS) {
                meridiem = t.lc[i + 1].replace(".", "")
                meridiemIndex = i + 1
            }
            if (minute > 59) continue
            val afterAt = t.at(i - 1) == "at" || t.at(i - 1) == "@"
            val time = when {
                meridiem.isNotEmpty() -> {
                    if (hour !in 1..12) continue
                    LocalTime.of(hour % 12 + if (meridiem == "pm") 12 else 0, minute)
                }
                // 24-hour clock: "18:30" anywhere, a bare "9" or "9.30" only directly after "at".
                separator == ":" || afterAt -> {
                    if (hour > 23) continue
                    LocalTime.of(hour, minute)
                }
                else -> continue
            }
            t.use(i)
            if (meridiemIndex >= 0) t.use(meridiemIndex)
            t.usePrefix(i, setOf("at", "@"))
            return time
        }
        return null
    }

    private val TITLE_EDGE_WORDS = setOf("at", "on", "@", "-", "–", ":", ",")

    private fun title(t: Tokens): String {
        val words = (0 until t.size).filter { !t.used[it] }.toMutableList()
        while (words.isNotEmpty() && t.lc[words.first()] in TITLE_EDGE_WORDS) words.removeAt(0)
        while (words.isNotEmpty() && t.lc[words.last()] in TITLE_EDGE_WORDS) words.removeAt(words.size - 1)
        return words.joinToString(" ") { t.raw[it] }.trim().trimEnd(',', ';').take(MAX_TITLE).trim()
    }

    /** Resolves a date expression against "now". [time] (when known) decides whether "today" still counts for weekdays. */
    private fun resolveDate(spec: DateSpec, time: LocalTime?, now: LocalDateTime): Pair<LocalDate, String?> {
        val today = now.toLocalDate()
        return when (spec) {
            is DateSpec.Offset -> today.plusDays(spec.days) to null
            is DateSpec.Exact -> spec.date to null
            is DateSpec.DayMonth -> {
                // The next time this day and month come around (29 Feb waits for a leap year).
                var year = today.year
                while (true) {
                    val candidate = runCatching { LocalDate.of(year, spec.month, spec.day) }.getOrNull()
                    val passed = candidate != null && (candidate.isBefore(today) || (candidate == today && time != null && !candidate.atTime(time).isAfter(now)))
                    if (candidate != null && !passed) break
                    year++
                }
                LocalDate.of(year, spec.month, spec.day) to (if (year != today.year) "set for $year" else null)
            }
            is DateSpec.Weekday -> {
                var date = today
                while (date.dayOfWeek != spec.day) date = date.plusDays(1)
                val timePassed = time != null && !date.atTime(time).isAfter(now)
                if (date == today && (spec.strictlyAfterToday || timePassed)) {
                    val notice = if (timePassed && !spec.strictlyAfterToday) "that time has already passed today, so it is set for next week" else null
                    date.plusDays(7) to notice
                } else date to null
            }
        }
    }

    fun repeatLabel(repeat: String): String = when (repeat) {
        "DAILY" -> "every day"
        "WEEKLY" -> "every week"
        "MONTHLY" -> "every month"
        "YEARLY" -> "every year"
        else -> "once"
    }

    fun dayLabel(date: LocalDate, today: LocalDate, locale: Locale = Locale.getDefault()): String = when (date) {
        today -> "Today"
        today.plusDays(1) -> "Tomorrow"
        else -> date.format(DateTimeFormatter.ofPattern(if (date.year == today.year) "EEE, d MMM" else "EEE, d MMM yyyy", locale))
    }

    /** Preview line, e.g. "Tomorrow, 6:00 PM · once". Mentions every adjustment the parser made. */
    fun describe(parsed: QuickAddResult.Parsed, now: LocalDateTime, locale: Locale = Locale.getDefault()): String {
        val time = parsed.dateTime.toLocalTime().format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale))
        val base = "${dayLabel(parsed.dateTime.toLocalDate(), now.toLocalDate(), locale)}, $time · ${repeatLabel(parsed.repeat)}"
        return when {
            parsed.rolledToTomorrow -> "$base · that time has already passed today, so it is set for tomorrow"
            parsed.notice != null -> "$base · ${parsed.notice}"
            else -> base
        }
    }
}
