package com.adone.app.core

import com.adone.app.core.backup.Lww
import com.adone.app.core.reminders.Recur
import com.adone.app.core.security.NotAnAdOneFileException
import com.adone.app.core.security.PassphraseCrypto
import com.adone.app.core.security.WrongPassphraseException
import com.adone.app.core.util.Money
import com.adone.app.core.util.Validate
import com.adone.app.feature.search.SearchQuery
import com.adone.app.feature.settings.SettingsRules
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class MoneyTest {
    @Test fun parsesPlainAndGroupedAmounts() {
        assertEquals(125050L, Money.parse("1,250.50"))
        assertEquals(100L, Money.parse("1"))
        assertEquals(150L, Money.parse("1.5"))
        assertEquals(5L, Money.parse(".05"))
        assertEquals(0L, Money.parse("0"))
    }

    @Test fun decimalCommaAndGroupingAreNotConfused() {
        assertEquals(1250L, Money.parse("12,50"))
        assertEquals(50L, Money.parse("0,5"))
        assertEquals(125000L, Money.parse("1,250"))
        assertEquals(123456700L, Money.parse("12,34,567.00"))
        assertNull(Money.parse("1,2,3"))
        assertNull(Money.parse("12,5.0"))
        assertNull(Money.parse(",50"))
    }

    @Test fun rejectsInvalidInput() {
        listOf("", " ", "abc", "-5", "1.234", "1..2", "1e5", "12,34.5.6", "99999999999999999").forEach {
            assertNull("should reject '$it'", Money.parse(it))
        }
    }

    @Test fun formatsWithSymbolAndSign() {
        assertEquals("₹1,250.50", Money.format(125050, "₹"))
        assertEquals("-$0.05", Money.format(-5, "$"))
        assertEquals("€0.00", Money.format(0, "€"))
    }

    @Test fun editableRoundTrips() {
        assertEquals("", Money.editable(0))
        assertEquals(125050L, Money.parse(Money.editable(125050)))
        assertEquals(5L, Money.parse(Money.editable(5)))
    }
}

class ValidateTest {
    @Test fun requiredAndLength() {
        assertNotNull(Validate.required("  "))
        assertNull(Validate.required("x"))
        assertNotNull(Validate.name("a".repeat(81)))
        assertNull(Validate.name("a".repeat(80)))
    }

    @Test fun amounts() {
        assertNotNull(Validate.amount(""))
        assertNotNull(Validate.amount("0"))
        assertNull(Validate.amount("0", allowZero = true))
        assertNotNull(Validate.amount("abc"))
        assertNull(Validate.amount("12.50"))
        assertNull(Validate.optionalAmount(""))
        assertNotNull(Validate.optionalAmount("x"))
    }

    @Test fun integersAndDecimals() {
        assertNotNull(Validate.positiveInt("0"))
        assertNotNull(Validate.positiveInt("1.5"))
        assertNotNull(Validate.positiveInt("11", max = 10))
        assertNull(Validate.positiveInt("10", max = 10))
        assertNotNull(Validate.positiveDecimal("NaN"))
        assertNotNull(Validate.positiveDecimal("-1"))
        assertNull(Validate.positiveDecimal("0.5"))
        assertNull(Validate.optionalInt(""))
        assertNotNull(Validate.optionalInt("-1"))
    }

    @Test fun phoneEmailUrl() {
        assertNull(Validate.phone("+91 98765 43210"))
        assertNotNull(Validate.phone("12"))
        assertNotNull(Validate.phone("call me"))
        assertNull(Validate.phone("", required = false))
        assertNull(Validate.email("a@b.co"))
        assertNotNull(Validate.email("a@b"))
        assertNull(Validate.url("https://example.com/x"))
        assertNotNull(Validate.url("http://example.com/x", httpsOnly = true))
        assertNotNull(Validate.url("javascript:alert(1)"))
    }
}

class RecurTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(y: Int, m: Int, d: Int, h: Int = 9, min: Int = 0) =
        LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant().toEpochMilli()

    @Test fun nonRepeatingHasNoNext() {
        assertNull(Recur.nextAfter(at(2026, 1, 1), "NONE", at(2026, 1, 2), zone))
    }

    @Test fun futureAnchorIsItsOwnNext() {
        assertEquals(at(2026, 6, 1), Recur.nextAfter(at(2026, 6, 1), "DAILY", at(2026, 1, 1), zone))
    }

    @Test fun dailyAdvancesPastNow() {
        assertEquals(at(2026, 3, 11), Recur.nextAfter(at(2026, 1, 1), "DAILY", at(2026, 3, 10, 9, 0), zone))
        assertEquals(at(2026, 3, 10), Recur.nextAfter(at(2026, 1, 1), "DAILY", at(2026, 3, 10, 8, 59), zone))
    }

    @Test fun weeklyKeepsWeekday() {
        val next = Recur.nextAfter(at(2026, 11, 16), "WEEKLY", at(2026, 11, 20), zone)
        assertEquals(at(2026, 11, 23), next)
    }

    @Test fun monthlyClampsWithoutDrifting() {
        val anchor = at(2026, 1, 31)
        assertEquals(at(2026, 2, 28), Recur.nextAfter(anchor, "MONTHLY", at(2026, 2, 1), zone))
        // After February the 31st comes back: the series does not drift to the 28th.
        assertEquals(at(2026, 3, 31), Recur.nextAfter(anchor, "MONTHLY", at(2026, 3, 1), zone))
    }

    @Test fun yearlyLeapDay() {
        val anchor = at(2024, 2, 29)
        assertEquals(at(2025, 2, 28), Recur.nextAfter(anchor, "YEARLY", at(2024, 3, 1), zone))
        assertEquals(at(2028, 2, 29), Recur.nextAfter(anchor, "YEARLY", at(2027, 3, 1), zone))
    }

    @Test fun occurrencesInWindow() {
        val occ = Recur.occurrencesBetween(at(2026, 11, 1), "WEEKLY", at(2026, 11, 10, 0, 0), at(2026, 12, 1, 0, 0), zone)
        assertEquals(listOf(at(2026, 11, 15), at(2026, 11, 22), at(2026, 11, 29)), occ)
    }

    @Test fun occurrencesForSingleEvent() {
        val t = at(2026, 11, 15)
        assertEquals(listOf(t), Recur.occurrencesBetween(t, "NONE", at(2026, 11, 1), at(2026, 12, 1), zone))
        assertTrue(Recur.occurrencesBetween(t, "NONE", at(2026, 12, 1), at(2026, 12, 31), zone).isEmpty())
        assertTrue(Recur.occurrencesBetween(at(2027, 1, 1), "DAILY", at(2026, 12, 1), at(2026, 12, 31), zone).isEmpty())
    }

    @Test fun occurrencesAreCapped() {
        val occ = Recur.occurrencesBetween(at(2000, 1, 1), "DAILY", at(2000, 1, 1), at(2030, 1, 1), zone, limit = 50)
        assertEquals(50, occ.size)
    }
}

class PassphraseCryptoTest {
    private val pass = "correct horse battery".toCharArray()

    @Test fun roundTrip() {
        val plain = """{"tables":{"notes":[{"id":"1","title":"héllo ✓"}]}}""".toByteArray()
        assertArrayEquals(plain, PassphraseCrypto.decrypt(PassphraseCrypto.encrypt(plain, pass), pass))
    }

    @Test fun legacyV1FilesStillOpen() {
        val plain = "made by an older build".toByteArray()
        assertArrayEquals(plain, PassphraseCrypto.decrypt(PassphraseCrypto.encryptLegacyV1(plain, pass), pass))
    }

    @Test fun newFilesUseTheV2HeaderWithTheIterationCount() {
        val enc = PassphraseCrypto.encrypt("x".toByteArray(), pass)
        assertEquals("ADONE2", String(enc, 0, 6, Charsets.US_ASCII))
        assertEquals(PassphraseCrypto.ITERATIONS, java.nio.ByteBuffer.wrap(enc, 6, 4).int)
    }

    @Test fun loweringTheIterationCountInTheHeaderIsDetected() {
        val enc = PassphraseCrypto.encrypt("secret".toByteArray(), pass)
        java.nio.ByteBuffer.wrap(enc, 6, 4).putInt(200_000)
        assertThrows(WrongPassphraseException::class.java) { PassphraseCrypto.decrypt(enc, pass) }
        java.nio.ByteBuffer.wrap(enc, 6, 4).putInt(1)
        assertThrows(NotAnAdOneFileException::class.java) { PassphraseCrypto.decrypt(enc, pass) }
    }

    @Test fun emptyPayloadRoundTrips() {
        assertArrayEquals(ByteArray(0), PassphraseCrypto.decrypt(PassphraseCrypto.encrypt(ByteArray(0), pass), pass))
    }

    @Test fun eachEncryptionIsUnique() {
        val a = PassphraseCrypto.encrypt("x".toByteArray(), pass)
        val b = PassphraseCrypto.encrypt("x".toByteArray(), pass)
        assertFalse(a.contentEquals(b))
    }

