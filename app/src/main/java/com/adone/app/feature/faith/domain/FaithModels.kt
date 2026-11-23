package com.adone.app.feature.faith.domain

/** The language the content of the Faith screens is shown in. The rest of the app stays in English. */
enum class Lang(val key: String, val label: String) {
    EN("en", "English"), ML("ml", "മലയാളം"), BOTH("both", "Both");

    companion object { fun of(key: String?): Lang = entries.firstOrNull { it.key == key } ?: EN }
}

/** A text that exists in English, in Malayalam, or in both. Either side may be empty. */
data class Bi(val en: String = "", val ml: String = "") {
    val isEmpty: Boolean get() = en.isBlank() && ml.isBlank()

    /** The text in [lang]; when that side is empty, the other one. BOTH gives "English · Malayalam" on one line. */
    fun pick(lang: Lang): String = when (lang) {
        Lang.EN -> en.ifBlank { ml }
        Lang.ML -> ml.ifBlank { en }
        Lang.BOTH -> if (en.isNotBlank() && ml.isNotBlank() && en != ml) "$en · $ml" else en.ifBlank { ml }
    }

    /** True when [lang] (EN or ML) is missing but the other language is there. */
    fun missing(lang: Lang): Boolean = when (lang) {
        Lang.EN -> en.isBlank() && ml.isNotBlank()
        Lang.ML -> ml.isBlank() && en.isNotBlank()
        Lang.BOTH -> false
    }

    fun contains(query: String): Boolean = en.contains(query, ignoreCase = true) || ml.contains(query, ignoreCase = true)

    companion object { val EMPTY = Bi() }
}

// ───────────── Bible ─────────────

object Translations {
    const val DRB = "drb"
    const val CPDV = "cpdv"
    val keys = listOf(DRB, CPDV)
    fun valid(key: String?): String = if (key in keys) key!! else DRB
    fun shortName(key: String): String = if (key == CPDV) "CPDV" else "Douay-Rheims"
    fun fullName(key: String): String = if (key == CPDV) "Catholic Public Domain Version" else "Douay-Rheims Bible"
}

data class BibleBook(val code: String, val name: String, val nameMl: String, val newTestament: Boolean, val chapters: Int) {
    fun title(lang: Lang): String = Bi(name, nameMl).pick(lang)
}

/** `books.json` of one translation. */
data class BibleIndex(val key: String, val name: String, val note: String, val books: List<BibleBook>) {
    private val byCode: Map<String, BibleBook> = books.associateBy { it.code }
    val totalChapters: Int = books.sumOf { it.chapters }

    fun book(code: String): BibleBook? = byCode[code]
    fun position(code: String): Int = books.indexOfFirst { it.code == code }
    val oldTestament: List<BibleBook> get() = books.filter { !it.newTestament }
    val newTestament: List<BibleBook> get() = books.filter { it.newTestament }

    /** The chapter after (+1) or before (-1) the given one, crossing into the neighbouring book; null at either end. */
    fun step(code: String, chapter: Int, by: Int): ChapterRef? {
        val i = position(code)
        if (i < 0) return null
        val b = books[i]
        val next = chapter + by
        return when {
            next in 1..b.chapters -> ChapterRef(code, next)
            next < 1 -> books.getOrNull(i - 1)?.let { ChapterRef(it.code, it.chapters) }
            else -> books.getOrNull(i + 1)?.let { ChapterRef(it.code, 1) }
        }
    }
}

data class ChapterRef(val code: String, val chapter: Int)

/** The chapters of one book: each chapter is its verses, index 0 = verse 1, "" = verse absent in this translation. */
typealias Chapters = List<List<String>>

// ───────────── Lectionary ─────────────

data class LectReading(val label: Bi, val ref: String)

data class LectDay(val season: Bi, val title: Bi, val feast: Bi?, val readings: List<LectReading>)

data class Lectionary(val version: Int, val source: String, val note: String, val days: Map<String, LectDay>) {
    /** [isoDate] is "2026-11-29". */
    fun day(isoDate: String): LectDay? = days[isoDate]
}

// ───────────── Prayers ─────────────

data class PrayerGroup(val id: String, val name: Bi)

data class Prayer(val id: String, val group: String, val title: Bi, val text: Bi, val note: Bi?)

data class PrayerBook(val version: Int, val groups: List<PrayerGroup>, val prayers: List<Prayer>) {
    private val byId: Map<String, Prayer> = prayers.associateBy { it.id }
    fun prayer(id: String): Prayer? = byId[id]
    fun inGroup(groupId: String): List<Prayer> = prayers.filter { it.group == groupId }

    /** Prayers whose group is not listed, so that nothing in the file is unreachable. */
    val ungrouped: List<Prayer> get() { val known = groups.map { it.id }.toSet(); return prayers.filter { it.group !in known } }

    /** Title matches first, then matches in the text. Case-insensitive, both languages. */
    fun search(query: String, limit: Int = 100): List<Prayer> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val inTitle = prayers.filter { it.title.contains(q) }
        val inText = prayers.filter { !it.title.contains(q) && it.text.contains(q) }
        return (inTitle + inText).take(limit)
    }
}

// ───────────── Rosary ─────────────

data class Mystery(val title: Bi, val ref: String, val fruit: Bi)

data class RosarySet(val id: String, val name: Bi, val days: Set<Int>, val mysteries: List<Mystery>)

/** One line of the `steps` list. [decade] is true when the file itself marks the step as part of a decade. */
data class RosaryStep(val prayer: String, val count: Int, val label: Bi, val decade: Boolean = false)

data class RosaryData(val version: Int, val sets: List<RosarySet>, val steps: List<RosaryStep>) {
    fun set(id: String): RosarySet? = sets.firstOrNull { it.id == id }
}
