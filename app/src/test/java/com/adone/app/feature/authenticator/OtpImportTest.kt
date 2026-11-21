package com.adone.app.feature.authenticator

import com.adone.app.feature.authenticator.domain.Base32
import com.adone.app.feature.authenticator.domain.GoogleMigration
import com.adone.app.feature.authenticator.domain.MigrationParse
import com.adone.app.feature.authenticator.domain.OtpAccount
import com.adone.app.feature.authenticator.domain.OtpAlgorithm
import com.adone.app.feature.authenticator.domain.OtpAuthUri
import com.adone.app.feature.authenticator.domain.OtpFileParse
import com.adone.app.feature.authenticator.domain.OtpImport
import com.adone.app.feature.authenticator.domain.OtpParse
import com.adone.app.feature.authenticator.domain.QrParse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64

class OtpImportTest {
    private fun ok(uri: String): OtpAccount = (OtpAuthUri.parse(uri) as OtpParse.Ok).account
    private fun unsupported(uri: String): String = (OtpAuthUri.parse(uri) as OtpParse.Unsupported).message
    private fun invalid(uri: String): String = (OtpAuthUri.parse(uri) as OtpParse.Invalid).message

    // ── otpauth:// parsing ──

    @Test fun parsesTheGoogleExample() {
        val a = ok("otpauth://totp/Example:alice@google.com?secret=JBSWY3DPEHPK3PXP&issuer=Example")
        assertEquals(OtpAccount("Example", "alice@google.com", "JBSWY3DPEHPK3PXP", OtpAlgorithm.SHA1, 6, 30), a)
    }

    @Test fun parsesAllParameters() {
        val a = ok("otpauth://totp/ACME%20Co:john.doe@email.com?secret=HXDMVJECJJWSRB3HWIZR4IFUGFTMXBOZ&issuer=ACME%20Co&algorithm=SHA512&digits=8&period=60")
        assertEquals(OtpAccount("ACME Co", "john.doe@email.com", "HXDMVJECJJWSRB3HWIZR4IFUGFTMXBOZ", OtpAlgorithm.SHA512, 8, 60), a)
    }

    @Test fun labelAndIssuerCombinations() {
        // label issuer only
        assertEquals("Big Corp" to "bob", ok("otpauth://totp/Big%20Corp:bob?secret=JBSWY3DP").let { it.issuer to it.account })
        // issuer parameter only
        assertEquals("Big Corp" to "bob", ok("otpauth://totp/bob?secret=JBSWY3DP&issuer=Big%20Corp").let { it.issuer to it.account })
        // both, and they differ: the parameter wins
        assertEquals("Param" to "bob", ok("otpauth://totp/Label:bob?secret=JBSWY3DP&issuer=Param").let { it.issuer to it.account })
        // neither
        assertEquals("" to "bob", ok("otpauth://totp/bob?secret=JBSWY3DP").let { it.issuer to it.account })
        // encoded colon and the optional space after it
        assertEquals("Big Corp" to "bob", ok("otpauth://totp/Big%20Corp%3A%20bob?secret=JBSWY3DP").let { it.issuer to it.account })
        // empty label, issuer parameter only
        assertEquals("Solo" to "", ok("otpauth://totp/?secret=JBSWY3DP&issuer=Solo").let { it.issuer to it.account })
        // a second colon belongs to the account name
        assertEquals("Corp" to "a:b", ok("otpauth://totp/Corp:a:b?secret=JBSWY3DP").let { it.issuer to it.account })
    }

    @Test fun percentDecodingHandlesUtf8AndPlus() {
        val a = ok("otpauth://totp/Caf%C3%A9%20%E2%98%95:j%C3%BCrgen%2Bx@example.com?secret=JBSWY3DP&issuer=Caf%C3%A9+%E2%98%95")
        assertEquals("Café ☕", a.issuer)
        assertEquals("jürgen+x@example.com", a.account)
        // A literal plus in the label is a plus; in the query it is a space.
        assertEquals("a+b", ok("otpauth://totp/a+b?secret=JBSWY3DP").account)
    }

    @Test fun secretIsCanonicalisedAndParameterNamesAreCaseInsensitive() {
        val a = ok("OTPAUTH://TOTP/x?SECRET=jbsw%20y3dp-ehpk3pxp%3D%3D&Algorithm=sha256&DIGITS=7&Period=45&image=https%3A%2F%2Fexample.com%2Fi.png")
        assertEquals("JBSWY3DPEHPK3PXP", a.secret)
        assertEquals(OtpAlgorithm.SHA256, a.algorithm)
        assertEquals(7, a.digits)
        assertEquals(45, a.period)
    }

