package com.adone.app.feature.faith.domain

import com.adone.app.core.util.JsonGuard
import org.json.JSONArray
import org.json.JSONObject

/**
 * Readers for the content files under `assets/faith/`. The files ship with the app (or are dropped in by an
 * updater), but they are still treated as input that may be missing, half written or wrong: every function
 * returns null for a file with nothing usable in it and skips single broken entries. None of them throws.
 * Android-free (org.json only), so they are covered by plain unit tests.
 */
object FaithParsers {
    /** The largest book (Psalms) is a few hundred kilobytes; a lectionary of several years stays under this too. */
    const val MAX_CHARS = 8 * 1024 * 1024
    const val MAX_BOOKS = 100
    const val MAX_CHAPTERS = 150
    const val MAX_VERSES = 200
    const val MAX_VERSE_CHARS = 4_000
    const val MAX_DAYS = 4_000
    const val MAX_READINGS = 12
    const val MAX_PRAYERS = 1_000
    const val MAX_PRAYER_CHARS = 40_000
    const val MAX_STEPS = 80

    private val ID = Regex("[A-Za-z0-9_-]{1,48}")
    private val DATE = Regex("\\d{4}-\\d{2}-\\d{2}")

    private inline fun <T> guarded(text: String?, depth: Int, block: (JSONObject) -> T?): T? = try {
        if (text.isNullOrBlank() || text.length > MAX_CHARS || JsonGuard.tooDeep(text, depth)) null else block(JSONObject(text))
    } catch (e: Exception) {
        null
    } catch (e: StackOverflowError) {
        null
    } catch (e: OutOfMemoryError) {
        null
    }

    /** A missing key, a JSON null and a non-text value all read as "". */
    private fun str(o: JSONObject, key: String, max: Int = 400): String = (o.opt(key) as? String)?.trim()?.take(max).orEmpty()

    /** `{"en": "...", "ml": "..."}`; a plain string is taken as English. */
    private fun bi(o: JSONObject, key: String, max: Int = 400): Bi = when (val v = o.opt(key)) {
        is JSONObject -> Bi(str(v, "en", max), str(v, "ml", max))
        is String -> Bi(v.trim().take(max), "")
        else -> Bi.EMPTY
    }

    private fun int(o: JSONObject, key: String, default: Int): Int = (o.opt(key) as? Number)?.toInt() ?: default

    // ───────────── Bible ─────────────

    fun bibleIndex(text: String?): BibleIndex? = guarded(text, 6) { root ->
        val list = root.optJSONArray("books") ?: return@guarded null
        val books = ArrayList<BibleBook>()
        val seen = HashSet<String>()
        for (i in 0 until minOf(list.length(), MAX_BOOKS)) {
            val o = list.optJSONObject(i) ?: continue
            val code = str(o, "code").uppercase()
            val name = str(o, "name", 80)
            val chapters = int(o, "chapters", 0)
            if (!RefParser.isCode(code) || name.isEmpty() || chapters !in 1..MAX_CHAPTERS || !seen.add(code)) continue
            books += BibleBook(code, name, str(o, "nameMl", 80), str(o, "testament").equals("NT", ignoreCase = true), chapters)
        }
        if (books.isEmpty()) null else BibleIndex(str(root, "key", 16), str(root, "name", 120), str(root, "note", 2000), books)
    }

    /** `<CODE>.json`: an array of chapters, each an array of verse strings. Anything that is not text reads as an absent verse. */
    fun chapters(text: String?): Chapters? = try {
        if (text.isNullOrBlank() || text.length > MAX_CHARS || JsonGuard.tooDeep(text, 4)) null else {
            val root = JSONArray(text)
            val out = ArrayList<List<String>>(root.length())
            for (c in 0 until minOf(root.length(), MAX_CHAPTERS)) {
                val arr = root.optJSONArray(c)
                if (arr == null) { out.add(emptyList()); continue }
                val verses = ArrayList<String>(arr.length())
                for (v in 0 until minOf(arr.length(), MAX_VERSES)) verses += ((arr.opt(v) as? String)?.trim()?.take(MAX_VERSE_CHARS).orEmpty())
                out.add(verses)
            }
            out.takeIf { book -> book.any { ch -> ch.any { it.isNotEmpty() } } }
        }
    } catch (e: Exception) {
        null
    } catch (e: StackOverflowError) {
        null
    } catch (e: OutOfMemoryError) {
        null
    }

    // ───────────── Lectionary ─────────────

