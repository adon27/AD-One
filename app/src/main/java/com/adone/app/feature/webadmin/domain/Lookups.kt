package com.adone.app.feature.webadmin.domain

import com.adone.app.core.util.JsonGuard
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

// ── RDAP (domain registration) ───────────────────────────────────────────────────────────────────────────────

/** Times are epoch milliseconds; 0 = not stated by the registry. */
data class RdapInfo(
    val domain: String,
    val registrar: String,
    val created: Long,
    val expires: Long,
    val updated: Long,
    val nameServers: List<String>,
    val statuses: List<String>,
)

object Rdap {
    /** rdap.org looks up the registry responsible for the TLD and redirects to it. */
    fun url(domain: String): String = "https://rdap.org/domain/" + URLEncoder.encode(domain.lowercase(), "UTF-8")

    const val NO_RDAP = "No registration data was found. Either the domain is not registered or its top-level domain does not offer RDAP (several country domains do not); check with the registrar."

    /** ISO-8601 date-time as registries write it (with offset, with "Z", or a bare date). 0 when unreadable. */
    fun parseDate(text: String): Long {
        val t = text.trim()
        if (t.isEmpty()) return 0
        try { return java.time.OffsetDateTime.parse(t).toInstant().toEpochMilli() } catch (e: Exception) { /* try the next form */ }
        try { return java.time.LocalDateTime.parse(t).toInstant(java.time.ZoneOffset.UTC).toEpochMilli() } catch (e: Exception) { /* next */ }
        try { return java.time.LocalDate.parse(t.take(10)).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli() } catch (e: Exception) { /* give up */ }
        return 0
    }

    /** The "fn" (formatted name) of a jCard: ["vcard", [["fn", {}, "text", "Name"], …]]. */
    private fun vcardName(entity: JSONObject): String {
        val card = entity.optJSONArray("vcardArray")?.optJSONArray(1) ?: return ""
        for (i in 0 until minOf(card.length(), 50)) {
            val item = card.optJSONArray(i) ?: continue
            if (item.optString(0) == "fn") return item.optString(3, "").trim()
        }
        return ""
    }

    private fun strings(a: JSONArray?, max: Int): List<String> {
        if (a == null) return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until minOf(a.length(), max)) a.optString(i, "").trim().take(200).let { if (it.isNotEmpty()) out.add(it) }
        return out
    }

    /** Null when the text is not an RDAP domain object. */
    fun parse(json: String): RdapInfo? = try {
        if (json.length > 2_000_000 || JsonGuard.tooDeep(json, 60)) null else {
            val o = JSONObject(json)
            if (!o.has("ldhName") && !o.has("events") && !o.has("handle")) null else {
                var created = 0L; var expires = 0L; var updated = 0L
                val events = o.optJSONArray("events")
                if (events != null) for (i in 0 until minOf(events.length(), 50)) {
                    val e = events.optJSONObject(i) ?: continue
                    val at = parseDate(e.optString("eventDate", ""))
                    when (e.optString("eventAction", "").lowercase()) {
                        "registration" -> created = at
                        "expiration" -> expires = at
                        "last changed" -> updated = at
                    }
                }
                var registrar = ""
                val entities = o.optJSONArray("entities")
                if (entities != null) for (i in 0 until minOf(entities.length(), 30)) {
                    val e = entities.optJSONObject(i) ?: continue
                    if (strings(e.optJSONArray("roles"), 10).any { it.equals("registrar", true) }) {
                        registrar = vcardName(e).ifEmpty { e.optString("handle", "") }.take(120)
                        break
                    }
                }
                val ns = ArrayList<String>()
                val servers = o.optJSONArray("nameservers")
                if (servers != null) for (i in 0 until minOf(servers.length(), 20)) {
                    servers.optJSONObject(i)?.optString("ldhName", "")?.trim()?.trimEnd('.')?.lowercase()?.takeIf { it.isNotEmpty() }?.let { ns.add(it.take(253)) }
                }
                RdapInfo(o.optString("ldhName", "").trimEnd('.').lowercase().take(253), registrar, created, expires, updated, ns, strings(o.optJSONArray("status"), 20))
            }
        }
    } catch (e: Exception) {
        null
    } catch (e: StackOverflowError) {
        null
    }

    fun findings(info: RdapInfo, now: Long): List<Finding> {
        val out = ArrayList<Finding>()
        if (info.expires > 0) {
            val days = Expiry.daysLeft(info.expires, now)
            out += when {
                days < 0 -> Finding(Level.FAIL, "Domain registration ${Expiry.phrase(days)}", "", "Renew it at the registrar immediately; an expired domain can be taken by someone else.")
                days <= 30 -> Finding(Level.WARN, "Domain registration ${Expiry.phrase(days)}", "", "Renew it at the registrar and switch on auto-renew.")
                else -> Finding(Level.PASS, "Domain registration ${Expiry.phrase(days)}")
            }
        } else out += Finding(Level.INFO, "The registry does not state an expiry date")
        val s = info.statuses.map { it.lowercase() }
        if (s.any { it.contains("hold") || it.contains("redemption") || it.contains("pending delete") }) {
            out += Finding(Level.FAIL, "Domain has a problem status", info.statuses.joinToString(), "Contact the registrar: a hold or redemption status stops the domain from resolving.")
        }
        out += if (s.any { it.contains("transfer prohibited") }) Finding(Level.PASS, "Transfer lock is on", "client/server transfer prohibited")
        else Finding(Level.WARN, "Transfer lock is not on", "The domain can be moved to another registrar without an unlock step.", "Switch on the registrar lock (clientTransferProhibited).")
        return out
    }
}

