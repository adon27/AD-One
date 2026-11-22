package com.adone.app.feature.webadmin.data

import com.adone.app.feature.webadmin.domain.ChangeDetect
import com.adone.app.feature.webadmin.domain.CertRules
import com.adone.app.feature.webadmin.domain.Check
import com.adone.app.feature.webadmin.domain.Dkim
import com.adone.app.feature.webadmin.domain.Dmarc
import com.adone.app.feature.webadmin.domain.Dns
import com.adone.app.feature.webadmin.domain.DnsAnswer
import com.adone.app.feature.webadmin.domain.DnsSecurity
import com.adone.app.feature.webadmin.domain.DnsSecurityFacts
import com.adone.app.feature.webadmin.domain.Expiry
import com.adone.app.feature.webadmin.domain.Finding
import com.adone.app.feature.webadmin.domain.Html
import com.adone.app.feature.webadmin.domain.HttpParse
import com.adone.app.feature.webadmin.domain.Kv
import com.adone.app.feature.webadmin.domain.Level
import com.adone.app.feature.webadmin.domain.LinkKind
import com.adone.app.feature.webadmin.domain.MailExtras
import com.adone.app.feature.webadmin.domain.Mono
import com.adone.app.feature.webadmin.domain.MtaSts
import com.adone.app.feature.webadmin.domain.Note
import com.adone.app.feature.webadmin.domain.PageVersion
import com.adone.app.feature.webadmin.domain.Passive
import com.adone.app.feature.webadmin.domain.Ports
import com.adone.app.feature.webadmin.domain.ProbeAnswer
import com.adone.app.feature.webadmin.domain.Psi
import com.adone.app.feature.webadmin.domain.PsiParsed
import com.adone.app.feature.webadmin.domain.Rdap
import com.adone.app.feature.webadmin.domain.Report
import com.adone.app.feature.webadmin.domain.ReportRow
import com.adone.app.feature.webadmin.domain.ReportSection
import com.adone.app.feature.webadmin.domain.Robots
import com.adone.app.feature.webadmin.domain.SecurityHeaders
import com.adone.app.feature.webadmin.domain.Seo
import com.adone.app.feature.webadmin.domain.Severity
import com.adone.app.feature.webadmin.domain.Spf
import com.adone.app.feature.webadmin.domain.TlsFacts
import com.adone.app.feature.webadmin.domain.ToolRequest
import com.adone.app.feature.webadmin.domain.UrlParts
import com.adone.app.feature.webadmin.domain.WebTime
import com.adone.app.feature.webadmin.domain.WebTool
import com.adone.app.feature.webadmin.domain.WebUrls
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/** A tool could not run; [message] is fit to show. */
class ToolError(message: String) : Exception(message)

/** Result of the change tool that the repository needs besides the report. */
class ChangeOutcome(val report: Report, val hash: String)

/**
 * The tools behind the hub. Each one makes ordinary requests (GET / HEAD, DNS-over-HTTPS, a TLS handshake,
 * a TCP connect) and turns what came back into a [Report] using the pure rules of the domain package.
 */
class WebTools(private val store: WebStore) {

    companion object {
        const val AUTHORISE_FIRST = "Tick \"I own or am authorised to test this host\" first. This tool is only for hosts you are responsible for."
        const val MAX_LINKS = 200
        const val LINK_PARALLEL = 6
        const val LINK_SPACING_MS = 150L
        private const val NOT_AN_ADDRESS = "Enter a web address such as example.com"
        // Groups of the link report.
        private const val BROKEN = 0
        private const val REDIRECTED = 1
        private const val OK = 2
        private const val SKIPPED = 3
    }

    private fun rows(findings: List<Finding>): List<ReportRow> = findings.map { Check(it) }

    private fun urlOf(req: ToolRequest): String = WebUrls.normalise(req.input) ?: throw ToolError(NOT_AN_ADDRESS)

    private fun partsOf(req: ToolRequest): UrlParts = WebUrls.parse(urlOf(req)) ?: throw ToolError(NOT_AN_ADDRESS)

    private suspend fun page(url: String, options: HttpOptions = HttpOptions()): HttpResult.Ok = when (val r = WebHttp.fetch(url, options)) {
        is HttpResult.Ok -> r
        is HttpResult.Failed -> throw ToolError("${r.url} could not be loaded. ${r.message}")
    }

    private fun summary(findings: List<Finding>): Pair<String, Level> {
        val pass = findings.count { it.level == Level.PASS }; val warn = findings.count { it.level == Level.WARN }; val fail = findings.count { it.level == Level.FAIL }
        return "$pass passed · $warn warning${if (warn == 1) "" else "s"} · $fail failed" to (if (fail > 0) Level.FAIL else if (warn > 0) Level.WARN else Level.PASS)
    }

    suspend fun isAuthorised(host: String): Boolean = store.settings().authorisedHosts.contains(host.lowercase())

    /** Runs [tool]. [progress] receives short status lines. Throws [ToolError] when it cannot run. */
    suspend fun run(tool: WebTool, req: ToolRequest, progress: (String) -> Unit): Report = when (tool) {
        WebTool.HTTP -> http(req)
        WebTool.TLS -> tls(req, progress)
        WebTool.DOMAIN -> domain(req)
        WebTool.DNS -> dnsRecords(req, progress)
        WebTool.LINKS -> links(req, progress)
        WebTool.SEO -> seo(req, progress)
        WebTool.VITALS -> vitals(req, progress)
        WebTool.CHANGE -> change(req).report
        WebTool.DNSSEC -> dnsSecurity(req, progress)
        WebTool.MAIL -> mail(req, progress)
        WebTool.HEADERS -> headers(req)
        WebTool.PORTS -> ports(req, progress)
        WebTool.PASSIVE -> passive(req, progress)
        WebTool.SHOTS -> throw ToolError("Screenshots are captured on their own screen.")
    }

    // ── Uptime, status, timing ───────────────────────────────────────────────────────────────────────────────

    private fun chainRows(chain: List<Hop>): List<ReportRow> =
        if (chain.isEmpty()) listOf(Note("No redirects: the address answered directly."))
        else chain.mapIndexed { i, h -> Kv("${i + 1}. HTTP ${h.status}", "${h.url}\n→ ${h.location}  (${h.ms} ms)") }

