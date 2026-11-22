package com.adone.app.feature.news.domain

import com.adone.app.core.util.JsonGuard
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * One headline as AD ONE keeps it: never the article itself. [snippet] is at most one sentence taken from the
 * feed's own summary, or "" when the feed gives nothing beyond the headline.
 */
data class NewsItem(
    val title: String,
    /** Always starts with https:// or http:// (see [NewsText.safeLink]). */
    val link: String,
    /** Publisher name, or "" when the feed does not say. */
    val source: String,
    /** Epoch millis, or null when the feed gave no readable date. */
    val publishedAt: Long?,
    val snippet: String = "",
)

/** Text handling for feed content. Everything here takes untrusted input and never throws. */
object NewsText {
    const val MAX_TITLE = 300
    const val MAX_SOURCE = 80
    const val MAX_SNIPPET = 200
    const val MAX_LINK = 2000
    const val MINUTE = 60_000L
    const val HOUR = 60 * MINUTE
    const val DAY = 24 * HOUR

    private val NAMED = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
        "ndash" to "–", "mdash" to "—", "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“", "rdquo" to "”",
        "hellip" to "…", "middot" to "·", "bull" to "•", "laquo" to "«", "raquo" to "»", "copy" to "©",
        "reg" to "®", "trade" to "™", "deg" to "°", "pound" to "£", "euro" to "€", "times" to "×",
    )

    /** Replaces XML/HTML character references. Anything that is not a known reference is left as it is. */
    fun decodeEntities(s: String): String {
        if (s.indexOf('&') < 0) return s
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '&') {
                val semi = s.indexOf(';', i + 1)
                if (semi >= i + 2 && semi <= i + 12) {
                    val replacement = entity(s.substring(i + 1, semi))
                    if (replacement != null) {
                        out.append(replacement)
                        i = semi + 1
                        continue
                    }
                }
            }
            out.append(c)
            i++
        }
        return out.toString()
    }

    private fun entity(name: String): String? {
        if (!name.startsWith("#")) return NAMED[name]
        val hex = name.length > 1 && (name[1] == 'x' || name[1] == 'X')
        val digits = name.substring(if (hex) 2 else 1)
        if (digits.isEmpty() || digits.length > 7 || !digits.all { it.isLetterOrDigit() }) return null
        val code = digits.toIntOrNull(if (hex) 16 else 10) ?: return null
        if (code < 1 || code > 0x10FFFF || code in 0xD800..0xDFFF) return null
        // A control character written as a reference is still a control character: it becomes a space.
        if (code < 0x20 || code in 0x7F..0x9F) return " "
        return String(Character.toChars(code))
    }

    /** The text of an XML element: CDATA sections are taken literally, everything else has its references decoded. */
    fun xmlText(raw: String): String {
        if (raw.indexOf(CDATA_OPEN) < 0) return decodeEntities(raw)
        val out = StringBuilder(raw.length)
        var i = 0
        while (true) {
            val open = raw.indexOf(CDATA_OPEN, i)
            if (open < 0) {
                out.append(decodeEntities(raw.substring(i)))
                break
            }
            out.append(decodeEntities(raw.substring(i, open)))
            val close = raw.indexOf("]]>", open + CDATA_OPEN.length)
            if (close < 0) { // cut off inside the section: what is there is still text
                out.append(raw, open + CDATA_OPEN.length, raw.length)
                break
            }
            out.append(raw, open + CDATA_OPEN.length, close)
            i = close + 3
        }
        return out.toString()
    }

    private const val CDATA_OPEN = "<![CDATA["
    private val INLINE_TAGS = setOf("a", "b", "i", "em", "strong", "span", "font", "u", "sup", "sub", "small", "mark")

    /**
     * Removes HTML tags, and the whole content of script and style elements. A "<" that does not start a tag
     * ("5 < 6") stays. An unclosed tag ends the text: what follows is markup, not something to show.
     */
    fun stripTags(s: String): String {
        if (s.indexOf('<') < 0) return s
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            val next = if (i + 1 < s.length) s[i + 1] else ' '
            if (c == '<' && (next.isLetter() || next == '/' || next == '!' || next == '?')) {
                val end = s.indexOf('>', i + 1)
                if (end < 0) break
                val closing = next == '/'
                val nameStart = if (closing) i + 2 else i + 1
                var nameEnd = nameStart
                while (nameEnd < end && s[nameEnd].isLetter()) nameEnd++
                val name = if (nameStart <= nameEnd) s.substring(nameStart, nameEnd).lowercase(Locale.ROOT) else ""
                i = end + 1
                if (!closing && (name == "script" || name == "style")) {
                    val close = s.indexOf("</$name", i, ignoreCase = true)
                    if (close < 0) break
                    val closeEnd = s.indexOf('>', close)
                    if (closeEnd < 0) break
                    i = closeEnd + 1
                }
                // Emphasis and links sit inside a sentence ("<b>2026</b>:"); every other tag separates pieces of text.
                if (name !in INLINE_TAGS) out.append(' ')
                continue
            }
            out.append(c)
            i++
        }
        return out.toString()
    }

    /**
     * One line of plain text: white space collapsed, control characters removed, and the invisible characters
     * that can reorder or hide text (direction overrides, zero-width space) dropped. The zero-width joiners are
     * kept because Malayalam spelling uses them.
     */
    fun clean(s: String): String {
        val out = StringBuilder(s.length)
        var space = false
        for (c in s) {
            val code = c.code
            if (code in 0x202A..0x202E || code in 0x2066..0x2069 || code == 0x200B || code == 0xFEFF) continue
            if (c.isWhitespace() || c.isISOControl() || code == 0xA0) {
                space = true
                continue
            }
            if (space && out.isNotEmpty()) out.append(' ')
            space = false
            out.append(c)
        }
        return out.toString()
    }

    /** Plain text of an element that may carry HTML (escaped or in CDATA). */
    fun plain(rawElement: String): String = clean(decodeEntities(stripTags(xmlText(rawElement))))

    data class Headline(val title: String, val publisher: String)

    private val SEPARATORS = listOf(" - ", " | ", " – ", " — ")

    /**
     * Google News writes "Headline - Publisher". When the feed names the publisher ([source]), exactly that
     * suffix is removed, so a publisher with a dash in its name ("Mint - Lounge") and a headline with a dash
     * in it both survive. Only when nothing names the publisher and [guess] is set is the last " - " tried,
     * and then only if what follows looks like a name rather than the end of a sentence.
     */
    fun splitTitle(raw: String, source: String, guess: Boolean): Headline {
        val title = raw.trim()
        val publisher = source.trim()
        if (publisher.isNotEmpty()) {
            for (separator in SEPARATORS) {
                val suffix = separator + publisher
                if (title.length > suffix.length && title.endsWith(suffix, ignoreCase = true)) {
                    return Headline(title.dropLast(suffix.length).trim(), publisher)
                }
            }
            return Headline(title, publisher)
        }
        if (guess) {
            val cut = title.lastIndexOf(" - ")
            if (cut > 0) {
                val head = title.substring(0, cut).trim()
                val tail = title.substring(cut + 3).trim()
                if (head.length >= 8 && looksLikePublisher(tail)) return Headline(head, tail)
            }
        }
        return Headline(title, "")
    }

    private fun looksLikePublisher(s: String): Boolean {
        if (s.length < 2 || s.length > 40) return false
        if (s.split(' ').size > 5) return false
        val first = s[0]
        if (!first.isLetterOrDigit() || first.isLowerCase()) return false
        val last = s[s.length - 1]
        return last != '.' && last != '?' && last != '!' && ':' !in s
    }

    /**
     * The link exactly as it may be handed to a browser, or null. Only web addresses are kept: https or http,
     * a plain host name with a dot, no user name, no spaces or quotes. Everything else that a feed could put
     * in a link (javascript:, intent:, file:, content:, data:) is refused here and nowhere else.
     */
    fun safeLink(raw: String?): String? {
        val s = raw?.trim() ?: return null
        if (s.length < 11 || s.length > MAX_LINK) return null
        val start = when {
            s.startsWith("https://", ignoreCase = true) -> 8
            s.startsWith("http://", ignoreCase = true) -> 7
            else -> return null
        }
        if (s.any { it.isWhitespace() || it.isISOControl() || it == '"' || it == '<' || it == '>' || it == '\\' || it == '`' }) return null
        var hostEnd = s.length
        for (i in start until s.length) {
            val c = s[i]
            if (c == '/' || c == '?' || c == '#') { hostEnd = i; break }
        }
        val authority = s.substring(start, hostEnd)
        if ('@' in authority) return null
        val host = authority.substringBefore(':')
        val port = authority.substringAfter(':', "")
        if (host.length < 4 || host.length > 253 || '.' !in host || host.startsWith(".") || host.endsWith(".") || ".." in host) return null
        if (!host.all { (it in 'a'..'z') || (it in 'A'..'Z') || (it in '0'..'9') || it == '.' || it == '-' }) return null
        // The last label of a real site has letters; this also keeps bare IP addresses (a router, a local server) out.
        if (host.substringAfterLast('.').none { it.isLetter() }) return null
        if (':' in authority && (port.isEmpty() || port.length > 5 || !port.all { it in '0'..'9' })) return null
        return s.substring(0, start).lowercase(Locale.ROOT) + s.substring(start)
    }

    /**
     * At most one sentence of the feed's summary. "" when the summary only repeats the headline, which is
     * what Google News puts there (a link to the story, or a list of related headlines).
     */
    fun snippet(description: String, title: String): String {
        val text = description.trim()
        if (text.length < 25) return ""
        val key = letters(text)
        val titleKey = letters(title)
        if (titleKey.isNotEmpty() && (key.startsWith(titleKey) || titleKey.startsWith(key))) return ""
        var end = text.length
        for (i in 20 until text.length - 1) {
            val c = text[i]
            if ((c == '.' || c == '!' || c == '?' || c == '।') && text[i + 1] == ' ') { end = i + 1; break }
        }
        val sentence = text.substring(0, end)
        if (sentence.length <= MAX_SNIPPET) return sentence
        val cut = sentence.lastIndexOf(' ', MAX_SNIPPET - 1).let { if (it < MAX_SNIPPET / 2) MAX_SNIPPET - 1 else it }
        return sentence.substring(0, cut).trimEnd(',', ';', ':', ' ') + "…"
    }

    private fun letters(s: String): String = buildString { for (c in s) if (c.isLetterOrDigit()) append(c.lowercaseChar()) }

    // ── Dates ──

    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val ZONES = mapOf(
        "GMT" to 0, "UT" to 0, "UTC" to 0, "Z" to 0, "IST" to 19_800,
        "EST" to -18_000, "EDT" to -14_400, "CST" to -21_600, "CDT" to -18_000,
        "MST" to -25_200, "MDT" to -21_600, "PST" to -28_800, "PDT" to -25_200,
    )
    private val EARLIEST = LocalDate.of(1995, 1, 1).toEpochDay() * DAY
    private val LATEST = LocalDate.of(2100, 1, 1).toEpochDay() * DAY

    /**
     * Epoch millis of a feed date, or null. Understands the RSS form ("Sat, 21 Nov 2026 07:30:00 GMT", with
     * or without weekday and seconds, two-digit years, numeric or named zones) and ISO 8601 as used by Atom.
     */
    fun parseDate(raw: String?): Long? {
        val s = raw?.trim() ?: return null
        if (s.length < 8 || s.length > 64) return null
        val millis = try {
            rfc822(s) ?: iso(s)
        } catch (e: Exception) { // DateTimeException, NumberFormatException, ArithmeticException: not a date
            null
        }
        return millis?.takeIf { it in EARLIEST..LATEST }
    }

    private fun rfc822(text: String): Long? {
        var parts = text.substringAfter(',', text).split(' ', '\t').filter { it.isNotEmpty() }
        // "Sat 21 Nov 2026 …" without the comma.
        if (parts.size >= 5 && parts[0].toIntOrNull() == null) parts = parts.drop(1)
        if (parts.size < 4) return null
        val day = parts[0].toIntOrNull() ?: return null
        val month = MONTHS.indexOf(parts[1].take(3).lowercase(Locale.ROOT))
        if (month < 0) return null
        var year = parts[2].toIntOrNull() ?: return null
        if (parts[2].length <= 2) year += if (year < 70) 2000 else 1900
        val clock = parts[3].split(':')
        if (clock.size < 2) return null
        val hour = clock[0].toIntOrNull() ?: return null
        val minute = clock[1].toIntOrNull() ?: return null
        val second = (clock.getOrNull(2)?.substringBefore('.')?.toIntOrNull() ?: 0).coerceIn(0, 59) // 60 is a leap second
        val local = LocalDateTime.of(year, month + 1, day, hour, minute, second).toEpochSecond(ZoneOffset.UTC)
        return (local - zoneSeconds(parts.getOrNull(4))) * 1000
    }

    /** Seconds east of UTC. An unknown zone name counts as UTC: being hours out is better than losing the date. */
    private fun zoneSeconds(zone: String?): Int {
        val z = zone?.trim().orEmpty()
        if (z.isEmpty()) return 0
        if (z[0] == '+' || z[0] == '-') {
            val digits = z.filter { it.isDigit() }
            val seconds = when (digits.length) {
                4 -> digits.substring(0, 2).toInt() * 3600 + digits.substring(2).toInt() * 60
                2 -> digits.toInt() * 3600
                else -> return 0
            }
            if (seconds > 18 * 3600) return 0
            return if (z[0] == '-') -seconds else seconds
        }
        return ZONES[z.uppercase(Locale.ROOT)] ?: 0
    }

    private inline fun <T> attempt(block: () -> T): T? = try { block() } catch (e: Exception) { null }

    private val COMPACT_OFFSET = Regex("[+-]\\d{4}$")

    private fun iso(text: String): Long? {
        if (text.length < 10 || !text[0].isDigit() || text[4] != '-') return null
        var s = if (text.length > 10 && text[10] == ' ') text.substring(0, 10) + "T" + text.substring(11).trim() else text
        if (COMPACT_OFFSET.containsMatchIn(s)) s = s.substring(0, s.length - 2) + ":" + s.substring(s.length - 2)
        return attempt { OffsetDateTime.parse(s).toInstant().toEpochMilli() }
            ?: attempt { LocalDateTime.parse(s).toEpochSecond(ZoneOffset.UTC) * 1000 }
            ?: if (s.length == 10) attempt { LocalDate.parse(s).toEpochDay() * DAY } else null
    }

    // ── Wording ──

    private val DAY_MONTH: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

    /** "just now", "12 min ago", "2 h ago", "3 d ago", then the date ("14 Nov"). "" when the time is unknown. */
    fun relative(at: Long?, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        if (at == null) return ""
        val minutes = (now - at).coerceAtLeast(0) / MINUTE
        return when {
            minutes < 1 -> "just now"
            minutes < 60 -> "$minutes min ago"
            minutes < 24 * 60 -> "${minutes / 60} h ago"
            minutes < 7 * 24 * 60 -> "${minutes / (24 * 60)} d ago"
            else -> attempt { Instant.ofEpochMilli(at).atZone(zone).format(DAY_MONTH) } ?: ""
        }
    }

    /** "+2 more sources", or "" when only one publisher carried the story. */
    fun moreSources(count: Int): String = when {
        count <= 0 -> ""
        count == 1 -> "+1 more source"
        else -> "+$count more sources"
    }

    /** The muted line under a headline: "The Hindu · 2 h ago · +2 more sources". */
    fun byline(story: Story, now: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        listOf(story.item.source, relative(story.item.publishedAt, now, zone), moreSources(story.moreSources)).filter { it.isNotEmpty() }.joinToString(" · ")

    /** What a screen reader says for a story: "headline, publisher, time". */
    fun spoken(story: Story, now: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        listOf(story.item.title, story.item.source, relative(story.item.publishedAt, now, zone), moreSources(story.moreSources)).filter { it.isNotEmpty() }.joinToString(", ")

    /** Body of the note made by "Save to notes": headline, publisher, date and link. Never any article text. */
    fun noteBody(item: NewsItem, published: String): String = buildString {
        append(item.title).append("\n\n")
        val line = listOf(item.source, published).filter { it.isNotBlank() }.joinToString(" · ")
        if (line.isNotEmpty()) append(line).append('\n')
        append(item.link).append("\n\nSaved from Daily News.")
    }

    fun shareText(item: NewsItem): String = item.title + "\n" + item.link
}

/**
 * A small, forgiving RSS 2.0 (and Atom) reader that works on the text itself. It is written by hand because
 * the Android XML parser is not available to plain JVM tests, and because feeds in the wild are often not
 * well-formed XML. It never recurses, so nesting cannot overflow the stack, and every size is bounded:
 * input over [MAX_INPUT_CHARS] is refused, one item may be at most [MAX_ITEM_CHARS] long, at most
 * [MAX_SEEN] item tags are looked at and at most [MAX_ITEMS] items are returned.
 */
object RssParser {
    const val MAX_INPUT_CHARS = 2 * 1024 * 1024
    const val MAX_ITEMS = 60
    private const val MAX_ITEM_CHARS = 48 * 1024
    private const val MAX_SEEN = 400
    private const val MAX_DESCRIPTION_CHARS = 8 * 1024
    private val ITEM_TAGS = listOf("item", "entry")
    private val DATE_TAGS = listOf("pubDate", "dc:date", "published", "updated", "date")

    /**
     * The usable items of [xml], in feed order. [defaultSource] names the publisher for a publisher's own
     * feed, whose items do not say where they are from. A future date is treated as "now" (wrong clocks and
     * time zones are common); one more than a day ahead is dropped as unreadable.
     */
    fun parse(xml: String, defaultSource: String = "", now: Long = System.currentTimeMillis()): List<NewsItem> = try {
        read(xml, defaultSource, now)
    } catch (e: Throwable) { // includes OutOfMemoryError: a feed that cannot be read is an empty feed, never a crash
        emptyList()
    }

    private fun read(xml: String, defaultSource: String, now: Long): List<NewsItem> {
        if (xml.length > MAX_INPUT_CHARS) return emptyList()
        val out = ArrayList<NewsItem>()
        val links = HashSet<String>()
        var pos = 0
        var seen = 0
        while (out.size < MAX_ITEMS && seen < MAX_SEEN) {
            val open = nextItem(xml, pos) ?: break
            seen++
            val name = open.second
            val bodyStart = xml.indexOf('>', open.first)
            if (bodyStart < 0) break
            val close = "</$name"
            val end = indexOfWithin(xml, close, bodyStart + 1, minOf(xml.length, bodyStart + 1 + MAX_ITEM_CHARS))
            if (end < 0) {
                // Cut off, or absurdly long: skip this opening tag only, so a well-formed item after it is still read.
                pos = bodyStart + 1
                continue
            }
            pos = end + close.length
            val item = item(xml.substring(bodyStart + 1, end), defaultSource, now) ?: continue
            if (links.add(item.link)) out += item
        }
        return out
    }

    private fun isTagEnd(c: Char) = c == '>' || c == '/' || c == ' ' || c == '\t' || c == '\n' || c == '\r'

    /** Position and name of the next item start tag at or after [from]. */
    private fun nextItem(xml: String, from: Int): Pair<Int, String>? {
        var i = xml.indexOf('<', from)
        while (i >= 0) {
            for (name in ITEM_TAGS) {
                val after = i + 1 + name.length
                if (after < xml.length && xml.startsWith(name, i + 1) && isTagEnd(xml[after])) return i to name
            }
            i = xml.indexOf('<', i + 1)
        }
        return null
    }

    /** Like indexOf, but the match must end at or before [limit], and the search stops there. */
    private fun indexOfWithin(text: String, what: String, from: Int, limit: Int): Int {
        val last = limit - what.length
        var i = text.indexOf(what[0], from)
        while (i in 0..last) {
            if (text.startsWith(what, i)) return i
            i = text.indexOf(what[0], i + 1)
        }
        return -1
    }

    /** Start of the first `<name …>` tag in [block], or -1. `<titles>` and `<media:title>` do not match `title`. */
    private fun tagStart(block: String, name: String): Int {
        var i = block.indexOf("<$name")
        while (i >= 0) {
            val after = i + 1 + name.length
            if (after < block.length && isTagEnd(block[after])) return i
            i = block.indexOf("<$name", i + 1)
        }
        return -1
    }

    /** The raw inner text of the first [name] element, "" for an empty element, null when absent or cut off. */
    internal fun element(block: String, name: String): String? {
        val start = tagStart(block, name)
        if (start < 0) return null
        val gt = block.indexOf('>', start)
        if (gt < 0) return null
        if (block[gt - 1] == '/') return ""
        val close = block.indexOf("</$name", gt + 1)
        if (close < 0) return null
        return block.substring(gt + 1, close)
    }

    /** The value of [attribute] on the first [name] element, or null. */
    internal fun attribute(block: String, name: String, attribute: String): String? {
        val start = tagStart(block, name)
        if (start < 0) return null
        val gt = block.indexOf('>', start)
        if (gt < 0) return null
        val tag = block.substring(start, gt)
        var at = tag.indexOf("$attribute=")
        while (at >= 0) {
            val valueStart = at + attribute.length + 1
            if (at > 0 && tag[at - 1].isWhitespace() && valueStart < tag.length) {
                val quote = tag[valueStart]
                if (quote == '"' || quote == '\'') {
                    val valueEnd = tag.indexOf(quote, valueStart + 1)
                    if (valueEnd > valueStart) return NewsText.decodeEntities(tag.substring(valueStart + 1, valueEnd))
                }
            }
            at = tag.indexOf("$attribute=", at + 1)
        }
        return null
    }

    private fun item(block: String, defaultSource: String, now: Long): NewsItem? {
        val rawTitle = NewsText.plain(element(block, "title") ?: return null)
        if (rawTitle.isEmpty()) return null
        val link = NewsText.safeLink(linkOf(block)) ?: return null
        val named = element(block, "source")?.let { NewsText.plain(it) }.orEmpty().take(NewsText.MAX_SOURCE)
        val headline = NewsText.splitTitle(rawTitle, named.ifEmpty { defaultSource }, guess = named.isEmpty() && defaultSource.isEmpty())
        if (headline.title.isEmpty()) return null
        val title = headline.title.take(NewsText.MAX_TITLE)
        val summary = (element(block, "description") ?: element(block, "summary")).orEmpty()
        return NewsItem(
            title = title,
            link = link,
            source = headline.publisher.take(NewsText.MAX_SOURCE),
            publishedAt = dateOf(block, now),
            snippet = NewsText.snippet(NewsText.plain(summary.take(MAX_DESCRIPTION_CHARS)), title),
        )
    }

    /** RSS puts the address inside `<link>`; Atom puts it in `href`; some feeds only have a permalink `<guid>`. */
    private fun linkOf(block: String): String? {
        element(block, "link")?.let { NewsText.xmlText(it).trim() }?.takeIf { it.isNotEmpty() }?.let { return it }
        attribute(block, "link", "href")?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        return element(block, "guid")?.let { NewsText.xmlText(it).trim() }
    }

    private fun dateOf(block: String, now: Long): Long? {
        for (tag in DATE_TAGS) {
            val at = element(block, tag)?.let { NewsText.parseDate(NewsText.xmlText(it)) } ?: continue
            return if (at > now + NewsText.DAY) null else minOf(at, now)
        }
        return null
    }
}

/** One story as shown: the headline that is kept, and how many other publishers carried the same story. */
data class Story(val item: NewsItem, val moreSources: Int = 0, val otherSources: List<String> = emptyList())

data class BriefingInput(val key: String, val title: String, val items: List<NewsItem>)
data class BriefingSection(val key: String, val title: String, val stories: List<Story>)

/**
 * The "Today" digest and the de-duplication behind it. Fixed rules, no learning:
 *  - two headlines are the same story when they share a link, or when at least three of their meaningful
 *    words are shared and those are at least [SIMILARITY] of the shorter headline;
 *  - of the copies, the earliest report is shown, with "+N more sources" for the other publishers;
 *  - a story belongs to the first section it appears in, so nothing is listed twice;
 *  - within a section the stories carried by more publishers come first, then the newest.
 */
object Briefing {
    const val SIMILARITY = 0.6
    const val FIRST_SECTION_STORIES = 5
    const val SECTION_STORIES = 4
    /** How far down each feed the digest looks. Feeds are ordered by importance, so the tail adds little. */
    private const val CONSIDER = 25

    private val STOP = setOf(
        "a", "an", "the", "of", "in", "on", "to", "for", "and", "or", "at", "by", "with", "from", "is", "are", "was", "were", "be",
        "as", "after", "over", "into", "amid", "says", "say", "said", "new", "its", "it", "his", "her", "their", "this", "that",
        "will", "has", "have", "had", "not", "but", "how", "why", "what", "who", "live", "updates", "update", "news", "video", "watch",
    )

    /** The meaningful words of a headline, lower-cased. Works for any script: combining marks stay inside their word. */
    fun tokens(title: String): Set<String> {
        val out = HashSet<String>()
        val word = StringBuilder()
        fun flush() {
            if (word.length > 1) word.toString().let { if (it !in STOP) out += it }
            word.setLength(0)
        }
        for (c in title) {
            val type = Character.getType(c).toByte()
            if (c.isLetterOrDigit() || type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK) word.append(c.lowercaseChar())
            else if (c == '‌' || c == '‍') continue // joiners are part of the spelling, not a word break
            else flush()
        }
        flush()
        return out
    }

    fun similar(a: Set<String>, b: Set<String>): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true
        val small = if (a.size <= b.size) a else b
        val large = if (small === a) b else a
        val shared = small.count { it in large }
        return shared >= 3 && shared.toDouble() / small.size >= SIMILARITY
    }

    /**
     * Groups entries that tell the same story, keeping first-seen order. An entry is compared with the first
     * entry of each group only: comparing with every member lets a chain of near-matches merge stories that
     * have nothing to do with each other. An exact repeat of a link is dropped outright.
     */
    private fun <T> group(entries: List<T>, item: (T) -> NewsItem): List<List<T>> {
        val links = HashSet<String>()
        val groups = ArrayList<MutableList<T>>()
        val seeds = ArrayList<Set<String>>()
        for (entry in entries) {
            val news = item(entry)
            if (!links.add(news.link)) continue
            val words = tokens(news.title)
            val at = seeds.indexOfFirst { similar(it, words) }
            if (at >= 0) {
                groups[at].add(entry)
            } else {
                groups.add(mutableListOf(entry))
                seeds.add(words)
            }
        }
        return groups
    }

    /** The story for one group: the earliest dated report (undated ones last), and the other publishers. */
    private fun story(members: List<NewsItem>): Story {
        val shown = members.withIndex().minWith(compareBy<IndexedValue<NewsItem>>({ it.value.publishedAt ?: Long.MAX_VALUE }, { it.index })).value
        val others = members.map { it.source.trim() }.filter { it.isNotEmpty() && !it.equals(shown.source.trim(), ignoreCase = true) }
            .distinctBy { it.lowercase(Locale.ROOT) }
        return Story(shown, others.size, others)
    }

    /** One section's items with repeats folded together, in feed order. */
    fun cluster(items: List<NewsItem>): List<Story> = group(items) { it }.map { story(it) }

    private class Tagged(val item: NewsItem, val section: Int, val position: Int)
    private class Ranked(val story: Story, val position: Int)

    fun build(sections: List<BriefingInput>): List<BriefingSection> {
        val all = sections.flatMapIndexed { s, input -> input.items.take(CONSIDER).mapIndexed { p, item -> Tagged(item, s, p) } }
        // Entries are in section order, so the first member of a group is in the first section that has the story.
        val bySection = group(all) { it.item }.groupBy({ it[0].section }) { members -> Ranked(story(members.map { it.item }), members[0].position) }
        return sections.mapIndexedNotNull { s, input ->
            val limit = if (s == 0) FIRST_SECTION_STORIES else SECTION_STORIES
            val picked = bySection[s].orEmpty()
                .sortedWith(compareByDescending<Ranked> { it.story.moreSources }.thenBy { it.position })
                .take(limit)
                .sortedWith(compareByDescending<Ranked> { it.story.moreSources }.thenByDescending { it.story.item.publishedAt ?: 0L }.thenBy { it.position })
                .map { it.story }
            if (picked.isEmpty()) null else BriefingSection(input.key, input.title, picked)
        }
    }
}

