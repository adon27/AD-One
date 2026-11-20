package com.adone.app.feature.safety

import com.adone.app.core.database.entity.CheckinStatus
import com.adone.app.feature.safety.domain.CheckinLogic
import com.adone.app.feature.safety.domain.PhoneList
import com.adone.app.feature.safety.domain.SosMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SafetyLogicTest {
    private val start = 1_800_000_000_000L

    // ── check-in ──

    @Test fun deadlineAddsMinutes() {
        assertEquals(start + 5 * 60_000L, CheckinLogic.deadline(start, 5))
        assertEquals(start + 86_400_000L, CheckinLogic.deadline(start, 1440))
    }

    @Test fun remainingNeverNegative() {
        val deadline = CheckinLogic.deadline(start, 30)
        assertEquals(30 * 60_000L, CheckinLogic.remainingMillis(deadline, start))
        assertEquals(1L, CheckinLogic.remainingMillis(deadline, deadline - 1))
        assertEquals(0L, CheckinLogic.remainingMillis(deadline, deadline))
        assertEquals(0L, CheckinLogic.remainingMillis(deadline, deadline + 999_999))
    }

    @Test fun phaseFollowsStatusAndClock() {
        val deadline = CheckinLogic.deadline(start, 10)
        assertEquals(CheckinLogic.Phase.ACTIVE, CheckinLogic.phase(CheckinStatus.ACTIVE, deadline, start))
        assertEquals(CheckinLogic.Phase.ACTIVE, CheckinLogic.phase(CheckinStatus.ACTIVE, deadline, deadline - 1))
        assertEquals(CheckinLogic.Phase.OVERDUE, CheckinLogic.phase(CheckinStatus.ACTIVE, deadline, deadline))
        assertEquals(CheckinLogic.Phase.OVERDUE, CheckinLogic.phase(CheckinStatus.ACTIVE, deadline, deadline + 60_000))
        // Final statuses do not depend on the clock.
        assertEquals(CheckinLogic.Phase.CONFIRMED, CheckinLogic.phase(CheckinStatus.CONFIRMED, deadline, deadline + 60_000))
        assertEquals(CheckinLogic.Phase.MISSED, CheckinLogic.phase(CheckinStatus.MISSED, deadline, start))
    }

    @Test fun progressIsClamped() {
        val deadline = CheckinLogic.deadline(start, 10)
        assertEquals(0f, CheckinLogic.progress(start, deadline, start - 5_000), 0f)
        assertEquals(0f, CheckinLogic.progress(start, deadline, start), 0f)
        assertEquals(0.5f, CheckinLogic.progress(start, deadline, start + 5 * 60_000L), 0.0001f)
        assertEquals(1f, CheckinLogic.progress(start, deadline, deadline + 1), 0f)
        assertEquals(1f, CheckinLogic.progress(start, start, start), 0f) // zero-length timer
    }

    @Test fun countdownFormatting() {
        assertEquals("00:00", CheckinLogic.formatCountdown(0))
        assertEquals("00:00", CheckinLogic.formatCountdown(-5_000))
        assertEquals("00:01", CheckinLogic.formatCountdown(1))
        assertEquals("00:01", CheckinLogic.formatCountdown(1_000))
        assertEquals("05:00", CheckinLogic.formatCountdown(5 * 60_000L))
        assertEquals("59:59", CheckinLogic.formatCountdown(3_599_000))
        assertEquals("1:00:00", CheckinLogic.formatCountdown(3_600_000))
        assertEquals("1:05:09", CheckinLogic.formatCountdown(3_909_000))
        assertEquals("24:00:00", CheckinLogic.formatCountdown(86_400_000))
    }

    @Test fun durationValidation() {
        assertNotNull(CheckinLogic.durationError(""))
        assertNotNull(CheckinLogic.durationError("abc"))
        assertNotNull(CheckinLogic.durationError("0"))
        assertNotNull(CheckinLogic.durationError("4"))
        assertNull(CheckinLogic.durationError("5"))
        assertNull(CheckinLogic.durationError(" 30 "))
        assertNull(CheckinLogic.durationError("1440"))
        assertNotNull(CheckinLogic.durationError("1441"))
        assertNotNull(CheckinLogic.durationError("99999999999"))
    }

    @Test fun labelValidation() {
        assertNotNull(CheckinLogic.labelError("   "))
        assertNull(CheckinLogic.labelError("Walk home"))
        assertNull(CheckinLogic.labelError("a".repeat(CheckinLogic.MAX_LABEL)))
        assertNotNull(CheckinLogic.labelError("a".repeat(CheckinLogic.MAX_LABEL + 1)))
    }

    // ── SOS message ──

    @Test fun messageWithoutLocationIsJustTheText() {
        assertEquals("Help me", SosMessage.build("  Help me ", null, null))
        assertEquals("Help me", SosMessage.build("Help me", 12.5, null))
    }

    @Test fun messageWithLocationAppendsMapsLink() {
        assertEquals(
            "Help me https://maps.google.com/?q=12.971600,77.594600",
            SosMessage.build("Help me", 12.9716, 77.5946),
        )
        assertEquals("https://maps.google.com/?q=-33.868800,151.209300", SosMessage.mapsLink(-33.8688, 151.2093))
        assertEquals("X https://maps.google.com/?q=0.000000,0.000000", SosMessage.build("X", 0.0, 0.0))
    }

    @Test fun invalidCoordinatesAreIgnored() {
        assertEquals("Help", SosMessage.build("Help", 91.0, 10.0))
        assertEquals("Help", SosMessage.build("Help", 10.0, -181.0))
        assertEquals("Help", SosMessage.build("Help", Double.NaN, 10.0))
    }

    @Test fun blankTextFallsBackToDefault() {
        assertEquals(SosMessage.DEFAULT_TEXT, SosMessage.build("   ", null, null))
    }

    @Test fun sosTextValidation() {
        assertNotNull(SosMessage.textError(""))
        assertNotNull(SosMessage.textError("  "))
        assertNull(SosMessage.textError("Help"))
        assertNull(SosMessage.textError("a".repeat(300)))
        assertNotNull(SosMessage.textError("a".repeat(301)))
    }

    // ── phone list ──

    @Test fun normalizeStripsFormatting() {
        assertEquals("+919876543210", PhoneList.normalize(" +91 98765-43210 "))
        assertEquals("08012345678", PhoneList.normalize("(080) 1234 5678"))
        assertEquals("112", PhoneList.normalize("112"))
        assertEquals("", PhoneList.normalize(""))
        assertEquals("", PhoneList.normalize("+"))
        assertEquals("", PhoneList.normalize("abc"))
    }

    @Test fun recipientsAreDistinctOrderedAndNonEmpty() {
        val phones = listOf("+91 98765 43210", "", "080-1234", "+919876543210", "  ")
        assertEquals(listOf("+919876543210", "0801234"), PhoneList.recipients(phones))
        assertEquals("+919876543210;0801234", PhoneList.smsRecipients(phones))
    }

    @Test fun emptyPhoneList() {
        assertEquals("", PhoneList.smsRecipients(emptyList()))
        assertEquals(emptyList<String>(), PhoneList.recipients(listOf("", "-")))
    }
}