    /** A file with no usable day is still a lectionary (it carries the source and validity note), as long as it has a `days` object. */
    fun lectionary(text: String?): Lectionary? = guarded(text, 8) { root ->
        val days = root.optJSONObject("days") ?: return@guarded null
        val out = HashMap<String, LectDay>()
        val keys = days.keys()
        while (keys.hasNext() && out.size < MAX_DAYS) {
            val date = keys.next()
            if (!DATE.matches(date)) continue
            val o = days.optJSONObject(date) ?: continue
            val readings = ArrayList<LectReading>()
            val arr = o.optJSONArray("readings")
            if (arr != null) for (i in 0 until minOf(arr.length(), MAX_READINGS)) {
                val r = arr.optJSONObject(i) ?: continue
                val ref = str(r, "ref", RefParser.MAX_CHARS)
                if (ref.isEmpty()) continue
                readings += LectReading(bi(r, "label", 120), ref)
            }
            val season = bi(o, "season", 160)
            val title = bi(o, "title", 240)
            val feast = bi(o, "feast", 240).takeIf { !it.isEmpty }
            if (readings.isEmpty() && season.isEmpty && title.isEmpty && feast == null) continue
            out[date] = LectDay(season, title, feast, readings)
        }
        Lectionary(int(root, "version", 0).coerceAtLeast(0), str(root, "source", 400), str(root, "note", 2000), out)
    }

    // ───────────── Prayers ─────────────

    fun prayers(text: String?): PrayerBook? = guarded(text, 8) { root ->
        val groups = ArrayList<PrayerGroup>()
        val groupIds = HashSet<String>()
        root.optJSONArray("groups")?.let { arr ->
            for (i in 0 until minOf(arr.length(), 100)) {
                val o = arr.optJSONObject(i) ?: continue
                val id = str(o, "id")
                if (!ID.matches(id) || !groupIds.add(id)) continue
                groups += PrayerGroup(id, bi(o, "name", 120).let { if (it.isEmpty) Bi(id) else it })
            }
        }
        val list = root.optJSONArray("prayers") ?: return@guarded null
        val prayers = ArrayList<Prayer>()
        val ids = HashSet<String>()
        for (i in 0 until minOf(list.length(), MAX_PRAYERS)) {
            val o = list.optJSONObject(i) ?: continue
            val id = str(o, "id")
            val title = bi(o, "title", 200)
            val body = bi(o, "text", MAX_PRAYER_CHARS)
            if (!ID.matches(id) || title.isEmpty || body.isEmpty || !ids.add(id)) continue
            prayers += Prayer(id, str(o, "group"), title, body, bi(o, "note", 2000).takeIf { !it.isEmpty })
        }
        if (prayers.isEmpty()) null else PrayerBook(int(root, "version", 0), groups, prayers)
    }

    // ───────────── Rosary ─────────────

    fun rosary(text: String?): RosaryData? = guarded(text, 8) { root ->
        val sets = ArrayList<RosarySet>()
        val ids = HashSet<String>()
        root.optJSONArray("sets")?.let { arr ->
            for (i in 0 until minOf(arr.length(), 12)) {
                val o = arr.optJSONObject(i) ?: continue
                val id = str(o, "id")
                if (!ID.matches(id) || !ids.add(id)) continue
                val days = HashSet<Int>()
                o.optJSONArray("days")?.let { d -> for (j in 0 until minOf(d.length(), 14)) (d.opt(j) as? Number)?.toInt()?.takeIf { it in 1..7 }?.let { days += it } }
                val mysteries = ArrayList<Mystery>()
                o.optJSONArray("mysteries")?.let { m ->
                    for (j in 0 until minOf(m.length(), 10)) {
                        val mo = m.optJSONObject(j) ?: continue
                        val title = bi(mo, "title", 200)
                        if (title.isEmpty) continue
                        mysteries += Mystery(title, str(mo, "ref", RefParser.MAX_CHARS), bi(mo, "fruit", 200))
                    }
                }
                if (mysteries.isEmpty()) continue
                sets += RosarySet(id, bi(o, "name", 120).let { if (it.isEmpty) Bi(id) else it }, days, mysteries)
            }
        }
        val steps = ArrayList<RosaryStep>()
        root.optJSONArray("steps")?.let { arr ->
            for (i in 0 until minOf(arr.length(), MAX_STEPS)) {
                val o = arr.optJSONObject(i) ?: continue
                val prayer = str(o, "prayer")
                if (!ID.matches(prayer)) continue
                val marked = o.opt("decade") == true || str(o, "part").equals("decade", ignoreCase = true) || str(o, "each").equals("decade", ignoreCase = true)
                steps += RosaryStep(prayer, int(o, "count", 1).coerceIn(1, 60), bi(o, "label", 160), marked)
            }
        }
        if (sets.isEmpty()) null else RosaryData(int(root, "version", 0), sets, steps)
    }
}