    suspend fun http(req: ToolRequest): Report {
        val url = urlOf(req)
        return when (val r = WebHttp.fetch(url)) {
            is HttpResult.Failed -> Report(
                headline = r.message, headlineLevel = Level.FAIL,
                sections = listOf(
                    ReportSection("Result", listOf(Kv("Address", r.url), Kv("Failed after", "${r.totalMs} ms", Level.FAIL))),
                    ReportSection("Redirect chain", chainRows(r.chain)),
                ),
            )
            is HttpResult.Ok -> {
                val x = r.response
                val t = x.timings
                val good = x.status in 200..399
                Report(
                    headline = "HTTP ${x.status} ${x.reason}".trim() + " in ${r.totalMs} ms", headlineLevel = if (good) Level.PASS else Level.FAIL,
                    sections = listOf(
                        ReportSection("Result", listOfNotNull(
                            Kv("Status", "${x.status} ${x.reason}".trim(), if (good) Level.PASS else Level.FAIL),
                            Kv("Final address", x.url),
                            Kv("Server address", x.ip.ifEmpty { "—" }),
                            if (x.tlsProtocol.isNotEmpty()) Kv("Encryption", "${x.tlsProtocol}, ${x.tlsCipher}") else Kv("Encryption", "None (plain HTTP)", Level.WARN),
                            Kv("Content type", x.contentType.ifEmpty { "—" }),
                            Kv("Body", "${x.body.size / 1024} KB" + (if (x.wireBytes != x.body.size.toLong()) " (sent as ${x.wireBytes / 1024} KB)" else "") + (if (x.truncated) ", stopped at the 2 MB limit" else "")),
                        )),
                        ReportSection("Timing of the final request", listOfNotNull(
                            Kv("DNS lookup", "${t.dnsMs} ms"),
                            Kv("TCP connect", "${t.connectMs} ms"),
                            if (t.tlsMs >= 0) Kv("TLS handshake", "${t.tlsMs} ms") else null,
                            Kv("Wait for first byte", "${t.firstByteMs} ms"),
                            Kv("Total", "${t.totalMs} ms"),
                            if (r.chain.isNotEmpty()) Kv("Whole chain with redirects", "${r.totalMs} ms") else null,
                            Note("Measured on this phone over its current connection. DNS can read 0 ms when the phone already knew the address."),
                        )),
                        ReportSection("Redirect chain", chainRows(r.chain)),
                    ),
                )
            }
        }
    }

    // ── TLS ──────────────────────────────────────────────────────────────────────────────────────────────────

    private fun name(subject: String): String = CertRules.commonName(subject) ?: subject.take(60)

    fun tlsReport(f: TlsFacts): Report {
        val leaf = f.chain.first()
        val grade = CertRules.grade(f)
        val findings = CertRules.evaluate(f)
        val days = Expiry.daysLeft(leaf.notAfter, f.now)
        return Report(
            headline = "Grade ${grade.letter}: ${grade.reasons.firstOrNull().orEmpty()}",
            headlineLevel = when (grade.letter) { "A+", "A" -> Level.PASS; "B", "C" -> Level.WARN; else -> Level.FAIL },
            badge = grade.letter, badgeFraction = CertRules.gradeFraction(grade.letter),
            sections = listOf(
                ReportSection("Summary", grade.reasons.map { Note(it.replaceFirstChar { c -> c.uppercase() }) }),
                ReportSection("Certificate", listOf(
                    Kv("Issued to", name(leaf.subject)),
                    Kv("Names (SAN)", leaf.sans.take(12).joinToString().ifEmpty { "none" } + (if (leaf.sans.size > 12) " and ${leaf.sans.size - 12} more" else "")),
                    Kv("Issued by", name(leaf.issuer)),
                    Kv("Valid from", WebTime.date(leaf.notBefore)),
                    Kv("Valid until", WebTime.date(leaf.notAfter) + " (${Expiry.phrase(days)})", if (days < 0) Level.FAIL else if (days <= 30) Level.WARN else Level.PASS),
                    Kv("Signature", leaf.sigAlg),
                    Kv("Key", leaf.keyType + (if (leaf.keyBits > 0) " ${leaf.keyBits}-bit" else "")),
                    Kv("SHA-256 fingerprint", leaf.sha256),
                    Kv("Serial", leaf.serial),
                )),
                ReportSection("Connection", listOf(Kv("Negotiated protocol", f.protocol.ifEmpty { "—" }), Kv("Cipher suite", f.cipher.ifEmpty { "—" }))),
                ReportSection("Chain as sent (${f.chain.size})", f.chain.mapIndexed { i, c ->
                    Kv("${i + 1}. ${name(c.subject)}", "issued by ${name(c.issuer)} · until ${WebTime.date(c.notAfter)} · ${c.keyType}${if (c.keyBits > 0) " ${c.keyBits}" else ""}, ${c.sigAlg}")
                }),
                ReportSection("Checks", rows(findings)),
                ReportSection("How the grade is worked out", listOf(Note(
                    "These are AD ONE's own rules. F: expired or not yet valid, wrong host name, self-signed or untrusted, weak signature (SHA-1/MD5) or RSA key under 2048 bits. " +
                        "C: TLS 1.0 or 1.1 accepted. B: TLS 1.3 refused, chain incomplete or out of order, or expiry within 14 days. " +
                        "A+: none of these and HSTS of six months or more. A: none of these. A version this phone cannot offer is reported as \"could not test\" and does not change the grade.",
                ))),
            ),
        )
    }

    private suspend fun hstsOf(parts: UrlParts): Long? {
        val r = WebHttp.fetch("https://${parts.host}${if (parts.https && !parts.defaultPort) ":${parts.port}" else ""}/", HttpOptions(method = "HEAD", followRedirects = false, totalTimeout = 12_000))
        val value = (r as? HttpResult.Ok)?.response?.headers?.first("Strict-Transport-Security") ?: return null
        return SecurityHeaders.parseHsts(value).maxAge
    }

    suspend fun tls(req: ToolRequest, progress: (String) -> Unit): Report {
        val parts = partsOf(req)
        val port = if (parts.https) parts.port else 443
        progress("Reading the certificate and testing protocol versions")
        val hsts = hstsOf(parts)
        val inspection = TlsInspector.inspect(parts.host, port, probes = true, hstsMaxAge = hsts)
        val facts = inspection.facts ?: throw ToolError("${parts.host}:$port could not be inspected. ${inspection.error}")
        return tlsReport(facts)
    }

