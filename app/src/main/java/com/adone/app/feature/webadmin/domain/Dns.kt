package com.adone.app.feature.webadmin.domain

import com.adone.app.core.util.JsonGuard
import org.json.JSONObject
import java.net.URLEncoder

data class DnsRecord(val name: String, val type: Int, val ttl: Long, val data: String)

/** One DNS-over-HTTPS answer. [status] is the DNS response code (0 = NOERROR, 3 = NXDOMAIN). */
class DnsAnswer(val status: Int, val ad: Boolean, val records: List<DnsRecord>, val comment: String = "") {
    val nxDomain: Boolean get() = status == 3
    val ok: Boolean get() = status == 0
    fun of(type: Int): List<DnsRecord> = records.filter { it.type == type }
}

object Dns {
    const val A = 1; const val NS = 2; const val CNAME = 5; const val SOA = 6; const val MX = 15; const val TXT = 16
    const val AAAA = 28; const val DS = 43; const val DNSKEY = 48; const val CAA = 257

    /** The record types the DNS tool lists, in display order. */
    val LISTED = listOf("A" to A, "AAAA" to AAAA, "CNAME" to CNAME, "MX" to MX, "NS" to NS, "TXT" to TXT, "SOA" to SOA, "CAA" to CAA)

    fun typeName(type: Int): String = LISTED.firstOrNull { it.second == type }?.first ?: when (type) {
        DS -> "DS"; DNSKEY -> "DNSKEY"; 46 -> "RRSIG"; 47 -> "NSEC"; 50 -> "NSEC3"; else -> "TYPE$type"
    }

    const val CLOUDFLARE = "https://cloudflare-dns.com/dns-query"
    const val GOOGLE = "https://dns.google/resolve"

    /** [dnssec] sets the DO bit, so the resolver reports in the AD flag whether it validated the answer. */
    fun queryUrl(endpoint: String, name: String, type: Int, dnssec: Boolean = false): String =
        endpoint + "?name=" + URLEncoder.encode(name.trim().trimEnd('.'), "UTF-8") + "&type=" + type + (if (dnssec) "&do=1" else "")

    /** A host name that is safe to put in a query: letters, digits, "-", "_", "." only, sensible lengths. */
    fun validName(name: String): Boolean {
        val n = name.trim().trimEnd('.')
        return n.isNotEmpty() && n.length <= 253 && !n.contains("..") && !n.startsWith(".") &&
            n.all { it in 'a'..'z' || it in 'A'..'Z' || it.isDigit() || it == '-' || it == '_' || it == '.' || it == '*' } &&
            n.split('.').all { it.length in 1..63 }
    }

    /** Parses the JSON both Cloudflare and Google return. Null when the text is not such an answer. */
    fun parse(json: String): DnsAnswer? = try {
        if (json.length > 1_000_000 || JsonGuard.tooDeep(json, 20)) null else {
            val o = JSONObject(json)
            if (!o.has("Status")) null else {
                val records = ArrayList<DnsRecord>()
                val answers = o.optJSONArray("Answer")
                if (answers != null) for (i in 0 until minOf(answers.length(), 200)) {
                    val a = answers.optJSONObject(i) ?: continue
                    val data = a.optString("data", "")
                    if (data.isEmpty()) continue
                    records.add(DnsRecord(a.optString("name", "").trimEnd('.').lowercase(), a.optInt("type", 0), a.optLong("TTL", 0), data.take(4096)))
                }
                DnsAnswer(o.optInt("Status", -1), o.optBoolean("AD", false), records, o.optString("Comment", "").take(200))
            }
        }
    } catch (e: Exception) {
        null
    } catch (e: StackOverflowError) {
        null
    }

    /**
     * The character-strings of a TXT record. Cloudflare returns them quoted (`"part one" "part two"`), Google
     * returns the joined text without quotes; both are handled. Backslash escapes inside quotes are undone.
     */
    fun txtStrings(data: String): List<String> {
        val t = data.trim()
        if (!t.startsWith("\"")) return listOf(t)
        val out = ArrayList<String>()
        val sb = StringBuilder()
        var inQuote = false
        var i = 0
        while (i < t.length) {
            val c = t[i]
            if (inQuote) {
                if (c == '\\' && i + 1 < t.length) {
                    // \DDD is a decimal byte; anything else is the character itself.
                    if (i + 3 < t.length && t[i + 1].isDigit() && t[i + 2].isDigit() && t[i + 3].isDigit()) {
                        sb.append(t.substring(i + 1, i + 4).toInt().toChar()); i += 4; continue
                    }
                    sb.append(t[i + 1]); i += 2; continue
                }
                if (c == '"') { inQuote = false; out.add(sb.toString()); sb.setLength(0) } else sb.append(c)
            } else if (c == '"') inQuote = true
            i++
        }
        if (inQuote) out.add(sb.toString())
        return out
    }

    fun txt(data: String): String = txtStrings(data).joinToString("")

