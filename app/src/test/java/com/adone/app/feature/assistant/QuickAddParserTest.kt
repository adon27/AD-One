package com.adone.app.feature.assistant

import com.adone.app.feature.assistant.domain.QuickAddParser
import com.adone.app.feature.assistant.domain.QuickAddResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale

class QuickAddParserTest {
    // Friday 20 November 2026, 10:00.
    private val now = LocalDateTime.of(2026, 11, 20, 10, 0)

    private fun parse(text: String, at: LocalDateTime = now) = QuickAddParser.parse(text, at)

    private fun parsed(text: String, at: LocalDateTime = now): QuickAddResult.Parsed {
        val result = parse(text, at)
        assertTrue("Expected a parsed reminder for \"$text\" but got $result", result is QuickAddResult.Parsed)
        return result as QuickAddResult.Parsed
    }

    private fun assertParsed(text: String, title: String, dateTime: LocalDateTime, repeat: String = "NONE", rolled: Boolean = false) {
        val p = parsed(text)
        assertEquals(title, p.title)
        assertEquals(dateTime, p.dateTime)
        assertEquals(repeat, p.repeat)
        assertEquals(rolled, p.rolledToTomorrow)
    }

    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int = 0) = LocalDateTime.of(y, m, d, h, min)

    // ── the examples from the product brief ──

    @Test fun tomorrowWithPmTime() = assertParsed("call mom tomorrow 6pm", "call mom", at(2026, 11, 21, 18))

    @Test fun dayMonthWithAtTime() = assertParsed("pay rent on 5 dec at 9:30", "pay rent", at(2026, 12, 5, 9, 30))

    @Test fun inHours() = assertParsed("in 2 hours stretch", "stretch", at(2026, 11, 20, 12))

    @Test fun inMinutes() = assertParsed("in 45 min check oven", "check oven", at(2026, 11, 20, 10, 45))

    @Test fun everyDayRollsToTomorrowWhenTimeHasPassed() =
        assertParsed("every day 7am vitamins", "vitamins", at(2026, 11, 21, 7), repeat = "DAILY", rolled = true)

    @Test fun everyWeekdayStartsOnTheNextSuchDay() =
        assertParsed("every monday 9am standup", "standup", at(2026, 11, 23, 9), repeat = "WEEKLY")

    @Test fun numericDateIsDayFirst() = assertParsed("dentist 14/12 15:00", "dentist", at(2026, 12, 14, 15))

    @Test fun todayWith24HourTime() = assertParsed("today 18:30 gym", "gym", at(2026, 11, 20, 18, 30))

    // ── bare times ──

    @Test fun bareTimeStillAheadStaysToday() = assertParsed("6pm run", "run", at(2026, 11, 20, 18))

    @Test fun bareTimeAlreadyPassedRollsToTomorrowAndSaysSo() {
        val p = parsed("6am run")
        assertEquals(at(2026, 11, 21, 6), p.dateTime)
        assertTrue(p.rolledToTomorrow)
        assertTrue(QuickAddParser.describe(p, now, Locale.US).contains("set for tomorrow"))
    }

    @Test fun bareTimeEqualToNowRollsToTomorrow() {
        val p = parsed("10:00 standup")
        assertEquals(at(2026, 11, 21, 10), p.dateTime)
        assertTrue(p.rolledToTomorrow)
    }

    @Test fun explicitTodayInThePastIsRejectedNotGuessed() {
        val result = parse("today 8am gym")
        assertTrue(result is QuickAddResult.Invalid)
        assertEquals("That time has already passed today.", (result as QuickAddResult.Invalid).reason)
    }

    // ── time formats ──

    @Test fun timeFormats() {
        assertEquals(at(2026, 11, 20, 18, 30), parsed("meeting 6:30 pm").dateTime)
        assertEquals(at(2026, 11, 20, 18, 30), parsed("meeting 6.30pm").dateTime)
        assertEquals(at(2026, 11, 20, 18, 30), parsed("meeting 6:30PM").dateTime)
        assertEquals(at(2026, 11, 20, 18, 0), parsed("meeting 6 p.m.").dateTime)
        assertEquals(at(2026, 11, 20, 15, 0), parsed("meeting at 15").dateTime)
        assertEquals(at(2026, 11, 20, 12, 0), parsed("lunch 12pm").dateTime)
        assertEquals(at(2026, 11, 20, 12, 0), parsed("lunch at noon").dateTime)
        assertEquals(at(2026, 11, 20, 23, 59), parsed("log off 23:59").dateTime)
    }

    @Test fun midnightAnd12amAreTheStartOfTheDay() {
        assertEquals(at(2026, 11, 21, 0, 0), parsed("wake 12am").dateTime)
        assertEquals(at(2026, 11, 21, 0, 0), parsed("backup at midnight").dateTime)
    }

    @Test fun atIsRemovedFromTheTitle() {
        assertEquals("lunch", parsed("lunch at noon").title)
        assertEquals("meeting", parsed("meeting at 15").title)
        assertEquals("meeting", parsed("meeting @ 6pm").title)
    }

    @Test fun impossibleTimesAreNotTimes() {
        assertTrue(parse("25:00 nothing") is QuickAddResult.NoTime)
        assertTrue(parse("call at 9:75") is QuickAddResult.NoTime)
        assertTrue(parse("13pm call") is QuickAddResult.NoTime)
    }

    @Test fun plainNumbersAreNotTimes() {
        val result = parse("buy 2 apples")
        assertTrue(result is QuickAddResult.NoTime)
        assertEquals("buy 2 apples", (result as QuickAddResult.NoTime).title)
    }

    // ── relative offsets ──

    @Test fun relativeOffsets() {
        assertEquals(at(2026, 11, 20, 11, 0), parsed("remind me to water plants in an hour").dateTime)
        assertEquals("water plants", parsed("remind me to water plants in an hour").title)
        assertEquals(at(2026, 11, 20, 10, 30), parsed("in half an hour call back").dateTime)
        assertEquals(at(2026, 11, 20, 10, 5), parsed("tea in 5m").dateTime)
        assertEquals(at(2026, 11, 20, 13, 0), parsed("in 3h leave").dateTime)
        assertEquals(at(2026, 11, 21, 10, 0), parsed("in 24 hours check dough").dateTime)
    }

    @Test fun relativeOffsetDropsSeconds() {
        val p = parsed("in 45 min check oven", LocalDateTime.of(2026, 11, 20, 10, 0, 42))
        assertEquals(at(2026, 11, 20, 10, 45), p.dateTime)
    }

    @Test fun relativeDaysNeedATime() {
        assertEquals(at(2026, 11, 23, 9), parsed("in 3 days 9am renew passport").dateTime)
        assertEquals(at(2026, 11, 27, 9), parsed("in a week 9am review").dateTime)
        val noTime = parse("in 3 days renew passport")
        assertTrue(noTime is QuickAddResult.NoTime)
        assertEquals(LocalDate.of(2026, 11, 23), (noTime as QuickAddResult.NoTime).date)
        assertEquals("renew passport", noTime.title)
    }

    @Test fun zeroOffsetIsIgnored() {
        assertTrue(parse("in 0 minutes go") is QuickAddResult.NoTime)
    }

    // ── dates ──

    @Test fun dateFormats() {
        assertEquals(at(2026, 12, 5, 18), parsed("dec 5 6pm party").dateTime)
        assertEquals(at(2026, 12, 5, 18), parsed("party 5th december 6pm").dateTime)
        assertEquals(at(2027, 3, 1, 9), parsed("renew 1 march 2027 9am").dateTime)
        assertEquals(at(2026, 12, 24, 20), parsed("2026-12-24 20:00 dinner").dateTime)
        assertEquals(at(2026, 12, 24, 20), parsed("dinner 24-12-2026 20:00").dateTime)
        assertEquals(at(2027, 1, 2, 8), parsed("flight 2/1/27 8am").dateTime)
    }

    @Test fun dateWithoutYearThatHasPassedMovesToNextYearAndSaysSo() {
        val p = parsed("5 jan 10am taxes")
        assertEquals(at(2027, 1, 5, 10), p.dateTime)
        assertEquals("set for 2027", p.notice)
        assertTrue(QuickAddParser.describe(p, now, Locale.US).contains("2027"))
    }

    @Test fun twentyNinthOfFebruaryWaitsForALeapYear() {
        val p = parsed("birthday 29 feb 9am")
        assertEquals(at(2028, 2, 29, 9), p.dateTime)
    }

    @Test fun impossibleDatesAreRejected() {
        assertTrue(parse("dentist 31/02 15:00") is QuickAddResult.Invalid)
        assertTrue(parse("dentist 31 nov 15:00") is QuickAddResult.Invalid)
        assertTrue(parse("dentist 29/02/2027 15:00") is QuickAddResult.Invalid)
        assertTrue(parse("dentist 10/13 15:00") is QuickAddResult.Invalid)
    }

    @Test fun explicitPastDateIsRejected() {
        val result = parse("dentist 14/12/2025 15:00")
        assertTrue(result is QuickAddResult.Invalid)
        assertEquals("That date is in the past.", (result as QuickAddResult.Invalid).reason)
    }

    @Test fun weekdays() {
        assertEquals(at(2026, 11, 21, 10), parsed("meet sam on sat 10am").dateTime)
        assertEquals("meet sam", parsed("meet sam on sat 10am").title)
        assertEquals(at(2026, 11, 20, 17), parsed("friday 5pm review").dateTime)
        assertEquals(at(2026, 11, 27, 17), parsed("next friday 5pm review").dateTime)
        assertEquals(at(2026, 11, 25, 8), parsed("Wednesday 8am bins").dateTime)
    }

    @Test fun weekdayTodayWithPassedTimeMovesAWeekAndSaysSo() {
        val p = parsed("friday 9am review")
        assertEquals(at(2026, 11, 27, 9), p.dateTime)
        assertNotNull(p.notice)
        assertFalse(p.rolledToTomorrow)
    }

    @Test fun shortWeekdayNamesInsideSentencesAreNotDates() {
        val p = parsed("the cat sat on the mat 5pm")
        assertEquals("the cat sat on the mat", p.title)
        assertEquals(at(2026, 11, 20, 17), p.dateTime)
    }

    @Test fun monthNamesAloneAreNotDates() {
        val p = parsed("ask may about march 5pm")
        assertEquals("ask may about march", p.title)
        assertEquals(at(2026, 11, 20, 17), p.dateTime)
    }

    // ── repetition ──

    @Test fun repeatWords() {
        assertEquals("WEEKLY", parsed("weekly 8pm take bins out").repeat)
        assertEquals("take bins out", parsed("weekly 8pm take bins out").title)
        assertEquals("MONTHLY", parsed("every month 1 dec 9am pay rent").repeat)
        assertEquals(at(2026, 12, 1, 9), parsed("every month 1 dec 9am pay rent").dateTime)
        assertEquals("YEARLY", parsed("yearly 3 jun 9am anniversary").repeat)
        assertEquals("DAILY", parsed("daily 9pm journal").repeat)
        assertEquals(at(2026, 11, 20, 21), parsed("daily 9pm journal").dateTime)
    }

    @Test fun everyShortWeekday() {
        val p = parsed("every fri 6pm drinks")
        assertEquals("WEEKLY", p.repeat)
        assertEquals(at(2026, 11, 20, 18), p.dateTime)
        assertEquals("drinks", p.title)
    }

    // ── nothing understood / incomplete ──

    @Test fun textWithoutAnyTimeGoesToTheInboxOffer() {
        val result = parse("buy milk")
        assertTrue(result is QuickAddResult.NoTime)
        result as QuickAddResult.NoTime
        assertEquals("buy milk", result.title)
        assertNull(result.date)
        assertEquals("NONE", result.repeat)
    }

    @Test fun dateWithoutTimeIsNotGuessed() {
        val result = parse("call mom tomorrow")
        assertTrue(result is QuickAddResult.NoTime)
        result as QuickAddResult.NoTime
        assertEquals("call mom", result.title)
        assertEquals(LocalDate.of(2026, 11, 21), result.date)
    }

    @Test fun repeatWithoutTimeIsNotGuessed() {
        val result = parse("every monday standup")
        assertTrue(result is QuickAddResult.NoTime)
        result as QuickAddResult.NoTime
        assertEquals("WEEKLY", result.repeat)
        assertEquals(LocalDate.of(2026, 11, 23), result.date)
    }

    @Test fun blankInputIsInvalid() {
        assertTrue(parse("") is QuickAddResult.Invalid)
        assertTrue(parse("   ") is QuickAddResult.Invalid)
    }

    @Test fun timeWithoutATitleIsInvalid() {
        assertTrue(parse("tomorrow 6pm") is QuickAddResult.Invalid)
        assertTrue(parse("in 5 minutes") is QuickAddResult.Invalid)
    }

    @Test fun titleKeepsItsCaseAndIsCapped() {
        assertEquals("Call Dr. Rao", parsed("Call Dr. Rao tomorrow 6pm").title)
        val long = "x".repeat(300)
        assertEquals(QuickAddParser.MAX_TITLE, parsed("$long tomorrow 6pm").title.length)
    }

    @Test fun sameInputAndClockAlwaysGiveTheSameResult() {
        assertEquals(parse("call mom tomorrow 6pm"), parse("call mom tomorrow 6pm"))
    }

    // ── preview text ──

    private fun describe(text: String) = QuickAddParser.describe(parsed(text), now, Locale.US).replace(' ', ' ')

    @Test fun previewText() {
        assertEquals("Tomorrow, 6:00 PM · once", describe("call mom tomorrow 6pm"))
        assertEquals("Today, 6:30 PM · once", describe("today 18:30 gym"))
        assertEquals("Mon, 23 Nov, 9:00 AM · every week", describe("every monday 9am standup"))
        assertEquals("Tue, 5 Jan 2027, 10:00 AM · once · set for 2027", describe("5 jan 10am taxes"))
        assertEquals(
            "Tomorrow, 7:00 AM · every day · that time has already passed today, so it is set for tomorrow",
            describe("every day 7am vitamins"),
        )
    }

    @Test fun repeatLabels() {
        assertEquals("once", QuickAddParser.repeatLabel("NONE"))
        assertEquals("every day", QuickAddParser.repeatLabel("DAILY"))
        assertEquals("every week", QuickAddParser.repeatLabel("WEEKLY"))
        assertEquals("every month", QuickAddParser.repeatLabel("MONTHLY"))
        assertEquals("every year", QuickAddParser.repeatLabel("YEARLY"))
    }

    @Test fun yesterdayIsRejectedAndNeverBecomesPartOfTheTitle() {
        val result = parse("yesterday 5pm past thing")
        assertTrue("got $result", result is QuickAddResult.Invalid)
    }
}