    @Test fun unsupportedKindsAreRejectedNotGuessed() {
        assertEquals(OtpAuthUri.HOTP_MESSAGE, unsupported("otpauth://hotp/Example:alice?secret=JBSWY3DP&counter=3"))
        assertEquals(OtpAuthUri.STEAM_MESSAGE, unsupported("otpauth://steam/Steam:gamer?secret=JBSWY3DP"))
        assertEquals(OtpAuthUri.STEAM_MESSAGE, unsupported("otpauth://totp/Steam:gamer?secret=JBSWY3DP&issuer=Steam&digits=5"))
        assertEquals(OtpAuthUri.STEAM_MESSAGE, unsupported("otpauth://totp/gamer?secret=JBSWY3DP&encoder=steam"))
        assertTrue(unsupported("otpauth://totp/x?secret=JBSWY3DP&algorithm=MD5").contains("algorithm"))
        assertTrue(unsupported("otpauth://totp/x?secret=JBSWY3DP&digits=10").contains("10"))
        assertTrue(unsupported("otpauth://totp/x?secret=JBSWY3DP&period=10").contains("10"))
        assertTrue(unsupported("otpauth://totp/x?secret=JBSWY3DP&period=300").contains("300"))
    }

    @Test fun invalidLinks() {
        invalid("https://example.com")
        invalid("")
        invalid("otpauth://totp/x")                              // no secret
        invalid("otpauth://totp/x?secret=")
        invalid("otpauth://totp/x?secret=not%20base32%21")
        invalid("otpauth://totp/x?secret=JBSWY3DP&digits=six")
        invalid("otpauth://totp/x?secret=JBSWY3DP&period=abc")
        invalid("otpauth://yaotp/x?secret=JBSWY3DP")
        invalid("otpauth://totp/x%ZZ?secret=JBSWY3DP")           // bad percent escape
        invalid("otpauth://totp/x?secret=JBSWY3DP&issuer=%4")
    }

    @Test fun errorMessagesNeverContainTheSecret() {
        val messages = listOf(
            unsupported("otpauth://hotp/x?secret=SECRETSECRETAAAA"),
            unsupported("otpauth://totp/x?secret=SECRETSECRETAAAA&digits=10"),
            invalid("otpauth://totp/x?secret=SECRETSECRET0189"),
        )
        assertTrue(messages.none { it.contains("SECRETSECRET") })
    }

    // ── otpauth:// building ──

    @Test fun buildProducesTheExpectedLink() {
        assertEquals(
            "otpauth://totp/ACME%20Co:john%40example.com?secret=JBSWY3DPEHPK3PXP&issuer=ACME%20Co&algorithm=SHA1&digits=6&period=30",
            OtpAuthUri.build(OtpAccount("ACME Co", "john@example.com", "JBSWY3DPEHPK3PXP")),
        )
        assertEquals(
            "otpauth://totp/bob?secret=JBSWY3DP&algorithm=SHA512&digits=8&period=60",
            OtpAuthUri.build(OtpAccount("", "bob", "JBSWY3DP", OtpAlgorithm.SHA512, 8, 60)),
        )
    }

    @Test fun buildAndParseRoundTrip() {
        val accounts = listOf(
            OtpAccount("GitHub", "me@example.com", "JBSWY3DPEHPK3PXP"),
            OtpAccount("Café ☕ & Co?", "jürgen+tag@example.com / #1", "MZXW6YTBOI", OtpAlgorithm.SHA256, 7, 45),
            OtpAccount("Only issuer", "", "JBSWY3DP", OtpAlgorithm.SHA512, 8, 120),
            OtpAccount("", "only account 😀", "JBSWY3DP", OtpAlgorithm.SHA1, 6, 15),
        )
        for (a in accounts) assertEquals(a, ok(OtpAuthUri.build(a)))
    }

    // ── Google Authenticator migration ──