    /** "10 mail.example.com." gives (10, "mail.example.com"). */
    fun mx(data: String): Pair<Int, String>? {
        val p = data.trim().split(Regex("\\s+"))
        if (p.size < 2) return null
        return (p[0].toIntOrNull() ?: return null) to p[1].trimEnd('.').lowercase()
    }

    fun hostData(data: String): String = data.trim().trimEnd('.').lowercase()

    /** First three bytes of an IPv4 address ("203.0.113"), used to see whether name servers share a network. */
    fun slash24(ip: String): String? = ip.split('.').takeIf { it.size == 4 }?.take(3)?.joinToString(".")
}

/** What the DNS security check found; gathered by the repository, judged here. */
class DnsSecurityFacts(
    val domain: String,
    val caa: List<String>,
    /** Where the CAA records were found (the name itself or a parent), "" when none. */
    val caaAt: String,
    val dnssecValidated: Boolean,
    val dnskeyPresent: Boolean,
    val dsPresent: Boolean,
    val nameServers: List<String>,
    val nameServerIps: Map<String, List<String>>,
    /** Host to its CNAME target, and whether that target resolves (null = could not be checked). */
    val cnames: List<Triple<String, String, Boolean?>>,
    /** True when a made-up label under the domain got an answer. Null = not checked. */
    val wildcard: Boolean?,
)

object DnsSecurity {
    fun evaluate(f: DnsSecurityFacts): List<Finding> {
        val out = ArrayList<Finding>()

        out += if (f.caa.isEmpty()) Finding(
            Level.WARN, "No CAA record", "Any certificate authority may issue a certificate for ${f.domain}.",
            "Add a CAA record naming your CA, e.g.  ${f.domain}. CAA 0 issue \"letsencrypt.org\"",
        ) else Finding(Level.PASS, "CAA record present", "At ${f.caaAt}: " + f.caa.take(6).joinToString("; ") { it.take(120) })

        out += when {
            f.dnssecValidated -> Finding(Level.PASS, "DNSSEC validated", "The resolver set the AD flag: the answer was signed and the signature chain checked out.")
            f.dnskeyPresent && !f.dsPresent -> Finding(Level.WARN, "DNSSEC keys published but not linked from the parent zone", "The zone has DNSKEY records but no DS record at the registry, so resolvers cannot validate it.", "Add the DS record at your registrar.")
            f.dnskeyPresent || f.dsPresent -> Finding(Level.FAIL, "DNSSEC present but the answer was not validated", "DNSKEY/DS records exist, yet the resolver did not set the AD flag. Validation may be failing.", "Check the DS record at the registrar matches the zone's current key.")
            else -> Finding(Level.WARN, "DNSSEC not enabled", "Answers for ${f.domain} are not signed, so they can be forged on the way.", "Enable DNSSEC at your DNS provider and publish the DS record at the registrar.")
        }

        val ns = f.nameServers
        val providers = ns.map { WebUrls.registrableDomain(it) }.distinct()
        val networks = f.nameServerIps.values.flatten().mapNotNull { Dns.slash24(it) }.distinct()
        out += when {
            ns.isEmpty() -> Finding(Level.INFO, "Name servers could not be read")
            ns.size < 2 -> Finding(Level.FAIL, "Only one name server", ns.joinToString(), "Use at least two name servers on different networks.")
            else -> Finding(Level.PASS, "${ns.size} name servers", ns.take(8).joinToString())
        }
        if (ns.size >= 2) {
            out += when {
                networks.size == 1 -> Finding(Level.WARN, "All name servers are on one network", "Every address is in ${networks[0]}.0/24; one outage takes all of them down.", "Spread the name servers over different networks or add a second DNS provider.")
                providers.size == 1 -> Finding(Level.INFO, "All name servers belong to one provider", "${providers[0]}, on ${networks.size} networks. Normal for a managed DNS service; a second provider adds resilience.")
                else -> Finding(Level.PASS, "Name servers are spread out", "${providers.size} providers, ${networks.size} networks")
            }
        }

        f.cnames.forEach { (host, target, resolves) ->
            out += when (resolves) {
                false -> Finding(Level.FAIL, "Dangling CNAME: $host", "$host points to $target, which does not exist. Whoever registers that name can serve content as $host.", "Remove the CNAME or point it at a host you control.")
                true -> Finding(Level.PASS, "CNAME target resolves", "$host → $target")
                null -> Finding(Level.INFO, "CNAME target could not be checked", "$host → $target")
            }
        }

        when (f.wildcard) {
            true -> out += Finding(Level.WARN, "Wildcard record present", "A made-up name under ${f.domain} got an answer, so every possible subdomain resolves.", "Keep the wildcard only if it is needed; it hides typing mistakes and widens what an attacker can use.")
            false -> out += Finding(Level.PASS, "No wildcard record", "A made-up name under ${f.domain} does not resolve.")
            null -> Unit
        }
        out += Finding(Level.INFO, "Zone transfer (AXFR) is not tested", "That needs a direct query to your name servers; check it on the DNS server itself.")
        return out
    }
}
