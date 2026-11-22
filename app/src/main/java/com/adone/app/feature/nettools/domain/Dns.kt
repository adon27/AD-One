package com.adone.app.feature.nettools.domain

import org.json.JSONObject
import java.net.URLEncoder

enum class DnsType(val code: Int, val hint: String) {
    A(1, "IPv4 address"), AAAA(28, "IPv6 address"), MX(15, "Mail servers"), TXT(16, "Text (SPF, DKIM, verification)"),
    NS(2, "Name servers"), CNAME(5, "Alias"), SOA(6, "Zone authority"), CAA(257, "Who may issue certificates"), PTR(12, "Reverse lookup of an IP"),
}

enum class DnsResolver(val label: String, val host: String, val path: String) {
    CLOUDFLARE("Cloudflare (1.1.1.1)", "cloudflare-dns.com", "/dns-query"),
    GOOGLE("Google (8.8.8.8)", "dns.google", "/resolve"),
}

data class DnsRecord(val name: String, val type: String, val ttl: Long?, val data: String)

data class DnsAnswer(
    val status: Int, val statusText: String, val records: List<DnsRecord>, val authority: List<DnsRecord>,
    val truncated: Boolean, val authenticated: Boolean,
)

/** DNS over HTTPS, JSON flavour (the format Cloudflare and Google both serve). Pure: URLs out, text in. */
object Dns {
    /**
     * The name to ask for, or null when [input] is not acceptable for [type].
     * PTR takes an IP address and asks for its in-addr.arpa / ip6.arpa name.
     */
    fun queryName(input: String, type: DnsType): String? {
        val s = HostRules.normalise(input)
        if (type == DnsType.PTR) {
            reverseName(s)?.let { return it }
            return s.takeIf { it.endsWith(".arpa") && HostRules.isName(it) }
        }
        return s.takeIf { HostRules.isName(it, allowUnderscore = true) }
    }

    fun reverseName(ip: String): String? {
        Ip4.parse(ip)?.let { v -> return Ip4.format(v).split('.').reversed().joinToString(".") + ".in-addr.arpa" }
        val v6 = Ip6.parse(ip) ?: return null
        return Ip6.expanded(v6).replace(":", "").reversed().toList().joinToString(".") + ".ip6.arpa"
    }

    fun url(resolver: DnsResolver, name: String, type: DnsType): String =
        "https://${resolver.host}${resolver.path}?name=" + URLEncoder.encode(name, "UTF-8") + "&type=" + type.name

    fun typeName(code: Int): String = DnsType.entries.firstOrNull { it.code == code }?.name ?: when (code) {
        46 -> "RRSIG"; 47 -> "NSEC"; 48 -> "DNSKEY"; 43 -> "DS"; 33 -> "SRV"; 65 -> "HTTPS"; 64 -> "SVCB"; 39 -> "DNAME"
        else -> "TYPE$code"
    }

    fun statusText(code: Int): String = when (code) {
        0 -> "OK"
        1 -> "The resolver could not understand the question (FORMERR)"
        2 -> "The domain's name servers failed to answer (SERVFAIL)"
        3 -> "This name does not exist (NXDOMAIN)"
        4 -> "The resolver does not support this question (NOTIMP)"
        5 -> "The resolver refused to answer (REFUSED)"
        else -> "DNS error code $code"
    }

    fun parse(json: String): NetParsed<DnsAnswer> {
        val root = NetJson.obj(json) ?: return NetParsed.Failed("The resolver's answer could not be read.")
        if (!root.has("Status")) return NetParsed.Failed(root.str("error", 160).ifBlank { "The resolver's answer was not a DNS reply." })
        val status = root.optInt("Status", -1)
        val answers = root.arr("Answer")?.objects(100)?.mapNotNull { record(it) } ?: emptyList()
        val authority = root.arr("Authority")?.objects(20)?.mapNotNull { record(it) } ?: emptyList()
        return NetParsed.Ok(DnsAnswer(status, statusText(status), answers, authority, root.optBoolean("TC", false), root.optBoolean("AD", false)))
    }

    private fun record(o: JSONObject): DnsRecord? {
        val raw = o.str("data", 2000)
        if (raw.isEmpty()) return null
        val type = o.optInt("type", 0)
        val ttl = if (o.has("TTL") && !o.isNull("TTL")) o.optLong("TTL", -1L).takeIf { it in 0..4_294_967_295L } else null
        return DnsRecord(o.str("name", 260).removeSuffix("."), typeName(type), ttl, pretty(type, raw))
    }

    /** Record data made readable: TXT without its quoting, CAA decoded from Cloudflare's raw hex form, SOA labelled. */
    fun pretty(type: Int, data: String): String = when (type) {
        16 -> txt(data)
        257 -> caa(data)
        6 -> soa(data)
        else -> data.removeSuffix(".")
    }

    /** `"v=spf1 " "include:x -all"` becomes `v=spf1 include:x -all`: the quoted pieces are one value on the wire. */
    fun txt(data: String): String {
        if (!data.contains('"')) return data
        val sb = StringBuilder()
        var quoted = false
        var i = 0
        while (i < data.length) {
            val c = data[i]
            if (quoted) {
                if (c == '\\' && i + 1 < data.length) { sb.append(data[i + 1]); i += 2; continue }
                if (c == '"') quoted = false else sb.append(c)
            } else if (c == '"') quoted = true
            i++
        }
        return sb.toString()
    }

    /** Cloudflare returns CAA in the generic form of RFC 3597: `\# <length> <hex bytes>`. */
    fun caa(data: String): String {
        if (!data.startsWith("\\#")) return data
        val tokens = data.split(' ').filter { it.isNotEmpty() }
        if (tokens.size < 3) return data
        val hex = tokens.drop(2).joinToString("")
        if (hex.length < 6 || hex.length % 2 != 0 || hex.length > 2048 || !hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return data
        val bytes = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        val flags = bytes[0].toInt() and 0xFF
        val tagLength = bytes[1].toInt() and 0xFF
        if (tagLength == 0 || 2 + tagLength > bytes.size) return data
        fun text(from: Int, to: Int) = buildString { for (i in from until to) { val c = bytes[i].toInt() and 0xFF; append(if (c in 32..126) c.toChar() else '?') } }
        return "$flags ${text(2, 2 + tagLength)} \"${text(2 + tagLength, bytes.size)}\""
    }

    fun soa(data: String): String {
        val p = data.split(' ').filter { it.isNotEmpty() }
        if (p.size != 7) return data
        return "Primary ${p[0].removeSuffix(".")} · contact ${p[1].removeSuffix(".")} · serial ${p[2]} · refresh ${p[3]} s · retry ${p[4]} s · expire ${p[5]} s · minimum ${p[6]} s"
    }

    fun ttlText(seconds: Long?): String = when {
        seconds == null -> "–"
        seconds < 120 -> "$seconds s"
        seconds < 7200 -> "${seconds / 60} min"
        seconds < 172_800 -> "${seconds / 3600} h"
        else -> "${seconds / 86_400} d"
    }

    /** True when both resolvers returned the same set of values for [type] (order and TTL do not matter). */
    fun agree(a: DnsAnswer, b: DnsAnswer, type: DnsType): Boolean {
        fun values(x: DnsAnswer) = x.records.filter { it.type == type.name }.map { it.data.lowercase() }.toSet()
        return a.status == b.status && values(a) == values(b)
    }
}
