package com.adone.app.feature.ittools.domain

enum class DnsType(val code: Int, val hint: String) {
    A(1, "IPv4 address"), AAAA(28, "IPv6 address"), MX(15, "Mail servers"), TXT(16, "Text records (SPF, DKIM, verification)"),
    NS(2, "Name servers"), CNAME(5, "Alias"), SOA(6, "Zone authority"), PTR(12, "Reverse lookup of an IP address");

    companion object { fun ofCode(code: Int): String = entries.firstOrNull { it.code == code }?.name ?: "TYPE$code" }
}

data class DnsRecord(val name: String, val type: Int, val ttl: Long, val data: String)

/** One resolver's reply. [status] is the DNS response code (0 = NOERROR, 3 = NXDOMAIN). */
data class DnsAnswer(val status: Int, val answers: List<DnsRecord>, val authority: List<DnsRecord>, val authenticated: Boolean)

/** The DNS-over-HTTPS services that are asked. Fixed: the tool never contacts a host typed by the user. */
enum class DohResolver(val label: String, val url: String) {
    CLOUDFLARE("Cloudflare (1.1.1.1)", "https://cloudflare-dns.com/dns-query"),
    GOOGLE("Google (8.8.8.8)", "https://dns.google/resolve"),
}

object DnsDomain {
    private val LABEL = Regex("^[A-Za-z0-9_]([A-Za-z0-9_-]{0,61}[A-Za-z0-9_])?$")

    /**
     * The name to ask for: a host name is checked and lower-cased (international names become punycode);
     * for PTR an IP address is turned into its in-addr.arpa / ip6.arpa name. Null when the input is neither.
     */
    fun queryName(input: String, type: DnsType): String? {
        var s = input.trim().lowercase()
        if (s.isEmpty() || s.length > 260) return null
        // People paste URLs: keep the host part only.
        s = s.substringAfter("://").substringBefore('/').substringBefore('?')
        if (type == DnsType.PTR) {
            IpTools.parseDotted(s)?.let { return IpTools.reverseV4(it) }
            IpTools.parseV6(s)?.let { return IpTools.reverseV6(it) }
        }
        if (s.count { it == ':' } == 1) s = s.substringBefore(':') // host:port
        s = s.trimEnd('.')
        val ascii = try { java.net.IDN.toASCII(s, java.net.IDN.ALLOW_UNASSIGNED) } catch (e: IllegalArgumentException) { return null }
        if (ascii.isEmpty() || ascii.length > 253) return null
        val labels = ascii.split('.')
        if (labels.any { !LABEL.matches(it) }) return null
        return ascii
    }

    fun queryUrl(resolver: DohResolver, name: String, type: DnsType): String = resolver.url + "?name=" + Codecs.urlEncode(name) + "&type=" + type.name

    fun statusName(status: Int): String = when (status) {
        0 -> "NOERROR"; 1 -> "FORMERR (the resolver could not read the question)"; 2 -> "SERVFAIL (the resolver could not get an answer; often broken DNSSEC or dead name servers)"
        3 -> "NXDOMAIN (this name does not exist)"; 4 -> "NOTIMP"; 5 -> "REFUSED"
        else -> "RCODE $status"
    }

    private fun records(node: JNode?): List<DnsRecord> = ((node as? JNode.Arr)?.items ?: emptyList()).take(200).mapNotNull { item ->
        val o = item as? JNode.Obj ?: return@mapNotNull null
        val data = (o.get("data") as? JNode.Str)?.value ?: return@mapNotNull null
        DnsRecord(
            ((o.get("name") as? JNode.Str)?.value ?: "").take(260),
            (o.get("type") as? JNode.Num)?.text?.toIntOrNull() ?: 0,
            (o.get("TTL") as? JNode.Num)?.text?.toLongOrNull() ?: 0,
            data.take(2000),
        )
    }

    /** Reads the JSON both Cloudflare and Google return. Null when the reply is not that format. */
    fun parse(json: String): DnsAnswer? {
        val root = try { JsonTool.parse(json) as? JNode.Obj } catch (e: JsonError) { null } ?: return null
        val status = (root.get("Status") as? JNode.Num)?.text?.toIntOrNull() ?: return null
        return DnsAnswer(status, records(root.get("Answer")), records(root.get("Authority")), (root.get("AD") as? JNode.Bool)?.value == true)
    }

    /** One record value in a form that compares equal across resolvers: lower case, no trailing dot, TXT without its quotes. */
    fun canonical(data: String, type: Int): String {
        var d = data.trim()
        if (type == DnsType.TXT.code) return d.removeSurrounding("\"").replace("\" \"", "")
        d = d.lowercase()
        if (type == DnsType.AAAA.code) IpTools.parseV6(d)?.let { return IpTools.compressV6(it) }
        return d.split(' ').joinToString(" ") { it.trimEnd('.') }
    }

    /** The values of [type] in an answer, canonical and sorted (CNAMEs followed on the way are left out). */
    fun values(answer: DnsAnswer, type: DnsType): List<String> = answer.answers.filter { it.type == type.code }.map { canonical(it.data, it.type) }.distinct().sorted()

    sealed class Verdict {
        object Same : Verdict()
        /** Resolvers that answered disagree; [detail] names what each one has and the others lack. */
        class Different(val detail: List<String>) : Verdict()
        /** Fewer than two resolvers answered, so there is nothing to compare. */
        object NotEnough : Verdict()
    }

    /** [results] maps a resolver's label to its sorted values, or to null when it did not answer. */
    fun compare(results: Map<String, List<String>?>): Verdict {
        val answered = results.filterValues { it != null }.mapValues { it.value!!.toSet() }
        if (answered.size < 2) return Verdict.NotEnough
        if (answered.values.distinct().size == 1) return Verdict.Same
        val common = answered.values.reduce { a, b -> a intersect b }
        return Verdict.Different(answered.map { (label, set) ->
            val only = set - common
            if (set.isEmpty()) "$label: no records" else if (only.isEmpty()) "$label: only the shared records" else "$label also has: " + only.sorted().joinToString(", ").take(300)
        })
    }
}
