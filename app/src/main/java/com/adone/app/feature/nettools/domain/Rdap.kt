package com.adone.app.feature.nettools.domain

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** What a registry says about a domain or an IP block. Every field may be empty: registries differ a lot. */
data class RdapInfo(
    val isDomain: Boolean,
    val title: String,
    val handle: String,
    val registrar: String,
    val registrarId: String,
    val created: String,
    val updated: String,
    val expires: String,
    /** Whole days from the lookup until expiry; negative when already expired; null when unknown. */
    val daysToExpiry: Long?,
    val status: List<String>,
    val nameServers: List<String>,
    val dnssec: String,
    /** Further label/value rows (IP block range, country, organisation, abuse contact...). */
    val extra: List<Pair<String, String>>,
)

/** RDAP, the JSON successor of WHOIS (RFC 9083). rdap.org redirects to the registry responsible for the name. */
object Rdap {
    const val HOST = "rdap.org"

    fun domainUrl(domain: String): String? = domain.takeIf { HostRules.isDomain(it) }?.let { "https://$HOST/domain/$it" }

    fun ipUrl(ip: String): String? = when {
        HostRules.isIpv4(ip) -> "https://$HOST/ip/$ip"
        HostRules.isIpv6(ip) -> "https://$HOST/ip/" + Ip6.format(Ip6.parse(ip)!!)
        else -> null
    }

    /** "www.shop.example.co.uk" -> "shop.example.co.uk": the next thing to try when a registry does not know the name. */
    fun parentDomain(domain: String): String? = domain.substringAfter('.', "").takeIf { it.contains('.') && HostRules.isDomain(it) }

    fun parse(json: String, todayEpochDay: Long): NetParsed<RdapInfo> {
        val root = NetJson.obj(json) ?: return NetParsed.Failed("The registry's answer could not be read.")
        if (root.has("errorCode")) {
            val code = root.optInt("errorCode", 0)
            val title = root.str("title", 120)
            return NetParsed.Failed(
                when (code) {
                    404 -> "The registry has no record of this. Check the spelling, or use the registered domain (example.com, not www.example.com)."
                    429 -> "The registry is limiting requests right now. Wait a minute and try again."
                    else -> title.ifBlank { "The registry reported error $code." }
                }
            )
        }
        val objectClass = root.str("objectClassName", 40)
        val isDomain = objectClass == "domain" || root.has("ldhName")
        val isIp = objectClass == "ip network" || root.has("startAddress")
        if (!isDomain && !isIp) return NetParsed.Failed("The registry answered, but not with a domain or IP record.")

        val events = root.arr("events")?.objects(40) ?: emptyList()
        fun event(vararg actions: String): String =
            events.firstOrNull { it.str("eventAction", 40).lowercase() in actions }?.str("eventDate", 40)?.let { date(it) } ?: ""
        val expires = event("expiration")
        val entities = root.arr("entities")?.objects(30) ?: emptyList()
        fun entity(role: String): JSONObject? = entities.firstOrNull { e -> e.arr("roles")?.strings(10, 30)?.any { it.equals(role, ignoreCase = true) } == true }

        val registrar = entity("registrar")
        val extra = ArrayList<Pair<String, String>>()
        fun row(label: String, value: String) { if (value.isNotBlank()) extra.add(label to value.take(200)) }
        if (isIp) {
            val start = root.str("startAddress", 60)
            val end = root.str("endAddress", 60)
            if (start.isNotEmpty()) row("Range", if (end.isNotEmpty()) "$start – $end" else start)
            row("CIDR", root.arr("cidr0_cidrs")?.objects(8)?.mapNotNull { c ->
                val p = c.str("v4prefix", 60).ifEmpty { c.str("v6prefix", 60) }
                if (p.isEmpty() || !c.has("length")) null else p + "/" + c.optInt("length", 0)
            }?.joinToString(", ") ?: "")
            row("Network name", root.str("name", 120))
            row("Type", root.str("type", 80))
            row("Country", root.str("country", 20))
            row("Parent block", root.str("parentHandle", 80))
            row("Organisation", (entity("registrant") ?: entity("administrative"))?.let { vcardName(it) } ?: "")
            row("Abuse contact", entity("abuse")?.let { vcardField(it, "email").ifEmpty { vcardName(it) } } ?: "")
        } else {
            row("Registrant", entity("registrant")?.let { vcardName(it) } ?: "")
            row("Reseller", entity("reseller")?.let { vcardName(it) } ?: "")
            row("Registrar abuse contact", registrar?.arr("entities")?.objects(10)
                ?.firstOrNull { e -> e.arr("roles")?.strings(10, 30)?.any { it.equals("abuse", ignoreCase = true) } == true }
                ?.let { vcardField(it, "email") } ?: "")
        }
        row("WHOIS server", root.str("port43", 120))

        return NetParsed.Ok(
            RdapInfo(
                isDomain = isDomain,
                title = (if (isDomain) root.str("unicodeName", 260).ifEmpty { root.str("ldhName", 260) } else root.str("handle", 120)).lowercase(),
                handle = root.str("handle", 120),
                registrar = registrar?.let { vcardName(it) } ?: "",
                registrarId = registrar?.arr("publicIds")?.objects(5)?.firstOrNull()?.str("identifier", 40) ?: "",
                created = event("registration"),
                updated = event("last changed"),
                expires = expires,
                daysToExpiry = daysUntil(expires, todayEpochDay),
                status = root.arr("status")?.strings(30, 80) ?: emptyList(),
                nameServers = root.arr("nameservers")?.objects(30)?.map { it.str("ldhName", 260).lowercase().removeSuffix(".") }?.filter { it.isNotEmpty() } ?: emptyList(),
                dnssec = root.optJSONObject("secureDNS")?.let { s -> if (!s.has("delegationSigned")) "" else if (s.optBoolean("delegationSigned", false)) "Signed" else "Not signed" } ?: "",
                extra = extra,
            )
        )
    }

