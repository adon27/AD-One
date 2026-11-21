package com.adone.app.feature.authenticator.domain

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** RFC 4648 Base32 (the alphabet used for one-time-password secrets). */
object Base32 {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    /** Removes what people and apps add for readability: spaces, hyphens, padding; upper-cases ASCII letters. */
    fun clean(text: String): String {
        val sb = StringBuilder(text.length)
        for (c in text) {
            when {
                c == ' ' || c == '-' || c == '\t' || c == '\n' || c == '\r' || c == ' ' -> Unit
                c in 'a'..'z' -> sb.append(c - 32)
                else -> sb.append(c)
            }
        }
        return sb.toString().trimEnd('=')
    }

    /** Null when [text] is valid Base32 (after [clean]); otherwise a message for the user. Never echoes the text. */
    fun problem(text: String): String? {
        val s = clean(text)
        if (s.isEmpty()) return "The secret key is required"
        if (s.any { it !in ALPHABET }) return "The secret key may only contain the letters A–Z and the digits 2–7"
        // 1, 3 or 6 leftover characters cannot be produced by any byte sequence.
        if (s.length % 8 == 1 || s.length % 8 == 3 || s.length % 8 == 6) return "The secret key is incomplete (a character is missing)"
        return null
    }

    /** @throws IllegalArgumentException when [text] is not valid Base32. The message never contains the text. */
    fun decode(text: String): ByteArray {
        problem(text)?.let { throw IllegalArgumentException(it) }
        val s = clean(text)
        val out = ByteArray(s.length * 5 / 8)
        var buffer = 0
        var bits = 0
        var n = 0
        for (c in s) {
            buffer = (buffer shl 5) or ALPHABET.indexOf(c)
            bits += 5
            if (bits >= 8) {
                bits -= 8
                out[n++] = ((buffer shr bits) and 0xFF).toByte()
                buffer = buffer and ((1 shl bits) - 1)
            }
        }
        return out
    }

    fun decodeOrNull(text: String): ByteArray? = if (problem(text) == null) decode(text) else null

    fun encode(bytes: ByteArray, padding: Boolean = false): String {
        val sb = StringBuilder((bytes.size * 8 + 4) / 5)
        var buffer = 0
        var bits = 0
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and 0xFF)
            bits += 8
            while (bits >= 5) {
                bits -= 5
                sb.append(ALPHABET[(buffer shr bits) and 31])
                buffer = buffer and ((1 shl bits) - 1)
            }
        }
        if (bits > 0) sb.append(ALPHABET[(buffer shl (5 - bits)) and 31])
        if (padding) while (sb.length % 8 != 0) sb.append('=')
        return sb.toString()
    }
}

object OtpAlgorithm {
    const val SHA1 = "SHA1"
    const val SHA256 = "SHA256"
    const val SHA512 = "SHA512"
    val all = listOf(SHA1, SHA256, SHA512)

    /** Accepts the spellings other apps use ("sha1", "SHA-256", "HmacSHA512"); null when unsupported (for example MD5). */
    fun normalize(text: String?): String? {
        val t = (text ?: "").trim().uppercase().replace("-", "").replace("_", "").removePrefix("HMAC")
        return when (t) {
            "SHA1" -> SHA1
            "SHA256" -> SHA256
            "SHA512" -> SHA512
            else -> null
        }
    }

    internal fun macName(algorithm: String): String = when (algorithm) {
        SHA1 -> "HmacSHA1"
        SHA256 -> "HmacSHA256"
        SHA512 -> "HmacSHA512"
        else -> throw IllegalArgumentException("Unsupported algorithm")
    }
}

/** HOTP (RFC 4226) and TOTP (RFC 6238). Pure functions: the time is always passed in. */
object Totp {
    const val MIN_DIGITS = 6
    const val MAX_DIGITS = 8
    const val MIN_PERIOD = 15
    const val MAX_PERIOD = 120
    const val DEFAULT_DIGITS = 6
    const val DEFAULT_PERIOD = 30
    val digitOptions = listOf(6, 7, 8)

    private val POW10 = intArrayOf(1, 10, 100, 1_000, 10_000, 100_000, 1_000_000, 10_000_000, 100_000_000)

    fun hotp(key: ByteArray, counter: Long, digits: Int = DEFAULT_DIGITS, algorithm: String = OtpAlgorithm.SHA1): String {
        require(key.isNotEmpty()) { "Empty key" }
        require(digits in MIN_DIGITS..MAX_DIGITS) { "Digits must be 6, 7 or 8" }
        val name = OtpAlgorithm.macName(algorithm)
        val message = ByteArray(8) { i -> (counter ushr (56 - 8 * i)).toByte() }
        val hash = Mac.getInstance(name).apply { init(SecretKeySpec(key, name)) }.doFinal(message)
        val offset = hash[hash.size - 1].toInt() and 0x0F
        val binary = ((hash[offset].toInt() and 0x7F) shl 24) or
            ((hash[offset + 1].toInt() and 0xFF) shl 16) or
            ((hash[offset + 2].toInt() and 0xFF) shl 8) or
            (hash[offset + 3].toInt() and 0xFF)
        return (binary % POW10[digits]).toString().padStart(digits, '0')
    }

    fun counter(timeSeconds: Long, period: Int): Long = Math.floorDiv(timeSeconds, period.toLong())

    fun code(
        key: ByteArray,
        timeSeconds: Long,
        period: Int = DEFAULT_PERIOD,
        digits: Int = DEFAULT_DIGITS,
        algorithm: String = OtpAlgorithm.SHA1,
    ): String {
        require(period in MIN_PERIOD..MAX_PERIOD) { "Period must be $MIN_PERIOD to $MAX_PERIOD seconds" }
        return hotp(key, counter(timeSeconds, period), digits, algorithm)
    }

    /** Whole seconds until the code changes: `period` right at a boundary, 1 in the last second. */
    fun secondsRemaining(timeSeconds: Long, period: Int): Int = (period - Math.floorMod(timeSeconds, period.toLong())).toInt()

    /** "123456" → "123 456", 7 digits → "123 4567", 8 digits → "1234 5678". */
    fun group(code: String): String = if (code.length < 4) code else {
        val head = code.length / 2
        code.substring(0, head) + " " + code.substring(head)
    }
}