/** One feed a section can be read from. [publisher] is "" for Google News, whose items name their own publisher. */
data class NewsFeed(val url: String, val publisher: String = "", val label: String = "Google News")

/**
 * A tab. [feeds] are tried in order: the first is the main source, the rest are fallbacks used when it fails.
 * [query] is what was searched for ("" for fixed sections); a cache entry made for another query is not used.
 */
data class NewsSection(val key: String, val title: String, val feeds: List<NewsFeed>, val query: String = "", val custom: Boolean = false)

/** Where the news comes from. Only the hosts in [HOSTS] are ever contacted. */
object NewsSections {
    const val TODAY = "today"
    const val TOP = "top"
    const val KERALA = "kerala"
    const val LOCAL = "local"
    const val INDIA = "india"
    const val WORLD = "world"
    const val BUSINESS = "business"
    const val TECHNOLOGY = "technology"
    const val AI = "ai"
    const val SCIENCE = "science"
    const val HEALTH = "health"
    const val SPORTS = "sports"
    const val ENTERTAINMENT = "entertainment"
    const val KERALA_ML = "kerala_ml"

    const val MAX_TOPICS = 12
    const val MAX_QUERY = 60

    private const val GOOGLE = "https://news.google.com/rss"
    private const val EDITION = "hl=en-IN&gl=IN&ceid=IN:en"

