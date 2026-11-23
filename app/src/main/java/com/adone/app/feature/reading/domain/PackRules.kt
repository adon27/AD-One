package com.adone.app.feature.reading.domain

import com.adone.app.core.util.JsonGuard
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** A set of books that travels as one file: bundled with the app, added from a file, or downloaded. */
data class ReadingPack(val name: String, val version: Int, val title: String, val books: List<Book>) {
    val cardCount: Int get() = books.sumOf { it.cards.size }
}

/** The answer of the checker: the pack when it passed, else the reasons (already fit to show). */
class PackVerdict(val pack: ReadingPack?, val errors: List<String>, val errorCount: Int) {
    val ok: Boolean get() = pack != null && errorCount == 0
}

/**
 * The rules a pack must meet before it is installed. A port of `tools/reading_packs.py`, rule for rule, so a
 * pack that the checker passes is a pack the app accepts. Pure (org.json only), never throws.
 *
 * Where the app is deliberately different from the script:
 *  - [check] with `anyCategory = true` accepts a category it does not know, as long as it is a plain short word.
 *    Such books are shown on the "More" shelf. (The script, and `anyCategory = false`, refuse them.)
 *  - a pack with no books at all, with more than [MAX_BOOKS] books, larger than [MAX_CHARS], or nested deeper
 *    than [MAX_DEPTH] is refused; the script has no such limits because it only reads our own files.
 *  - a pack name is at most [MAX_NAME] characters; title, author and year are at most [MAX_LINE] characters.
 *  - lengths are counted in characters as Python counts them (code points), not in UTF-16 units.
 *  - control characters and direction-override characters are replaced by a space in the text that is kept.
 */
object PackRules {
    const val MAX_BYTES = 5 * 1024 * 1024
    const val MAX_CHARS = MAX_BYTES
    const val MAX_DEPTH = 12
    const val MAX_BOOKS = 1000
    const val MAX_NAME = 40
    const val MAX_BOOK_ID = 24
    const val MAX_LINE = 200
    const val MAX_PACK_TITLE = 80

    /** At most this many reasons are kept; the count of all of them is still reported. */
    const val MAX_ERRORS = 40

    private val ID = Regex("[a-z0-9_]+")
    private val BOOK_KEYS = listOf("id", "title", "author", "year", "category", "why", "minutes", "cards")
    private val CARD_KEYS = setOf("id", "title", "body", "try")
    private val NOT_WORD = Regex("[^a-z0-9]+")

    fun validName(name: String): Boolean = name.length <= MAX_NAME && ID.matches(name)
    fun validBookId(id: String): Boolean = id.length <= MAX_BOOK_ID && ID.matches(id)

    /** A title as it is compared: lower case, with everything that is not a letter or digit turned into one space. */
    fun norm(title: String): String = NOT_WORD.replace(title.lowercase(Locale.ROOT), " ").trim()

    /** Length as Python's len() gives it. */
    fun len(text: String): Int = text.codePointCount(0, text.length)

    /** Text as it is kept: no control or direction-override characters, no outer spaces. */
    fun clean(text: String): String {
        var dirty = false
        for (ch in text) if (isUnwanted(ch)) { dirty = true; break }
        if (!dirty) return text.trim()
        val out = StringBuilder(text.length)
        for (ch in text) out.append(if (isUnwanted(ch)) ' ' else ch)
        return out.toString().trim()
    }

    private fun isUnwanted(ch: Char): Boolean =
        ch.code < 0x20 || ch.code == 0x7F || ch in '‪'..'‮' || ch in '⁦'..'⁩' || ch == '﻿'

    /** Collects reasons, keeping only the first [MAX_ERRORS]. */
    class Errors {
        private val kept = ArrayList<String>()
        var count = 0
            private set
        val list: List<String> get() = kept
        fun add(text: String) {
            count++
            if (kept.size < MAX_ERRORS) kept += text.take(300)
        }
    }

