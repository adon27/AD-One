package com.adone.app.feature.relationships

import com.adone.app.core.reminders.Recur
import com.adone.app.feature.relationships.domain.BirthdayInput
import com.adone.app.feature.relationships.domain.PeopleRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

class PeopleRulesTest {
    private val today = LocalDate.of(2026, 11, 20)
    private val todayDay = today.toEpochDay()

    // ── date validity ──

    @Test fun dayMonthValidity() {
        assertTrue(PeopleRules.isValidDayMonth(29, 2))
        assertFalse(PeopleRules.isValidDayMonth(30, 2))
        assertTrue(PeopleRules.isValidDayMonth(31, 12))
        assertFalse(PeopleRules.isValidDayMonth(31, 11))
        assertFalse(PeopleRules.isValidDayMonth(0, 5))
        assertFalse(PeopleRules.isValidDayMonth(10, 0))
        assertFalse(PeopleRules.isValidDayMonth(10, 13))
    }

    @Test fun birthDateValidity() {
        assertTrue(PeopleRules.isValidBirthDate(29, 2, 2024, today))
        assertFalse(PeopleRules.isValidBirthDate(29, 2, 2023, today))
        assertTrue(PeopleRules.isValidBirthDate(20, 11, 2026, today))
        assertFalse(PeopleRules.isValidBirthDate(21, 11, 2026, today))
        assertFalse(PeopleRules.isValidBirthDate(1, 1, 1899, today))
        assertFalse(PeopleRules.isValidBirthDate(1, 1, 2027, today))
        assertFalse(PeopleRules.isValidBirthDate(1, 13, 2000, today))
    }

    @Test fun birthdayFieldsMayAllBeEmpty() {
        assertEquals(Triple(null, null, null), PeopleRules.validateBirthday("", null, "", today))
        assertEquals(BirthdayInput(), PeopleRules.birthdayInput("", null, ""))
    }

    @Test fun dayAndMonthGoTogether() {
        assertNotNull(PeopleRules.validateBirthday("", 5, "", today).first)
        assertNotNull(PeopleRules.validateBirthday("12", null, "", today).second)
        assertNotNull(PeopleRules.validateBirthday("", null, "1990", today).third)
    }

    @Test fun birthdayMustBeARealDate() {
        assertEquals(Triple(null, null, null), PeopleRules.validateBirthday("29", 2, "", today))
        assertNotNull(PeopleRules.validateBirthday("30", 2, "", today).first)
        assertNotNull(PeopleRules.validateBirthday("31", 4, "", today).first)
        assertNotNull(PeopleRules.validateBirthday("0", 4, "", today).first)
        assertEquals(Triple(null, null, null), PeopleRules.validateBirthday("29", 2, "1996", today))
        assertNotNull(PeopleRules.validateBirthday("29", 2, "1997", today).first)
    }

    @Test fun birthYearRange() {
        assertNotNull(PeopleRules.validateBirthday("1", 1, "1899", today).third)
        assertNotNull(PeopleRules.validateBirthday("1", 1, "2027", today).third)
        assertNotNull(PeopleRules.validateBirthday("1", 12, "2026", today).third) // later this year: not born yet
        assertNull(PeopleRules.validateBirthday("20", 11, "2026", today).third)
        assertEquals(BirthdayInput(5, 12, 1990), PeopleRules.birthdayInput(" 5 ", 12, "1990"))
        assertEquals(BirthdayInput(5, 12, null), PeopleRules.birthdayInput("5", 12, ""))
    }

    @Test fun personValidation() {
        val ok = PeopleRules.validatePerson("Asha", "", "", "", null, "", "", today)
        assertTrue(ok.ok)
        val bad = PeopleRules.validatePerson(" ", "12", "nope", "31", 2, "", "0", today)
        assertNotNull(bad.name)
        assertNotNull(bad.phone)
        assertNotNull(bad.email)
        assertNotNull(bad.birthdayDay)
        assertNotNull(bad.keepInTouch)
        assertFalse(bad.ok)
        val full = PeopleRules.validatePerson("Asha Rao", "+91 98765 43210", "asha@example.com", "29", 2, "1996", "30", today)
        assertTrue(full.ok)
        assertNotNull(PeopleRules.validatePerson("A", "", "", "", null, "", "3651", today).keepInTouch)
    }

    // ── next birthday and age ──

    @Test fun nextBirthdayLaterThisYear() {
        assertEquals(LocalDate.of(2026, 12, 5), PeopleRules.nextBirthday(12, 5, today))
        assertEquals(15L, PeopleRules.daysUntilBirthday(12, 5, today))
    }

    @Test fun birthdayTodayCountsAsNext() {
        assertEquals(today, PeopleRules.nextBirthday(11, 20, today))
        assertEquals(0L, PeopleRules.daysUntilBirthday(11, 20, today))
    }

    @Test fun birthdayYesterdayMovesToNextYear() {
        assertEquals(LocalDate.of(2027, 11, 19), PeopleRules.nextBirthday(11, 19, today))
        assertEquals(364L, PeopleRules.daysUntilBirthday(11, 19, today))
    }

    @Test fun leapDayBirthdayFallsOn28FebInCommonYears() {
        assertEquals(LocalDate.of(2027, 2, 28), PeopleRules.nextBirthday(2, 29, today))
        assertEquals(LocalDate.of(2028, 2, 29), PeopleRules.nextBirthday(2, 29, LocalDate.of(2027, 3, 1)))
        assertEquals(LocalDate.of(2028, 2, 29), PeopleRules.nextBirthday(2, 29, LocalDate.of(2028, 2, 29)))
        assertEquals(LocalDate.of(2029, 2, 28), PeopleRules.nextBirthday(2, 29, LocalDate.of(2028, 3, 1)))
        // On 28 Feb of a common year the birthday is today, not next year.
        assertEquals(LocalDate.of(2027, 2, 28), PeopleRules.nextBirthday(2, 29, LocalDate.of(2027, 2, 28)))
    }

