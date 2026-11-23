package com.adone.app.feature.faith.domain

/**
 * One continuous run of verses in one book: from [startChapter]:[startVerse] to [endChapter]:[endVerse], both
 * included. [startVerse] 1 with [endVerse] [END] means "to the end of the chapter" (a whole chapter or chapters).
 */
data class VerseSpan(val code: String, val startChapter: Int, val startVerse: Int, val endChapter: Int, val endVerse: Int) {
    val wholeChapters: Boolean get() = startVerse == 1 && endVerse == END

    companion object {
        const val END = Int.MAX_VALUE
        fun verse(code: String, chapter: Int, verse: Int) = VerseSpan(code, chapter, verse, chapter, verse)
        fun verses(code: String, chapter: Int, from: Int, to: Int) = VerseSpan(code, chapter, from, chapter, to)
        fun chapter(code: String, chapter: Int) = VerseSpan(code, chapter, 1, chapter, END)
    }
}

/** What a reference string meant. [bad] lists the passages that could not be understood (they are left out of [spans]). */
data class ParsedRef(val spans: List<VerseSpan>, val bad: List<String>) {
    val ok: Boolean get() = spans.isNotEmpty() && bad.isEmpty()
    val first: VerseSpan? get() = spans.firstOrNull()
}

/**
 * Reads references as the content files write them:
 *
 *     LUK 1:5            one verse
 *     LUK 1:5-25         a run of verses
 *     LUK 1:5-25,30      runs and single verses in the same chapter (a part may also name a chapter: 1:5-8,2:1-3)
 *     LUK 1:26-2:4       across chapters
 *     PSA 23             a whole chapter (PSA 23-24: whole chapters)
 *     ISA 40:1-11; 41:1-4    several passages; one without a book code is in the book of the one before
 *
 * Tolerant of spacing, lower case, en dashes and verse letters ("5a"). Never throws.
 */
object RefParser {
    const val MAX_CHARS = 200
    const val MAX_PASSAGES = 12
    const val MAX_CHAPTER = 150
    const val MAX_VERSE = 200

    private val CODE = Regex("^([1-4A-Za-z][A-Za-z]{2})\\s+(.+)$")
    private val POINT = Regex("^(\\d{1,3})[a-z]?(?::(\\d{1,3})[a-z]?)?$")

    fun isCode(text: String): Boolean = text.length == 3 && (text[0] in 'A'..'Z' || text[0] in '1'..'4') && text[1] in 'A'..'Z' && text[2] in 'A'..'Z'

    fun parse(ref: String?): ParsedRef {
        val text = ref.orEmpty().trim()
        if (text.isEmpty() || text.length > MAX_CHARS) return ParsedRef(emptyList(), if (text.isEmpty()) emptyList() else listOf(text.take(40)))
        val spans = ArrayList<VerseSpan>()
        val bad = ArrayList<String>()
        var code: String? = null
        for (raw in text.split(';').take(MAX_PASSAGES)) {
            var passage = raw.trim().replace('–', '-').replace('—', '-')
            if (passage.isEmpty()) continue
            val m = CODE.find(passage)
            if (m != null) {
                val c = m.groupValues[1].uppercase()
                if (!isCode(c)) { bad += passage; code = null; continue }
                code = c
                passage = m.groupValues[2]
            }
            val book = code
            if (book == null) { bad += passage; continue }
            val parsed = passage(book, passage.filterNot { it.isWhitespace() })
            if (parsed == null) bad += raw.trim() else spans += parsed
        }
        return ParsedRef(spans, bad)
    }

    /** The part after the book code, without spaces: "1:5-25,30". Null when any piece of it is wrong. */
    private fun passage(code: String, text: String): List<VerseSpan>? {
        if (text.isEmpty()) return null
        val out = ArrayList<VerseSpan>()
        var chapter = 0 // the chapter that a bare verse number belongs to; 0 = none named yet
        for (part in text.split(',')) {
            val ends = part.split('-')
            if (ends.size > 2) return null
            val a = POINT.find(ends[0]) ?: return null
            val a1 = a.groupValues[1].toInt()
            val a2 = a.groupValues[2].toIntOrNull()
            val startChapter: Int
            val startVerse: Int
            val whole: Boolean // the start names a chapter and no verse
            when {
                a2 != null -> { startChapter = a1; startVerse = a2; whole = false }
                chapter == 0 -> { startChapter = a1; startVerse = 1; whole = true }
                else -> { startChapter = chapter; startVerse = a1; whole = false }
            }
            var endChapter = startChapter
            var endVerse = if (whole) VerseSpan.END else startVerse
            if (ends.size == 2) {
                val b = POINT.find(ends[1]) ?: return null
                val b1 = b.groupValues[1].toInt()
                val b2 = b.groupValues[2].toIntOrNull()
                when {
                    b2 != null -> { endChapter = b1; endVerse = b2 }
                    whole -> { endChapter = b1; endVerse = VerseSpan.END }
                    else -> endVerse = b1
                }
            }
            if (startChapter !in 1..MAX_CHAPTER || endChapter !in startChapter..MAX_CHAPTER) return null
            if (startVerse !in 1..MAX_VERSE || (endVerse != VerseSpan.END && endVerse !in 1..MAX_VERSE)) return null
            if (endChapter == startChapter && endVerse < startVerse) return null
            out += VerseSpan(code, startChapter, startVerse, endChapter, endVerse)
            // A whole-chapter part does not give later bare numbers a chapter to be verses of: "23,24" is two chapters.
            chapter = if (whole) 0 else endChapter
        }
        return out.takeIf { it.isNotEmpty() }
    }

