package com.adone.app.feature.faith

import com.adone.app.feature.faith.domain.BibleBook
import com.adone.app.feature.faith.domain.BibleIndex
import com.adone.app.feature.faith.domain.ChapterRef
import com.adone.app.feature.faith.domain.FaithParsers
import com.adone.app.feature.faith.domain.PlanProgress
import com.adone.app.feature.faith.domain.Plans
import com.adone.app.feature.faith.domain.Psalms
import com.adone.app.feature.faith.domain.RefParser
import com.adone.app.feature.faith.domain.RosaryLogic
import com.adone.app.feature.faith.domain.RosaryPlace
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Finds `app/src/main/assets/faith` whether the tests run from the module or from the project folder. */
internal object FaithAssets {
    val dir: File? by lazy {
        listOf("src/main/assets/faith", "app/src/main/assets/faith", "../app/src/main/assets/faith").map(::File).firstOrNull { it.isDirectory }
    }
}

class FaithPlansRosaryAssetsTest {

    private val small = BibleIndex(
        "t", "Test", "",
        listOf(
            BibleBook("GEN", "Genesis", "", false, 50), BibleBook("EXO", "Exodus", "", false, 40),
            BibleBook("MAT", "Matthew", "", true, 28), BibleBook("MRK", "Mark", "", true, 16),
            BibleBook("LUK", "Luke", "", true, 24), BibleBook("JHN", "John", "", true, 21),
        ),
    )

    // ───── Plans ─────

    @Test fun gospelsPlanIsAChapterADay() {
        val days = Plans.days(small, Plans.plan(Plans.GOSPELS)!!)
        assertEquals(89, days.size)
        assertTrue(days.all { it.size == 1 })
        assertEquals(ChapterRef("MAT", 1), days.first().single())
        assertEquals(ChapterRef("JHN", 21), days.last().single())
    }

    @Test fun planDaysCoverEveryChapterOnce() {
        val year = Plans.plan(Plans.YEAR)!!
        val days = Plans.days(small, year)
        assertEquals(small.totalChapters, days.sumOf { it.size })
        assertEquals(days.flatten().toSet().size, days.sumOf { it.size })
        assertTrue(days.none { it.isEmpty() })
    }

    @Test fun planLabelStreakAndTicks() {
        assertEquals("Genesis 50; Exodus 1-2", Plans.label(listOf(ChapterRef("GEN", 50), ChapterRef("EXO", 1), ChapterRef("EXO", 2))) { small.book(it)!!.name })
        assertEquals(3, Plans.streak(listOf(10L, 11L, 12L), today = 12))
        assertEquals(3, Plans.streak(listOf(10L, 11L, 12L), today = 13)) // today not ticked yet
        assertEquals(0, Plans.streak(listOf(10L, 11L, 12L), today = 14))
        assertEquals(0, Plans.streak(emptyList(), today = 14))
        var p = PlanProgress()
        p = Plans.toggle(p, 0, today = 100)
        assertEquals(100L, p.startedOn)
        p = Plans.toggle(p, 1, today = 101)
        assertEquals(2, Plans.next(p, 89))
        p = Plans.toggle(p, 0, today = 102)
        assertEquals(0, Plans.next(p, 89))
        assertEquals(100L, p.startedOn)
        assertNull(Plans.next(PlanProgress(1, (0 until 3).associateWith { 1L }), 3))
    }

    // ───── Rosary ─────

    private fun rosary(steps: String, days: String = "[1,6]") = FaithParsers.rosary(
        """{"version":1,"sets":[
            {"id":"joyful","name":{"en":"Joyful"},"days":$days,"mysteries":[
              {"title":{"en":"Annunciation"},"ref":"LUK 1:26-38"},{"title":{"en":"Visitation"}},{"title":{"en":"Nativity"}},
              {"title":{"en":"Presentation"}},{"title":{"en":"Finding"}}]},
            {"id":"sorrowful","name":{"en":"Sorrowful"},"days":[2,5],"mysteries":[{"title":{"en":"Agony"}}]}
           ],"steps":$steps}""",
    )!!

    @Test fun setForTheDay() {
        val r = rosary("[]")
        assertEquals("joyful", RosaryLogic.setForDay(r, 1)!!.id)
        assertEquals("sorrowful", RosaryLogic.setForDay(r, 5)!!.id)
        assertEquals("joyful", RosaryLogic.setForDay(r, 3)!!.id) // no set named for Wednesday: the first
        val custom = rosary("[]", days = "[]")
        assertEquals("joyful", RosaryLogic.setForDay(custom, 6)!!.id) // the Church's custom by id
    }

    @Test fun beadsFromMarkedDecade() {
        val r = rosary("""[{"prayer":"sign_of_cross","count":1},{"prayer":"our_father","count":1,"decade":true},
            {"prayer":"hail_mary","count":10,"decade":true},{"prayer":"glory_be","count":1,"decade":true},{"prayer":"hail_holy_queen","count":1}]""")
        val beads = RosaryLogic.beads(r, r.set("joyful")!!)
        assertEquals(1 + 5 * 13 + 1, beads.size)
        assertTrue(beads[1].mystery)
        assertEquals(5, beads.count { it.mystery })
        assertEquals((1..5).toSet(), beads.filter { it.prayer == "hail_mary" }.map { it.decade }.toSet())
        assertEquals(10, beads.first { it.prayer == "hail_mary" }.of)
        assertEquals(0, beads.last().decade)
    }