    val HOSTS = setOf("news.google.com", "www.thehindu.com", "feeds.bbci.co.uk", "indianexpress.com", "www.onmanorama.com")

    /** The sections the "Today" digest draws on, most important first. */
    val BRIEFING = listOf(TOP, KERALA, INDIA, WORLD, TECHNOLOGY, AI)

    /** Hidden until the user turns them on. */
    val DEFAULT_HIDDEN = setOf(ENTERTAINMENT)

    private val HINDU_KERALA = NewsFeed("https://www.thehindu.com/news/national/kerala/feeder/default.rss", "The Hindu", "The Hindu")
    private val HINDU_NATIONAL = NewsFeed("https://www.thehindu.com/news/national/feeder/default.rss", "The Hindu", "The Hindu")
    private val ONMANORAMA_KERALA = NewsFeed("https://www.onmanorama.com/news/kerala.feeds.onmrss.xml", "Onmanorama", "Onmanorama")
    private val EXPRESS_INDIA = NewsFeed("https://indianexpress.com/section/india/feed/", "The Indian Express", "The Indian Express")
    private val BBC_WORLD = NewsFeed("https://feeds.bbci.co.uk/news/world/rss.xml", "BBC News", "BBC News")

    fun topUrl(): String = "$GOOGLE?$EDITION"
    fun topicUrl(topic: String): String = "$GOOGLE/headlines/section/topic/$topic?$EDITION"

