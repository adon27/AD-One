package com.adone.app.feature.ittools.domain

/** The text that goes inside a QR code for each kind of content. Builders return null when a required field is missing. */
object QrPayloads {
    /** Bytes a version-40 QR code holds in byte mode at each error-correction level (L, M, Q, H). */
    val CAPACITY = mapOf("L" to 2953, "M" to 2331, "Q" to 1663, "H" to 1273)

    /** In the WIFI: format a backslash escapes the characters that have a meaning: \ ; , : " */
    fun wifiEscape(s: String): String {
        val sb = StringBuilder(s.length + 8)
        for (c in s) {
            if (c == '\\' || c == ';' || c == ',' || c == ':' || c == '"') sb.append('\\')
            sb.append(c)
        }
        return sb.toString()
    }

    /** @param security "WPA" (also WPA2/WPA3), "WEP" or "nopass". */
    fun wifi(ssid: String, password: String, security: String = "WPA", hidden: Boolean = false): String? {
        if (ssid.isEmpty()) return null
        val open = security == "nopass"
        if (!open && password.isEmpty()) return null
        return buildString {
            append("WIFI:T:").append(if (open) "nopass" else security).append(";S:").append(wifiEscape(ssid)).append(';')
            if (!open) append("P:").append(wifiEscape(password)).append(';')
            if (hidden) append("H:true;")
            append(';')
        }
    }

    /** vCard text values escape backslash, comma, semicolon and line breaks (RFC 6350 section 3.4). */
    fun vcardEscape(s: String): String = s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\r\n", "\\n").replace("\n", "\\n").replace("\r", "\\n")

    data class Contact(
        val firstName: String = "", val lastName: String = "", val organisation: String = "", val title: String = "",
        val phone: String = "", val email: String = "", val website: String = "", val address: String = "", val note: String = "",
    )

    /** vCard 3.0, the version every phone camera understands. Lines end with CRLF as the format requires. */
    fun vcard(c: Contact): String? {
        val first = c.firstName.trim()
        val last = c.lastName.trim()
        val org = c.organisation.trim()
        if (first.isEmpty() && last.isEmpty() && org.isEmpty()) return null
        val full = listOf(first, last).filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { org }
        val lines = ArrayList<String>()
        lines += "BEGIN:VCARD"
        lines += "VERSION:3.0"
        lines += "N:${vcardEscape(last)};${vcardEscape(first)};;;"
        lines += "FN:${vcardEscape(full)}"
        if (org.isNotEmpty()) lines += "ORG:${vcardEscape(org)}"
        if (c.title.isNotBlank()) lines += "TITLE:${vcardEscape(c.title.trim())}"
        if (c.phone.isNotBlank()) lines += "TEL;TYPE=CELL:${c.phone.trim().filter { it.isDigit() || it == '+' || it == ' ' || it == '-' }}"
        if (c.email.isNotBlank()) lines += "EMAIL:${vcardEscape(c.email.trim())}"
        if (c.website.isNotBlank()) lines += "URL:${vcardEscape(c.website.trim())}"
        if (c.address.isNotBlank()) lines += "ADR:;;${vcardEscape(c.address.trim())};;;;"
        if (c.note.isNotBlank()) lines += "NOTE:${vcardEscape(c.note.trim())}"
        lines += "END:VCARD"
        return lines.joinToString("\r\n", postfix = "\r\n")
    }

    /** Adds https:// when the text has no scheme, so scanners offer to open it. */
    fun url(text: String): String? {
        val t = text.trim()
        if (t.isEmpty() || t.any { it.isWhitespace() }) return null
        return if (Regex("^[A-Za-z][A-Za-z0-9+.-]*:").containsMatchIn(t)) t else "https://$t"
    }

    fun email(to: String, subject: String = "", body: String = ""): String? {
        val t = to.trim()
        if (t.isEmpty() || !t.contains('@') || t.any { it.isWhitespace() }) return null
        val query = listOfNotNull(
            subject.takeIf { it.isNotEmpty() }?.let { "subject=" + Codecs.urlEncode(it) },
            body.takeIf { it.isNotEmpty() }?.let { "body=" + Codecs.urlEncode(it) },
        )
        return "mailto:$t" + if (query.isEmpty()) "" else "?" + query.joinToString("&")
    }

    private fun dial(number: String): String? = number.trim().filter { it.isDigit() || it == '+' || it == '*' || it == '#' }.takeIf { n -> n.any { it.isDigit() } }

    fun phone(number: String): String? = dial(number)?.let { "tel:$it" }

    fun sms(number: String, message: String = ""): String? = dial(number)?.let { "SMSTO:$it:$message" }

    fun geo(latitude: String, longitude: String): String? {
        val lat = latitude.trim().toDoubleOrNull() ?: return null
        val lng = longitude.trim().toDoubleOrNull() ?: return null
        if (lat.isNaN() || lng.isNaN() || lat < -90 || lat > 90 || lng < -180 || lng > 180) return null
        return "geo:${latitude.trim()},${longitude.trim()}"
    }

    /**
     * A UPI "collect" link another person can scan to pay this address. [amount] is optional (rupees, up to two decimals).
     * The code only describes a payment; nothing is charged until the payer approves it in their own UPI app.
     */
    fun upi(vpa: String, name: String, amount: String = "", note: String = ""): String? {
        val pa = vpa.trim()
        if (!Regex("^[A-Za-z0-9._-]{2,256}@[A-Za-z0-9.-]{2,64}$").matches(pa)) return null
        val am = amount.trim()
        if (am.isNotEmpty() && !Regex("^\\d{1,7}(\\.\\d{1,2})?$").matches(am)) return null
        return buildString {
            append("upi://pay?pa=").append(Codecs.urlEncode(pa).replace("%40", "@"))
            if (name.isNotBlank()) append("&pn=").append(Codecs.urlEncode(name.trim()))
            if (am.isNotEmpty()) append("&am=").append(am)
            append("&cu=INR")
            if (note.isNotBlank()) append("&tn=").append(Codecs.urlEncode(note.trim()))
        }
    }
}
