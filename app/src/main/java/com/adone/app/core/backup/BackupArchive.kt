package com.adone.app.core.backup

import com.adone.app.core.security.NotAnAdOneFileException
import com.adone.app.core.security.PassphraseCrypto
import com.adone.app.core.security.WrongPassphraseException
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Streaming, passphrase-encrypted backup archive ("ADONE3") that can hold the database snapshot AND the
 * app's private files (scans, PDFs, receipt photos, recordings, encrypted wallet pictures) without ever
 * holding a whole file in memory.
 *
 * Layout:  "ADONE3" | iterations(4) | salt(16) | noncePrefix(4) | frame*
 *   frame: flag(1: 0 = more, 1 = last) | length(4) | AES-256-GCM(plaintext chunk)
 *          nonce = noncePrefix || frameCounter(8); AAD = header bytes || flag || frameCounter
 * Every frame is authenticated together with its position and the "last" marker, so frames cannot be
 * reordered, dropped, or the archive truncated without detection. The key comes from PBKDF2 exactly as
 * for the older single-blob formats (see [PassphraseCrypto]).
 *
 * Plaintext inside the frames is a simple entry stream:
 *   entry: kind(1) | area(UTF) | name(UTF) | size(8) | bytes
 *   kind 1 = database snapshot (gzip JSON, area/name empty), 2 = file, 0 = end of archive
 *   kind 3 = tool data (see [ToolData]): area is "manifest", "dir:<folder>" or "prefs:<file>", name is a
 *            relative path inside that folder (or empty). These entries follow the snapshot and the files.
 *
 * Compatibility: every kind, present and future, uses the same entry header, so a reader can always step over
 * an entry it does not understand. Archives written before kind 3 existed simply have no such entries and
 * restore as before. App versions older than kind 3 stop at the first tool-data entry with "unknown entry"
 * before changing anything (a clean refusal, never a partial restore).
 *
 * Pure JVM, unit tested.
 */
object BackupArchive {
    val MAGIC: ByteArray = "ADONE3".toByteArray(Charsets.US_ASCII)
    private const val SALT_LEN = 16
    private const val PREFIX_LEN = 4
    const val HEADER_LEN = 6 + 4 + SALT_LEN + PREFIX_LEN
    private const val CHUNK = 64 * 1024
    private const val MAX_FRAME = CHUNK + 16
    private const val MIN_ITERATIONS = 100_000
    private const val MAX_ITERATIONS = 10_000_000

    const val KIND_END = 0
    const val KIND_SNAPSHOT = 1
    const val KIND_FILE = 2
    const val KIND_TOOL = 3

    /** True when [head] (at least 6 bytes) starts an ADONE3 archive. */
    fun isArchive(head: ByteArray): Boolean = head.size >= 6 && head.copyOfRange(0, 6).contentEquals(MAGIC)

    // ───────────── frame layer ─────────────

    private class FrameWriter(private val out: OutputStream, passphrase: CharArray, iterations: Int) : OutputStream() {
        private val header: ByteArray
        private val key: SecretKeySpec
        private val prefix = ByteArray(PREFIX_LEN)
        private val buf = ByteArray(CHUNK)
        private var used = 0
        private var counter = 0L
        private var closed = false

        init {
            require(passphrase.size >= PassphraseCrypto.MIN_PASSPHRASE_LENGTH) {
                "Passphrase must be at least ${PassphraseCrypto.MIN_PASSPHRASE_LENGTH} characters"
            }
            val random = SecureRandom()
            val salt = ByteArray(SALT_LEN).also(random::nextBytes)
            random.nextBytes(prefix)
            header = MAGIC + ByteBuffer.allocate(4).putInt(iterations).array() + salt + prefix
            key = PassphraseCrypto.deriveKey(passphrase, salt, iterations)
            out.write(header)
        }

