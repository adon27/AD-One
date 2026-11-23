package com.adone.app.feature.vault.passkey

import com.adone.app.feature.vault.domain.VaultKinds
import com.adone.app.feature.vault.domain.VaultPayloadCodec
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.security.KeyFactory
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.X509EncodedKeySpec

class PasskeyCoreTest {
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    private fun ok(json: String) = (PasskeyRequests.parseCreate(json) as PasskeyParse.Ok).value
    private fun okGet(json: String) = (PasskeyRequests.parseGet(json) as PasskeyParse.Ok).value

    private val createJson = """
        {"rp":{"id":"example.com","name":"Example"},
         "user":{"id":"dXNlci0x","name":"sam@example.com","displayName":"Sam"},
         "challenge":"AAECAwQFBgcICQoLDA0ODw",
         "pubKeyCredParams":[{"type":"public-key","alg":-257},{"type":"public-key","alg":-7}],
         "excludeCredentials":[{"type":"public-key","id":"AQID"},{"type":"other","id":"BAUG"},{"id":"!!"}],
         "authenticatorSelection":{"residentKey":"required","userVerification":"required"},"attestation":"direct"}
    """.trimIndent()

    // ── base64url ──

    @Test fun base64url_has_no_padding_and_uses_the_url_alphabet() {
        assertEquals("-_8", B64Url.encode(byteArrayOf(0xfb.toByte(), 0xff.toByte())))
        assertEquals("AA", B64Url.encode(byteArrayOf(0)))
    }

    @Test fun base64url_decoding_tolerates_padding_and_the_standard_alphabet_but_not_other_text() {
        assertArrayEquals(byteArrayOf(0xfb.toByte(), 0xff.toByte()), B64Url.decodeOrNull("-_8"))
        assertArrayEquals(byteArrayOf(0xfb.toByte(), 0xff.toByte()), B64Url.decodeOrNull("+/8="))
        assertArrayEquals(ByteArray(0), B64Url.decodeOrNull(""))
        assertNull(B64Url.decodeOrNull("not base64!"))
        assertNull(B64Url.decodeOrNull("A"))
        assertNull(B64Url.decodeOrNull("A".repeat(20_000)))
    }

    // ── CBOR (RFC 8949 appendix A values) ──

    @Test fun cbor_integers_use_the_shortest_form() {
        assertEquals("00", hex(Cbor().int(0).toByteArray()))
        assertEquals("17", hex(Cbor().int(23).toByteArray()))
        assertEquals("1818", hex(Cbor().int(24).toByteArray()))
        assertEquals("1903e8", hex(Cbor().int(1000).toByteArray()))
        assertEquals("1a000f4240", hex(Cbor().int(1_000_000).toByteArray()))
        assertEquals("20", hex(Cbor().int(-1).toByteArray()))
        assertEquals("26", hex(Cbor().int(-7).toByteArray()))
        assertEquals("3863", hex(Cbor().int(-100).toByteArray()))
    }

    @Test fun cbor_strings_maps_and_byte_strings() {
        assertEquals("6449455446", hex(Cbor().text("IETF").toByteArray()))
        assertEquals("4401020304", hex(Cbor().bytes(byteArrayOf(1, 2, 3, 4)).toByteArray()))
        assertEquals("a0", hex(Cbor().map(0).toByteArray()))
        assertEquals("5820", hex(Cbor().bytes(ByteArray(32)).toByteArray()).take(4))
        assertEquals("59012c", hex(Cbor().bytes(ByteArray(300)).toByteArray()).take(6))
    }

    // ── keys and signatures ──

