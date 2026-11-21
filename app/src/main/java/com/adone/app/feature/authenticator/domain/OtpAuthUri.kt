package com.adone.app.feature.authenticator.domain

import java.io.ByteArrayOutputStream

/** Result of reading one account description. Messages are for the user and never contain a secret. */
sealed class OtpParse {
    class Ok(val account: OtpAccount) : OtpParse()

    /** Understood, but a kind of account this app cannot generate correct codes for. */
    class Unsupported(val message: String) : OtpParse()

    class Invalid(val message: String) : OtpParse()
}

/** `otpauth://totp/Issuer:account?secret=…&issuer=…&algorithm=…&digits=…&period=…` (Google "Key URI format"). */
object OtpAuthUri {
    const val HOTP_MESSAGE = "Counter-based (HOTP) accounts are not supported"
    const val STEAM_MESSAGE = "Steam Guard codes are not supported"

    fun isOtpAuth(text: String): Boolean = text.trim().startsWith("otpauth://", ignoreCase = true)

    fun parse(text: String): OtpParse {
        val t = text.trim()
        if (!isOtpAuth(t)) return OtpParse.Invalid("Not an otpauth:// link")
        val rest = t.substring("otpauth://".length).substringBefore('#')
        val pathAndType = rest.substringBefore('?')
        val query = rest.substringAfter('?', "")
        val type = pathAndType.substringBefore('/').lowercase()
        val rawLabel = pathAndType.substringAfter('/', "").trim('/')

        val params = LinkedHashMap<String, String>()
        for (pair in query.split('&')) {
            if (pair.isEmpty()) continue
            val key = percentDecode(pair.substringBefore('='), plusIsSpace = true)?.lowercase() ?: continue
            val value = percentDecode(pair.substringAfter('=', ""), plusIsSpace = true) ?: return OtpParse.Invalid("The link is damaged (bad % encoding)")
            if (key !in params) params[key] = value
        }

        // Label: "Issuer:account" or just "account". A literal colon separates; an encoded one (%3A) is accepted too.
        val colon = rawLabel.indexOf(':').takeIf { it >= 0 }
        val encodedColon = if (colon == null) rawLabel.indexOf("%3A", ignoreCase = true).takeIf { it >= 0 } else null
        val (rawIssuer, rawAccount) = when {
            colon != null -> rawLabel.substring(0, colon) to rawLabel.substring(colon + 1)
            encodedColon != null -> rawLabel.substring(0, encodedColon) to rawLabel.substring(encodedColon + 3)
            else -> "" to rawLabel
        }
        val labelIssuer = (percentDecode(rawIssuer, plusIsSpace = false) ?: return OtpParse.Invalid("The link is damaged (bad % encoding)")).trim()
        val account = (percentDecode(rawAccount, plusIsSpace = false) ?: return OtpParse.Invalid("The link is damaged (bad % encoding)")).trim()
        val issuer = params["issuer"]?.trim().orEmpty().ifEmpty { labelIssuer }

        when {
            type == "hotp" -> return OtpParse.Unsupported(HOTP_MESSAGE)
            type == "steam" || params["encoder"].equals("steam", ignoreCase = true) -> return OtpParse.Unsupported(STEAM_MESSAGE)
            type != "totp" -> return OtpParse.Invalid("Unknown account type in the link")
        }

        val secretText = params["secret"].orEmpty()
        if (secretText.isBlank()) return OtpParse.Invalid("The link has no secret key")
        if (Base32.problem(secretText) != null) return OtpParse.Invalid("The secret key in the link is not valid Base32")

        val algorithm = if (params["algorithm"].isNullOrBlank()) OtpAlgorithm.SHA1
        else OtpAlgorithm.normalize(params["algorithm"]) ?: return OtpParse.Unsupported("This account uses an algorithm that is not supported")

        val digits = if (params["digits"].isNullOrBlank()) Totp.DEFAULT_DIGITS
        else params["digits"]!!.trim().toIntOrNull() ?: return OtpParse.Invalid("The number of digits in the link is not a number")
        if (digits == 5 && issuer.equals("Steam", ignoreCase = true)) return OtpParse.Unsupported(STEAM_MESSAGE)
        if (digits !in Totp.MIN_DIGITS..Totp.MAX_DIGITS) return OtpParse.Unsupported("Codes with $digits digits are not supported (6, 7 or 8 only)")

        val period = if (params["period"].isNullOrBlank()) Totp.DEFAULT_PERIOD
        else params["period"]!!.trim().toIntOrNull() ?: return OtpParse.Invalid("The period in the link is not a number")
        if (period !in Totp.MIN_PERIOD..Totp.MAX_PERIOD) {
            return OtpParse.Unsupported("A period of $period seconds is not supported (${Totp.MIN_PERIOD} to ${Totp.MAX_PERIOD} only)")
        }

        return OtpParse.Ok(
            OtpAccount(
                issuer = issuer.take(OtpValidation.MAX_NAME),
                account = account.take(OtpValidation.MAX_NAME),
                secret = Base32.clean(secretText),
                algorithm = algorithm, digits = digits, period = period,
            )
        )
    }

    /** Builds a link other authenticator apps can import. */
    fun build(a: OtpAccount): String {
        val label = if (a.issuer.isEmpty()) percentEncode(a.account) else percentEncode(a.issuer) + ":" + percentEncode(a.account)
        val sb = StringBuilder("otpauth://totp/").append(label).append("?secret=").append(Base32.clean(a.secret))
        if (a.issuer.isNotEmpty()) sb.append("&issuer=").append(percentEncode(a.issuer))
        sb.append("&algorithm=").append(a.algorithm).append("&digits=").append(a.digits).append("&period=").append(a.period)
        return sb.toString()
    }

    /** UTF-8 percent-decoding. Null when a % is not followed by two hex digits. */
    fun percentDecode(text: String, plusIsSpace: Boolean): String? {
        if (text.indexOf('%') < 0 && !(plusIsSpace && text.indexOf('+') >= 0)) return text
        val out = ByteArrayOutputStream(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c == '%' -> {
                    if (i + 2 >= text.length) return null
                    val hi = Character.digit(text[i + 1], 16)
                    val lo = Character.digit(text[i + 2], 16)
                    if (hi < 0 || lo < 0) return null
                    out.write(hi * 16 + lo)
                    i += 3
                }
                c == '+' && plusIsSpace -> { out.write(' '.code); i++ }
                else -> {
                    // Keep surrogate pairs (emoji) together so they encode to valid UTF-8.
                    val n = if (Character.isHighSurrogate(c) && i + 1 < text.length) 2 else 1
                    out.write(text.substring(i, i + n).toByteArray(Charsets.UTF_8))
                    i += n
                }
            }
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    /** Encodes everything except RFC 3986 unreserved characters. */
    fun percentEncode(text: String): String {
        val sb = StringBuilder(text.length + 8)
        for (b in text.toByteArray(Charsets.UTF_8)) {
            val c = (b.toInt() and 0xFF).toChar()
            if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '-' || c == '.' || c == '_' || c == '~') sb.append(c)
            else sb.append('%').append("0123456789ABCDEF"[(b.toInt() shr 4) and 15]).append("0123456789ABCDEF"[b.toInt() and 15])
        }
        return sb.toString()
    }
}
