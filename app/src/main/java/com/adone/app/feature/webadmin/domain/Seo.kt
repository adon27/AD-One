package com.adone.app.feature.webadmin.domain

/** robots.txt rules for one crawler. Longest matching rule wins; on a tie Allow wins. "*" and "$" are supported. */
class Robots(val rules: List<Pair<Boolean, String>>, val sitemaps: List<String>) {
    fun allows(pathAndQuery: String): Boolean {
        val path = if (pathAndQuery.isEmpty()) "/" else pathAndQuery
        var bestLength = -1
        var allowed = true
        for ((allow, pattern) in rules) {
            if (pattern.isEmpty()) continue // "Disallow:" with nothing after it allows everything
            if (!matches(pattern, path)) continue
            val length = pattern.length
            if (length > bestLength || (length == bestLength && allow)) { bestLength = length; allowed = allow }
        }
        return allowed
    }

    companion object {
        const val AGENT = "adone"
        private const val MAX_RULES = 2000

        /** Linear-time wildcard match (no regular expressions, so a hostile pattern cannot blow up). */
        fun matches(pattern: String, path: String): Boolean {
            val anchored = pattern.endsWith("$")
            val p = if (anchored) pattern.dropLast(1) else pattern
            val pieces = p.split('*')
            var pos = 0
            for ((i, piece) in pieces.withIndex()) {
                if (i == 0) {
                    if (!path.startsWith(piece)) return false
                    pos = piece.length
                } else {
                    val at = if (anchored && i == pieces.size - 1) {
                        // The last piece must end the path.
                        val start = path.length - piece.length
                        if (start < pos || !path.endsWith(piece)) return false
                        start
                    } else path.indexOf(piece, pos)
                    if (at < 0) return false
                    pos = at + piece.length
                }
            }
            return if (anchored && pieces.size == 1) path.length == p.length else true
        }

        fun parse(text: String, agent: String = AGENT): Robots {
            val groups = ArrayList<Pair<MutableList<String>, MutableList<Pair<Boolean, String>>>>()
            val sitemaps = ArrayList<String>()
            var agents: MutableList<String>? = null
            var rules: MutableList<Pair<Boolean, String>>? = null
            var lastWasAgent = false
            var count = 0
            for (raw in text.lineSequence()) {
                val line = raw.substringBefore('#').trim()
                val colon = line.indexOf(':')
                if (colon <= 0) continue
                val key = line.substring(0, colon).trim().lowercase()
                val value = line.substring(colon + 1).trim()
                when (key) {
                    "user-agent" -> {
                        // Consecutive User-agent lines share one group; any other line in between starts a new one.
                        var current: MutableList<String>? = if (lastWasAgent) agents else null
                        if (current == null) {
                            val fresh = ArrayList<String>()
                            val freshRules = ArrayList<Pair<Boolean, String>>()
                            groups.add(Pair(fresh, freshRules))
                            agents = fresh
                            rules = freshRules
                            current = fresh
                        }
                        current.add(value.lowercase())
                        lastWasAgent = true
                    }
                    "allow", "disallow" -> {
                        lastWasAgent = false
                        val target = rules
                        if (target != null && count++ < MAX_RULES) target.add((key == "allow") to value.take(500))
                    }
                    "sitemap" -> { if (sitemaps.size < 50 && value.isNotEmpty()) sitemaps.add(value.take(500)) }
                    else -> lastWasAgent = false
                }
            }
            // The group naming this crawler wins over the "*" group; several groups for the same name are merged.
            val own = groups.filter { g -> g.first.any { it != "*" && it.isNotEmpty() && agent.contains(it) } }
            val chosen = own.ifEmpty { groups.filter { "*" in it.first } }
            return Robots(chosen.flatMap { it.second }, sitemaps)
        }

        val ALLOW_ALL = Robots(emptyList(), emptyList())
    }
}

