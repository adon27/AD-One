package com.adone.app.feature.nettools.domain

enum class HostKind { IPV4, IPV6, NAME }

/**
 * What may be typed as a host. Everything a network tool is pointed at passes through here first, and the
 * ping binary only ever receives a string this object accepted (or an address the resolver produced, checked
 * again with [isSafeIpArgument]). The rules are deliberately narrow: ASCII letters, digits, hyphens and dots
 * for names, strict dotted-quad IPv4, strict IPv6. Nothing that could be read as an option (a leading '-'),
 * a second host (spaces, commas) or a range (a '/') can pass.
 */
object HostRules {
    const val MAX_LENGTH = 253

    /**
     * Tidies what people actually paste: "https://example.com:8443/path", "[2001:db8::1]:443", "Example.COM.".
     * The result is NOT trusted; it still has to pass [kind].
     */
    fun normalise(input: String): String {
        var s = input.trim().lowercase()
        if (s.length > 2048) return s.take(MAX_LENGTH + 1)   // hopeless; too long to be valid, and not worth scanning
        val scheme = s.indexOf("://")
        if (scheme in 1..10) s = s.substring(scheme + 3)
        // A path is dropped, but "10.0.0.0/24" is left as it is: that is a subnet, and it must be refused as one
        // rather than quietly turned into its first address.
        val slash = s.indexOf('/')
        if (slash >= 0) {
            val rest = s.substring(slash + 1)
            val prefixLike = rest.isNotEmpty() && rest.length <= 3 && rest.all { it in '0'..'9' }
            if (!prefixLike) s = s.substring(0, slash)
        }
        s = s.substringBefore('?').substringBefore('#')
        if (s.startsWith("[")) {
            val end = s.indexOf(']')
            if (end > 0) s = s.substring(1, end)
        } else if (s.count { it == ':' } == 1) {
            val port = s.substringAfter(':')
            if (port.isNotEmpty() && port.length <= 5 && port.all { it in '0'..'9' }) s = s.substringBefore(':')
        }
        return s.removeSuffix(".")
    }

    fun isIpv4(s: String): Boolean = Ip4.parse(s) != null
    fun isIpv6(s: String): Boolean = Ip6.bytes(s) != null

    /** A DNS host name. [allowUnderscore] is for DNS lookups only ("_dmarc.example.com"); hosts never have one. */
    fun isName(s: String, allowUnderscore: Boolean = false): Boolean {
        if (s.isEmpty() || s.length > MAX_LENGTH) return false
        val labels = s.split('.')
        for (label in labels) {
            if (label.isEmpty() || label.length > 63) return false
            if (label.first() == '-' || label.last() == '-') return false
            for (c in label) {
                val ok = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '-' || (allowUnderscore && c == '_')
                if (!ok) return false
            }
        }
        // The last label must contain a letter, as every real top-level domain and host name does. That keeps out
        // malformed IPv4 addresses (1.2.3, 300.1.1.1) and things written like a range (10.0.0.1-50).
        return labels.last().any { it in 'a'..'z' || it in 'A'..'Z' }
    }

    fun kind(s: String, allowUnderscore: Boolean = false): HostKind? = when {
        isIpv4(s) -> HostKind.IPV4
        isIpv6(s) -> HostKind.IPV6
        isName(s, allowUnderscore) -> HostKind.NAME
        else -> null
    }

    /** Message for the host field, or null when [s] (already normalised) is acceptable. */
    fun error(s: String): String? = when {
        s.isEmpty() -> "Type a host name or an IP address"
        s.length > MAX_LENGTH -> "That is too long to be a host name"
        s.any { it.code > 127 } -> "Use plain letters only (for international names, the xn-- form)"
        s.contains('/') || s.contains(' ') || s.contains(',') -> "One host only: no ranges, lists or subnets"
        kind(s) == null -> "That is not a valid host name or IP address"
        else -> null
    }

    /** An address literal fit to hand to the ping binary: IPv4, or IPv6 with an optional interface zone. */
    fun isSafeIpArgument(s: String): Boolean {
        if (isIpv4(s)) return true
        val percent = s.indexOf('%')
        if (percent < 0) return isIpv6(s)
        val zone = s.substring(percent + 1)
        val zoneOk = zone.length in 1..16 && zone.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' }
        return zoneOk && isIpv6(s.substring(0, percent))
    }

