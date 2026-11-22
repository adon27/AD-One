package com.adone.app.feature.upi.domain

import java.io.ByteArrayOutputStream

/** What a UPI QR (or a manual entry) asks for. Amounts are minor units (paise). */
data class UpiRequest(
    val payeeVpa: String,
    val payeeName: String = "",
    /** Amount fixed by the QR, or null when the payer chooses it. */
    val amountMinor: Long? = null,
    val note: String = "",
    /** The reference printed in the QR (informational; a fresh one is generated for every payment). */
    val txnRef: String = "",
    /** Merchant category code (4 digits) or "". */
    val merchantCode: String = "",
)

sealed interface UpiParseResult {
    data class Ok(
        val request: UpiRequest,
        /** The QR carried a readable amount, which the confirm screen pre-fills and points out. */
        val amountFixed: Boolean,
        /** The QR carried an amount that could not be read; the user must type it. */
        val amountUnreadable: Boolean,
        /** The QR carried no payee name: the user should check the UPI ID carefully. */
        val hasPayeeName: Boolean,
    ) : UpiParseResult

    data class Error(val message: String) : UpiParseResult
}

/** Parsing of scanned QR text into a [UpiRequest]. Pure Kotlin; never throws. */
object UpiQr {
    const val NOT_UPI = "This QR is not a UPI QR"
    const val NAME_MAX = 80
    const val NOTE_MAX = 50

    private val VPA = Regex("""[A-Za-z0-9._-]{1,255}@[A-Za-z][A-Za-z0-9]{1,63}""")
    private val AMOUNT = Regex("""\d{1,9}(\.\d{0,2})?|\.\d{1,2}""")

    fun isValidVpa(value: String): Boolean = VPA.matches(value.trim())

    fun parse(raw: String?): UpiParseResult = try {
        val text = raw.orEmpty().trim().trim('﻿').trim()
        when {
            text.isEmpty() -> UpiParseResult.Error("Nothing could be read from this QR. Try again.")
            text.length > 4096 -> UpiParseResult.Error("$NOT_UPI.")
            else -> {
                val link = extractLink(text)
                if (link == null) UpiParseResult.Error(describeNonUpi(text)) else parseLink(link)
            }
        }
    } catch (e: Throwable) { // QR content is whatever someone printed: no failure reading it may escape
        UpiParseResult.Error("$NOT_UPI.")
    }

    /** Amount text from a QR ("am=") to minor units; null when missing, malformed or zero. */
    fun parseAmount(text: String): Long? {
        val t = text.trim()
        if (!AMOUNT.matches(t)) return null
        val dot = t.indexOf('.')
        val whole = if (dot < 0) t else t.substring(0, dot)
        val frac = if (dot < 0) "" else t.substring(dot + 1)
        val minor = (whole.ifEmpty { "0" }).toLong() * 100 + frac.padEnd(2, '0').toLong()
        return minor.takeIf { it > 0 }
    }

    private fun describeNonUpi(text: String): String = when {
        text.startsWith("http://", true) || text.startsWith("https://", true) -> "$NOT_UPI. It contains a web link."
        looksLikeEmv(text) -> "$NOT_UPI. It is a card / Bharat QR payment code without a UPI ID."
        else -> "$NOT_UPI."
    }

    private fun looksLikeEmv(text: String) = text.startsWith("0002") && text.length >= 20 && text.take(4).all { it.isDigit() }

    /** Returns the `upi://…` string: the text itself, or one embedded in a Bharat QR / EMV payload. */
    private fun extractLink(text: String): String? {
        if (text.startsWith("upi://", ignoreCase = true)) return text
        if (!looksLikeEmv(text)) return null
        findInTlv(text, depth = 0)?.let { return it }
        // Damaged length fields: fall back to the raw position, dropping a trailing CRC element.
        val at = text.indexOf("upi://", ignoreCase = true)
        if (at < 0) return null
        return text.substring(at).replace(Regex("""6304[0-9A-Fa-f]{4}$"""), "")
    }

    /** Walks EMV tag(2) length(2) value records, descending into templates, looking for a value that is a UPI link. */
    private fun findInTlv(data: String, depth: Int): String? {
        var i = 0
        val values = ArrayList<String>()
        while (i + 4 <= data.length) {
            val len = data.substring(i + 2, i + 4).toIntOrNull() ?: return null
            if (!data[i].isDigit() || !data[i + 1].isDigit() || i + 4 + len > data.length) return null
            values.add(data.substring(i + 4, i + 4 + len))
            i += 4 + len
        }
        if (i != data.length) return null
        values.firstOrNull { it.startsWith("upi://", ignoreCase = true) }?.let { return it }
        if (depth < 2) for (v in values) if (v.length >= 10) findInTlv(v, depth + 1)?.let { return it }
        return null
    }