    /** A tiny protobuf writer, used only to make fixtures. */
    private class Proto {
        val out = ByteArrayOutputStream()
        fun varint(value: Long): Proto {
            var v = value
            while (true) {
                if (v and 0x7FL.inv() == 0L) { out.write(v.toInt()); return this }
                out.write(((v and 0x7F) or 0x80).toInt())
                v = v ushr 7
            }
        }
        fun int(field: Int, value: Long) = varint((field.toLong() shl 3) or 0).varint(value)
        fun bytes(field: Int, value: ByteArray) = varint((field.toLong() shl 3) or 2).varint(value.size.toLong()).also { out.write(value) }
        fun string(field: Int, value: String) = bytes(field, value.toByteArray(Charsets.UTF_8))
        fun fixed32(field: Int) = varint((field.toLong() shl 3) or 5).also { out.write(ByteArray(4)) }
        fun fixed64(field: Int) = varint((field.toLong() shl 3) or 1).also { out.write(ByteArray(8)) }
        fun toByteArray(): ByteArray = out.toByteArray()
    }

    private fun params(secret: ByteArray, name: String, issuer: String, algorithm: Long, digits: Long, type: Long): ByteArray =
        Proto().bytes(1, secret).string(2, name).string(3, issuer).int(4, algorithm).int(5, digits).int(6, type).toByteArray()

    private fun migrationUri(payload: ByteArray): String =
        "otpauth-migration://offline?data=" + OtpAuthUri.percentEncode(Base64.getEncoder().encodeToString(payload))

    private fun batch(uri: String) = (GoogleMigration.parse(uri) as MigrationParse.Ok).batch

    @Test fun parsesAPublishedSampleCode() {
        // Widely published sample: secret bytes "Hello!" DE AD BE EF, name "Example:alice@google.com", issuer "Example", TOTP.
        val b = batch("otpauth-migration://offline?data=CjEKCkhlbGxvId6tvu8SGEV4YW1wbGU6YWxpY2VAZ29vZ2xlLmNvbRoHRXhhbXBsZTAC")
        assertEquals(listOf(OtpAccount("Example", "alice@google.com", "JBSWY3DPEHPK3PXP", OtpAlgorithm.SHA1, 6, 30)), b.accounts)
        assertTrue(b.skipped.isEmpty())
        assertEquals(1, b.batchSize)
        assertEquals(0, b.batchIndex)
    }

    @Test fun parsesSeveralAccountsWithAlgorithmsDigitsAndBatchInfo() {
        val key1 = ByteArray(20) { it.toByte() }
        val key2 = ByteArray(32) { (it * 7).toByte() }
        val payload = Proto()
            .bytes(1, params(key1, "GitHub:me@example.com", "GitHub", 1, 1, 2))
            .bytes(1, params(key2, "work", "", 2, 2, 2))
            .bytes(1, params(key1, "Corp: spaced", "", 3, 0, 2))      // issuer taken from the name
            .bytes(1, params(key1, "other:name", "Issuer", 0, 0, 2))  // prefix differs from the issuer: name kept whole
            .int(2, 1).int(3, 3).int(4, 1).int(5, 987654321)
            .toByteArray()
        val b = batch(migrationUri(payload))
        assertEquals(
            listOf(
                OtpAccount("GitHub", "me@example.com", Base32.encode(key1), OtpAlgorithm.SHA1, 6, 30),
                OtpAccount("", "work", Base32.encode(key2), OtpAlgorithm.SHA256, 8, 30),
                OtpAccount("Corp", "spaced", Base32.encode(key1), OtpAlgorithm.SHA512, 6, 30),
                OtpAccount("Issuer", "other:name", Base32.encode(key1), OtpAlgorithm.SHA1, 6, 30),
            ),
            b.accounts,
        )
        assertEquals(3, b.batchSize)
        assertEquals(1, b.batchIndex)
        assertEquals(987654321, b.batchId)
    }

    @Test fun skipsWhatCannotProduceCorrectCodes() {
        val key = ByteArray(10) { 1 }
        val payload = Proto()
            .bytes(1, params(key, "counter", "A", 1, 1, 1))            // HOTP
            .bytes(1, params(key, "md5", "B", 4, 1, 2))                // MD5
            .bytes(1, params(key, "untyped", "C", 1, 1, 0))            // unspecified type
            .bytes(1, params(ByteArray(0), "empty", "D", 1, 1, 2))     // no secret
            .bytes(1, params(key, "digits", "E", 1, 3, 2))             // unknown digit count
            .bytes(1, params(key, "good", "F", 1, 1, 2))
            .toByteArray()
        val b = batch(migrationUri(payload))
        assertEquals(listOf("F"), b.accounts.map { it.issuer })
        assertEquals(5, b.skipped.size)
        assertTrue(b.skipped[0].startsWith("A – counter") && b.skipped[0].contains("HOTP"))
        assertTrue(b.skipped.none { it.contains(Base32.encode(key)) })
    }

