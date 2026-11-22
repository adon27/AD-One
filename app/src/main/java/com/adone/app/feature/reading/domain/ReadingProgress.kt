package com.adone.app.feature.reading.domain

import java.time.Instant
import java.time.ZoneId

/** The note AD ONE created for a saved card, and the fingerprint of that note as it was written. */
data class SavedLink(val noteId: String, val hash: String)

/**
 * Everything Reading Corner remembers. It lives in a small preferences file, not in the database, so the
 * feature needs no schema change. Days are local calendar days as epoch-day numbers.
 */
data class ReadingState(
    /** Ids of every card that has been read. */
    val read: Set<String> = emptySet(),
    /** The last day on which a card was read, or [NO_DAY]. */
    val lastDay: Long = NO_DAY,
    /** Length of the run of days ending on [lastDay]. */
    val streak: Int = 0,
    val bestStreak: Int = 0,
    /** Cards read on [lastDay] (re-reads included once), for "5 ideas today". */
    val dayCards: Set<String> = emptySet(),
    /** 0 small, 1 medium, 2 large. */
    val textSize: Int = DEFAULT_TEXT_SIZE,
    /** Saved card id to its note; insertion order is the order of saving. */
    val saved: Map<String, SavedLink> = emptyMap(),
    /** The day [todayIds] were chosen for. */
    val todayDay: Long = NO_DAY,
    val todayIds: List<String> = emptyList(),
    /** The book last read from in book mode, for "Continue". */
    val lastBook: String = "",
) {
    companion object {
        const val NO_DAY = Long.MIN_VALUE
        const val DEFAULT_TEXT_SIZE = 1
        const val TEXT_SIZES = 3
    }
}

/** Calendar days. A day is the reader's local date, so a streak follows the reader's own midnight. */
object ReadingDays {
    fun epochDay(millis: Long, zone: ZoneId): Long = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate().toEpochDay()
}

/** Streak arithmetic. A streak is the number of days in a row, ending today or yesterday, with at least one card read. */
object Streaks {
    /** Records that [cardId] was read on [today]. Reading several cards, or the same card twice, on one day counts the day once. */
    fun onRead(s: ReadingState, cardId: String, today: Long): ReadingState {
        val streak = when {
            s.lastDay == ReadingState.NO_DAY -> 1
            today == s.lastDay + 1 -> s.streak.coerceAtLeast(0) + 1
            // Same day, or the date went backwards (a flight west, a corrected clock): the run is neither extended nor broken.
            today <= s.lastDay -> s.streak.coerceAtLeast(1)
            else -> 1
        }
        val newDay = s.lastDay == ReadingState.NO_DAY || today > s.lastDay
        return s.copy(
            read = s.read + cardId,
            lastDay = if (newDay) today else s.lastDay,
            streak = streak,
            bestStreak = maxOf(s.bestStreak, streak),
            dayCards = if (newDay) setOf(cardId) else s.dayCards + cardId,
        )
    }

    /** The streak to show on [today]: it is still alive the day after the last reading day, and gone after a missed day. */
    fun current(s: ReadingState, today: Long): Int = when {
        s.lastDay == ReadingState.NO_DAY -> 0
        today <= s.lastDay + 1 -> s.streak.coerceAtLeast(0)
        else -> 0
    }

    /** True when the streak will be lost unless something is read today. */
    fun atRisk(s: ReadingState, today: Long): Boolean = current(s, today) > 0 && s.lastDay < today

    fun readToday(s: ReadingState, today: Long): Int = if (s.lastDay != ReadingState.NO_DAY && s.lastDay >= today) s.dayCards.size else 0

    fun nextTextSize(current: Int): Int = (current.coerceIn(0, ReadingState.TEXT_SIZES - 1) + 1) % ReadingState.TEXT_SIZES
}

/**
 * Turns [ReadingState] into a handful of short strings and back. Decoding never throws: anything it cannot
 * read (a damaged file, a hand-edited value) falls back to the default for that one field.
 */
