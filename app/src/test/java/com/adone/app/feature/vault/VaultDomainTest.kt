package com.adone.app.feature.vault

import com.adone.app.feature.vault.domain.PasswordGenerator
import com.adone.app.feature.vault.domain.PasswordOptions
import com.adone.app.feature.vault.domain.PasswordStrength
import com.adone.app.feature.vault.domain.VaultKinds
import com.adone.app.feature.vault.domain.VaultPayload
import com.adone.app.feature.vault.domain.VaultPayloadCodec
import com.adone.app.feature.vault.domain.VaultValidation
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultDomainTest {
    private val login = VaultPayload(title = "Mail", username = "me@example.com", password = "p@ss \"quoted\" \\ ünï", urls = listOf("https://mail.example.com"), notes = "line1\nline2")

    // ── payload codec ──

    @Test fun loginRoundTrips() {
        val json = VaultPayloadCodec.encode(VaultKinds.LOGIN, login)
        assertEquals(login, VaultPayloadCodec.decodeOrNull(json))
    }

    @Test fun cardRoundTrips() {
        val card = VaultPayload(title = "Visa", holder = "A Person", number = "4111 1111 1111 1111", expiry = "09/29", cvv = "123", notes = "n")
        assertEquals(card, VaultPayloadCodec.decodeOrNull(VaultPayloadCodec.encode(VaultKinds.CARD, card)))
    }

    @Test fun identityAndNoteRoundTrip() {
        val id = VaultPayload(title = "Passport", idNumber = "X1234567", issuer = "Gov", expiry = "2031-04-01", notes = "")
        assertEquals(id, VaultPayloadCodec.decodeOrNull(VaultPayloadCodec.encode(VaultKinds.IDENTITY, id)))
        val note = VaultPayload(title = "Wi-Fi", notes = "secret phrase")
        assertEquals(note, VaultPayloadCodec.decodeOrNull(VaultPayloadCodec.encode(VaultKinds.NOTE, note)))
    }

    @Test fun encodeOmitsFieldsOfOtherCategories() {
        val mixed = login.copy(cvv = "999", number = "4111111111111111", idNumber = "ID")
        val o = JSONObject(VaultPayloadCodec.encode(VaultKinds.LOGIN, mixed))
        assertFalse(o.has("cvv"))
        assertFalse(o.has("number"))
        assertFalse(o.has("idNumber"))
        assertEquals("Mail", o.getString("title"))
        val note = JSONObject(VaultPayloadCodec.encode(VaultKinds.NOTE, mixed))
        assertFalse(note.has("password"))
    }

    @Test fun decodeToleratesMissingUnknownAndNullKeys() {
        val p = VaultPayloadCodec.decodeOrNull("""{"title":"T","future":{"a":1},"password":null,"cvv":123}""")
        assertNotNull(p)
        assertEquals("T", p!!.title)
        assertEquals("", p.password)
        assertEquals("", p.username)
        assertEquals("123", p.cvv)
    }

    @Test fun decodeEmptyObjectGivesEmptyPayload() {
        assertEquals(VaultPayload(), VaultPayloadCodec.decodeOrNull("{}"))
    }

    @Test fun decodeRejectsNonJson() {
        assertNull(VaultPayloadCodec.decodeOrNull("not json"))
        assertNull(VaultPayloadCodec.decodeOrNull(""))
        assertNull(VaultPayloadCodec.decodeOrNull("[1,2]"))
    }

    @Test fun payloadToStringNeverLeaksSecrets() {
        val text = login.toString()
        assertFalse(text.contains("p@ss"))
        assertFalse(text.contains("Mail"))
    }

    // ── validation ──

    @Test fun titleIsRequiredForEveryCategory() {
        for (kind in VaultKinds.all) assertNotNull(kind, VaultValidation.validate(kind, VaultPayload(title = "  ")).title)
    }

    @Test fun titleMaxLength() {
        assertNull(VaultValidation.validate(VaultKinds.LOGIN, VaultPayload(title = "a".repeat(VaultValidation.MAX_TITLE))).title)
        assertNotNull(VaultValidation.validate(VaultKinds.LOGIN, VaultPayload(title = "a".repeat(VaultValidation.MAX_TITLE + 1))).title)
    }

    @Test fun validLoginPasses() {
        assertTrue(VaultValidation.validate(VaultKinds.LOGIN, login).ok)
        assertTrue(VaultValidation.validate(VaultKinds.LOGIN, VaultPayload(title = "Only title")).ok)
    }

    @Test fun passwordTooLongFails() {
        assertNotNull(VaultValidation.validate(VaultKinds.LOGIN, login.copy(password = "x".repeat(VaultValidation.MAX_PASSWORD + 1))).password)
    }

    @Test fun cardNumberRules() {
        assertNull(VaultValidation.cardNumber("4111 1111 1111 1111"))
        assertNull(VaultValidation.cardNumber("123456789012"))          // 12 digits: lower boundary
        assertNull(VaultValidation.cardNumber("1234567890123456789"))   // 19 digits: upper boundary
        assertNotNull(VaultValidation.cardNumber("12345678901"))        // 11
        assertNotNull(VaultValidation.cardNumber("12345678901234567890")) // 20
        assertNotNull(VaultValidation.cardNumber("4111-1111-1111-1111"))
        assertNotNull(VaultValidation.cardNumber("4111 1111 1111 111a"))
        assertNotNull(VaultValidation.cardNumber(""))
        assertNotNull(VaultValidation.cardNumber("            "))
    }

    @Test fun cardExpiryRules() {
        assertNull(VaultValidation.cardExpiry("01/27"))
        assertNull(VaultValidation.cardExpiry("12/99"))
        assertNull(VaultValidation.cardExpiry(""))
        assertNotNull(VaultValidation.cardExpiry("", required = true))
        assertNotNull(VaultValidation.cardExpiry("00/27"))
        assertNotNull(VaultValidation.cardExpiry("13/27"))
        assertNotNull(VaultValidation.cardExpiry("1/27"))
        assertNotNull(VaultValidation.cardExpiry("01/2027"))
        assertNotNull(VaultValidation.cardExpiry("0127"))
    }

    @Test fun cvvRules() {
        assertNull(VaultValidation.cvv(""))
        assertNull(VaultValidation.cvv("123"))
        assertNull(VaultValidation.cvv("1234"))
        assertNotNull(VaultValidation.cvv("12"))
        assertNotNull(VaultValidation.cvv("12345"))
        assertNotNull(VaultValidation.cvv("12a"))
    }

    @Test fun cardValidationCombinesFields() {
        val e = VaultValidation.validate(VaultKinds.CARD, VaultPayload(title = "Card", number = "1234", expiry = "13/30", cvv = "1"))
        assertFalse(e.ok)
        assertNotNull(e.number); assertNotNull(e.expiry); assertNotNull(e.cvv); assertNull(e.title)
        assertTrue(VaultValidation.validate(VaultKinds.CARD, VaultPayload(title = "Card", number = "4111 1111 1111 1111", expiry = "09/29")).ok)
    }

    @Test fun identityNeedsIdNumberAndNoteNeedsBody() {
        assertNotNull(VaultValidation.validate(VaultKinds.IDENTITY, VaultPayload(title = "Passport")).idNumber)
        assertTrue(VaultValidation.validate(VaultKinds.IDENTITY, VaultPayload(title = "Passport", idNumber = "X1")).ok)
        assertNotNull(VaultValidation.validate(VaultKinds.NOTE, VaultPayload(title = "Note")).notes)
        assertTrue(VaultValidation.validate(VaultKinds.NOTE, VaultPayload(title = "Note", notes = "body")).ok)
    }

    @Test fun unknownCategoryIsInvalid() {
        assertFalse(VaultValidation.validate("NOPE", VaultPayload(title = "x")).ok)
    }

    @Test fun normalizeTrimsButKeepsPasswordSpacesAndDropsForeignFields() {
        val n = VaultValidation.normalize(VaultKinds.LOGIN, VaultPayload(title = "  T ", username = " u ", password = "  pw  ", cvv = "123", notes = " n "))
        assertEquals("T", n.title)
        assertEquals("u", n.username)
        assertEquals("  pw  ", n.password)
        assertEquals("", n.cvv)
        assertEquals("n", n.notes)
        assertEquals("4111 1111", VaultValidation.normalize(VaultKinds.CARD, VaultPayload(number = " 4111   1111 ")).number)
    }

    @Test fun filterByTitleAndCategory() {
        val items = listOf("Gmail" to VaultKinds.LOGIN, "Bank card" to VaultKinds.CARD, "bank login" to VaultKinds.LOGIN)
        fun run(q: String, c: String?) = VaultValidation.filter(items, q, c, { it.first }, { it.second }).map { it.first }
        assertEquals(listOf("Gmail", "Bank card", "bank login"), run("", null))
        assertEquals(listOf("Bank card", "bank login"), run(" BANK ", null))
        assertEquals(listOf("bank login"), run("bank", VaultKinds.LOGIN))
        assertEquals(emptyList<String>(), run("zzz", null))
        assertEquals(emptyList<String>(), VaultValidation.filter(emptyList<Pair<String, String>>(), "a", null, { it.first }, { it.second }))
    }

    // ── password generator ──

    @Test fun generatedLengthIsExactAtBoundaries() {
        assertEquals(8, PasswordGenerator.generate(PasswordOptions(length = 8)).length)
        assertEquals(64, PasswordGenerator.generate(PasswordOptions(length = 64)).length)
        assertEquals(20, PasswordGenerator.generate(PasswordOptions(length = 20)).length)
    }

    @Test fun lengthIsClampedToRange() {
        assertEquals(PasswordGenerator.MIN_LENGTH, PasswordGenerator.generate(PasswordOptions(length = 1)).length)
        assertEquals(PasswordGenerator.MAX_LENGTH, PasswordGenerator.generate(PasswordOptions(length = 500)).length)
    }

    @Test fun everySelectedClassIsAlwaysPresent() {
        repeat(300) {
            val p = PasswordGenerator.generate(PasswordOptions(length = 8))
            assertTrue(p.any { it in PasswordGenerator.UPPER })
            assertTrue(p.any { it in PasswordGenerator.LOWER })
            assertTrue(p.any { it in PasswordGenerator.DIGITS })
            assertTrue(p.any { it in PasswordGenerator.SYMBOLS })
        }
    }

    @Test fun onlySelectedClassesAreUsed() {
        repeat(50) {
            val digits = PasswordGenerator.generate(PasswordOptions(length = 32, upper = false, lower = false, digits = true, symbols = false))
            assertTrue(digits.all { it in PasswordGenerator.DIGITS })
            val letters = PasswordGenerator.generate(PasswordOptions(length = 32, upper = true, lower = true, digits = false, symbols = false))
            assertTrue(letters.all { it in PasswordGenerator.UPPER || it in PasswordGenerator.LOWER })
            assertTrue(letters.any { it in PasswordGenerator.UPPER } && letters.any { it in PasswordGenerator.LOWER })
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun noClassSelectedThrows() {
        PasswordGenerator.generate(PasswordOptions(upper = false, lower = false, digits = false, symbols = false))
    }

    @Test fun generatedPasswordsDiffer() {
        val a = PasswordGenerator.generate(PasswordOptions(length = 32))
        val b = PasswordGenerator.generate(PasswordOptions(length = 32))
        assertNotEquals(a, b)
    }

    @Test fun strengthEstimate() {
        assertEquals(PasswordStrength.NONE, PasswordGenerator.strength(""))
        assertEquals(PasswordStrength.VERY_WEAK, PasswordGenerator.strength("1234"))
        assertEquals(PasswordStrength.VERY_WEAK, PasswordGenerator.strength("aaaaaaaaaaaaaaaaaaaa"))
        // A common word plus a digit is one of the first things guessed, whatever its length and character mix.
        assertEquals(PasswordStrength.VERY_WEAK, PasswordGenerator.strength("Password1"))
        assertEquals(PasswordStrength.FAIR, PasswordGenerator.strength("kT9vq2Lx"))
        assertEquals(PasswordStrength.VERY_STRONG, PasswordGenerator.strength(PasswordGenerator.generate(PasswordOptions(length = 24))))
        assertTrue(PasswordGenerator.entropyBits("abcdefgh") < PasswordGenerator.entropyBits("abcdefgh1A!"))
        assertEquals(0.0, PasswordGenerator.entropyBits(""), 0.0)
    }
}