    /** A registrable-looking domain for WHOIS: a name with at least two labels. */
    fun isDomain(s: String): Boolean = isName(s) && s.contains('.')
}

data class PortPreset(val label: String, val ports: List<Int>)

/**
 * The ports of one port-check run. The limits are part of the tool's purpose (checking that the services of
 * one's own server are reachable) and are enforced here, not just in the screen.
 */
object PortSpec {
    const val MAX_PORTS = 100
    const val MAX_RANGE = 100

    val presets = listOf(
        PortPreset("Web", listOf(80, 443, 8080, 8443)),
        PortPreset("Mail", listOf(25, 465, 587, 993, 995)),
        PortPreset("Remote", listOf(22, 3389, 5900)),
        PortPreset("Database", listOf(3306, 5432, 1433, 27017, 6379)),
        PortPreset("DNS", listOf(53)),
    )

    sealed interface Parsed {
        data class Ok(val ports: List<Int>) : Parsed
        data class Bad(val reason: String) : Parsed
    }

    /** Accepts "22, 80 443; 8000-8010". Duplicates are dropped and the result is sorted. */
    fun parse(text: String): Parsed {
        if (text.length > 2000) return Parsed.Bad("That list is too long")
        val tokens = text.split(',', ';', ' ', '\n', '\t', '\r').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return Parsed.Bad("Type at least one port, or pick a preset")
        val out = sortedSetOf<Int>()
        for (token in tokens) {
            val dash = token.indexOf('-')
            if (dash < 0) {
                val p = port(token) ?: return Parsed.Bad("\"${token.take(12)}\" is not a port (1 to 65535)")
                out += p
            } else {
                val from = port(token.substring(0, dash)) ?: return Parsed.Bad("\"${token.take(12)}\" is not a port range")
                val to = port(token.substring(dash + 1)) ?: return Parsed.Bad("\"${token.take(12)}\" is not a port range")
                if (to < from) return Parsed.Bad("Range ${token.take(12)} runs backwards")
                if (to - from + 1 > MAX_RANGE) return Parsed.Bad("A range may cover at most $MAX_RANGE ports")
                for (p in from..to) out += p
            }
            if (out.size > MAX_PORTS) return Parsed.Bad("At most $MAX_PORTS ports in one run")
        }
        return Parsed.Ok(out.toList())
    }

    private fun port(s: String): Int? {
        if (s.isEmpty() || s.length > 5 || !s.all { it in '0'..'9' }) return null
        return s.toInt().takeIf { it in 1..65535 }
    }

    fun serviceName(port: Int): String = when (port) {
        20, 21 -> "FTP"; 22 -> "SSH"; 23 -> "Telnet"; 25 -> "SMTP"; 53 -> "DNS"; 80 -> "HTTP"; 110 -> "POP3"; 123 -> "NTP"
        143 -> "IMAP"; 443 -> "HTTPS"; 445 -> "SMB"; 465 -> "SMTPS"; 587 -> "Submission"; 993 -> "IMAPS"; 995 -> "POP3S"
        1433 -> "SQL Server"; 1521 -> "Oracle"; 3306 -> "MySQL"; 3389 -> "RDP"; 5432 -> "PostgreSQL"; 5900 -> "VNC"
        6379 -> "Redis"; 8080 -> "HTTP alt"; 8443 -> "HTTPS alt"; 27017 -> "MongoDB"
        else -> ""
    }

    /** The first bytes a server sent, made safe to show: printable ASCII only, one line, at most [max] characters. */
    fun banner(bytes: ByteArray, length: Int, max: Int = 120): String {
        val sb = StringBuilder()
        for (i in 0 until minOf(length, bytes.size, 256)) {
            val c = bytes[i].toInt() and 0xFF
            if (c == '\r'.code || c == '\n'.code) { if (sb.isNotEmpty()) break else continue }
            sb.append(if (c in 32..126) c.toChar() else '.')
            if (sb.length >= max) break
        }
        return sb.toString().trim().trim('.')
    }
}