    // ── Domain registration ──────────────────────────────────────────────────────────────────────────────────

    suspend fun rdap(domain: String): Pair<com.adone.app.feature.webadmin.domain.RdapInfo?, String> {
        val r = WebHttp.fetch(Rdap.url(domain), HttpOptions(headers = listOf("Accept" to "application/rdap+json, application/json"), totalTimeout = 20_000))
        return when (r) {
            is HttpResult.Failed -> null to "The registration lookup did not answer. ${r.message}"
            is HttpResult.Ok -> when (r.response.status) {
                200 -> Rdap.parse(r.response.text())?.let { it to "" } ?: (null to Rdap.NO_RDAP)
                429 -> null to "The registration service is limiting requests right now. Try again in a few minutes."
                else -> null to Rdap.NO_RDAP
            }
        }
    }

    suspend fun domain(req: ToolRequest): Report {
        val host = partsOf(req).host
        if (WebUrls.isIp(host)) throw ToolError("An IP address has no domain registration.")
        val domain = WebUrls.registrableDomain(host)
        val (info, problem) = rdap(domain)
        if (info == null) return Report(headline = "No registration data for $domain", headlineLevel = Level.WARN, sections = listOf(ReportSection("Result", listOf(Note(problem, Level.WARN)))))
        val now = System.currentTimeMillis()
        val findings = Rdap.findings(info, now)
        return Report(
            headline = if (info.expires > 0) "$domain ${Expiry.phrase(Expiry.daysLeft(info.expires, now))}" else domain,
            headlineLevel = findings.firstOrNull()?.level,
            sections = listOf(
                ReportSection("Registration", listOf(
                    Kv("Domain", info.domain.ifEmpty { domain }),
                    Kv("Registrar", info.registrar.ifEmpty { "not stated" }),
                    Kv("Registered", WebTime.date(info.created)),
                    Kv("Expires", WebTime.date(info.expires)),
                    Kv("Last changed", WebTime.date(info.updated)),
                    Kv("Name servers", info.nameServers.joinToString("\n").ifEmpty { "not stated" }),
                    Kv("Status", info.statuses.joinToString("\n").ifEmpty { "not stated" }),
                )),
                ReportSection("Checks", rows(findings)),
                ReportSection("About", listOf(Note("Looked up through rdap.org, which forwards to the registry of the top-level domain. \"$domain\" was worked out from a short built-in list of two-part suffixes (co.in, co.uk, com.au …); for a rarer suffix type the registered domain yourself."))),
            ),
        )
    }

    // ── DNS ──────────────────────────────────────────────────────────────────────────────────────────────────

    /** One DNS-over-HTTPS query: Cloudflare first, Google when that does not answer. Null = neither answered. */
    suspend fun doh(name: String, type: Int, dnssec: Boolean = false): DnsAnswer? {
        if (!Dns.validName(name)) return null
        for (endpoint in listOf(Dns.CLOUDFLARE, Dns.GOOGLE)) {
            val r = WebHttp.fetch(
                Dns.queryUrl(endpoint, name, type, dnssec),
                HttpOptions(headers = listOf("Accept" to "application/dns-json"), maxBody = 512 * 1024, followRedirects = false, totalTimeout = 12_000),
            )
            if (r is HttpResult.Ok && r.response.status == 200) Dns.parse(r.response.text())?.let { return it }
        }
        return null
    }

    /** TXT records of [name], each as its character-strings. Null when the lookup failed. */
    suspend fun txt(name: String): List<List<String>>? = doh(name, Dns.TXT)?.let { a -> a.of(Dns.TXT).map { Dns.txtStrings(it.data) } }

    private suspend fun txtJoined(name: String): List<String>? = txt(name)?.map { it.joinToString("") }

    private suspend fun recordRows(name: String, types: List<Pair<String, Int>>): List<ReportRow> {
        val out = ArrayList<ReportRow>()
        for ((label, type) in types) {
            val a = doh(name, type)
            when {
                a == null -> out += Kv(label, "lookup failed", Level.WARN)
                a.nxDomain -> out += Kv(label, "name does not exist", Level.FAIL)
                a.of(type).isEmpty() -> out += Kv(label, "—")
                else -> a.of(type).take(30).forEach { r ->
                    val data = if (type == Dns.TXT) Dns.txt(r.data) else r.data
                    out += Kv(label, "${data.take(700)}\nTTL ${r.ttl} s")
                }
            }
        }
        return out
    }

    suspend fun dnsRecords(req: ToolRequest, progress: (String) -> Unit): Report {
        val host = partsOf(req).host
        if (WebUrls.isIp(host)) throw ToolError("Enter a host name, not an IP address.")
        progress("Looking up records of $host")
        val sections = ArrayList<ReportSection>()
        sections += ReportSection(host, recordRows(host, Dns.LISTED))
        val domain = WebUrls.registrableDomain(host)
        if (domain != host) {
            progress("Looking up records of $domain")
            sections += ReportSection("$domain (the registered domain)", recordRows(domain, Dns.LISTED.filter { it.second != Dns.CNAME }))
        }
        sections += ReportSection("About", listOf(Note("Answers come from Cloudflare's public resolver (Google's when Cloudflare does not answer), asked over HTTPS. They are what the internet sees, not this phone's cached view.")))
        val missing = sections[0].rows.any { it is Kv && it.level == Level.FAIL }
        return Report(headline = if (missing) "$host does not exist in DNS" else "DNS records of $host", headlineLevel = if (missing) Level.FAIL else null, sections = sections)
    }