    @Test fun unknownFieldsOfEveryWireTypeAreSkipped() {
        val key = ByteArray(10) { 9 }
        val inner = Proto().int(9, 300).fixed32(10).bytes(1, key).fixed64(11).string(12, "future").string(2, "acc").int(6, 2).toByteArray()
        val payload = Proto().fixed64(20).bytes(1, inner).string(21, "x").fixed32(22).int(23, Long.MAX_VALUE).toByteArray()
        val b = batch(migrationUri(payload))
        assertEquals(listOf(OtpAccount("", "acc", Base32.encode(key))), b.accounts)
    }

    @Test fun toleratesUnescapedAndUrlSafeBase64() {
        val key = ByteArray(15) { (0xF8 + it).toByte() } // produces '+' and '/' in Base64
        val payload = Proto().bytes(1, params(key, "n", "i", 1, 1, 2)).toByteArray()
        val standard = Base64.getEncoder().encodeToString(payload)
        assertTrue(standard.contains('+') || standard.contains('/'))
        val expected = listOf(OtpAccount("i", "n", Base32.encode(key)))
        assertEquals(expected, batch("otpauth-migration://offline?data=$standard").accounts)
        assertEquals(expected, batch("otpauth-migration://offline?data=" + standard.trimEnd('=')).accounts)
        assertEquals(expected, batch("otpauth-migration://offline?data=" + Base64.getUrlEncoder().withoutPadding().encodeToString(payload)).accounts)
        assertEquals(expected, batch(migrationUri(payload)).accounts)
    }

    @Test fun damagedMigrationCodesAreReportedNotCrashed() {
        fun bad(uri: String) = assertTrue(uri, GoogleMigration.parse(uri) is MigrationParse.Invalid)
        bad("otpauth-migration://offline")
        bad("otpauth-migration://offline?data=")
        bad("otpauth-migration://offline?data=%%%")
        bad("otpauth-migration://offline?data=!!!!")
        bad("otpauth://totp/x?secret=JBSWY3DP")
        val payload = Proto().bytes(1, params(ByteArray(20) { 3 }, "name", "issuer", 1, 1, 2)).toByteArray()
        // Every truncation either fails cleanly or yields a shorter, still well-formed message.
        for (cut in 1 until payload.size) GoogleMigration.parse(migrationUri(payload.copyOf(cut)))
        bad(migrationUri(payload.copyOf(payload.size - 3)))
        bad(migrationUri(byteArrayOf(0x0A, 0x7F)))                       // length runs past the end
        bad(migrationUri(byteArrayOf(0x0B)))                             // group wire type
        bad(migrationUri(ByteArray(11) { 0xFF.toByte() }))               // endless varint
    }

    // ── QR text ──

    @Test fun qrTextIsClassified() {
        assertTrue(OtpImport.parseQr("otpauth://totp/x?secret=JBSWY3DP") is QrParse.Single)
        assertTrue(OtpImport.parseQr("otpauth-migration://offline?data=CjEKCkhlbGxvId6tvu8SGEV4YW1wbGU6YWxpY2VAZ29vZ2xlLmNvbRoHRXhhbXBsZTAC") is QrParse.Migration)
        assertEquals(OtpAuthUri.HOTP_MESSAGE, (OtpImport.parseQr("otpauth://hotp/x?secret=JBSWY3DP") as QrParse.Problem).message)
        assertTrue(OtpImport.parseQr("https://example.com/menu") is QrParse.Problem)
        assertTrue(OtpImport.parseQr("upi://pay?pa=someone@bank") is QrParse.Problem)
    }

    // ── text files ──

    private fun parsed(text: String) = (OtpImport.parseFile(text) as OtpFileParse.Parsed).batch

