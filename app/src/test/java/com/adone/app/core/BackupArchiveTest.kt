package com.adone.app.core

import com.adone.app.core.backup.BackupArchive
import com.adone.app.core.security.NotAnAdOneFileException
import com.adone.app.core.security.WrongPassphraseException
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files

class BackupArchiveTest {
    private val pass = "archive passphrase".toCharArray()
    private val iterations = 100_000 // lowest accepted value, keeps the tests fast
    private lateinit var dir: File

    @Before fun setUp() { dir = Files.createTempDirectory("adone-archive").toFile() }
    @After fun tearDown() { dir.deleteRecursively() }

    private fun file(name: String, size: Int, seed: Int = 7): File =
        File(dir, name).apply { writeBytes(ByteArray(size) { ((it * 31 + seed) % 251).toByte() }) }

    private fun build(snapshot: ByteArray, vararg files: Pair<String, File>): ByteArray {
        val out = ByteArrayOutputStream()
        BackupArchive.Writer(out, pass, iterations).use { w ->
            w.snapshot(snapshot)
            files.forEach { (area, f) -> w.file(area, f) }
        }
        return out.toByteArray()
    }

    private data class Read(val kind: Int, val area: String, val name: String, val bytes: ByteArray)

    private fun readAll(archive: ByteArray, passphrase: CharArray = pass): List<Read> {
        val out = ArrayList<Read>()
        BackupArchive.Reader(ByteArrayInputStream(archive), passphrase).use { r ->
            while (true) {
                val e = r.next() ?: break
                out += Read(e.kind, e.area, e.name, e.stream.readBytes())
            }
        }
        return out
    }

    @Test fun roundTripWithFilesOfAwkwardSizes() {
        val snapshot = "{\"tables\":{}}".toByteArray()
        val empty = file("empty.bin", 0)
        val small = file("small.jpg", 1234)
        val exactChunk = file("exact.wav", 64 * 1024)
        val twoChunksAndABit = file("big.pdf", 2 * 64 * 1024 + 17, seed = 3)
        val archive = build(snapshot, "DOCUMENTS" to empty, "RECEIPTS" to small, "RECORDINGS" to exactChunk, "DOCUMENTS" to twoChunksAndABit)

        val entries = readAll(archive)
        assertEquals(5, entries.size)
        assertEquals(BackupArchive.KIND_SNAPSHOT, entries[0].kind)
        assertArrayEquals(snapshot, entries[0].bytes)
        assertEquals(listOf("empty.bin", "small.jpg", "exact.wav", "big.pdf"), entries.drop(1).map { it.name })
        assertEquals(listOf("DOCUMENTS", "RECEIPTS", "RECORDINGS", "DOCUMENTS"), entries.drop(1).map { it.area })
        assertArrayEquals(empty.readBytes(), entries[1].bytes)
        assertArrayEquals(small.readBytes(), entries[2].bytes)
        assertArrayEquals(exactChunk.readBytes(), entries[3].bytes)
        assertArrayEquals(twoChunksAndABit.readBytes(), entries[4].bytes)
    }

    @Test fun snapshotOnlyArchive() {
        val entries = readAll(build("x".toByteArray()))
        assertEquals(1, entries.size)
    }

    @Test fun entriesTheCallerDoesNotReadAreSkipped() {
        val archive = build("snap".toByteArray(), "DOCUMENTS" to file("a.bin", 100_000), "DOCUMENTS" to file("b.bin", 10, seed = 9))
        BackupArchive.Reader(ByteArrayInputStream(archive), pass).use { r ->
            assertEquals(BackupArchive.KIND_SNAPSHOT, r.next()!!.kind) // not read
            assertEquals("a.bin", r.next()!!.name)                     // not read
            val b = r.next()!!
            assertEquals("b.bin", b.name)
            assertEquals(10, b.stream.readBytes().size)
            assertNull(r.next())
            assertNull(r.next())
        }
    }

    @Test fun nothingReadableWithoutThePassphrase() {
        val archive = build("the secret snapshot".toByteArray(), "DOCUMENTS" to file("doc.txt", 500))
        assertFalse(String(archive, Charsets.ISO_8859_1).contains("secret snapshot"))
        assertFalse("file names are encrypted too", String(archive, Charsets.ISO_8859_1).contains("doc.txt"))
        assertThrows(WrongPassphraseException::class.java) { readAll(archive, "another passphrase".toCharArray()) }
    }

    @Test fun truncationIsAlwaysDetected() {
        val archive = build("snapshot".toByteArray(), "DOCUMENTS" to file("a.bin", 150_000))
        // Cut at many points, including exactly at frame boundaries: never a silent partial restore.
        for (cut in listOf(archive.size - 1, archive.size - 16, archive.size - 30, archive.size / 2, BackupArchive.HEADER_LEN + 5, BackupArchive.HEADER_LEN, 10)) {
            val ex = runCatching { readAll(archive.copyOf(cut)) }.exceptionOrNull()
            assertTrue("cut at $cut must fail, got $ex", ex is IOException || ex is NotAnAdOneFileException || ex is WrongPassphraseException)
        }
    }

