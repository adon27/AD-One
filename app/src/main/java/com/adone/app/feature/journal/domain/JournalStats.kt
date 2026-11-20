package com.adone.app.feature.journal.domain

import java.time.LocalDate
import java.util.Locale

/** An entry reduced to what the statistics need. Dates are epoch days. */
data class MoodPoint(val date: Long, val mood: Int)

/** Pure journal arithmetic and text rules (unit tested). */
object JournalStats {
    const val MAX_CONTENT = 20_000
    const val MAX_TITLE = 100
    const val MAX_TAGS = 20
    const val MAX_TAG_LENGTH = 30

    val moods: List<Int> = listOf(1, 2, 3, 4, 5)

    fun moodLabel(mood: Int): String = when (mood) {
        1 -> "Awful"
        2 -> "Bad"
        3 -> "Okay"
        4 -> "Good"
        5 -> "Great"
        else -> "Unknown"
    }

    fun validMood(mood: Int): Boolean = mood in 1..5

    /**
     * Consecutive days with at least one entry, counting back from [today].
     * Not having written today yet does not break a streak that reached yesterday.
     */
    fun currentStreak(days: Collection<Long>, today: Long): Int {
        val set = days.filter { it <= today }.toSet()
        var day = if (today in set) today else today - 1
        var streak = 0
        while (day in set) { streak++; day-- }
        return streak
    }

    /** Mean mood of entries in the [window] days ending [today]; null when there are none. */
    fun averageMood(points: List<MoodPoint>, today: Long, window: Int = 30): Double? {
        val recent = points.filter { it.date in (today - window + 1)..today && validMood(it.mood) }
        return if (recent.isEmpty()) null else recent.sumOf { it.mood }.toDouble() / recent.size
    }

    /** Number of entries dated in the calendar month of [today]. */
    fun entriesInMonth(dates: Collection<Long>, today: Long): Int {
        val now = LocalDate.ofEpochDay(today)
        return dates.count { d -> LocalDate.ofEpochDay(d).let { it.year == now.year && it.monthValue == now.monthValue } }
    }

    /** Average mood per day for the last [days] days, oldest first; 0 marks a day without an entry. */
    fun dailyMood(points: List<MoodPoint>, today: Long, days: Int = 14): List<Pair<Long, Float>> {
        if (days <= 0) return emptyList()
        val byDay = points.filter { validMood(it.mood) }.groupBy { it.date }
        return ((today - days + 1)..today).map { d ->
            val moods = byDay[d].orEmpty()
            d to if (moods.isEmpty()) 0f else moods.sumOf { it.mood }.toFloat() / moods.size
        }
    }

    /** "3.8 · Good" style summary of an average, or a dash when there is nothing to average. */
    fun formatAverage(avg: Double?): String =
        if (avg == null) "–" else String.format(Locale.US, "%.1f", avg) + " · " + moodLabel(Math.round(avg).toInt())

    /**
     * Splits comma-separated tags and normalises them: trimmed, leading '#' removed, lower case,
     * inner whitespace collapsed, blanks and duplicates dropped, order kept.
     */
    fun parseTags(raw: String): List<String> =
        raw.split(',', '\n')
            .map { it.trim().trimStart('#').trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").take(MAX_TAG_LENGTH).trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(MAX_TAGS)

    /** Canonical stored form: "work, family". */
    fun normaliseTags(raw: String): String = parseTags(raw).joinToString(", ")

    fun validateContent(content: String): String? = when {
        content.isBlank() -> "Write something first"
        content.trim().length > MAX_CONTENT -> "Entry must be at most $MAX_CONTENT characters"
        else -> null
    }

    fun validateTitle(title: String): String? =
        if (title.trim().length > MAX_TITLE) "Title must be at most $MAX_TITLE characters" else null

    fun validateDate(date: Long?, today: Long): String? = when {
        date == null -> "Date is required"
        date > today -> "Date cannot be in the future"
        else -> null
    }

    fun validateMood(mood: Int): String? = if (validMood(mood)) null else "Pick a mood"

    /** Case-insensitive search over title, content and tags; a blank query matches everything. */
    fun matches(query: String, title: String, content: String, tags: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        return title.contains(q, ignoreCase = true) || content.contains(q, ignoreCase = true) || tags.contains(q.trimStart('#'), ignoreCase = true)
    }
}