    /**
     * Checks one pack file. [seenIds] and [seenTitles] are what earlier files already hold (book id, or
     * normalised title, to the name of the file it is in) and are added to, exactly as the script does, so
     * calling this for every file in turn checks that ids and titles are unique everywhere. Pass fresh maps to
     * check a pack on its own.
     */
    fun check(
        text: String,
        where: String = "This pack",
        seenIds: MutableMap<String, String> = HashMap(),
        seenTitles: MutableMap<String, String> = HashMap(),
        anyCategory: Boolean = false,
    ): PackVerdict {
        val errors = Errors()
        val root = root(text, where, errors) ?: return PackVerdict(null, errors.list, errors.count)
        val name = root.opt("pack") as? String ?: ""
        if (!validName(name)) errors.add("$where: the pack name is missing or malformed")
        val version = wholeNumber(root.opt("version"))
        val title = (root.opt("title") as? String).orEmpty()
        if (version == null || version < 1 || title.isBlank()) errors.add("$where: needs a whole-number version and a title")
        val books = booksOf(root.opt("books"), where, errors, seenIds, seenTitles, anyCategory, name)
        if (books.isEmpty() && errors.count == 0) errors.add("$where: has no books")
        if (errors.count > 0) return PackVerdict(null, errors.list, errors.count)
        return PackVerdict(ReadingPack(name, version!!, clean(title).take(MAX_PACK_TITLE), books), emptyList(), 0)
    }

    /** Checks a file shaped like `library.json` (`{"books": [...]}`), with the same sharing of [seenIds] and [seenTitles]. */
    fun checkLibrary(
        text: String,
        where: String = "library.json",
        seenIds: MutableMap<String, String> = HashMap(),
        seenTitles: MutableMap<String, String> = HashMap(),
    ): PackVerdict {
        val errors = Errors()
        val root = root(text, where, errors) ?: return PackVerdict(null, errors.list, errors.count)
        val books = booksOf(root.opt("books"), where, errors, seenIds, seenTitles, false, "")
        if (errors.count > 0) return PackVerdict(null, errors.list, errors.count)
        return PackVerdict(ReadingPack("", 1, "", books), emptyList(), 0)
    }

    private fun root(text: String, where: String, errors: Errors): JSONObject? {
        if (text.length > MAX_CHARS) { errors.add("$where: the file is too large"); return null }
        if (JsonGuard.tooDeep(text, MAX_DEPTH)) { errors.add("$where: the file is not a book pack"); return null }
        return try {
            JSONObject(text)
        } catch (t: Throwable) {
            // JSONException for bad text; StackOverflowError and OutOfMemoryError are what hostile text can still cause.
            errors.add("$where: not valid JSON")
            null
        }
    }

    private fun booksOf(
        raw: Any?, where: String, errors: Errors,
        seenIds: MutableMap<String, String>, seenTitles: MutableMap<String, String>, anyCategory: Boolean, pack: String,
    ): List<Book> {
        if (raw == null || raw == JSONObject.NULL) return emptyList()
        val list = raw as? JSONArray
        if (list == null) { errors.add("$where: \"books\" must be a list"); return emptyList() }
        if (list.length() > MAX_BOOKS) { errors.add("$where: has more than $MAX_BOOKS books"); return emptyList() }
        val books = ArrayList<Book>()
        for (i in 0 until list.length()) {
            val o = list.opt(i) as? JSONObject
            if (o == null) { errors.add("$where: entry ${i + 1} is not a book"); continue }
            checkBook(o, where, errors, seenIds, seenTitles, anyCategory, pack)?.let { books += it }
        }
        return books
    }