// ── PageSpeed Insights (Core Web Vitals) ─────────────────────────────────────────────────────────────────────

data class Vital(val key: String, val label: String, val value: String, val rating: Level?, val field: Boolean)

class PsiResult(
    /** 0..100, or -1 when the report has no performance score. */
    val score: Int,
    val vitals: List<Vital>,
    val hasFieldData: Boolean,
    val opportunities: List<Pair<String, String>>,
    val strategy: String,
)

sealed interface PsiParsed {
    class Ok(val result: PsiResult) : PsiParsed
    class Failed(val message: String, val quota: Boolean) : PsiParsed
}

object Psi {
    const val ENDPOINT = "https://www.googleapis.com/pagespeedonline/v5/runPagespeed"
    const val QUOTA_MESSAGE = "Google's shared PageSpeed quota is used up for now. Wait a few minutes, or add your own free API key under \"PageSpeed API key\" for a separate quota."

    fun url(pageUrl: String, strategy: String, key: String): String =
        ENDPOINT + "?url=" + URLEncoder.encode(pageUrl, "UTF-8") + "&strategy=" + (if (strategy == "desktop") "desktop" else "mobile") +
            "&category=performance" + (if (key.isNotBlank()) "&key=" + URLEncoder.encode(key.trim(), "UTF-8") else "")

    /** An API key is letters, digits, "-" and "_"; anything else is refused before it is put into a URL. */
    fun validKey(key: String): Boolean = key.isEmpty() || (key.length in 20..100 && key.all { it.isLetterOrDigit() || it == '-' || it == '_' })

    private fun ms(v: Double): String = if (v >= 1000) String.format(java.util.Locale.US, "%.1f s", v / 1000.0) else "${v.toLong()} ms"

    private fun rate(v: Double, good: Double, poor: Double): Level = if (v <= good) Level.PASS else if (v <= poor) Level.WARN else Level.FAIL

    private fun category(c: String): Level? = when (c.uppercase()) { "FAST" -> Level.PASS; "AVERAGE" -> Level.WARN; "SLOW" -> Level.FAIL; else -> null }