    suspend fun dnsSecurity(req: ToolRequest, progress: (String) -> Unit): Report {
        val host = partsOf(req).host
        if (WebUrls.isIp(host)) throw ToolError("Enter a host name, not an IP address.")
        val domain = WebUrls.registrableDomain(host)
        progress("CAA and DNSSEC")
        var caaAt = host
        var caa = doh(host, Dns.CAA)?.of(Dns.CAA).orEmpty()
        if (caa.isEmpty() && domain != host) { caaAt = domain; caa = doh(domain, Dns.CAA)?.of(Dns.CAA).orEmpty() }
        val validated = doh(domain, Dns.SOA, dnssec = true)?.ad == true
        val dnskey = doh(domain, Dns.DNSKEY)?.of(Dns.DNSKEY).orEmpty().isNotEmpty()
        val ds = doh(domain, Dns.DS)?.of(Dns.DS).orEmpty().isNotEmpty()
        progress("Name servers")
        val ns = doh(domain, Dns.NS)?.of(Dns.NS).orEmpty().map { Dns.hostData(it.data) }.distinct()
        val nsIps = LinkedHashMap<String, List<String>>()
        for (server in ns.take(6)) nsIps[server] = doh(server, Dns.A)?.of(Dns.A).orEmpty().map { it.data.trim() }
        progress("CNAME targets and wildcard")
        val cnames = ArrayList<Triple<String, String, Boolean?>>()
        for (h in listOf(host, "www.$domain").distinct()) {
            val target = doh(h, Dns.CNAME)?.of(Dns.CNAME)?.firstOrNull()?.let { Dns.hostData(it.data) } ?: continue
            val a = doh(target, Dns.A)
            // NXDOMAIN is the dangerous case: the name the CNAME points at is free to be registered by someone else.
            cnames += Triple(h, target, when { a == null -> null; a.nxDomain -> false; else -> true })
        }
        val random = (1..10).map { ('a'..'z').random() }.joinToString("")
        val wild = doh("adone-check-$random.$domain", Dns.A)
        val wildcard = when { wild == null -> null; else -> wild.of(Dns.A).isNotEmpty() || wild.of(Dns.CNAME).isNotEmpty() }
        val findings = DnsSecurity.evaluate(DnsSecurityFacts(domain, caa.map { it.data }, if (caa.isEmpty()) "" else caaAt, validated, dnskey, ds, ns, nsIps, cnames, wildcard))
        val (line, level) = summary(findings)
        return Report(headline = line, headlineLevel = level, sections = listOf(
            ReportSection("DNS security of $domain", rows(findings)),
            ReportSection("Name servers", if (ns.isEmpty()) listOf(Note("None found.")) else ns.map { Kv(it, nsIps[it]?.joinToString().orEmpty().ifEmpty { "address not looked up" }) }),
        ))
    }

    // ── Mail authentication ──────────────────────────────────────────────────────────────────────────────────

    /** TXT records of every include / redirect target reachable from [rootSpf], fetched breadth-first and bounded. */
    private suspend fun spfTargets(rootSpf: List<String>): Map<String, List<String>> {
        fun targets(txts: List<String>): List<String> = txts.filter { Spf.isSpf(it) }.take(1).flatMap { raw ->
            val r = Spf.parse(raw)
            r.terms.filter { !it.modifier && it.name == "include" }.map { it.value } + listOfNotNull(r.redirect)
        }.map { it.trim().trimEnd('.').lowercase() }
        val found = HashMap<String, List<String>>()
        val queue = ArrayDeque(targets(rootSpf))
        var fetches = 0
        while (queue.isNotEmpty() && fetches < Spf.MAX_FETCHES) {
            val name = queue.removeFirst()
            if (found.containsKey(name) || name.contains("%{") || !Dns.validName(name)) continue
            fetches++
            val records = txtJoined(name) ?: continue
            found[name] = records
            queue.addAll(targets(records))
        }
        return found
    }

    suspend fun mail(req: ToolRequest, progress: (String) -> Unit): Report {
        val host = partsOf(req).host
        if (WebUrls.isIp(host)) throw ToolError("Enter a domain name, not an IP address.")
        val domain = WebUrls.registrableDomain(host)
        val sections = ArrayList<ReportSection>()
        val all = ArrayList<Finding>()

        progress("MX and SPF")
        val mx = doh(domain, Dns.MX)?.of(Dns.MX).orEmpty().mapNotNull { Dns.mx(it.data) }.sortedBy { it.first }
        sections += ReportSection("Mail servers (MX)", if (mx.isEmpty()) listOf(Note("No MX records: $domain does not receive mail. SPF and DMARC still matter, to stop others sending as it.")) else mx.map { Kv("Priority ${it.first}", it.second) })

        val rootTxt = txt(domain)
        if (rootTxt == null) sections += ReportSection("SPF", listOf(Note("The TXT records of $domain could not be looked up.", Level.WARN))) else {
            val targets = spfTargets(rootTxt.map { it.joinToString("") })
            val report = Spf.evaluate(domain, rootTxt) { targets[it] }
            all += report.findings
            val spfRows = ArrayList<ReportRow>(rows(report.findings))
            if (report.tree.size > 1) { spfRows.add(Note("Lookup tree:")); report.tree.forEach { spfRows.add(Mono(it)) } }
            sections += ReportSection("SPF", spfRows)
        }

        progress("DMARC")
        val dmarcTxt = txtJoined("_dmarc.$domain")
        if (dmarcTxt == null) sections += ReportSection("DMARC", listOf(Note("_dmarc.$domain could not be looked up.", Level.WARN))) else {
            val f = Dmarc.evaluate(domain, dmarcTxt)
            all += f
            sections += ReportSection("DMARC", rows(f))
        }

        progress("DKIM selectors")
        val selectors = Dkim.selectors(req.dkimSelectors)
        val dkim = ArrayList<Finding>()
        for (selector in selectors) {
            val records = txtJoined("$selector._domainkey.$domain") ?: continue
            val key = records.firstNotNullOfOrNull { Dkim.parse(it) } ?: continue
            dkim += Dkim.evaluate(selector, key)
        }
        if (dkim.isEmpty()) dkim += Finding(
            Level.INFO, "No DKIM key found for the selectors tried", "Tried: ${selectors.joinToString()}. A selector can be any name, so this does not prove DKIM is missing.",
            "Find the selector in the DKIM-Signature header of a mail you sent (s=…) and enter it above.",
        )
        all += dkim
        sections += ReportSection("DKIM", rows(dkim))

        progress("MTA-STS, TLS-RPT, BIMI")
        val extras = ArrayList<Finding>()
        val stsTxt = txtJoined("_mta-sts.$domain")
        if (stsTxt != null) {
            var policy: String? = null
            var problem = ""
            if (stsTxt.any { MtaSts.isRecord(it) }) {
                // The standard forbids following redirects for the policy file.
                when (val r = WebHttp.fetch(MtaSts.policyUrl(domain), HttpOptions(maxBody = 64 * 1024, followRedirects = false, totalTimeout = 15_000))) {
                    is HttpResult.Ok -> if (r.response.status == 200) policy = r.response.text() else problem = "The policy address answered HTTP ${r.response.status}."
                    is HttpResult.Failed -> problem = r.message
                }
            }
            extras += MtaSts.evaluate(domain, stsTxt, policy, problem)
        }
        txtJoined("_smtp._tls.$domain")?.let { extras += MailExtras.tlsRpt(domain, it) }
        txtJoined("default._bimi.$domain")?.let { extras += MailExtras.bimi(domain, it) }
        all += extras
        sections += ReportSection("MTA-STS, TLS reporting, BIMI", rows(extras).ifEmpty { listOf(Note("These records could not be looked up.", Level.WARN)) })

        val (line, level) = summary(all)
        return Report(headline = "$domain: $line", headlineLevel = level, sections = sections)
    }

