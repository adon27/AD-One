package com.adone.app.feature.webadmin.data

import android.content.Context
import com.adone.app.core.di.AppContainer
import com.adone.app.core.reminders.Notifier
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.webadmin.domain.AlertEvent
import com.adone.app.feature.webadmin.domain.AlertKind
import com.adone.app.feature.webadmin.domain.CertRules
import com.adone.app.feature.webadmin.domain.ChangeDetect
import com.adone.app.feature.webadmin.domain.CheckRecord
import com.adone.app.feature.webadmin.domain.Dmarc
import com.adone.app.feature.webadmin.domain.Expiry
import com.adone.app.feature.webadmin.domain.HttpParse
import com.adone.app.feature.webadmin.domain.PageVersion
import com.adone.app.feature.webadmin.domain.Report
import com.adone.app.feature.webadmin.domain.SecurityHeaders
import com.adone.app.feature.webadmin.domain.Site
import com.adone.app.feature.webadmin.domain.SiteData
import com.adone.app.feature.webadmin.domain.Spf
import com.adone.app.feature.webadmin.domain.ToolRequest
import com.adone.app.feature.webadmin.domain.Uptime
import com.adone.app.feature.webadmin.domain.WebSettings
import com.adone.app.feature.webadmin.domain.WebTime
import com.adone.app.feature.webadmin.domain.WebTool
import com.adone.app.feature.webadmin.domain.WebUrls
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** A site with everything stored about it. */
class SiteView(val site: Site, val data: SiteData)

class HubData(val sites: List<SiteView>, val alerts: List<AlertEvent>, val settings: WebSettings)

/**
 * Sites, their monitoring and the alerts feed. The same [checkSite] is used by "Check now" and by the background
 * worker; only the worker posts notifications.
 */
class WebAdminRepository(context: Context) {
    constructor(c: AppContainer) : this(c.appContext)

    private val appContext: Context = context.applicationContext
    val store: WebStore = WebStore.get(appContext)
    val tools = WebTools(store)

    companion object {
        const val ROUTE = "webadmin"
        /** In the background the certificate is re-read every 6 hours and the registration / mail records once a day. */
        private const val SSL_EVERY = 6 * Uptime.HOUR
        private const val DOMAIN_EVERY = Uptime.DAY
        /** A manual check refreshes them too, but not more than this often, out of politeness to rdap.org. */
        private const val DOMAIN_MANUAL_EVERY = Uptime.HOUR
        /** WorkManager stops a worker after 10 minutes; leave room to save. */
        const val WORKER_BUDGET_MS = 8 * 60_000L

        // One check per site at a time, across the screen and the worker (both live in this process).
        private val siteLocks = ConcurrentHashMap<String, Mutex>()
        private fun lockFor(id: String): Mutex = siteLocks.getOrPut(id) { Mutex() }

        fun newId(): String = UUID.randomUUID().toString()
    }

    // ── Sites ────────────────────────────────────────────────────────────────────────────────────────────────

    suspend fun load(): HubData {
        val sites = store.sites()
        return HubData(sites.map { SiteView(it, store.data(it.id)) }, store.alerts(), store.settings())
    }

    suspend fun site(id: String): SiteView? = store.sites().firstOrNull { it.id == id }?.let { SiteView(it, store.data(it.id)) }

    /** Adds or replaces a site. Returns false when the list is full. */
    suspend fun saveSite(site: Site): Boolean {
        val all = store.sites()
        val existing = all.indexOfFirst { it.id == site.id }
        if (existing < 0 && all.size >= com.adone.app.feature.webadmin.domain.WebJson.MAX_SITES) return false
        val old = all.getOrNull(existing)
        store.saveSites(if (existing < 0) all + site else all.toMutableList().also { it[existing] = site })
        // A different address is a different site: what was learned about the old one would raise false alerts.
        if (old != null && old.url != site.url) store.saveData(site.id, SiteData())
        return true
    }

    suspend fun deleteSite(id: String) {
        store.deleteSite(id)
        siteLocks.remove(id)
    }

    suspend fun setAuthorised(host: String, authorised: Boolean) {
        val h = host.trim().lowercase()
        if (h.isEmpty()) return
        val s = store.settings()
        store.saveSettings(s.copy(authorisedHosts = if (authorised) s.authorisedHosts + h else s.authorisedHosts - h))
    }

    suspend fun setPsiKey(key: String) { store.saveSettings(store.settings().copy(psiKey = key.trim())) }

    suspend fun markRead(id: String?) = store.markRead(id)
    suspend fun clearAlerts() = store.clearAlerts()

    // ── Monitoring ───────────────────────────────────────────────────────────────────────────────────────────

    private fun notify(site: Site, e: AlertEvent) {
        if (!site.alerts) return
        // One notification per site and kind: a newer one replaces the older instead of piling up.
        val id = ("webadmin:" + site.id + ":" + e.kind).hashCode()
        safelyOrNull { Notifier.post(appContext, Notifier.CH_REMINDERS, id, e.title, e.detail, route = ROUTE) }
    }