    /** The date part of an RDAP timestamp ("1997-09-15T04:00:00Z" -> "1997-09-15"); "" when it is not one. */
    fun date(value: String): String {
        val d = value.take(10)
        return if (d.length == 10 && d[4] == '-' && d[7] == '-' && d.filterIndexed { i, _ -> i != 4 && i != 7 }.all { it in '0'..'9' }) d else ""
    }

    fun daysUntil(date: String, todayEpochDay: Long): Long? {
        if (date.isEmpty()) return null
        return try { ChronoUnit.DAYS.between(LocalDate.ofEpochDay(todayEpochDay), LocalDate.parse(date)) } catch (e: Exception) { null }
    }

    fun expiryText(days: Long?): String = when {
        days == null -> ""
        days < 0 -> "expired ${-days} days ago"
        days == 0L -> "expires today"
        days < 60 -> "expires in $days days"
        days < 730 -> "expires in ${days / 30} months"
        else -> "expires in ${days / 365} years"
    }

    /** Display name from an entity's jCard: the "fn" property, else "org", else the handle. */
    private fun vcardName(entity: JSONObject): String =
        vcardField(entity, "fn").ifEmpty { vcardField(entity, "org") }.ifEmpty { entity.str("handle", 80) }

    /** jCard is `["vcard", [[name, params, type, value], ...]]`. */
    private fun vcardField(entity: JSONObject, name: String): String {
        val card = entity.arr("vcardArray") ?: return ""
        val props = card.optJSONArray(1) ?: return ""
        for (i in 0 until minOf(props.length(), 60)) {
            val prop: JSONArray = props.optJSONArray(i) ?: continue
            if (prop.length() < 4 || prop.optString(0, "") != name) continue
            val value = prop.opt(3)
            if (value is String && value.isNotBlank()) return value.trim().take(200)
        }
        return ""
    }

    /** Statuses come as EPP phrases ("client transfer prohibited"); a few words on the ones that matter. */
    fun statusHint(status: String): String = when (status.lowercase()) {
        "active", "ok" -> "normal"
        "client transfer prohibited", "server transfer prohibited" -> "locked against transfer (good)"
        "client hold", "server hold" -> "on hold: the domain does not resolve"
        "redemption period" -> "expired, can still be restored for a fee"
        "pending delete" -> "about to be deleted"
        "auto renew period" -> "renewed automatically, in the grace period"
        "client delete prohibited", "server delete prohibited" -> "protected against deletion"
        "client update prohibited", "server update prohibited" -> "protected against changes"
        else -> ""
    }
}

/** Cloudflare's /cdn-cgi/trace: plain `key=value` lines describing the connection as their edge saw it. */
data class TraceInfo(val ip: String, val colo: String, val country: String, val tls: String, val http: String, val warp: String)

/** ipinfo.io/json without a key. Any field may be empty. */
data class IpDetails(val ip: String, val hostname: String, val city: String, val region: String, val country: String, val asn: String, val isp: String, val timezone: String)

object IpParse {
    fun trace(text: String): TraceInfo? {
        if (text.length > 8192) return null
        val map = HashMap<String, String>()
        for (line in text.lineSequence().take(60)) {
            val eq = line.indexOf('=')
            if (eq <= 0 || eq > 20) continue
            map[line.substring(0, eq).trim()] = line.substring(eq + 1).trim().take(80)
        }
        val ip = map["ip"] ?: return null
        if (!HostRules.isIpv4(ip) && !HostRules.isIpv6(ip)) return null
        fun safe(key: String) = (map[key] ?: "").filter { it in ' '..'~' }
        return TraceInfo(ip, safe("colo"), safe("loc"), safe("tls"), safe("http"), safe("warp"))
    }

    fun ipinfo(json: String): IpDetails? {
        val root = NetJson.obj(json) ?: return null
        val ip = root.str("ip", 60)
        if (!HostRules.isIpv4(ip) && !HostRules.isIpv6(ip)) return null
        val (asn, isp) = splitOrg(root.str("org", 160))
        return IpDetails(ip, root.str("hostname", 200), root.str("city", 80), root.str("region", 80), root.str("country", 20), asn, isp, root.str("timezone", 60))
    }

    /** "AS13335 Cloudflare, Inc." -> ("AS13335", "Cloudflare, Inc."). */
    fun splitOrg(org: String): Pair<String, String> {
        val t = org.trim()
        val first = t.substringBefore(' ')
        return if (first.length in 3..12 && first.startsWith("AS") && first.drop(2).all { it in '0'..'9' }) first to t.substringAfter(' ', "").trim() else "" to t
    }
}
