package com.adone.app.feature.snippets.domain

import com.adone.app.core.util.JsonGuard
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** A piece of text the user pastes often: an address, a bank detail, a canned reply. */
data class Snippet(
    val id: String,
    val title: String,
    val text: String,
    /** One optional tag, lower case, "" for none. */
    val tag: String = "",
    val pinned: Boolean = false,
    /** Masked on screen, never searched by its text, and copied as a sensitive clip. */
    val sensitive: Boolean = false,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

data class SnippetErrors(val title: String? = null, val text: String? = null) {
    val ok get() = title == null && text == null
}

/** Pure rules for snippets (unit tested). */
object SnippetRules {
    const val MAX_TITLE = 80
    const val MAX_TEXT = 10_000
    const val MAX_TAG = 30
    const val MAX_SNIPPETS = 500
    const val UNTITLED = "Untitled snippet"
    const val MASK = "••••••••"

    private val SPACES = Regex("\\s+")

    fun cleanTitle(raw: String): String = raw.replace(SPACES, " ").trim().take(MAX_TITLE).trim()

    /** Lower case, no leading '#', inner whitespace collapsed. */
    fun cleanTag(raw: String): String =
        raw.trim().trimStart('#').replace(SPACES, " ").trim().lowercase(Locale.ROOT).take(MAX_TAG).trim()

    /** A title for a snippet that has none: its first non-blank line. */
    fun titleFrom(text: String): String {
        val first = text.lineSequence().firstOrNull { it.isNotBlank() } ?: return UNTITLED
        return first.replace(SPACES, " ").trim().take(60).trim().ifBlank { UNTITLED }
    }

    /**
     * A sensitive snippet must be given a title by the user: deriving one from its text would put part of
     * the hidden text on screen and into search.
     */
    fun validate(title: String, text: String, sensitive: Boolean): SnippetErrors = SnippetErrors(
        title = when {
            title.trim().length > MAX_TITLE -> "Title must be at most $MAX_TITLE characters"
            sensitive && title.isBlank() -> "Give a sensitive snippet a title, because its text is hidden"
            else -> null
        },
        text = when {
            text.isBlank() -> "Text is required"
            text.length > MAX_TEXT -> "Text must be at most $MAX_TEXT characters"
            else -> null
        },
    )

    /** Builds the stored snippet from form input that passed [validate]. */
    fun build(existing: Snippet?, id: String, title: String, text: String, tag: String, pinned: Boolean, sensitive: Boolean, now: Long): Snippet {
        val body = text.take(MAX_TEXT)
        return Snippet(
            id = existing?.id ?: id,
            title = cleanTitle(title).ifBlank { if (sensitive) UNTITLED else titleFrom(body) },
            text = body, tag = cleanTag(tag), pinned = pinned, sensitive = sensitive,
            createdAt = existing?.createdAt ?: now, updatedAt = now,
        )
    }

    /** What the list shows under the title. Never any part of a sensitive text. */
    fun preview(s: Snippet, max: Int = 120): String =
        if (s.sensitive) MASK else s.text.replace(SPACES, " ").trim().let { if (it.length <= max) it else it.take(max).trimEnd() + "…" }

    /** Pinned first, then most recently changed, then by title so the order is stable. */
    fun sorted(all: List<Snippet>): List<Snippet> =
        all.sortedWith(compareByDescending<Snippet> { it.pinned }.thenByDescending { it.updatedAt }.thenBy { it.title.lowercase(Locale.ROOT) })

    fun tags(all: List<Snippet>): List<String> = all.map { it.tag }.filter { it.isNotEmpty() }.distinct().sorted()

    /**
     * Case-insensitive substring match on title and tag, and on the text unless the snippet is sensitive:
     * otherwise typing guesses into the search box would reveal what a hidden text contains.
     */
    fun matches(s: Snippet, query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        return s.title.contains(q, ignoreCase = true) || s.tag.contains(q, ignoreCase = true) ||
            (!s.sensitive && s.text.contains(q, ignoreCase = true))
    }

    /** The list on screen. [tag] null shows every tag. */
    fun visible(all: List<Snippet>, query: String, tag: String?): List<Snippet> =
        sorted(all.filter { (tag == null || it.tag == tag) && matches(it, query) })

    /** For the app-wide search. Same matching as on the snippets screen. */
    fun search(all: List<Snippet>, query: String, limit: Int): List<Snippet> {
        val q = query.trim()
        if (q.isEmpty() || limit <= 0) return emptyList()
        return sorted(all.filter { matches(it, q) }).take(limit)
    }

    /** The few words a search result shows next to the title. Never the text. */
    fun hitDetail(s: Snippet): String = when {
        s.sensitive -> "Sensitive snippet"
        s.tag.isNotEmpty() -> "Snippet · ${s.tag}"
        else -> "Snippet"
    }

    fun validId(id: String): Boolean = id.isNotEmpty() && id.length <= 64 && id.all { it.isLetterOrDigit() || it == '-' }
}

/**
 * The store's file as JSON text: `{"version":1,"snippets":[…]}`.
 * Reading never throws. Every value is brought back into its allowed range, entries that make no sense are
 * left out, and a file that is not JSON at all gives null so the caller can keep it aside instead of
 * overwriting it.
 */
object SnippetJson {
    const val VERSION = 1

    /** Larger than the largest file this feature writes (500 snippets of 10,000 characters, escaped). */
    const val MAX_FILE_BYTES = 24L * 1024 * 1024

    fun encode(snippets: List<Snippet>): String {
        val a = JSONArray()
        snippets.take(SnippetRules.MAX_SNIPPETS).forEach { s ->
            a.put(
                JSONObject().put("id", s.id).put("title", s.title).put("text", s.text).put("tag", s.tag)
                    .put("pinned", s.pinned).put("sensitive", s.sensitive).put("createdAt", s.createdAt).put("updatedAt", s.updatedAt)
            )
        }
        return JSONObject().put("version", VERSION).put("snippets", a).toString()
    }

    // org.json turns a JSON null into the text "null" when asked for a string: only real strings are accepted here.
    private fun str(o: JSONObject, key: String): String = o.opt(key) as? String ?: ""
    private fun bool(o: JSONObject, key: String): Boolean = o.opt(key) == true
    private fun long(o: JSONObject, key: String): Long = ((o.opt(key) as? Number)?.toLong() ?: 0L).coerceAtLeast(0L)

    /** Empty list for an empty file, null for text that is not a snippets file. */
    fun decode(text: String): List<Snippet>? {
        if (text.isBlank()) return emptyList()
        val root = try {
            if (JsonGuard.tooDeep(text, 8)) return null
            JSONObject(text)
        } catch (e: Exception) {
            return null
        } catch (e: StackOverflowError) {
            return null
        } catch (e: OutOfMemoryError) {
            return null
        }
        val a = root.optJSONArray("snippets") ?: return null
        val out = ArrayList<Snippet>()
        val seen = HashSet<String>()
        // A hostile file can hold millions of entries: look at a bounded number, keep at most the cap.
        for (i in 0 until minOf(a.length(), SnippetRules.MAX_SNIPPETS * 4)) {
            if (out.size >= SnippetRules.MAX_SNIPPETS) break
            val o = a.optJSONObject(i) ?: continue
            val id = str(o, "id")
            val body = str(o, "text").take(SnippetRules.MAX_TEXT)
            if (!SnippetRules.validId(id) || body.isBlank() || !seen.add(id)) continue
            val sensitive = bool(o, "sensitive")
            val created = long(o, "createdAt")
            out += Snippet(
                id = id,
                title = SnippetRules.cleanTitle(str(o, "title")).ifBlank { if (sensitive) SnippetRules.UNTITLED else SnippetRules.titleFrom(body) },
                text = body, tag = SnippetRules.cleanTag(str(o, "tag")), pinned = bool(o, "pinned"), sensitive = sensitive,
                createdAt = created, updatedAt = long(o, "updatedAt").coerceAtLeast(created),
            )
        }
        return out
    }
}
