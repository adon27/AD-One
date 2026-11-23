package com.adone.app.feature.worklog.domain

import com.adone.app.core.util.Money
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Limits, input parsing and all the arithmetic of the work log. Pure: no Android, no clock, no storage. */
object WorkRules {
    const val MAX_ENTRIES = 10_000
    const val MAX_MINUTES = 24 * 60
    const val MAX_CLIENT = 80
    const val MAX_TASK = 500
    const val MAX_TICKET = 60
    const val MAX_TAG = 30
    const val MAX_TAGS = 8
    /** Epoch days accepted for an entry: 1970 to about the year 2240. */
    const val MIN_DAY = 0L
    const val MAX_DAY = 99_000L
    /** A timer left running longer than this is cut here (one entry per day, seven at most). */
    const val MAX_TIMER_MS = 7L * 24 * 60 * 60 * 1000

    // ---- Text input ----

    /** Removes control characters (keeps line breaks when [multiline]) and cuts to [max]. */
    fun clean(value: String, max: Int, multiline: Boolean = false): String =
        value.filter { c -> c >= ' ' && c != '\u007F' || (multiline && c == '\n') }.trim().take(max)

    /** "wordpress, #urgent , ssl" becomes [wordpress, urgent, ssl]: trimmed, no "#", no repeats, bounded. */
    fun parseTags(input: String): List<String> {
        val out = ArrayList<String>()
        for (raw in input.take(1000).split(',', ';', '\n')) {
            val t = clean(raw, 200).trimStart('#').trim().take(MAX_TAG)
            if (t.isNotEmpty() && out.none { it.equals(t, ignoreCase = true) }) out.add(t)
            if (out.size >= MAX_TAGS) break
        }
        return out
    }

    private val wholeMinutes = Regex("""\d{1,4}""")
    private val clock = Regex("""(\d{1,2}):([0-5]\d)""")
    private val hoursRx = Regex("""\d{1,2}\.\d{1,2}""")
    private val words = Regex("""(?:(\d{1,2}(?:\.\d{1,2})?)\s*h(?:ours?|rs?)?)?\s*(?:(\d{1,4})\s*m(?:in(?:ute)?s?)?)?""")

    /**
     * Minutes from what a person types: "90" (minutes), "1:30", "1.5" (hours), "1h 30m", "2h", "45 min".
     * Null when it is not understood or outside 1 minute to 24 hours.
     */
    fun parseDuration(input: String): Int? {
        val s = input.trim().lowercase().replace(',', '.')
        if (s.isEmpty() || s.length > 24) return null
        val minutes: Long? = when {
            wholeMinutes.matches(s) -> s.toLong()
            clock.matches(s) -> s.substringBefore(':').toLong() * 60 + s.substringAfter(':').toLong()
            hoursRx.matches(s) -> hoursToMinutes(s)
            else -> {
                val m = words.matchEntire(s)
                val h = m?.groups?.get(1)?.value
                val min = m?.groups?.get(2)?.value
                if (m == null || (h == null && min == null)) null else (h?.let { hoursToMinutes(it) } ?: 0L) + (min?.toLong() ?: 0L)
            }
        }
        return minutes?.takeIf { it in 1..MAX_MINUTES }?.toInt()
    }

    private fun hoursToMinutes(hours: String): Long =
        BigDecimal(hours).multiply(BigDecimal(60)).setScale(0, RoundingMode.HALF_UP).toLong()

    /** Text that [parseDuration] reads back to the same value: "45m", "2h", "1h 30m". */
    fun durationText(minutes: Int): String {
        val m = minutes.coerceAtLeast(0)
        return when {
            m < 60 -> "${m}m"
            m % 60 == 0 -> "${m / 60}h"
            else -> "${m / 60}h ${m % 60}m"
        }
    }

    /** Hours with two decimals for spreadsheets: 90 minutes is "1.50". */
    fun decimalHours(minutes: Int): String =
        BigDecimal(minutes.coerceAtLeast(0)).divide(BigDecimal(60), 2, RoundingMode.HALF_UP).toPlainString()

    fun validate(client: String, task: String, duration: String?, rate: String, day: Long?, taskRequired: Boolean = true): WorkFormErrors = WorkFormErrors(
        client = when {
            client.isBlank() -> "Enter a client or project"
            client.trim().length > MAX_CLIENT -> "Use at most $MAX_CLIENT characters"
            else -> null
        },
        task = when {
            taskRequired && task.isBlank() -> "Say what was done"
            task.trim().length > MAX_TASK -> "Use at most $MAX_TASK characters"
            else -> null
        },
        duration = if (duration == null) null else when {
            duration.isBlank() -> "Enter how long it took, e.g. 1h 30m"
            parseDuration(duration) == null -> "Enter a time between 1 minute and 24 hours, e.g. 45m, 1:30 or 1.5"
            else -> null
        },
        rate = if (rate.isBlank() || Money.parse(rate) != null) null else "Enter a valid rate, e.g. 1500",
        day = if (day == null) null else if (day in MIN_DAY..MAX_DAY) null else "Pick a valid date",
    )

