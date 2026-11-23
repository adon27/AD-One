package com.adone.app.feature.faith.domain

import java.time.LocalDate

/** Which lectionary file is used, and how a day is described in one line. */
object Lectionaries {
    /**
     * The file bundled with the app is used unless a newer one was dropped into `files/faith/`:
     * the override wins only when it could be read and its version is higher (or nothing is bundled).
     */
    fun choose(bundled: Lectionary?, override: Lectionary?): Lectionary? = when {
        override == null -> bundled
        bundled == null -> override
        override.version > bundled.version -> override
        else -> bundled
    }

    /** Whether [candidate] should replace what is in use now ([current] may be null). */
    fun isNewer(candidate: Lectionary?, current: Lectionary?): Boolean =
        candidate != null && (current == null || candidate.version > current.version)

    fun iso(epochDay: Long): String = LocalDate.ofEpochDay(epochDay).toString()

    private val YEARS = Regex("(20\\d\\d)\\s*-\\s*(20\\d\\d)")

    /**
     * A short credit from the file's `source`: "Commission for Liturgy, Syro-Malabar Church (Panchangam 2025-26)"
     * when the source is the Commission's Panchangam, else the source without its web address. "" when empty.
     */
    fun credit(source: String): String {
        val s = source.trim()
        if (s.isEmpty()) return ""
        if (s.contains("Commission for Liturgy", ignoreCase = true)) {
            val years = YEARS.find(s)?.let { " (Panchangam ${it.groupValues[1]}-${it.groupValues[2].takeLast(2)})" }.orEmpty()
            return "Commission for Liturgy, Syro-Malabar Church$years"
        }
        return s.substringBefore(" - http").substringBefore(" http").trim().take(200)
    }

    /** "Season of Annunciation · First Sunday of Annunciation · Luke 1:5-25": season, day (or feast) and the first reading. */
    fun todayLine(day: LectDay, lang: Lang, bookName: (String) -> String): String {
        val parts = ArrayList<String>(3)
        day.season.pick(lang).takeIf { it.isNotBlank() }?.let { parts += it }
        (day.feast?.pick(lang)?.takeIf { it.isNotBlank() } ?: day.title.pick(lang)).takeIf { it.isNotBlank() }?.let { if (it !in parts) parts += it }
        day.readings.firstOrNull()?.let { parts += RefParser.display(it.ref, bookName) }
        return parts.joinToString(" · ").take(240)
    }
}

/** The one line Faith gives the app's "Today" briefing. */
object FaithBriefing {
    const val MAX = 110

    /**
     * "First Sunday of Annunciation · Luke 1:5-25 · Saint Andrew": the day (feast first) and the first reading;
     * the saint only when the line stays within [max]. Without readings: the saint alone. Null when there is nothing.
     */
    fun line(day: LectDay?, saintName: String?, bookName: (String) -> String, max: Int = MAX): String? {
        val parts = ArrayList<String>(2)
        if (day != null) {
            (day.feast?.en?.takeIf { it.isNotBlank() } ?: day.title.en.ifBlank { day.title.ml }).takeIf { it.isNotBlank() }?.let { parts += it }
            day.readings.firstOrNull()?.let { parts += RefParser.display(it.ref, bookName) }
        }
        val base = parts.joinToString(" · ")
        val saint = saintName?.trim().orEmpty()
        return when {
            base.isEmpty() && saint.isEmpty() -> null
            base.isEmpty() -> "Saint of the day: $saint".take(max)
            saint.isNotEmpty() && base.length + 3 + saint.length <= max -> "$base · $saint"
            else -> base.take(max)
        }
    }
}

// ───────────── Verse for today ─────────────

/**
 * References only; the words come from whichever translation is installed. Like the lectionary, the Psalms are
 * in Hebrew numbering (Psalm 23 is "The Lord is my shepherd") and are mapped with [Psalms] before loading.
 * Only psalm verses whose numbers are the same in both numberings are listed, so the verse shown is the one meant.
 */