    /** A search limited to the last two days. Only [query] is variable, and it is always encoded. */
    fun searchUrl(query: String): String = "$GOOGLE/search?q=" + URLEncoder.encode(query, "UTF-8") + "+when:2d&$EDITION"

    /** Several words are searched as a phrase, so "Fort Kochi" does not match every story with "fort" in it. */
    fun phrase(query: String): String = if (' ' in query && '"' !in query) "\"$query\"" else query

    /** A place or topic as typed, tidied: one line, at most [MAX_QUERY] characters. Null when there is nothing to search for. */
    fun cleanQuery(raw: String?): String? {
        val text = NewsText.clean(raw.orEmpty()).take(MAX_QUERY).trim()
        return if (text.count { it.isLetterOrDigit() } < 2) null else text
    }

    /** Stable key of a custom topic; also its cache file name and test tag, so only a-z, 0-9 and "_". */
    fun topicKey(query: String): String {
        val lower = query.lowercase(Locale.ROOT)
        val slug = buildString {
            for (c in lower) {
                if (c in 'a'..'z' || c in '0'..'9') append(c) else if (isNotEmpty() && last() != '_') append('_')
                if (length >= 24) break
            }
        }.trim('_')
        return "topic_" + (if (slug.isEmpty()) "" else slug + "_") + Integer.toHexString(lower.hashCode())
    }

