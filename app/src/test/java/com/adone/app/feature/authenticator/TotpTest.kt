package com.adone.app.feature.authenticator

import com.adone.app.feature.authenticator.domain.Base32
import com.adone.app.feature.authenticator.domain.OtpAccount
import com.adone.app.feature.authenticator.domain.OtpAccountCodec
import com.adone.app.feature.authenticator.domain.OtpAlgorithm
import com.adone.app.feature.authenticator.domain.OtpValidation
import com.adone.app.feature.authenticator.domain.Totp
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TotpTest {
    private val sha1Key = "12345678901234567890".toByteArray(Charsets.US_ASCII)
    private val sha256Key = "12345678901234567890123456789012".toByteArray(Charsets.US_ASCII)
    private val sha512Key = "1234567890123456789012345678901234567890123456789012345678901234".toByteArray(Charsets.US_ASCII)

    // ── Base32 (RFC 4648 §10 test vectors) ──

    @Test fun base32Rfc4648Vectors() {
        val vectors = listOf("" to "", "f" to "MY", "fo" to "MZXQ", "foo" to "MZXW6", "foob" to "MZXW6YQ", "fooba" to "MZXW6YTB", "foobar" to "MZXW6YTBOI")
        for ((plain, encoded) in vectors) {
            assertEquals(encoded, Base32.encode(plain.toByteArray()))
            if (plain.isNotEmpty()) assertArrayEquals(plain.toByteArray(), Base32.decode(encoded))
        }
        assertEquals("MZXW6YQ=", Base32.encode("foob".toByteArray(), padding = true))
        assertEquals("MY======", Base32.encode("f".toByteArray(), padding = true))
    }

    @Test fun base32DecodeIsTolerant() {
        val expected = "foobar".toByteArray()
        assertArrayEquals(expected, Base32.decode("mzxw6ytboi"))
        assertArrayEquals(expected, Base32.decode("MZXW 6YTB OI"))
        assertArrayEquals(expected, Base32.decode("mzxw-6ytb-oi"))
        assertArrayEquals(expected, Base32.decode("MZXW6YTBOI======"))
        assertArrayEquals(expected, Base32.decode(" MZXW6YTBOI\n"))
        assertEquals("MZXW6YTBOI", Base32.clean(" mzxw 6ytb-oi== "))
    }

    @Test fun base32RejectsInvalidInput() {
        assertNotNull(Base32.problem(""))
        assertNotNull(Base32.problem("   "))
        assertNotNull(Base32.problem("MZXW6YTB0I")) // zero is not in the alphabet
        assertNotNull(Base32.problem("MZXW1"))      // neither is one
        assertNotNull(Base32.problem("MZXW8"))
        assertNotNull(Base32.problem("MZ=XW6"))     // padding in the middle
        assertNotNull(Base32.problem("ÄBCD"))
        assertNotNull(Base32.problem("M"))          // 1 leftover character
        assertNotNull(Base32.problem("MZX"))        // 3
        assertNotNull(Base32.problem("MZXW6Y"))     // 6
        assertNull(Base32.decodeOrNull("not base32!"))
        assertNull(Base32.problem("JBSWY3DPEHPK3PXP"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun base32DecodeThrowsOnInvalid() {
        Base32.decode("1111")
    }

    @Test fun base32ErrorNeverEchoesTheSecret() {
        val message = Base32.problem("SECRETVALUE0189")!!
        assertFalse(message.contains("SECRETVALUE"))
    }

    @Test fun base32RoundTripsEveryLength() {
        for (n in 1..40) {
            val bytes = ByteArray(n) { (it * 37 + n).toByte() }
            assertArrayEquals(bytes, Base32.decode(Base32.encode(bytes)))
            assertArrayEquals(bytes, Base32.decode(Base32.encode(bytes, padding = true)))
        }
    }

    // ── HOTP (RFC 4226 Appendix D) ──

    @Test fun hotpRfc4226Vectors() {
        val expected = listOf("755224", "287082", "359152", "969429", "338314", "254676", "287922", "162583", "399871", "520489")
        expected.forEachIndexed { counter, code -> assertEquals(code, Totp.hotp(sha1Key, counter.toLong(), 6, OtpAlgorithm.SHA1)) }
    }

    // ── TOTP (RFC 6238 Appendix B) ──

    private val times = longArrayOf(59, 1111111109, 1111111111, 1234567890, 2000000000, 20000000000)

    @Test fun totpRfc6238Sha1() {
        val expected = listOf("94287082", "07081804", "14050471", "89005924", "69279037", "65353130")
        times.forEachIndexed { i, t -> assertEquals(expected[i], Totp.code(sha1Key, t, 30, 8, OtpAlgorithm.SHA1)) }
    }

    @Test fun totpRfc6238Sha256() {
        val expected = listOf("46119246", "68084774", "67062674", "91819424", "90698825", "77737706")
        times.forEachIndexed { i, t -> assertEquals(expected[i], Totp.code(sha256Key, t, 30, 8, OtpAlgorithm.SHA256)) }
    }

    @Test fun totpRfc6238Sha512() {
        val expected = listOf("90693936", "25091201", "99943326", "93441116", "38618901", "47863826")
        times.forEachIndexed { i, t -> assertEquals(expected[i], Totp.code(sha512Key, t, 30, 8, OtpAlgorithm.SHA512)) }
    }

    @Test fun shorterCodesAreTheLastDigitsOfLongerOnes() {
        // Truncation is "mod 10^digits", so 6 and 7 digits are suffixes of the RFC's 8-digit value.
        assertEquals("287082", Totp.code(sha1Key, 59, 30, 6))
        assertEquals("4287082", Totp.code(sha1Key, 59, 30, 7))
        assertEquals("081804", Totp.code(sha1Key, 1111111109, 30, 6)) // leading zero is kept
    }

    @Test fun codeIsStableWithinAPeriodAndChangesAtTheBoundary() {
        assertEquals(Totp.code(sha1Key, 30), Totp.code(sha1Key, 59))
        assertEquals(Totp.code(sha1Key, 60), Totp.code(sha1Key, 89))
        assertFalse(Totp.code(sha1Key, 59) == Totp.code(sha1Key, 60))
        // A 60-second period uses a different counter.
        assertEquals(Totp.hotp(sha1Key, 1), Totp.code(sha1Key, 60, period = 60))
        assertEquals(Totp.hotp(sha1Key, 4), Totp.code(sha1Key, 60, period = 15))
    }

    @Test fun secondsRemaining() {
        assertEquals(30, Totp.secondsRemaining(0, 30))
        assertEquals(1, Totp.secondsRemaining(29, 30))
        assertEquals(30, Totp.secondsRemaining(30, 30))
        assertEquals(1, Totp.secondsRemaining(59, 30))
        assertEquals(45, Totp.secondsRemaining(75, 60))
        assertEquals(2, Totp.counter(60, 30))
        assertEquals(1, Totp.counter(59, 30))
    }

    @Test fun parametersOutOfRangeAreRejected() {
        fun fails(block: () -> Unit) = try { block(); false } catch (e: IllegalArgumentException) { true }
        assertTrue(fails { Totp.code(sha1Key, 0, period = 14) })
        assertTrue(fails { Totp.code(sha1Key, 0, period = 121) })
        assertTrue(fails { Totp.code(sha1Key, 0, digits = 5) })
        assertTrue(fails { Totp.code(sha1Key, 0, digits = 9) })
        assertTrue(fails { Totp.code(sha1Key, 0, algorithm = "MD5") })
        assertTrue(fails { Totp.code(ByteArray(0), 0) })
        assertEquals(6, Totp.code(sha1Key, 0, period = 15).length)
        assertEquals(8, Totp.code(sha1Key, 0, period = 120, digits = 8).length)
    }

    @Test fun groupsDigitsForReading() {
        assertEquals("123 456", Totp.group("123456"))
        assertEquals("123 4567", Totp.group("1234567"))
        assertEquals("1234 5678", Totp.group("12345678"))
    }

    @Test fun algorithmNamesAreNormalised() {
        assertEquals(OtpAlgorithm.SHA1, OtpAlgorithm.normalize("sha1"))
        assertEquals(OtpAlgorithm.SHA256, OtpAlgorithm.normalize("SHA-256"))
        assertEquals(OtpAlgorithm.SHA512, OtpAlgorithm.normalize("HmacSHA512"))
        assertNull(OtpAlgorithm.normalize("MD5"))
        assertNull(OtpAlgorithm.normalize(""))
        assertNull(OtpAlgorithm.normalize(null))
    }

    // ── payload codec ──

    private val account = OtpAccount("GitHub \"quoted\"", "me@example.com – ünï", "JBSWY3DPEHPK3PXP", OtpAlgorithm.SHA256, 8, 60)

    @Test fun payloadRoundTrips() {
        assertEquals(account, OtpAccountCodec.decodeOrNull(OtpAccountCodec.encode(account)))
        val json = JSONObject(OtpAccountCodec.encode(account))
        assertEquals(setOf("v", "issuer", "account", "secret", "algorithm", "digits", "period"), json.keys().asSequence().toSet())
    }

    @Test fun payloadDecodeToleratesMissingUnknownAndNullKeys() {
        val a = OtpAccountCodec.decodeOrNull("""{"secret":"jbsw y3dp ehpk 3pxp","issuer":null,"future":{"x":1}}""")!!
        assertEquals("JBSWY3DPEHPK3PXP", a.secret)
        assertEquals("", a.issuer)
        assertEquals("", a.account)
        assertEquals(OtpAlgorithm.SHA1, a.algorithm)
        assertEquals(6, a.digits)
        assertEquals(30, a.period)
    }

    @Test fun payloadDecodeFallsBackOnOutOfRangeParameters() {
        val a = OtpAccountCodec.decodeOrNull("""{"secret":"JBSWY3DPEHPK3PXP","digits":12,"period":5,"algorithm":"md5"}""")!!
        assertEquals(6, a.digits)
        assertEquals(30, a.period)
        assertEquals(OtpAlgorithm.SHA1, a.algorithm)
    }

    @Test fun payloadDecodeRejectsUnusableInput() {
        assertNull(OtpAccountCodec.decodeOrNull("not json"))
        assertNull(OtpAccountCodec.decodeOrNull(""))
        assertNull(OtpAccountCodec.decodeOrNull("[1]"))
        assertNull(OtpAccountCodec.decodeOrNull("{}"))                         // no secret: no code possible
        assertNull(OtpAccountCodec.decodeOrNull("""{"secret":"not-base32!"}"""))
    }

    @Test fun accountToStringNeverLeaksTheSecret() {
        assertFalse(account.toString().contains("JBSWY"))
        assertFalse(account.toString().contains("GitHub"))
    }

    // ── validation ──

    @Test fun validAccountPasses() {
        assertTrue(OtpValidation.validate(account).ok)
        assertTrue(OtpValidation.validate(OtpAccount(issuer = "Only issuer", secret = "JBSWY3DP")).ok)
        assertTrue(OtpValidation.validate(OtpAccount(account = "only account", secret = "jbsw y3dp")).ok)
    }

    @Test fun aNameIsRequired() {
        val e = OtpValidation.validate(OtpAccount(issuer = "  ", account = "", secret = "JBSWY3DP"))
        assertNotNull(e.issuer)
        assertFalse(e.ok)
    }

    @Test fun secretMustBeBase32() {
        assertNotNull(OtpValidation.validate(OtpAccount(issuer = "A", secret = "")).secret)
        assertNotNull(OtpValidation.validate(OtpAccount(issuer = "A", secret = "abc-018")).secret)
        assertNotNull(OtpValidation.validate(OtpAccount(issuer = "A", secret = "A".repeat(OtpValidation.MAX_SECRET + 1))).secret)
    }

    @Test fun nameMaxLengths() {
        assertNull(OtpValidation.validate(account.copy(issuer = "a".repeat(OtpValidation.MAX_NAME))).issuer)
        assertNotNull(OtpValidation.validate(account.copy(issuer = "a".repeat(OtpValidation.MAX_NAME + 1))).issuer)
        assertNotNull(OtpValidation.validate(account.copy(account = "a".repeat(OtpValidation.MAX_NAME + 1))).account)
    }

    @Test fun parameterBoundaries() {
        assertNull(OtpValidation.validate(account, "15").period)
        assertNull(OtpValidation.validate(account, "120").period)
        assertNotNull(OtpValidation.validate(account, "14").period)
        assertNotNull(OtpValidation.validate(account, "121").period)
        assertNotNull(OtpValidation.validate(account, "").period)
        assertNotNull(OtpValidation.validate(account, "abc").period)
        assertNotNull(OtpValidation.validate(account.copy(digits = 5)).digits)
        assertNotNull(OtpValidation.validate(account.copy(digits = 9)).digits)
        assertNull(OtpValidation.validate(account.copy(digits = 7)).digits)
        assertNotNull(OtpValidation.validate(account.copy(algorithm = "MD5")).algorithm)
    }

    @Test fun normalizeTrimsNamesAndCanonicalisesTheSecret() {
        val n = OtpValidation.normalize(OtpAccount(" GitHub ", " me ", "jbsw y3dp-ehpk 3pxp=="))
        assertEquals("GitHub", n.issuer)
        assertEquals("me", n.account)
        assertEquals("JBSWY3DPEHPK3PXP", n.secret)
    }

    @Test fun filterSearchesIssuerAndAccount() {
        val items = listOf(OtpAccount("GitHub", "me"), OtpAccount("Google", "work@example.com"), OtpAccount("", "bank"))
        fun run(q: String) = OtpValidation.filter(items, q) { it }.map { it.displayName }
        assertEquals(listOf("GitHub", "Google", "bank"), run(""))
        assertEquals(listOf("GitHub", "Google"), run(" g"))
        assertEquals(listOf("Google"), run("WORK"))
        assertEquals(emptyList<String>(), run("zzz"))
    }

    @Test fun moveReordersAndClamps() {
        val items = listOf("a", "b", "c")
        assertEquals(listOf("b", "a", "c"), OtpValidation.move(items, 0, 1))
        assertEquals(listOf("a", "c", "b"), OtpValidation.move(items, 2, -1))
        assertSame(items, OtpValidation.move(items, 0, -1))
        assertSame(items, OtpValidation.move(items, 2, 1))
        assertSame(items, OtpValidation.move(items, 7, 1))
        assertSame(items, OtpValidation.move(items, -1, 1))
    }
}