    @Test fun wrongPassphraseIsRejected() {
        val enc = PassphraseCrypto.encrypt("secret".toByteArray(), pass)
        assertThrows(WrongPassphraseException::class.java) { PassphraseCrypto.decrypt(enc, "wrong passphrase".toCharArray()) }
    }

    @Test fun tamperingIsDetected() {
        val enc = PassphraseCrypto.encrypt("secret".toByteArray(), pass)
        enc[enc.size - 1] = (enc[enc.size - 1].toInt() xor 1).toByte()
        assertThrows(WrongPassphraseException::class.java) { PassphraseCrypto.decrypt(enc, pass) }
        val enc2 = PassphraseCrypto.encrypt("secret".toByteArray(), pass)
        enc2[10] = (enc2[10].toInt() xor 1).toByte() // salt
        assertThrows(WrongPassphraseException::class.java) { PassphraseCrypto.decrypt(enc2, pass) }
    }

    @Test fun foreignFilesAreRejected() {
        assertThrows(NotAnAdOneFileException::class.java) { PassphraseCrypto.decrypt("PK\u0003\u0004 not ours at all, definitely not".toByteArray(), pass) }
        assertThrows(NotAnAdOneFileException::class.java) { PassphraseCrypto.decrypt(ByteArray(3), pass) }
    }

    @Test fun shortPassphraseIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { PassphraseCrypto.encrypt("x".toByteArray(), "short".toCharArray()) }
    }

    @Test fun ciphertextDoesNotContainPlaintext() {
        val enc = String(PassphraseCrypto.encrypt("my-very-secret-password-123".toByteArray(), pass), Charsets.ISO_8859_1)
        assertFalse(enc.contains("my-very-secret"))
    }
}

class LwwTest {
    @Test fun missingLocalRowAlwaysImports() {
        assertTrue(Lww.incomingWins(null, 5, null, "a"))
    }

    @Test fun newerWinsOlderLoses() {
        assertTrue(Lww.incomingWins(10, 11, "x", "y"))
        assertFalse(Lww.incomingWins(10, 9, "x", "y"))
    }

    @Test fun tieIsBrokenDeterministicallyAndSymmetrically() {
        // Device A holds "a", device B holds "b", same timestamp. Both must end with the same value.
        val aTakesB = Lww.incomingWins(10, 10, "a", "b")
        val bTakesA = Lww.incomingWins(10, 10, "b", "a")
        assertTrue(aTakesB)
        assertFalse(bTakesA)
        assertFalse("identical rows are not rewritten", Lww.incomingWins(10, 10, "a", "a"))
    }

    @Test fun canonicalIsKeyOrderIndependent() {
        val a = JSONObject().put("id", "1").put("title", "t").put("n", 5)
        val b = JSONObject().put("n", 5).put("title", "t").put("id", "1")
        assertEquals(Lww.canonical(a), Lww.canonical(b))
        assertFalse(Lww.canonical(a) == Lww.canonical(JSONObject().put("id", "1").put("title", "T").put("n", 5)))
    }

    @Test fun canonicalDistinguishesNullFromEmpty() {
        val withNull = JSONObject().put("id", "1").put("note", JSONObject.NULL)
        val withEmpty = JSONObject().put("id", "1").put("note", "")
        assertFalse(Lww.canonical(withNull) == Lww.canonical(withEmpty))
    }
}

class SettingsAndSearchRulesTest {
    @Test fun passphraseRules() {
        assertNotNull(SettingsRules.passphraseError("short", null))
        assertNull(SettingsRules.passphraseError("long enough", null))
        assertNotNull(SettingsRules.passphraseError("long enough", "different"))
        assertNull(SettingsRules.passphraseError("long enough", "long enough"))
        assertNotNull(SettingsRules.passphraseError("x".repeat(129), null))
    }

    @Test fun currencyRules() {
        assertNotNull(SettingsRules.currencyError(" "))
        assertNotNull(SettingsRules.currencyError("RUPEE"))
        assertNull(SettingsRules.currencyError("₹"))
    }

    @Test fun syncUrlRules() {
        assertNotNull(SettingsRules.syncUrlError("", allowHttp = false))
        assertNotNull(SettingsRules.syncUrlError("http://example.com/dav", allowHttp = false))
        assertNull(SettingsRules.syncUrlError("http://10.0.2.2:8080/dav", allowHttp = true))
        assertNull(SettingsRules.syncUrlError("https://example.com/dav", allowHttp = false))
    }

    @Test fun likePatternEscapesWildcards() {
        assertNull(SearchQuery.likePattern(" a "))
        assertEquals("%milk%", SearchQuery.likePattern(" milk "))
        assertEquals("%50\\%\\_off\\\\%", SearchQuery.likePattern("50%_off\\"))
    }
}