    /** One book, as `check_book` in the script. Returns the book when nothing at all was wrong with it. */
    private fun checkBook(
        b: JSONObject, where: String, errors: Errors,
        seenIds: MutableMap<String, String>, seenTitles: MutableMap<String, String>, anyCategory: Boolean, pack: String,
    ): Book? {
        val label = ((b.opt("id") as? String) ?: (b.opt("title") as? String) ?: "?").take(40)
        for (k in BOOK_KEYS) if (!b.has(k) ) { errors.add("$where: book \"$label\" has no $k"); return null }
        val before = errors.count
        val bid = b.opt("id") as? String ?: ""
        val shown = bid.take(40)
        if (!validBookId(bid)) errors.add("$where: bad book id \"$shown\"")
        seenIds[bid]?.let { errors.add("$where: book id \"$shown\" is also in $it") }
        seenIds[bid] = where
        val title = b.opt("title") as? String ?: ""
        val author = b.opt("author") as? String ?: ""
        val year = b.opt("year") as? String
        val t = norm(title)
        seenTitles[t]?.let { errors.add("$where: \"${title.take(60)}\" is already in $it") }
        seenTitles[t] = where
        val category = b.opt("category") as? String ?: ""
        val categoryOk = category in ReadingCategories.keys || (anyCategory && ReadingCategories.wellFormed(category))
        if (!categoryOk) errors.add("$where: $shown has unknown category \"${category.take(30)}\"")
        if (year == null || title.isBlank() || author.isBlank()) errors.add("$where: $shown needs a title, an author and a year written as text")
        if (len(title) > MAX_LINE || len(author) > MAX_LINE || len(year.orEmpty()) > MAX_LINE) errors.add("$where: $shown has a title, author or year that is too long")
        val why = b.opt("why") as? String ?: ""
        if (len(why) !in 20..200) errors.add("$where: $shown 'why' must be 20 to 200 characters (is ${len(why)})")
        val minutes = wholeNumber(b.opt("minutes"))
        if (minutes == null || minutes !in 1..10) errors.add("$where: $shown minutes must be a whole number from 1 to 10")
        val array = b.opt("cards") as? JSONArray
        val count = array?.length() ?: 0
        if (count !in 4..8) errors.add("$where: $shown has $count cards (4 to 8 wanted)")
        val cards = ArrayList<IdeaCard>()
        // A hostile file may claim thousands of cards; the count is already an error, so only the first few are looked at.
        if (array != null) for (i in 1..minOf(count, 8)) {
            val c = array.opt(i - 1) as? JSONObject
            if (c == null) { errors.add("$where: $shown card $i is not a card"); continue }
            val cid = c.opt("id") as? String ?: ""
            val cardShown = cid.take(40)
            if (cid != "$bid$i") errors.add("$where: card \"$cardShown\" should be $shown$i")
            val cardTitle = c.opt("title") as? String ?: ""
            if (len(cardTitle) !in 4..70) errors.add("$where: card $cardShown title must be 4 to 70 characters")
            val body = c.opt("body") as? String ?: ""
            if (len(body) !in 180..650) errors.add("$where: card $cardShown body must be 180 to 650 characters (is ${len(body)})")
            var tryThis = ""
            if (c.has("try")) {
                tryThis = c.opt("try") as? String ?: ""
                if (len(tryThis) !in 10..220) errors.add("$where: card $cardShown 'try' must be 10 to 220 characters")
            }
            val extra = ArrayList<String>()
            val keys = c.keys()
            while (keys.hasNext()) { val k = keys.next(); if (k !in CARD_KEYS && extra.size < 5) extra += k.take(20) }
            if (extra.isNotEmpty()) errors.add("$where: card $cardShown has unknown fields ${extra.sorted()}")
            cards += IdeaCard(cid, bid, clean(cardTitle), clean(body), clean(tryThis))
        }
        if (errors.count != before) return null
        return Book(
            id = bid, title = clean(title), author = clean(author), year = clean(year.orEmpty()), category = category,
            why = clean(why), minutes = minutes ?: 1, cards = cards, pack = pack,
        )
    }

    /** A JSON whole number that fits an Int; a fraction, a text or true/false is not one. */
    private fun wholeNumber(value: Any?): Int? = when (value) {
        is Int -> value
        is Long -> if (value in Int.MIN_VALUE..Int.MAX_VALUE) value.toInt() else null
        else -> null
    }
}

/**
 * A pack file as it arrives (picked by the reader or downloaded): bytes, checked before anything else is done
 * with them. Pure, never throws. The same rules apply to both ways in.
 */
object PackFile {
    /** What the check found; [text] is the file as text, set only when [verdict] passed. */
    class Checked(val text: String?, val verdict: PackVerdict) {
        val pack: ReadingPack? get() = if (verdict.ok) verdict.pack else null
    }

    /** The bytes as text when they are well-formed UTF-8 (a leading byte-order mark is dropped), else null. */
    fun utf8(bytes: ByteArray): String? = try {
        val text = Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        if (text.startsWith('﻿')) text.substring(1) else text
    } catch (e: Exception) {
        null
    }

    /** Size, encoding and every rule of [PackRules] (unknown but well-formed categories go to "More"). */
    fun check(bytes: ByteArray, where: String = "This pack"): Checked {
        if (bytes.isEmpty()) return Checked(null, PackVerdict(null, listOf("$where: the file is empty"), 1))
        if (bytes.size > PackRules.MAX_BYTES) return Checked(null, PackVerdict(null, listOf("$where: the file is larger than 5 MB"), 1))
        val text = utf8(bytes) ?: return Checked(null, PackVerdict(null, listOf("$where: the file is not plain text (UTF-8)"), 1))
        val verdict = PackRules.check(text, where, anyCategory = true)
        return Checked(if (verdict.ok) text else null, verdict)
    }
}
