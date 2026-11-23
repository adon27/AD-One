package com.adone.app.feature.faith

import com.adone.app.feature.faith.domain.BibleSearch
import com.adone.app.feature.faith.domain.Chapters
import com.adone.app.feature.faith.domain.OnlineBible
import com.adone.app.feature.faith.domain.Passages
import com.adone.app.feature.faith.domain.Psalms
import com.adone.app.feature.faith.domain.RefParser
import com.adone.app.feature.faith.domain.VerseOfDay
import com.adone.app.feature.faith.domain.VerseSpan
import com.adone.app.feature.faith.domain.BibleBook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FaithRefsTest {

    // ───── Reference parsing ─────

    @Test fun singleVerseAndRun() {
        assertEquals(listOf(VerseSpan("LUK", 1, 5, 1, 5)), RefParser.parse("LUK 1:5").spans)
        assertEquals(listOf(VerseSpan("LUK", 1, 5, 1, 25)), RefParser.parse("LUK 1:5-25").spans)
    }

    @Test fun runsAndSingleVersesInOneChapter() {
        val p = RefParser.parse("LUK 1:5-25,30")
        assertTrue(p.ok)
        assertEquals(listOf(VerseSpan("LUK", 1, 5, 1, 25), VerseSpan("LUK", 1, 30, 1, 30)), p.spans)
    }

    @Test fun acrossChapters() {
        assertEquals(listOf(VerseSpan("LUK", 1, 26, 2, 4)), RefParser.parse("LUK 1:26-2:4").spans)
        assertEquals(listOf(VerseSpan("EPH", 5, 21, 6, 4)), RefParser.parse("EPH 5:21-6:4").spans)
    }

    @Test fun passageWithoutCodeReusesThePreviousBook() {
        val p = RefParser.parse("ISA 40:1-11; 41:1-4")
        assertTrue(p.ok)
        assertEquals(listOf(VerseSpan("ISA", 40, 1, 40, 11), VerseSpan("ISA", 41, 1, 41, 4)), p.spans)
        val q = RefParser.parse("MIC 4:1-3; MIC 5:1-5,8-9")
        assertEquals(3, q.spans.size)
        assertEquals("MIC", q.spans[2].code)
    }

    @Test fun wholeChapterAndTolerance() {
        assertTrue(RefParser.parse("PSA 23").spans.single().wholeChapters)
        assertEquals(VerseSpan("LUK", 9, 37, 9, 43), RefParser.parse(" luk 9:37–43a ").spans.single())
    }

    @Test fun badReferencesNeverThrow() {
        for (bad in listOf("", "LUK", "LUK 1:25-5", "1:5", "LUK x:y", "LUK 0:1", "LUK 1:1-2-3", "L".repeat(500), ";;;", "LUK 999:1")) {
            val p = RefParser.parse(bad)
            assertFalse(bad, p.ok)
        }
        assertEquals("LUK", RefParser.display("LUK") { it })
    }

    @Test fun displayForPeople() {
        assertEquals("Luke 1:5-25, 30", RefParser.display("LUK 1:5-25,30") { if (it == "LUK") "Luke" else it })
        assertEquals("Isaiah 7:10-16; Isaiah 9:1-3, 6-7", RefParser.display("ISA 7:10-16; ISA 9:1-3,6-7") { "Isaiah" })
    }

    // ───── Psalms ─────

    @Test fun psalmNumberMapping() {
        assertEquals(1..1, Psalms.toVulgate(1))
        assertEquals(8..8, Psalms.toVulgate(8))
        assertEquals(9..9, Psalms.toVulgate(9))
        assertEquals(9..9, Psalms.toVulgate(10))
        assertEquals(10..10, Psalms.toVulgate(11))
        assertEquals(22..22, Psalms.toVulgate(23))
        assertEquals(112..112, Psalms.toVulgate(113))
        assertEquals(113..113, Psalms.toVulgate(114))
        assertEquals(113..113, Psalms.toVulgate(115))
        assertEquals(114..115, Psalms.toVulgate(116))
        assertEquals(116..116, Psalms.toVulgate(117))
        assertEquals(145..145, Psalms.toVulgate(146))
        assertEquals(146..147, Psalms.toVulgate(147))
        assertEquals(148..148, Psalms.toVulgate(148))
        assertEquals(150..150, Psalms.toVulgate(150))
        assertNull(Psalms.toVulgate(0))
        assertNull(Psalms.toVulgate(151))
    }

    @Test fun hebrewLabelIsTheInverse() {
        for (h in 1..150) {
            if (!Psalms.oneToOne(h)) continue
            val v = Psalms.toVulgate(h)!!.first
            assertEquals("psalm $h", h.toString(), Psalms.hebrewLabel(v))
        }
        assertEquals("9-10", Psalms.hebrewLabel(9))
        assertEquals("114-115", Psalms.hebrewLabel(113))
        assertEquals("116", Psalms.hebrewLabel(114))
        assertEquals("116", Psalms.hebrewLabel(115))
        assertEquals("147", Psalms.hebrewLabel(146))
        assertEquals("Psalm 22 (23)", Psalms.readerTitle("Psalm", 22))
        assertEquals("Psalm 1", Psalms.readerTitle("Psalm", 1))
        assertEquals("Psalm 150", Psalms.readerTitle("Psalm", 150))
    }

    @Test fun psalmSpansOneToOneKeepVerses() {
        val m = Psalms.toVulgateSpans(RefParser.parse("PSA 23:1-6").spans)
        assertEquals(listOf(VerseSpan("PSA", 22, 1, 22, 6)), m.spans)
        assertFalse(m.renumbered)
        val other = Psalms.toVulgateSpans(RefParser.parse("LUK 1:5-25").spans)
        assertEquals(RefParser.parse("LUK 1:5-25").spans, other.spans)
    }

    @Test fun splitAndJoinedPsalmsLoadWholeAndSaySo() {
        val split = Psalms.toVulgateSpans(RefParser.parse("PSA 116:1-9").spans)
        assertTrue(split.renumbered)
        assertEquals(listOf(VerseSpan("PSA", 114, 1, 115, VerseSpan.END)), split.spans)
        val joined = Psalms.toVulgateSpans(RefParser.parse("PSA 9:1-5; 10:1-4").spans)
        assertTrue(joined.renumbered)
        assertEquals(listOf(VerseSpan.chapter("PSA", 9)), joined.spans)
        val beyond = Psalms.toVulgateSpans(RefParser.parse("PSA 149:1; 147:1").spans)
        assertEquals(VerseSpan("PSA", 146, 1, 147, VerseSpan.END), beyond.spans[1])
    }

    @Test fun openAtMapsChapterAndDropsUnsafeVerse() {
        assertEquals(Triple("PSA", 22, 3), Psalms.openAt("PSA", 23, 3))
        assertEquals(Triple("PSA", 114, 0), Psalms.openAt("PSA", 116, 5))
        assertEquals(Triple("LUK", 1, 5), Psalms.openAt("LUK", 1, 5))
    }

    // ───── Passage assembly ─────

    private val book: Map<String, Chapters> = mapOf(
        "LUK" to listOf(List(25) { "luke 1:${it + 1}" } + listOf("", "luke 1:27"), List(5) { "luke 2:${it + 1}" }),
        "PSA" to List(150) { c -> List(5) { v -> "psalm ${c + 1}:${v + 1}" } },
    )

    @Test fun assemblesRunsAndFlagsProblems() {
        val p = Passages.assemble(RefParser.parse("LUK 1:24-27").spans) { book[it] }
        assertEquals(listOf(24, 25, 27), p.verses.map { it.verse })
        assertEquals(1, p.absent)
        assertFalse(p.beyondEnd)
        val cross = Passages.assemble(RefParser.parse("LUK 1:26-2:2").spans) { book[it] }
        assertEquals(listOf("1:27", "2:1", "2:2"), cross.verses.map { "${it.chapter}:${it.verse}" })
        val beyond = Passages.assemble(RefParser.parse("LUK 2:4-9").spans) { book[it] }
        assertTrue(beyond.beyondEnd)
        assertEquals(2, beyond.verses.size)
        val missing = Passages.assemble(RefParser.parse("JHN 1:1").spans) { book[it] }
        assertTrue(missing.isEmpty)
        assertEquals(setOf("JHN"), missing.missingBooks)
    }

    @Test fun assembleHebrewMapsPsalms() {
        val p = Passages.assembleHebrew(RefParser.parse("PSA 23:1-2").spans) { book[it] }
        assertEquals(listOf("psalm 22:1", "psalm 22:2"), p.verses.map { it.text })
        assertFalse(p.renumbered)
        val whole = Passages.assembleHebrew(RefParser.parse("PSA 147:1").spans) { book[it] }
        assertTrue(whole.renumbered)
        assertEquals(10, whole.verses.size)
    }

    @Test fun assemblyIsBounded() {
        val big = mapOf("PSA" to List(150) { List(200) { "v" } })
        val p = Passages.assemble(listOf(VerseSpan("PSA", 1, 1, 150, VerseSpan.END))) { big[it] }
        assertTrue(p.truncated)
        assertEquals(Passages.MAX_VERSES, p.verses.size)
    }

    @Test fun shareTextCarriesReference() {
        val p = Passages.assemble(RefParser.parse("LUK 1:1-2").spans) { book[it] }
        assertEquals("1 luke 1:1 2 luke 1:2\n\nLuke 1:1-2 (DRB)", Passages.shareText(p.verses, "Luke 1:1-2", "DRB"))
    }

    // ───── Online links ─────

    @Test fun esvUrl() {
        assertEquals("https://www.esv.org/Luke+1:5-25/", OnlineBible.esvUrl("LUK 1:5-25"))
        assertEquals("https://www.esv.org/Psalm+23/", OnlineBible.esvUrl("PSA 23"))
        assertEquals("https://www.esv.org/Isaiah+7:10-16%3B+Isaiah+9:1-3,+6-7/", OnlineBible.esvUrl("ISA 7:10-16; ISA 9:1-3,6-7"))
        assertNull(OnlineBible.esvUrl("not a ref"))
        assertEquals(73, OnlineBible.ESV_NAMES.size)
    }

    // ───── Verse for today ─────

    @Test fun verseOfDayIsDeterministicAndReadable() {
        assertEquals(VerseOfDay.forDay(20_000), VerseOfDay.forDay(20_000))
        assertEquals(VerseOfDay.refs[0], VerseOfDay.forDay(0))
        assertEquals(VerseOfDay.refs.last(), VerseOfDay.forDay(-1))
        for (r in VerseOfDay.refs) {
            val p = RefParser.parse(r)
            assertTrue(r, p.ok)
            if (p.spans[0].code == Psalms.CODE) assertTrue(r, Psalms.oneToOne(p.spans[0].startChapter))
        }
    }

    // ───── Search ─────

    @Test fun searchNeedsEveryWordAndIsBounded() {
        assertTrue(BibleSearch.terms("a").isEmpty())
        assertEquals(listOf("light", "world"), BibleSearch.terms("  Light, world? "))
        val books = listOf(BibleBook("LUK", "Luke", "", true, 2), BibleBook("PSA", "Psalms", "", false, 150))
        val r = BibleSearch.run(books, "luke 1") { book[it] }
        // Chapter 1 has 26 verses with text, all containing "1"; in chapter 2 only "luke 2:1" has a "1".
        assertEquals(27, r.hits.size)
        assertFalse(r.truncated)
        val limited = BibleSearch.run(books, "psalm", limit = 10) { book[it] }
        assertTrue(limited.truncated)
        assertEquals(10, limited.hits.size)
        val missing = BibleSearch.run(listOf(BibleBook("JHN", "John", "", true, 21)), "word") { null }
        assertEquals(1, missing.missing)
    }
}
