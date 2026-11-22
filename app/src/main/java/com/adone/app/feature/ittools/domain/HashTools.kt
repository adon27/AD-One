package com.adone.app.feature.ittools.domain

import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.CRC32
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

enum class HashAlgo(val label: String, val jca: String?, val hexLength: Int) {
    MD5("MD5", "MD5", 32), SHA1("SHA-1", "SHA-1", 40), SHA256("SHA-256", "SHA-256", 64), SHA512("SHA-512", "SHA-512", 128), CRC32("CRC32", null, 8)
}

/** Feeds the same bytes to every algorithm, so a large file is read once. */
class MultiHasher {
    private val digests = HashAlgo.entries.filter { it.jca != null }.associateWith { MessageDigest.getInstance(it.jca) }
    private val crc = CRC32()

    fun update(buffer: ByteArray, offset: Int, length: Int) {
        for (d in digests.values) d.update(buffer, offset, length)
        crc.update(buffer, offset, length)
    }

    /** Lower-case hex per algorithm, in the order of [HashAlgo]. Call once. */
    fun finish(): Map<HashAlgo, String> {
        val out = LinkedHashMap<HashAlgo, String>()
        for (a in HashAlgo.entries) out[a] = if (a == HashAlgo.CRC32) "%08x".format(crc.value) else Codecs.hexEncode(digests.getValue(a).digest())
        return out
    }
}

object HashTools {
    fun hashBytes(bytes: ByteArray): Map<HashAlgo, String> = MultiHasher().apply { update(bytes, 0, bytes.size) }.finish()

    fun hashText(text: String): Map<HashAlgo, String> = hashBytes(text.toByteArray(Charsets.UTF_8))

    /**
     * Reads [input] to its end in 256 KB pieces, so memory use does not depend on the file size.
     * [onProgress] gets the bytes read so far; it is also where the caller checks for cancellation (by throwing).
     * The stream is not closed here.
     */
    fun hashStream(input: InputStream, onProgress: (Long) -> Unit = {}): Map<HashAlgo, String> {
        val hasher = MultiHasher()
        val buffer = ByteArray(256 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            if (n > 0) { hasher.update(buffer, 0, n); total += n; onProgress(total) }
        }
        return hasher.finish()
    }

    fun hmacSha256(key: ByteArray, data: ByteArray): String {
        // An empty key is legal for HMAC but SecretKeySpec refuses an empty array; one zero byte is the same key after padding.
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(if (key.isEmpty()) ByteArray(1) else key, "HmacSHA256"))
        return Codecs.hexEncode(mac.doFinal(data))
    }

    /**
     * Strips what gets pasted along with a hash: spaces, line breaks, colons, a "0x" or "sha256:" prefix, the
     * file name of a `sha256sum` line ("<hash>  file.iso") and the label of a BSD line ("SHA256 (file) = <hash>").
     */
    fun normalise(expected: String): String {
        var s = expected.trim().lowercase()
        if ('=' in s) s = s.substringAfterLast('=').trim()
        val first = s.substringBefore(' ').substringBefore('\t')
        fun isHex(c: Char) = c in '0'..'9' || c in 'a'..'f'
        // Only when something that is not part of a hash follows (the file name); "ab12 cd34 …" is one hash typed in groups.
        if (HashAlgo.entries.any { it.hexLength == first.length } && first.all(::isHex) && s.substring(first.length).any { !isHex(it) && !it.isWhitespace() && it != ':' }) return first
        val colon = s.indexOf(':')
        if (colon in 1..10 && s.substring(0, colon).all { it.isLetterOrDigit() || it == '-' } && s.substring(0, colon).any { it !in '0'..'9' && it !in 'a'..'f' }) s = s.substring(colon + 1)
        s = s.removePrefix("0x")
        return s.filter { it in '0'..'9' || it in 'a'..'f' }
    }

    sealed class Verdict {
        /** The expected value equals the result of [algo]. */
        class Match(val algo: HashAlgo) : Verdict()
        /** It has the length of [algo] (or of no known algorithm when null) but is a different value. */
        class Mismatch(val algo: HashAlgo?) : Verdict()
        object Empty : Verdict()
    }

    fun compare(expected: String, results: Map<HashAlgo, String>): Verdict {
        val want = normalise(expected)
        if (want.isEmpty()) return Verdict.Empty
        results.entries.firstOrNull { it.value == want }?.let { return Verdict.Match(it.key) }
        return Verdict.Mismatch(HashAlgo.entries.firstOrNull { it.hexLength == want.length })
    }
}
