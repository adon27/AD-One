package com.adone.app.feature.journal

import com.adone.app.feature.journal.domain.JournalStats
import com.adone.app.feature.journal.domain.MoodPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class JournalStatsTest {
    private val today = LocalDate.of(2026, 11, 20).toEpochDay()

    // ── Streak ──

    @Test fun streakIsZeroWithoutEntries() {
        assertEquals(0, JournalStats.currentStreak(emptyList(), today))
    }

    @Test fun streakCountsConsecutiveDaysEndingToday() {
        assertEquals(1, JournalStats.currentStreak(listOf(today), today))
        assertEquals(3, JournalStats.currentStreak(listOf(today, today - 1, today - 2), today))
    }

    @Test fun todayMissingDoesNotBreakStreak() {
        assertEquals(2, JournalStats.currentStreak(listOf(today - 1, today - 2), today))
    }

    @Test fun gapBreaksStreak() {
        assertEquals(1, JournalStats.currentStreak(listOf(today, today - 2, today - 3), today))
        assertEquals(0, JournalStats.currentStreak(listOf(today - 2, today - 3), today))
    }

    @Test fun severalEntriesOnOneDayCountOnce() {
        assertEquals(2, JournalStats.currentStreak(listOf(today, today, today - 1, today - 1, today - 1), today))
    }

    @Test fun futureDatesAreIgnoredByStreak() {
        assertEquals(1, JournalStats.currentStreak(listOf(today + 1, today), today))
        assertEquals(0, JournalStats.currentStreak(listOf(today + 1), today))
    }

    // ── Mood ──

    @Test fun averageMoodIsNullWithoutEntries() {
        assertNull(JournalStats.averageMood(emptyList(), today))
        assertNull(JournalStats.averageMood(listOf(MoodPoint(today - 30, 5)), today))
    }

    @Test fun averageMoodUsesThirtyDayWindow() {
        val points = listOf(MoodPoint(today, 5), MoodPoint(today - 29, 2), MoodPoint(today - 30, 1), MoodPoint(today + 1, 1))
        assertEquals(3.5, JournalStats.averageMood(points, today)!!, 0.0001)
    }

    @Test fun averageMoodIgnoresInvalidMoods() {
        val points = listOf(MoodPoint(today, 4), MoodPoint(today, 0), MoodPoint(today, 9))
        assertEquals(4.0, JournalStats.averageMood(points, today)!!, 0.0001)
    }

    @Test fun moodLabels() {
        assertEquals(listOf("Awful", "Bad", "Okay", "Good", "Great"), JournalStats.moods.map { JournalStats.moodLabel(it) })
        assertEquals("Unknown", JournalStats.moodLabel(0))
        assertNull(JournalStats.validateMood(1))
        assertNull(JournalStats.validateMood(5))
        assertNotNull(JournalStats.validateMood(0))
        assertNotNull(JournalStats.validateMood(6))
    }

    @Test fun formatAverage() {
        assertEquals("–", JournalStats.formatAverage(null))
        assertEquals("3.8 · Good", JournalStats.formatAverage(3.8))
        assertEquals("1.0 · Awful", JournalStats.formatAverage(1.0))
    }

    @Test fun dailyMoodCoversFourteenDays() {
        val points = listOf(MoodPoint(today, 4), MoodPoint(today, 2), MoodPoint(today - 13, 5), MoodPoint(today - 14, 1))
        val chart = JournalStats.dailyMood(points, today)
        assertEquals(14, chart.size)
        assertEquals(today - 13, chart.first().first)
        assertEquals(5f, chart.first().second, 0.0001f)
        assertEquals(today, chart.last().first)
        assertEquals(3f, chart.last().second, 0.0001f)
        assertEquals(0f, chart[5].second, 0.0001f)
        assertEquals(emptyList<Pair<Long, Float>>(), JournalStats.dailyMood(points, today, days = 0))
    }

    @Test fun entriesInMonthCountsCalendarMonth() {
        val first = LocalDate.of(2026, 11, 1).toEpochDay()
        val dates = listOf(today, today, first, first - 1, LocalDate.of(2025, 11, 20).toEpochDay())
        assertEquals(3, JournalStats.entriesInMonth(dates, today))
        assertEquals(0, JournalStats.entriesInMonth(emptyList(), today))
    }

    // ── Tags ──

    @Test fun tagsAreSplitTrimmedAndLowercased() {
        assertEquals(listOf("work", "family", "deep work"), JournalStats.parseTags(" Work, #Family ,deep   WORK "))
    }

    @Test fun blankAndDuplicateTagsAreDropped() {
        assertEquals(listOf("a", "b"), JournalStats.parseTags("a,, ,A,#a,b,"))
        assertEquals(emptyList<String>(), JournalStats.parseTags(""))
        assertEquals(emptyList<String>(), JournalStats.parseTags(" , # , "))
    }

    @Test fun tagsAreCappedInLengthAndCount() {
        val long = "x".repeat(80)
        assertEquals(JournalStats.MAX_TAG_LENGTH, JournalStats.parseTags(long).single().length)
        val many = (1..50).joinToString(",") { "t$it" }
        assertEquals(JournalStats.MAX_TAGS, JournalStats.parseTags(many).size)
    }

    @Test fun normaliseTagsIsCanonicalAndIdempotent() {
        val once = JournalStats.normaliseTags("#Work,family ,  WORK")
        assertEquals("work, family", once)
        assertEquals(once, JournalStats.normaliseTags(once))
    }

    // ── Validation and search ──

    @Test fun contentIsRequiredAndBounded() {
        assertNotNull(JournalStats.validateContent(""))
        assertNotNull(JournalStats.validateContent("   \n "))
        assertNull(JournalStats.validateContent("Hello"))
        assertNull(JournalStats.validateContent("x".repeat(20_000)))
        assertNotNull(JournalStats.validateContent("x".repeat(20_001)))
    }

    @Test fun titleIsOptionalButBounded() {
        assertNull(JournalStats.validateTitle(""))
        assertNull(JournalStats.validateTitle("x".repeat(100)))
        assertNotNull(JournalStats.validateTitle("x".repeat(101)))
    }

    @Test fun dateCannotBeInTheFuture() {
        assertNull(JournalStats.validateDate(today, today))
        assertNull(JournalStats.validateDate(today - 1000, today))
        assertNotNull(JournalStats.validateDate(today + 1, today))
        assertNotNull(JournalStats.validateDate(null, today))
    }

    @Test fun searchMatchesTitleContentAndTags() {
        assertTrue(JournalStats.matches("", "t", "c", ""))
        assertTrue(JournalStats.matches("  ", "t", "c", ""))
        assertTrue(JournalStats.matches("BEACH", "At the beach", "", ""))
        assertTrue(JournalStats.matches("rain", "", "It rained all day", ""))
        assertTrue(JournalStats.matches("#work", "", "", "work, family"))
        assertFalse(JournalStats.matches("ski", "At the beach", "It rained", "work"))
    }
}