object ReadingCodec {
    const val KEY_READ = "read"
    const val KEY_LAST_DAY = "day"
    const val KEY_STREAK = "streak"
    const val KEY_BEST = "best"
    const val KEY_DAY_CARDS = "dayCards"
    const val KEY_TEXT_SIZE = "size"
    const val KEY_SAVED = "saved"
    const val KEY_TODAY = "today"
    const val KEY_LAST_BOOK = "book"

    /** Far above any real library; stops a corrupt value from being expanded into a huge set. */
    private const val MAX_IDS = 20_000
    private val ID = Regex("[A-Za-z0-9_-]{1,32}")
    private val NOTE_ID = Regex("[A-Za-z0-9-]{1,64}")
    private val HASH = Regex("[0-9a-f]{1,16}")

    fun encode(s: ReadingState): Map<String, String> = linkedMapOf(
        KEY_READ to s.read.joinToString(","),
        KEY_LAST_DAY to if (s.lastDay == ReadingState.NO_DAY) "" else s.lastDay.toString(),
        KEY_STREAK to s.streak.toString(),
        KEY_BEST to s.bestStreak.toString(),
        KEY_DAY_CARDS to s.dayCards.joinToString(","),
        KEY_TEXT_SIZE to s.textSize.toString(),
        KEY_SAVED to s.saved.entries.joinToString(",") { "${it.key}:${it.value.noteId}:${it.value.hash}" },
        KEY_TODAY to if (s.todayDay == ReadingState.NO_DAY) "" else "${s.todayDay}|${s.todayIds.joinToString(",")}",
        KEY_LAST_BOOK to s.lastBook,
    )

    fun decode(values: Map<String, String?>): ReadingState {
        val lastDay = values[KEY_LAST_DAY]?.trim()?.toLongOrNull() ?: ReadingState.NO_DAY
        val streak = (values[KEY_STREAK]?.trim()?.toIntOrNull() ?: 0).coerceIn(0, 100_000)
        val today = values[KEY_TODAY].orEmpty()
        val todayDay = today.substringBefore('|', "").trim().toLongOrNull() ?: ReadingState.NO_DAY
        return ReadingState(
            read = ids(values[KEY_READ]).toSet(),
            lastDay = lastDay,
            // A streak without the day it ended on means nothing.
            streak = if (lastDay == ReadingState.NO_DAY) 0 else streak,
            bestStreak = (values[KEY_BEST]?.trim()?.toIntOrNull() ?: 0).coerceIn(0, 100_000).coerceAtLeast(if (lastDay == ReadingState.NO_DAY) 0 else streak),
            dayCards = if (lastDay == ReadingState.NO_DAY) emptySet() else ids(values[KEY_DAY_CARDS]).toSet(),
            textSize = (values[KEY_TEXT_SIZE]?.trim()?.toIntOrNull() ?: ReadingState.DEFAULT_TEXT_SIZE).coerceIn(0, ReadingState.TEXT_SIZES - 1),
            saved = links(values[KEY_SAVED]),
            todayDay = todayDay,
            todayIds = if (todayDay == ReadingState.NO_DAY) emptyList() else ids(today.substringAfter('|', "")).distinct(),
            lastBook = values[KEY_LAST_BOOK]?.trim()?.takeIf { ID.matches(it) }.orEmpty(),
        )
    }

    private fun ids(raw: String?): List<String> =
        raw.orEmpty().splitToSequence(',').map { it.trim() }.filter { ID.matches(it) }.take(MAX_IDS).toList()

    private fun links(raw: String?): Map<String, SavedLink> {
        val out = LinkedHashMap<String, SavedLink>()
        raw.orEmpty().splitToSequence(',').take(MAX_IDS).forEach { entry ->
            val parts = entry.trim().split(':')
            if (parts.size == 3 && ID.matches(parts[0]) && NOTE_ID.matches(parts[1]) && HASH.matches(parts[2])) {
                out[parts[0]] = SavedLink(parts[1], parts[2])
            }
        }
        return out
    }
}
