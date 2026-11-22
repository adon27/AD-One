package com.adone.app.feature.ittools.domain

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Base64

/** Base64, URL and hex conversions. Every decoder returns null for input it cannot decode; none of them throws. */
object Codecs {
    fun base64Encode(bytes: ByteArray, urlSafe: Boolean = false, padding: Boolean = true): String {
        var enc = if (urlSafe) Base64.getUrlEncoder() else Base64.getEncoder()
        if (!padding) enc = enc.withoutPadding()
        return enc.encodeToString(bytes)
    }

    /** What a Base64 text looks like, or null when it is not Base64 at all. */
    data class Base64Shape(val urlSafe: Boolean, val padded: Boolean)

    fun base64Shape(text: String): Base64Shape? {
        var url = false
        var std = false
        var pad = 0
        var n = 0
        for (c in text) {
            when {
                c == ' ' || c == '\n' || c == '\r' || c == '\t' -> Unit
                c == '=' -> pad++
                pad > 0 -> return null // data after padding
                c == '-' || c == '_' -> { url = true; n++ }
                c == '+' || c == '/' -> { std = true; n++ }
                c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' -> n++
                else -> return null
            }
        }
        if (n == 0 || (url && std) || pad > 2 || n % 4 == 1) return null
        if (pad > 0 && (n + pad) % 4 != 0) return null
        return Base64Shape(url, pad > 0 || n % 4 == 0)
    }

    /** Decodes either alphabet, with or without padding, ignoring line breaks and spaces. */
    fun base64Decode(text: String): ByteArray? {
        base64Shape(text) ?: return null
        val sb = StringBuilder(text.length)
        for (c in text) when (c) {
            ' ', '\n', '\r', '\t', '=' -> Unit
            '-' -> sb.append('+')
            '_' -> sb.append('/')
            else -> sb.append(c)
        }
        return try { Base64.getDecoder().decode(sb.toString()) } catch (e: IllegalArgumentException) { null }
    }

    /** The text these bytes spell in UTF-8, or null when they are not valid UTF-8 (so binary is never shown as garbage). */
    fun utf8OrNull(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (e: CharacterCodingException) {
        null
    }

    private const val HEX = "0123456789abcdef"

    fun hexEncode(bytes: ByteArray, separator: String = "", upper: Boolean = false): String {
        val sb = StringBuilder(bytes.size * (2 + separator.length))
        for ((i, b) in bytes.withIndex()) {
            if (i > 0) sb.append(separator)
            val v = b.toInt() and 255
            sb.append(HEX[v shr 4]).append(HEX[v and 15])
        }
        return if (upper) sb.toString().uppercase() else sb.toString()
    }

    /** Accepts "48656c6c6f", "48 65 6C", "48:65:6c", "0x48,0x65" and line breaks. */
    fun hexDecode(text: String): ByteArray? {
        val digits = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c == '0' && i + 1 < text.length && (text[i + 1] == 'x' || text[i + 1] == 'X') -> i++ // skip the prefix
                c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F' -> digits.append(c)
                c == ' ' || c == ':' || c == '-' || c == ',' || c == '\n' || c == '\r' || c == '\t' -> Unit
                else -> return null
            }
            i++
        }
        if (digits.isEmpty() || digits.length % 2 != 0) return null
        return ByteArray(digits.length / 2) { ((Character.digit(digits[it * 2], 16) shl 4) or Character.digit(digits[it * 2 + 1], 16)).toByte() }
    }

    /** Classic dump: offset, sixteen bytes in hex, then the printable characters. At most [maxBytes] are shown. */
    fun hexDump(bytes: ByteArray, maxBytes: Int = 4096): String {
        val n = minOf(bytes.size, maxBytes)
        val sb = StringBuilder(n * 5)
        var off = 0
        while (off < n) {
            sb.append("%06x  ".format(off))
            for (k in 0 until 16) {
                if (off + k < n) { val v = bytes[off + k].toInt() and 255; sb.append(HEX[v shr 4]).append(HEX[v and 15]).append(' ') } else sb.append("   ")
                if (k == 7) sb.append(' ')
            }
            sb.append(' ')
            for (k in 0 until 16) {
                if (off + k >= n) break
                val v = bytes[off + k].toInt() and 255
                sb.append(if (v in 32..126) v.toChar() else '.')
            }
            sb.append('\n')
            off += 16
        }
        if (bytes.size > n) sb.append("… ${bytes.size - n} more bytes not shown\n")
        return sb.toString()
    }

    /** Percent-encodes everything except RFC 3986 unreserved characters. A space becomes %20, or + when [formStyle]. */
    fun urlEncode(text: String, formStyle: Boolean = false): String {
        val sb = StringBuilder(text.length + 16)
        for (b in text.toByteArray(Charsets.UTF_8)) {
            val v = b.toInt() and 255
            val c = v.toChar()
            when {
                c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '-' || c == '.' || c == '_' || c == '~' -> sb.append(c)
                c == ' ' && formStyle -> sb.append('+')
                else -> sb.append('%').append(HEX[v shr 4].uppercaseChar()).append(HEX[v and 15].uppercaseChar())
            }
        }
        return sb.toString()
    }

    /** Null for a broken escape (%4, %zz) or bytes that are not UTF-8. [plusIsSpace] reads form-style input. */
    fun urlDecode(text: String, plusIsSpace: Boolean = false): String? {
        val out = ByteArrayOutputStream(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '%') {
                if (i + 2 >= text.length) return null
                val hi = Character.digit(text[i + 1], 16)
                val lo = Character.digit(text[i + 2], 16)
                if (hi < 0 || lo < 0) return null
                out.write((hi shl 4) or lo)
                i += 3
            } else if (c == '+' && plusIsSpace) {
                out.write(' '.code); i++
            } else {
                // A character outside ASCII may be a surrogate pair: encode the whole code point.
                val cp = text.codePointAt(i)
                val n = Character.charCount(cp)
                out.write(text.substring(i, i + n).toByteArray(Charsets.UTF_8))
                i += n
            }
        }
        return utf8OrNull(out.toByteArray())
    }
}
