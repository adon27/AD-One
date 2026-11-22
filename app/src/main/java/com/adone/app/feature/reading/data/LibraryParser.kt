package com.adone.app.feature.reading.data

import com.adone.app.core.util.JsonGuard
import com.adone.app.feature.reading.domain.Book
import com.adone.app.feature.reading.domain.IdeaCard
import com.adone.app.feature.reading.domain.Library
import com.adone.app.feature.reading.domain.ReadingCategories
import org.json.JSONException
import org.json.JSONObject

/**
 * Reads the library file. The file ships inside the app, but it is still treated as input that may be
 * damaged: a broken entry is skipped, and only a file with nothing usable in it is an error.
 * Android-free (org.json only), so the real content file is checked by a plain unit test.
 */
object LibraryParser {
    /** The shipped file is about 200 KB; anything far beyond that is not our file. */
    const val MAX_CHARS = 4 * 1024 * 1024

    /** @throws JSONException or IllegalArgumentException when the text is not a usable library. */
    fun parse(text: String): Library {
        require(text.length <= MAX_CHARS) { "library too large" }
        require(!JsonGuard.tooDeep(text, 16)) { "library nested too deeply" }
        val list = JSONObject(text).optJSONArray("books") ?: throw JSONException("no books")
        val books = ArrayList<Book>()
        val bookIds = HashSet<String>()
        val cardIds = HashSet<String>()
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            val id = text(o, "id")
            val title = text(o, "title")
            val category = text(o, "category")
            if (!ID.matches(id) || title.isEmpty() || category !in ReadingCategories.keys || id in bookIds) continue
            val cards = ArrayList<IdeaCard>()
            val array = o.optJSONArray("cards")
            if (array != null) for (j in 0 until array.length()) {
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
                why = text(o, "why"), minutes = o.optInt("minutes", 1).coerceIn(1, 600), cards = cards,
            )
        }
        require(books.isNotEmpty()) { "no usable books" }
        return Library(books)
    }

    private val ID = Regex("[A-Za-z0-9_-]{1,32}")

    /** A missing key, a JSON null and a non-text value all read as "". */
    private fun text(o: JSONObject, key: String): String = (o.opt(key) as? String)?.trim().orEmpty()
}