    // ── Security headers ─────────────────────────────────────────────────────────────────────────────────────

    /** Whether the plain-http address of [parts] sends visitors to https. Null = port 80 did not answer, so nothing is claimed. */
    suspend fun httpRedirectsToHttps(parts: UrlParts): Boolean? {
        val r = WebHttp.fetch("http://${parts.host}${parts.path}", HttpOptions(method = "GET", maxBody = 0, followRedirects = false, totalTimeout = 12_000))
        val response = (r as? HttpResult.Ok)?.response ?: return null
        if (!HttpParse.isRedirect(response.status)) return false
        return response.headers.first("Location")?.trim()?.startsWith("https://", ignoreCase = true) == true
    }

    private fun headerRows(response: HttpResponse): List<ReportRow> = response.headers.all.take(80).map { (name, value) ->
        // Cookie values are credentials: only the cookie's name and its flags are shown.
        if (name.equals("Set-Cookie", true)) Kv(name, value.substringBefore('=').take(60) + "=…" + value.substringAfter(';', "").let { if (it.isEmpty()) "" else ";$it" }.take(200))
        else Kv(name, value.take(600))
    }

    suspend fun headers(req: ToolRequest): Report {
        val r = page(urlOf(req))
        val parts = WebUrls.parse(r.response.url) ?: throw ToolError(NOT_AN_ADDRESS)
        val html = if (HttpParse.isHtml(r.response.contentType)) r.response.text() else ""
        val redirect = if (parts.https) httpRedirectsToHttps(parts) else null
        val findings = SecurityHeaders.analyse(SecurityHeaders.Input(r.response.headers, parts.https, redirect, if (html.isEmpty()) null else Html.facts(html), r.response.url))
        val (line, level) = summary(findings)
        val score = SecurityHeaders.score(findings)
        return Report(
            headline = line, headlineLevel = level, badge = "$score", badgeFraction = score / 100f,
            sections = listOf(
                ReportSection("Findings for ${r.response.url}", rows(findings)),
                ReportSection("Headers received", headerRows(r.response)),
                ReportSection("About the number", listOf(Note("The number is the share of these rules that passed (a pass counts 2, a warning 1, a failure 0), from 0 to 100. It is AD ONE's own summary."))),
            ),
        )
    }

    // ── Port audit ───────────────────────────────────────────────────────────────────────────────────────────

    private suspend fun connect(address: InetAddress, port: Int): Ports.State = WebHttp.blocking { conn ->
        val s = Socket()
        try {
            conn.open(s)
            s.connect(InetSocketAddress(address, port), Ports.TIMEOUT_MS)
            Ports.State.OPEN
        } catch (e: SocketTimeoutException) {
            Ports.State.NO_ANSWER
        } catch (e: ConnectException) {
            if (e.message?.contains("refused", true) == true) Ports.State.CLOSED else Ports.State.NO_ANSWER
        } catch (e: IOException) {
            Ports.State.NO_ANSWER
        } catch (e: SecurityException) {
            Ports.State.NO_ANSWER
        } finally {
            conn.abort()
        }
    }

    /**
     * TCP connect check of the fixed port list on ONE host. It refuses unless the owner confirmed authorisation
     * for exactly this host. No ranges, no other hosts, at most [Ports.MAX_PARALLEL] connections at a time.
     */
    suspend fun ports(req: ToolRequest, progress: (String) -> Unit): Report {
        val host = partsOf(req).host
        if (!isAuthorised(host)) throw ToolError(AUTHORISE_FIRST)
        progress("Resolving $host")
        val address = WebHttp.blocking { _ -> try { InetAddress.getByName(host) } catch (e: Exception) { null } } ?: throw ToolError("$host could not be found (DNS).")
        progress("Checking ${Ports.LIST.size} ports on $host")
        val gate = Semaphore(Ports.MAX_PARALLEL)
        val results = coroutineScope { Ports.LIST.map { info -> async { gate.withPermit { Ports.Result(info, connect(address, info.port)) } } }.awaitAll() }
        val findings = Ports.findings(results, req.expectedPorts)
        val open = results.filter { it.state == Ports.State.OPEN }
        val risky = open.count { it.info.risky }
        return Report(
            headline = "${open.size} open" + (if (risky > 0) ", $risky should not face the internet" else ""), headlineLevel = if (risky > 0) Level.FAIL else Level.PASS,
            sections = listOf(
                ReportSection("$host (${address.hostAddress.orEmpty()})", rows(findings)),
                ReportSection("All ports checked", results.map { Kv("${it.info.port} ${it.info.service}", when (it.state) { Ports.State.OPEN -> "open"; Ports.State.CLOSED -> "closed"; Ports.State.NO_ANSWER -> "no answer" }, if (it.state == Ports.State.OPEN) (if (it.info.risky) Level.FAIL else Level.PASS) else null) }),
                ReportSection("About", listOf(Note("One TCP connection per port from this phone's current network, 2 second limit. A port can look closed from here and be open from elsewhere, and the other way round. Nothing is sent over the connections."))),
            ),
        )
    }

    // ── Passive assessment ───────────────────────────────────────────────────────────────────────────────────

