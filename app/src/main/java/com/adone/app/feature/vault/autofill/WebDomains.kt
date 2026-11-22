package com.adone.app.feature.vault.autofill

/** How a stored website relates to the page being filled. */
enum class SiteMatch { EXACT, SAME_SITE, NONE }

/**
 * Host parsing and "same site" comparison for autofill. Pure Kotlin.
 *
 * Two hosts are the same site when they share their registrable domain: `www.example.com`, `login.example.com`
 * and `example.com` are one site; `evil-example.com` and `example.com.evil.net` are not.
 *
 * LIMITATION: the registrable domain needs to know where the public suffix ends (`co.uk`, `com.au`, `github.io`).
 * AD ONE is offline and carries a small built-in list, not the full Public Suffix List. Under a suffix that is
 * missing from the list, two unrelated sites (`a.example.xx` and `b.example.xx` where `example.xx` sells
 * sub-domains) are treated as one site. The list errs towards the suffixes in common use.
 */
object WebDomains {
    private val SUFFIXES: Set<String> = setOf(
        // Country second-level registries
        "co.uk", "org.uk", "ac.uk", "gov.uk", "me.uk", "ltd.uk", "plc.uk", "net.uk", "sch.uk", "nhs.uk",
        "co.in", "net.in", "org.in", "gen.in", "firm.in", "ind.in", "ac.in", "edu.in", "res.in", "gov.in", "nic.in",
        "com.au", "net.au", "org.au", "edu.au", "gov.au", "id.au", "asn.au",
        "co.nz", "net.nz", "org.nz", "govt.nz", "ac.nz", "school.nz",
        "co.za", "org.za", "net.za", "gov.za", "ac.za",
        "co.jp", "ne.jp", "or.jp", "ac.jp", "go.jp", "ad.jp", "ed.jp", "gr.jp", "lg.jp",
        "co.kr", "or.kr", "ne.kr", "go.kr", "ac.kr", "re.kr",
        "com.br", "net.br", "org.br", "gov.br", "edu.br",
        "com.cn", "net.cn", "org.cn", "gov.cn", "edu.cn", "ac.cn",
        "com.hk", "org.hk", "net.hk", "edu.hk", "gov.hk", "idv.hk",
        "com.sg", "net.sg", "org.sg", "edu.sg", "gov.sg", "per.sg",
        "com.my", "net.my", "org.my", "edu.my", "gov.my",
        "com.mx", "org.mx", "net.mx", "edu.mx", "gob.mx",
        "com.tr", "org.tr", "net.tr", "edu.tr", "gov.tr",
        "com.tw", "org.tw", "net.tw", "edu.tw", "gov.tw", "idv.tw",
        "co.id", "or.id", "ac.id", "go.id", "web.id", "sch.id", "my.id",
        "co.th", "or.th", "ac.th", "go.th", "in.th",
        "co.il", "org.il", "net.il", "ac.il", "gov.il",
        "co.ae", "net.ae", "org.ae", "ac.ae", "gov.ae",
        "co.ke", "co.tz", "co.ug", "co.zw", "co.bw",
        "com.ar", "com.co", "com.pe", "com.ve", "com.uy", "com.ec", "com.bo", "com.py",
        "com.pk", "com.bd", "com.np", "com.lk", "com.ph", "com.vn", "com.kh",
        "com.eg", "com.sa", "com.qa", "com.kw", "com.bh", "com.om", "com.ng", "com.gh",
        "com.ua", "com.pl", "com.ru", "com.gr", "com.cy", "com.mt", "com.pt", "com.es",
        // Hosting services where every sub-domain belongs to a different customer
        "github.io", "gitlab.io", "blogspot.com", "herokuapp.com", "appspot.com", "web.app", "firebaseapp.com",
        "pages.dev", "workers.dev", "netlify.app", "vercel.app", "azurewebsites.net", "cloudfront.net",
        "s3.amazonaws.com", "glitch.me", "repl.co", "onrender.com", "fly.dev", "ngrok.io", "ngrok-free.app", "myshopify.com",
    )

    private fun isPort(s: String): Boolean = s.length in 2..6 && s[0] == ':' && s.substring(1).all { it in '0'..'9' }