    fun validKey(key: String): Boolean = key.length in 1..64 && key.all { it in 'a'..'z' || it in '0'..'9' || it == '_' }

    fun custom(topic: String): NewsSection =
        NewsSection(topicKey(topic), topic, listOf(NewsFeed(searchUrl(topic))), query = topic.lowercase(Locale.ROOT), custom = true)

    /**
     * Every built-in section in tab order. [TOP] has no tab of its own: it feeds the digest. [LOCAL] exists
     * only when the user has typed a place.
     */
    fun builtIn(place: String): List<NewsSection> = buildList {
        add(NewsSection(TOP, "Top stories", listOf(NewsFeed(topUrl()), HINDU_NATIONAL)))
        add(NewsSection(KERALA, "Kerala", listOf(NewsFeed(searchUrl("Kerala")), HINDU_KERALA, ONMANORAMA_KERALA)))
        cleanQuery(place)?.let {
            add(NewsSection(LOCAL, "Local", listOf(NewsFeed(searchUrl(phrase(it)))), query = it.lowercase(Locale.ROOT)))
        }
        add(NewsSection(INDIA, "India", listOf(NewsFeed(topicUrl("NATION")), HINDU_NATIONAL, EXPRESS_INDIA)))
        add(NewsSection(WORLD, "World", listOf(NewsFeed(topicUrl("WORLD")), BBC_WORLD)))
        add(NewsSection(BUSINESS, "Business", listOf(NewsFeed(topicUrl("BUSINESS")))))
        add(NewsSection(TECHNOLOGY, "Technology", listOf(NewsFeed(topicUrl("TECHNOLOGY")))))
        add(NewsSection(AI, "AI", listOf(NewsFeed(searchUrl("\"artificial intelligence\"")))))
        add(NewsSection(SCIENCE, "Science", listOf(NewsFeed(topicUrl("SCIENCE")))))
        add(NewsSection(HEALTH, "Health", listOf(NewsFeed(topicUrl("HEALTH")))))
        add(NewsSection(SPORTS, "Sports", listOf(NewsFeed(topicUrl("SPORTS")))))
        add(NewsSection(ENTERTAINMENT, "Entertainment", listOf(NewsFeed(topicUrl("ENTERTAINMENT")))))
        add(NewsSection(KERALA_ML, "മലയാളം", listOf(NewsFeed("$GOOGLE/search?q=Kerala&hl=ml&gl=IN&ceid=IN:ml", label = "Google News (Malayalam)"))))
    }
}