    suspend fun passive(req: ToolRequest, progress: (String) -> Unit): Report {
        val start = urlOf(req)
        val startHost = WebUrls.parse(start)?.host ?: throw ToolError(NOT_AN_ADDRESS)
        if (!isAuthorised(startHost)) throw ToolError(AUTHORISE_FIRST)
        var requests = 0
        progress("Loading the home page")
        val r = page(start); requests += 1 + r.chain.size
        val parts = WebUrls.parse(r.response.url) ?: throw ToolError(NOT_AN_ADDRESS)
        // A redirect to another host leaves what the owner authorised: stop rather than test someone else's server.
        if (!WebUrls.sameSite(parts.host, startHost) && !isAuthorised(parts.host)) {
            throw ToolError("$startHost redirects to ${parts.host}, which you have not marked as authorised. Add that address and tick the box for it.")
        }
        val html = if (HttpParse.isHtml(r.response.contentType)) r.response.text() else ""
        val facts = Html.facts(html)
        delay(Passive.SPACING_MS)
        val redirect = if (parts.https) httpRedirectsToHttps(parts).also { requests++ } else null
        val headerFindings = SecurityHeaders.analyse(SecurityHeaders.Input(r.response.headers, parts.https, redirect, if (html.isEmpty()) null else facts, r.response.url))

        var tlsFindings = emptyList<Finding>()
        if (parts.https) {
            progress("Checking TLS versions")
            TlsInspector.inspect(parts.host, parts.port, probes = true).facts?.let { tlsFindings = CertRules.evaluate(it) }
        }

        val paths = ArrayList(Passive.PATHS)
        if (Passive.looksWordPress(html, facts, r.response.headers)) paths += Passive.WORDPRESS_PATHS
        val answers = ArrayList<ProbeAnswer>()
        suspend fun probe(path: String) {
            if (requests >= Passive.MAX_REQUESTS) return
            delay(Passive.SPACING_MS)
            requests++
            progress("Requesting $path")
            // Plain GET of a fixed path, first 4 KB only, redirects not followed. No parameters, no payloads.
            val a = WebHttp.fetch(parts.origin + path, HttpOptions(maxBody = Passive.PROBE_BYTES, followRedirects = false, totalTimeout = 12_000, headers = listOf("Accept" to "*/*")))
            if (a is HttpResult.Ok) answers += ProbeAnswer(path, a.response.status, a.response.contentType, a.response.body)
        }
        for (path in paths) probe(path)
        if (answers.none { it.path == "/.well-known/security.txt" && Passive.judge(it) != null }) probe("/security.txt")

        val findings = Passive.report(html, facts, r.response.headers, headerFindings, tlsFindings, answers)
        val counts = Severity.entries.reversed().map { s -> s to findings.count { it.severity == s && it.level != Level.PASS } }
        val worst = counts.firstOrNull { it.second > 0 }?.first
        return Report(
            headline = counts.filter { it.second > 0 }.joinToString(" · ") { "${it.second} ${it.first.label.lowercase()}" }.ifEmpty { "Nothing notable found" },
            headlineLevel = when (worst) { Severity.HIGH, Severity.MEDIUM -> Level.FAIL; Severity.LOW -> Level.WARN; else -> Level.PASS },
            sections = listOf(
                ReportSection("Read this first", listOf(Note(Passive.DISCLAIMER, Level.INFO))),
                ReportSection("Findings for ${parts.origin}", rows(findings)),
                ReportSection("What was done", listOf(Note("$requests ordinary requests, ${Passive.SPACING_MS} ms apart: the home page, the plain-http address, and ${answers.size} well-known paths (first 4 KB of each). TLS versions were tested by handshake only. Contents of exposed files are never shown or stored."))),
            ),
        )
    }

    // ── SEO ──────────────────────────────────────────────────────────────────────────────────────────────────

    private suspend fun robotsOf(parts: UrlParts, agent: String): Pair<Boolean?, Robots> {
        val r = WebHttp.fetch(parts.origin + "/robots.txt", HttpOptions(maxBody = 512 * 1024, totalTimeout = 15_000, headers = listOf("Accept" to "text/plain,*/*")))
        val response = (r as? HttpResult.Ok)?.response ?: return null to Robots.ALLOW_ALL
        // Many sites answer every unknown address with an HTML page and status 200; that is not a robots.txt.
        val found = response.status == 200 && !HttpParse.isHtml(response.contentType) && !response.text().trimStart().startsWith("<")
        return found to (if (found) Robots.parse(response.text(), agent) else Robots.ALLOW_ALL)
    }

    suspend fun seo(req: ToolRequest, progress: (String) -> Unit): Report {
        progress("Loading the page")
        val r = page(urlOf(req))
        val parts = WebUrls.parse(r.response.url) ?: throw ToolError(NOT_AN_ADDRESS)
        if (!HttpParse.isHtml(r.response.contentType) && r.response.status in 200..299) throw ToolError("That address is not an HTML page (${r.response.contentType.ifEmpty { "no content type" }}).")
        progress("robots.txt and sitemap")
        val (robotsFound, robots) = robotsOf(parts, "googlebot")
        var sitemapFound: Boolean? = null
        if (robotsFound != null) {
            val candidates = (robots.sitemaps.mapNotNull { WebUrls.resolve(parts.origin + "/", it) }.take(1) + (parts.origin + "/sitemap.xml")).distinct()
            sitemapFound = false
            for (c in candidates) {
                val s = WebHttp.fetch(c, HttpOptions(maxBody = 2048, totalTimeout = 15_000, headers = listOf("Accept" to "application/xml,text/xml,*/*")))
                if (s is HttpResult.Ok && s.response.status == 200 && !HttpParse.isHtml(s.response.contentType)) { sitemapFound = true; break }
            }
        }
        val redirect = if (parts.https) httpRedirectsToHttps(parts) else null
        val findings = Seo.audit(Seo.Input(
            url = urlOf(req), finalUrl = r.response.url, status = r.response.status, redirects = r.chain.size, headers = r.response.headers,
            html = r.response.text(), wireBytes = r.response.wireBytes, decodedBytes = r.response.body.size.toLong(), truncated = r.response.truncated,
            robotsFound = robotsFound, robotsBlocksPage = !robots.allows(parts.path), sitemapFound = sitemapFound, sitemapsInRobots = robots.sitemaps.size,
            httpRedirectsToHttps = redirect,
        ))
        val (line, level) = summary(findings)
        return Report(headline = line, headlineLevel = level, sections = listOf(
            ReportSection("Needs attention", rows(findings.filter { it.level == Level.FAIL || it.level == Level.WARN }).ifEmpty { listOf(Note("Nothing: every check passed.", Level.PASS)) }),
            ReportSection("Passed and facts", rows(findings.filter { it.level == Level.PASS || it.level == Level.INFO })),
        ))
    }

