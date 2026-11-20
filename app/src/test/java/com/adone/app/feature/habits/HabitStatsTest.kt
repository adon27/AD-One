package com.adone.app.feature.habits

import com.adone.app.feature.habits.domain.HabitStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class HabitStatsTest {
    // 2026-11-16 is a Monday.
    private val monday = LocalDate.of(2026, 11, 16).toEpochDay()

    @Test fun scheduledFollowsMask() {
        val weekdays = 0b0011111
        assertTrue(HabitStats.isScheduled(weekdays, monday))
        assertTrue(HabitStats.isScheduled(weekdays, monday + 4))
        assertFalse(HabitStats.isScheduled(weekdays, monday + 5))
        assertFalse(HabitStats.isScheduled(weekdays, monday + 6))
    }

    @Test fun streakCountsConsecutiveDays() {
        val today = monday + 3
        val counts = mapOf(monday to 1, monday + 1 to 1, monday + 2 to 1, today to 1)
        assertEquals(4, HabitStats.currentStreak(127, 1, counts, today))
    }

    @Test fun todayNotDoneDoesNotBreakStreak() {
        val today = monday + 3
        val counts = mapOf(monday + 1 to 1, monday + 2 to 1)
        assertEquals(2, HabitStats.currentStreak(127, 1, counts, today))
    }

    @Test fun missedDayBreaksStreak() {
        val today = monday + 4
        val counts = mapOf(monday to 1, monday + 1 to 1, monday + 3 to 1, today to 1)
        assertEquals(2, HabitStats.currentStreak(127, 1, counts, today))
    }

    @Test fun unscheduledDaysAreSkipped() {
        val weekdays = 0b0011111
        val nextMonday = monday + 7
        // Friday done, weekend unscheduled, Monday done → streak of 2.
        val counts = mapOf(monday + 4 to 1, nextMonday to 1)
        assertEquals(2, HabitStats.currentStreak(weekdays, 1, counts, nextMonday))
    }

    @Test fun targetMustBeReached() {
        val counts = mapOf(monday to 2, monday + 1 to 3)
        assertEquals(1, HabitStats.currentStreak(127, 3, counts, monday + 1))
    }

    @Test fun emptyMaskGivesZero() {
        assertEquals(0, HabitStats.currentStreak(0, 1, mapOf(monday to 1), monday))
        assertEquals(0, HabitStats.bestStreak(0, 1, mapOf(monday to 1), monday))
    }

    @Test fun bestStreakFindsLongestRun() {
        val counts = mapOf(monday to 1, monday + 1 to 1, monday + 2 to 1, monday + 4 to 1, monday + 5 to 1)
        assertEquals(3, HabitStats.bestStreak(127, 1, counts, monday + 6))
    }

    @Test fun completionRateIgnoresDaysBeforeCreation() {
        val today = monday + 3
        val counts = mapOf(monday + 2 to 1, today to 1)
        // Created on monday+2: two scheduled days, both done.
        assertEquals(1f, HabitStats.completionRate(127, 1, counts, today, createdDay = monday + 2), 0.0001f)
        // Created on monday: four scheduled days, two done.
        assertEquals(0.5f, HabitStats.completionRate(127, 1, counts, today, createdDay = monday), 0.0001f)
    }

    @Test fun nextCountWrapsAtTarget() {
        assertEquals(1, HabitStats.nextCount(0, 1))
        assertEquals(0, HabitStats.nextCount(1, 1))
        assertEquals(2, HabitStats.nextCount(1, 3))
        assertEquals(0, HabitStats.nextCount(3, 3))
        assertEquals(1, HabitStats.nextCount(0, 0))
    }
}