object VerseOfDay {
    val refs: List<String> = listOf(
        "MAT 5:8", "PSA 23:1", "JHN 3:16-17", "PSA 27:1", "MAT 6:33", "LUK 1:37-38", "JHN 14:6", "PSA 119:105",
        "MAT 7:7-8", "PSA 121:1-2", "JHN 8:12", "MAT 11:28-30", "PSA 103:1-2", "LUK 6:36-38", "PSA 91:1-2", "JHN 15:5",
        "MAT 5:14-16", "MRK 10:14-15", "PSA 100:2", "JHN 11:25-26", "PSA 136:1", "LUK 1:46-49", "PSA 118:24", "JHN 14:27",
        "PSA 145:18", "MAT 18:20", "PSA 37:5", "JHN 13:34-35", "LUK 11:9-10", "PSA 130:1-2", "MRK 12:30-31", "PSA 16:11",
        "JHN 1:14", "MAT 22:37-39", "LUK 9:23", "PSA 133:1", "JHN 10:10-11", "PSA 127:1", "MAT 28:19-20", "JHN 6:35",
        "LUK 2:10-11", "JHN 15:12-13", "MRK 10:45", "JHN 16:33", "LUK 12:32", "JHN 14:1-3", "MAT 19:14", "JHN 20:29",
        "LUK 15:7", "MRK 11:24", "LUK 18:27", "JHN 1:1-5", "MRK 16:15", "LUK 23:42-43", "LUK 6:31", "MAT 16:24",
    )

    /** The same reference all day, the next one tomorrow, round the list for ever. */
    fun forDay(epochDay: Long): String = refs[Math.floorMod(epochDay, refs.size.toLong()).toInt()]
}

// ───────────── Rosary ─────────────

/** One thing to pray or think about while moving along the beads. */
data class Bead(
    val mystery: Boolean,
    /** Prayer id (empty for a mystery announcement). */
    val prayer: String,
    val label: Bi,
    /** "3 of 10" for repeated prayers; 1 of 1 otherwise. */
    val n: Int,
    val of: Int,
    /** 1..5 inside a decade, 0 in the opening and closing prayers. */
    val decade: Int,
)

object RosaryLogic {
    /** Used when the file has sets but no usable step list. The prayer ids are the conventional ones. */
    val DEFAULT_STEPS: List<RosaryStep> = listOf(
        RosaryStep("sign_of_cross", 1, Bi("Sign of the Cross", "കുരിശടയാളം")),
        RosaryStep("apostles_creed", 1, Bi("Apostles' Creed", "വിശ്വാസപ്രമാണം")),
        RosaryStep("our_father", 1, Bi("Our Father", "സ്വർഗ്ഗസ്ഥനായ പിതാവേ")),
        RosaryStep("hail_mary", 3, Bi("Hail Mary", "നന്മ നിറഞ്ഞ മറിയമേ")),
        RosaryStep("glory_be", 1, Bi("Glory Be", "ത്രിത്വസ്തുതി")),
        RosaryStep("our_father", 1, Bi("Our Father", "സ്വർഗ്ഗസ്ഥനായ പിതാവേ"), decade = true),
        RosaryStep("hail_mary", 10, Bi("Hail Mary", "നന്മ നിറഞ്ഞ മറിയമേ"), decade = true),
        RosaryStep("glory_be", 1, Bi("Glory Be", "ത്രിത്വസ്തുതി"), decade = true),
        RosaryStep("fatima_prayer", 1, Bi("O my Jesus", "ഓ എന്റെ ഈശോയേ"), decade = true),
        RosaryStep("hail_holy_queen", 1, Bi("Hail, Holy Queen", "പരിശുദ്ധ രാജ്ഞി")),
        RosaryStep("sign_of_cross", 1, Bi("Sign of the Cross", "കുരിശടയാളം")),
    )

    /** The custom of the Church when the file names no day for any set. ISO days: 1 = Monday. */
    private val CUSTOM = mapOf("joyful" to setOf(1, 6), "sorrowful" to setOf(2, 5), "glorious" to setOf(3, 7), "luminous" to setOf(4))

    /** The set prayed on [isoDay] (1 = Monday … 7 = Sunday): the file's own days first, then custom, then the first set. */
    fun setForDay(data: RosaryData, isoDay: Int): RosarySet? =
        data.sets.firstOrNull { isoDay in it.days }
            ?: data.sets.firstOrNull { it.days.isEmpty() && isoDay in CUSTOM[it.id.lowercase()].orEmpty() }
            ?: data.sets.firstOrNull()