        private fun flush(last: Boolean) {
            val flag: Byte = if (last) 1 else 0
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, prefix + ByteBuffer.allocate(8).putLong(counter).array()))
            cipher.updateAAD(header); cipher.updateAAD(byteArrayOf(flag)); cipher.updateAAD(ByteBuffer.allocate(8).putLong(counter).array())
            val ct = cipher.doFinal(buf, 0, used)
            out.write(flag.toInt()); out.write(ByteBuffer.allocate(4).putInt(ct.size).array()); out.write(ct)
            used = 0
            counter++
        }

        override fun write(b: Int) { if (used == CHUNK) flush(false); buf[used++] = b.toByte() }
        override fun write(b: ByteArray, off: Int, len: Int) {
            var o = off; var remaining = len
            while (remaining > 0) {
                if (used == CHUNK) flush(false)
                val n = minOf(remaining, CHUNK - used)
                System.arraycopy(b, o, buf, used, n)
                used += n; o += n; remaining -= n
            }
        }
        override fun close() { if (!closed) { closed = true; flush(true); out.flush(); out.close() } }

        /** Closes the destination WITHOUT the final authenticated frame: what was written can never pass for a complete archive. */
        fun abort() { closed = true; try { out.close() } catch (e: IOException) { /* already failing */ } }
    }

    private class FrameReader(private val input: InputStream, passphrase: CharArray) : InputStream() {
        private val header = ByteArray(HEADER_LEN)
        private val key: SecretKeySpec
        private val prefix: ByteArray
        private var chunk = ByteArray(0)
        private var pos = 0
        private var counter = 0L
        private var sawLast = false

        init {
            readFully(header, "header")
            if (!isArchive(header)) throw NotAnAdOneFileException()
            val iterations = ByteBuffer.wrap(header, 6, 4).int
            if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) throw NotAnAdOneFileException()
            val salt = header.copyOfRange(10, 10 + SALT_LEN)
            prefix = header.copyOfRange(10 + SALT_LEN, HEADER_LEN)
            key = PassphraseCrypto.deriveKey(passphrase, salt, iterations)
        }

        private fun readFully(target: ByteArray, what: String) {
            var off = 0
            while (off < target.size) {
                val n = input.read(target, off, target.size - off)
                if (n < 0) throw IOException("Backup file is incomplete ($what)")
                off += n
            }
        }

        /** Loads the next frame. Returns false at the authenticated end of the archive. */
        private fun next(): Boolean {
            if (sawLast) return false
            val flag = input.read()
            if (flag < 0) throw IOException("Backup file is incomplete (it was cut off)")
            if (flag != 0 && flag != 1) throw IOException("Backup file is damaged")
            val lenBytes = ByteArray(4); readFully(lenBytes, "frame")
            val len = ByteBuffer.wrap(lenBytes).int
            if (len < 16 || len > MAX_FRAME) throw IOException("Backup file is damaged")
            val ct = ByteArray(len); readFully(ct, "frame")
            chunk = try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, prefix + ByteBuffer.allocate(8).putLong(counter).array()))
                cipher.updateAAD(header); cipher.updateAAD(byteArrayOf(flag.toByte())); cipher.updateAAD(ByteBuffer.allocate(8).putLong(counter).array())
                cipher.doFinal(ct)
            } catch (e: GeneralSecurityException) {
                // The very first frame failing means the key is wrong; a later one means the file was altered.
                if (counter == 0L) throw WrongPassphraseException() else throw IOException("Backup file is damaged")
            }
            pos = 0
            counter++
            if (flag == 1) sawLast = true
            return true
        }

        override fun read(): Int {
            while (pos >= chunk.size) if (!next()) return -1
            return chunk[pos++].toInt() and 0xFF
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (pos >= chunk.size) if (!next()) return -1
            val n = minOf(len, chunk.size - pos)
            System.arraycopy(chunk, pos, b, off, n)
            pos += n
            return n
        }
        override fun close() = input.close()
    }

    // ───────────── entry layer ─────────────

    /** Writes entries into an encrypted archive. Always [close] it: the final authenticated frame is written there. */
    class Writer(out: OutputStream, passphrase: CharArray, iterations: Int = PassphraseCrypto.ITERATIONS) : AutoCloseable {
        private val frames = FrameWriter(out, passphrase, iterations)
        private val data = DataOutputStream(frames)
        private var finished = false

        /** Number of entries written so far (the end marker is not counted). */
        var entries = 0
            private set

        fun snapshot(gzipJson: ByteArray) {
            data.writeByte(KIND_SNAPSHOT); data.writeUTF(""); data.writeUTF(""); data.writeLong(gzipJson.size.toLong()); data.write(gzipJson)
            entries++
        }

        /** Writes a small entry held in memory (tool data: a JSON store, a preference file, the manifest). */
        fun entry(kind: Int, area: String, name: String, bytes: ByteArray) {
            require(kind in 1..255) { "Bad entry kind" }
            data.writeByte(kind); data.writeUTF(area); data.writeUTF(name); data.writeLong(bytes.size.toLong()); data.write(bytes)
            entries++
        }

        /**
         * Abandons the archive after a failure: the destination is closed without the end marker and without the
         * final frame, so the partial file is rejected as incomplete by every reader. Call instead of [close].
         */
        fun abort() { finished = true; frames.abort() }

        /** Streams [file] into the archive under ([area], file name). The size is fixed up front, so the file must not change meanwhile. */
        fun file(area: String, file: File) {
            val size = file.length()
            data.writeByte(KIND_FILE); data.writeUTF(area); data.writeUTF(file.name); data.writeLong(size)
            entries++
            var written = 0L
            file.inputStream().use { input ->
                val buf = ByteArray(CHUNK)
                while (written < size) {
                    val n = input.read(buf, 0, minOf(buf.size.toLong(), size - written).toInt())
                    if (n < 0) break
                    data.write(buf, 0, n); written += n
                }
            }
            if (written != size) throw IOException("A file changed while it was being backed up: ${file.name}")
        }

        override fun close() {
            if (!finished) { finished = true; data.writeByte(KIND_END) }
            data.close()
        }
    }

    /** One entry read from an archive. Consume [stream] fully (or call [skip]) before asking for the next entry. */
    class Entry(val kind: Int, val area: String, val name: String, val size: Long, val stream: InputStream)

    /** Reads entries from an encrypted archive. [next] returns null only at the authenticated end. */
    class Reader(input: InputStream, passphrase: CharArray) : AutoCloseable {
        private val frames = FrameReader(input, passphrase)
        private val data = DataInputStream(frames)
        private var remaining = 0L
        private var ended = false

        fun next(): Entry? {
            if (ended) return null
            // Skip whatever the caller did not read of the previous entry.
            if (remaining > 0) {
                val skipBuf = ByteArray(8 * 1024)
                while (remaining > 0) {
                    val n = data.read(skipBuf, 0, minOf(skipBuf.size.toLong(), remaining).toInt())
                    if (n < 0) throw IOException("Backup file is incomplete")
                    remaining -= n
                }
            }
            val kind = try { data.readUnsignedByte() } catch (e: EOFException) { throw IOException("Backup file is incomplete (no end marker)") }
            if (kind == KIND_END) {
                // The end marker must sit in the final authenticated frame with nothing after it.
                if (frames.read() != -1) throw IOException("Backup file is damaged (data after the end)")
                ended = true
                return null
            }
            // Kinds this version does not know are still returned: the caller steps over them (see the class comment).
            val (area, name, size) = try {
                Triple(data.readUTF(), data.readUTF(), data.readLong())
            } catch (e: EOFException) {
                throw IOException("Backup file is incomplete")
            } catch (e: java.io.UTFDataFormatException) {
                throw IOException("Backup file is damaged (bad entry)")
            }
            if (size < 0) throw IOException("Backup file is damaged (bad size)")
            remaining = size
            return Entry(kind, area, name, size, object : FilterInputStream(data) {
                override fun read(): Int { if (remaining <= 0) return -1; val b = super.read(); if (b < 0) throw IOException("Backup file is incomplete"); remaining--; return b }
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (remaining <= 0) return -1
                    val n = super.read(b, off, minOf(len.toLong(), remaining).toInt())
                    if (n < 0) throw IOException("Backup file is incomplete")
                    remaining -= n
                    return n
                }
                override fun close() { /* the archive stream stays open for the next entry */ }
            })
        }

        override fun close() = data.close()
    }

    /** What [verify] found in a complete, authentic archive. */
    class Verified(val entries: Int, val bytes: Long)

    /**
     * Reads an archive end to end without keeping or writing anything: every frame is decrypted and
     * authenticated, the end marker must be in the final frame, there must be exactly one snapshot and it
     * must be an intact gzip stream. Used to prove a backup that was just written can really be restored.
     *
     * @throws IOException damaged, cut off or incomplete
     * @throws WrongPassphraseException the passphrase does not open it
     * @throws NotAnAdOneFileException not an archive at all
     */
    fun verify(input: InputStream, passphrase: CharArray): Verified {
        var entries = 0; var snapshots = 0; var bytes = 0L
        val buf = ByteArray(CHUNK)
        Reader(input, passphrase).use { reader ->
            while (true) {
                val entry = reader.next() ?: break
                entries++
                if (entry.kind == KIND_SNAPSHOT) {
                    snapshots++
                    // Reading the gzip stream to its end checks its CRC and length trailer.
                    val gz = java.util.zip.GZIPInputStream(entry.stream)
                    while (gz.read(buf) >= 0) { /* drain */ }
                }
                // Whatever is left of the entry (all of it for files) must be there in full.
                var read = 0L
                while (true) { val n = entry.stream.read(buf); if (n < 0) break; read += n }
                bytes += entry.size
                if (entry.kind != KIND_SNAPSHOT && read != entry.size) throw IOException("Backup file is incomplete")
            }
        }
        if (snapshots != 1) throw IOException("Backup file is damaged (it holds no records)")
        return Verified(entries, bytes)
    }

    /** File names inside an archive are untrusted: accept only plain names, never paths. */
    fun isSafeName(name: String): Boolean =
        name.isNotEmpty() && name.length <= 200 && name != "." && name != ".." &&
            name.none { it == '/' || it == '\\' || it == ':' || it.code < 32 }
}
