package com.adone.app.feature.faith.domain

import com.adone.app.core.util.JsonSafe
import org.json.JSONArray
import org.json.JSONObject

/** What the reader did to one verse: a bookmark, a highlight colour (0 = none), a note, or any mix of them. */
data class Mark(val bookmark: Boolean = false, val color: Int = 0, val note: String = "", val updatedAt: Long = 0) {
    val isEmpty: Boolean get() = !bookmark && color == 0 && note.isBlank()
}

data class PlanProgress(
    /** Epoch day of the first tick; 0 = not started. */
    val startedOn: Long = 0,
    /** Day of the plan (0-based) to the epoch day it was ticked on. */
    val doneOn: Map<Int, Long> = emptyMap(),
)

/** Where the guided Rosary was left. */
data class RosaryPlace(val setId: String = "", val index: Int = 0, val day: Long = 0)

/** Everything the user has set or made in Faith. One small JSON document, `files/faith/state.json`. */
data class FaithState(
    val lang: Lang = Lang.EN,
    /** Default language of the prayer screens: [Lang.EN] or [Lang.ML]. */
    val prayerLang: Lang = Lang.EN,
    val translation: String = Translations.DRB,
    /** Step of the reading size, 0..[MAX_SIZE]. */
    val textSize: Int = 1,
    val lastBook: String = "",
    val lastChapter: Int = 0,
    /** Key is [markKey]. */
    val marks: Map<String, Mark> = emptyMap(),
    /** Favourite prayers (prayer ids). */
    val favourites: Set<String> = emptySet(),
    /** Favourite saints (saint ids). */
    val saintFavourites: Set<String> = emptySet(),
    val plans: Map<String, PlanProgress> = emptyMap(),
    val rosary: RosaryPlace = RosaryPlace(),
    /** Minute of the day of the "Daily reading" reminder; -1 = off. */
    val reminderMinute: Int = -1,
) {
    fun mark(code: String, chapter: Int, verse: Int): Mark? = marks[markKey(code, chapter, verse)]
    fun plan(id: String): PlanProgress = plans[id] ?: PlanProgress()

    /** Changes the marks of several verses at once; marks that end up empty are removed. Refused beyond [MAX_MARKS]. */
    fun withMarks(code: String, chapter: Int, verses: Iterable<Int>, now: Long, change: (Mark) -> Mark): FaithState {
        val next = HashMap(marks)
        for (v in verses) {
            val key = markKey(code, chapter, v)
            val changed = change(next[key] ?: Mark()).copy(updatedAt = now)
            if (changed.isEmpty) next.remove(key) else if (key in next || next.size < MAX_MARKS) next[key] = changed
        }
        return copy(marks = next)
    }

    companion object {
        const val MAX_SIZE = 4
        const val MAX_MARKS = 3_000
        const val MAX_NOTE = 1_000
        const val MAX_FAVOURITES = 1_000
        const val COLORS = 4

        fun markKey(code: String, chapter: Int, verse: Int): String = "$code.$chapter.$verse"

        /** (code, chapter, verse) of a key written by [markKey], else null. */
        fun parseKey(key: String): Triple<String, Int, Int>? {
            val p = key.split('.')
            if (p.size != 3 || !RefParser.isCode(p[0])) return null
            val c = p[1].toIntOrNull() ?: return null
            val v = p[2].toIntOrNull() ?: return null
            return if (c in 1..RefParser.MAX_CHAPTER && v in 1..RefParser.MAX_VERSE) Triple(p[0], c, v) else null
        }
    }
}

/** A mark with the verse it sits on, for the lists of bookmarks and notes. */
data class MarkedVerse(val code: String, val chapter: Int, val verse: Int, val mark: Mark)

object FaithMarks {
    /** Newest first. [index] gives canonical order as a tie-break only. */
    fun list(state: FaithState): List<MarkedVerse> =
        state.marks.mapNotNull { (k, m) -> FaithState.parseKey(k)?.let { MarkedVerse(it.first, it.second, it.third, m) } }
            .sortedWith(compareByDescending<MarkedVerse> { it.mark.updatedAt }.thenBy { it.code }.thenBy { it.chapter }.thenBy { it.verse })

    /** Marks whose note contains [query]. */
    fun searchNotes(state: FaithState, query: String, limit: Int): List<MarkedVerse> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return list(state).filter { it.mark.note.contains(q, ignoreCase = true) }.take(limit)
    }
}

/** The state file. Reading brings every value back into its allowed range; a file that is not ours decodes to null. */
object FaithCodec {
    private const val FORMAT = 1
    private val ID = Regex("[A-Za-z0-9_-]{1,48}")
    private val SAINT_ID = Regex("[A-Za-z0-9_-]{1,64}")

