package com.adone.app.feature.webadmin.domain

/** A product and version a server told us about itself, e.g. "nginx" "1.18.0". */
data class Disclosed(val product: String, val version: String, val source: String)

class CookieFlags(val name: String, val secure: Boolean, val httpOnly: Boolean, val sameSite: String?)

/**
 * Security header analysis. Every rule is written out here; nothing is copied from a third-party grading
 * scheme. Input is only what one ordinary GET returned.
 */
object SecurityHeaders {
    /** Headers whose disappearance the background check reports. */
    val WATCHED = listOf(
        "strict-transport-security", "content-security-policy", "x-frame-options", "x-content-type-options",
        "referrer-policy", "permissions-policy",
    )

    fun present(headers: HeaderSet): List<String> = WATCHED.filter { headers.has(it) }

    /** Watched headers that were there before and are gone now. */
    fun removed(before: List<String>, now: List<String>): List<String> = before.filter { it in WATCHED && it !in now }

    const val HSTS_LINE = "Strict-Transport-Security: max-age=31536000; includeSubDomains"
    private const val SIX_MONTHS = 15_552_000L

    class Hsts(val maxAge: Long?, val includeSubDomains: Boolean, val preload: Boolean)

    fun parseHsts(value: String): Hsts {
        var maxAge: Long? = null; var sub = false; var preload = false
        value.split(';').map { it.trim() }.forEach { d ->
            val lower = d.lowercase()
            when {
                lower.startsWith("max-age") -> maxAge = d.substringAfter('=', "").trim().trim('"').toLongOrNull()
                lower == "includesubdomains" -> sub = true
                lower == "preload" -> preload = true
            }
        }
        return Hsts(maxAge, sub, preload)
    }