    private fun parseLink(link: String): UpiParseResult {
        val rest = link.substring("upi://".length).substringBefore('#')
        val action = rest.substringBefore('?').trim('/').lowercase()
        if (action != "pay") {
            return UpiParseResult.Error(
                if (action.isEmpty()) "This UPI QR is incomplete."
                else "This UPI QR is not a payment request (it is a \"${action.take(20)}\" request). AD ONE only prepares payments."
            )
        }
        val params = LinkedHashMap<String, String>()
        if (rest.contains('?')) {
            for (part in rest.substringAfter('?').split('&')) {
                if (part.isEmpty()) continue
                val key = UpiCodec.decode(part.substringBefore('=')).trim().lowercase()
                val value = if (part.contains('=')) UpiCodec.decode(part.substringAfter('=')) else ""
                if (key.isNotEmpty() && key !in params) params[key] = clean(value)
            }
        }
        val pa = params["pa"].orEmpty()
        if (pa.isEmpty()) return UpiParseResult.Error("This UPI QR has no payee UPI ID, so it cannot be paid.")
        if (!isValidVpa(pa)) return UpiParseResult.Error("The UPI ID in this QR (\"${pa.take(60)}\") is not valid.")
        val cu = params["cu"].orEmpty()
        if (cu.isNotEmpty() && !cu.equals("INR", ignoreCase = true)) {
            return UpiParseResult.Error("This QR asks for a payment in ${cu.take(8)}. Only INR payments are supported.")
        }
        val name = params["pn"].orEmpty().take(NAME_MAX)
        val amText = params["am"].orEmpty()
        val amount = parseAmount(amText)
        val mc = params["mc"].orEmpty().takeIf { it.length == 4 && it.all(Char::isDigit) && it != "0000" }.orEmpty()
        return UpiParseResult.Ok(
            request = UpiRequest(
                payeeVpa = pa, payeeName = name, amountMinor = amount,
                note = params["tn"].orEmpty().take(NOTE_MAX),
                txnRef = params["tr"].orEmpty().take(64), merchantCode = mc,
            ),
            amountFixed = amount != null,
            // "0" / "0.00" means "payer decides"; anything else that did not parse is flagged.
            amountUnreadable = amount == null && amText.isNotEmpty() && amText.trim().any { it != '0' && it != '.' },
            hasPayeeName = name.isNotEmpty(),
        )
    }

    /** Drops control characters and collapses whitespace so a QR cannot inject odd text into the screen. */
    private fun clean(value: String): String =
        value.map { if (it.isWhitespace()) ' ' else it }.filter { Character.getType(it) != Character.FORMAT.toInt() && !it.isISOControl() && it != '�' }
            .joinToString("").replace(Regex(""" +"""), " ").trim()
}

/** Percent-encoding for UPI links (UTF-8). */
object UpiCodec {
    /** Decodes %XX sequences and '+' (space). Malformed escapes are kept as written. */
    fun decode(s: String): String {
        val out = ByteArrayOutputStream(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 < s.length) {
                val hi = Character.digit(s[i + 1], 16)
                val lo = Character.digit(s[i + 2], 16)
                if (hi >= 0 && lo >= 0) {
                    out.write(hi * 16 + lo)
                    i += 3
                    continue
                }
            }
            if (c == '+') {
                out.write(' '.code)
                i++
                continue
            }
            val cp = s.codePointAt(i)
            out.write(String(Character.toChars(cp)).toByteArray(Charsets.UTF_8))
            i += Character.charCount(cp)
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    /** Encodes everything except unreserved characters (and '@' when [keepAt], as UPI IDs are written). */
    fun encode(s: String, keepAt: Boolean = false): String {
        val sb = StringBuilder(s.length + 8)
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = (b.toInt() and 0xFF).toChar()
            if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '-' || c == '.' || c == '_' || c == '~' || (keepAt && c == '@')) {
                sb.append(c)
            } else {
                sb.append('%').append("0123456789ABCDEF"[(b.toInt() shr 4) and 0xF]).append("0123456789ABCDEF"[b.toInt() and 0xF])
            }
        }
        return sb.toString()
    }
}