    /** "https", "http", or "" when the address has no scheme or another one. */
    fun schemeOf(raw: String): String {
        val s = raw.trim()
        val at = s.indexOf("://")
        if (at <= 0) return ""
        return when (s.substring(0, at).lowercase()) {
            "https" -> "https"
            "http" -> "http"
            else -> ""
        }
    }

    /**
     * Lower-case host of a stored website or of the page domain a browser reports. Accepts `example.com`,
     * `example.com:8443/path` and full http(s) addresses; the port, path and user part are dropped.
     * Null for anything else (other schemes, text that is not a host), which then never matches a page.
     */
    fun hostOf(raw: String): String? {
        var s = raw.trim()
        if (s.isEmpty() || s.length > 2048 || s.any { it.isWhitespace() || it.code < 0x20 }) return null
        val schemeEnd = s.indexOf("://")
        if (schemeEnd >= 0) {
            val scheme = s.substring(0, schemeEnd).lowercase()
            if (scheme != "http" && scheme != "https") return null
            s = s.substring(schemeEnd + 3)
        }
        // The host part ends at the first / ? or # - and at a backslash, which browsers read as a slash.
        val end = s.indexOfFirst { it == '/' || it == '?' || it == '#' || it == '\\' }
        var authority = if (end >= 0) s.substring(0, end) else s
        val at = authority.lastIndexOf('@')
        if (at >= 0) {
            // "https://example.com@evil.net" goes to evil.net. Without a scheme an @ means an e-mail address, not a site.
            if (schemeEnd < 0) return null
            authority = authority.substring(at + 1)
        }
        if (authority.startsWith("[")) {
            val close = authority.indexOf(']')
            if (close < 0) return null
            val rest = authority.substring(close + 1)
            if (rest.isNotEmpty() && !isPort(rest)) return null
            val inner = authority.substring(1, close).lowercase()
            if (inner.length < 2 || !inner.contains(':') || !inner.all { it in '0'..'9' || it in 'a'..'f' || it == ':' || it == '.' }) return null
            return "[$inner]"
        }
        val colon = authority.indexOf(':')
        val host = if (colon >= 0) {
            if (!isPort(authority.substring(colon))) return null
            authority.substring(0, colon)
        } else {
            authority
        }
        return normalizeHost(host)
    }

    private fun normalizeHost(raw: String): String? {
        var h = raw.lowercase()
        if (h.endsWith(".")) h = h.dropLast(1)
        if (h.isEmpty()) return null
        if (h.any { it.code > 0x7f }) {
            // International names are compared in their ASCII ("xn--") form, the way browsers report them.
            h = try {
                java.net.IDN.toASCII(h, java.net.IDN.ALLOW_UNASSIGNED).lowercase()
            } catch (e: Exception) {
                return null
            }
        }
        if (h.isEmpty() || h.length > 253) return null
        val labels = h.split('.')
        val ok = labels.all { l ->
            l.isNotEmpty() && l.length <= 63 && l.first() != '-' && l.last() != '-' &&
                l.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }
        }
        return if (ok) h else null
    }

    /** Numeric addresses (IPv4, IPv6, bare numbers) have no "site" above them: they only ever match themselves. */
    private fun isIpLike(host: String): Boolean = host.startsWith("[") || host.split('.').all { l -> l.isNotEmpty() && l.all { it in '0'..'9' } }

    /**
     * The part of [host] that one owner registered: `example.co.uk` for `login.example.co.uk`.
     * IP addresses and single names (`localhost`) are returned unchanged. Null when [host] is itself a public suffix.
     * [host] must already be normalised by [hostOf].
     */
    fun registrableDomain(host: String): String? {
        if (isIpLike(host)) return host
        val labels = host.split('.')
        if (labels.size == 1) return host
        for (take in minOf(labels.size, 3) downTo 2) {
            if (labels.takeLast(take).joinToString(".") in SUFFIXES) {
                return if (labels.size == take) null else labels.takeLast(take + 1).joinToString(".")
            }
        }
        return labels.takeLast(2).joinToString(".")
    }

    /** Compares the page being filled with one stored website. Ports and paths are not compared. */
    fun match(pageDomain: String, storedUrl: String): SiteMatch {
        val page = hostOf(pageDomain) ?: return SiteMatch.NONE
        val stored = hostOf(storedUrl) ?: return SiteMatch.NONE
        if (page == stored) return SiteMatch.EXACT
        val a = registrableDomain(page) ?: return SiteMatch.NONE
        val b = registrableDomain(stored) ?: return SiteMatch.NONE
        return if (a == b) SiteMatch.SAME_SITE else SiteMatch.NONE
    }
}

