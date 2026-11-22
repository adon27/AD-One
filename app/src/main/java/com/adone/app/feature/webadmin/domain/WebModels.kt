package com.adone.app.feature.webadmin.domain

/** Outcome of one rule. INFO is a fact that needs no action. */
enum class Level { PASS, WARN, FAIL, INFO }

/** How much a finding of the passive assessment matters. */
enum class Severity(val label: String) { INFO("Info"), LOW("Low"), MEDIUM("Medium"), HIGH("High") }

/**
 * One result line of any audit. [detail] is the evidence (what was observed), [fix] is one line saying what to
 * change. [severity] is only set by the passive assessment.
 */
data class Finding(
    val level: Level,
    val title: String,
    val detail: String = "",
    val fix: String = "",
    val severity: Severity? = null,
)

/** What a site's background check looks at. */
data class Watch(
    val uptime: Boolean = true,
    val responseTime: Boolean = true,
    val ssl: Boolean = true,
    val domain: Boolean = true,
    val content: Boolean = false,
    val headers: Boolean = true,
)

data class Site(
    val id: String,
    val name: String,
    val url: String,
    val intervalMin: Int = 60,
    val watch: Watch = Watch(),
    /** A response slower than this (milliseconds) counts as slow. */
    val slowMs: Int = 3000,
    /** Exact status the site must answer with; 0 accepts any 2xx or 3xx. */
    val expectedStatus: Int = 200,
    /** When not blank, this text must appear in the page (case-insensitive). */
    val keyword: String = "",
    val alerts: Boolean = true,
    /** Baseline for the port audit: ports the owner expects to be open. Empty = no baseline. */
    val expectedPorts: List<Int> = emptyList(),
    /** Change detection only looks at the text between these markers when they are set. */
    val changeStart: String = "",
    val changeStop: String = "",
    /** Extra DKIM selectors, comma separated. */
    val dkimSelectors: String = "",
    val createdAt: Long = 0,
) {
    companion object {
        /** WorkManager cannot run periodic work more often than every 15 minutes, so that is the shortest choice. */
        val INTERVALS = listOf(15, 30, 60, 360, 1440)
        fun intervalLabel(min: Int): String = when (min) {
            15 -> "15 min"; 30 -> "30 min"; 60 -> "1 hour"; 360 -> "6 hours"; 1440 -> "24 hours"; else -> "$min min"
        }
        const val HISTORY_LIMIT = 500
        const val INCIDENT_LIMIT = 100
    }
}

/** One check kept in a site's history. [status] is 0 when no HTTP answer arrived. */
data class CheckRecord(val at: Long, val status: Int, val ms: Long, val ok: Boolean, val reason: String = "")

/** [recoveredAt] is 0 while the site is still down. */
data class Incident(val downSince: Long, val recoveredAt: Long = 0, val reason: String = "")

enum class SiteStatus { UP, SLOW, DOWN, UNKNOWN }

/** Everything remembered about a site between checks. Stored next to its history. */
data class SiteState(
    val lastCheckAt: Long = 0,
    val consecutiveFailures: Int = 0,
    val down: Boolean = false,
    /** Time of the first failure of the current run of failures (becomes the incident's "down since"). */
    val firstFailureAt: Long = 0,
    val consecutiveSlow: Int = 0,
    val slow: Boolean = false,
    val sslCheckedAt: Long = 0,
    val sslNotAfter: Long = 0,
    val sslFingerprint: String = "",
    val sslIssuer: String = "",
    /** Smallest expiry threshold (days) already announced; -1 = none. */
    val sslNotified: Int = -1,
    val domainCheckedAt: Long = 0,
    val domainExpiry: Long = 0,
    val domainRegistrar: String = "",
    val domainNotified: Int = -1,
    val contentHash: String = "",
    /** Security headers seen on the last successful check (lower case names). */
    val headers: List<String> = emptyList(),
    val headersKnown: Boolean = false,
    /** Where the site's URL ended after redirects on the last successful check. */
    val finalUrl: String = "",
    val mailCheckedAt: Long = 0,
    val spf: String = "",
    val dmarc: String = "",
    val mailKnown: Boolean = false,
    val lastTimings: String = "",
    val lastChain: List<String> = emptyList(),
)

data class SiteData(
    val state: SiteState = SiteState(),
    val history: List<CheckRecord> = emptyList(),
    val incidents: List<Incident> = emptyList(),
)

object AlertKind {
    const val DOWN = "down"; const val RECOVERED = "recovered"; const val SLOW = "slow"
    const val SSL_EXPIRY = "ssl_expiry"; const val SSL_CHANGED = "ssl_changed"
    const val DOMAIN_EXPIRY = "domain_expiry"; const val CONTENT = "content"
    const val HEADER_REMOVED = "header_removed"; const val REDIRECT = "redirect"; const val MAIL_RECORD = "mail_record"

    fun label(kind: String): String = when (kind) {
        DOWN -> "Site down"; RECOVERED -> "Recovered"; SLOW -> "Slow response"
        SSL_EXPIRY -> "Certificate expiring"; SSL_CHANGED -> "Certificate changed"
        DOMAIN_EXPIRY -> "Domain expiring"; CONTENT -> "Content changed"
        HEADER_REMOVED -> "Security header removed"; REDIRECT -> "New redirect target"
        MAIL_RECORD -> "SPF / DMARC changed"; else -> "Notice"
    }

