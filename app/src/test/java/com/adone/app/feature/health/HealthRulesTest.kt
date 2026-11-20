package com.adone.app.feature.health

import com.adone.app.core.database.entity.MetricType
import com.adone.app.feature.health.domain.HealthRules
import com.adone.app.feature.health.domain.MetricPoint
import com.adone.app.feature.health.domain.WeekSummary
import com.adone.app.feature.health.domain.WorkoutPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class HealthRulesTest {
    // 2026-11-16 is a Monday.
    private val monday = LocalDate.of(2026, 11, 16).toEpochDay()

    @Test fun everyMetricTypeHasASpec() {
        MetricType.all.forEach { assertEquals(it, HealthRules.spec(it).type) }
        assertEquals(MetricType.WEIGHT, HealthRules.spec("NOPE").type)
    }

    @Test fun weightRange() {
        assertNull(HealthRules.validateValue(MetricType.WEIGHT, "1"))
        assertNull(HealthRules.validateValue(MetricType.WEIGHT, "72.5"))
        assertNull(HealthRules.validateValue(MetricType.WEIGHT, "500"))
        assertNotNull(HealthRules.validateValue(MetricType.WEIGHT, "0.9"))
        assertNotNull(HealthRules.validateValue(MetricType.WEIGHT, "500.1"))
    }

    @Test fun blankAndGarbageAreRejected() {
        assertEquals("Weight is required", HealthRules.validateValue(MetricType.WEIGHT, "  "))
        assertEquals("Weight must be a number", HealthRules.validateValue(MetricType.WEIGHT, "1.2.3"))
        assertNotNull(HealthRules.validateValue(MetricType.WEIGHT, "NaN"))
        assertNotNull(HealthRules.validateValue(MetricType.WEIGHT, "Infinity"))
    }

    @Test fun waterRangeAndWholeNumbers() {
        assertNull(HealthRules.validateValue(MetricType.WATER, "1"))
        assertNull(HealthRules.validateValue(MetricType.WATER, "10000"))
        assertNotNull(HealthRules.validateValue(MetricType.WATER, "0"))
        assertNotNull(HealthRules.validateValue(MetricType.WATER, "10001"))
        assertEquals("Water must be a whole number", HealthRules.validateValue(MetricType.WATER, "250.5"))
    }

    @Test fun sleepRange() {
        assertNull(HealthRules.validateValue(MetricType.SLEEP, "0"))
        assertNull(HealthRules.validateValue(MetricType.SLEEP, "7.5"))
        assertNull(HealthRules.validateValue(MetricType.SLEEP, "24"))
        assertNotNull(HealthRules.validateValue(MetricType.SLEEP, "24.5"))
    }

    @Test fun stepsRange() {
        assertNull(HealthRules.validateValue(MetricType.STEPS, "0"))
        assertNull(HealthRules.validateValue(MetricType.STEPS, "200000"))
        assertNotNull(HealthRules.validateValue(MetricType.STEPS, "200001"))
    }

    @Test fun heartRateRange() {
        assertNotNull(HealthRules.validateValue(MetricType.HEART_RATE, "19"))
        assertNull(HealthRules.validateValue(MetricType.HEART_RATE, "20"))
        assertNull(HealthRules.validateValue(MetricType.HEART_RATE, "250"))
        assertNotNull(HealthRules.validateValue(MetricType.HEART_RATE, "251"))
    }

    @Test fun bloodPressureRanges() {
        assertNull(HealthRules.validateValue(MetricType.BLOOD_PRESSURE, "120"))
        assertNotNull(HealthRules.validateValue(MetricType.BLOOD_PRESSURE, "49"))
        assertNotNull(HealthRules.validateValue(MetricType.BLOOD_PRESSURE, "301"))
        assertNull(HealthRules.validateDiastolic("120", "80"))
        assertNotNull(HealthRules.validateDiastolic("120", "29"))
        assertNotNull(HealthRules.validateDiastolic("300", "201"))
        assertEquals("Diastolic is required", HealthRules.validateDiastolic("120", ""))
    }

    @Test fun systolicMustExceedDiastolic() {
        assertEquals("Diastolic must be lower than systolic", HealthRules.validateDiastolic("90", "90"))
        assertNotNull(HealthRules.validateDiastolic("80", "95"))
        assertNull(HealthRules.validateDiastolic("91", "90"))
        // A broken systolic is reported on its own field, not here.
        assertNull(HealthRules.validateDiastolic("", "80"))
    }

    @Test fun dateCannotBeInTheFuture() {
        assertNull(HealthRules.validateDate(monday, monday))
        assertNull(HealthRules.validateDate(monday - 400, monday))
        assertNotNull(HealthRules.validateDate(monday + 1, monday))
        assertNotNull(HealthRules.validateDate(null, monday))
    }

    @Test fun workoutDurationAndCalories() {
        assertNull(HealthRules.validateDuration("1"))
        assertNull(HealthRules.validateDuration("1440"))
        assertNotNull(HealthRules.validateDuration("0"))
        assertNotNull(HealthRules.validateDuration("1441"))
        assertNotNull(HealthRules.validateDuration(""))
        assertNotNull(HealthRules.validateDuration("99999999999"))
        assertNull(HealthRules.validateCalories(""))
        assertNull(HealthRules.validateCalories("0"))
        assertNull(HealthRules.validateCalories("450"))
        assertNotNull(HealthRules.validateCalories("20001"))
    }

    @Test fun goalValidation() {
        assertNull(HealthRules.validateGoal("250", "Water goal", 250, 10000))
        assertNotNull(HealthRules.validateGoal("249", "Water goal", 250, 10000))
        assertNotNull(HealthRules.validateGoal("", "Water goal", 250, 10000))
        assertNotNull(HealthRules.validateGoal("10001", "Water goal", 250, 10000))
    }

    @Test fun additiveTypesSumPerDay() {
        val points = listOf(MetricPoint(monday, 250.0), MetricPoint(monday, 500.0), MetricPoint(monday - 1, 900.0))
        assertEquals(750.0, HealthRules.dayValue(MetricType.WATER, points, monday), 0.0001)
        assertEquals(0.0, HealthRules.dayValue(MetricType.WATER, points, monday + 1), 0.0001)
        assertEquals(0.0, HealthRules.dayValue(MetricType.WATER, emptyList(), monday), 0.0001)
    }

    @Test fun weightUsesLatestEntryOfTheDay() {
        val points = listOf(MetricPoint(monday, 70.0, createdAt = 1), MetricPoint(monday, 71.0, createdAt = 5), MetricPoint(monday, 69.0, createdAt = 3))
        assertEquals(71.0, HealthRules.dayValue(MetricType.WEIGHT, points, monday), 0.0001)
    }

    @Test fun heartRateAveragesTheDay() {
        val points = listOf(MetricPoint(monday, 60.0), MetricPoint(monday, 80.0))
        assertEquals(70.0, HealthRules.dayValue(MetricType.HEART_RATE, points, monday), 0.0001)
    }

    @Test fun dailyValuesCoverEveryDayInRange() {
        val points = listOf(MetricPoint(monday, 1000.0), MetricPoint(monday + 2, 300.0), MetricPoint(monday + 2, 200.0), MetricPoint(monday + 9, 99.0))
        val days = HealthRules.dailyValues(MetricType.STEPS, points, monday, monday + 6)
        assertEquals(7, days.size)
        assertEquals(monday, days.first().first)
        assertEquals(listOf(1000.0, 0.0, 500.0, 0.0, 0.0, 0.0, 0.0), days.map { it.second })
        assertEquals(emptyList<Pair<Long, Double>>(), HealthRules.dailyValues(MetricType.STEPS, points, monday, monday - 1))
    }

    @Test fun weightChangeComparesWithPreviousEntry() {
        assertNull(HealthRules.weightChange(emptyList()))
        val single = HealthRules.weightChange(listOf(MetricPoint(monday, 70.0)))!!
        assertEquals(70.0, single.latest, 0.0001)
        assertNull(single.previous)
        assertNull(single.delta)

        val change = HealthRules.weightChange(
            listOf(MetricPoint(monday - 7, 72.0), MetricPoint(monday, 70.4), MetricPoint(monday - 3, 71.0))
        )!!
        assertEquals(70.4, change.latest, 0.0001)
        assertEquals(monday, change.latestDate)
        assertEquals(71.0, change.previous!!, 0.0001)
        assertEquals(-0.6, change.delta!!, 0.0001)
    }

    @Test fun weightChangeBreaksSameDayTiesByCreationTime() {
        val change = HealthRules.weightChange(listOf(MetricPoint(monday, 70.0, createdAt = 10), MetricPoint(monday, 70.5, createdAt = 20)))!!
        assertEquals(70.5, change.latest, 0.0001)
        assertEquals(0.5, change.delta!!, 0.0001)
    }

    @Test fun weekSummaryStartsOnMonday() {
        val wednesday = monday + 2
        val workouts = listOf(
            WorkoutPoint(monday - 1, 60, 500),   // last Sunday: excluded
            WorkoutPoint(monday, 30, 200),
            WorkoutPoint(wednesday, 45, 0),
            WorkoutPoint(wednesday + 1, 20, 100), // tomorrow: excluded
        )
        assertEquals(WeekSummary(2, 75, 200), HealthRules.weekSummary(workouts, wednesday))
        assertEquals(WeekSummary(), HealthRules.weekSummary(emptyList(), wednesday))
        assertEquals(monday, HealthRules.weekStart(monday + 6))
    }

    @Test fun progressIsClamped() {
        assertEquals(0.5f, HealthRules.progress(1250.0, 2500.0), 0.0001f)
        assertEquals(1f, HealthRules.progress(4000.0, 2500.0), 0.0001f)
        assertEquals(0f, HealthRules.progress(100.0, 0.0), 0.0001f)
    }

    @Test fun formatting() {
        assertEquals("72.5 kg", HealthRules.format(MetricType.WEIGHT, 72.5))
        assertEquals("70 kg", HealthRules.format(MetricType.WEIGHT, 70.0))
        assertEquals("120/80 mmHg", HealthRules.format(MetricType.BLOOD_PRESSURE, 120.0, 80.0))
        assertEquals("8000 steps", HealthRules.format(MetricType.STEPS, 8000.0))
        assertEquals("+0.5 kg", HealthRules.formatDelta(0.5, "kg"))
        assertEquals("-1.2 kg", HealthRules.formatDelta(-1.2, "kg"))
        assertEquals("No change", HealthRules.formatDelta(0.0, "kg"))
        assertEquals("72.55", HealthRules.editText(72.55))
        assertEquals("8000", HealthRules.editText(8000.0))
    }
}
