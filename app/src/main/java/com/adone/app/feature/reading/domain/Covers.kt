package com.adone.app.feature.reading.domain

import org.json.JSONObject
import java.net.URLEncoder

/**
 * Everything about book covers that needs no Android: the colours of the drawn cover, the two Open Library
 * addresses, the name of a cached file, which cached files to delete, and the memory of books that have no cover.
 */
object Covers {
    const val SEARCH_HOST = "openlibrary.org"
    const val IMAGE_HOST = "covers.openlibrary.org"

    /** The image service hands some pictures over to the Internet Archive, which runs Open Library. */
    const val ARCHIVE_DOMAIN = "archive.org"

    const val MAX_SEARCH_BYTES = 64 * 1024
    const val MAX_IMAGE_BYTES = 600 * 1024
    const val MAX_CACHE_BYTES = 24L * 1024 * 1024
    const val MAX_CACHE_FILES = 600

    /** A book with no cover is not asked about again for this many days. */
    const val MISS_DAYS = 30L

    /** Largest picture, in pixels on a side, that is decoded at all; and the width it is decoded down to. */
    const val MAX_SOURCE_PIXELS = 4096
    const val TARGET_WIDTH = 360

    private const val MAX_COVER_ID = 99_999_999_999L
    private const val MAX_MISSES = 5000
    private val ID = Regex("[a-z0-9_]{1,32}")
    private const val SUFFIX = ".jpg"

    // ── The drawn cover ──

    private val HUES = mapOf(
        "habits" to 150, "mind" to 265, "money" to 95, "health" to 170, "thinking" to 215, "philosophy" to 285,
        "science" to 195, "history" to 25, "people" to 335, "creativity" to 45, "future" to 235,
        "faith" to 60, "work" to 205, "family" to 350,
    )

    /** Stable small hash of text (FNV-1a), the same on every device and every run. Never negative. */
    fun hash(text: String): Int {
        var h = 0x811C9DC5.toInt()
        for (ch in text) {
            h = h xor ch.code
            h *= 16777619
        }
        return h and 0x7FFFFFFF
    }

    /**
     * Hue (0 to 359) of a book's drawn cover: the shelf sets the family of colour, the book id moves it a
     * little, so one shelf looks like a set and two neighbours are still told apart.
     */
    fun hue(category: String, bookId: String): Int {
        val base = HUES[category] ?: (hash(category) % 360)
        return Math.floorMod(base + (hash(bookId) % 37) - 18, 360)
    }

    /** One of a few layouts for the drawn cover, chosen by the book id. */
    fun style(bookId: String, styles: Int = 3): Int = if (styles <= 0) 0 else (hash("s$bookId") ushr 3) % styles

    // ── Open Library ──

    /** The one question asked about a book. Title and author are the only things sent. */
    fun searchUrl(title: String, author: String): String =
        "https://$SEARCH_HOST/search.json?title=${enc(title.take(120))}&author=${enc(firstAuthor(author).take(80))}&limit=1&fields=cover_i"

    /** "A and B" or "A, B": the first name finds the book; the full line often finds nothing. */
    fun firstAuthor(author: String): String = author.substringBefore(" and ").substringBefore(',').substringBefore('&').trim()

    private fun enc(text: String): String = URLEncoder.encode(text.trim(), "UTF-8")

    fun imageUrl(coverId: Long): String? = if (coverId in 1..MAX_COVER_ID) "https://$IMAGE_HOST/b/id/$coverId-M.jpg" else null

    /** The cover number in a search answer, or null when the book was not found or has no cover. Never throws. */
    fun coverId(searchReply: String): Long? = try {
        if (searchReply.length > MAX_SEARCH_BYTES) null
        else {
            val docs = JSONObject(searchReply).optJSONArray("docs")
            val id: Long? = when (val raw = docs?.optJSONObject(0)?.opt("cover_i")) {
                is Int -> raw.toLong()
                is Long -> raw
                else -> null
            }
            id?.takeIf { it in 1..MAX_COVER_ID }
        }
    } catch (t: Throwable) {
        null
    }

    /** Hosts a cover request may be sent to or redirected to; https is checked separately. */
    fun hostAllowed(host: String): Boolean {
        val h = host.lowercase()
        return h == SEARCH_HOST || h == IMAGE_HOST || h == ARCHIVE_DOMAIN || h.endsWith(".$ARCHIVE_DOMAIN")
    }

    // ── The cache ──

    /** File name of a book's cached cover, or null for an id that cannot safely be a file name. */
    fun fileName(bookId: String): String? = if (ID.matches(bookId)) bookId + SUFFIX else null

    fun isCoverFile(name: String): Boolean = name.endsWith(SUFFIX) && ID.matches(name.removeSuffix(SUFFIX))

    data class Cached(val name: String, val bytes: Long, val lastUsed: Long)

    /**
     * The files to delete so the cache holds at most [maxBytes] and [maxFiles]: the least recently used go
     * first. Files in [keep] (the list of books without a cover) are never deleted; anything else that is not
     * a cover is something left behind and always goes.
     */
    fun toEvict(files: List<Cached>, maxBytes: Long = MAX_CACHE_BYTES, maxFiles: Int = MAX_CACHE_FILES, keep: Set<String> = emptySet()): List<String> {
        val (covers, others) = files.partition { isCoverFile(it.name) }
        val out = others.map { it.name }.filter { it !in keep }.toMutableList()
        var total = 0L
        var count = 0
        for (f in covers.sortedWith(compareByDescending<Cached> { it.lastUsed }.thenBy { it.name })) {
            total += f.bytes.coerceAtLeast(0)
            count++
            if (total > maxBytes || count > maxFiles) out += f.name
        }
        return out
    }

    /** How much smaller to decode a picture so it is about [target] pixels wide: a power of two, as the decoder wants. */
    fun sampleSize(width: Int, height: Int, target: Int = TARGET_WIDTH): Int {
        if (width <= 0 || height <= 0 || target <= 0) return 1
        var sample = 1
        while (width / (sample * 2) >= target && sample < 64) sample *= 2
        return sample
    }

    /** A picture of this size can be a book cover; anything else is not decoded. */
    fun plausible(width: Int, height: Int): Boolean =
        width in 20..MAX_SOURCE_PIXELS && height in 20..MAX_SOURCE_PIXELS && width <= height * 3 && height <= width * 4

    // ── Books without a cover ──

    /** True while [bookId] was looked up without success less than [MISS_DAYS] days ago. */
    fun isMiss(misses: Map<String, Long>, bookId: String, today: Long): Boolean {
        val day = misses[bookId] ?: return false
        return (today - day) in 0 until MISS_DAYS
    }

    fun encodeMisses(misses: Map<String, Long>, today: Long): String =
        misses.entries.filter { (today - it.value) in 0 until MISS_DAYS }.sortedBy { it.key }.take(MAX_MISSES)
            .joinToString("\n") { "${it.key} ${it.value}" }

    fun decodeMisses(text: String): Map<String, Long> {
        val out = HashMap<String, Long>()
        text.lineSequence().take(MAX_MISSES).forEach { line ->
            val id = line.substringBefore(' ').trim()
            val day = line.substringAfter(' ', "").trim().toLongOrNull()
            if (ID.matches(id) && day != null) out[id] = day
        }
        return out
    }
}