/**
 * Apps whose reported web address AD ONE believes. Any app can CLAIM to show "yourbank.com" (it only has to put
 * that text into the structure it hands to autofill), so a web address is trusted from these browsers only; every
 * other app is treated as an app and matched by its package and signature instead.
 *
 * LIMITATION: this is a list of package names, not of signing certificates. On a phone where the real browser is
 * not installed, a sideloaded app could carry its package name.
 */
object KnownBrowsers {
    private val PACKAGES: Set<String> = setOf(
        "com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary", "org.chromium.chrome",
        "org.mozilla.firefox", "org.mozilla.firefox_beta", "org.mozilla.fenix", "org.mozilla.focus", "org.mozilla.klar",
        "org.mozilla.fennec_fdroid", "io.github.forkmaintainers.iceraven",
        "com.brave.browser", "com.brave.browser_beta", "com.brave.browser_nightly",
        "com.microsoft.emmx", "com.microsoft.emmx.beta",
        "com.sec.android.app.sbrowser", "com.sec.android.app.sbrowser.beta",
        "com.opera.browser", "com.opera.browser.beta", "com.opera.mini.native", "com.opera.gx",
        "com.vivaldi.browser", "com.duckduckgo.mobile.android", "com.kiwibrowser.browser", "com.ecosia.android",
        "org.torproject.torbrowser", "app.vanadium.browser", "org.cromite.cromite", "org.bromite.bromite",
        "com.mi.globalbrowser", "com.android.browser",
    )

    fun contains(packageName: String): Boolean = packageName in PACKAGES
}

/** Where a fill or save is going: an app, and for a browser the page it shows. */
data class AutofillTarget(val packageName: String, val webDomain: String = "", val webScheme: String = "") {
    /** Host of the page when a known browser reports one; null means "match by app". */
    val webHost: String? get() = if (KnownBrowsers.contains(packageName)) WebDomains.hostOf(webDomain) else null

    /** A page address reported by an app that is not a known browser. Shown to the user as unverified; never used to match. */
    val claimedHost: String? get() = if (KnownBrowsers.contains(packageName)) null else WebDomains.hostOf(webDomain)

    /** True for a page loaded without encryption. */
    val insecure: Boolean get() = webScheme.trim().equals("http", ignoreCase = true)
}

/** The part of a stored login that matching needs. Deliberately without username or password. */
data class LoginRef(val id: String, val urls: List<String>)

/** A stored login that belongs to the page. [downgraded]: saved for https (or without a scheme) but the page is plain http. */
data class WebHit(val id: String, val match: SiteMatch, val downgraded: Boolean)

object LoginMatcher {
    /** Logins saved for [pageDomain], exact host first. Logins of any other site are never returned. */
    fun forWeb(pageDomain: String, pageScheme: String, logins: List<LoginRef>): List<WebHit> {
        val plainPage = pageScheme.trim().equals("http", ignoreCase = true)
        return logins.mapNotNull { login ->
            var best = SiteMatch.NONE
            var savedAsPlain = false
            for (url in login.urls) {
                val m = WebDomains.match(pageDomain, url)
                if (m == SiteMatch.NONE) continue
                if (m == SiteMatch.EXACT || best == SiteMatch.NONE) best = m
                if (WebDomains.schemeOf(url) == "http") savedAsPlain = true
            }
            if (best == SiteMatch.NONE) null else WebHit(login.id, best, downgraded = plainPage && !savedAsPlain)
        }.sortedBy { if (it.match == SiteMatch.EXACT) 0 else 1 }
    }

    /** True when one of [urls] is the same site as [pageDomain]. */
    fun sameSite(pageDomain: String, urls: List<String>): Boolean = urls.any { WebDomains.match(pageDomain, it) != SiteMatch.NONE }
}
