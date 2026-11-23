package com.adone.app.feature.reading.data

import com.adone.app.core.util.JsonGuard
import com.adone.app.feature.reading.domain.Book
import com.adone.app.feature.reading.domain.IdeaCard
import com.adone.app.feature.reading.domain.Library
import com.adone.app.feature.reading.domain.PackRules
import com.adone.app.feature.reading.domain.ReadingCategories
import com.adone.app.feature.reading.domain.ReadingPack
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Reads the content files as they are opened every day: the built-in library and the packs. This reader is
 * the forgiving one (a broken entry is skipped and the rest is kept; only a file with nothing usable in it
 * is an error), because a file that is already on the phone must never stop the library from opening. The
 * strict check that decides whether a pack may be installed at all is [PackRules].
 * Android-free (org.json only), so the real content files are checked by a plain unit test.
 */
object LibraryParser {
    /** The largest content file there can be; anything beyond it is not our file. */
    const val MAX_CHARS = PackRules.MAX_CHARS
    private const val MAX_BOOKS = PackRules.MAX_BOOKS
    private const val MAX_CARDS = 40
    private const val MAX_TEXT = 4000

    /** @throws JSONException or IllegalArgumentException when the text is not a usable library. */
    fun parse(text: String): Library = Library(books(root(text), ""))

    /** The books of the built-in library file. Same errors as [parse]. */
    fun parseBooks(text: String): List<Book> = books(root(text), "")

    /**
     * A pack file. Broken books are skipped; a file without a usable name, version or book is refused.
     * @throws JSONException or IllegalArgumentException
     */
    fun parsePack(text: String): ReadingPack {
        val root = root(text)
        val name = text(root, "pack")
        require(PackRules.validName(name)) { "no pack name" }
        val version = root.opt("version") as? Int ?: 0
        require(version >= 1) { "no pack version" }
        val title = PackRules.clean(text(root, "title")).take(PackRules.MAX_PACK_TITLE).ifEmpty { name }
        return ReadingPack(name, version, title, books(root, name))
    }

    private fun root(text: String): JSONObject {
        require(text.length <= MAX_CHARS) { "library too large" }
        require(!JsonGuard.tooDeep(text, 16)) { "library nested too deeply" }
        return JSONObject(text)
    }

    private fun books(root: JSONObject, pack: String): List<Book> {
        val list: JSONArray = root.optJSONArray("books") ?: throw JSONException("no books")
        val books = ArrayList<Book>()
        val bookIds = HashSet<String>()
        val cardIds = HashSet<String>()
        for (i in 0 until minOf(list.length(), MAX_BOOKS)) {
            val o = list.optJSONObject(i) ?: continue
            val id = text(o, "id")
            val title = text(o, "title")
            val category = text(o, "category")
            // A category this version does not know is kept: the book is shown on the "More" shelf.
            if (!ID.matches(id) || title.isEmpty() || !ReadingCategories.wellFormed(category) || id in bookIds) continue
            val cards = ArrayList<IdeaCard>()
            val array = o.optJSONArray("cards")
            if (array != null) for (j in 0 until minOf(array.length(), MAX_CARDS)) {
                val c = array.optJSONObject(j) ?: continue
                val cardId = text(c, "id")
                val cardTitle = text(c, "title")
                val body = text(c, "body")
                if (!ID.matches(cardId) || cardTitle.isEmpty() || body.isEmpty() || !cardIds.add(cardId)) continue
                cards += IdeaCard(cardId, id, cardTitle, body, text(c, "try"))
            }
            if (cards.isEmpty()) continue
            bookIds += id
            books += Book(
                id = id, title = title, author = text(o, "author"), year = text(o, "year"), category = category,
                why = text(o, "why"), minutes = o.optInt("minutes", 1).coerceIn(1, 600), cards = cards, pack = pack,
            )
        }
        require(books.isNotEmpty()) { "no usable books" }
        return books
    }

    private val ID = Regex("[A-Za-z0-9_-]{1,32}")

    /** A missing key, a JSON null and a non-text value all read as "". Control characters never reach the screen. */
    private fun text(o: JSONObject, key: String): String = (o.opt(key) as? String)?.let { PackRules.clean(it).take(MAX_TEXT) }.orEmpty()
}