    @Test fun a_new_key_has_a_32_byte_point_that_matches_its_public_key() {
        val key = PasskeyCrypto.generate()
        val pub = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(key.spki)) as ECPublicKey
        assertEquals(32, key.x.size)
        assertEquals(32, key.y.size)
        assertEquals(pub.w.affineX, BigInteger(1, key.x))
        assertEquals(pub.w.affineY, BigInteger(1, key.y))
        assertFalse(key.toString().contains(hex(key.pkcs8).take(16)))
    }

    @Test fun fixed32_pads_short_numbers_and_drops_the_sign_byte() {
        assertEquals("00".repeat(31) + "01", hex(PasskeyCrypto.fixed32(BigInteger.ONE)))
        val big = BigInteger(1, ByteArray(32) { 0xff.toByte() })
        assertEquals(33, big.toByteArray().size)
        assertEquals("ff".repeat(32), hex(PasskeyCrypto.fixed32(big)))
    }

    @Test fun cose_key_has_the_es256_layout() {
        val x = ByteArray(32) { 1 }
        val y = ByteArray(32) { 2 }
        assertEquals("a501020326200121" + "5820" + "01".repeat(32) + "22" + "5820" + "02".repeat(32), hex(PasskeyCrypto.coseKey(x, y)))
    }

    @Test fun a_signature_verifies_with_the_stored_public_key_and_not_for_other_data() {
        val key = PasskeyCrypto.generate()
        val data = "signed bytes".toByteArray()
        val signature = PasskeyCrypto.sign(key.pkcs8, data)
        val pub = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(key.spki))
        assertTrue(Signature.getInstance("SHA256withECDSA").apply { initVerify(pub); update(data) }.verify(signature))
        assertFalse(Signature.getInstance("SHA256withECDSA").apply { initVerify(pub); update("other".toByteArray()) }.verify(signature))
        assertEquals(0x30, signature[0].toInt()) // ASN.1 DER sequence, as WebAuthn expects for ES256
    }

    @Test fun credential_ids_are_32_random_bytes() {
        val a = PasskeyCrypto.newCredentialId()
        val b = PasskeyCrypto.newCredentialId()
        assertEquals(32, a.size)
        assertFalse(a.contentEquals(b))
    }

    // ── authenticator data ──

    @Test fun assertion_authenticator_data_is_site_hash_flags_and_zero_counter() {
        val data = AuthenticatorData.forAssertion("example.com")
        assertEquals(37, data.size)
        assertEquals("a379a6f6eeafb9a55e378c118034e2751e682fab9f2d30ab13d2125586ce1947", hex(data.copyOfRange(0, 32)))
        assertEquals(0x1d, data[32].toInt()) // user present, user verified, backup eligible, backed up
        assertEquals("00000000", hex(data.copyOfRange(33, 37)))
    }

    @Test fun registration_authenticator_data_carries_the_credential_and_its_public_key() {
        val id = ByteArray(32) { 7 }
        val cose = PasskeyCrypto.coseKey(ByteArray(32) { 1 }, ByteArray(32) { 2 })
        val data = AuthenticatorData.forRegistration("example.com", id, cose)
        assertEquals(37 + 16 + 2 + 32 + 77, data.size)
        assertEquals(0x5d, data[32].toInt()) // the same flags plus "attested credential data included"
        assertEquals("00".repeat(16), hex(data.copyOfRange(37, 53)))
        assertEquals("0020", hex(data.copyOfRange(53, 55)))
        assertArrayEquals(id, data.copyOfRange(55, 87))
        assertArrayEquals(cose, data.copyOfRange(87, data.size))
    }

    @Test fun attestation_object_is_the_none_format() {
        val authData = AuthenticatorData.forAssertion("example.com")
        val expected = "a3" + "63666d74" + "646e6f6e65" + "6761747453746d74" + "a0" + "686175746844617461" + "5825" + hex(authData)
        assertEquals(expected, hex(AuthenticatorData.attestationObjectNone(authData)))
    }

    // ── JSON for the site ──

    @Test fun client_data_has_the_specified_member_order_and_escapes_text() {
        assertEquals(
            """{"type":"webauthn.get","challenge":"AAEC","origin":"https://example.com","crossOrigin":false}""",
            WebAuthnJson.clientData(WebAuthnJson.TYPE_GET, byteArrayOf(0, 1, 2), "https://example.com", null),
        )
        val app = WebAuthnJson.clientData(WebAuthnJson.TYPE_CREATE, byteArrayOf(0), "android:apk-key-hash:abc", "com.example\"x\\\n")
        assertEquals("com.example\"x\\\n", JSONObject(app).getString("androidPackageName"))
        assertEquals("android:apk-key-hash:abc", JSONObject(app).getString("origin"))
        assertEquals("webauthn.create", JSONObject(app).getString("type"))
    }

    @Test fun registration_and_assertion_json_carry_every_field_a_server_reads() {
        val id = byteArrayOf(1, 2, 3)
        val reg = JSONObject(WebAuthnJson.registration(id, "cd".toByteArray(), byteArrayOf(9), byteArrayOf(8), byteArrayOf(7)))
        assertEquals("AQID", reg.getString("id"))
        assertEquals("AQID", reg.getString("rawId"))
        assertEquals("public-key", reg.getString("type"))
        val r = reg.getJSONObject("response")
        assertEquals("Y2Q", r.getString("clientDataJSON"))
        assertEquals("CA", r.getString("attestationObject"))
        assertEquals("CQ", r.getString("authenticatorData"))
        assertEquals("Bw", r.getString("publicKey"))
        assertEquals(-7, r.getInt("publicKeyAlgorithm"))
        assertEquals("internal", r.getJSONArray("transports").getString(0))
        assertTrue(reg.getJSONObject("clientExtensionResults").getJSONObject("credProps").getBoolean("rk"))

        val get = JSONObject(WebAuthnJson.assertion(id, "cd".toByteArray(), byteArrayOf(9), byteArrayOf(6), byteArrayOf(5)))
        val g = get.getJSONObject("response")
        assertEquals("AQID", get.getString("id"))
        assertEquals("Bg", g.getString("signature"))
        assertEquals("BQ", g.getString("userHandle"))
        assertEquals("CQ", g.getString("authenticatorData"))
        assertTrue(get.has("clientExtensionResults"))
    }

    // ── reading requests ──

    @Test fun a_create_request_is_read() {
        val r = ok(createJson)
        assertEquals("example.com", r.rpId)
        assertEquals("Example", r.rpName)
        assertEquals("user-1", String(r.userId))
        assertEquals("sam@example.com", r.userName)
        assertEquals("Sam", r.displayName)
        assertEquals(16, r.challenge.size)
        assertEquals(1, r.exclude.size) // only the well-formed public-key entry
        assertArrayEquals(byteArrayOf(1, 2, 3), r.exclude[0])
    }

    @Test fun a_create_request_without_site_id_leaves_it_to_the_caller() {
        val r = ok("""{"rp":{"name":"X"},"user":{"id":"AQ","name":"a"},"challenge":"AQ","pubKeyCredParams":[{"type":"public-key","alg":-7}]}""")
        assertNull(r.rpId)
        assertEquals("a", r.displayName)
    }

    @Test fun create_requests_AD_ONE_cannot_serve_are_refused_with_a_reason() {
        fun bad(json: String) = (PasskeyRequests.parseCreate(json) as PasskeyParse.Bad).reason
        assertTrue(bad(createJson.replace("\"alg\":-7", "\"alg\":-8")).contains("ES256"))
        assertTrue(bad(createJson.replace("AAECAwQFBgcICQoLDA0ODw", "***")).contains("challenge"))
        assertTrue(bad(createJson.replace("dXNlci0x", "")).contains("user id"))
        assertTrue(bad(createJson.replace("dXNlci0x", "A".repeat(100))).contains("user id"))
        assertTrue(bad("""{"challenge":"AQ"}""").contains("user"))
    }

    @Test fun hostile_requests_are_refused_not_thrown() {
        for (json in listOf("", "null", "[]", "{", "\u0000", "{\"user\":7,\"rp\":[],\"challenge\":{}}", "[".repeat(50_000), "{\"a\":".repeat(20_000))) {
            assertTrue(PasskeyRequests.parseCreate(json) is PasskeyParse.Bad)
            assertTrue(PasskeyRequests.parseGet(json) is PasskeyParse.Bad)
        }
        assertTrue(PasskeyRequests.parseGet("{\"challenge\":\"AQ\",\"x\":\"" + "y".repeat(PasskeyRequests.MAX_JSON) + "\"}") is PasskeyParse.Bad)
        val many = (1..500).joinToString(",") { """{"type":"public-key","id":"AQ"}""" }
        assertTrue(PasskeyRequests.parseGet("""{"challenge":"AQ","allowCredentials":[$many]}""") is PasskeyParse.Bad)
    }

    @Test fun display_names_lose_control_characters_and_excess_length() {
        val r = ok("""{"rp":{"id":"example.com","name":"Ex\u0007ample\n"},"user":{"id":"AQ","name":"${"n".repeat(1000)}"},"challenge":"AQ","pubKeyCredParams":[{"type":"public-key","alg":-7}]}""")
        assertEquals("Example", r.rpName)
        assertEquals(256, r.userName.length)
    }

    @Test fun a_get_request_is_read() {
        val r = okGet("""{"rpId":"example.com","challenge":"AAEC","allowCredentials":[{"type":"public-key","id":"AQID"}],"userVerification":"preferred"}""")
        assertEquals("example.com", r.rpId)
        assertArrayEquals(byteArrayOf(0, 1, 2), r.challenge)
        assertEquals(1, r.allow.size)
        val open = okGet("""{"challenge":"AAEC"}""")
        assertNull(open.rpId)
        assertTrue(open.allow.isEmpty())
    }

    // ── who may ask for which site ──

    @Test fun a_site_id_is_a_registrable_domain_name() {
        for (good in listOf("example.com", "login.example.com", "example.co.uk", "xn--bcher-kva.example")) assertTrue(good, PasskeyOrigins.validRpId(good))
        for (bad in listOf("", "com", "localhost", "co.uk", "github.io", "Example.com", "example.com:443", "https://example.com", "example.com/x", "192.168.1.1", "exa mple.com", "example..com", "a".repeat(254) + ".com")) {
            assertFalse(bad, PasskeyOrigins.validRpId(bad))
        }
    }

    @Test fun a_web_page_may_only_use_its_own_site_or_a_parent_of_it() {
        assertEquals("example.com", PasskeyOrigins.rpIdForWebOrigin("https://example.com", "example.com"))
        assertEquals("example.com", PasskeyOrigins.rpIdForWebOrigin("https://login.example.com", "example.com"))
        assertEquals("login.example.com", PasskeyOrigins.rpIdForWebOrigin("https://login.example.com:8443", null))
        assertNull(PasskeyOrigins.rpIdForWebOrigin("https://example.com", "login.example.com"))
        assertNull(PasskeyOrigins.rpIdForWebOrigin("https://evil.com", "example.com"))
        assertNull(PasskeyOrigins.rpIdForWebOrigin("https://evilexample.com", "example.com"))
        assertNull(PasskeyOrigins.rpIdForWebOrigin("https://example.com.evil.net", "example.com"))
        assertNull(PasskeyOrigins.rpIdForWebOrigin("http://example.com", "example.com"))
        assertNull(PasskeyOrigins.rpIdForWebOrigin("https://shop.example.co.uk", "co.uk"))
        assertNull(PasskeyOrigins.rpIdForWebOrigin("https://a.github.io", "github.io"))
        assertNull(PasskeyOrigins.rpIdForWebOrigin("https://example.com@evil.net", "example.com"))
        assertNull(PasskeyOrigins.rpIdForWebOrigin("https://example.com/path", "example.com"))
        assertNull(PasskeyOrigins.rpIdForWebOrigin("android:apk-key-hash:abc", "example.com"))
        assertNull(PasskeyOrigins.rpIdForWebOrigin("", "example.com"))
        assertNull(PasskeyOrigins.rpIdForWebOrigin("https://192.168.1.1", null))
    }

    @Test fun an_app_is_identified_by_the_hash_of_its_certificate() {
        val cert = byteArrayOf(1, 2, 3)
        assertEquals("android:apk-key-hash:" + B64Url.encode(PasskeyCrypto.sha256(cert)), PasskeyOrigins.apkKeyHashOrigin(cert))
        val print = PasskeyOrigins.colonFingerprint(cert)
        assertEquals(95, print.length)
        assertEquals("03:90:58:C6:F2:C0:CB:49:2C:53:3B:0A:4D:14:EF:77:CC:0F:78:AB:CC:CE:D5:28:7D:84:A1:A2:01:1C:FB:81", print)
    }

    @Test fun asset_links_grant_only_the_listed_app_with_the_listed_certificate() {
        val print = "AA:" + "BB:".repeat(30) + "CC"
        val json = """[
          {"relation":["delegate_permission/common.handle_all_urls"],"target":{"namespace":"web","site":"https://example.com"}},
          {"relation":["delegate_permission/common.get_login_creds"],"target":{"namespace":"android_app","package_name":"com.example.app","sha256_cert_fingerprints":["${print.lowercase()}"]}},
          {"relation":["other"],"target":{"namespace":"android_app","package_name":"com.example.other","sha256_cert_fingerprints":["$print"]}}
        ]"""
        assertTrue(AssetLinks.grants(json, "com.example.app", setOf(print)))
        assertFalse(AssetLinks.grants(json, "com.example.app", setOf(print.replace("AA", "AB"))))
        assertFalse(AssetLinks.grants(json, "com.example.other", setOf(print)))
        assertFalse(AssetLinks.grants(json, "com.evil", setOf(print)))
        assertFalse(AssetLinks.grants(json, "com.example.app", emptySet()))
        for (hostile in listOf("", "{}", "null", "[".repeat(50_000), "[1,2,{\"relation\":7,\"target\":[]}]")) {
            assertFalse(AssetLinks.grants(hostile, "com.example.app", setOf(print)))
        }
        assertEquals("https://example.com/.well-known/assetlinks.json", AssetLinks.url("example.com"))
    }

    // ── storage ──

    private fun record(rp: String = "example.com", id: Byte = 1) = PasskeyRecord(
        rpId = rp, rpName = "Example", userHandle = byteArrayOf(9, 9), userName = "sam@example.com", displayName = "Sam",
        credentialId = ByteArray(32) { id }, privateKey = byteArrayOf(5, 6, 7), createdAt = 1_700_000_000_000,
    )

    @Test fun a_passkey_survives_the_round_trip_through_its_stored_form() {
        val back = PasskeyCodec.decodeOrNull(PasskeyCodec.encode(record()))!!
        assertEquals("example.com", back.rpId)
        assertEquals("Example", back.rpName)
        assertEquals("sam@example.com", back.userName)
        assertEquals("Sam", back.displayName)
        assertArrayEquals(byteArrayOf(9, 9), back.userHandle)
        assertArrayEquals(ByteArray(32) { 1 }, back.credentialId)
        assertArrayEquals(byteArrayOf(5, 6, 7), back.privateKey)
        assertEquals(1_700_000_000_000, back.createdAt)
    }

    @Test fun incomplete_or_foreign_content_is_not_a_passkey() {
        for (json in listOf("", "null", "[]", "{}", """{"rpId":"example.com"}""", """{"title":"A login","username":"x","password":"y"}""", "[".repeat(50_000))) {
            assertNull(PasskeyCodec.decodeOrNull(json))
        }
        assertNull(PasskeyCodec.decodeOrNull(JSONObject(PasskeyCodec.encode(record())).put("privateKey", "").toString()))
    }

    @Test fun a_passkey_never_prints_its_key() {
        assertEquals("PasskeyRecord(redacted)", record().toString())
    }

    @Test fun the_ordinary_item_reader_tolerates_a_passkey_row_and_the_category_stays_out_of_the_item_types() {
        val asItem = VaultPayloadCodec.decodeOrNull(PasskeyCodec.encode(record()))
        assertNotNull(asItem)
        assertEquals("example.com", asItem!!.title)
        assertEquals("", asItem.password)
        assertFalse(VaultKinds.PASSKEY in VaultKinds.all)
        assertEquals("Passkey", VaultKinds.label(VaultKinds.PASSKEY))
    }

    // ── locked-state index ──

    @Test fun the_index_holds_hashes_only_and_answers_whether_a_site_has_a_passkey() {
        val index = PasskeyIndexMath.build(listOf(record("example.com", 1), record("example.com", 2), record("other.org", 3)))
        assertEquals(2, index.size)
        val site = index.getValue(PasskeyIndexMath.rpKey("example.com"))
        assertEquals(2, site.size)
        assertFalse(index.keys.any { it.contains("example") })
        assertEquals(site, PasskeyIndexMath.decode(PasskeyIndexMath.encode(site)))

        assertTrue(PasskeyIndexMath.mayHave(site, emptyList()))
        assertTrue(PasskeyIndexMath.mayHave(site, listOf(ByteArray(32) { 2 })))
        assertFalse(PasskeyIndexMath.mayHave(site, listOf(ByteArray(32) { 3 })))
        assertFalse(PasskeyIndexMath.mayHave(emptySet(), emptyList()))
        assertTrue(PasskeyIndexMath.decode(null).isEmpty())
        assertTrue(PasskeyIndexMath.decode("garbage,,../x").isEmpty())
        assertFalse(PasskeyIndexMath.rpKey("example.com") == PasskeyIndexMath.rpKey("example.org"))
    }
}
