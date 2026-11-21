package com.adone.app.feature.wallet

import com.adone.app.feature.wallet.domain.CardImage
import com.adone.app.feature.wallet.domain.CardKind
import com.adone.app.feature.wallet.domain.CardNumbers
import com.adone.app.feature.wallet.domain.CodeFormat
import com.adone.app.feature.wallet.domain.Codes
import com.adone.app.feature.wallet.domain.Expiry
import com.adone.app.feature.wallet.domain.ExpiryState
import com.adone.app.feature.wallet.domain.Verhoeff
import com.adone.app.feature.wallet.domain.WalletCodec
import com.adone.app.feature.wallet.domain.WalletPayload
import com.adone.app.feature.wallet.domain.WalletValidation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WalletDomainTest {
    /** A syntactically valid Aadhaar-style number built from a base, so no real number is used. */
    private fun aadhaar(base: String = "23456789012") = base + Verhoeff.checkDigit(base)

    // ── Verhoeff ──

    @Test fun verhoeffKnownVector() {
        // The textbook example: 236 has check digit 3.
        assertEquals(3, Verhoeff.checkDigit("236"))
        assertTrue(Verhoeff.isValid("2363"))
        assertFalse(Verhoeff.isValid("2364"))
        assertEquals(0, Verhoeff.checkDigit(""))
    }

    @Test fun verhoeffCatchesSingleDigitErrorsAndSwaps() {
        val good = aadhaar()
        assertTrue(Verhoeff.isValid(good))
        for (i in good.indices) for (d in '0'..'9') {
            if (d == good[i]) continue
            assertFalse("changed digit $i", Verhoeff.isValid(good.replaceRange(i, i + 1, d.toString())))
        }
        for (i in 0 until good.length - 1) {
            if (good[i] == good[i + 1]) continue
            val swapped = good.toCharArray().also { val t = it[i]; it[i] = it[i + 1]; it[i + 1] = t }.concatToString()
            assertFalse("swapped $i", Verhoeff.isValid(swapped))
        }
        assertFalse(Verhoeff.isValid(""))
        assertFalse(Verhoeff.isValid("12a4"))
    }

    // ── numbers ──

    @Test fun aadhaarRules() {
        val good = aadhaar()
        assertNull(CardNumbers.aadhaarError(good))
        assertNull(CardNumbers.aadhaarError(good.chunked(4).joinToString(" ")))
        assertNull(CardNumbers.aadhaarError(good.chunked(4).joinToString("-")))
        assertTrue(CardNumbers.aadhaarError(good.dropLast(1))!!.contains("12 digits"))
        assertTrue(CardNumbers.aadhaarError(good + "1")!!.contains("12 digits"))
        assertNotNull(CardNumbers.aadhaarError("XXXX XXXX 1234"))
        val wrongCheck = good.dropLast(1) + ((good.last() - '0' + 1) % 10)
        assertTrue(CardNumbers.aadhaarError(wrongCheck)!!.contains("check digit"))
        val startsWithOne = aadhaar("12345678901")
        assertTrue(CardNumbers.aadhaarError(startsWithOne)!!.contains("0 or 1"))
        // Empty is allowed (a card may hold only pictures); a wrong number is not.
        assertNull(CardNumbers.error(CardKind.AADHAAR, " "))
        assertNotNull(CardNumbers.error(CardKind.AADHAAR, "1234"))
        assertEquals(good.chunked(4).joinToString(" "), CardNumbers.normalize(CardKind.AADHAAR, " $good "))
        assertEquals("12ab", CardNumbers.normalize(CardKind.AADHAAR, "12ab"))
    }

    @Test fun panRules() {
        assertNull(CardNumbers.panError("ABCDE1234F"))
        assertNull(CardNumbers.panError(" abcde1234f "))
        assertNotNull(CardNumbers.panError("ABCD1234F"))
        assertNotNull(CardNumbers.panError("ABCDE12345"))
        assertNotNull(CardNumbers.panError("ABCDE 1234F"))
        assertNotNull(CardNumbers.panError("ABCDE1234FF"))
        assertEquals("ABCDE1234F", CardNumbers.normalize(CardKind.PAN, " abcde1234f "))
        assertNotNull(CardNumbers.error(CardKind.PAN, "nope"))
        assertNull(CardNumbers.error(CardKind.PAN, ""))
    }

    @Test fun licencePassportAndOthersOnlyWarn() {
        assertNull(CardNumbers.warning(CardKind.DRIVING_LICENCE, "MH12 20110012345"))
        assertNull(CardNumbers.warning(CardKind.DRIVING_LICENCE, "mh-1220110012345"))
        assertNotNull(CardNumbers.warning(CardKind.DRIVING_LICENCE, "MH12 2011 12345"))
        assertNull(CardNumbers.error(CardKind.DRIVING_LICENCE, "anything at all"))
        assertNull(CardNumbers.warning(CardKind.PASSPORT, "A1234567"))
        assertNotNull(CardNumbers.warning(CardKind.PASSPORT, "12345678"))
        assertNull(CardNumbers.error(CardKind.PASSPORT, "12345678"))
        assertNull(CardNumbers.warning(CardKind.VOTER_ID, "ABC1234567"))
        assertNotNull(CardNumbers.warning(CardKind.VOTER_ID, "AB12345678"))
        assertNull(CardNumbers.warning(CardKind.VEHICLE_RC, "MH 12 AB 1234"))
        assertNull(CardNumbers.warning(CardKind.VEHICLE_RC, "22BH1234AA"))
        assertNotNull(CardNumbers.warning(CardKind.VEHICLE_RC, "HELLO"))
        assertNull(CardNumbers.warning(CardKind.MEMBERSHIP, "whatever 123"))
        assertNull(CardNumbers.warning(CardKind.PASSPORT, ""))
        assertNull(CardNumbers.warning(CardKind.AADHAAR, "1"))
    }

    @Test fun masking() {
        assertEquals("•••• •••• 9012", CardNumbers.mask("1234 5678 9012"))
        assertEquals("••••••234F", CardNumbers.mask("ABCDE1234F"))
        assertEquals("••-••••-5678", CardNumbers.mask("MH-1220-5678"))
        // Four characters or fewer: showing "the last four" would show everything, so all are hidden.
        assertEquals("••••", CardNumbers.mask("1234"))
        assertEquals("•2345", CardNumbers.mask("12345"))
        assertEquals("", CardNumbers.mask(""))
        assertEquals("A1", CardNumbers.compact(" a-1 "))
    }

    // ── barcode values ──

    @Test fun eanAndOtherCodes() {
        assertEquals(1, Codes.ean13CheckDigit("400638133393"))
        assertNull(Codes.error(CodeFormat.EAN_13, "4006381333931"))
        assertNotNull(Codes.error(CodeFormat.EAN_13, "4006381333932"))
        assertNull(Codes.error(CodeFormat.EAN_13, "400638133393"))
        assertNotNull(Codes.error(CodeFormat.EAN_13, "40063813339"))
        assertNotNull(Codes.error(CodeFormat.EAN_13, "40063813339A"))
        assertEquals("4006381333931", Codes.encodable(CodeFormat.EAN_13, "400638133393"))
        assertEquals("4006381333931", Codes.encodable(CodeFormat.EAN_13, "4006381333931"))
        assertEquals("abc", Codes.encodable(CodeFormat.QR, "abc"))
        assertNull(Codes.error(CodeFormat.CODE_128, "MEMBER-00123"))
        assertNotNull(Codes.error(CodeFormat.CODE_128, "x".repeat(49)))
        assertNotNull(Codes.error(CodeFormat.CODE_128, "नमस्ते"))
        assertNull(Codes.error(CodeFormat.QR, "नमस्ते https://example.org"))
        assertNotNull(Codes.error(CodeFormat.QR, "q".repeat(1001)))
        assertNotNull(Codes.error(CodeFormat.PDF_417, "नमस्ते"))
        assertNull(Codes.error(CodeFormat.PDF_417, ""))
        assertEquals(CodeFormat.QR, CodeFormat.of("nonsense"))
        assertEquals(CodeFormat.EAN_13, CodeFormat.of("EAN_13"))
    }

    // ── expiry ──

    @Test fun expiryStatus() {
        val today = 20_000L
        assertEquals(ExpiryState.NONE, Expiry.status(null, today).state)
        assertEquals("No expiry date", Expiry.label(Expiry.status(null, today)))
        assertEquals("Valid", Expiry.label(Expiry.status(today + 31, today)))
        assertEquals("Expiring in 30 days", Expiry.label(Expiry.status(today + 30, today)))
        assertEquals("Expiring tomorrow", Expiry.label(Expiry.status(today + 1, today)))
        assertEquals("Expires today", Expiry.label(Expiry.status(today, today)))
        assertEquals("Expired yesterday", Expiry.label(Expiry.status(today - 1, today)))
        assertEquals("Expired 400 days ago", Expiry.label(Expiry.status(today - 400, today)))
        assertFalse(Expiry.status(today + 31, today).needsAttention)
        assertTrue(Expiry.status(today + 30, today).needsAttention)
        assertTrue(Expiry.status(today - 1, today).needsAttention)
        assertFalse(Expiry.status(null, today).needsAttention)
    }

    @Test fun reminderDayAndText() {
        assertEquals(19_970L, Expiry.reminderDay(20_000, 30))
        assertEquals(20_000L, Expiry.reminderDay(20_000, 0))
        assertNull(Expiry.reminderDay(null, 30))
        assertNull(Expiry.reminderDay(20_000, null))
        assertNull(Expiry.reminderDay(20_000, -1))
        // The notification names the kind and the date only.
        val title = Expiry.reminderTitle(CardKind.PASSPORT)
        val note = Expiry.reminderNote("12 Mar 2027")
        assertEquals("ID Wallet: Passport expires soon", title)
        assertTrue(note.contains("12 Mar 2027"))
        assertFalse((title + note).contains("A1234567"))
    }

    // ── codec ──

    @Test fun codecRoundTrip() {
        val p = WalletPayload(
            kind = CardKind.MEMBERSHIP.key, title = "Gym \"Gold\"", holder = "A. Person", number = "M-001", issuer = "Gym",
            issueDate = 19_000, expiryDate = 20_000, notes = "line1\nline2 ✓", extras = mapOf("tier" to "Gold"),
            codeValue = "0012345", codeFormat = CodeFormat.CODE_128.key, reminderDays = 15,
            front = CardImage("a.bin", "a2V5"), back = CardImage("b.bin", "a2V5Mg=="),
        )
        assertEquals(p, WalletCodec.decodeOrNull(WalletCodec.encode(p)))
        val bare = WalletPayload(kind = CardKind.PAN.key, title = "PAN")
        assertEquals(bare, WalletCodec.decodeOrNull(WalletCodec.encode(bare)))
    }

    @Test fun codecIsTolerant() {
        assertNull(WalletCodec.decodeOrNull("not json"))
        assertNull(WalletCodec.decodeOrNull(""))
        val p = WalletCodec.decodeOrNull("""{"kind":"FUTURE_KIND","title":null,"expiryDate":"x","reminderDays":-5,"front":{"file":"../evil","key":"k"},"back":{"file":"ok.bin"},"unknown":1}""")!!
        assertEquals(CardKind.OTHER.key, p.kind)
        assertEquals("", p.title)
        assertNull(p.expiryDate)
        assertNull(p.reminderDays)
        assertNull(p.front)   // path separators are refused
        assertNull(p.back)    // no key
        assertEquals(emptyList<String>(), p.imageFiles)
    }

    @Test fun payloadNeverPrintsItsContent() {
        val p = WalletPayload(title = "Secret title", number = "999988887777", front = CardImage("f.bin", "KEYKEY"))
        assertFalse(p.toString().contains("Secret"))
        assertFalse(p.toString().contains("9999"))
        assertFalse(p.front.toString().contains("KEYKEY"))
        assertEquals(listOf("f.bin"), p.imageFiles)
    }

    // ── form ──

    @Test fun validationRequiresTitleAndChecksNumbers() {
        assertEquals("Title is required", WalletValidation.validate(WalletPayload(kind = CardKind.PAN.key, title = "  ")).title)
        val goodPan = WalletPayload(kind = CardKind.PAN.key, title = "My PAN", number = "abcde1234f")
        assertTrue(WalletValidation.validate(goodPan).ok)
        assertNotNull(WalletValidation.validate(goodPan.copy(number = "ABC")).number)
        assertTrue(WalletValidation.validate(WalletPayload(kind = CardKind.AADHAAR.key, title = "Aadhaar", number = aadhaar())).ok)
        assertFalse(WalletValidation.validate(WalletPayload(kind = CardKind.AADHAAR.key, title = "Aadhaar", number = "1234 5678 9012")).ok)
        // Unusual licence numbers save fine.
        assertTrue(WalletValidation.validate(WalletPayload(kind = CardKind.DRIVING_LICENCE.key, title = "DL", number = "OLD/123/1999")).ok)
        // Pictures only, no number.
        assertTrue(WalletValidation.validate(WalletPayload(kind = CardKind.PASSPORT.key, title = "Passport")).ok)
    }

    @Test fun validationLimitsDatesCodeAndLengths() {
        val base = WalletPayload(kind = CardKind.MEMBERSHIP.key, title = "Club")
        assertNotNull(WalletValidation.validate(base.copy(issueDate = 200, expiryDate = 100)).dates)
        assertNull(WalletValidation.validate(base.copy(issueDate = 100, expiryDate = 100)).dates)
        assertNotNull(WalletValidation.validate(base.copy(title = "t".repeat(61))).title)
        assertNotNull(WalletValidation.validate(base.copy(holder = "h".repeat(121))).holder)
        assertNotNull(WalletValidation.validate(base.copy(number = "n".repeat(41))).number)
        assertNotNull(WalletValidation.validate(base.copy(notes = "n".repeat(2001))).notes)
        assertNotNull(WalletValidation.validate(base.copy(codeValue = "12", codeFormat = CodeFormat.EAN_13.key)).code)
        assertNotNull(WalletValidation.validate(base.copy(expiryDate = 100, reminderDays = 999)).reminder)
        val e = WalletValidation.validate(base.copy(extras = mapOf("tier" to "x".repeat(121))))
        assertEquals(setOf("tier"), e.extras.keys)
        assertFalse(e.ok)
    }

    @Test fun normalizeDropsWhatDoesNotBelong() {
        val p = WalletValidation.normalize(
            WalletPayload(
                kind = CardKind.AADHAAR.key, title = " Aadhaar ", holder = " Me ", number = aadhaar(), expiryDate = 500, reminderDays = 30,
                extras = mapOf("dob" to " 1 Jan ", "tier" to "Gold", "address" to "  "), codeValue = "123",
            )
        )
        assertEquals("Aadhaar", p.title); assertEquals("Me", p.holder)
        assertEquals(mapOf("dob" to "1 Jan"), p.extras)
        assertNull(p.expiryDate)       // Aadhaar has no expiry
        assertNull(p.reminderDays)     // so no reminder either
        assertEquals("", p.codeValue)  // and no barcode
        assertEquals(14, p.number.length)
        val m = WalletValidation.normalize(WalletPayload(kind = CardKind.MEMBERSHIP.key, title = "x", reminderDays = 7, codeValue = " 77 "))
        assertNull(m.reminderDays)     // no expiry date set
        assertEquals("77", m.codeValue)
        assertEquals(CardKind.OTHER, CardKind.of("???"))
    }

    @Test fun searchNeverLooksAtTheNumber() {
        val cards = listOf(
            WalletPayload(kind = CardKind.PASSPORT.key, title = "Travel doc", holder = "Asha", number = "A1234567"),
            WalletPayload(kind = CardKind.INSURANCE.key, title = "Car cover", issuer = "Acme General"),
        )
        fun find(q: String) = WalletValidation.filter(cards, q) { it }.map { it.title }
        assertEquals(listOf("Travel doc", "Car cover"), find(" "))
        assertEquals(listOf("Travel doc"), find("passport"))
        assertEquals(listOf("Travel doc"), find("asha"))
        assertEquals(listOf("Car cover"), find("ACME"))
        assertEquals(emptyList<String>(), find("A1234567"))
    }

    @Test fun everyKindHasUniqueKeysAndLabels() {
        assertEquals(CardKind.entries.size, CardKind.entries.map { it.key }.toSet().size)
        CardKind.entries.forEach { k ->
            assertEquals(k, CardKind.of(k.key))
            assertEquals(k.extras.size, k.extras.map { it.key }.toSet().size)
        }
        assertTrue(CardKind.MEMBERSHIP.hasCode)
        assertFalse(CardKind.AADHAAR.hasExpiry)
    }
}