    /**
     * Checks one site and records the result. [background] is true for the worker: it then spaces out the
     * slower lookups (certificate, registration, mail records) and posts notifications for what it finds.
     * Returns the check that was recorded.
     */
    suspend fun checkSite(site: Site, background: Boolean): CheckRecord = lockFor(site.id).withLock {
        val now = System.currentTimeMillis()
        val data = store.data(site.id)
        var state = data.state
        val events = ArrayList<AlertEvent>()
        fun raise(kind: String, title: String, detail: String) { events += AlertEvent(newId(), site.id, site.name, kind, title.take(200), detail.take(600), now) }

        // 1. The request itself.
        val result = WebHttp.fetch(site.url)
        val response = (result as? HttpResult.Ok)?.response
        val body = response?.let { safelyOrNull { it.text() } }
        val reason = Uptime.judge(site, response?.status ?: 0, body, (result as? HttpResult.Failed)?.message)
        val ok = reason.isEmpty()
        val record = CheckRecord(now, response?.status ?: 0, result.totalMs, ok, reason)

        val step = Uptime.step(state, data.incidents, ok, now, reason)
        state = step.state
        if (site.watch.uptime) when (step.event) {
            Uptime.Event.WENT_DOWN -> raise(AlertKind.DOWN, "${site.name} is down", "$reason. Failing since ${WebTime.dateTime(state.firstFailureAt)}.")
            Uptime.Event.RECOVERED -> {
                val since = step.incidents.lastOrNull { it.recoveredAt == now }?.downSince ?: now
                raise(AlertKind.RECOVERED, "${site.name} is back up", "It was down for ${Uptime.duration(now - since)}.")
            }
            Uptime.Event.NONE -> Unit
        }

        if (ok && response != null) {
            if (site.watch.responseTime) {
                val slow = Uptime.slowStep(state, result.totalMs, site.slowMs)
                state = slow.state
                if (slow.alert) raise(AlertKind.SLOW, "${site.name} is slow", "It answered in ${result.totalMs} ms twice in a row; your limit is ${site.slowMs} ms.")
            }
            if (site.watch.headers && response.status in 200..299) {
                val present = SecurityHeaders.present(response.headers)
                if (state.headersKnown) {
                    val gone = SecurityHeaders.removed(state.headers, present)
                    if (gone.isNotEmpty()) raise(AlertKind.HEADER_REMOVED, "${site.name}: security header removed", "No longer sent: ${gone.joinToString()}.")
                }
                state = state.copy(headers = present, headersKnown = true)
            }
            // Where the address ends up, without the query (which often carries session or tracking values).
            val target = WebUrls.parse(response.url)?.let { it.origin + it.path.substringBefore('?') } ?: response.url
            if (state.finalUrl.isNotEmpty() && state.finalUrl != target) raise(AlertKind.REDIRECT, "${site.name} now leads somewhere else", "Before: ${state.finalUrl}\nNow: $target")
            state = state.copy(finalUrl = target)

            if (site.watch.content && body != null && response.status in 200..299 && HttpParse.isHtml(response.contentType)) {
                val text = ChangeDetect.snapshot(body, site.changeStart, site.changeStop)
                val hash = ChangeDetect.sha256(text)
                if (state.contentHash != hash) {
                    if (state.contentHash.isNotEmpty()) raise(AlertKind.CONTENT, "${site.name}: page content changed", "The visible text differs from the stored version. Open Change detection to see the lines.")
                    safelyOrNull { store.saveVersions(site.id, ChangeDetect.addVersion(store.versions(site.id), PageVersion(now, hash, text))) }
                    state = state.copy(contentHash = hash)
                }
            }
            state = state.copy(lastTimings = response.timings.line(), lastChain = result.chain.map { "${it.status}  ${it.url} → ${it.location}" })
        } else if (response != null) {
            state = state.copy(lastTimings = response.timings.line(), lastChain = result.chain.map { "${it.status}  ${it.url} → ${it.location}" })
        }
        state = state.copy(lastCheckAt = now)

        // 2. Certificate. Read even when the page failed: an expired certificate is often why it failed.
        val parts = WebUrls.parse(site.url)
        if (parts != null && parts.https && site.watch.ssl && (!background || now - state.sslCheckedAt >= SSL_EVERY)) {
            val leaf = TlsInspector.inspect(parts.host, parts.port, probes = false).facts?.chain?.firstOrNull()
            if (leaf != null) {
                val replaced = state.sslFingerprint.isNotEmpty() && state.sslFingerprint != leaf.sha256
                val issuer = CertRules.commonName(leaf.issuer) ?: leaf.issuer.take(60)
                if (replaced) raise(AlertKind.SSL_CHANGED, "${site.name}: certificate changed", "New certificate from $issuer, valid until ${WebTime.date(leaf.notAfter)}. Normal after a renewal; look into it if nobody renewed.")
                val days = Expiry.daysLeft(leaf.notAfter, now)
                val due = Expiry.due(days, if (replaced) -1 else state.sslNotified)
                if (due.notify) raise(AlertKind.SSL_EXPIRY, "${site.name}: certificate ${Expiry.phrase(days)}", "Valid until ${WebTime.date(leaf.notAfter)}. Issued by $issuer.")
                state = state.copy(sslCheckedAt = now, sslNotAfter = leaf.notAfter, sslFingerprint = leaf.sha256, sslIssuer = issuer, sslNotified = due.notified)
            }
        }

        // 3. Registration and mail records.
        val host = parts?.host
        if (host != null && !WebUrls.isIp(host) && site.watch.domain && now - state.domainCheckedAt >= (if (background) DOMAIN_EVERY else DOMAIN_MANUAL_EVERY)) {
            val domain = WebUrls.registrableDomain(host)
            val info = tools.rdap(domain).first
            // The time is noted even without an answer, so a top-level domain without RDAP is not asked again every run.
            state = state.copy(domainCheckedAt = now)
            if (info != null && info.expires > 0) {
                val days = Expiry.daysLeft(info.expires, now)
                val due = Expiry.due(days, if (info.expires != state.domainExpiry) -1 else state.domainNotified)
                if (due.notify) raise(AlertKind.DOMAIN_EXPIRY, "${site.name}: domain ${Expiry.phrase(days)}", "$domain is registered until ${WebTime.date(info.expires)}" + (if (info.registrar.isNotEmpty()) " at ${info.registrar}." else "."))
                state = state.copy(domainExpiry = info.expires, domainRegistrar = info.registrar, domainNotified = due.notified)
            }
            val rootTxt = tools.txt(domain)?.map { it.joinToString("") }
            val dmarcTxt = tools.txt("_dmarc.$domain")?.map { it.joinToString("") }
            // Compared only when both lookups answered: a failed lookup must not look like a removed record.
            if (rootTxt != null && dmarcTxt != null) {
                val spf = rootTxt.filter { Spf.isSpf(it) }.sorted().joinToString(" | ")
                val dmarc = dmarcTxt.filter { Dmarc.isDmarc(it) }.sorted().joinToString(" | ")
                if (state.mailKnown) {
                    if (spf != state.spf) raise(AlertKind.MAIL_RECORD, "${site.name}: SPF record changed", "Before: ${state.spf.ifEmpty { "none" }.take(250)}\nNow: ${spf.ifEmpty { "none" }.take(250)}")
                    if (dmarc != state.dmarc) raise(AlertKind.MAIL_RECORD, "${site.name}: DMARC record changed", "Before: ${state.dmarc.ifEmpty { "none" }.take(250)}\nNow: ${dmarc.ifEmpty { "none" }.take(250)}")
                }
                state = state.copy(spf = spf, dmarc = dmarc, mailKnown = true, mailCheckedAt = now)
            }
        }

        store.saveData(site.id, SiteData(state, Uptime.appendHistory(data.history, record), step.incidents))
        if (events.isNotEmpty()) {
            store.addAlerts(events)
            if (background) events.forEach { notify(site, it) }
        }
        record
    }