    fun parse(json: String, strategy: String): PsiParsed = try {
        if (JsonGuard.tooDeep(json, 100)) PsiParsed.Failed("The PageSpeed answer could not be read.", false) else {
            val o = JSONObject(json)
            val error = o.optJSONObject("error")
            if (error != null) {
                val code = error.optInt("code", 0)
                val status = error.optString("status", "")
                val message = error.optString("message", "").take(300)
                val quota = code == 429 || status == "RESOURCE_EXHAUSTED" || message.contains("quota", true)
                PsiParsed.Failed(
                    when {
                        quota -> QUOTA_MESSAGE
                        code == 400 && message.contains("API key", true) -> "Google did not accept the API key. Check it under \"PageSpeed API key\"."
                        message.contains("FAILED_DOCUMENT_REQUEST") || message.contains("ERRORED_DOCUMENT_REQUEST") || message.contains("DNS_FAILURE") -> "Google could not load that page. Check the address is reachable from the internet."
                        else -> "PageSpeed could not test the page" + (if (code > 0) " (error $code)." else ".")
                    },
                    quota,
                )
            } else {
                val lh = o.optJSONObject("lighthouseResult")
                val audits = lh?.optJSONObject("audits")
                if (lh == null || audits == null) PsiParsed.Failed("The PageSpeed answer had no report in it.", false) else {
                    val rawScore = lh.optJSONObject("categories")?.optJSONObject("performance")?.optDouble("score", Double.NaN) ?: Double.NaN
                    val score = if (rawScore.isNaN()) -1 else Math.round(rawScore * 100).toInt().coerceIn(0, 100)
                    val vitals = ArrayList<Vital>()
                    val field = o.optJSONObject("loadingExperience")?.optJSONObject("metrics")
                    fun fieldMetric(name: String): JSONObject? = field?.optJSONObject(name)?.takeIf { it.has("percentile") }
                    fun lab(id: String): Double? = audits.optJSONObject(id)?.optDouble("numericValue", Double.NaN)?.takeIf { !it.isNaN() }

                    // Each vital: real-visitor (field) data when Google has it, otherwise the lab run, and it says which.
                    fun timing(key: String, label: String, fieldName: String, labId: String, good: Double, poor: Double) {
                        val f = fieldMetric(fieldName)
                        if (f != null) {
                            val v = f.optDouble("percentile", 0.0)
                            vitals.add(Vital(key, label, ms(v), category(f.optString("category", "")) ?: rate(v, good, poor), true))
                        } else lab(labId)?.let { v -> vitals.add(Vital(key, label, ms(v), rate(v, good, poor), false)) }
                    }
                    timing("LCP", "Largest Contentful Paint", "LARGEST_CONTENTFUL_PAINT_MS", "largest-contentful-paint", 2500.0, 4000.0)
                    val inp = fieldMetric("INTERACTION_TO_NEXT_PAINT")
                    if (inp != null) {
                        val v = inp.optDouble("percentile", 0.0)
                        vitals.add(Vital("INP", "Interaction to Next Paint", ms(v), category(inp.optString("category", "")) ?: rate(v, 200.0, 500.0), true))
                    } else {
                        // INP needs real interactions, so a lab run cannot measure it. Total Blocking Time is the lab stand-in.
                        lab("total-blocking-time")?.let { v -> vitals.add(Vital("TBT", "Total Blocking Time (lab stand-in for INP)", ms(v), rate(v, 200.0, 600.0), false)) }
                    }
                    val cls = fieldMetric("CUMULATIVE_LAYOUT_SHIFT_SCORE")
                    if (cls != null) {
                        val v = cls.optDouble("percentile", 0.0) / 100.0 // the field value is reported multiplied by 100
                        vitals.add(Vital("CLS", "Cumulative Layout Shift", String.format(java.util.Locale.US, "%.2f", v), category(cls.optString("category", "")) ?: rate(v, 0.1, 0.25), true))
                    } else lab("cumulative-layout-shift")?.let { v -> vitals.add(Vital("CLS", "Cumulative Layout Shift", String.format(java.util.Locale.US, "%.3f", v), rate(v, 0.1, 0.25), false)) }
                    timing("FCP", "First Contentful Paint", "FIRST_CONTENTFUL_PAINT_MS", "first-contentful-paint", 1800.0, 3000.0)
                    timing("TTFB", "Time to First Byte", "EXPERIMENTAL_TIME_TO_FIRST_BYTE", "server-response-time", 800.0, 1800.0)

                    // Top opportunities: audits that did not pass, ordered by the time Lighthouse estimates they would save.
                    val ranked = ArrayList<Triple<Double, String, String>>()
                    val ids = audits.keys()
                    var guard = 0
                    while (ids.hasNext() && guard++ < 400) {
                        val a = audits.optJSONObject(ids.next()) ?: continue
                        val s = a.optDouble("score", Double.NaN)
                        if (s.isNaN() || s >= 0.9) continue
                        val details = a.optJSONObject("details")
                        var saving = details?.optDouble("overallSavingsMs", 0.0) ?: 0.0
                        val metricSavings = a.optJSONObject("metricSavings")
                        if (metricSavings != null) saving = maxOf(saving, metricSavings.optDouble("LCP", 0.0), metricSavings.optDouble("FCP", 0.0), metricSavings.optDouble("TBT", 0.0))
                        if (saving.isNaN() || saving <= 0.0) continue
                        val title = a.optString("title", "").take(120)
                        if (title.isEmpty()) continue
                        val display = a.optString("displayValue", "").take(80)
                        ranked.add(Triple(saving, title, (if (display.isNotEmpty()) "$display · " else "") + "could save about ${ms(saving)}"))
                    }
                    ranked.sortByDescending { it.first }
                    PsiParsed.Ok(PsiResult(score, vitals, vitals.any { it.field }, ranked.take(6).map { it.second to it.third }, if (strategy == "desktop") "desktop" else "mobile"))
                }
            }
        }
    } catch (e: Exception) {
        PsiParsed.Failed("The PageSpeed answer could not be read.", false)
    } catch (e: StackOverflowError) {
        PsiParsed.Failed("The PageSpeed answer could not be read.", false)
    } catch (e: OutOfMemoryError) {
        PsiParsed.Failed("The PageSpeed answer was too large for this phone.", false)
    }
}