/** What is kept on disk for one section. */
data class CachedSection(val fetchedAt: Long, val via: String, val query: String, val items: List<NewsItem>)

/**
 * The on-disk format of a section: one small JSON object. A cache file is input like any other: it is
 * size- and depth-checked, every link goes through [NewsText.safeLink] again, and anything unreadable
 * simply means "no cache".
 */
object NewsCache {
    const val VERSION = 1
    /** Stories, and whole cache entries, older than this are dropped. */
    const val MAX_AGE_MS = 3 * NewsText.DAY
    /** A section older than this is refreshed when it is opened. */
    const val STALE_AFTER_MS = 30 * NewsText.MINUTE
    const val MAX_FILE_CHARS = 512 * 1024
    const val MAX_TOTAL_BYTES = 3L * 1024 * 1024

    fun isStale(fetchedAt: Long?, now: Long): Boolean = fetchedAt == null || now - fetchedAt > STALE_AFTER_MS || fetchedAt > now

    /** Drops stories older than [MAX_AGE_MS]. A story without a date is as old as the download it came in. */
    fun fresh(items: List<NewsItem>, fetchedAt: Long, now: Long): List<NewsItem> =
        items.filter { (it.publishedAt ?: fetchedAt) >= now - MAX_AGE_MS }

    fun encode(section: CachedSection): String {
        val items = JSONArray()
        for (item in section.items.take(RssParser.MAX_ITEMS)) {
            val o = JSONObject().put("t", item.title).put("l", item.link).put("s", item.source).put("d", item.snippet)
            if (item.publishedAt != null) o.put("p", item.publishedAt)
            items.put(o)
        }
        return JSONObject().put("v", VERSION).put("fetchedAt", section.fetchedAt).put("via", section.via).put("query", section.query)
            .put("items", items).toString()
    }

