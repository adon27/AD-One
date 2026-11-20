package com.adone.app.feature.travel

import com.adone.app.feature.travel.domain.TripLogic
import com.adone.app.feature.travel.domain.TripPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class TripLogicTest {
    private val start = LocalDate.of(2026, 12, 10).toEpochDay()
    private val end = start + 4 // five-day trip

    // ── Status ──

    @Test fun upcomingCountsDaysUntilStart() {
        val s = TripLogic.status(start, end, start - 10)
        assertEquals(TripPhase.UPCOMING, s.phase)
        assertEquals(10, s.daysUntilStart)
        assertEquals(5, s.totalDays)
        assertEquals("Starts in 10 days", TripLogic.statusText(s))
    }

    @Test fun dayBeforeIsTomorrow() {
        val s = TripLogic.status(start, end, start - 1)
        assertEquals(TripPhase.UPCOMING, s.phase)
        assertEquals(1, s.daysUntilStart)
        assertEquals("Starts tomorrow", TripLogic.statusText(s))
    }

    @Test fun ongoingFromFirstToLastDayInclusive() {
        val first = TripLogic.status(start, end, start)
        assertEquals(TripPhase.ONGOING, first.phase)
        assertEquals(1, first.dayNumber)
        assertEquals(0, first.daysUntilStart)
        val last = TripLogic.status(start, end, end)
        assertEquals(TripPhase.ONGOING, last.phase)
        assertEquals(5, last.dayNumber)
        assertEquals("Ongoing · day 5 of 5", TripLogic.statusText(last))
    }

    @Test fun pastAfterEndDate() {
        val s = TripLogic.status(start, end, end + 1)
        assertEquals(TripPhase.PAST, s.phase)
        assertEquals("Ended", TripLogic.statusText(s))
    }

    @Test fun singleDayTrip() {
        assertEquals(TripPhase.ONGOING, TripLogic.status(start, start, start).phase)
        assertEquals(1, TripLogic.status(start, start, start).totalDays)
        assertEquals(TripPhase.PAST, TripLogic.status(start, start, start + 1).phase)
    }

    @Test fun endBeforeStartIsTreatedAsSingleDay() {
        val s = TripLogic.status(start, start - 3, start)
        assertEquals(TripPhase.ONGOING, s.phase)
        assertEquals(1, s.totalDays)
    }

    // ── Dates ──

    @Test fun endDateMustNotPrecedeStart() {
        assertNull(TripLogic.endDateError(start, start))
        assertNull(TripLogic.endDateError(start, end))
        assertNotNull(TripLogic.endDateError(start, start - 1))
        assertNotNull(TripLogic.endDateError(start, null))
        assertNull(TripLogic.endDateError(null, end))
    }

    @Test fun itineraryDatesMustFallInsideTheTrip() {
        assertTrue(TripLogic.inRange(start, start, end))
        assertTrue(TripLogic.inRange(end, start, end))
        assertFalse(TripLogic.inRange(start - 1, start, end))
        assertFalse(TripLogic.inRange(end + 1, start, end))
    }

    @Test fun reminderIsTheDayBefore() {
        assertEquals(start - 1, TripLogic.reminderDay(start))
        assertEquals(540, TripLogic.REMINDER_MINUTE)
    }

    // ── Budget ──

    @Test fun budgetRemaining() {
        val b = TripLogic.budget(2000_00, 750_00)
        assertTrue(b.hasBudget)
        assertFalse(b.over)
        assertEquals(1250_00, b.remainingMinor)
        assertEquals(0.375f, b.fraction, 0.0001f)
    }

    @Test fun budgetExactlySpentIsNotOver() {
        val b = TripLogic.budget(500_00, 500_00)
        assertFalse(b.over)
        assertEquals(0, b.remainingMinor)
        assertEquals(1f, b.fraction, 0.0001f)
    }

    @Test fun budgetOverspent() {
        val b = TripLogic.budget(500_00, 620_00)
        assertTrue(b.over)
        assertEquals(-120_00, b.remainingMinor)
        assertEquals(1f, b.fraction, 0.0001f)
    }

    @Test fun noBudgetIsNeverOver() {
        val b = TripLogic.budget(0, 900_00)
        assertFalse(b.hasBudget)
        assertFalse(b.over)
        assertEquals(0f, b.fraction, 0.0001f)
        assertFalse(TripLogic.budget(0, 0).over)
    }

    // ── Packing ──

    @Test fun packingProgressCountsPackedItems() {
        val p = TripLogic.packing(listOf(true, false, true, false))
        assertEquals(2, p.packed)
        assertEquals(4, p.total)
        assertEquals(0.5f, p.fraction, 0.0001f)
        assertFalse(p.complete)
    }

    @Test fun emptyPackingListIsNotComplete() {
        val p = TripLogic.packing(emptyList())
        assertEquals(0, p.total)
        assertEquals(0f, p.fraction, 0.0001f)
        assertFalse(p.complete)
    }

    @Test fun fullyPackedIsComplete() {
        val p = TripLogic.packing(listOf(true, true))
        assertEquals(1f, p.fraction, 0.0001f)
        assertTrue(p.complete)
    }
}
