package com.adone.app.feature.webadmin.domain

import java.net.URI

/** The pieces of an http(s) URL the tools work with. [path] always starts with "/" and includes the query. */
data class UrlParts(val scheme: String, val host: String, val port: Int, val path: String) {
    val https: Boolean get() = scheme == "https"
    val defaultPort: Boolean get() = (https && port == 443) || (!https && port == 80)
    /** Value of the Host header: the port is added only when it is not the scheme's own. */
    val hostHeader: String get() {
        val h = if (host.contains(':')) "[$host]" else host
        return if (defaultPort) h else "$h:$port"
    }
    val origin: String get() = "$scheme://$hostHeader"
    override fun toString(): String = origin + path
}

object WebUrls {
    const val MAX_URL = 2000

    /** Characters java.net.URI refuses but browsers accept in links; they are percent-encoded before parsing. */
    private fun sanitize(raw: String): String {
        val sb = StringBuilder(raw.length + 16)
        for (c in raw) {
            when {
                c == ' ' -> sb.append("%20")
                c == '"' || c == '<' || c == '>' || c == '\\' || c == '^' || c == '`' || c == '{' || c == '|' || c == '}' ->
                    sb.append('%').append(String.format("%02X", c.code))
                c.code < 0x20 || c.code == 0x7f -> Unit // control characters are dropped, as browsers do
                c.code > 0x7e -> c.toString().toByteArray(Charsets.UTF_8).forEach { sb.append('%').append(String.format("%02X", it.toInt() and 0xff)) }
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    /** Parses an absolute http(s) URL; null for anything else. Never throws. */
    fun parse(url: String): UrlParts? = try {
        val text = url.trim()
        if (text.isEmpty() || text.length > MAX_URL) null else {
            val schemeEnd = text.indexOf("://")
            val scheme = if (schemeEnd > 0) text.substring(0, schemeEnd).lowercase() else ""
            if (scheme != "http" && scheme != "https") null else {
                // The host is cut out by hand so that international names can be converted before URI sees them.
                val rest = text.substring(schemeEnd + 3)
                val authEnd = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }.let { if (it < 0) rest.length else it }
                var authority = rest.substring(0, authEnd)
                val tail = rest.substring(authEnd)
                if (authority.contains('@')) authority = authority.substringAfterLast('@') // credentials are never used or kept
                var host: String
                var port = -1
                if (authority.startsWith("[")) {
                    val close = authority.indexOf(']')
                    if (close < 0) return null
                    host = authority.substring(1, close)
                    val after = authority.substring(close + 1)
                    if (after.startsWith(":") && after.length > 1) port = after.substring(1).toInt()
                } else {
                    val colon = authority.lastIndexOf(':')
                    if (colon >= 0) {
                        host = authority.substring(0, colon)
                        val p = authority.substring(colon + 1)
                        if (p.isNotEmpty()) port = p.toInt()
                    } else host = authority
                }
                host = host.trim().trimEnd('.').lowercase()
                if (host.any { it.code > 0x7e }) host = java.net.IDN.toASCII(host).lowercase()
                val validHost = host.isNotEmpty() && host.length <= 253 &&
                    host.all { it.isLetterOrDigit() || it == '-' || it == '.' || it == ':' || it == '_' } && !host.contains("..")
                if (!validHost) null else {
                    if (port == -1) port = if (scheme == "https") 443 else 80
                    if (port !in 1..65535) null else {
                        var path = sanitize(tail.substringBefore('#'))
                        if (path.isEmpty()) path = "/" else if (path.startsWith("?")) path = "/$path"
                        UrlParts(scheme, host, port, path)
                    }
                }
            }
        }
    } catch (e: Exception) {
        null
    }

    /** What the user typed, made into a full URL: "example.com" becomes "https://example.com/". Null when it is not a web address. */
    fun normalise(input: String): String? {
        val text = input.trim()
        if (text.isEmpty() || text.any { it.isWhitespace() }) return null
        val withScheme = if (text.contains("://")) text else "https://$text"
        val parts = parse(withScheme) ?: return null
        // A bare word such as "localhost" is allowed (intranet), but there must be a letter or digit in it.
        if (parts.host.none { it.isLetterOrDigit() }) return null
        return parts.toString()
    }

    /** A domain name typed by the user ("https://www.example.com/x" gives "www.example.com"). */
    fun hostOf(input: String): String? = normalise(input)?.let { parse(it)?.host }

    /** Resolves a link found on [base]; null for links that are not http(s) (mailto:, javascript:, data:, tel:). */
    fun resolve(base: String, ref: String): String? = try {
        val r = ref.trim()
        if (r.isEmpty() || r.startsWith("#") || r.length > MAX_URL) null else {
            val lower = r.take(12).lowercase()
            val colon = r.indexOf(':')
            val hasScheme = colon > 0 && r.substring(0, colon).all { it.isLetterOrDigit() || it == '+' || it == '-' || it == '.' } &&
                r.indexOfFirst { it == '/' || it == '?' || it == '#' }.let { it < 0 || it > colon }
            when {
                hasScheme && !lower.startsWith("http://") && !lower.startsWith("https://") -> null
                hasScheme -> parse(r)?.toString()
                r.startsWith("//") -> parse((parse(base)?.scheme ?: "https") + ":" + r)?.toString()
                else -> {
                    val b = parse(base)
                    if (b == null) null else {
                        val p = parse(URI(b.toString()).resolve(sanitize(r.substringBefore('#'))).normalize().toString())
                        // URI keeps ".." segments that climb above the root; browsers drop them.
                        var path = p?.path ?: ""
                        while (path.startsWith("/../")) path = path.substring(3)
                        if (path == "/..") path = "/"
                        p?.copy(path = path)?.toString()
                    }
                }
            }
        }
    } catch (e: Exception) {
        null
    }

    fun isIp(host: String): Boolean {
        if (host.contains(':')) return true
        val p = host.split('.')
        return p.size == 4 && p.all { s -> s.isNotEmpty() && s.length <= 3 && s.all { it.isDigit() } && s.toInt() <= 255 }
    }

    /**
     * Two-label public suffixes this app knows. LIMITATION: this is a short built-in list, not the full Public
     * Suffix List (which has thousands of entries and changes). For a suffix that is missing here (for example
     * a private one such as "github.io" or a rarer country suffix) the last two labels are taken, which can be
     * one label too few. The Domain tool lets the user correct the name by hand.
     */
    val MULTI_PART_SUFFIXES: Set<String> = setOf(
        "co.in", "net.in", "org.in", "gen.in", "firm.in", "ind.in", "ac.in", "edu.in", "res.in", "gov.in", "nic.in",
        "co.uk", "org.uk", "me.uk", "ac.uk", "gov.uk", "ltd.uk", "plc.uk", "net.uk", "sch.uk",
        "com.au", "net.au", "org.au", "edu.au", "gov.au", "id.au", "asn.au",
        "co.nz", "org.nz", "net.nz", "govt.nz", "ac.nz",
        "co.za", "org.za", "net.za", "gov.za", "ac.za",
        "com.br", "net.br", "org.br", "gov.br",
        "com.cn", "net.cn", "org.cn", "gov.cn",
        "co.jp", "ne.jp", "or.jp", "ac.jp", "go.jp",
        "co.kr", "or.kr", "com.sg", "com.my", "com.hk", "com.tw", "co.id", "co.th", "com.ph", "com.vn",
        "com.pk", "com.bd", "com.np", "com.lk", "com.sa", "com.eg", "com.ng", "co.ke",
        "com.mx", "com.ar", "com.co", "com.pe", "com.tr", "co.il", "com.ua",
    )

    /** "shop.example.co.in" gives "example.co.in"; an IP address or a single label is returned unchanged. */
    fun registrableDomain(host: String): String {
        val h = host.trim().trimEnd('.').lowercase()
        if (h.isEmpty() || isIp(h)) return h
        val labels = h.split('.').filter { it.isNotEmpty() }
        if (labels.size <= 2) return labels.joinToString(".")
        val lastTwo = labels.takeLast(2).joinToString(".")
        return if (lastTwo in MULTI_PART_SUFFIXES) labels.takeLast(3).joinToString(".") else lastTwo
    }

    fun sameSite(a: String, b: String): Boolean = a.removePrefix("www.") == b.removePrefix("www.")
}