    private fun closesDecade(id: String): Boolean = id.lowercase().let { "glory" in it || "fatima" in it || "my_jesus" in it || "decade" in it }

    /**
     * Every bead of the Rosary for [set], in order. The step list of the file is read in one of three ways:
     *  - some steps are marked as the decade: they are repeated once per mystery, each time after its announcement;
     *  - exactly one step is said ten times: that step, the single prayer before it and the "Glory Be" / Fatima
     *    prayers after it are taken as the decade and repeated;
     *  - one ten-fold step per mystery: the list is already written out in full and is followed as it is, with
     *    each mystery announced before its decade.
     */
    fun beads(data: RosaryData, set: RosarySet): List<Bead> {
        val mysteries = set.mysteries
        var steps = data.steps
        if (steps.none { it.count == 10 } && steps.none { it.decade }) steps = DEFAULT_STEPS
        val out = ArrayList<Bead>()
        fun add(step: RosaryStep, decade: Int) { for (i in 1..step.count) out += Bead(false, step.prayer, step.label, i, step.count, decade) }
        fun announce(i: Int) { out += Bead(true, "", mysteries[i].title, i + 1, mysteries.size, i + 1) }

        val marked = steps.indices.filter { steps[it].decade }
        val tens = steps.indices.filter { steps[it].count == 10 }
        val block: IntRange? = when {
            marked.isNotEmpty() -> marked.first()..marked.last()
            tens.size == 1 -> {
                val t = tens[0]
                val start = if (t > 0 && steps[t - 1].count == 1) t - 1 else t
                var end = t
                while (end + 1 < steps.size && steps[end + 1].count == 1 && closesDecade(steps[end + 1].prayer)) end++
                start..end
            }
            else -> null
        }
        if (block != null) {
            for (i in 0 until block.first) add(steps[i], 0)
            for (m in mysteries.indices) { announce(m); for (i in block) add(steps[i], m + 1) }
            for (i in block.last + 1 until steps.size) add(steps[i], 0)
            return out
        }
        // Written out in full: find where each decade starts (the single prayer before its ten, when there is one).
        val starts = tens.mapIndexed { k, t -> if (t > 0 && steps[t - 1].count == 1 && (k == 0 || t - 1 > tens[k - 1])) t - 1 else t }.take(mysteries.size)
        val length = if (starts.size >= 2) starts[1] - starts[0] else steps.size
        for (i in steps.indices) {
            val k = starts.indexOfLast { it <= i }
            if (k >= 0 && starts[k] == i) announce(k)
            val inside = k >= 0 && (k < starts.lastIndex || i < starts[k] + length)
            add(steps[i], if (inside) k + 1 else 0)
        }
        return out
    }

    /** Where to continue: the saved place when it belongs to this set and is not past the end, else the start. */
    fun resume(saved: RosaryPlace, setId: String, beads: Int): Int =
        if (saved.setId == setId && saved.index in 0 until beads) saved.index else 0
}

// ───────────── Reading plans ─────────────

class PlanDef(val id: String, val title: String, val days: Int, /** Null means the whole Bible. */ val codes: List<String>?, val about: String)

object Plans {
    const val YEAR = "year"
    const val GOSPELS = "gospels90"

    val all: List<PlanDef> = listOf(
        PlanDef(YEAR, "Bible in a year", 365, null, "All 73 books in order, three or four chapters a day."),
        PlanDef(GOSPELS, "Gospels in 90 days", 90, listOf("MAT", "MRK", "LUK", "JHN"), "Matthew, Mark, Luke and John, a chapter a day."),
    )

    fun plan(id: String): PlanDef? = all.firstOrNull { it.id == id }

    fun chapters(index: BibleIndex, plan: PlanDef): List<ChapterRef> {
        val books = if (plan.codes == null) index.books else plan.codes.mapNotNull { index.book(it) }
        val out = ArrayList<ChapterRef>()
        for (b in books) for (c in 1..b.chapters) out += ChapterRef(b.code, c)
        return out
    }