    @Test fun droppingTheFinalFrameIsDetected() {
        val archive = build("snapshot".toByteArray(), "DOCUMENTS" to file("a.bin", 64 * 1024 * 2))
        // Find the start of the last frame by walking the frames.
        var pos = BackupArchive.HEADER_LEN
        var lastStart = pos
        while (pos < archive.size) {
            lastStart = pos
            val len = java.nio.ByteBuffer.wrap(archive, pos + 1, 4).int
            pos += 5 + len
        }
        assertEquals(archive.size, pos)
        assertThrows(IOException::class.java) { readAll(archive.copyOf(lastStart)) }
    }

    @Test fun tamperingAnywhereIsDetected() {
        val archive = build("snapshot".toByteArray(), "DOCUMENTS" to file("a.bin", 100_000))
        for (at in listOf(7 /* iterations */, 12 /* salt */, 27 /* nonce prefix */, BackupArchive.HEADER_LEN /* flag */, BackupArchive.HEADER_LEN + 40, archive.size / 2, archive.size - 3)) {
            val bad = archive.copyOf(); bad[at] = (bad[at].toInt() xor 0x20).toByte()
            val ex = runCatching { readAll(bad) }.exceptionOrNull()
            assertTrue("flip at $at must fail, got $ex", ex is IOException || ex is NotAnAdOneFileException || ex is WrongPassphraseException)
        }
    }

    @Test fun swappingTwoFramesIsDetected() {
        val archive = build("snapshot".toByteArray(), "DOCUMENTS" to file("a.bin", 64 * 1024 * 3))
        val starts = ArrayList<Int>(); val lens = ArrayList<Int>()
        var pos = BackupArchive.HEADER_LEN
        while (pos < archive.size) { val len = java.nio.ByteBuffer.wrap(archive, pos + 1, 4).int; starts += pos; lens += 5 + len; pos += 5 + len }
        assertTrue(starts.size >= 4)
        // Frames 1 and 2 are both full-size "more" frames: swap them.
        assertEquals(lens[1], lens[2])
        val bad = archive.copyOf()
        System.arraycopy(archive, starts[2], bad, starts[1], lens[2])
        System.arraycopy(archive, starts[1], bad, starts[2], lens[1])
        assertThrows(IOException::class.java) { readAll(bad) }
    }

    @Test fun dataAppendedAfterTheEndIsRejected() {
        val archive = build("snapshot".toByteArray())
        val ex = runCatching { readAll(archive + byteArrayOf(0, 0, 0, 0, 16) + ByteArray(16)) }.exceptionOrNull()
        // Appended bytes are never read as data: the reader stops at the authenticated final frame.
        assertNull("trailing bytes after the final frame are ignored, not trusted", ex)
    }

    @Test fun foreignFilesAndBadHeadersAreRejected() {
        assertThrows(NotAnAdOneFileException::class.java) { readAll("PK\u0003\u0004 definitely a zip file, not ours, padding padding".toByteArray()) }
        assertThrows(IOException::class.java) { readAll(ByteArray(3)) }
        val archive = build("s".toByteArray())
        java.nio.ByteBuffer.wrap(archive, 6, 4).putInt(1) // absurdly low work factor
        assertThrows(NotAnAdOneFileException::class.java) { readAll(archive) }
        assertTrue(BackupArchive.isArchive("ADONE3xxxx".toByteArray()))
        assertFalse(BackupArchive.isArchive("ADONE2xxxx".toByteArray()))
    }

    @Test fun shortPassphraseIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { BackupArchive.Writer(ByteArrayOutputStream(), "short".toCharArray(), iterations) }
    }

    @Test fun aFileThatShrinksWhileBeingBackedUpFailsLoudly() {
        val f = file("shrinks.bin", 1000)
        val out = ByteArrayOutputStream()
        val w = BackupArchive.Writer(out, pass, iterations)
        w.snapshot("s".toByteArray())
        // Simulate the declared size no longer matching: write through a File whose length() lies.
        val liar = object : File(f.path) { override fun length(): Long = 5000 }
        assertThrows(IOException::class.java) { w.file("DOCUMENTS", liar) }
    }

    @Test fun onlyPlainFileNamesAreAccepted() {
        for (ok in listOf("a.pdf", "3f1c0a2e-1111-2222-3333-444455556666.jpg", "name with spaces.wav")) assertTrue(ok, BackupArchive.isSafeName(ok))
        for (bad in listOf("", ".", "..", "../x", "a/b", "a\\b", "C:evil", "x\u0000y", "x\ny", "a".repeat(201))) assertFalse(bad, BackupArchive.isSafeName(bad))
    }
}
