package com.adone.app.feature.faith.domain

/**
 * The two bundled translations number the Psalms as the Latin Vulgate does; the lectionary, the Rosary and the
 * verse for today write Hebrew numbers (as the ESV and most modern Bibles do). This turns one into the other.
 *
 *     Hebrew      Vulgate
 *     1-8         1-8
 *     9-10        9          (joined)
 *     11-113      10-112     (n - 1)
 *     114-115     113        (joined)
 *     116         114-115    (split)
 *     117-146     116-145    (n - 1)
 *     147         146-147    (split)
 *     148-150     148-150
 *
 * Where psalms are joined or split the whole Vulgate psalm is loaded and the reader is told that the verses may
 * be numbered differently.
 */
object Psalms {
    const val CODE = "PSA"
    private val UNEVEN = setOf(9, 10, 114, 115, 116, 147)

    /** The Vulgate psalm(s) that hold Hebrew psalm [hebrew]; null outside 1..150. */
    fun toVulgate(hebrew: Int): IntRange? = when (hebrew) {
        in 1..8 -> hebrew..hebrew
        9, 10 -> 9..9
        in 11..113 -> (hebrew - 1)..(hebrew - 1)
        114, 115 -> 113..113
        116 -> 114..115
        in 117..146 -> (hebrew - 1)..(hebrew - 1)
        147 -> 146..147
        in 148..150 -> hebrew..hebrew
        else -> null
    }

    /** True when Hebrew psalm [hebrew] is one whole Vulgate psalm under another number. */
    fun oneToOne(hebrew: Int): Boolean = hebrew in 1..150 && hebrew !in UNEVEN

    /** The Hebrew number(s) of Vulgate psalm [vulgate]: "23", "9-10", "116". */
    fun hebrewLabel(vulgate: Int): String = when (vulgate) {
        in 1..8 -> "$vulgate"
        9 -> "9-10"
        in 10..112 -> "${vulgate + 1}"
        113 -> "114-115"
        114, 115 -> "116"
        in 116..145 -> "${vulgate + 1}"
        146, 147 -> "147"
        else -> "$vulgate"
    }

    /** "Psalm 22 (23)" in the reader; "Psalm 1" where both numberings agree. */
    fun readerTitle(singular: String, vulgate: Int): String {
        val h = hebrewLabel(vulgate)
        return if (h == vulgate.toString()) "$singular $vulgate" else "$singular $vulgate ($h)"
    }

    /** The result of [toVulgateSpans]: the spans to load, and whether the verse numbers may not match the reference. */
    data class Mapped(val spans: List<VerseSpan>, val renumbered: Boolean)

    /**
     * Rewrites the Psalm spans of a reference written in Hebrew numbering so they can be loaded from a
     * Vulgate-numbered translation. Other books pass through unchanged. A psalm that maps one to one keeps its
     * verse numbers; a joined or split one becomes the whole Vulgate psalm(s) and [Mapped.renumbered] is set.
     */
    fun toVulgateSpans(spans: List<VerseSpan>): Mapped {
        val out = ArrayList<VerseSpan>(spans.size)
        var renumbered = false
        for (s in spans) {
            if (s.code != CODE) { out += s; continue }
            val a = toVulgate(s.startChapter)
            val b = toVulgate(s.endChapter)
            val mapped = when {
                a == null || b == null -> s // beyond 150: left for the assembler to report
                oneToOne(s.startChapter) && oneToOne(s.endChapter) ->
                    s.copy(startChapter = a.first, endChapter = b.first)
                else -> {
                    renumbered = true
                    VerseSpan(CODE, a.first, 1, b.last, VerseSpan.END)
                }
            }
            if (out.lastOrNull() != mapped) out += mapped
        }
        return Mapped(out, renumbered)
    }

    /** Where "Open in the Bible" goes for a Hebrew-numbered chapter and verse: the Vulgate chapter, and the verse when it is safe to keep. */
    fun openAt(code: String, chapter: Int, verse: Int): Triple<String, Int, Int> {
        if (code != CODE) return Triple(code, chapter, verse)
        val v = toVulgate(chapter) ?: return Triple(code, chapter.coerceIn(1, 150), 0)
        return if (oneToOne(chapter)) Triple(code, v.first, verse) else Triple(code, v.first, 0)
    }
}