    /**
     * The chapters of each day, shared out as evenly as whole chapters allow. A plan never has an empty day:
     * with fewer chapters than days (the Gospels have 89) it is one chapter a day and ends early.
     */
    fun days(index: BibleIndex, plan: PlanDef): List<List<ChapterRef>> {
        val all = chapters(index, plan)
        val total = all.size
        if (total == 0) return emptyList()
        val n = minOf(plan.days, total)
        return List(n) { d -> all.subList((d.toLong() * total / n).toInt(), ((d + 1).toLong() * total / n).toInt()) }
    }

    /** "Genesis 1-3", "Genesis 50; Exodus 1-2". */
    fun label(day: List<ChapterRef>, bookName: (String) -> String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < day.size) {
            var j = i
            while (j + 1 < day.size && day[j + 1].code == day[i].code && day[j + 1].chapter == day[j].chapter + 1) j++
            if (sb.isNotEmpty()) sb.append("; ")
            sb.append(bookName(day[i].code)).append(' ').append(day[i].chapter)
            if (j > i) sb.append('-').append(day[j].chapter)
            i = j + 1
        }
        return sb.toString()
    }

    /** The first day not ticked yet, or null when the plan is finished. */
    fun next(progress: PlanProgress, totalDays: Int): Int? = (0 until totalDays).firstOrNull { it !in progress.doneOn }

    /** Days in a row with at least one tick, ending today, or yesterday when today has none yet. */
    fun streak(tickDays: Collection<Long>, today: Long): Int {
        val set = tickDays.toHashSet()
        var day = if (today in set) today else today - 1
        var n = 0
        while (day in set) { n++; day-- }
        return n
    }

    fun toggle(progress: PlanProgress, dayIndex: Int, today: Long): PlanProgress =
        if (dayIndex in progress.doneOn) progress.copy(doneOn = progress.doneOn - dayIndex)
        else progress.copy(startedOn = if (progress.startedOn == 0L) today else progress.startedOn, doneOn = progress.doneOn + (dayIndex to today))
}

// ───────────── Search ─────────────

data class SearchHit(val code: String, val chapter: Int, val verse: Int, val text: String)

data class SearchResult(val hits: List<SearchHit>, /** There were more matches than [BibleSearch.MAX_HITS]. */ val truncated: Boolean, /** Books that could not be read. */ val missing: Int) {
    companion object { val EMPTY = SearchResult(emptyList(), truncated = false, missing = 0) }
}

object BibleSearch {
    const val MAX_HITS = 200
    const val MIN_CHARS = 2
    const val MAX_TERMS = 6

    /** The words of the query; a verse matches when it contains every one of them (any order, any case). */
    fun terms(query: String): List<String> =
        query.trim().split(Regex("\\s+")).map { it.trim('"', '\'', ',', '.', ';', ':', '?', '!') }.filter { it.isNotEmpty() }.map { it.lowercase() }.distinct().take(MAX_TERMS)
            .takeIf { list -> list.sumOf { it.length } >= MIN_CHARS }.orEmpty()

    fun matches(text: String, terms: List<String>): Boolean = terms.isNotEmpty() && terms.all { text.contains(it, ignoreCase = true) }

    /** Adds matches from one book to [into] until it holds [limit]. Returns false when the limit stopped it. */
    fun inBook(code: String, chapters: Chapters, terms: List<String>, limit: Int, into: MutableList<SearchHit>): Boolean {
        for (c in chapters.indices) {
            val verses = chapters[c]
            for (v in verses.indices) {
                val text = verses[v]
                if (text.isEmpty() || !matches(text, terms)) continue
                if (into.size >= limit) return false
                into += SearchHit(code, c + 1, v + 1, text)
            }
        }
        return true
    }

    /**
     * Searches [books] one after another. [load] reads one book and should not keep it: only one book is held
     * at a time, so memory stays at a single book however large the Bible is. [load] may suspend and may throw
     * CancellationException to stop the search.
     */
    inline fun run(books: List<BibleBook>, query: String, limit: Int = MAX_HITS, load: (String) -> Chapters?): SearchResult {
        val terms = terms(query)
        if (terms.isEmpty()) return SearchResult.EMPTY
        val hits = ArrayList<SearchHit>()
        var missing = 0
        var truncated = false
        for (b in books) {
            val chapters = load(b.code)
            if (chapters == null) { missing++; continue }
            if (!inBook(b.code, chapters, terms, limit, hits)) { truncated = true; break }
        }
        return SearchResult(hits, truncated, missing)
    }
}