    // ---- Money ----

    /** Minutes at an hourly rate, rounded half up to the minor unit. Never negative, never above [Money.MAX_MINOR]. */
    fun amountMinor(minutes: Int, rateMinor: Long): Long {
        if (minutes <= 0 || rateMinor <= 0) return 0
        val exact = BigDecimal(rateMinor).multiply(BigDecimal(minutes)).divide(BigDecimal(60), 0, RoundingMode.HALF_UP)
        return if (exact > BigDecimal(Money.MAX_MINOR)) Money.MAX_MINOR else exact.toLong()
    }

    /** What an entry is worth: nothing unless it is billable and has a rate. */
    fun amountOf(e: WorkEntry): Long = if (e.billable) amountMinor(e.minutes, e.rateMinor) else 0

    // ---- Timer ----

    /** Time on the timer; 0 when the phone's clock was moved back behind the start, and never above [MAX_TIMER_MS]. */
    fun elapsedMillis(startedAt: Long, now: Long): Long = if (now <= startedAt) 0 else minOf(now - startedAt, MAX_TIMER_MS)

    /** "0:05:09", "12:00:00", "26:10:00". */
    fun clockText(elapsedMillis: Long): String {
        val s = (elapsedMillis.coerceAtLeast(0)) / 1000
        return "${s / 3600}:${((s % 3600) / 60).toString().padStart(2, '0')}:${(s % 60).toString().padStart(2, '0')}"
    }

    /** One line for the daily briefing: "Timer running for Acme: 1h 5m so far". */
    fun timerLine(timer: WorkTimer, now: Long): String {
        val minutes = (elapsedMillis(timer.startedAt, now) / 60_000L).toInt()
        val who = timer.client.trim().ifEmpty { "work" }
        return "Timer running for $who: " + (if (minutes < 1) "just started" else durationText(minutes) + " so far")
    }

    /** The entries a stopped timer becomes: one per calendar day it ran on. Ids come from [newId]. */
    fun timerEntries(timer: WorkTimer, now: Long, zone: ZoneId, newId: () -> String): List<WorkEntry> =
        timerSegments(timer.startedAt, now, zone).map { seg ->
            WorkEntry(
                id = newId(), day = seg.day.coerceIn(MIN_DAY, MAX_DAY), client = timer.client, task = timer.task.ifBlank { "Timed work" }, minutes = seg.minutes,
                billable = timer.billable, rateMinor = timer.rateMinor, tags = timer.tags, ticket = timer.ticket, createdAt = now, updatedAt = now,
            )
        }

    /**
     * A stopped timer as whole minutes per calendar day. The total is the elapsed time rounded to the nearest
     * minute (at least 1); a timer that ran past midnight gives one part per day, and the parts add up to the total.
     */
    fun timerSegments(startedAt: Long, now: Long, zone: ZoneId): List<DayMinutes> {
        val startMinute = Math.floorDiv(startedAt, 60_000L)
        var endMinute = Math.floorDiv(startedAt + elapsedMillis(startedAt, now) + 30_000L, 60_000L)
        if (endMinute <= startMinute) endMinute = startMinute + 1
        val end = Instant.ofEpochSecond(endMinute * 60).atZone(zone)
        var cursor = Instant.ofEpochSecond(startMinute * 60).atZone(zone)
        val out = ArrayList<DayMinutes>()
        var guard = 0
        while (cursor.isBefore(end) && guard++ < 16) {
            val midnight = cursor.toLocalDate().plusDays(1).atStartOfDay(zone)
            val stop = if (midnight.isBefore(end)) midnight else end
            if (!stop.isAfter(cursor)) break
            val minutes = Duration.between(cursor, stop).toMinutes().toInt()
            if (minutes > 0) out.add(DayMinutes(cursor.toLocalDate().toEpochDay(), minutes.coerceAtMost(MAX_MINUTES)))
            cursor = stop
        }
        return out
    }

    // ---- Periods and summaries ----

    /** Monday to Sunday of the week that holds [day]. */
    fun weekRange(day: Long): LongRange {
        val monday = LocalDate.ofEpochDay(day).with(DayOfWeek.MONDAY).toEpochDay()
        return monday..monday + 6
    }

