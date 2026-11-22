package com.adone.app.feature.vault.autofill

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutofillLinksTest {
    private val certA = "a".repeat(64)
    private val certB = "b".repeat(64)
    private val id1 = "3f2b8c1e-0d4a-4b7e-9c56-1a2b3c4d5e6f"
    private val id2 = "7a1c9e2d-5b3f-4e8a-b6d0-9f8e7d6c5b4a"

    // ── key derivation ──

    @Test fun sha256MatchesTheStandardTestVector() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", AutofillLinks.sha256Hex("abc".toByteArray()))
    }

    @Test fun keyIsStableAndLooksLikeAHash() {
        val key = AutofillLinks.key("com.example.app", certA)
        assertNotNull(key)
        assertEquals(key, AutofillLinks.key("com.example.app", certA))
        assertTrue(Regex("[0-9a-f]{64}").matches(key!!))
        // Exactly: SHA-256 over the versioned label, the package and the certificate fingerprint, one per line.
        assertEquals(AutofillLinks.sha256Hex("adone.autofill.link.v1\ncom.example.app\n$certA".toByteArray()), key)
    }

    @Test fun keyDependsOnPackageAndCertificate() {
        val key = AutofillLinks.key("com.example.app", certA)
        // Same package signed by someone else: a different app as far as links go.
        assertNotEquals(key, AutofillLinks.key("com.example.app", certB))
        assertNotEquals(key, AutofillLinks.key("com.example.app2", certA))
        assertNotEquals(key, AutofillLinks.key("com.example", certA))
    }

    @Test fun keyRevealsNeitherPackageNorCertificate() {
        val key = AutofillLinks.key("com.example.app", certA)!!
        assertFalse(key.contains("example"))
        assertFalse(key.contains(certA))
    }

    @Test fun malformedInputGivesNoKey() {
        assertNull(AutofillLinks.key("", certA))
        assertNull(AutofillLinks.key("nodots", certA))
        assertNull(AutofillLinks.key("com.example.app\ncom.other", certA))
        assertNull(AutofillLinks.key("com..app", certA))
        assertNull(AutofillLinks.key("com.1app.x", certA))
        assertNull(AutofillLinks.key("com.example.app", ""))
        assertNull(AutofillLinks.key("com.example.app", "abc"))
        assertNull(AutofillLinks.key("com.example.app", "A".repeat(64)))   // fingerprints are lower-case hex
        assertNull(AutofillLinks.key("com.example.app", "g".repeat(64)))
        assertNull(AutofillLinks.key("com.example.app", certA + "a"))
    }

    // ── certificate fingerprint ──

    @Test fun fingerprintOfOneCertificateIsItsSha256() {
        assertEquals(AutofillLinks.sha256Hex(byteArrayOf(1, 2, 3)), AutofillLinks.certFingerprint(listOf(byteArrayOf(1, 2, 3))))
        assertNull(AutofillLinks.certFingerprint(emptyList()))
        assertNull(AutofillLinks.certFingerprint(listOf(ByteArray(0))))
    }

    @Test fun fingerprintOfSeveralSignersIgnoresTheirOrder() {
        val x = byteArrayOf(1, 2, 3)
        val y = byteArrayOf(9, 8, 7)
        val both = AutofillLinks.certFingerprint(listOf(x, y))
        assertEquals(both, AutofillLinks.certFingerprint(listOf(y, x)))
        assertNotEquals(both, AutofillLinks.certFingerprint(listOf(x)))
        assertNotNull(AutofillLinks.key("com.example.app", both!!))
    }

    // ── stored value ──

    @Test fun idsRoundTrip() {
        assertEquals(listOf(id1, id2), AutofillLinks.decode(AutofillLinks.encode(listOf(id1, id2))))
        assertEquals(emptyList<String>(), AutofillLinks.decode(null))
        assertEquals(emptyList<String>(), AutofillLinks.decode(""))
        assertEquals("", AutofillLinks.encode(emptyList()))
    }

    @Test fun onlyIdsAreEverStored() {
        // Anything that is not shaped like an item id (a username, an address) is dropped on the way in and out.
        assertEquals(id1, AutofillLinks.encode(listOf("me@example.com", id1, "https://example.com", id1, "")))
        assertEquals(listOf(id1), AutofillLinks.decode("me@example.com,$id1,,has space,$id1"))
    }

    @Test fun addPutsTheNewestFirstWithoutDuplicates() {
        assertEquals(listOf(id2, id1), AutofillLinks.add(listOf(id1), id2))
        assertEquals(listOf(id1, id2), AutofillLinks.add(listOf(id2, id1), id1))
        assertEquals(listOf(id1), AutofillLinks.add(listOf(id1), "not an id!"))
    }

    @Test fun linksPerAppAreCapped() {
        var ids = emptyList<String>()
        for (i in 0 until AutofillLinks.MAX_PER_APP + 5) ids = AutofillLinks.add(ids, "item-$i")
        assertEquals(AutofillLinks.MAX_PER_APP, ids.size)
        assertEquals("item-${AutofillLinks.MAX_PER_APP + 4}", ids.first())
        assertEquals(AutofillLinks.MAX_PER_APP, AutofillLinks.decode(AutofillLinks.encode(ids + "extra-1" + "extra-2")).size)
    }
}