    /** "1:5-25", "1:26-2:4", "23" (whole chapter), without the book. */
    fun numbers(s: VerseSpan): String = when {
        s.wholeChapters -> if (s.startChapter == s.endChapter) "${s.startChapter}" else "${s.startChapter}-${s.endChapter}"
        s.startChapter != s.endChapter -> "${s.startChapter}:${s.startVerse}-${s.endChapter}:${if (s.endVerse == VerseSpan.END) "end" else s.endVerse.toString()}"
        s.endVerse == VerseSpan.END -> "${s.startChapter}:${s.startVerse}-end"
        s.startVerse == s.endVerse -> "${s.startChapter}:${s.startVerse}"
        else -> "${s.startChapter}:${s.startVerse}-${s.endVerse}"
    }

    /**
     * A reference for people: "Luke 1:5-25, 30; Isaiah 40:1-11". [bookName] turns a code into a name
     * (return the code itself when the book is unknown).
     */
    fun display(spans: List<VerseSpan>, bookName: (String) -> String): String {
        val sb = StringBuilder()
        var prev: VerseSpan? = null
        for (s in spans) {
            val p = prev
            if (p != null && p.code == s.code && p.endChapter == s.startChapter && s.startChapter == s.endChapter && !s.wholeChapters && !p.wholeChapters) {
                sb.append(", ").append(if (s.startVerse == s.endVerse) "${s.startVerse}" else "${s.startVerse}-${if (s.endVerse == VerseSpan.END) "end" else s.endVerse.toString()}")
            } else {
                if (p != null) sb.append("; ")
                sb.append(bookName(s.code)).append(' ').append(numbers(s))
            }
            prev = s
        }
        return sb.toString()
    }

    /** [ref] as written for people, or the text itself when it cannot be read. */
    fun display(ref: String, bookName: (String) -> String): String {
        val parsed = parse(ref)
        return if (parsed.ok) display(parsed.spans, bookName) else ref.trim().take(MAX_CHARS)
    }
}

/** One verse of a passage that was put together from the book files. */
data class VerseLine(val code: String, val chapter: Int, val verse: Int, val text: String)

data class Passage(
    val verses: List<VerseLine>,
    /** Books the reference names that are not installed (or could not be read). */
    val missingBooks: Set<String>,
    /** The reference asked for chapters or verses beyond the end of what the book has. */
    val beyondEnd: Boolean,
    /** Verses inside the range that this translation does not have (numbering differs between translations). */
    val absent: Int,
    /** The passage was cut at [Passages.MAX_VERSES]. */
    val truncated: Boolean,
    /** A psalm was joined or split between the numberings: the whole psalm is shown and verse numbers may differ. */
    val renumbered: Boolean = false,
) {
    val isEmpty: Boolean get() = verses.isEmpty()

    companion object { val EMPTY = Passage(emptyList(), emptySet(), beyondEnd = false, absent = 0, truncated = false) }
}

object Passages {
    /** More than the longest reading of any liturgy; a bound, so a wrong reference cannot build an enormous list. */
    const val MAX_VERSES = 400

    /**
     * Collects the verses of [spans]. [chapters] returns a book's chapters, or null when it is not available.
     * Never throws for a reference that does not fit the book: what exists is returned and the rest is flagged.
     */
    inline fun assemble(spans: List<VerseSpan>, chapters: (String) -> Chapters?): Passage {
        val out = ArrayList<VerseLine>()
        val missing = LinkedHashSet<String>()
        var beyond = false
        var absent = 0
        var truncated = false
        val loaded = HashMap<String, Chapters?>()
        for (s in spans) {
            if (truncated) break
            val book = if (loaded.containsKey(s.code)) loaded[s.code] else chapters(s.code).also { loaded[s.code] = it }
            if (book == null) { missing += s.code; continue }
            for (c in s.startChapter..s.endChapter) {
                if (truncated) break
                val chapter = book.getOrNull(c - 1)
                if (chapter == null) { beyond = true; break }
                val from = if (c == s.startChapter) s.startVerse else 1
                val to = if (c == s.endChapter) s.endVerse else VerseSpan.END
                if (from > chapter.size || (to != VerseSpan.END && to > chapter.size)) beyond = true
                for (v in from..minOf(to, chapter.size)) {
                    val text = chapter[v - 1]
                    if (text.isBlank()) { absent++; continue }
                    if (out.size >= MAX_VERSES) { truncated = true; break }
                    out += VerseLine(s.code, c, v, text)
                }
            }
        }
        return Passage(out, missing, beyond, absent, truncated)
    }

    /**
     * For a reference written in Hebrew Psalm numbering (lectionary, Rosary, verse for today): maps the Psalms
     * to the Vulgate numbering of the bundled translations, then assembles.
     */
    inline fun assembleHebrew(spans: List<VerseSpan>, chapters: (String) -> Chapters?): Passage {
        val mapped = Psalms.toVulgateSpans(spans)
        return assemble(mapped.spans, chapters).copy(renumbered = mapped.renumbered)
    }

    /** Plain text for copying and sharing: the verses with their numbers, then the reference and the translation. */
    fun shareText(verses: List<VerseLine>, reference: String, translation: String): String {
        val body = if (verses.size == 1) verses[0].text.trim() else verses.joinToString(" ") { "${it.verse} ${it.text.trim()}" }
        return "$body\n\n$reference ($translation)"
    }
}
