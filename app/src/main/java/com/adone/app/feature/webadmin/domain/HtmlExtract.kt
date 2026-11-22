package com.adone.app.feature.webadmin.domain

/** One tag as written in the page. [inner] is the raw content of script / style / title / textarea elements. */
class HtmlTag(val name: String, val attrs: Map<String, String>, val closing: Boolean, val inner: String = "")

enum class LinkKind { A, IMG, LINK, SCRIPT, IFRAME }

class RawLink(val kind: LinkKind, val href: String, val rel: String = "")
data class PageLink(val url: String, val kind: LinkKind)

/** What the SEO audit, the link checker and the header analysis need from a page, collected in one pass. */
class PageFacts(
    val title: String?,
    val titleCount: Int,
    val metaDescription: String?,
    val headings: List<Int>,
    val canonical: String?,
    val robotsMeta: String?,
    val lang: String?,
    val viewport: String?,
    val og: Map<String, String>,
    val twitter: Map<String, String>,
    val images: Int,
    val imagesWithAlt: Int,
    val jsonLd: Int,
    val baseHref: String?,
    val generator: String?,
    val links: List<RawLink>,
    val scripts: Int,
    val stylesheets: Int,
    val iframes: Int,
) {
    val h1Count: Int get() = headings.count { it == 1 }
}

/**
 * A tolerant, hand-written HTML reader. It is not a browser parser: it finds tags and their attributes in
 * whatever the server sent (unclosed quotes, stray "<", missing end tags) in one linear pass, and never
 * recurses, so a hostile page cannot make it slow or overflow the stack.
 */
object Html {
    private const val MAX_ATTR = 4000
    private const val MAX_ATTRS_PER_TAG = 200
    private const val MAX_INNER = 200_000
    private const val MAX_LINKS = 5000
    private val RAW_TEXT = setOf("script", "style", "textarea", "title")
    private val BLOCK = setOf(
        "p", "div", "br", "li", "tr", "h1", "h2", "h3", "h4", "h5", "h6", "section", "article", "header", "footer", "main", "nav",
        "aside", "table", "ul", "ol", "dl", "dt", "dd", "blockquote", "pre", "hr", "form", "option", "figure", "figcaption", "address",
    )

    fun scan(html: String, onText: (String) -> Unit = {}, onTag: (HtmlTag) -> Unit) {
        val n = html.length
        var i = 0
        while (i < n) {
            val lt = html.indexOf('<', i)
            if (lt < 0) { onText(html.substring(i)); break }
            if (lt > i) onText(html.substring(i, lt))
            if (html.startsWith("<!--", lt)) {
                val e = html.indexOf("-->", lt + 4)
                i = if (e < 0) n else e + 3
                continue
            }
            if (lt + 1 < n && (html[lt + 1] == '!' || html[lt + 1] == '?')) {
                val e = html.indexOf('>', lt)
                i = if (e < 0) n else e + 1
                continue
            }
            var p = lt + 1
            val closing = p < n && html[p] == '/'
            if (closing) p++
            if (p >= n || !isAsciiLetter(html[p])) { onText("<"); i = lt + 1; continue } // a literal "<" in text
            val nameStart = p
            while (p < n && (html[p].isLetterOrDigit() || html[p] == '-' || html[p] == ':')) p++
            val name = html.substring(nameStart, p).lowercase()
            val attrs = LinkedHashMap<String, String>()
            var guard = 0
            while (p < n && html[p] != '>' && guard++ < MAX_ATTRS_PER_TAG) {
                while (p < n && (html[p].isWhitespace() || html[p] == '/')) p++
                if (p >= n || html[p] == '>') break
                val before = p
                while (p < n && !html[p].isWhitespace() && html[p] != '=' && html[p] != '>' && html[p] != '/') p++
                val attr = html.substring(before, p).lowercase()
                while (p < n && html[p].isWhitespace()) p++
                var value = ""
                if (p < n && html[p] == '=') {
                    p++
                    while (p < n && html[p].isWhitespace()) p++
                    if (p < n && (html[p] == '"' || html[p] == '\'')) {
                        val e = html.indexOf(html[p], p + 1)
                        if (e < 0) { value = html.substring(p + 1, minOf(n, p + 1 + MAX_ATTR)); p = n }
                        else { value = html.substring(p + 1, minOf(e, p + 1 + MAX_ATTR)); p = e + 1 }
                    } else {
                        val vs = p
                        while (p < n && !html[p].isWhitespace() && html[p] != '>') p++
                        value = html.substring(vs, minOf(p, vs + MAX_ATTR))
                    }
                }
                if (attr.isNotEmpty() && !attrs.containsKey(attr)) attrs[attr] = decodeEntities(value)
                if (p == before) p++ // nothing was consumed: step over the character so the loop always ends
            }
            val gt = if (p >= n) -1 else html.indexOf('>', p)
            var end = if (gt < 0) n else gt + 1
            var inner = ""
            if (!closing && name in RAW_TEXT) {
                val close = html.indexOf("</$name", end, ignoreCase = true)
                val stop = if (close < 0) n else close
                inner = html.substring(end, minOf(stop, end + MAX_INNER))
                end = stop
            }
            onTag(HtmlTag(name, attrs, closing, inner))
            i = end
        }
    }

