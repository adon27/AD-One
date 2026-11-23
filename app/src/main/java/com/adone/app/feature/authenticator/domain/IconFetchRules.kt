package com.adone.app.feature.authenticator.domain

import java.net.URI
import java.util.Locale

/**
 * Pure rules of the optional online icon: which address may be asked, what the cache file is called and how
 * long a "this site has no usable icon" answer is remembered.
 *
 * Everything is keyed by the service's domain from the built-in table ([IssuerIcons.domainFor]). No function
 * here takes an account name, a secret or a code, so none of them can reach a request, a file name or a log.
 */
object IconFetchRules {
    const val MAX_ICON_BYTES = 200 * 1024
    /** A page is only read this far: icon links are in its head. */
    const val MAX_HTML_BYTES = 200 * 1024
    const val MAX_REDIRECTS = 3
    const val MISS_TTL_MS = 30L * 24 * 60 * 60 * 1000
    /** After a failure that says nothing about the site (offline, timeout, server error): no new try for this long. */
    const val RETRY_AFTER_MS = 10L * 60 * 1000
    const val MAX_CACHE_BYTES = 2L * 1024 * 1024
    /** Icons are stored and shown at most this many pixels wide and high. */
    const val ICON_PX = 96
    /** A picture claiming to be larger than this on a side is not decoded at all. */
    const val MAX_SOURCE_PX = 2048

    private val DOMAIN = Regex("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$")

    /** True for a plain lower-case host name: no port, path, user, upper case or anything that could leave the cache folder. */
    fun validDomain(domain: String): Boolean = domain.length <= 100 && DOMAIN.matches(domain)

    /** File name of the cached icon of [domain], or null when the domain is not a plain host name. */
    fun cacheKey(domain: String): String? = if (validDomain(domain)) "$domain.png" else null

    /** Preference key under which a miss for [domain] is remembered. */
    fun missKey(domain: String): String? = if (validDomain(domain)) "miss_$domain" else null

    /** A miss recorded at [recordedAt] still stops a new request at [now]. A time in the future (clock was changed) does not. */
    fun missStillValid(recordedAt: Long, now: Long): Boolean = recordedAt in 1..now && now - recordedAt < MISS_TTL_MS

    fun faviconUrl(domain: String): String? = if (validDomain(domain)) "https://$domain/favicon.ico" else null
    fun homeUrl(domain: String): String? = if (validDomain(domain)) "https://$domain/" else null

    /** The only hosts a request for [domain] may go to: the domain itself, with or without a leading `www.`. */
    fun allowedHost(domain: String, host: String?): Boolean {
        if (host == null || !validDomain(domain)) return false
        val h = host.lowercase(Locale.ROOT)
        return h == domain || h == "www.$domain" || (domain.startsWith("www.") && h == domain.removePrefix("www."))
    }

    /**
     * [reference] (a redirect's Location or an icon link) resolved against [base], or null unless the result is
     * plain https on the default port to an [allowedHost] of [domain], without user info. The fragment is dropped.
     */
    fun resolveAllowed(domain: String, base: String, reference: String): String? = try {
        val target = URI(base).resolve(URI(reference.trim().replace(" ", "%20"))).normalize()
        val port = target.port
        if (!"https".equals(target.scheme, ignoreCase = true) || target.rawUserInfo != null || (port != -1 && port != 443) ||
            !allowedHost(domain, target.host)
        ) null
        else URI("https", null, target.host.lowercase(Locale.ROOT), -1, target.path?.ifEmpty { "/" } ?: "/", target.query, null).toASCIIString()
    } catch (e: Exception) {
        null
    }

    private val LINK_TAG = Regex("<link\\b[^>]{0,2000}>", RegexOption.IGNORE_CASE)
    private val ATTRIBUTE = Regex("([a-zA-Z-]+)\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s\"'>]+)")
    private val ICON_RELS = setOf("icon", "apple-touch-icon", "apple-touch-icon-precomposed")

    /**
     * The icon a page declares for itself, as an address that passes [resolveAllowed], or null.
     * Icons hosted anywhere else (a CDN, another company) are ignored, and so are SVG icons, which cannot be decoded.
     * Among the rest the smallest one of at least 64 px is preferred, else the largest.
     */
    fun declaredIcon(html: String, domain: String): String? {
        val base = homeUrl(domain) ?: return null
        var best: String? = null
        var bestSize = -1
        for (tag in LINK_TAG.findAll(html.take(MAX_HTML_BYTES))) {
            val attrs = HashMap<String, String>()
            for (m in ATTRIBUTE.findAll(tag.value)) {
                attrs.putIfAbsent(m.groupValues[1].lowercase(Locale.ROOT), m.groupValues[2].trim('"', '\'').trim())
            }
            val rels = attrs["rel"]?.lowercase(Locale.ROOT)?.split(Regex("\\s+")).orEmpty()
            if (rels.none { it in ICON_RELS }) continue
            val href = attrs["href"]?.replace("&amp;", "&") ?: continue
            if (href.isEmpty() || href.startsWith("data:", ignoreCase = true)) continue
            if (attrs["type"].orEmpty().contains("svg", ignoreCase = true) || href.substringBefore('?').endsWith(".svg", ignoreCase = true)) continue
            val url = resolveAllowed(domain, base, href) ?: continue
            val declared = attrs["sizes"]?.lowercase(Locale.ROOT)?.substringBefore('x')?.trim()?.toIntOrNull()
            val size = (declared ?: if (rels.any { it.startsWith("apple") }) 180 else 32).coerceIn(1, 4096)
            val better = when {
                best == null -> true
                bestSize >= 64 -> size in 64 until bestSize
                else -> size > bestSize
            }
            if (better) {
                best = url
                bestSize = size
            }
        }
        return best
    }

    /** Power-of-two downsampling factor that brings a [width] x [height] picture to about [ICON_PX]. */
    fun sampleSize(width: Int, height: Int): Int {
        var sample = 1
        while (maxOf(width, height) / (sample * 2) >= ICON_PX) sample *= 2
        return sample
    }
}