    /** First to last day of the month that holds [day]. */
    fun monthRange(day: Long): LongRange {
        val d = LocalDate.ofEpochDay(day)
        return d.withDayOfMonth(1).toEpochDay()..d.withDayOfMonth(d.lengthOfMonth()).toEpochDay()
    }

    /** The same day [months] months away (the first of that month). */
    fun shiftMonth(day: Long, months: Int): Long = LocalDate.ofEpochDay(day).withDayOfMonth(1).plusMonths(months.toLong()).toEpochDay()

    /** Entries with from <= day <= to, newest day first, and within a day in the order they were written. */
    fun inRange(entries: List<WorkEntry>, from: Long, to: Long): List<WorkEntry> =
        entries.filter { it.day in from..to }.sortedWith(compareByDescending<WorkEntry> { it.day }.thenByDescending { it.createdAt })

    fun summarise(entries: List<WorkEntry>): WorkSummary {
        var minutes = 0L
        var billable = 0L
        var amount = 0L
        for (e in entries) {
            val m = e.minutes.coerceIn(0, MAX_MINUTES)
            minutes += m
            if (e.billable) billable += m
            amount = minOf(Money.MAX_MINOR, amount + amountOf(e))
        }
        return WorkSummary(minutes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), billable.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), amount, entries.size)
    }

    const val NO_CLIENT = "No client"

    /** Totals per client (names compared without regard to case), most time first. */
    fun byClient(entries: List<WorkEntry>): List<Pair<String, WorkSummary>> {
        val groups = LinkedHashMap<String, MutableList<WorkEntry>>()
        val names = HashMap<String, String>()
        for (e in entries) {
            val name = e.client.trim().ifEmpty { NO_CLIENT }
            val key = name.lowercase()
            names.putIfAbsent(key, name)
            groups.getOrPut(key) { ArrayList() }.add(e)
        }
        return groups.map { (k, v) -> (names[k] ?: k) to summarise(v) }.sortedWith(compareByDescending<Pair<String, WorkSummary>> { it.second.minutes }.thenBy { it.first.lowercase() })
    }

    /** Minutes for each day of [from]..[to] (at most 62 days), days without work included as 0. */
    fun minutesPerDay(entries: List<WorkEntry>, from: Long, to: Long): List<DayMinutes> {
        val last = minOf(to, from + 61)
        val sums = HashMap<Long, Long>()
        for (e in entries) if (e.day in from..last) sums[e.day] = (sums[e.day] ?: 0L) + e.minutes.coerceIn(0, MAX_MINUTES)
        return (from..last).map { DayMinutes(it, (sums[it] ?: 0L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) }
    }

    // ---- Suggestions and search ----

    /**
     * Client names to offer while typing: names from past entries (most recently used first), then [extra]
     * names. Names that differ only in case appear once; the one being typed exactly is left out.
     */
    fun clientSuggestions(entries: List<WorkEntry>, extra: List<String>, typed: String, limit: Int = 6): List<String> {
        val q = typed.trim().lowercase()
        val seen = HashSet<String>()
        val out = ArrayList<String>()
        fun offer(raw: String) {
            val name = clean(raw, MAX_CLIENT)
            val key = name.lowercase()
            if (name.isEmpty() || key == q || !key.contains(q) || !seen.add(key)) return
            if (out.size < limit) out.add(name)
        }
        for (e in entries.sortedByDescending { it.updatedAt }) { if (out.size >= limit) break; offer(e.client) }
        for (n in extra.sortedBy { it.lowercase() }) { if (out.size >= limit) break; offer(n) }
        return out
    }

    /** The hourly rate last used for [client], or 0. */
    fun lastRateFor(entries: List<WorkEntry>, client: String): Long {
        val key = client.trim()
        if (key.isEmpty()) return 0
        return entries.filter { it.rateMinor > 0 && it.client.trim().equals(key, ignoreCase = true) }.maxByOrNull { it.updatedAt }?.rateMinor ?: 0
    }

    /** Case-insensitive substring search over client, work done, reference and tags; newest first. */
    fun search(entries: List<WorkEntry>, query: String, limit: Int): List<WorkEntry> {
        val q = query.trim().lowercase()
        if (q.isEmpty() || limit <= 0) return emptyList()
        return entries.asSequence()
            .filter { e -> e.client.lowercase().contains(q) || e.task.lowercase().contains(q) || e.ticket.lowercase().contains(q) || e.tags.any { it.lowercase().contains(q) } }
            .sortedWith(compareByDescending<WorkEntry> { it.day }.thenByDescending { it.updatedAt })
            .take(limit).toList()
    }
}