    @Test fun importsOneLinkPerLine() {
        val text = "﻿# exported accounts\r\n" +
            "otpauth://totp/GitHub:me?secret=JBSWY3DPEHPK3PXP&issuer=GitHub\r\n" +
            "\r\n" +
            "  otpauth://totp/Mail:you?secret=MZXW6YTBOI&issuer=Mail&digits=8&codeDisplay=%7B%22pinned%22%3Afalse%7D  \n" +
            "otpauth://hotp/Old:c?secret=JBSWY3DP&counter=1\n" +
            "otpauth://steam/Steam:g?secret=JBSWY3DP\n" +
            "this is not a link\n" +
            "otpauth://totp/Broken?secret=0000\n"
        val b = parsed(text)
        assertEquals(listOf("GitHub" to 6, "Mail" to 8), b.accounts.map { it.issuer to it.digits })
        assertEquals(4, b.skipped.size)
        assertTrue(b.skipped[0].startsWith("Line 5:") && b.skipped[0].contains("HOTP"))
        assertTrue(b.skipped[1].startsWith("Line 6:") && b.skipped[1].contains("Steam"))
        assertTrue(b.skipped[2].startsWith("Line 7:"))
        assertTrue(b.skipped[3].startsWith("Line 8:"))
    }

    @Test fun aMigrationLinkInsideATextFileIsExpanded() {
        val b = parsed("otpauth-migration://offline?data=CjEKCkhlbGxvId6tvu8SGEV4YW1wbGU6YWxpY2VAZ29vZ2xlLmNvbRoHRXhhbXBsZTAC\n")
        assertEquals(listOf("Example"), b.accounts.map { it.issuer })
    }

    @Test fun filesWithoutLinksAreNotRecognised() {
        assertTrue(OtpImport.parseFile("") is OtpFileParse.Unrecognised)
        assertTrue(OtpImport.parseFile("  \n \n") is OtpFileParse.Unrecognised)
        assertTrue(OtpImport.parseFile("hello\nworld\n") is OtpFileParse.Unrecognised)
        assertTrue(OtpImport.parseFile("[{\"secret\":\"JBSWY3DP\"}]") is OtpFileParse.Unrecognised)
        assertTrue(OtpImport.parseFile("{ broken json") is OtpFileParse.Unrecognised)
        assertTrue(OtpImport.parseFile("{\"something\":1}") is OtpFileParse.Unrecognised)
    }

    // ── Aegis ──

    private val aegisPlain = """
        {"version":1,"header":{"slots":null,"params":null},"db":{"version":3,"entries":[
          {"type":"totp","uuid":"a","name":"me@example.com","issuer":"GitHub","note":"","favorite":false,"icon":null,
           "info":{"secret":"JBSWY3DPEHPK3PXP","algo":"SHA1","digits":6,"period":30}},
          {"type":"totp","uuid":"b","name":"work","issuer":"Corp","info":{"secret":"mzxw6ytboi","algo":"SHA256","digits":8,"period":60}},
          {"type":"hotp","uuid":"c","name":"old","issuer":"Bank","info":{"secret":"JBSWY3DP","algo":"SHA1","digits":6,"counter":4}},
          {"type":"steam","uuid":"d","name":"gamer","issuer":"Steam","info":{"secret":"JBSWY3DP","algo":"SHA1","digits":5,"period":30}},
          {"type":"totp","uuid":"e","name":"bad","issuer":"Bad","info":{"secret":"JBSWY3DP","algo":"MD5","digits":6,"period":30}},
          {"type":"totp","uuid":"f","name":"nosecret","issuer":"Empty","info":{"algo":"SHA1","digits":6,"period":30}}
        ]}}
    """.trimIndent()

    @Test fun importsAegisPlainBackup() {
        val b = parsed(aegisPlain)
        assertEquals("Aegis backup", b.source)
        assertEquals(
            listOf(
                OtpAccount("GitHub", "me@example.com", "JBSWY3DPEHPK3PXP", OtpAlgorithm.SHA1, 6, 30),
                OtpAccount("Corp", "work", "MZXW6YTBOI", OtpAlgorithm.SHA256, 8, 60),
            ),
            b.accounts,
        )
        assertEquals(4, b.skipped.size)
        assertTrue(b.skipped[0].startsWith("Bank – old"))
        assertTrue(b.skipped[1].contains("Steam"))
        assertTrue(b.skipped[2].contains("algorithm"))
        assertTrue(b.skipped[3].contains("no secret"))
    }

    @Test fun detectsEncryptedAegisBackup() {
        val encrypted = """{"version":1,"header":{"slots":[{"type":1,"uuid":"x","key":"00","key_params":{"nonce":"00","tag":"00"},"n":32768,"r":8,"p":1,"salt":"00"}],"params":{"nonce":"00","tag":"00"}},"db":"QUJDREVGRw=="}"""
        assertEquals("Aegis", (OtpImport.parseFile(encrypted) as OtpFileParse.Encrypted).app)
    }

    // ── 2FAS ──

