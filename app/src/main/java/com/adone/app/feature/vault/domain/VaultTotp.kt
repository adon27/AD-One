package com.adone.app.feature.vault.domain

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Everything needed to compute the codes of one login's authenticator key. */
class TotpParams(val key: ByteArray, val algorithm: String, val digits: Int, val period: Int) {
    override fun toString(): String = "TotpParams(redacted)"
}

/**
 * Minimal time-based one-time-password engine for the code shown inside a login item (RFC 6238 / RFC 4226,
 * Base32 per RFC 4648). The Authenticator tool has its own copy because features do not import each other.
 *
 * A login's key may be a bare Base32 secret or a whole `otpauth://totp/…` link (as Bitwarden stores it).
 * Counter-based (HOTP) and Steam keys are rejected rather than producing wrong codes.
 */
object VaultTotp {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    private val MAC = mapOf("SHA1" to "HmacSHA1", "SHA256" to "HmacSHA256", "SHA512" to "HmacSHA512")
    private val POW10 = intArrayOf(1, 10, 100, 1_000, 10_000, 100_000, 1_000_000, 10_000_000, 100_000_000)

    /** Spaces, hyphens, padding and lower case are tolerated. Null when [text] is empty or not Base32. */
    fun base32Decode(text: String): ByteArray? {
        val sb = StringBuilder(text.length)
        for (c in text) {
            when {
                c == ' ' || c == '-' || c == '\t' || c == '\n' || c == '\r' -> Unit
                c in 'a'..'z' -> sb.append(c - 32)
                else -> sb.append(c)
            }
        }
        val s = sb.toString().trimEnd('=')
        if (s.isEmpty() || s.any { it !in ALPHABET }) return null
        if (s.length % 8 == 1 || s.length % 8 == 3 || s.length % 8 == 6) return null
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

    fun hotp(key: ByteArray, counter: Long, digits: Int = 6, algorithm: String = "SHA1"): String {
        require(key.isNotEmpty()) { "Empty key" }
        require(digits in 6..8) { "Digits must be 6, 7 or 8" }
        val name = MAC[algorithm] ?: throw IllegalArgumentException("Unsupported algorithm")
        val message = ByteArray(8) { i -> (counter ushr (56 - 8 * i)).toByte() }
        val hash = Mac.getInstance(name).apply { init(SecretKeySpec(key, name)) }.doFinal(message)
        val offset = hash[hash.size - 1].toInt() and 0x0F
        val binary = ((hash[offset].toInt() and 0x7F) shl 24) or
            ((hash[offset + 1].toInt() and 0xFF) shl 16) or
            ((hash[offset + 2].toInt() and 0xFF) shl 8) or
            (hash[offset + 3].toInt() and 0xFF)
        return (binary % POW10[digits]).toString().padStart(digits, '0')
    }

    fun code(p: TotpParams, timeSeconds: Long): String = hotp(p.key, Math.floorDiv(timeSeconds, p.period.toLong()), p.digits, p.algorithm)

    fun secondsRemaining(p: TotpParams, timeSeconds: Long): Int = (p.period - Math.floorMod(timeSeconds, p.period.toLong())).toInt()

    /** "123456" → "123 456". */
    fun group(code: String): String = if (code.length < 4) code else code.substring(0, code.length / 2) + " " + code.substring(code.length / 2)

    /** Null when [text] is empty or a usable key; otherwise a message for the user that never echoes the key. */
    fun problem(text: String): String? {
        val t = text.trim()
        if (t.isEmpty()) return null
        if (t.startsWith("steam://", ignoreCase = true)) return "Steam Guard keys are not supported"
        if (!t.startsWith("otpauth://", ignoreCase = true)) {
            return if (base32Decode(t) == null) "Enter the Base32 key (letters A–Z, digits 2–7) or an otpauth:// link" else null
        }
        val rest = t.substring("otpauth://".length)
        val type = rest.substringBefore('/').substringBefore('?').lowercase()
        if (type == "hotp") return "Counter-based (HOTP) keys are not supported"
        if (type != "totp") return "This kind of authenticator key is not supported"
        val q = query(rest)
        if (q["encoder"].equals("steam", ignoreCase = true)) return "Steam Guard keys are not supported"
        if (base32Decode(q["secret"].orEmpty()) == null) return "The otpauth:// link has no valid secret"
        if (!q["algorithm"].isNullOrBlank() && algorithm(q["algorithm"]) == null) return "This key uses an algorithm that is not supported"
        val digits = if (q["digits"].isNullOrBlank()) 6 else q["digits"]!!.trim().toIntOrNull()
        if (digits == null || digits !in 6..8) return "Only 6, 7 or 8 digit codes are supported"
        val period = if (q["period"].isNullOrBlank()) 30 else q["period"]!!.trim().toIntOrNull()
        if (period == null || period !in 15..120) return "Only periods of 15 to 120 seconds are supported"
        return null
    }

    /** Null when [text] is empty or not usable (see [problem]). */
    fun parse(text: String): TotpParams? {
        val t = text.trim()
        if (t.isEmpty() || problem(t) != null) return null
        if (!t.startsWith("otpauth://", ignoreCase = true)) return TotpParams(base32Decode(t)!!, "SHA1", 6, 30)
        val q = query(t.substring("otpauth://".length))
        return TotpParams(
            key = base32Decode(q["secret"].orEmpty())!!,
            algorithm = if (q["algorithm"].isNullOrBlank()) "SHA1" else algorithm(q["algorithm"])!!,
            digits = q["digits"]?.trim()?.toIntOrNull() ?: 6,
            period = q["period"]?.trim()?.toIntOrNull() ?: 30,
        )
    }

    private fun algorithm(text: String?): String? =
        (text ?: "").trim().uppercase().replace("-", "").removePrefix("HMAC").takeIf { it in MAC }

    private fun query(rest: String): Map<String, String> {
        val out = HashMap<String, String>()
        for (pair in rest.substringAfter('?', "").substringBefore('#').split('&')) {
            if (pair.isEmpty()) continue
            val key = pair.substringBefore('=').lowercase()
            if (key !in out) out[key] = percentDecode(pair.substringAfter('=', ""))
        }
        return out
    }

    /** Enough for the ASCII parameters read here; a broken escape is kept as it is and fails validation later. */
    private fun percentDecode(text: String): String {
        if (text.indexOf('%') < 0 && text.indexOf('+') < 0) return text
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '%' && i + 2 < text.length && Character.digit(text[i + 1], 16) >= 0 && Character.digit(text[i + 2], 16) >= 0) {
                sb.append((Character.digit(text[i + 1], 16) * 16 + Character.digit(text[i + 2], 16)).toChar())
                i += 3
            } else {
                sb.append(if (c == '+') ' ' else c)
                i++
            }
        }
        return sb.toString()
    }
}
