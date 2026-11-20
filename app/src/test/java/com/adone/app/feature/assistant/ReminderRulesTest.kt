package com.adone.app.feature.assistant

import com.adone.app.feature.assistant.domain.ReminderRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderRulesTest {
    private val today = 20_000L
    private val nowMinute = 10 * 60

    private fun validate(title: String = "Call", day: Long? = today, minute: Int? = nowMinute + 1, repeat: String = "NONE", active: Boolean = true) =
        ReminderRules.validate(title, day, minute, repeat, today, nowMinute, active)

    @Test fun validFutureReminder() {
        assertTrue(validate().ok)
        assertTrue(validate(day = today + 1, minute = 0).ok)
    }

    @Test fun titleIsRequiredAndCapped() {
        assertNotNull(validate(title = "").title)
        assertNotNull(validate(title = "   ").title)
        assertNull(validate(title = "x".repeat(ReminderRules.MAX_TITLE)).title)
        assertNotNull(validate(title = "x".repeat(ReminderRules.MAX_TITLE + 1)).title)
    }

    @Test fun dateAndTimeAreRequired() {
        val e = validate(day = null, minute = null)
        assertEquals("Pick a date", e.date)
        assertEquals("Pick a time", e.time)
        assertFalse(e.ok)
        assertNotNull(validate(minute = 1440).time)
    }

    @Test fun oneOffReminderMustBeInTheFuture() {
        assertEquals("Pick a time in the future", validate(minute = nowMinute).time)
        assertNotNull(validate(minute = nowMinute - 1).time)
        assertNotNull(validate(day = today - 1, minute = 23 * 60).time)
        assertNull(validate(minute = nowMinute + 1).time)
    }

    @Test fun repeatingReminderMayStartInThePast() {
        assertTrue(validate(day = today - 30, minute = 0, repeat = "DAILY").ok)
        assertTrue(validate(day = today, minute = nowMinute, repeat = "YEARLY").ok)
    }

    @Test fun completedReminderKeepsItsPastTime() {
        assertTrue(validate(day = today - 1, minute = 0, active = false).ok)
    }

    @Test fun isFutureIsStrict() {
        assertTrue(ReminderRules.isFuture(today, nowMinute + 1, today, nowMinute))
        assertFalse(ReminderRules.isFuture(today, nowMinute, today, nowMinute))
        assertTrue(ReminderRules.isFuture(today + 1, 0, today, nowMinute))
        assertFalse(ReminderRules.isFuture(today - 1, 1439, today, nowMinute))
    }

    @Test fun reopeningNeedsAFutureTimeUnlessItRepeats() {
        assertTrue(ReminderRules.canReopenDirectly(triggerAt = 2000, repeat = "NONE", now = 1000))
        assertFalse(ReminderRules.canReopenDirectly(triggerAt = 1000, repeat = "NONE", now = 1000))
        assertFalse(ReminderRules.canReopenDirectly(triggerAt = 500, repeat = "NONE", now = 1000))
        assertTrue(ReminderRules.canReopenDirectly(triggerAt = 500, repeat = "WEEKLY", now = 1000))
    }

    @Test fun inboxTextIsRequiredAndCapped() {
        assertNotNull(ReminderRules.validateInboxText(""))
        assertNotNull(ReminderRules.validateInboxText("  \n "))
        assertNull(ReminderRules.validateInboxText("idea"))
        assertNull(ReminderRules.validateInboxText("x".repeat(ReminderRules.MAX_INBOX)))
        assertNotNull(ReminderRules.validateInboxText("x".repeat(ReminderRules.MAX_INBOX + 1)))
    }

    @Test fun shortTextBecomesTheTitleOnly() {
        assertEquals("Buy milk" to "", ReminderRules.titleAndNotes("  Buy milk  "))
    }

    @Test fun longTextIsCutForTheTitleAndKeptInFullAsNotes() {
        val text = "word ".repeat(60).trim()
        val (title, notes) = ReminderRules.titleAndNotes(text)
        assertTrue(title.length <= ReminderRules.MAX_TITLE)
        assertTrue(text.startsWith(title))
        assertEquals(text, notes)
    }

    @Test fun multiLineTextUsesTheFirstLineAsTitle() {
        val (title, notes) = ReminderRules.titleAndNotes("Plan trip\n- book flights\n- hotel")
        assertEquals("Plan trip", title)
        assertEquals("Plan trip\n- book flights\n- hotel", notes)
    }

    @Test fun blankTextGivesBlankTitle() {
        assertEquals("" to "", ReminderRules.titleAndNotes("   "))
    }
}
