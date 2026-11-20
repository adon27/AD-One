package com.adone.app.feature.vehicle

import com.adone.app.feature.vehicle.domain.DocRules
import com.adone.app.feature.vehicle.domain.DocState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class DocRulesTest {
    private val today = LocalDate.of(2026, 11, 20).toEpochDay()

    @Test fun validOutsideTheReminderWindow() {
        val s = DocRules.status(today + 16, 15, today)
        assertEquals(DocState.VALID, s.state)
        assertEquals(16, s.daysLeft)
        assertEquals("Valid · 16 days left", DocRules.statusText(s))
    }

    @Test fun expiringSoonAtTheWindowBoundary() {
        val s = DocRules.status(today + 15, 15, today)
        assertEquals(DocState.EXPIRING_SOON, s.state)
        assertEquals("Expiring soon · 15 days left", DocRules.statusText(s))
    }

    @Test fun expiryDayItselfIsStillNotExpired() {
        val s = DocRules.status(today, 15, today)
        assertEquals(DocState.EXPIRING_SOON, s.state)
        assertEquals(0, s.daysLeft)
        assertEquals("Expires today", DocRules.statusText(s))
        assertEquals("Expires tomorrow", DocRules.statusText(DocRules.status(today + 1, 15, today)))
    }

    @Test fun expiredTheDayAfter() {
        val yesterday = DocRules.status(today - 1, 15, today)
        assertEquals(DocState.EXPIRED, yesterday.state)
        assertEquals("Expired yesterday", DocRules.statusText(yesterday))
        val old = DocRules.status(today - 40, 15, today)
        assertEquals(DocState.EXPIRED, old.state)
        assertEquals("Expired 40 days ago", DocRules.statusText(old))
    }

    @Test fun zeroOrNegativeReminderWindow() {
        assertEquals(DocState.VALID, DocRules.status(today + 1, 0, today).state)
        assertEquals(DocState.EXPIRING_SOON, DocRules.status(today, 0, today).state)
        assertEquals(DocState.VALID, DocRules.status(today + 1, -5, today).state)
    }

    @Test fun reminderDayIsExpiryMinusWindow() {
        assertEquals(today + 85, DocRules.reminderDay(today + 100, 15))
        assertEquals(today + 100, DocRules.reminderDay(today + 100, 0))
        assertEquals(today + 100, DocRules.reminderDay(today + 100, -3))
        assertEquals(today + 100 - 365, DocRules.reminderDay(today + 100, 9999))
        assertEquals(540, DocRules.REMINDER_MINUTE)
    }

    @Test fun yearIsOptionalButRangeChecked() {
        assertNull(DocRules.yearError("", 2026))
        assertNull(DocRules.yearError(" 2019 ", 2026))
        assertNull(DocRules.yearError("1900", 2026))
        assertNull(DocRules.yearError("2027", 2026))
        assertNotNull(DocRules.yearError("1899", 2026))
        assertNotNull(DocRules.yearError("2028", 2026))
        assertNotNull(DocRules.yearError("20x6", 2026))
    }
}