    /** The cached section with expired stories removed, or null when the text is unusable, expired or empty. */
    fun decode(text: String, now: Long): CachedSection? = try {
        read(text, now)
    } catch (e: Throwable) { // cut off, edited by hand, or deeply nested: not a cache
        null
    }

    private fun read(text: String, now: Long): CachedSection? {
        if (text.length > MAX_FILE_CHARS || JsonGuard.tooDeep(text, 8)) return null
        val root = JSONObject(text)
        if (root.optInt("v", 0) != VERSION) return null
        val fetchedAt = root.optLong("fetchedAt", 0L)
        // Written in the future means the clock was changed: the age cannot be trusted, so it is fetched again.
        if (fetchedAt <= 0L || fetchedAt > now + 5 * NewsText.MINUTE || now - fetchedAt > MAX_AGE_MS) return null
        val array = root.optJSONArray("items") ?: return null
        val items = ArrayList<NewsItem>()
        val links = HashSet<String>()
        for (i in 0 until minOf(array.length(), RssParser.MAX_ITEMS)) {
            val o = array.optJSONObject(i) ?: continue
            val title = NewsText.clean(o.optString("t", "")).take(NewsText.MAX_TITLE)
            val link = NewsText.safeLink(o.optString("l", "")) ?: continue
            if (title.isEmpty() || !links.add(link)) continue
            val published = if (o.has("p") && !o.isNull("p")) o.optLong("p", 0L).takeIf { it > 0L }?.coerceAtMost(now) else null
            items += NewsItem(
                title, link, NewsText.clean(o.optString("s", "")).take(NewsText.MAX_SOURCE), published,
                NewsText.clean(o.optString("d", "")).take(NewsText.MAX_SNIPPET + 1),
            )
        }
        val kept = fresh(items, fetchedAt, now)
        if (kept.isEmpty()) return null
        return CachedSection(fetchedAt, NewsText.clean(root.optString("via", "")).take(NewsText.MAX_SOURCE), root.optString("query", ""), kept)
    }
}