    /** "Check now" for several sites, three at a time. A failure in one never stops the others. */
    suspend fun checkAll(sites: List<Site>, onDone: (Site) -> Unit = {}) = coroutineScope {
        val gate = Semaphore(3)
        sites.map { s -> async { gate.withPermit { safelyOrNull { checkSite(s, background = false) }; onDone(s) } } }.awaitAll()
        Unit
    }

    /** The worker's job: check every site whose interval has passed, most overdue first, within the time budget. Returns how many ran. */
    suspend fun runDue(): Int {
        val started = System.currentTimeMillis()
        val due = store.sites().mapNotNull { s ->
            val state = store.data(s.id).state
            if (Uptime.isDue(s, state, started)) s to (started - state.lastCheckAt) else null
        }.sortedByDescending { it.second }
        var ran = 0
        for ((site, _) in due) {
            if (System.currentTimeMillis() - started > WORKER_BUDGET_MS) break
            safelyOrNull { checkSite(site, background = true) }
            ran++
        }
        return ran
    }

    // ── Tools ────────────────────────────────────────────────────────────────────────────────────────────────

    suspend fun runTool(tool: WebTool, req: ToolRequest, progress: (String) -> Unit): Report {
        if (tool == WebTool.CHANGE) {
            val outcome = tools.change(req)
            // Keep the monitor in step, so the change the user has just looked at is not announced again.
            val id = req.siteId
            if (id != null) safelyOrNull { lockFor(id).withLock { val d = store.data(id); store.saveData(id, d.copy(state = d.state.copy(contentHash = outcome.hash))) } }
            return outcome.report
        }
        return tools.run(tool, req, progress)
    }
}
