package com.adone.app.core

import com.adone.app.core.shortcuts.ShortcutText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutTextTest {
    @Test fun shortLabelsFitUnderAHomeScreenIcon() {
        assertEquals("Scan", ShortcutText.shortLabel("Scan & Pay (UPI)"))
        assertEquals("Calendar", ShortcutText.shortLabel("Calendar & Tasks"))
        assertEquals("Finance", ShortcutText.shortLabel("Finance"))
        assertEquals("PDF Tools", ShortcutText.shortLabel("PDF Tools"))
        assertEquals("Document", ShortcutText.shortLabel("Document Scanner"))
        assertEquals("Digital", ShortcutText.shortLabel("Digital Wellbeing"))
        for (t in listOf("Health & Fitness", "Voice Recorder", "Places & Navigation", "Authenticator", "ID Wallet", "A very long made up module title")) {
            val s = ShortcutText.shortLabel(t)
            assertTrue("$t -> $s", s.isNotBlank() && s.length <= 13)
        }
    }

    @Test fun initialsAreOneOrTwoCapitalLetters() {
        assertEquals("SP", ShortcutText.initials("Scan & Pay (UPI)"))
        assertEquals("F", ShortcutText.initials("Finance"))
        assertEquals("PT", ShortcutText.initials("PDF Tools"))
        assertEquals("IW", ShortcutText.initials("ID Wallet"))
        assertEquals("CT", ShortcutText.initials("Calendar & Tasks"))
        assertEquals("A", ShortcutText.initials(""))
        assertEquals("A", ShortcutText.initials(" & "))
    }
}
