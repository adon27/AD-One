package com.adone.app.feature.wellbeing

import com.adone.app.feature.wellbeing.domain.AppUsage
import com.adone.app.feature.wellbeing.domain.FocusInfo
import com.adone.app.feature.wellbeing.domain.FocusMachine
import com.adone.app.feature.wellbeing.domain.FocusStatus
import com.adone.app.feature.wellbeing.domain.Limits
import com.adone.app.feature.wellbeing.domain.UsageEvent
import com.adone.app.feature.wellbeing.domain.UsageEventKind.PAUSE
import com.adone.app.feature.wellbeing.domain.UsageEventKind.RESUME
import com.adone.app.feature.wellbeing.domain.UsageEventKind.SCREEN_OFF
import com.adone.app.feature.wellbeing.domain.UsageEventKind.STOP
import com.adone.app.feature.wellbeing.domain.UsageMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WellbeingMathTest {
    private val min = UsageMath.MINUTE
    private val start = 1_000_000L
    private val end = start + 24 * 60 * min

    // ── Usage aggregation ──

    @Test fun noEventsMeansNoUsage() {
        assertEquals(emptyMap<String, Long>(), UsageMath.foregroundMillis(emptyList(), start, end))
        assertEquals(emptyMap<String, Long>(), UsageMath.foregroundMillis(listOf(UsageEvent("a", start, RESUME)), end, start))
    }

    @Test fun resumePausePairsAreSummedPerPackage() {
        val events = listOf(
            UsageEvent("a", start + 1 * min, RESUME), UsageEvent("a", start + 6 * min, PAUSE),
            UsageEvent("b", start + 6 * min, RESUME), UsageEvent("b", start + 8 * min, PAUSE),
            UsageEvent("a", start + 10 * min, RESUME), UsageEvent("a", start + 20 * min, PAUSE),
        )
        assertEquals(mapOf("a" to 15 * min, "b" to 2 * min), UsageMath.foregroundMillis(events, start, end))
    }

    @Test fun eventsAreSortedBeforeUse() {
        val events = listOf(UsageEvent("a", start + 6 * min, PAUSE), UsageEvent("a", start + 1 * min, RESUME))
        assertEquals(mapOf("a" to 5 * min), UsageMath.foregroundMillis(events, start, end))
    }

    @Test fun appOpenAtWindowStartCountsFromWindowStart() {
        val events = listOf(UsageEvent("a", start + 3 * min, PAUSE))
        assertEquals(mapOf("a" to 3 * min), UsageMath.foregroundMillis(events, start, end))
    }

    @Test fun appStillOpenCountsUntilWindowEnd() {
        val events = listOf(UsageEvent("a", end - 4 * min, RESUME))
        assertEquals(mapOf("a" to 4 * min), UsageMath.foregroundMillis(events, start, end))
    }

    @Test fun screenOffClosesOpenApps() {
        val events = listOf(
            UsageEvent("a", start + 1 * min, RESUME),
            UsageEvent("", start + 5 * min, SCREEN_OFF),
            // A late pause after the screen went off must not be counted again or back-dated.
            UsageEvent("a", start + 30 * min, PAUSE),
            UsageEvent("b", start + 40 * min, PAUSE),
        )
        assertEquals(mapOf("a" to 4 * min), UsageMath.foregroundMillis(events, start, end))
    }

    @Test fun stopClosesButNeverBackDates() {
        val events = listOf(
            UsageEvent("a", start + 2 * min, STOP),
            UsageEvent("b", start + 3 * min, RESUME), UsageEvent("b", start + 4 * min, STOP),
            UsageEvent("b", start + 5 * min, PAUSE),
        )
        assertEquals(mapOf("b" to 1 * min), UsageMath.foregroundMillis(events, start, end))
    }

    @Test fun repeatedResumeDoesNotRestartTheClock() {
        val events = listOf(
            UsageEvent("a", start + 1 * min, RESUME), UsageEvent("a", start + 2 * min, RESUME), UsageEvent("a", start + 4 * min, PAUSE),
        )
        assertEquals(mapOf("a" to 3 * min), UsageMath.foregroundMillis(events, start, end))
    }

    @Test fun eventsOutsideTheWindowAreIgnored() {
        val events = listOf(
            UsageEvent("a", start - 10 * min, RESUME), UsageEvent("a", start - 5 * min, PAUSE),
            UsageEvent("b", end + min, RESUME),
        )
        assertEquals(emptyMap<String, Long>(), UsageMath.foregroundMillis(events, start, end))
    }

    @Test fun noiseDetection() {
        assertTrue(UsageMath.isNoise("com.adone.app", "com.adone.app", null))
        assertTrue(UsageMath.isNoise("com.some.home", "com.adone.app", "com.some.home"))
        assertTrue(UsageMath.isNoise("com.android.systemui", "com.adone.app", null))
        assertTrue(UsageMath.isNoise("com.google.android.apps.nexuslauncher", "com.adone.app", null))
        assertTrue(UsageMath.isNoise("com.android.launcher3", "com.adone.app", null))
        assertFalse(UsageMath.isNoise("com.example.chat", "com.adone.app", "com.some.home"))
        assertEquals(mapOf("x" to 5L), UsageMath.withoutNoise(mapOf("x" to 5L, "me" to 9L, "home" to 3L), "me", "home"))
    }

    @Test fun topAppsSortsFiltersAndLimits() {
        val usage = mapOf("a" to 5 * min, "b" to 30 * min, "c" to 59_000L, "d" to 5 * min)
        assertEquals(
            listOf(AppUsage("b", 30 * min), AppUsage("a", 5 * min), AppUsage("d", 5 * min)),
            UsageMath.topApps(usage),
        )
        assertEquals(listOf(AppUsage("b", 30 * min)), UsageMath.topApps(usage, limit = 1))
        assertEquals(emptyList<AppUsage>(), UsageMath.topApps(emptyMap()))
        assertEquals(40 * min + 59_000L, UsageMath.totalMillis(usage))
        assertEquals(0, UsageMath.minutes(59_999))
        assertEquals(1, UsageMath.minutes(60_000))
        assertEquals(0, UsageMath.minutes(-5))
    }

    @Test fun dailyTotalsSplitAtWindowBoundaries() {
        val day2 = end
        val events = listOf(
            // Spans midnight: 10 minutes in day one, 5 in day two.
            UsageEvent("a", end - 10 * min, RESUME), UsageEvent("a", day2 + 5 * min, PAUSE),
            UsageEvent("noise", day2 + 6 * min, RESUME), UsageEvent("noise", day2 + 9 * min, PAUSE),
        )
        val totals = UsageMath.dailyTotals(events, listOf(start to end, day2 to day2 + 24 * 60 * min)) { it != "noise" }
        assertEquals(listOf(10 * min, 5 * min), totals)
    }

    @Test fun goalValidation() {
        assertNull(UsageMath.validateGoalMinutes("15"))
        assertNull(UsageMath.validateGoalMinutes("1440"))
        assertNotNull(UsageMath.validateGoalMinutes("14"))
        assertNotNull(UsageMath.validateGoalMinutes("1441"))
        assertNotNull(UsageMath.validateGoalMinutes(""))
        assertNotNull(UsageMath.validateGoalMinutes("abc"))
    }

    // ── Focus state machine ──

    private val t0 = 10_000_000L
    private fun session(id: String = "s", startedAt: Long = t0, planned: Int = 25, actual: Int = 0, completed: Boolean = false) =
        FocusInfo(id, startedAt, planned, actual, completed)

    @Test fun statusFollowsStoredFields() {
        assertEquals(FocusStatus.ACTIVE, FocusMachine.status(session(), t0))
        assertEquals(FocusStatus.ACTIVE, FocusMachine.status(session(), t0 + 25 * min - 1))
        assertEquals(FocusStatus.EXPIRED, FocusMachine.status(session(), t0 + 25 * min))
        assertEquals(FocusStatus.COMPLETED, FocusMachine.status(session(actual = 25, completed = true), t0 + min))
        assertEquals(FocusStatus.COMPLETED, FocusMachine.status(session(actual = 0, completed = true), t0 + min))
        assertEquals(FocusStatus.CANCELLED, FocusMachine.status(session(actual = 7), t0 + 8 * min))
    }

    @Test fun activeIsTheMostRecentRunningSession() {
        val now = t0 + 10 * min
        val sessions = listOf(
            session("old", startedAt = t0 - 100 * min),               // expired
            session("done", startedAt = t0 + 5 * min, completed = true),
            session("cancelled", startedAt = t0 + 6 * min, actual = 2),
            session("a", startedAt = t0),
            session("b", startedAt = t0 + 2 * min),
        )
        assertEquals("b", FocusMachine.active(sessions, now)!!.id)
        assertNull(FocusMachine.active(sessions, t0 + 500 * min))
        assertNull(FocusMachine.active(emptyList(), now))
        assertEquals(listOf("old"), FocusMachine.expired(sessions, now).map { it.id })
    }

    @Test fun remainingTimeDerivesFromStartAndPlan() {
        val s = session()
        assertEquals(25 * min, FocusMachine.remainingMillis(s, t0))
        assertEquals(15 * min, FocusMachine.remainingMillis(s, t0 + 10 * min))
        assertEquals(0L, FocusMachine.remainingMillis(s, t0 + 25 * min))
        assertEquals(0L, FocusMachine.remainingMillis(s, t0 + 999 * min))
        // Clock moved backwards: never more than the planned length.
        assertEquals(25 * min, FocusMachine.remainingMillis(s, t0 - 60 * min))
    }

    @Test fun elapsedMinutesAreWholeAndClamped() {
        val s = session()
        assertEquals(0, FocusMachine.elapsedMinutes(s, t0))
        assertEquals(0, FocusMachine.elapsedMinutes(s, t0 + min - 1))
        assertEquals(1, FocusMachine.elapsedMinutes(s, t0 + min))
        assertEquals(12, FocusMachine.elapsedMinutes(s, t0 + 12 * min + 30_000))
        assertEquals(25, FocusMachine.elapsedMinutes(s, t0 + 90 * min))
        assertEquals(0, FocusMachine.elapsedMinutes(s, t0 - 5 * min))
    }

    @Test fun progressRunsFromZeroToOne() {
        val s = session(planned = 10)
        assertEquals(0f, FocusMachine.progress(s, t0), 0.0001f)
        assertEquals(0.5f, FocusMachine.progress(s, t0 + 5 * min), 0.0001f)
        assertEquals(1f, FocusMachine.progress(s, t0 + 20 * min), 0.0001f)
        assertEquals(1f, FocusMachine.progress(session(planned = 0), t0), 0.0001f)
    }

    @Test fun countedMinutesPerStatus() {
        assertEquals(0, FocusMachine.countedMinutes(session(), t0 + 5 * min))                       // running
        assertEquals(25, FocusMachine.countedMinutes(session(), t0 + 30 * min))                     // expired, not yet recorded
        assertEquals(25, FocusMachine.countedMinutes(session(actual = 25, completed = true), t0))
        assertEquals(7, FocusMachine.countedMinutes(session(actual = 7), t0 + 30 * min))             // stopped early
    }

    @Test fun minutesBetweenCountsSessionsStartedInRange() {
        val now = t0 + 1000 * min
        val sessions = listOf(
            session("before", startedAt = t0 - 1, actual = 50, completed = true),
            session("a", startedAt = t0, actual = 25, completed = true),
            session("b", startedAt = t0 + 100 * min, actual = 10),
            session("c", startedAt = t0 + 200 * min, planned = 30),      // expired → 30
            session("running", startedAt = now - min, planned = 30),     // active → 0
        )
        assertEquals(65, FocusMachine.minutesBetween(sessions, t0, now, now))
        assertEquals(0, FocusMachine.minutesBetween(emptyList(), t0, now, now))
    }

    @Test fun plannedMinutesValidation() {
        assertNull(FocusMachine.validatePlanned("1"))
        assertNull(FocusMachine.validatePlanned(" 600 "))
        assertNotNull(FocusMachine.validatePlanned("0"))
        assertNotNull(FocusMachine.validatePlanned("601"))
        assertNotNull(FocusMachine.validatePlanned(""))
        assertNotNull(FocusMachine.validatePlanned("2.5"))
    }

    @Test fun countdownFormatting() {
        assertEquals("25:00", FocusMachine.formatCountdown(25 * min))
        assertEquals("24:59", FocusMachine.formatCountdown(25 * min - 1000))
        assertEquals("00:01", FocusMachine.formatCountdown(1))
        assertEquals("00:00", FocusMachine.formatCountdown(0))
        assertEquals("00:00", FocusMachine.formatCountdown(-500))
        assertEquals("1:05:09", FocusMachine.formatCountdown((65 * 60 + 9) * 1000L))
    }

    // ── Limits ──

    @Test fun limitStatus() {
        val under = Limits.status(45 * min, 60)
        assertFalse(under.exceeded)
        assertEquals(15, under.remainingMinutes)
        assertEquals(0, under.overMinutes)
        assertEquals(0.75f, under.fraction, 0.0001f)

        val reached = Limits.status(60 * min, 60)
        assertTrue(reached.exceeded)
        assertEquals(0, reached.remainingMinutes)
        assertEquals(0, reached.overMinutes)

        val over = Limits.status(72 * min + 30_000, 60)
        assertTrue(over.exceeded)
        assertEquals(12, over.overMinutes)
        assertEquals(1f, over.fraction, 0.0001f)

        val unused = Limits.status(0, 30)
        assertFalse(unused.exceeded)
        assertEquals(30, unused.remainingMinutes)
    }

    @Test fun limitMinutesValidation() {
        assertNull(Limits.validateMinutes("1"))
        assertNull(Limits.validateMinutes("1440"))
        assertNotNull(Limits.validateMinutes("0"))
        assertNotNull(Limits.validateMinutes("1441"))
        assertNotNull(Limits.validateMinutes(" "))
    }
}