    /** CSP as directive name (lower case) to its source list. A repeated directive keeps its first value, as browsers do. */
    fun parseCsp(value: String): Map<String, List<String>> {
        val out = LinkedHashMap<String, List<String>>()
        value.split(';').forEach { part ->
            val words = part.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.isNotEmpty()) out.putIfAbsent(words[0].lowercase(), words.drop(1))
        }
        return out
    }

    fun parseCookie(line: String): CookieFlags? {
        val parts = line.split(';')
        val name = parts.firstOrNull()?.substringBefore('=')?.trim().orEmpty()
        if (name.isEmpty()) return null
        var secure = false; var httpOnly = false; var sameSite: String? = null
        parts.drop(1).forEach { p ->
            val k = p.substringBefore('=').trim().lowercase()
            when (k) {
                "secure" -> secure = true
                "httponly" -> httpOnly = true
                "samesite" -> sameSite = p.substringAfter('=', "").trim().lowercase()
            }
        }
        // The value is deliberately not kept: a session cookie is a credential.
        return CookieFlags(name.take(60), secure, httpOnly, sameSite)
    }

    private val PRODUCT = Regex("([A-Za-z][A-Za-z0-9_.+-]*)/(\\d+(?:\\.\\d+)*[a-z]?)")

    fun disclosed(headers: HeaderSet): List<Disclosed> {
        val out = ArrayList<Disclosed>()
        for (h in listOf("Server", "X-Powered-By", "X-AspNet-Version", "X-AspNetMvc-Version", "X-Generator")) {
            for (v in headers.values(h)) {
                val text = v.take(300)
                if (h.startsWith("X-AspNet") && text.firstOrNull()?.isDigit() == true) { out.add(Disclosed(if (h == "X-AspNet-Version") "ASP.NET" else "ASP.NET MVC", text.trim(), h)); continue }
                PRODUCT.findAll(text).take(8).forEach { m -> out.add(Disclosed(m.groupValues[1], m.groupValues[2], h)) }
            }
        }
        return out.distinct()
    }

    /**
     * Branches that no longer receive security fixes from their own project. Kept deliberately small: only
     * entries that are certain. A Linux distribution may still patch an old branch under the same version
     * number, which is why every hit is worded "appears end-of-life, verify".
     */
    fun endOfLife(d: Disclosed): String? {
        val v = d.version.split('.').map { it.takeWhile { c -> c.isDigit() }.toIntOrNull() ?: 0 }
        val major = v.getOrElse(0) { 0 }; val minor = v.getOrElse(1) { 0 }
        return when (d.product.lowercase()) {
            "php" -> if (major < 8 || (major == 8 && minor < 2)) "PHP ${d.version}: branches before 8.2 are no longer supported" else null
            "apache" -> if (major < 2 || (major == 2 && minor < 4)) "Apache httpd ${d.version}: the 2.2 branch and older are no longer supported" else null
            "nginx" -> if (major < 1 || (major == 1 && minor < 20)) "nginx ${d.version}: branches before 1.20 are no longer supported" else null
            "openssl" -> if (major < 3) "OpenSSL ${d.version}: the 1.0 and 1.1 branches are no longer supported" else null
            "microsoft-iis" -> if (major < 10) "IIS ${d.version} belongs to a Windows Server release that is out of support" else null
            else -> null
        }
    }

    class Input(
        val headers: HeaderSet,
        val https: Boolean,
        /** Null when it was not tested. */
        val httpRedirectsToHttps: Boolean? = null,
        val facts: PageFacts? = null,
        val pageUrl: String = "",
    )

    fun analyse(input: Input): List<Finding> {
        val h = input.headers
        val out = ArrayList<Finding>()

        // Transport
        if (!input.https) {
            out += Finding(Level.FAIL, "Page served over plain HTTP", "Anyone on the network path can read and change it.", "Serve the site over HTTPS and redirect http:// to https://.")
        }
        when (input.httpRedirectsToHttps) {
            true -> out += Finding(Level.PASS, "http:// redirects to https://")
            false -> out += Finding(Level.FAIL, "http:// does not redirect to https://", "The plain-HTTP address answers without sending visitors to the secure site.", "Add a permanent (301) redirect from http:// to https:// for every path.")
            null -> Unit
        }

        // HSTS
        val hsts = h.first("Strict-Transport-Security")
        if (hsts == null) {
            if (input.https) out += Finding(Level.FAIL, "Strict-Transport-Security missing", "Browsers may still try plain HTTP first.", HSTS_LINE)
        } else {
            val p = parseHsts(hsts)
            val age = p.maxAge
            val detail = "max-age=${age ?: "?"}" + (if (p.includeSubDomains) ", includeSubDomains" else "") + (if (p.preload) ", preload" else "")
            when {
                age == null -> out += Finding(Level.FAIL, "Strict-Transport-Security has no valid max-age", hsts.take(200), HSTS_LINE)
                age == 0L -> out += Finding(Level.FAIL, "Strict-Transport-Security is switched off (max-age=0)", detail, HSTS_LINE)
                age < SIX_MONTHS -> out += Finding(Level.WARN, "Strict-Transport-Security max-age is short", "$detail (under six months)", HSTS_LINE)
                !p.includeSubDomains -> out += Finding(Level.WARN, "Strict-Transport-Security without includeSubDomains", detail, HSTS_LINE)
                else -> out += Finding(Level.PASS, "Strict-Transport-Security", detail)
            }
            if (p.preload && (age == null || age < 31_536_000L || !p.includeSubDomains)) {
                out += Finding(Level.WARN, "HSTS preload asked for but not eligible", "Preload needs max-age of at least one year and includeSubDomains.", "$HSTS_LINE; preload")
            }
        }

        // CSP
        val cspValues = h.values("Content-Security-Policy")
        val cspReportOnly = h.has("Content-Security-Policy-Report-Only")
        var frameAncestors = false
        if (cspValues.isEmpty()) {
            out += Finding(
                Level.FAIL, if (cspReportOnly) "Content-Security-Policy is report-only" else "Content-Security-Policy missing",
                if (cspReportOnly) "A report-only policy records violations but blocks nothing." else "Nothing limits where scripts may be loaded from, so an injected script runs freely.",
                "Content-Security-Policy: default-src 'self'; object-src 'none'; base-uri 'self'; frame-ancestors 'self'",
            )
        } else {
            val csp = parseCsp(cspValues.joinToString("; "))
            frameAncestors = csp.containsKey("frame-ancestors")
            val script = csp["script-src"] ?: csp["default-src"]
            val problems = ArrayList<String>()
            if (script == null) problems += "no script-src or default-src, so scripts are not restricted"
            else {
                val lower = script.map { it.lowercase() }
                // 'unsafe-inline' is ignored by browsers when a nonce or hash is present, so it is only flagged without one.
                val hasNonce = lower.any { it.startsWith("'nonce-") || it.startsWith("'sha256-") || it.startsWith("'sha384-") || it.startsWith("'sha512-") || it == "'strict-dynamic'" }
                if ("'unsafe-inline'" in lower && !hasNonce) problems += "'unsafe-inline' in script sources"
                if ("'unsafe-eval'" in lower) problems += "'unsafe-eval' in script sources"
                if (lower.any { it == "*" || it == "http:" || it == "https:" || it == "data:" }) problems += "wildcard or scheme-wide script source (${lower.filter { it == "*" || it == "http:" || it == "https:" || it == "data:" }.joinToString(" ")})"
            }
            if (!csp.containsKey("object-src") && csp["default-src"]?.map { it.lowercase() }?.let { it == listOf("'none'") || it == listOf("'self'") } != true) problems += "object-src not restricted"
            if (!csp.containsKey("base-uri")) problems += "base-uri not set"
            if (problems.isEmpty()) out += Finding(Level.PASS, "Content-Security-Policy", "${csp.size} directives, no unsafe script sources")
            else out += Finding(
                Level.WARN, "Content-Security-Policy is weak", problems.joinToString("; "),
                "Remove 'unsafe-inline' / 'unsafe-eval' and wildcards; use nonces or hashes, and add object-src 'none'; base-uri 'self'.",
            )
        }

        // Framing
        val xfo = h.first("X-Frame-Options")?.trim()?.lowercase()
        when {
            frameAncestors -> out += Finding(Level.PASS, "Framing restricted", "CSP frame-ancestors is set")
            xfo == "deny" || xfo == "sameorigin" -> out += Finding(Level.PASS, "Framing restricted", "X-Frame-Options: $xfo")
            xfo != null -> out += Finding(Level.WARN, "X-Frame-Options has an unsupported value", xfo.take(80), "X-Frame-Options: SAMEORIGIN")
            else -> out += Finding(Level.FAIL, "Framing not restricted", "Another site can show this one inside a frame (clickjacking).", "X-Frame-Options: SAMEORIGIN   (or CSP frame-ancestors 'self')")
        }

        // MIME sniffing
        val xcto = h.first("X-Content-Type-Options")?.trim()?.lowercase()
        out += if (xcto == "nosniff") Finding(Level.PASS, "X-Content-Type-Options", "nosniff")
        else Finding(Level.FAIL, "X-Content-Type-Options missing", "Browsers may guess a file's type and run it as script.", "X-Content-Type-Options: nosniff")

        // Referrer
        val referrer = h.joined("Referrer-Policy")?.lowercase()
        val lastPolicy = referrer?.split(',')?.map { it.trim() }?.lastOrNull { it.isNotEmpty() }
        out += when {
            lastPolicy == null -> Finding(Level.WARN, "Referrer-Policy missing", "The browser default applies; set it explicitly.", "Referrer-Policy: strict-origin-when-cross-origin")
            lastPolicy == "unsafe-url" || lastPolicy == "no-referrer-when-downgrade" -> Finding(Level.WARN, "Referrer-Policy leaks full addresses", lastPolicy, "Referrer-Policy: strict-origin-when-cross-origin")
            else -> Finding(Level.PASS, "Referrer-Policy", lastPolicy)
        }

        // Permissions
        out += if (h.has("Permissions-Policy")) Finding(Level.PASS, "Permissions-Policy", h.first("Permissions-Policy").orEmpty().take(120))
        else Finding(Level.WARN, "Permissions-Policy missing", "Camera, microphone, location and similar features are not switched off for embedded content.", "Permissions-Policy: camera=(), microphone=(), geolocation=()")

        // Cross-origin isolation
        val coop = h.first("Cross-Origin-Opener-Policy"); val coep = h.first("Cross-Origin-Embedder-Policy"); val corp = h.first("Cross-Origin-Resource-Policy")
        out += if (coop != null) Finding(Level.PASS, "Cross-Origin-Opener-Policy", coop.take(80))
        else Finding(Level.WARN, "Cross-Origin-Opener-Policy missing", "Windows this page opens (or is opened by) can keep a reference to it.", "Cross-Origin-Opener-Policy: same-origin")
        out += Finding(Level.INFO, "Cross-Origin-Embedder-Policy", coep?.take(80) ?: "Not set. Only needed for cross-origin isolation (SharedArrayBuffer).", if (coep == null) "Cross-Origin-Embedder-Policy: require-corp" else "")
        out += Finding(Level.INFO, "Cross-Origin-Resource-Policy", corp?.take(80) ?: "Not set. Limits which sites may embed this site's files.", if (corp == null) "Cross-Origin-Resource-Policy: same-site" else "")

        // Cookies
        val cookies = h.values("Set-Cookie").mapNotNull { parseCookie(it) }
        cookies.take(12).forEach { c ->
            val missing = ArrayList<String>()
            if (input.https && !c.secure) missing += "Secure"
            if (!c.httpOnly) missing += "HttpOnly"
            if (c.sameSite.isNullOrEmpty()) missing += "SameSite"
            val noneWithoutSecure = c.sameSite == "none" && !c.secure
            out += when {
                noneWithoutSecure -> Finding(Level.FAIL, "Cookie ${c.name}: SameSite=None without Secure", "Browsers reject this combination.", "Set-Cookie: ${c.name}=…; Secure; HttpOnly; SameSite=Lax")
                missing.isEmpty() -> Finding(Level.PASS, "Cookie ${c.name}", "Secure, HttpOnly, SameSite=${c.sameSite}")
                else -> Finding(
                    if ("Secure" in missing) Level.FAIL else Level.WARN, "Cookie ${c.name}: missing ${missing.joinToString(", ")}",
                    if ("HttpOnly" in missing) "Without HttpOnly a script can read it; that is fine only for cookies scripts must read." else "",
                    "Set-Cookie: ${c.name}=…; Secure; HttpOnly; SameSite=Lax",
                )
            }
        }
        if (cookies.size > 12) out += Finding(Level.INFO, "${cookies.size - 12} more cookies not listed")

        // Version disclosure
        val disclosed = disclosed(h)
        if (disclosed.isEmpty()) {
            val server = h.first("Server")
            out += Finding(Level.PASS, "No software versions disclosed", if (server != null) "Server: ${server.take(60)}" else "")
        } else {
            out += Finding(
                Level.WARN, "Software versions disclosed", disclosed.joinToString { "${it.product}/${it.version} (${it.source})" },
                "Hide version numbers (nginx: server_tokens off; Apache: ServerTokens Prod, ServerSignature Off; PHP: expose_php = Off).",
            )
            disclosed.mapNotNull { endOfLife(it) }.distinct().forEach { eol ->
                out += Finding(Level.FAIL, "Appears end-of-life, verify", eol, "Upgrade to a supported branch, or confirm your distribution still patches this one.")
            }
        }

        // Mixed content
        val facts = input.facts
        if (facts != null && input.https) {
            val insecure = mixedContent(facts)
            out += if (insecure.isEmpty()) Finding(Level.PASS, "No mixed content found in the HTML")
            else Finding(
                Level.FAIL, "Mixed content: ${insecure.size} resource${if (insecure.size == 1) "" else "s"} loaded over http://",
                insecure.take(5).joinToString("\n") { it.take(160) }, "Load every script, stylesheet, image and frame over https://.",
            )
        }
        return out
    }

    /** Sub-resources an https page loads over plain http (links the visitor merely clicks do not count). */
    fun mixedContent(facts: PageFacts): List<String> = facts.links.filter { l ->
        val active = l.kind == LinkKind.SCRIPT || l.kind == LinkKind.IMG || l.kind == LinkKind.IFRAME ||
            (l.kind == LinkKind.LINK && (l.rel.contains("stylesheet") || l.rel.contains("icon") || l.rel.contains("preload")))
        active && l.href.trim().startsWith("http://", ignoreCase = true)
    }.map { it.href }.distinct()

    /** 0..100 summary of the header findings: a pass counts 2, a warning 1, a failure 0; facts are not counted. */
    fun score(findings: List<Finding>): Int {
        var points = 0; var rated = 0
        for (f in findings) {
            if (f.level == Level.INFO) continue
            rated++
            if (f.level == Level.PASS) points += 2 else if (f.level == Level.WARN) points += 1
        }
        return if (rated == 0) 0 else points * 100 / (rated * 2)
    }
}