    @Test fun ageTurningNeedsTheBirthYear() {
        assertEquals(36, PeopleRules.ageTurning(1990, LocalDate.of(2026, 12, 5)))
        assertEquals(0, PeopleRules.ageTurning(2026, LocalDate.of(2026, 12, 5)))
        assertNull(PeopleRules.ageTurning(null, LocalDate.of(2026, 12, 5)))
        assertNull(PeopleRules.ageTurning(2030, LocalDate.of(2026, 12, 5)))
    }

    @Test fun currentAge() {
        assertEquals(35, PeopleRules.age(1990, 12, 5, today))  // birthday still to come this year
        assertEquals(36, PeopleRules.age(1990, 11, 20, today)) // birthday is today
        assertEquals(36, PeopleRules.age(1990, 1, 1, today))
        assertNull(PeopleRules.age(null, 1, 1, today))
    }

    @Test fun birthdayReminderAnchorStepsThroughLeapYearsCorrectly() {
        val utc = ZoneOffset.UTC
        fun ms(y: Int, m: Int, d: Int, h: Int) = LocalDateTime.of(y, m, d, h, 0).toInstant(utc).toEpochMilli()
        val anchor = PeopleRules.birthdayReminderAnchor(2, 29, utc)
        assertEquals(ms(2000, 2, 29, 9), anchor)
        assertEquals(ms(2027, 2, 28, 9), Recur.nextAfter(anchor, "YEARLY", ms(2026, 11, 20, 10), utc))
        assertEquals(ms(2028, 2, 29, 9), Recur.nextAfter(anchor, "YEARLY", ms(2027, 3, 1, 0), utc))
        // An ordinary birthday earlier today still fires today at 09:00.
        val ordinary = PeopleRules.birthdayReminderAnchor(11, 20, utc)
        assertEquals(ms(2026, 11, 20, 9), Recur.nextAfter(ordinary, "YEARLY", ms(2026, 11, 20, 8), utc))
        assertEquals(ms(2027, 11, 20, 9), Recur.nextAfter(ordinary, "YEARLY", ms(2026, 11, 20, 9), utc))
    }

    // ── keep in touch ──

    @Test fun noIntervalIsNeverOverdue() {
        assertFalse(PeopleRules.isOverdue(null, null, todayDay - 1000, todayDay))
        assertFalse(PeopleRules.isOverdue(0, null, todayDay - 1000, todayDay))
        assertNull(PeopleRules.daysUntilContactDue(null, null, todayDay - 1000, todayDay))
    }

    @Test fun overdueWhenTheIntervalHasElapsedSinceLastInteraction() {
        assertFalse(PeopleRules.isOverdue(30, todayDay - 29, todayDay - 500, todayDay))
        assertTrue(PeopleRules.isOverdue(30, todayDay - 30, todayDay - 500, todayDay))
        assertTrue(PeopleRules.isOverdue(30, todayDay - 45, todayDay - 500, todayDay))
        assertEquals(1L, PeopleRules.daysUntilContactDue(30, todayDay - 29, todayDay - 500, todayDay))
        assertEquals(0L, PeopleRules.daysUntilContactDue(30, todayDay - 30, todayDay - 500, todayDay))
        assertEquals(-15L, PeopleRules.daysUntilContactDue(30, todayDay - 45, todayDay - 500, todayDay))
    }

    @Test fun withoutInteractionsTheClockStartsAtCreation() {
        assertFalse(PeopleRules.isOverdue(7, null, todayDay - 6, todayDay))
        assertTrue(PeopleRules.isOverdue(7, null, todayDay - 7, todayDay))
        assertFalse(PeopleRules.isOverdue(7, null, todayDay, todayDay))
    }

    @Test fun contactTodayResetsTheClock() {
        assertFalse(PeopleRules.isOverdue(1, todayDay, todayDay - 500, todayDay))
        assertEquals(0L, PeopleRules.daysSinceContact(todayDay, todayDay - 500, todayDay))
        assertEquals(0L, PeopleRules.daysSinceContact(todayDay + 3, todayDay, todayDay)) // clock skew never goes negative
    }

    @Test fun interactionDateCannotBeInTheFuture() {
        assertNull(PeopleRules.validateInteractionDate(todayDay, todayDay))
        assertNull(PeopleRules.validateInteractionDate(todayDay - 400, todayDay))
        assertNotNull(PeopleRules.validateInteractionDate(todayDay + 1, todayDay))
        assertNotNull(PeopleRules.validateInteractionDate(null, todayDay))
    }

    // ── search ──

    @Test fun searchMatchesNameRelationPhoneAndEmail() {
        fun m(q: String) = PeopleRules.matches(q, "Asha Rao", "Friend", "+91 98765-43210", "asha@example.com")
        assertTrue(m(""))
        assertTrue(m("  "))
        assertTrue(m("asha"))
        assertTrue(m("RAO"))
        assertTrue(m("friend"))
        assertTrue(m("example.com"))
        assertTrue(m("9876543"))
        assertTrue(m("98765 432"))
        assertFalse(m("zed"))
        assertFalse(m("5550"))
    }

    @Test fun monthNames() {
        assertEquals("January", PeopleRules.monthName(1))
        assertEquals("December", PeopleRules.monthName(12))
        assertEquals("", PeopleRules.monthName(13))
        assertEquals(12, PeopleRules.monthNames.size)
    }
}
