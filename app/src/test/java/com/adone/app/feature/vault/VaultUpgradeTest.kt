package com.adone.app.feature.vault

import com.adone.app.feature.vault.domain.Csv
import com.adone.app.feature.vault.domain.CsvMapping
import com.adone.app.feature.vault.domain.CustomField
import com.adone.app.feature.vault.domain.HealthInput
import com.adone.app.feature.vault.domain.ImportItem
import com.adone.app.feature.vault.domain.ImportParse
import com.adone.app.feature.vault.domain.PasswordGenerator
import com.adone.app.feature.vault.domain.PasswordHealth
import com.adone.app.feature.vault.domain.PasswordHistoryEntry
import com.adone.app.feature.vault.domain.PasswordStrength
import com.adone.app.feature.vault.domain.VaultExport
import com.adone.app.feature.vault.domain.VaultFilter
import com.adone.app.feature.vault.domain.VaultHistory
import com.adone.app.feature.vault.domain.VaultImport
import com.adone.app.feature.vault.domain.VaultKinds
import com.adone.app.feature.vault.domain.VaultPayload
import com.adone.app.feature.vault.domain.VaultPayloadCodec
import com.adone.app.feature.vault.domain.VaultTotp
import com.adone.app.feature.vault.domain.VaultValidation
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultUpgradeTest {
    private fun batch(text: String) = (VaultImport.parse(text) as ImportParse.Parsed).batch

    // ── payload: new fields ──

    private val full = VaultPayload(
        title = "Mail", username = "me@example.com", password = "pw", urls = listOf("https://a.example", "https://b.example"),
        totp = "JBSWY3DPEHPK3PXP", notes = "n", favorite = true, folder = "Work",
        fields = listOf(CustomField("PIN", "1234", hidden = true), CustomField("Hint", "blue")),
        history = listOf(PasswordHistoryEntry("old1", 2000), PasswordHistoryEntry("old0", 1000)), passwordChangedAt = 3000,
    )

    @Test fun loginWithAllNewFieldsRoundTrips() {
        assertEquals(full, VaultPayloadCodec.decodeOrNull(VaultPayloadCodec.encode(VaultKinds.LOGIN, full)))
    }

    @Test fun folderFavouriteAndCustomFieldsRoundTripForEveryCategory() {
        for (kind in VaultKinds.all) {
            val p = VaultPayload(title = "T", notes = "n", favorite = true, folder = "F", fields = listOf(CustomField("a", "b", true)))
            assertEquals(kind, p, VaultPayloadCodec.decodeOrNull(VaultPayloadCodec.encode(kind, p)))
        }
    }

    @Test fun version1PayloadWithSingleUrlStillDecodes() {
        val p = VaultPayloadCodec.decodeOrNull("""{"v":1,"title":"Old","username":"u","password":"p","url":"https://old.example","notes":""}""")!!
        assertEquals(listOf("https://old.example"), p.urls)
        assertEquals(0L, p.passwordChangedAt)
        assertTrue(p.fields.isEmpty() && p.history.isEmpty() && !p.favorite && p.folder.isEmpty())
        // The main address is still written under the old key.
        assertEquals("https://a.example", JSONObject(VaultPayloadCodec.encode(VaultKinds.LOGIN, full)).getString("url"))
    }

    @Test fun decodeToleratesMalformedLists() {
        val p = VaultPayloadCodec.decodeOrNull("""{"title":"T","urls":"nope","fields":[1,null,{"name":"k"}],"history":[{"password":""},{"password":"x"}],"favorite":"yes"}""")!!
        assertTrue(p.urls.isEmpty())
        assertEquals(listOf(CustomField("k", "", false)), p.fields)
        assertEquals(listOf(PasswordHistoryEntry("x", 0)), p.history)
        assertFalse(p.favorite)
    }

    @Test fun secretsNeverAppearInToString() {
        assertFalse(full.toString().contains("pw"))
        assertFalse(CustomField("PIN", "1234").toString().contains("1234"))
        assertFalse(PasswordHistoryEntry("old1", 1).toString().contains("old1"))
    }

    // ── validation of the new fields ──

    @Test fun urlsTotpFolderAndFieldsAreValidated() {
        assertTrue(VaultValidation.validate(VaultKinds.LOGIN, full).ok)
        assertNotNull(VaultValidation.validate(VaultKinds.LOGIN, full.copy(urls = listOf("https://ok.example", "has space"))).url)
        assertNotNull(VaultValidation.validate(VaultKinds.LOGIN, full.copy(urls = List(VaultValidation.MAX_URLS + 1) { "https://$it.example" })).url)
        assertNotNull(VaultValidation.validate(VaultKinds.LOGIN, full.copy(totp = "not base32 0189")).totp)
        assertNotNull(VaultValidation.validate(VaultKinds.LOGIN, full.copy(totp = "otpauth://hotp/x?secret=JBSWY3DP")).totp)
        assertNull(VaultValidation.validate(VaultKinds.LOGIN, full.copy(totp = "")).totp)
        assertNotNull(VaultValidation.validate(VaultKinds.LOGIN, full.copy(folder = "f".repeat(VaultValidation.MAX_FOLDER + 1))).folder)
        assertNotNull(VaultValidation.validate(VaultKinds.LOGIN, full.copy(fields = listOf(CustomField("", "value")))).fields)
        assertNotNull(VaultValidation.validate(VaultKinds.NOTE, VaultPayload(title = "T", notes = "n", fields = List(VaultValidation.MAX_CUSTOM_FIELDS + 1) { CustomField("n$it", "v") })).fields)
    }

    @Test fun normalizeCleansUrlsAndDropsEmptyCustomFields() {
        val n = VaultValidation.normalize(
            VaultKinds.LOGIN,
            full.copy(urls = listOf(" https://a.example ", "", "https://a.example", "https://c.example"), folder = "  Work ", fields = listOf(CustomField(" k ", " v "), CustomField("", ""))),
        )
        assertEquals(listOf("https://a.example", "https://c.example"), n.urls)
        assertEquals("Work", n.folder)
        assertEquals(listOf(CustomField("k", " v ")), n.fields) // values are never trimmed
        // Fields of other categories are dropped, the shared ones are kept.
        val note = VaultValidation.normalize(VaultKinds.NOTE, full)
        assertTrue(note.urls.isEmpty() && note.totp.isEmpty() && note.history.isEmpty() && note.password.isEmpty())
        assertTrue(note.favorite && note.folder == "Work" && note.fields.size == 2)
    }

    @Test fun identityAndNoteMayRelyOnCustomFields() {
        val fields = listOf(CustomField("Email", "a@b.c"))
        assertTrue(VaultValidation.validate(VaultKinds.IDENTITY, VaultPayload(title = "Me", fields = fields)).ok)
        assertTrue(VaultValidation.validate(VaultKinds.NOTE, VaultPayload(title = "N", fields = fields)).ok)
    }

    @Test fun filterByFolderFavouriteAndWiderSearch() {
        fun m(p: VaultPayload, f: VaultFilter, kind: String = VaultKinds.LOGIN) = VaultValidation.matches(kind, p, f)
        assertTrue(m(full, VaultFilter()))
        assertTrue(m(full, VaultFilter(query = "EXAMPLE")))          // username
        assertTrue(m(full, VaultFilter(query = "b.exam")))           // second website
        assertTrue(m(full, VaultFilter(query = "work")))             // folder
        assertFalse(m(full, VaultFilter(query = "pw")))              // never the password
        assertFalse(m(full, VaultFilter(query = "1234")))            // never custom field values
        assertTrue(m(full, VaultFilter(folder = "work")))
        assertFalse(m(full, VaultFilter(folder = "")))
        assertTrue(m(full.copy(folder = ""), VaultFilter(folder = "")))
        assertFalse(m(full.copy(favorite = false), VaultFilter(favoritesOnly = true)))
        assertFalse(m(full, VaultFilter(category = VaultKinds.CARD)))
        assertEquals(listOf("home", "Work"), VaultValidation.folders(listOf(full, full.copy(folder = "work"), full.copy(folder = " home "), full.copy(folder = ""))))
    }

    // ── password history ──

    @Test fun historyTracksReplacedPasswords() {
        val created = VaultHistory.onSave(null, VaultPayload(title = "T", password = "p1"), now = 100)
        assertEquals(100L, created.passwordChangedAt)
        assertTrue(created.history.isEmpty())

        val untouched = VaultHistory.onSave(created, created.copy(title = "T2", history = emptyList(), passwordChangedAt = 0), now = 200)
        assertEquals(100L, untouched.passwordChangedAt)

        var p = created
        for (i in 2..8) p = VaultHistory.onSave(p, p.copy(password = "p$i"), now = i * 100L)
        assertEquals("p8", p.password)
        assertEquals(800L, p.passwordChangedAt)
        assertEquals(VaultHistory.MAX_ENTRIES, p.history.size)
        assertEquals(listOf("p7", "p6", "p5", "p4", "p3"), p.history.map { it.password })
        assertEquals(800L, p.history.first().replacedAt)
    }

    @Test fun historyEdgeCases() {
        // No password yet: nothing to record.
        assertEquals(0L, VaultHistory.onSave(null, VaultPayload(title = "T"), 5).passwordChangedAt)
        // First password on an existing item: no empty history entry.
        val first = VaultHistory.onSave(VaultPayload(title = "T"), VaultPayload(title = "T", password = "x"), 9)
        assertTrue(first.history.isEmpty())
        assertEquals(9L, first.passwordChangedAt)
        // Password removed: the old one is remembered, the date is cleared.
        val removed = VaultHistory.onSave(first, first.copy(password = ""), 20)
        assertEquals(listOf("x"), removed.history.map { it.password })
        assertEquals(0L, removed.passwordChangedAt)
        // An imported item keeps the date from its file.
        assertEquals(77L, VaultHistory.onSave(null, VaultPayload(password = "x", passwordChangedAt = 77), 500).passwordChangedAt)
    }

    // ── TOTP inside a login (RFC 6238 Appendix B, RFC 4226 Appendix D) ──

    private val sha1Key = "12345678901234567890".toByteArray()

    @Test fun totpEngineMatchesTheRfcVectors() {
        listOf("755224", "287082", "359152", "969429", "338314", "254676", "287922", "162583", "399871", "520489")
            .forEachIndexed { i, code -> assertEquals(code, VaultTotp.hotp(sha1Key, i.toLong())) }
        val times = longArrayOf(59, 1111111109, 1111111111, 1234567890, 2000000000, 20000000000)
        val sha1 = listOf("94287082", "07081804", "14050471", "89005924", "69279037", "65353130")
        val sha256 = listOf("46119246", "68084774", "67062674", "91819424", "90698825", "77737706")
        val sha512 = listOf("90693936", "25091201", "99943326", "93441116", "38618901", "47863826")
        val key256 = "12345678901234567890123456789012".toByteArray()
        val key512 = "1234567890123456789012345678901234567890123456789012345678901234".toByteArray()
        times.forEachIndexed { i, t ->
            assertEquals(sha1[i], VaultTotp.hotp(sha1Key, t / 30, 8, "SHA1"))
            assertEquals(sha256[i], VaultTotp.hotp(key256, t / 30, 8, "SHA256"))
            assertEquals(sha512[i], VaultTotp.hotp(key512, t / 30, 8, "SHA512"))
        }
    }

    @Test fun totpKeyAsBase32OrLink() {
        // GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ is Base32 of the RFC's SHA-1 key.
        val plain = VaultTotp.parse("gezd gnbv gy3t qojq gezd gnbv gy3t qojq")!!
        assertArrayEquals(sha1Key, plain.key)
        assertEquals("287082", VaultTotp.code(plain, 59))
        assertEquals(1, VaultTotp.secondsRemaining(plain, 59))
        assertEquals(30, VaultTotp.secondsRemaining(plain, 60))
        val link = VaultTotp.parse("otpauth://totp/Site:me?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ&algorithm=SHA1&digits=8&period=30&issuer=Site")!!
        assertEquals("94287082", VaultTotp.code(link, 59))
        assertEquals("123 456", VaultTotp.group("123456"))
        assertArrayEquals("foobar".toByteArray(), VaultTotp.base32Decode("MZXW6YTBOI======"))
    }

    @Test fun unusableTotpKeysAreRejected() {
        assertNull(VaultTotp.problem(""))
        assertNull(VaultTotp.parse(""))
        for (bad in listOf(
            "hello world 01", "MZXW6Y", "steam://ABCDEFGH", "otpauth://hotp/x?secret=JBSWY3DP", "otpauth://totp/x",
            "otpauth://totp/x?secret=JBSWY3DP&digits=5", "otpauth://totp/x?secret=JBSWY3DP&period=5",
            "otpauth://totp/x?secret=JBSWY3DP&algorithm=MD5", "otpauth://totp/x?secret=JBSWY3DP&encoder=steam",
        )) {
            assertNotNull(bad, VaultTotp.problem(bad))
            assertNull(bad, VaultTotp.parse(bad))
        }
        assertFalse(VaultTotp.problem("SECRETVALUE0189")!!.contains("SECRETVALUE"))
    }

    // ── strength and health ──

    @Test fun commonPatternsAreNotRatedStrong() {
        for (weak in listOf("Password123!", "P@ssw0rd2024", "Qwerty12345", "Summer2024!", "iloveyou123", "Welcome1!", "abcdefgh12345678", "Admin@1234")) {
            assertTrue(weak, PasswordGenerator.strength(weak) <= PasswordStrength.WEAK)
        }
        // Random and long passwords keep their rating.
        assertTrue(PasswordGenerator.strength("x7#Kq9!mZp2&Lw4@") >= PasswordStrength.STRONG)
        assertTrue(PasswordGenerator.strength("vexing-cobalt-prairie-umbrella") >= PasswordStrength.STRONG)
    }

    @Test fun healthFindsReusedWeakAndOldPasswords() {
        val day = 86_400_000L
        val now = 1000 * day
        val strong = "x7#Kq9!mZp2&Lw4@"
        val report = PasswordHealth.analyse(
            listOf(
                HealthInput("a", strong, now - 10 * day),
                HealthInput("b", strong, now - 400 * day),                    // reused + old
                HealthInput("c", "Password123!", now - 366 * day),            // weak + old
                HealthInput("d", "u8&Rt5!nWq3#Yb6@", now - 365 * day),        // exactly a year: not old yet
                HealthInput("e", "k2%Vd8!sHj4&Mn7@", 0),                      // age unknown
                HealthInput("f", "", 0),                                      // no password: ignored
            ),
            now,
        )
        assertEquals(listOf(listOf("a", "b")), report.reused)
        assertEquals(2, report.reusedCount)
        assertEquals(listOf("c"), report.weak)
        assertEquals(listOf("b", "c"), report.old)
        assertEquals(5, report.checked)
        assertEquals(1, report.unknownAge)
        assertFalse(report.allGood)
        assertTrue(PasswordHealth.analyse(emptyList(), now).allGood)
    }

    // ── CSV reader (RFC 4180) ──

    @Test fun csvPlainQuotedAndEscaped() {
        assertEquals(listOf(listOf("a", "b", "c"), listOf("1", "2", "3")), Csv.parse("a,b,c\r\n1,2,3\r\n"))
        assertEquals(listOf(listOf("a", "b,c", "say \"hi\"")), Csv.parse("a,\"b,c\",\"say \"\"hi\"\"\""))
        assertEquals(listOf(listOf("line1\r\nline2", "x"), listOf("y", "")), Csv.parse("\"line1\r\nline2\",x\ny,"))
        assertEquals(listOf(listOf("", "", "")), Csv.parse(",,"))
        assertEquals(listOf(listOf("")), Csv.parse("\"\""))
        assertEquals(listOf(listOf("\"")), Csv.parse("\"\"\"\""))
    }

    @Test fun csvBomLineEndingsAndEdges() {
        assertEquals(listOf(listOf("name", "url")), Csv.parse("﻿name,url\n"))
        assertEquals(listOf(listOf("a"), listOf("b"), listOf("c")), Csv.parse("a\rb\nc\r\n"))
        assertEquals(listOf(listOf("a"), listOf(""), listOf("b")), Csv.parse("a\n\nb"))
        assertTrue(Csv.parse("").isEmpty())
        assertEquals(listOf(listOf(" a ", " b")), Csv.parse(" a , b"))                 // spaces are data
        assertEquals(listOf(listOf("it's 5\" long", "x")), Csv.parse("it's 5\" long,x")) // stray quote in a bare field
        assertEquals(listOf(listOf("unterminated,\nrest")), Csv.parse("\"unterminated,\nrest"))
        assertEquals(listOf(listOf("a;b", "c")), Csv.parse("a;b,c"))
        assertEquals(listOf(listOf("a", "b,c")), Csv.parse("a;\"b,c\"", delimiter = ';'))
    }

    @Test fun csvWriteAndParseRoundTrip() {
        val rows = listOf(
            listOf("plain", "with,comma", "with \"quote\"", "multi\nline", " padded ", "", "=1+1", "ünï ☕"),
            listOf("", "", "", "", "", "", "", ""),
        )
        assertEquals(rows, Csv.parse(Csv.write(rows)))
        assertEquals("a,\"b,c\"\r\n", Csv.write(listOf(listOf("a", "b,c"))))
    }

    // ── Bitwarden JSON ──

    private val bitwardenJson = """
    {
      "encrypted": false,
      "folders": [{"id": "f1", "name": "Work"}, {"id": "f2", "name": "Home"}],
      "items": [
        {"id": "1", "organizationId": null, "folderId": "f1", "type": 1, "reprompt": 0, "name": "GitHub", "notes": "dev account", "favorite": true,
         "fields": [{"name": "Recovery", "value": "abcd-efgh", "type": 1, "linkedId": null}, {"name": "Plan", "value": "pro", "type": 0}, {"name": "Linked", "value": null, "type": 3, "linkedId": 100}],
         "login": {"uris": [{"match": null, "uri": "https://github.com/login"}, {"match": null, "uri": "https://gist.github.com"}],
                   "username": "octo", "password": "gh-pass", "totp": "JBSWY3DPEHPK3PXP", "passwordRevisionDate": "2024-03-01T10:00:00.000Z",
                   "fido2Credentials": []},
         "passwordHistory": [{"lastUsedDate": "2023-01-01T00:00:00.000Z", "password": "older"}, {"lastUsedDate": "2024-03-01T10:00:00.000Z", "password": "old"}],
         "revisionDate": "2024-03-02T00:00:00.000Z", "creationDate": "2022-05-05T00:00:00.000Z", "deletedDate": null, "collectionIds": null},
        {"id": "2", "folderId": null, "type": 1, "name": "", "notes": null, "favorite": false,
         "login": {"uris": [{"uri": "https://www.example.org/path"}], "username": "sam", "password": "pw2", "totp": "steam://STEAMKEY",
                   "fido2Credentials": [{"credentialId": "x"}]},
         "creationDate": "2021-01-01T00:00:00.000Z"},
        {"id": "3", "folderId": "f2", "type": 3, "name": "Visa", "notes": "", "favorite": false,
         "card": {"cardholderName": "A Person", "brand": "Visa", "number": "4111111111111111", "expMonth": "9", "expYear": "2029", "code": "123"}},
        {"id": "4", "folderId": null, "type": 4, "name": "Passport", "notes": "renew early", "favorite": false,
         "identity": {"title": "Ms", "firstName": "Ada", "middleName": null, "lastName": "Lovelace", "address1": "1 Main St", "city": "London", "country": "UK",
                      "email": "ada@example.com", "phone": "555", "ssn": "111-22-3333", "passportNumber": "X1234567", "licenseNumber": null}},
        {"id": "5", "folderId": null, "type": 2, "name": "Wi-Fi", "notes": "router: hunter2", "favorite": false, "secureNote": {"type": 0}},
        {"id": "6", "type": 5, "name": "SSH key", "sshKey": {"privateKey": "x"}},
        {"id": "7", "type": 1, "name": "Trashed", "login": {"username": "t", "password": "t"}, "deletedDate": "2024-01-01T00:00:00.000Z"}
      ]
    }
    """.trimIndent()

    @Test fun bitwardenJsonImportsEveryItemType() {
        val b = batch(bitwardenJson)
        assertEquals("Bitwarden (JSON)", b.source)
        assertEquals(listOf(VaultKinds.LOGIN, VaultKinds.LOGIN, VaultKinds.CARD, VaultKinds.IDENTITY, VaultKinds.NOTE), b.items.map { it.category })

        val gh = b.items[0].payload
        assertEquals("GitHub", gh.title)
        assertEquals("octo", gh.username)
        assertEquals("gh-pass", gh.password)
        assertEquals(listOf("https://github.com/login", "https://gist.github.com"), gh.urls)
        assertEquals("JBSWY3DPEHPK3PXP", gh.totp)
        assertEquals("Work", gh.folder)
        assertTrue(gh.favorite)
        assertEquals("dev account", gh.notes)
        assertEquals(listOf(CustomField("Recovery", "abcd-efgh", true), CustomField("Plan", "pro", false)), gh.fields) // the linked field has no value
        assertEquals(listOf("old", "older"), gh.history.map { it.password })                                          // newest first
        assertEquals(java.time.Instant.parse("2024-03-01T10:00:00Z").toEpochMilli(), gh.passwordChangedAt)

        val second = b.items[1].payload
        assertEquals("example.org", second.title)                                // no name: the host is used
        assertEquals("", second.totp)                                            // Steam key cannot make correct codes…
        assertEquals(CustomField("Authenticator key (unsupported type)", "steam://STEAMKEY", true), second.fields.single()) // …but is not lost
        assertEquals(java.time.Instant.parse("2021-01-01T00:00:00Z").toEpochMilli(), second.passwordChangedAt)

        val card = b.items[2].payload
        assertEquals(listOf("A Person", "4111111111111111", "09/29", "123", "Home"), listOf(card.holder, card.number, card.expiry, card.cvv, card.folder))
        assertEquals(listOf(CustomField("Brand", "Visa")), card.fields)
        assertTrue(VaultValidation.validate(VaultKinds.CARD, card).ok)

        val id = b.items[3].payload
        assertEquals("X1234567", id.idNumber)
        assertEquals("Ms Ada Lovelace", id.fields.first { it.name == "Name" }.value)
        assertEquals("1 Main St, London, UK", id.fields.first { it.name == "Address" }.value)
        assertTrue(id.fields.first { it.name == "Social security number" }.hidden)
        assertEquals("renew early", id.notes)

        assertEquals("router: hunter2", b.items[4].payload.notes)
        assertEquals(4, b.notes.size) // trash, unsupported type, passkeys, the unusable authenticator key
        assertTrue(b.notes.any { it.contains("passkey", true) } && b.notes.any { it.contains("trash", true) } && b.notes.any { it.contains("SSH") })
        assertTrue(b.notes.none { it.contains("gh-pass") || it.contains("STEAMKEY") })
    }

    @Test fun encryptedBitwardenExportsAreDetected() {
        val account = """{"encrypted":true,"encKeyValidation_DO_NOT_EDIT":"2.abc|def|ghi","folders":[],"items":[{"name":"2.x|y|z"}]}"""
        val password = """{"encrypted":true,"passwordProtected":true,"salt":"abc","kdfType":0,"kdfIterations":600000,"encKeyValidation_DO_NOT_EDIT":"2.x","data":"2.y"}"""
        for (text in listOf(account, password)) {
            val help = (VaultImport.parse(text) as ImportParse.Encrypted).help
            assertTrue(help.contains("Export vault") && help.contains(".json"))
        }
    }

    @Test fun unreadableFilesAreReported() {
        assertTrue(VaultImport.parse("") is ImportParse.Unrecognised)
        assertTrue(VaultImport.parse("{ not json") is ImportParse.Unrecognised)
        assertTrue(VaultImport.parse("{\"hello\":1}") is ImportParse.Unrecognised)
        assertTrue(VaultImport.parse("[1,2]") is ImportParse.Unrecognised)
        assertTrue(VaultImport.parse("just some words\nand more words\n") is ImportParse.Unrecognised)
    }

    @Test fun itemsLongerThanTheVaultAllowsAreCountedNotTruncated() {
        val long = "x".repeat(VaultValidation.MAX_NOTES + 1)
        val b = batch("""{"encrypted":false,"items":[{"type":2,"name":"Big","notes":"$long"},{"type":2,"name":"Ok","notes":"fine"}]}""")
        assertEquals(listOf("Ok"), b.items.map { it.payload.title })
        assertTrue(b.notes.single().startsWith("1 item(s)"))
    }

    // ── CSV layouts ──

    @Test fun bitwardenCsv() {
        val csv = "folder,favorite,type,name,notes,fields,reprompt,login_uri,login_username,login_password,login_totp\r\n" +
            "Work,1,login,GitHub,\"two\nlines\",\"Plan: pro\nloose text\",0,\"https://github.com,https://gist.github.com\",octo,\"p,w\"\"x\",JBSWY3DPEHPK3PXP\r\n" +
            ",,note,Wi-Fi,router: hunter2,,0,,,,\r\n" +
            ",,card,Visa,,,0,,,,\r\n"
        val b = batch(csv)
        assertEquals("Bitwarden (CSV)", b.source)
        assertEquals(listOf(VaultKinds.LOGIN, VaultKinds.NOTE), b.items.map { it.category })
        val p = b.items[0].payload
        assertEquals("p,w\"x", p.password)
        assertEquals(listOf("https://github.com", "https://gist.github.com"), p.urls)
        assertEquals("two\nlines", p.notes)
        assertEquals(listOf(CustomField("Plan", "pro"), CustomField("Field", "loose text")), p.fields)
        assertTrue(p.favorite && p.folder == "Work" && p.totp == "JBSWY3DPEHPK3PXP")
        assertEquals(1, b.notes.size)
    }

    @Test fun chromeEdgeAndBraveCsv() {
        val withNote = "﻿name,url,username,password,note\n" +
            "example.com,https://example.com/login,me@example.com,\"s3cr,et\",my note\n" +
            ",https://www.shop.example/account,buyer,pw,\n" +
            "\n"
        val b = batch(withNote)
        assertTrue(b.source.contains("Chrome"))
        assertEquals(2, b.items.size)
        assertEquals(listOf("example.com", "me@example.com", "s3cr,et", "my note"), b.items[0].payload.let { listOf(it.title, it.username, it.password, it.notes) })
        assertEquals("shop.example", b.items[1].payload.title)
        assertEquals(0L, b.items[0].payload.passwordChangedAt) // the file has no dates
        // Older Chrome and Edge: no note column.
        assertEquals("pw", batch("name,url,username,password\nx,https://x.example,u,pw\n").items.single().payload.password)
    }

    @Test fun firefoxCsv() {
        val csv = "\"url\",\"username\",\"password\",\"httpRealm\",\"formActionOrigin\",\"guid\",\"timeCreated\",\"timeLastUsed\",\"timePasswordChanged\"\n" +
            "\"https://accounts.example.com\",\"fox\",\"p\"\"w\",,\"https://accounts.example.com\",\"{abc}\",\"1600000000000\",\"1700000000000\",\"1650000000000\"\n"
        val p = batch(csv).items.single().payload
        assertEquals(listOf("accounts.example.com", "fox", "p\"w"), listOf(p.title, p.username, p.password))
        assertEquals(1650000000000L, p.passwordChangedAt)
        assertEquals(listOf("https://accounts.example.com"), p.urls)
    }

    @Test fun genericCsvNeedsAMappingAndGuessesItFromTheHeader() {
        assertTrue(VaultImport.parse("Title,x\nBank,1\n") is ImportParse.NeedsMapping)
        val text = "Account,Login Name,Password,Web Site,Comments,Group\nBank,me,pw1,https://bank.example,main,Money\n,,,,,\nShop,you,pw2,,,\n"
        val needs = VaultImport.parse(text) as ImportParse.NeedsMapping
        assertEquals(CsvMapping(hasHeader = true, title = 0, url = 3, username = 1, password = 2, notes = 4, totp = null, folder = 5), needs.guess)
        assertNull(needs.guess.problem())
        val b = VaultImport.genericCsv(needs.rows, needs.guess)
        assertEquals(listOf("Bank", "Shop"), b.items.map { it.payload.title })
        assertEquals(listOf("me", "pw1", "main", "Money"), b.items[0].payload.let { listOf(it.username, it.password, it.notes, it.folder) })
        assertEquals(listOf("https://bank.example"), b.items[0].payload.urls)
    }

    @Test fun genericCsvWithoutHeader() {
        val needs = VaultImport.parse("Bank,me,pw1\nShop,you,pw2\n") as ImportParse.NeedsMapping
        assertEquals(CsvMapping(hasHeader = false), needs.guess)
        assertNotNull(needs.guess.problem())
        assertNotNull(CsvMapping(password = 2).problem())                 // nothing to name the item by
        val mapping = CsvMapping(hasHeader = false, title = 0, username = 1, password = 2)
        assertNull(mapping.problem())
        assertEquals(listOf("pw1", "pw2"), VaultImport.genericCsv(needs.rows, mapping).items.map { it.payload.password })
        // A column index beyond a short row reads as empty instead of failing.
        assertEquals("", VaultImport.genericCsv(listOf(listOf("only")), CsvMapping(hasHeader = false, title = 0, password = 9)).items.single().payload.password)
    }

    // ── duplicates ──

    @Test fun duplicatesAreMarked() {
        val a = ImportItem(VaultKinds.LOGIN, VaultPayload(title = "GitHub", username = "octo", password = "p", urls = listOf("https://github.com")))
        val incoming = listOf(
            ImportItem(VaultKinds.LOGIN, a.payload.copy(title = "github", folder = "Elsewhere", favorite = true)), // same content
            ImportItem(VaultKinds.LOGIN, a.payload.copy(password = "changed")),
            ImportItem(VaultKinds.NOTE, VaultPayload(title = "GitHub", notes = "n")),
            ImportItem(VaultKinds.NOTE, VaultPayload(title = "GitHub", notes = "n")),                              // repeated in the file
        )
        assertEquals(listOf(true, false, false, true), VaultImport.markDuplicates(listOf(a), incoming).map { it.duplicate })
    }

    // ── export ──

    private val exportItems = listOf(
        ImportItem(VaultKinds.LOGIN, full),
        ImportItem(VaultKinds.CARD, VaultPayload(title = "Visa", holder = "A Person", number = "4111 1111 1111 1111", expiry = "09/29", cvv = "123", folder = "Home", fields = listOf(CustomField("Brand", "Visa")))),
        ImportItem(VaultKinds.IDENTITY, VaultPayload(title = "Passport", idNumber = "X1234567", issuer = "Gov", expiry = "2031-04-01", notes = "renew", fields = listOf(CustomField("Email", "a@b.c")))),
        ImportItem(VaultKinds.NOTE, VaultPayload(title = "Wi-Fi", notes = "router: \"hunter2\", ok", favorite = true)),
    )

    @Test fun bitwardenJsonExportHasBitwardensShape() {
        val root = JSONObject(VaultExport.bitwardenJson(exportItems, now = 1_700_000_000_000))
        assertFalse(root.getBoolean("encrypted"))
        assertEquals(setOf("Home", "Work"), (0 until root.getJSONArray("folders").length()).map { root.getJSONArray("folders").getJSONObject(it).getString("name") }.toSet())
        val items = root.getJSONArray("items")
        assertEquals(listOf(1, 3, 4, 2), (0 until items.length()).map { items.getJSONObject(it).getInt("type") })
        val login = items.getJSONObject(0)
        assertEquals("https://b.example", login.getJSONObject("login").getJSONArray("uris").getJSONObject(1).getString("uri"))
        assertEquals("JBSWY3DPEHPK3PXP", login.getJSONObject("login").getString("totp"))
        assertEquals(1, login.getJSONArray("fields").getJSONObject(0).getInt("type")) // hidden
        assertEquals(2, login.getJSONArray("passwordHistory").length())
        val card = items.getJSONObject(1).getJSONObject("card")
        assertEquals(listOf("4111111111111111", "9", "2029", "Visa"), listOf(card.getString("number"), card.getString("expMonth"), card.getString("expYear"), card.getString("brand")))
        assertEquals(0, items.getJSONObject(3).getJSONObject("secureNote").getInt("type"))
        assertTrue(items.getJSONObject(3).isNull("folderId"))
    }

    @Test fun bitwardenJsonExportImportsBackUnchanged() {
        val back = batch(VaultExport.bitwardenJson(exportItems, now = 1_700_000_000_000))
        assertTrue(back.notes.isEmpty())
        assertEquals(exportItems.map { it.category }, back.items.map { it.category })
        assertEquals(full, back.items[0].payload)
        // The card number comes back without the display spaces; everything else is the same.
        assertEquals(exportItems[1].payload.copy(number = "4111111111111111"), back.items[1].payload)
        assertEquals(exportItems[2].payload, back.items[2].payload)
        assertEquals(exportItems[3].payload, back.items[3].payload)
        assertTrue(VaultImport.markDuplicates(exportItems, back.items).all { it.duplicate })
    }

    @Test fun genericCsvExportImportsBack() {
        val csv = VaultExport.genericCsv(exportItems)
        val rows = Csv.parse(csv)
        assertEquals(VaultExport.CSV_HEADER, rows.first())
        assertEquals(5, rows.size)
        assertEquals("router: \"hunter2\", ok", rows[4][VaultExport.CSV_HEADER.indexOf("notes")])
        val back = batch(csv)
        assertEquals("AD ONE vault (CSV)", back.source)
        assertEquals(exportItems.map { it.category }, back.items.map { it.category })
        val login = back.items[0].payload
        // Documented losses of the CSV: no password history or change date, custom fields come back hidden.
        assertEquals(full.copy(history = emptyList(), passwordChangedAt = 0, fields = full.fields.map { it.copy(hidden = true) }), login)
        assertEquals(exportItems[1].payload.number, back.items[1].payload.number)
        assertEquals("2031-04-01", back.items[2].payload.expiry)
        assertEquals("", VaultExport.genericCsv(emptyList()).lines().drop(1).joinToString("").trim())
    }
}