    private fun isAsciiLetter(c: Char) = c in 'a'..'z' || c in 'A'..'Z'

    fun decodeEntities(s: String): String {
        if (s.indexOf('&') < 0) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '&') {
                val semi = s.indexOf(';', i + 1)
                if (semi in (i + 2)..(i + 10)) {
                    val name = s.substring(i + 1, semi)
                    val rep: String? = when {
                        name == "amp" -> "&"; name == "lt" -> "<"; name == "gt" -> ">"; name == "quot" -> "\""
                        name == "apos" -> "'"; name == "nbsp" -> " "
                        name.startsWith("#x") || name.startsWith("#X") -> name.substring(2).toIntOrNull(16)?.let(::codePoint)
                        name.startsWith("#") -> name.substring(1).toIntOrNull()?.let(::codePoint)
                        else -> null
                    }
                    if (rep != null) { sb.append(rep); i = semi + 1; continue }
                }
            }
            sb.append(c)
            i++
        }
        return sb.toString()
    }

    private fun codePoint(cp: Int): String? = if (cp in 1..0x10FFFF && cp !in 0xD800..0xDFFF) String(Character.toChars(cp)) else null

    fun facts(html: String): PageFacts {
        var title: String? = null; var titleCount = 0; var description: String? = null
        val headings = ArrayList<Int>()
        var canonical: String? = null; var robots: String? = null; var lang: String? = null; var viewport: String? = null
        val og = LinkedHashMap<String, String>(); val twitter = LinkedHashMap<String, String>()
        var images = 0; var withAlt = 0; var jsonLd = 0; var base: String? = null; var generator: String? = null
        val links = ArrayList<RawLink>()
        var scripts = 0; var sheets = 0; var iframes = 0
        fun add(kind: LinkKind, href: String?, rel: String = "") {
            if (!href.isNullOrBlank() && links.size < MAX_LINKS) links.add(RawLink(kind, href.trim(), rel))
        }
        scan(html) { t ->
            if (t.closing) return@scan
            when (t.name) {
                "html" -> if (lang == null) lang = t.attrs["lang"]?.trim()?.takeIf { it.isNotEmpty() }
                "title" -> { titleCount++; if (title == null) title = collapse(decodeEntities(t.inner)) }
                "base" -> if (base == null) base = t.attrs["href"]?.trim()?.takeIf { it.isNotEmpty() }
                "meta" -> {
                    val name = (t.attrs["name"] ?: "").trim().lowercase()
                    val property = (t.attrs["property"] ?: "").trim().lowercase()
                    val content = collapse(t.attrs["content"] ?: "")
                    when {
                        name == "description" && description == null -> description = content
                        name == "robots" && robots == null -> robots = content
                        name == "viewport" && viewport == null -> viewport = content
                        name == "generator" && generator == null -> generator = content
                        property.startsWith("og:") || name.startsWith("og:") -> og.putIfAbsent(if (property.startsWith("og:")) property else name, content)
                        name.startsWith("twitter:") || property.startsWith("twitter:") -> twitter.putIfAbsent(if (name.startsWith("twitter:")) name else property, content)
                    }
                }
                "link" -> {
                    val rel = (t.attrs["rel"] ?: "").lowercase()
                    val relWords = rel.split(' ', '\t', '\n').filter { it.isNotEmpty() }
                    if ("canonical" in relWords && canonical == null) canonical = t.attrs["href"]?.trim()
                    if ("stylesheet" in relWords) sheets++
                    add(LinkKind.LINK, t.attrs["href"], rel)
                }
                "a", "area" -> add(LinkKind.A, t.attrs["href"], (t.attrs["rel"] ?: "").lowercase())
                "img" -> {
                    images++
                    // alt="" is a valid choice for a decorative image, so only a missing attribute counts against the page.
                    if (t.attrs.containsKey("alt")) withAlt++
                    add(LinkKind.IMG, t.attrs["src"])
                }
                "script" -> {
                    val type = (t.attrs["type"] ?: "").lowercase()
                    if (type.contains("ld+json")) jsonLd++
                    if (!t.attrs["src"].isNullOrBlank()) { scripts++; add(LinkKind.SCRIPT, t.attrs["src"]) }
                }
                "iframe" -> { iframes++; add(LinkKind.IFRAME, t.attrs["src"]) }
                "h1", "h2", "h3", "h4", "h5", "h6" -> if (headings.size < 500) headings.add(t.name[1] - '0')
            }
        }
        return PageFacts(title, titleCount, description, headings, canonical, robots, lang, viewport, og, twitter, images, withAlt,
            jsonLd, base, generator, links, scripts, sheets, iframes)
    }

    /** Absolute http(s) links of the page, without fragments, each once. Iframes are left out (they are not "links"). */
    fun links(facts: PageFacts, pageUrl: String): List<PageLink> {
        val base = facts.baseHref?.let { WebUrls.resolve(pageUrl, it) } ?: pageUrl
        val seen = LinkedHashMap<String, PageLink>()
        for (l in facts.links) {
            if (l.kind == LinkKind.IFRAME) continue
            val url = WebUrls.resolve(base, l.href) ?: continue
            if (!seen.containsKey(url)) seen[url] = PageLink(url, l.kind)
        }
        return seen.values.toList()
    }

    fun collapse(s: String): String = s.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")

    /**
     * The text a visitor reads: tags, scripts, styles and comments removed, entities decoded, whitespace
     * collapsed, one line per block. Used for change detection so that markup-only changes are ignored.
     */
    fun visibleText(html: String, maxBytes: Int = 200 * 1024): String {
        val sb = StringBuilder()
        var skipDepth = 0 // inside <noscript>/<template>/<svg>/<head>: not part of what the visitor reads
        scan(html, onText = { text -> if (skipDepth == 0 && sb.length < maxBytes * 2) sb.append(decodeEntities(text)) }) { t ->
            when (t.name) {
                "noscript", "template", "svg", "head" -> if (t.closing) { if (skipDepth > 0) skipDepth-- } else skipDepth++
                "body" -> if (!t.closing) skipDepth = 0 // a page that never closes <head> still has its body read
                in BLOCK -> sb.append('\n')
                "td", "th" -> sb.append(' ')
            }
        }
        var out = sb.lineSequence().map { collapse(it) }.filter { it.isNotEmpty() }.joinToString("\n")
        while (out.toByteArray(Charsets.UTF_8).size > maxBytes) out = out.take(out.length * 9 / 10)
        return out
    }
}