    // ── Broken links ─────────────────────────────────────────────────────────────────────────────────────────

    /** Keeps requests to one host at least [gapMs] apart, however many run in parallel. */
    private class HostPacer(private val gapMs: Long) {
        private val lock = Mutex()
        private val next = HashMap<String, Long>()
        suspend fun await(host: String) {
            val wait = lock.withLock {
                val now = System.currentTimeMillis()
                val at = maxOf(now, next[host] ?: 0L)
                next[host] = at + gapMs
                at - now
            }
            if (wait > 0) delay(wait)
        }
    }

    private class LinkRow(val url: String, val group: Int, val label: String, val detail: String, val foundOn: String)
    private class LinkCheck(val row: LinkRow, val links: List<String>)

    private suspend fun checkLink(url: String, foundOn: String, crawl: Boolean, pacer: HostPacer): LinkCheck {
        val host = WebUrls.parse(url)?.host ?: return LinkCheck(LinkRow(url, BROKEN, "invalid address", "", foundOn), emptyList())
        pacer.await(host)
        val options = if (crawl) HttpOptions(followRedirects = false, totalTimeout = 20_000) else HttpOptions(method = "HEAD", followRedirects = false, totalTimeout = 15_000, headers = listOf("Accept" to "*/*"))
        var result = WebHttp.fetch(url, options)
        // Some servers refuse or mishandle HEAD: ask again with a GET for the first byte only before calling a link broken.
        val headStatus = (result as? HttpResult.Ok)?.response?.status
        if (!crawl && (headStatus == null || headStatus >= 400)) {
            pacer.await(host)
            result = WebHttp.fetch(url, HttpOptions(followRedirects = false, maxBody = 1024, totalTimeout = 15_000, headers = listOf("Range" to "bytes=0-0", "Accept" to "*/*")))
        }
        return when (result) {
            is HttpResult.Failed -> LinkCheck(LinkRow(url, BROKEN, if (result.kind == FailKind.TIMEOUT) "timeout" else "no answer", result.message, foundOn), emptyList())
            is HttpResult.Ok -> {
                val x = result.response
                when {
                    HttpParse.isRedirect(x.status) -> LinkCheck(LinkRow(url, REDIRECTED, "HTTP ${x.status}", "→ " + (WebUrls.resolve(url, x.headers.first("Location").orEmpty()) ?: "no usable Location"), foundOn), emptyList())
                    x.status == 429 || x.status == 999 -> LinkCheck(LinkRow(url, SKIPPED, "HTTP ${x.status}", "The server limits automated requests, so the link could not be verified.", foundOn), emptyList())
                    x.status in 200..299 -> LinkCheck(
                        LinkRow(url, OK, "HTTP ${x.status}", "", foundOn),
                        if (crawl && HttpParse.isHtml(x.contentType)) Html.links(Html.facts(x.text()), url).map { it.url } else emptyList(),
                    )
                    else -> LinkCheck(LinkRow(url, BROKEN, "HTTP ${x.status}", x.reason, foundOn), emptyList())
                }
            }
        }
    }

    /**
     * Checks the links of one page. Same-site pages it links to are fetched once to read their links too
     * (depth 1, never deeper) unless robots.txt disallows them; everything else gets a HEAD request. At most
     * [MAX_LINKS] addresses per run, [LINK_PARALLEL] at a time, [LINK_SPACING_MS] apart per host.
     */
    suspend fun links(req: ToolRequest, progress: (String) -> Unit): Report = coroutineScope {
        progress("Loading the page")
        val root = page(urlOf(req))
        val base = root.response.url
        val baseParts = WebUrls.parse(base) ?: throw ToolError(NOT_AN_ADDRESS)
        if (!HttpParse.isHtml(root.response.contentType)) throw ToolError("That address is not an HTML page, so it has no links to check.")
        val robots = robotsOf(baseParts, Robots.AGENT).second
        val pageLinks = Html.links(Html.facts(root.response.text()), base).filter { it.url != base }
        val budget = MAX_LINKS - 1 // the page itself is one of the 200
        val first = pageLinks.take(budget)
        val pacer = HostPacer(LINK_SPACING_MS)
        val gate = Semaphore(LINK_PARALLEL)
        val done = AtomicInteger(0)
        val rows = Collections.synchronizedList(ArrayList<LinkRow>())
        val discovered = Collections.synchronizedMap(LinkedHashMap<String, String>())
        val known = HashSet<String>(first.map { it.url }).apply { add(base) }
        var total = first.size

        fun tick() { val n = done.incrementAndGet(); progress("Checked $n of $total links") }

        first.map { link ->
            async {
                gate.withPermit {
                    val parts = WebUrls.parse(link.url)
                    val sameSitePage = link.kind == LinkKind.A && parts != null && WebUrls.sameSite(parts.host, baseParts.host)
                    if (sameSitePage && parts != null && !robots.allows(parts.path)) {
                        rows += LinkRow(link.url, SKIPPED, "robots.txt", "Disallowed for crawlers, so it was not requested.", base)
                    } else {
                        val c = checkLink(link.url, base, sameSitePage, pacer)
                        rows += c.row
                        c.links.forEach { discovered.putIfAbsent(it, link.url) }
                    }
                    tick()
                }
            }
        }.awaitAll()

        // Links found on the same-site pages (depth 1): checked, never crawled further.
        val second = synchronized(discovered) { discovered.entries.filter { it.key !in known }.map { it.key to it.value } }.take(budget - first.size)
        total += second.size
        second.map { (url, foundOn) ->
            async { gate.withPermit { rows += checkLink(url, foundOn, false, pacer).row; tick() } }
        }.awaitAll()
        val notChecked = synchronized(discovered) { discovered.keys.count { it !in known } } - second.size + (pageLinks.size - first.size)

        val all = synchronized(rows) { rows.toList() }
        fun section(title: String, group: Int, level: Level?): ReportSection? {
            val g = all.filter { it.group == group }.sortedBy { it.url }
            if (g.isEmpty()) return null
            return ReportSection("$title (${g.size})", g.take(300).map { Kv(it.label, it.url.take(300) + (if (it.detail.isNotEmpty()) "\n${it.detail.take(300)}" else "") + (if (it.foundOn != base) "\nfound on ${it.foundOn.take(200)}" else ""), level) })
        }
        val broken = all.count { it.group == BROKEN }
        Report(
            headline = "$broken broken · ${all.count { it.group == REDIRECTED }} redirected · ${all.count { it.group == OK }} fine", headlineLevel = if (broken > 0) Level.FAIL else Level.PASS,
            sections = listOfNotNull(
                section("Broken", BROKEN, Level.FAIL),
                section("Redirected", REDIRECTED, Level.WARN),
                section("Could not be verified", SKIPPED, Level.INFO),
                section("Fine", OK, Level.PASS),
                ReportSection("About this run", listOfNotNull(
                    Note("${all.size + 1} addresses requested, starting at $base. Same-site pages were read one level deep; external links were checked but not followed."),
                    if (notChecked > 0) Note("$notChecked more links were found but not checked: a run stops at $MAX_LINKS addresses.", Level.WARN) else null,
                )),
            ),
        )
    }