    private val twoFasPlain = """
        {"services":[
          {"name":"GitHub","secret":"JBSWY3DPEHPK3PXP","updatedAt":1700000000000,
           "otp":{"label":"me@example.com","account":"me@example.com","issuer":"GitHub","digits":6,"period":30,"algorithm":"SHA1","tokenType":"TOTP","source":"manual"},
           "order":{"position":0}},
          {"name":"Mail","secret":"mzxw 6ytb oi","otp":{"account":"you","digits":8,"period":60,"algorithm":"SHA512","tokenType":"TOTP"}},
          {"name":"Minimal","secret":"JBSWY3DP","otp":{"tokenType":"TOTP"}},
          {"name":"Counter","secret":"JBSWY3DP","otp":{"account":"c","tokenType":"HOTP","counter":2}},
          {"name":"Steam","secret":"JBSWY3DP","otp":{"account":"g","tokenType":"STEAM"}}
        ],"groups":[],"updatedAt":1700000000000,"schemaVersion":4,"appVersionCode":5000000,"appVersionName":"5.0.0","appOrigin":"android"}
    """.trimIndent()

    @Test fun imports2fasBackup() {
        val b = parsed(twoFasPlain)
        assertEquals("2FAS backup", b.source)
        assertEquals(
            listOf(
                OtpAccount("GitHub", "me@example.com", "JBSWY3DPEHPK3PXP", OtpAlgorithm.SHA1, 6, 30),
                OtpAccount("Mail", "you", "MZXW6YTBOI", OtpAlgorithm.SHA512, 8, 60),
                OtpAccount("Minimal", "", "JBSWY3DP", OtpAlgorithm.SHA1, 6, 30),
            ),
            b.accounts,
        )
        assertEquals(2, b.skipped.size)
    }

    @Test fun detectsEncrypted2fasAndEnteBackups() {
        val twoFas = """{"services":[],"servicesEncrypted":"abc:def:ghi","reference":"xyz","schemaVersion":4}"""
        assertEquals("2FAS", (OtpImport.parseFile(twoFas) as OtpFileParse.Encrypted).app)
        val ente = """{"version":1,"kdfParams":{"memLimit":4096,"opsLimit":3,"salt":"AAAA"},"encryptedData":"BBBB","encryptionNonce":"CCCC"}"""
        assertEquals("Ente Auth", (OtpImport.parseFile(ente) as OtpFileParse.Encrypted).app)
        assertTrue(OtpImport.parseFile("""{"encrypted":true,"data":"x"}""") is OtpFileParse.Encrypted)
        assertTrue(OtpImport.ENCRYPTED_HELP.contains("unencrypted"))
    }

    // ── duplicates and export ──

    @Test fun duplicatesAreMarkedAgainstExistingAndWithinTheImport() {
        val a = OtpAccount("GitHub", "me", "JBSWY3DPEHPK3PXP")
        val b = OtpAccount("Mail", "you", "MZXW6YTBOI")
        val marked = OtpImport.markDuplicates(
            existing = listOf(a),
            incoming = listOf(
                a.copy(issuer = "github", secret = "jbsw y3dp ehpk 3pxp"), // same account, different spelling
                b,
                b,                                                          // repeated inside the import
                a.copy(account = "other"),                                  // same secret, other name: not an exact duplicate
                a.copy(digits = 8),
            ),
        )
        assertEquals(listOf(true, false, true, false, false), marked.map { it.duplicate })
        assertTrue(OtpImport.markDuplicates(emptyList(), emptyList()).isEmpty())
    }

    @Test fun exportedLinesImportBackUnchanged() {
        val accounts = listOf(
            OtpAccount("GitHub", "me@example.com", "JBSWY3DPEHPK3PXP"),
            OtpAccount("Café", "jürgen", "MZXW6YTBOI", OtpAlgorithm.SHA256, 8, 60),
            OtpAccount("", "plain", "JBSWY3DP", OtpAlgorithm.SHA512, 7, 15),
        )
        val text = OtpImport.exportLines(accounts)
        assertEquals(3, text.trim().lines().size)
        assertTrue(text.endsWith("\n"))
        val back = parsed(text)
        assertEquals(accounts, back.accounts)
        assertTrue(back.skipped.isEmpty())
        assertEquals("", OtpImport.exportLines(emptyList()))
        assertFalse(OtpImport.parseFile(OtpImport.exportLines(emptyList())) is OtpFileParse.Parsed)
    }
}
