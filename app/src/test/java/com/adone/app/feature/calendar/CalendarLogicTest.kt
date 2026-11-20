package com.adone.app.feature.calendar

import com.adone.app.feature.calendar.domain.CalendarLogic
import com.adone.app.feature.calendar.domain.Occurrence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

class CalendarLogicTest {
    private val utc: ZoneId = ZoneOffset.UTC
    private val hour = 3_600_000L

    private fun ms(y: Int, m: Int, d: Int, h: Int = 0, min: Int = 0, zone: ZoneId = utc) =
        LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant().toEpochMilli()

    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).toEpochDay()

    private fun occ(start: Long, end: Long, allDay: Boolean, recurrence: String, from: Long, to: Long, zone: ZoneId = utc) =
        CalendarLogic.occurrences("e", start, end, allDay, recurrence, from, to, zone)

    // ── event time validation ──

    @Test fun validTimedEventHasNoErrors() {
        assertTrue(CalendarLogic.validateTimes(false, 10, 9 * 60, 10, 10 * 60).ok)
    }

    @Test fun endEqualToStartIsAllowed() {
        assertTrue(CalendarLogic.validateTimes(false, 10, 9 * 60, 10, 9 * 60).ok)
        assertTrue(CalendarLogic.validateTimes(true, 10, null, 10, null).ok)
    }

    @Test fun endTimeBeforeStartOnSameDayIsRejected() {
        val e = CalendarLogic.validateTimes(false, 10, 9 * 60, 10, 9 * 60 - 1)
        assertNull(e.start)
        assertNotNull(e.end)
    }

    @Test fun endDateBeforeStartIsRejected() {
        assertNotNull(CalendarLogic.validateTimes(false, 10, 9 * 60, 9, 23 * 60).end)
        assertNotNull(CalendarLogic.validateTimes(true, 10, null, 9, null).end)
    }

    @Test fun laterDayWithEarlierClockTimeIsValid() {
        assertTrue(CalendarLogic.validateTimes(false, 10, 22 * 60, 11, 60).ok)
    }

    @Test fun missingDatesAndTimesAreReported() {
        val none = CalendarLogic.validateTimes(false, null, null, null, null)
        assertNotNull(none.start)
        assertNotNull(none.end)
        val noTimes = CalendarLogic.validateTimes(false, 10, null, 10, null)
        assertEquals("Pick a start time", noTimes.start)
        assertEquals("Pick an end time", noTimes.end)
    }

    @Test fun allDayIgnoresTimes() {
        assertTrue(CalendarLogic.validateTimes(true, 10, 600, 10, 0).ok)
    }

    @Test fun overlongEventIsRejected() {
        assertTrue(CalendarLogic.validateTimes(true, 0, null, CalendarLogic.MAX_EVENT_DAYS, null).ok)
        assertNotNull(CalendarLogic.validateTimes(true, 0, null, CalendarLogic.MAX_EVENT_DAYS + 1, null).end)
    }

    @Test fun allDayRangeSpansWholeDays() {
        val (start, end) = CalendarLogic.toRange(true, day(2026, 11, 20), 600, day(2026, 11, 21), 30, utc)
        assertEquals(ms(2026, 11, 20), start)
        assertEquals(ms(2026, 11, 22) - 1, end)
    }

    @Test fun timedRangeUsesMinutes() {
        val (start, end) = CalendarLogic.toRange(false, day(2026, 11, 20), 9 * 60 + 30, day(2026, 11, 20), 11 * 60, utc)
        assertEquals(ms(2026, 11, 20, 9, 30), start)
        assertEquals(ms(2026, 11, 20, 11, 0), end)
    }

    @Test fun reminderTriggerSubtractsMinutes() {
        val start = ms(2026, 11, 20, 9, 0)
        assertEquals(start, CalendarLogic.reminderTrigger(start, 0))
        assertEquals(ms(2026, 11, 20, 8, 30), CalendarLogic.reminderTrigger(start, 30))
        assertEquals(ms(2026, 11, 19, 9, 0), CalendarLogic.reminderTrigger(start, 1440))
    }

    // ── occurrence expansion ──

    @Test fun oneOffEventInsideWindow() {
        val start = ms(2026, 11, 20, 9)
        val end = ms(2026, 11, 20, 10)
        assertEquals(listOf(Occurrence("e", start, end)), occ(start, end, false, "NONE", ms(2026, 11, 20), ms(2026, 11, 21)))
    }

    @Test fun oneOffEventOutsideWindow() {
        val start = ms(2026, 11, 20, 9)
        val end = ms(2026, 11, 20, 10)
        assertTrue(occ(start, end, false, "NONE", ms(2026, 11, 21), ms(2026, 11, 22)).isEmpty())
        assertTrue(occ(start, end, false, "NONE", ms(2026, 11, 19), ms(2026, 11, 20)).isEmpty())
    }

    @Test fun oneOffMultiDayEventOverlappingWindowIsIncluded() {
        val start = ms(2026, 11, 10, 9)
        val end = ms(2026, 11, 12, 10)
        assertEquals(1, occ(start, end, false, "NONE", ms(2026, 11, 11), ms(2026, 11, 12)).size)
    }

    @Test fun emptyWindowYieldsNothing() {
        val start = ms(2026, 11, 20, 9)
        assertTrue(occ(start, start + hour, false, "DAILY", ms(2026, 11, 21), ms(2026, 11, 21)).isEmpty())
    }

    @Test fun dailyEventExpandsAndKeepsDuration() {
        val start = ms(2026, 11, 16, 9)
        val end = ms(2026, 11, 16, 10, 30)
        val list = occ(start, end, false, "DAILY", ms(2026, 11, 18), ms(2026, 11, 21))
        assertEquals(listOf(ms(2026, 11, 18, 9), ms(2026, 11, 19, 9), ms(2026, 11, 20, 9)), list.map { it.start })
        assertTrue(list.all { it.end - it.start == 90 * 60_000L })
    }

    @Test fun recurringEventDoesNotOccurBeforeItsFirstDate() {
        val start = ms(2026, 11, 20, 9)
        assertTrue(occ(start, start + hour, false, "DAILY", ms(2026, 11, 1), ms(2026, 11, 20)).isEmpty())
        assertEquals(1, occ(start, start + hour, false, "DAILY", ms(2026, 11, 1), ms(2026, 11, 21)).size)
    }

    @Test fun weeklyEventOccursOncePerWeek() {
        val start = ms(2026, 11, 2, 18) // a Monday
        val list = occ(start, start + hour, false, "WEEKLY", ms(2026, 11, 1), ms(2026, 12, 1))
        assertEquals(listOf(2, 9, 16, 23, 30).map { ms(2026, 11, it, 18) }, list.map { it.start })
    }

    @Test fun monthlyEventOnThe31stClampsWithoutDrifting() {
        val start = ms(2027, 1, 31, 10)
        val feb = occ(start, start + hour, false, "MONTHLY", ms(2027, 2, 1), ms(2027, 3, 1))
        assertEquals(listOf(ms(2027, 2, 28, 10)), feb.map { it.start })
        val march = occ(start, start + hour, false, "MONTHLY", ms(2027, 3, 1), ms(2027, 4, 1))
        assertEquals(listOf(ms(2027, 3, 31, 10)), march.map { it.start })
    }

    @Test fun yearlyEventOccursOnceAYear() {
        val start = ms(2020, 6, 15, 8)
        val list = occ(start, start + hour, false, "YEARLY", ms(2026, 1, 1), ms(2028, 1, 1))
        assertEquals(listOf(ms(2026, 6, 15, 8), ms(2027, 6, 15, 8)), list.map { it.start })
    }

    @Test fun occurrenceThatStartedBeforeTheWindowButReachesIntoItIsIncluded() {
        // 23:00 → 01:00 every day; the one that began on the 17th is still running at the start of the 18th.
        val start = ms(2026, 11, 16, 23)
        val end = ms(2026, 11, 17, 1)
        val list = occ(start, end, false, "DAILY", ms(2026, 11, 18), ms(2026, 11, 19))
        assertEquals(listOf(ms(2026, 11, 17, 23), ms(2026, 11, 18, 23)), list.map { it.start })
    }

    @Test fun allDayRecurringEventKeepsWholeDaysAcrossDst() {
        val berlin = ZoneId.of("Europe/Berlin") // clocks go forward on 28 March 2027
        val (start, end) = CalendarLogic.toRange(true, day(2027, 3, 26), 0, day(2027, 3, 26), 0, berlin)
        val list = occ(start, end, true, "DAILY", ms(2027, 3, 28, zone = berlin), ms(2027, 3, 30, zone = berlin), berlin)
        assertEquals(2, list.size)
        assertEquals(ms(2027, 3, 28, zone = berlin), list[0].start)
        assertEquals(ms(2027, 3, 29, zone = berlin) - 1, list[0].end)
        assertEquals(ms(2027, 3, 30, zone = berlin) - 1, list[1].end)
    }

    @Test fun twoDayAllDayWeeklyEventKeepsItsSpan() {
        val (start, end) = CalendarLogic.toRange(true, day(2026, 11, 7), 0, day(2026, 11, 8), 0, utc) // Sat + Sun
        val list = occ(start, end, true, "WEEKLY", ms(2026, 11, 14), ms(2026, 11, 16))
        assertEquals(1, list.size)
        assertEquals(day(2026, 11, 14)..day(2026, 11, 15), CalendarLogic.daysCovered(list[0], utc))
    }

    @Test fun unknownRecurrenceIsTreatedAsOneOff() {
        val start = ms(2026, 11, 20, 9)
        assertEquals(1, occ(start, start + hour, false, "FORTNIGHTLY", ms(2026, 11, 1), ms(2026, 12, 31)).size)
    }

    // ── days and grouping ──

    @Test fun timedEventEndingAtMidnightDoesNotCountTheNextDay() {
        val o = Occurrence("e", ms(2026, 11, 20, 22), ms(2026, 11, 21, 0))
        assertEquals(day(2026, 11, 20)..day(2026, 11, 20), CalendarLogic.daysCovered(o, utc))
    }

    @Test fun zeroLengthEventCoversItsDay() {
        val o = Occurrence("e", ms(2026, 11, 20, 0), ms(2026, 11, 20, 0))
        assertEquals(day(2026, 11, 20)..day(2026, 11, 20), CalendarLogic.daysCovered(o, utc))
    }

    @Test fun groupByDayListsMultiDayEventsOnEveryDayInRange() {
        val long = Occurrence("long", ms(2026, 11, 19, 20), ms(2026, 11, 22, 8))
        val late = Occurrence("late", ms(2026, 11, 20, 15), ms(2026, 11, 20, 16))
        val early = Occurrence("early", ms(2026, 11, 20, 7), ms(2026, 11, 20, 8))
        val grouped = CalendarLogic.groupByDay(listOf(late, long, early), day(2026, 11, 20), day(2026, 11, 21), utc)
        assertEquals(setOf(day(2026, 11, 20), day(2026, 11, 21)), grouped.keys)
        assertEquals(listOf("long", "early", "late"), grouped[day(2026, 11, 20)]!!.map { it.eventId })
        assertEquals(listOf("long"), grouped[day(2026, 11, 21)]!!.map { it.eventId })
    }

    @Test fun groupByDayOfNothingIsEmpty() {
        assertTrue(CalendarLogic.groupByDay(emptyList(), 0, 10, utc).isEmpty())
    }

    // ── month grid ──

    @Test fun monthGridStartsOnMonday() {
        // 1 November 2026 is a Sunday: six leading blanks, six weeks.
        val grid = CalendarLogic.monthGrid(YearMonth.of(2026, 11))
        assertEquals(6, grid.size)
        assertTrue(grid.all { it.size == 7 })
        assertEquals(listOf(null, null, null, null, null, null, day(2026, 11, 1)), grid[0])
        assertEquals(day(2026, 11, 2), grid[1][0])
        assertEquals(day(2026, 11, 30), grid[5][0])
        assertEquals(30, grid.flatten().count { it != null })
    }

    @Test fun monthGridWithoutPadding() {
        // February 2027 starts on a Monday and has 28 days: exactly four full weeks.
        val grid = CalendarLogic.monthGrid(YearMonth.of(2027, 2))
        assertEquals(4, grid.size)
        assertFalse(grid.flatten().any { it == null })
        assertEquals(day(2027, 2, 1), grid[0][0])
        assertEquals(day(2027, 2, 28), grid[3][6])
    }

    @Test fun monthGridLeapFebruary() {
        val grid = CalendarLogic.monthGrid(YearMonth.of(2028, 2))
        assertEquals(29, grid.flatten().count { it != null })
        assertEquals(day(2028, 2, 29), grid.flatten().last { it != null })
    }

    @Test fun markerDescriptionCountsEventsAndTasks() {
        assertEquals("nothing scheduled", CalendarLogic.dayMarkerDescription(0, 0))
        assertEquals("1 event", CalendarLogic.dayMarkerDescription(1, 0))
        assertEquals("2 events, 1 task due", CalendarLogic.dayMarkerDescription(2, 1))
        assertEquals("3 tasks due", CalendarLogic.dayMarkerDescription(0, 3))
    }

    @Test fun reminderLabels() {
        assertEquals("None", CalendarLogic.reminderLabel(null))
        assertEquals("At time of event", CalendarLogic.reminderLabel(0))
        assertEquals("10 minutes before", CalendarLogic.reminderLabel(10))
        assertEquals("1 day before", CalendarLogic.reminderLabel(1440))
        assertEquals(listOf(null, 0, 10, 30, 60, 1440), CalendarLogic.reminderOptions)
    }
}
