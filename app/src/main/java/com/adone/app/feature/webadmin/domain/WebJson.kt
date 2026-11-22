package com.adone.app.feature.webadmin.domain

import com.adone.app.core.util.JsonGuard
import org.json.JSONArray
import org.json.JSONObject

/**
 * The feature's files as JSON text. Reading never throws: a damaged or hand-edited file gives the default
 * (empty list / default object), and every value is brought back into its allowed range.
 */
object WebJson {
    private fun obj(text: String): JSONObject? = try {
        if (text.isBlank() || JsonGuard.tooDeep(text, 40)) null else JSONObject(text)
    } catch (e: Exception) { null } catch (e: StackOverflowError) { null }

    private fun arr(text: String): JSONArray? = try {
        if (text.isBlank() || JsonGuard.tooDeep(text, 40)) null else JSONArray(text)
    } catch (e: Exception) { null } catch (e: StackOverflowError) { null }

    private fun strings(a: JSONArray?, max: Int = 200): List<String> {
        if (a == null) return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until minOf(a.length(), max)) out.add(a.optString(i, ""))
        return out
    }

    private fun ints(a: JSONArray?): List<Int> {
        if (a == null) return emptyList()
        val out = ArrayList<Int>()
        for (i in 0 until minOf(a.length(), 100)) out.add(a.optInt(i, 0))
        return out
    }

    // Sites

    fun siteToJson(s: Site): JSONObject = JSONObject()
        .put("id", s.id).put("name", s.name).put("url", s.url).put("intervalMin", s.intervalMin)
        .put("wUptime", s.watch.uptime).put("wResponse", s.watch.responseTime).put("wSsl", s.watch.ssl)
        .put("wDomain", s.watch.domain).put("wContent", s.watch.content).put("wHeaders", s.watch.headers)
        .put("slowMs", s.slowMs).put("expectedStatus", s.expectedStatus).put("keyword", s.keyword).put("alerts", s.alerts)
        .put("expectedPorts", JSONArray(s.expectedPorts)).put("changeStart", s.changeStart).put("changeStop", s.changeStop)
        .put("dkimSelectors", s.dkimSelectors).put("createdAt", s.createdAt)

    fun siteFromJson(o: JSONObject): Site? {
        val id = o.optString("id", "")
        val url = WebUrls.normalise(o.optString("url", "")) ?: return null
        if (id.isEmpty() || id.length > 64 || !id.all { it.isLetterOrDigit() || it == '-' }) return null
        return Site(
            id = id, name = o.optString("name", "").take(80).ifBlank { url }, url = url,
            intervalMin = o.optInt("intervalMin", 60).let { if (it in Site.INTERVALS) it else 60 },
            watch = Watch(
                o.optBoolean("wUptime", true), o.optBoolean("wResponse", true), o.optBoolean("wSsl", true),
                o.optBoolean("wDomain", true), o.optBoolean("wContent", false), o.optBoolean("wHeaders", true),
            ),
            slowMs = o.optInt("slowMs", 3000).coerceIn(100, 60_000),
            expectedStatus = o.optInt("expectedStatus", 200).let { if (it == 0 || it in 100..599) it else 200 },
            keyword = o.optString("keyword", "").take(200), alerts = o.optBoolean("alerts", true),
            expectedPorts = ints(o.optJSONArray("expectedPorts")).filter { p -> Ports.LIST.any { it.port == p } },
            changeStart = o.optString("changeStart", "").take(200), changeStop = o.optString("changeStop", "").take(200),
            dkimSelectors = o.optString("dkimSelectors", "").take(300), createdAt = o.optLong("createdAt", 0),
        )
    }

    fun sitesToText(sites: List<Site>): String = JSONArray().also { a -> sites.forEach { a.put(siteToJson(it)) } }.toString()

    fun sitesFromText(text: String): List<Site> {
        val a = arr(text) ?: return emptyList()
        val out = ArrayList<Site>()
        for (i in 0 until minOf(a.length(), MAX_SITES)) a.optJSONObject(i)?.let { siteFromJson(it) }?.let { s -> if (out.none { it.id == s.id }) out.add(s) }
        return out
    }

    const val MAX_SITES = 100

    // Per-site data

    fun dataToText(d: SiteData): String {
        val s = d.state
        val state = JSONObject()
            .put("lastCheckAt", s.lastCheckAt).put("fails", s.consecutiveFailures).put("down", s.down).put("firstFailureAt", s.firstFailureAt)
            .put("slowCount", s.consecutiveSlow).put("slow", s.slow)
            .put("sslCheckedAt", s.sslCheckedAt).put("sslNotAfter", s.sslNotAfter).put("sslFingerprint", s.sslFingerprint).put("sslIssuer", s.sslIssuer).put("sslNotified", s.sslNotified)
            .put("domainCheckedAt", s.domainCheckedAt).put("domainExpiry", s.domainExpiry).put("domainRegistrar", s.domainRegistrar).put("domainNotified", s.domainNotified)
            .put("contentHash", s.contentHash).put("headers", JSONArray(s.headers)).put("headersKnown", s.headersKnown).put("finalUrl", s.finalUrl)
            .put("mailCheckedAt", s.mailCheckedAt).put("spf", s.spf).put("dmarc", s.dmarc).put("mailKnown", s.mailKnown)
            .put("lastTimings", s.lastTimings).put("lastChain", JSONArray(s.lastChain))
        // History rows are arrays, not objects: 500 of them are written on every check.
        val history = JSONArray()
        d.history.forEach { r -> history.put(JSONArray().put(r.at).put(r.status).put(r.ms).put(if (r.ok) 1 else 0).put(r.reason)) }
        val incidents = JSONArray()
        d.incidents.forEach { i -> incidents.put(JSONArray().put(i.downSince).put(i.recoveredAt).put(i.reason)) }
        return JSONObject().put("state", state).put("history", history).put("incidents", incidents).toString()
    }

    fun dataFromText(text: String): SiteData {
        val o = obj(text) ?: return SiteData()
        val s = o.optJSONObject("state") ?: JSONObject()
        val state = SiteState(
            lastCheckAt = s.optLong("lastCheckAt", 0), consecutiveFailures = s.optInt("fails", 0).coerceIn(0, 1_000_000), down = s.optBoolean("down", false),
            firstFailureAt = s.optLong("firstFailureAt", 0), consecutiveSlow = s.optInt("slowCount", 0).coerceIn(0, 1_000_000), slow = s.optBoolean("slow", false),
            sslCheckedAt = s.optLong("sslCheckedAt", 0), sslNotAfter = s.optLong("sslNotAfter", 0), sslFingerprint = s.optString("sslFingerprint", "").take(100),
            sslIssuer = s.optString("sslIssuer", "").take(300), sslNotified = s.optInt("sslNotified", -1),
            domainCheckedAt = s.optLong("domainCheckedAt", 0), domainExpiry = s.optLong("domainExpiry", 0), domainRegistrar = s.optString("domainRegistrar", "").take(200),
            domainNotified = s.optInt("domainNotified", -1), contentHash = s.optString("contentHash", "").take(100),
            headers = strings(s.optJSONArray("headers"), 20), headersKnown = s.optBoolean("headersKnown", false), finalUrl = s.optString("finalUrl", "").take(WebUrls.MAX_URL),
            mailCheckedAt = s.optLong("mailCheckedAt", 0), spf = s.optString("spf", "").take(2000), dmarc = s.optString("dmarc", "").take(2000), mailKnown = s.optBoolean("mailKnown", false),
            lastTimings = s.optString("lastTimings", "").take(300), lastChain = strings(s.optJSONArray("lastChain"), 10).map { it.take(400) },
        )
        val history = ArrayList<CheckRecord>()
        val h = o.optJSONArray("history")
        if (h != null) for (i in maxOf(0, h.length() - Site.HISTORY_LIMIT) until h.length()) {
            val r = h.optJSONArray(i) ?: continue
            if (r.length() < 4) continue // not a row this app wrote
            history.add(CheckRecord(r.optLong(0, 0), r.optInt(1, 0), r.optLong(2, 0).coerceAtLeast(0), r.optInt(3, 0) == 1, r.optString(4, "").take(200)))
        }
        val incidents = ArrayList<Incident>()
        val inc = o.optJSONArray("incidents")
        if (inc != null) for (i in maxOf(0, inc.length() - Site.INCIDENT_LIMIT) until inc.length()) {
            val r = inc.optJSONArray(i) ?: continue
            if (r.length() < 2) continue
            incidents.add(Incident(r.optLong(0, 0), r.optLong(1, 0), r.optString(2, "").take(200)))
        }
        return SiteData(state, history, incidents)
    }

    // Alerts

    const val MAX_ALERTS = 300

    fun alertsToText(alerts: List<AlertEvent>): String = JSONArray().also { a ->
        alerts.takeLast(MAX_ALERTS).forEach { e ->
            a.put(JSONObject().put("id", e.id).put("siteId", e.siteId).put("siteName", e.siteName).put("kind", e.kind).put("title", e.title).put("detail", e.detail).put("at", e.at).put("read", e.read))
        }
    }.toString()

    fun alertsFromText(text: String): List<AlertEvent> {
        val a = arr(text) ?: return emptyList()
        val out = ArrayList<AlertEvent>()
        for (i in maxOf(0, a.length() - MAX_ALERTS) until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val id = o.optString("id", "")
            if (id.isEmpty()) continue
            out.add(AlertEvent(id.take(80), o.optString("siteId", "").take(64), o.optString("siteName", "").take(80), o.optString("kind", "").take(30), o.optString("title", "").take(200), o.optString("detail", "").take(600), o.optLong("at", 0), o.optBoolean("read", false)))
        }
        return out
    }

    // Settings

    fun settingsToText(s: WebSettings): String = JSONObject().put("psiKey", s.psiKey).put("authorisedHosts", JSONArray(s.authorisedHosts.sorted())).toString()

    fun settingsFromText(text: String): WebSettings {
        val o = obj(text) ?: return WebSettings()
        val key = o.optString("psiKey", "").trim()
        return WebSettings(if (Psi.validKey(key)) key else "", strings(o.optJSONArray("authorisedHosts"), 500).map { it.trim().lowercase() }.filter { it.isNotEmpty() && it.length <= 253 }.toSet())
    }

    // Page versions (change detection)

    fun versionsToText(v: List<PageVersion>): String = JSONArray().also { a ->
        v.takeLast(ChangeDetect.VERSIONS_KEPT).forEach { a.put(JSONObject().put("at", it.at).put("hash", it.hash).put("text", it.text)) }
    }.toString()

    fun versionsFromText(text: String): List<PageVersion> {
        val a = arr(text) ?: return emptyList()
        val out = ArrayList<PageVersion>()
        for (i in maxOf(0, a.length() - ChangeDetect.VERSIONS_KEPT) until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val hash = o.optString("hash", "")
            if (hash.isEmpty()) continue
            out.add(PageVersion(o.optLong("at", 0), hash.take(100), o.optString("text", "").take(220_000)))
        }
        return out
    }
}