    /** Events that mean something is wrong now (used for colour and notification priority). */
    fun isProblem(kind: String): Boolean = kind != RECOVERED && kind != SSL_CHANGED && kind != CONTENT
}

/** One entry of the security alerts feed. */
data class AlertEvent(
    val id: String,
    val siteId: String,
    val siteName: String,
    val kind: String,
    val title: String,
    val detail: String,
    val at: Long,
    val read: Boolean = false,
)

data class WebSettings(
    /** Optional Google PageSpeed Insights API key. Stored only in this feature's settings file. */
    val psiKey: String = "",
    /** Hosts the owner ticked "I own or am authorised to test this host" for (lower case). */
    val authorisedHosts: Set<String> = emptySet(),
)

/** A stored version of a page's text for change detection. */
data class PageVersion(val at: Long, val hash: String, val text: String)

/**
 * The tools of the hub. [key] is used in routes and test tags. [admin] / [security] say which tab lists it
 * (the certificate tool is on both). [authorised] tools refuse to run until the owner has ticked
 * "I own or am authorised to test this host" for the host.
 */
enum class WebTool(val key: String, val title: String, val tagline: String, val admin: Boolean, val security: Boolean, val authorised: Boolean = false) {
    HTTP("http", "Uptime & response time", "Status, redirect chain, timing of each phase", true, false),
    TLS("tls", "SSL / TLS certificate", "Chain, expiry, protocol versions, summary grade", true, true),
    DOMAIN("domain", "Domain registration", "Registrar, expiry and status from RDAP", true, false),
    DNS("dns", "DNS records", "A, AAAA, CNAME, MX, NS, TXT, SOA, CAA", true, false),
    LINKS("links", "Broken links", "Checks the links of a page and its same-site pages", true, false),
    SEO("seo", "SEO audit", "Title, description, headings, robots, sitemap and more", true, false),
    VITALS("vitals", "Core Web Vitals", "LCP, INP, CLS from Google PageSpeed Insights", true, false),
    CHANGE("change", "Change detection", "Compares the page text with the stored version", true, false),
    SHOTS("shots", "Screenshot comparison", "Capture phone and desktop views, compare with before", true, false),
    DNSSEC("dnssec", "DNS security", "CAA, DNSSEC, name servers, dangling CNAMEs", false, true),
    MAIL("mail", "SPF, DKIM, DMARC", "Mail authentication, MTA-STS, TLS-RPT, BIMI", false, true),
    HEADERS("headers", "Security headers", "HSTS, CSP, cookies, version disclosure", false, true),
    PORTS("ports", "Port audit", "TCP check of 23 common service ports", false, true, true),
    PASSIVE("passive", "Passive assessment", "Configuration review from safe requests", false, true, true);

    companion object { fun of(key: String?): WebTool? = entries.firstOrNull { it.key == key } }
}

/** What the user asked a tool to do. */
data class ToolRequest(
    val input: String,
    val siteId: String? = null,
    val dkimSelectors: String = "",
    val strategy: String = "mobile",
    val changeStart: String = "",
    val changeStop: String = "",
    val expectedPorts: List<Int> = emptyList(),
)

// ── Generic report shown by most tools ───────────────────────────────────────────────────────────────────────

sealed interface ReportRow
data class Kv(val label: String, val value: String, val level: Level? = null) : ReportRow
data class Check(val finding: Finding) : ReportRow
data class Note(val text: String, val level: Level? = null) : ReportRow
/** A line of fixed-width text, for example one line of a diff. */
data class Mono(val text: String, val level: Level? = null) : ReportRow

data class ReportSection(val title: String, val rows: List<ReportRow>)

data class Report(
    val headline: String = "",
    val headlineLevel: Level? = null,
    val sections: List<ReportSection> = emptyList(),
    /** Big letter or number shown in a ring at the top (TLS grade, performance score). */
    val badge: String = "",
    /** 0..1 fill of the ring; negative hides the ring. */
    val badgeFraction: Float = -1f,
) {
    /** The report as plain text, for "Copy report". */
    fun plainText(): String {
        val sb = StringBuilder()
        if (headline.isNotEmpty()) sb.append(headline).append("\n")
        for (s in sections) {
            sb.append("\n== ").append(s.title).append(" ==\n")
            for (r in s.rows) when (r) {
                is Kv -> sb.append(r.label).append(": ").append(r.value.replace("\n", " | ")).append("\n")
                is Check -> {
                    val f = r.finding
                    sb.append("[").append(f.severity?.label ?: f.level.name).append("] ").append(f.title).append("\n")
                    if (f.detail.isNotEmpty()) sb.append("    ").append(f.detail.replace("\n", " | ")).append("\n")
                    if (f.fix.isNotEmpty()) sb.append("    Fix: ").append(f.fix).append("\n")
                }
                is Note -> sb.append(r.text).append("\n")
                is Mono -> sb.append(r.text).append("\n")
            }
        }
        return sb.toString().trim()
    }

    fun counts(): Triple<Int, Int, Int> {
        var pass = 0; var warn = 0; var fail = 0
        sections.forEach { s -> s.rows.forEach { r -> if (r is Check) when (r.finding.level) { Level.PASS -> pass++; Level.WARN -> warn++; Level.FAIL -> fail++; Level.INFO -> Unit } } }
        return Triple(pass, warn, fail)
    }
}