    // ── Core Web Vitals ──────────────────────────────────────────────────────────────────────────────────────

    suspend fun vitals(req: ToolRequest, progress: (String) -> Unit): Report {
        val url = urlOf(req)
        val key = store.settings().psiKey
        progress("Google is loading and measuring the page (up to a minute)")
        val r = WebHttp.fetch(
            Psi.url(url, req.strategy, key),
            HttpOptions(headers = listOf("Accept" to "application/json"), maxBody = 12 * 1024 * 1024, readTimeout = 90_000, totalTimeout = 120_000, followRedirects = false),
        )
        val response = when (r) {
            is HttpResult.Failed -> throw ToolError("PageSpeed Insights did not answer. ${r.message}")
            is HttpResult.Ok -> r.response
        }
        if (response.truncated) throw ToolError("The PageSpeed answer was larger than this phone can read.")
        val parsed = Psi.parse(response.text(), req.strategy)
        val result = when (parsed) {
            is PsiParsed.Failed -> throw ToolError(if (response.status == 429 && !parsed.quota) Psi.QUOTA_MESSAGE else parsed.message)
            is PsiParsed.Ok -> parsed.result
        }
        val level = when { result.score < 0 -> null; result.score >= 90 -> Level.PASS; result.score >= 50 -> Level.WARN; else -> Level.FAIL }
        val vitalRows = ArrayList<ReportRow>()
        result.vitals.forEach { vitalRows.add(Kv(it.label, it.value + (if (it.field) "  · real visitors" else "  · lab run"), it.rating)) }
        vitalRows.add(Note(
            if (result.hasFieldData) "\"Real visitors\" is Chrome's field data: the 75th percentile over the last 28 days. \"Lab run\" is one simulated load by Google just now, shown where no field data exists."
            else "Google has no real-visitor data for this page (too little traffic), so every value is from one simulated lab load made just now. INP cannot be measured in a lab; Total Blocking Time stands in for it.",
        ))
        return Report(
            headline = if (result.score >= 0) "Performance ${result.score} of 100 (${result.strategy})" else "Measured (${result.strategy})", headlineLevel = level,
            badge = if (result.score >= 0) "${result.score}" else "", badgeFraction = if (result.score >= 0) result.score / 100f else -1f,
            sections = listOf(
                ReportSection("Core Web Vitals", vitalRows),
                ReportSection("Top opportunities", if (result.opportunities.isEmpty()) listOf(Note("Google reported no significant savings.")) else result.opportunities.map { Kv(it.first, it.second) }),
                ReportSection("About", listOf(Note("The address is sent to Google PageSpeed Insights, which loads the page from its own servers. The score is Google's Lighthouse performance score."))),
            ),
        )
    }

    // ── Change detection ─────────────────────────────────────────────────────────────────────────────────────

    private fun diffRows(d: com.adone.app.feature.webadmin.domain.DiffResult): List<ReportRow> {
        val out = ArrayList<ReportRow>()
        if (d.approximate) out.add(Note("The change is large, so lines are listed by whether they exist on each side rather than in exact order."))
        d.lines.forEach { out.add(Mono((if (it.op == ' ') "  " else "${it.op} ") + it.text, when (it.op) { '+' -> Level.PASS; '-' -> Level.FAIL; else -> null })) }
        return out
    }

    fun changeKey(req: ToolRequest, url: String): String = req.siteId ?: ("u" + ChangeDetect.sha256(url).take(24))

    suspend fun change(req: ToolRequest): ChangeOutcome {
        val url = urlOf(req)
        val r = page(url)
        if (r.response.status !in 200..299) throw ToolError("The page answered HTTP ${r.response.status}, so there is no text to compare.")
        val text = ChangeDetect.snapshot(r.response.text(), req.changeStart, req.changeStop)
        val hash = ChangeDetect.sha256(text)
        val key = changeKey(req, url)
        val versions = store.versions(key)
        val last = versions.lastOrNull()
        val now = System.currentTimeMillis()
        val updated = ChangeDetect.addVersion(versions, PageVersion(now, hash, text))
        if (updated !== versions) store.saveVersions(key, updated)
        val stored = ReportSection("Stored versions (newest last, ${ChangeDetect.VERSIONS_KEPT} kept)", updated.map { Kv(WebTime.dateTime(it.at), "${it.text.count { c -> c == '\n' } + 1} lines · ${it.hash.take(12)}") })
        val scope = if (req.changeStart.isNotBlank() || req.changeStop.isNotBlank()) " between your markers" else ""
        val report = when {
            last == null -> Report(headline = "First version stored", headlineLevel = Level.INFO, sections = listOf(
                ReportSection("Result", listOf(Note("The visible text$scope was saved (${text.length} characters). Run this again later to see what changed."))), stored,
            ))
            last.hash == hash -> Report(headline = "No change since ${WebTime.dateTime(last.at)}", headlineLevel = Level.PASS, sections = listOf(
                ReportSection("Result", listOf(Note("The visible text$scope is identical to the stored version. Markup, scripts and styles are ignored."))), stored,
            ))
            else -> {
                val d = ChangeDetect.diff(last.text, text)
                Report(headline = "Changed: ${d.added} lines added, ${d.removed} removed", headlineLevel = Level.WARN, sections = listOf(
                    ReportSection("Since ${WebTime.dateTime(last.at)}", diffRows(d)),
                    stored,
                ))
            }
        }
        return ChangeOutcome(report, hash)
    }
}