/** Links to Bibles that cannot be bundled. Nothing here touches the network; the browser opens them. */
object OnlineBible {
    /** The English Standard Version (Catholic Edition is read at Mass in India) is copyrighted; esv.org shows it. */
    const val ESV_BASE = "https://www.esv.org/"
    private const val HEX = "0123456789ABCDEF"

    /** Book names as esv.org understands them (Protestant canon names; the deuterocanonical books may not open there). */
    val ESV_NAMES: Map<String, String> = mapOf(
        "GEN" to "Genesis", "EXO" to "Exodus", "LEV" to "Leviticus", "NUM" to "Numbers", "DEU" to "Deuteronomy",
        "JOS" to "Joshua", "JDG" to "Judges", "RUT" to "Ruth", "1SA" to "1 Samuel", "2SA" to "2 Samuel",
        "1KI" to "1 Kings", "2KI" to "2 Kings", "1CH" to "1 Chronicles", "2CH" to "2 Chronicles", "EZR" to "Ezra",
        "NEH" to "Nehemiah", "TOB" to "Tobit", "JDT" to "Judith", "EST" to "Esther", "1MA" to "1 Maccabees",
        "2MA" to "2 Maccabees", "JOB" to "Job", "PSA" to "Psalm", "PRO" to "Proverbs", "ECC" to "Ecclesiastes",
        "SNG" to "Song of Solomon", "WIS" to "Wisdom", "SIR" to "Sirach", "ISA" to "Isaiah", "JER" to "Jeremiah",
        "LAM" to "Lamentations", "BAR" to "Baruch", "EZK" to "Ezekiel", "DAN" to "Daniel", "HOS" to "Hosea",
        "JOL" to "Joel", "AMO" to "Amos", "OBA" to "Obadiah", "JON" to "Jonah", "MIC" to "Micah", "NAM" to "Nahum",
        "HAB" to "Habakkuk", "ZEP" to "Zephaniah", "HAG" to "Haggai", "ZEC" to "Zechariah", "MAL" to "Malachi",
        "MAT" to "Matthew", "MRK" to "Mark", "LUK" to "Luke", "JHN" to "John", "ACT" to "Acts", "ROM" to "Romans",
        "1CO" to "1 Corinthians", "2CO" to "2 Corinthians", "GAL" to "Galatians", "EPH" to "Ephesians",
        "PHP" to "Philippians", "COL" to "Colossians", "1TH" to "1 Thessalonians", "2TH" to "2 Thessalonians",
        "1TI" to "1 Timothy", "2TI" to "2 Timothy", "TIT" to "Titus", "PHM" to "Philemon", "HEB" to "Hebrews",
        "JAS" to "James", "1PE" to "1 Peter", "2PE" to "2 Peter", "1JN" to "1 John", "2JN" to "2 John",
        "3JN" to "3 John", "JUD" to "Jude", "REV" to "Revelation",
    )

    /**
     * "LUK 1:5-25" -> "https://www.esv.org/Luke+1:5-25/". The reference stays in Hebrew numbering, as the ESV
     * uses it. Null when the reference cannot be read.
     */
    fun esvUrl(ref: String): String? {
        val parsed = RefParser.parse(ref)
        if (parsed.spans.isEmpty()) return null
        val text = RefParser.display(parsed.spans) { ESV_NAMES[it] ?: it }
        val sb = StringBuilder(ESV_BASE)
        for (ch in text) {
            when {
                ch == ' ' -> sb.append('+')
                ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == ':' || ch == '-' || ch == ',' || ch == '.' -> sb.append(ch)
                else -> ch.toString().toByteArray(Charsets.UTF_8).forEach { b ->
                    val v = b.toInt() and 0xFF
                    sb.append('%').append(HEX[v shr 4]).append(HEX[v and 0xF])
                }
            }
        }
        return sb.append('/').toString()
    }
}