    fun encode(s: FaithState): String {
        val marks = JSONObject()
        for ((k, m) in s.marks) {
            marks.put(k, JSONObject().apply {
                if (m.bookmark) put("b", true)
                if (m.color != 0) put("c", m.color)
                if (m.note.isNotEmpty()) put("n", m.note)
                put("t", m.updatedAt)
            })
        }
        val plans = JSONObject()
        for ((id, p) in s.plans) {
            val done = JSONObject()
            for ((d, on) in p.doneOn) done.put(d.toString(), on)
            plans.put(id, JSONObject().put("started", p.startedOn).put("done", done))
        }
        return JSONObject()
            .put("faith", FORMAT)
            .put("lang", s.lang.key)
            .put("prayerLang", s.prayerLang.key)
            .put("translation", s.translation)
            .put("textSize", s.textSize)
            .put("lastBook", s.lastBook)
            .put("lastChapter", s.lastChapter)
            .put("marks", marks)
            .put("favourites", JSONArray(s.favourites.toList()))
            .put("saintFavourites", JSONArray(s.saintFavourites.toList()))
            .put("plans", plans)
            .put("rosary", JSONObject().put("set", s.rosary.setId).put("index", s.rosary.index).put("day", s.rosary.day))
            .put("reminderMinute", s.reminderMinute)
            .toString()
    }

    fun decode(text: String): FaithState? {
        val o = JsonSafe.obj(text) ?: return null
        if (!o.has("faith")) return null
        val marks = HashMap<String, Mark>()
        o.optJSONObject("marks")?.let { m ->
            val keys = m.keys()
            while (keys.hasNext() && marks.size < FaithState.MAX_MARKS) {
                val key = keys.next()
                val triple = FaithState.parseKey(key) ?: continue
                val mo = m.optJSONObject(key) ?: continue
                val mark = Mark(
                    bookmark = mo.optBoolean("b", false),
                    color = mo.optInt("c", 0).coerceIn(0, FaithState.COLORS),
                    note = JsonSafe.text(mo, "n", FaithState.MAX_NOTE),
                    updatedAt = mo.optLong("t", 0).coerceAtLeast(0),
                )
                if (!mark.isEmpty) marks[FaithState.markKey(triple.first, triple.second, triple.third)] = mark
            }
        }
        val favourites = LinkedHashSet<String>()
        o.optJSONArray("favourites")?.let { a ->
            for (i in 0 until minOf(a.length(), FaithState.MAX_FAVOURITES)) (a.opt(i) as? String)?.takeIf { ID.matches(it) }?.let { favourites += it }
        }
        val saintFavourites = LinkedHashSet<String>()
        o.optJSONArray("saintFavourites")?.let { a ->
            for (i in 0 until minOf(a.length(), FaithState.MAX_FAVOURITES)) (a.opt(i) as? String)?.takeIf { SAINT_ID.matches(it) }?.let { saintFavourites += it }
        }
        val plans = HashMap<String, PlanProgress>()
        o.optJSONObject("plans")?.let { p ->
            for (def in Plans.all) {
                val po = p.optJSONObject(def.id) ?: continue
                val done = HashMap<Int, Long>()
                po.optJSONObject("done")?.let { d ->
                    val keys = d.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val index = k.toIntOrNull()?.takeIf { it in 0 until def.days } ?: continue
                        val on = d.optLong(k, -1)
                        if (JsonSafe.validDay(on)) done[index] = on
                    }
                }
                plans[def.id] = PlanProgress(po.optLong("started", 0).takeIf { JsonSafe.validDay(it) } ?: 0, done)
            }
        }
        val r = o.optJSONObject("rosary")
        val lastBook = JsonSafe.line(o, "lastBook", 3).takeIf { RefParser.isCode(it) }.orEmpty()
        return FaithState(
            lang = Lang.of(o.optString("lang")),
            prayerLang = Lang.of(o.optString("prayerLang")).let { if (it == Lang.ML) Lang.ML else Lang.EN },
            translation = Translations.valid(o.optString("translation")),
            textSize = o.optInt("textSize", 1).coerceIn(0, FaithState.MAX_SIZE),
            lastBook = lastBook,
            lastChapter = if (lastBook.isEmpty()) 0 else o.optInt("lastChapter", 0).coerceIn(0, RefParser.MAX_CHAPTER),
            marks = marks,
            favourites = favourites,
            saintFavourites = saintFavourites,
            plans = plans,
            rosary = if (r == null) RosaryPlace() else RosaryPlace(
                setId = JsonSafe.line(r, "set", 48).takeIf { ID.matches(it) }.orEmpty(),
                index = r.optInt("index", 0).coerceIn(0, 2_000),
                day = r.optLong("day", 0).takeIf { JsonSafe.validDay(it) } ?: 0,
            ),
            reminderMinute = o.optInt("reminderMinute", -1).let { if (it in 0..1439) it else -1 },
        )
    }
}