/** On-page SEO audit. Every finding carries one line saying how to fix it. */
object Seo {
    class Input(
        val url: String,
        val finalUrl: String,
        val status: Int,
        val redirects: Int,
        val headers: HeaderSet,
        val html: String,
        /** Bytes of the HTML as sent (after compression) and after decoding. */
        val wireBytes: Long,
        val decodedBytes: Long,
        val truncated: Boolean,
        /** Null = could not be fetched at all (network problem), so nothing is claimed. */
        val robotsFound: Boolean?,
        val robotsBlocksPage: Boolean,
        val sitemapFound: Boolean?,
        val sitemapsInRobots: Int,
        val httpRedirectsToHttps: Boolean?,
    )

    fun audit(input: Input): List<Finding> {
        val f = Html.facts(input.html)
        val out = ArrayList<Finding>()
        val page = WebUrls.parse(input.finalUrl)

        if (input.status !in 200..299) out += Finding(Level.FAIL, "Page answers HTTP ${input.status}", "Search engines only index pages that answer 200.", "Make the address return 200, or redirect it permanently to the page that does.")

        // Title
        val title = f.title.orEmpty()
        out += when {
            title.isEmpty() -> Finding(Level.FAIL, "Title missing", "", "Add a unique <title> of 30 to 60 characters describing the page.")
            title.length < 15 -> Finding(Level.WARN, "Title is very short (${title.length} characters)", title, "Aim for 30 to 60 characters with the page's main topic first.")
            title.length > 65 -> Finding(Level.WARN, "Title is long (${title.length} characters)", title.take(120), "Keep it under about 60 characters so it is not cut off in results.")
            else -> Finding(Level.PASS, "Title (${title.length} characters)", title)
        }
        if (f.titleCount > 1) out += Finding(Level.WARN, "${f.titleCount} <title> tags", "", "Keep exactly one <title> in the <head>.")

        // Description
        val d = f.metaDescription.orEmpty()
        out += when {
            d.isEmpty() -> Finding(Level.WARN, "Meta description missing", "", "Add <meta name=\"description\" content=\"…\"> of 70 to 160 characters.")
            d.length < 50 -> Finding(Level.WARN, "Meta description is short (${d.length} characters)", d, "Aim for 70 to 160 characters that say what the visitor gets.")
            d.length > 170 -> Finding(Level.WARN, "Meta description is long (${d.length} characters)", d.take(200), "Keep it under about 160 characters.")
            else -> Finding(Level.PASS, "Meta description (${d.length} characters)", d)
        }

        // Headings
        out += when (f.h1Count) {
            0 -> Finding(Level.FAIL, "No <h1> heading", "", "Give the page one <h1> that states its topic.")
            1 -> Finding(Level.PASS, "One <h1> heading")
            else -> Finding(Level.WARN, "${f.h1Count} <h1> headings", "", "Use a single <h1>; make the others <h2>.")
        }
        val skip = headingSkip(f.headings)
        if (f.headings.isNotEmpty()) {
            out += when {
                f.headings.first() != 1 -> Finding(Level.WARN, "First heading is <h${f.headings.first()}>, not <h1>", "", "Start the page's outline with the <h1>.")
                skip != null -> Finding(Level.WARN, "Heading levels skip from <h${skip.first}> to <h${skip.second}>", "", "Do not skip levels going down: after <h${skip.first}> use <h${skip.first + 1}>.")
                else -> Finding(Level.PASS, "Heading order", "${f.headings.size} headings, no skipped levels")
            }
        }

        // Canonical
        val canonical = f.canonical?.let { WebUrls.resolve(input.finalUrl, it) }
        out += when {
            f.canonical.isNullOrBlank() -> Finding(Level.WARN, "Canonical link missing", "", "Add <link rel=\"canonical\" href=\"${input.finalUrl.take(120)}\">.")
            canonical == null -> Finding(Level.FAIL, "Canonical link is not a valid address", f.canonical.take(160), "Use the page's full https:// address.")
            page != null && WebUrls.parse(canonical)?.host?.let { WebUrls.sameSite(it, page.host) } == false ->
                Finding(Level.WARN, "Canonical points to another site", canonical.take(160), "Point the canonical at this page unless the other address really is the original.")
            else -> Finding(Level.PASS, "Canonical link", canonical.take(160))
        }

        // Robots
        val robotsMeta = (f.robotsMeta.orEmpty() + " " + (input.headers.joined("X-Robots-Tag") ?: "")).lowercase()
        out += when {
            robotsMeta.contains("noindex") -> Finding(Level.FAIL, "Page asks not to be indexed", robotsMeta.trim().take(120), "Remove \"noindex\" from the robots meta tag / X-Robots-Tag header if this page should appear in search.")
            robotsMeta.contains("nofollow") -> Finding(Level.WARN, "Links on this page are marked nofollow", robotsMeta.trim().take(120), "Remove \"nofollow\" unless that is intended.")
            else -> Finding(Level.PASS, "Indexing allowed by robots meta", f.robotsMeta?.take(80) ?: "No robots meta tag (the default is index, follow)")
        }
        when (input.robotsFound) {
            true -> out += if (input.robotsBlocksPage) Finding(Level.FAIL, "robots.txt blocks this page", "A Disallow rule for all crawlers matches this address.", "Remove or narrow the Disallow rule.")
            else Finding(Level.PASS, "robots.txt found", if (input.sitemapsInRobots > 0) "Lists ${input.sitemapsInRobots} sitemap${if (input.sitemapsInRobots == 1) "" else "s"}" else "No Sitemap: line")
            false -> out += Finding(Level.WARN, "robots.txt not found", "", "Add /robots.txt, even if it only names your sitemap.")
            null -> out += Finding(Level.INFO, "robots.txt could not be checked")
        }
        when (input.sitemapFound) {
            true -> out += Finding(Level.PASS, "Sitemap found")
            false -> out += Finding(Level.WARN, "sitemap.xml not found", "Looked at /sitemap.xml and at the Sitemap: lines of robots.txt.", "Publish a sitemap and name it in robots.txt with a \"Sitemap:\" line.")
            null -> out += Finding(Level.INFO, "Sitemap could not be checked")
        }

        // Language, viewport
        out += if (f.lang.isNullOrBlank()) Finding(Level.WARN, "Language not declared", "", "Add lang to the root element, e.g. <html lang=\"en\">.")
        else Finding(Level.PASS, "Language declared", f.lang)
        out += when {
            f.viewport.isNullOrBlank() -> Finding(Level.FAIL, "Viewport meta tag missing", "Phones will show the desktop layout zoomed out.", "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
            !f.viewport.lowercase().contains("width=device-width") -> Finding(Level.WARN, "Viewport does not use device width", f.viewport.take(120), "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
            f.viewport.lowercase().replace(" ", "").let { it.contains("user-scalable=no") || it.contains("maximum-scale=1") } ->
                Finding(Level.WARN, "Viewport blocks zooming", f.viewport.take(120), "Remove user-scalable=no / maximum-scale so visitors can zoom.")
            else -> Finding(Level.PASS, "Viewport", f.viewport.take(120))
        }

        // Social tags
        val ogMissing = listOf("og:title", "og:description", "og:image").filter { f.og[it].isNullOrBlank() }
        out += if (ogMissing.isEmpty()) Finding(Level.PASS, "Open Graph tags", "${f.og.size} tags")
        else Finding(Level.WARN, "Open Graph tags missing: ${ogMissing.joinToString(", ")}", "Shared links will show without a proper title, text or picture.", "Add <meta property=\"og:title\">, og:description, og:image and og:url.")
        out += if (!f.twitter["twitter:card"].isNullOrBlank()) Finding(Level.PASS, "Twitter card", f.twitter["twitter:card"].orEmpty())
        else Finding(Level.WARN, "Twitter card tag missing", "", "<meta name=\"twitter:card\" content=\"summary_large_image\">")

        // Images
        if (f.images > 0) {
            val missing = f.images - f.imagesWithAlt
            val pct = f.imagesWithAlt * 100 / f.images
            out += when {
                missing == 0 -> Finding(Level.PASS, "All ${f.images} images have alt text attributes")
                pct >= 80 -> Finding(Level.WARN, "$missing of ${f.images} images have no alt attribute", "Coverage $pct%", "Describe each image in alt=\"…\"; use alt=\"\" for purely decorative ones.")
                else -> Finding(Level.FAIL, "$missing of ${f.images} images have no alt attribute", "Coverage $pct%", "Describe each image in alt=\"…\"; use alt=\"\" for purely decorative ones.")
            }
        } else out += Finding(Level.INFO, "No images on the page")

        // Links
        var internal = 0; var external = 0
        if (page != null) Html.links(f, input.finalUrl).filter { it.kind == LinkKind.A }.forEach { l ->
            val h = WebUrls.parse(l.url)?.host
            if (h != null && WebUrls.sameSite(h, page.host)) internal++ else external++
        }
        out += Finding(if (internal == 0) Level.WARN else Level.INFO, "$internal internal and $external external links", "", if (internal == 0) "Link to your other pages so crawlers and visitors can reach them." else "")

        // Structured data
        out += if (f.jsonLd > 0) Finding(Level.PASS, "Structured data present", "${f.jsonLd} JSON-LD block${if (f.jsonLd == 1) "" else "s"}")
        else Finding(Level.WARN, "No structured data (JSON-LD)", "", "Add a <script type=\"application/ld+json\"> block describing the page (Organization, Article, Product …).")

        // Transport
        out += if (page?.https == true) Finding(Level.PASS, "Served over HTTPS") else Finding(Level.FAIL, "Not served over HTTPS", "", "Serve the site over HTTPS.")
        when (input.httpRedirectsToHttps) {
            true -> out += Finding(Level.PASS, "http:// redirects to https://")
            false -> out += Finding(Level.FAIL, "http:// does not redirect to https://", "", "Add a permanent (301) redirect from http:// to https://.")
            null -> Unit
        }
        if (input.redirects > 1) out += Finding(Level.WARN, "${input.redirects} redirects before the page", "", "Link and redirect straight to the final address.")

        // Weight
        val kb = input.decodedBytes / 1024
        val requests = f.scripts + f.stylesheets + f.images + f.iframes
        out += Finding(
            when { input.truncated -> Level.FAIL; input.decodedBytes > 500 * 1024 -> Level.WARN; else -> Level.PASS },
            "HTML weight: $kb KB" + (if (input.truncated) " or more (stopped reading at 2 MB)" else ""),
            "Sent as ${input.wireBytes / 1024} KB. The HTML itself asks for $requests more files: ${f.scripts} scripts, ${f.stylesheets} stylesheets, ${f.images} images, ${f.iframes} frames.",
            if (input.decodedBytes > 500 * 1024) "Trim inline scripts, styles and data from the HTML." else "",
        )
        if (requests > 80) out += Finding(Level.WARN, "$requests files referenced by the HTML", "", "Combine, defer or lazy-load scripts and images.")

        // Compression and caching
        val encoding = input.headers.first("Content-Encoding")?.lowercase()
        out += when {
            encoding != null && (encoding.contains("gzip") || encoding.contains("br") || encoding.contains("zstd") || encoding.contains("deflate")) -> Finding(Level.PASS, "Compression", "Content-Encoding: $encoding")
            input.decodedBytes < 1024 -> Finding(Level.INFO, "Not compressed (the page is tiny)")
            else -> Finding(Level.WARN, "HTML is not compressed", "The request offered gzip and the answer came back plain.", "Turn on gzip or Brotli for text responses.")
        }
        val cache = input.headers.joined("Cache-Control")
        out += when {
            cache != null -> Finding(Level.PASS, "Cache-Control", cache.take(120))
            input.headers.has("ETag") || input.headers.has("Last-Modified") -> Finding(Level.PASS, "Validators present", "ETag / Last-Modified without Cache-Control")
            else -> Finding(Level.WARN, "No cache headers", "", "Send Cache-Control (and an ETag) so browsers can reuse the page.")
        }
        return out
    }

    /** First place where headings jump down more than one level (h2 straight to h4), as from/to; null when in order. */
    fun headingSkip(levels: List<Int>): Pair<Int, Int>? {
        for (i in 1 until levels.size) if (levels[i] > levels[i - 1] + 1) return levels[i - 1] to levels[i]
        return null
    }
}