    @Test fun beadsFromSingleTenAndDefaults() {
        val r = rosary("""[{"prayer":"sign_of_cross"},{"prayer":"our_father"},{"prayer":"hail_mary","count":10},{"prayer":"glory_be"},{"prayer":"hail_holy_queen"}]""")
        val beads = RosaryLogic.beads(r, r.set("joyful")!!)
        assertEquals(1 + 5 * 13 + 1, beads.size)
        assertEquals("hail_holy_queen", beads.last().prayer)
        val defaults = rosary("[]")
        val d = RosaryLogic.beads(defaults, defaults.set("joyful")!!)
        assertEquals(7 + 5 * 14 + 2, d.size)
    }

    @Test fun resumeOnlyTheSameSetInRange() {
        assertEquals(12, RosaryLogic.resume(RosaryPlace("joyful", 12, 1), "joyful", 80))
        assertEquals(0, RosaryLogic.resume(RosaryPlace("joyful", 12, 1), "sorrowful", 80))
        assertEquals(0, RosaryLogic.resume(RosaryPlace("joyful", 80, 1), "joyful", 80))
    }

    @Test fun rosaryTolerance() {
        assertNull(FaithParsers.rosary("""{"sets":[]}"""))
        assertNull(FaithParsers.rosary("""{"sets":[{"id":"x","mysteries":[]}]}"""))
        assertNull(FaithParsers.rosary("]]"))
    }

    // ───── The bundled content ─────

    private fun text(f: File) = f.readText(Charsets.UTF_8)

    @Test fun bundledBiblesAreComplete() {
        val dir = FaithAssets.dir
        assumeTrue("assets/faith not found from ${File(".").absolutePath}", dir != null)
        val chapterCounts = HashMap<String, Map<String, Int>>()
        for (key in listOf("drb", "cpdv")) {
            val booksFile = File(dir, "bible/$key/books.json")
            assertTrue("$key/books.json", booksFile.isFile)
            val raw = text(booksFile)
            assertEquals("vulgate", JSONObject(raw).optString("psalmNumbering"))
            val index = FaithParsers.bibleIndex(raw)
            assertNotNull(key, index)
            assertEquals(key, 73, index!!.books.size)
            assertEquals(46, index.oldTestament.size)
            assertEquals(27, index.newTestament.size)
            assertTrue(index.books.all { it.nameMl.isNotBlank() })
            for (b in index.books) {
                val f = File(dir, "bible/$key/${b.code}.json")
                assertTrue("$key/${b.code}.json exists", f.isFile)
                val chapters = FaithParsers.chapters(text(f))
                assertNotNull("$key/${b.code}.json parses", chapters)
                assertEquals("$key/${b.code} chapters", b.chapters, chapters!!.size)
            }
            chapterCounts[key] = index.books.associate { it.code to it.chapters }
            // Year plan over the real Bible: 365 days, every chapter once.
            val days = Plans.days(index, Plans.plan(Plans.YEAR)!!)
            assertEquals(365, days.size)
            assertEquals(index.totalChapters, days.sumOf { it.size })
        }
        assertEquals(16, chapterCounts["drb"]!!["EST"])
        assertEquals(15, chapterCounts["cpdv"]!!["EST"])
        assertEquals(150, chapterCounts["drb"]!!["PSA"])
    }

    @Test fun bundledReadingsPointAtTheBible() {
        val dir = FaithAssets.dir
        assumeTrue(dir != null)
        val lectFile = File(dir, "lectionary_sm.json")
        val booksFile = File(dir, "bible/drb/books.json")
        assumeTrue(lectFile.isFile && booksFile.isFile)
        val index = FaithParsers.bibleIndex(text(booksFile))!!
        val lect = FaithParsers.lectionary(text(lectFile))!!
        for ((date, day) in lect.days) for (r in day.readings) {
            val parsed = RefParser.parse(r.ref)
            assertTrue("$date ${r.ref}", parsed.ok)
            for (s in Psalms.toVulgateSpans(parsed.spans).spans) {
                val book = index.book(s.code)
                assertNotNull("$date ${r.ref}: book ${s.code}", book)
                assertTrue("$date ${r.ref}: chapter", s.endChapter <= book!!.chapters)
            }
        }
    }

    @Test fun bundledRosaryUsesBundledPrayers() {
        val dir = FaithAssets.dir
        assumeTrue(dir != null)
        val rosaryFile = File(dir, "rosary.json")
        val prayersFile = File(dir, "prayers.json")
        assumeTrue(rosaryFile.isFile && prayersFile.isFile)
        val rosary = FaithParsers.rosary(text(rosaryFile))!!
        val prayers = FaithParsers.prayers(text(prayersFile))!!
        for (step in rosary.steps) assertNotNull("prayer ${step.prayer}", prayers.prayer(step.prayer))
        for (iso in 1..7) assertNotNull(RosaryLogic.setForDay(rosary, iso))
        for (set in rosary.sets) {
            assertEquals(set.id, 5, set.mysteries.size)
            for (m in set.mysteries) if (m.ref.isNotBlank()) assertTrue(m.ref, RefParser.parse(m.ref).ok)
            val beads = RosaryLogic.beads(rosary, set)
            assertEquals(5, beads.count { it.mystery })
            assertFalse(beads.isEmpty())
        }
    }
}
