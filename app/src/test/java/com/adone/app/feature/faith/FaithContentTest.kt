package com.adone.app.feature.faith

import com.adone.app.feature.faith.domain.Bi
import com.adone.app.feature.faith.domain.FaithBriefing
import com.adone.app.feature.faith.domain.FaithCodec
import com.adone.app.feature.faith.domain.FaithMarks
import com.adone.app.feature.faith.domain.FaithParsers
import com.adone.app.feature.faith.domain.FaithState
import com.adone.app.feature.faith.domain.Lang
import com.adone.app.feature.faith.domain.Lectionaries
import com.adone.app.feature.faith.domain.Mark
import com.adone.app.feature.faith.domain.PlanProgress
import com.adone.app.feature.faith.domain.RosaryPlace
import com.adone.app.feature.faith.domain.Saints
import com.adone.app.feature.faith.domain.Translations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class FaithContentTest {

    // ───── Lectionary ─────

    private fun lect(version: Int, vararg days: String) = """
        {"version":$version,"source":"Test source","note":"Test note","days":{${days.joinToString(",")}}}
    """.trimIndent()

    private val nov29 = """"2026-11-29":{"season":{"en":"Annunciation","ml":"മംഗളവാർത്താക്കാലം"},"title":{"en":"First Sunday of Annunciation","ml":""},
        "readings":[{"label":{"en":"Gospel","ml":"സുവിശേഷം"},"ref":"LUK 1:5-25"},{"label":{"en":"St Andrew: Gospel"},"ref":"JHN 1:35-42"}]}"""

    @Test fun lectionaryLookup() {
        val l = FaithParsers.lectionary(lect(1, nov29))!!
        val day = l.day("2026-11-29")!!
        assertEquals("First Sunday of Annunciation", day.title.pick(Lang.ML)) // empty ml falls back
        assertTrue(day.title.missing(Lang.ML))
        assertEquals(2, day.readings.size)
        assertEquals("St Andrew: Gospel", day.readings[1].label.en)
        assertNull(l.day("2027-01-01"))
        assertEquals("Test note", l.note)
        assertEquals("Annunciation · First Sunday of Annunciation · Luke 1:5-25", Lectionaries.todayLine(day, Lang.EN) { if (it == "LUK") "Luke" else it })
    }

    @Test fun lectionaryOverrideNeedsHigherVersion() {
        val bundled = FaithParsers.lectionary(lect(1, nov29))
        val same = FaithParsers.lectionary(lect(1))
        val newer = FaithParsers.lectionary(lect(2, nov29.replace("2026-11-29", "2027-11-28")))
        assertEquals(bundled, Lectionaries.choose(bundled, same))
        assertEquals(newer, Lectionaries.choose(bundled, newer))
        assertEquals(bundled, Lectionaries.choose(bundled, null))
        assertEquals(newer, Lectionaries.choose(null, newer))
        assertNull(Lectionaries.choose(null, null))
        assertTrue(Lectionaries.isNewer(newer, bundled))
        assertFalse(Lectionaries.isNewer(same, bundled))
        assertFalse(Lectionaries.isNewer(null, bundled))
    }

    @Test fun lectionaryTolerance() {
        assertNull(FaithParsers.lectionary(null))
        assertNull(FaithParsers.lectionary("not json"))
        assertNull(FaithParsers.lectionary("""{"version":1}"""))
        assertNull(FaithParsers.lectionary("[".repeat(10_000)))
        val l = FaithParsers.lectionary(lect(1, nov29, """"bad-date":{"readings":[{"ref":"LUK 1:1"}]}""", """"2026-12-01":{"readings":[{"label":"x"},{"ref":5}]}""", """"2026-12-02":"text""""))!!
        assertEquals(setOf("2026-11-29"), l.days.keys)
    }

    @Test fun creditLine() {
        assertEquals(
            "Commission for Liturgy, Syro-Malabar Church (Panchangam 2025-26)",
            Lectionaries.credit("Syro-Malabar Liturgical Calendar (Second Set) 2025-2026 [Panchangam], Commission for Liturgy, Syro-Malabar Major Archiepiscopal Curia - https://example.org/x.pdf"),
        )
        assertEquals("Some book", Lectionaries.credit("Some book - https://example.org"))
        assertEquals("", Lectionaries.credit("  "))
    }

    @Test fun briefingLine() {
        val day = FaithParsers.lectionary(lect(1, nov29))!!.day("2026-11-29")
        val name: (String) -> String = { if (it == "LUK") "Luke" else it }
        assertEquals("First Sunday of Annunciation · Luke 1:5-25 · Saint Andrew", FaithBriefing.line(day, "Saint Andrew", name))
        assertEquals("First Sunday of Annunciation · Luke 1:5-25", FaithBriefing.line(day, "A".repeat(100), name))
        assertEquals("Saint of the day: Saint Andrew", FaithBriefing.line(null, "Saint Andrew", name))
        assertNull(FaithBriefing.line(null, null, name))
    }

    // ───── Saints ─────

    private val saintsJson = """
        {"version":1,"note":"n","days":{
          "02-28":[{"id":"a","name":{"en":"Saint A","ml":""},"title":{"en":"Martyr"},"years":"d. 300","bio":{"en":"Bio A","ml":""},"calendar":"roman"}],
          "02-29":[{"id":"leap","name":{"en":"Saint Leap","ml":"വിശുദ്ധ"},"bio":{"en":"Leap"},"calendar":"syromalabar",
                    "words":{"text":"Pray always","source":"Letters, 3"},"patron":{"en":"farmers"}}],
          "07-03":[{"id":"thomas","name":{"en":"Saint Thomas the Apostle","ml":"മാർ തോമാ ശ്ലീഹാ"},"calendar":"both"},
                   {"id":"other","name":{"en":"Saint Other"}},
                   {"id":"thomas","name":{"en":"Duplicate"}},
                   {"id":"bad id!","name":{"en":"Bad"}},
                   {"id":"noname"}],
          "13-01":[{"id":"x","name":{"en":"Wrong month"}}],
          "07-04":"not a list"
        }}
    """.trimIndent()

    @Test fun saintsParseAndLookup() {
        val book = Saints.parse(saintsJson)!!
        assertEquals(setOf("02-28", "02-29", "07-03"), book.days.keys)
        val july = Saints.forDate(book, LocalDate.of(2026, 7, 3))
        assertEquals(listOf("thomas", "other"), july.map { it.id })
        assertEquals("Roman and Syro-Malabar calendars", july[0].calendarLabel)
        assertEquals("Roman calendar", july[1].calendarLabel) // missing calendar reads as roman
        assertTrue(Saints.forDate(book, LocalDate.of(2026, 7, 5)).isEmpty())
    }

    @Test fun leapDay() {
        val book = Saints.parse(saintsJson)!!
        assertEquals(listOf("leap"), Saints.forDate(book, LocalDate.of(2028, 2, 29)).map { it.id })
        assertEquals(listOf("a"), Saints.forDate(book, LocalDate.of(2028, 2, 28)).map { it.id })
        // Not a leap year: the 29th's saints are kept on the 28th, after the day's own.
        assertEquals(listOf("a", "leap"), Saints.forDate(book, LocalDate.of(2027, 2, 28)).map { it.id })
        assertEquals("02-29", Saints.dayKey(LocalDate.of(2028, 2, 29)))
    }

    @Test fun emptyMalayalamFallsBack() {
        val a = Saints.parse(saintsJson)!!.on("02-28")[0]
        assertEquals("Saint A", a.name.pick(Lang.ML))
        assertTrue(a.name.missing(Lang.ML))
        assertFalse(a.name.missing(Lang.EN))
        assertEquals("Bio A", a.bio.pick(Lang.ML))
        assertNull(a.words)
    }

    @Test fun saintsSearchShareAndMonth() {
        val book = Saints.parse(saintsJson)!!
        assertEquals("thomas", Saints.search(book, "thomas")[0].saint.id)
        assertEquals("thomas", Saints.search(book, "തോമാ")[0].saint.id)
        assertEquals("leap", Saints.search(book, "farmers")[0].saint.id) // patronage after names
        assertTrue(Saints.search(book, " ").isEmpty())
        assertEquals(listOf("a", "leap"), Saints.month(book, 2).map { it.saint.id })
        val leap = book.find("02-28", "leap")!! // found on another day too
        assertEquals("Saint Leap\n\n“Pray always”\n— Letters, 3", Saints.shareText(leap, Lang.EN))
        assertEquals("Saint A\nMartyr", Saints.shareText(book.on("02-28")[0], Lang.EN))
        assertEquals("3 July", Saints.dayLabel("07-03"))
    }

    @Test fun saintsTolerance() {
        assertNull(Saints.parse(null))
        assertNull(Saints.parse(""))
        assertNull(Saints.parse("{\"days\":{}}"))
        assertNull(Saints.parse("[1,2,3]"))
        assertNull(Saints.parse("{".repeat(5_000)))
    }

    // ───── Prayers and JSON tolerance ─────

    @Test fun prayersTolerateBrokenEntries() {
        val book = FaithParsers.prayers(
            """{"version":1,"groups":[{"id":"basic","name":{"en":"Basic","ml":"അടിസ്ഥാന"}},{"id":"basic"},{"name":"x"}],
               "prayers":[{"id":"our_father","group":"basic","title":{"en":"Our Father","ml":"സ്വർഗ്ഗസ്ഥനായ പിതാവേ"},"text":{"en":"Our Father, who art in heaven","ml":""}},
                          {"id":"x","title":{"en":"No text"}},
                          {"id":"lone","group":"nowhere","title":"Plain title","text":"Plain text"},
                          {"id":"our_father","title":{"en":"Duplicate"},"text":{"en":"d"}},
                          42]}""",
        )!!
        assertEquals(listOf("our_father", "lone"), book.prayers.map { it.id })
        assertEquals(1, book.groups.size)
        assertEquals(listOf("lone"), book.ungrouped.map { it.id })
        val p = book.prayer("our_father")!!
        assertEquals("Our Father, who art in heaven", p.text.pick(Lang.ML))
        assertTrue(p.text.missing(Lang.ML))
        assertEquals(listOf("our_father"), book.search("heaven").map { it.id })
        assertEquals(listOf("our_father"), book.search("പിതാവേ").map { it.id })
        assertNull(FaithParsers.prayers("""{"prayers":[]}"""))
        assertNull(FaithParsers.prayers("nonsense"))
    }

    @Test fun bibleIndexAndChaptersTolerance() {
        assertNull(FaithParsers.bibleIndex("""{"books":[]}"""))
        val idx = FaithParsers.bibleIndex("""{"key":"drb","books":[{"code":"GEN","name":"Genesis","testament":"OT","chapters":50},{"code":"toolong","name":"x","chapters":1},{"code":"MAT","name":"Matthew","testament":"NT","chapters":0}]}""")!!
        assertEquals(listOf("GEN"), idx.books.map { it.code })
        val ch = FaithParsers.chapters("""[["a", 5, null, "d"], "oops", []]""")!!
        assertEquals(listOf("a", "", "", "d"), ch[0])
        assertTrue(ch[1].isEmpty())
        assertNull(FaithParsers.chapters("""[[""]]"""))
        assertNull(FaithParsers.chapters("{}"))
    }

    // ───── User state ─────

    @Test fun stateRoundTripAndRepair() {
        val s = FaithState(
            lang = Lang.BOTH, prayerLang = Lang.ML, translation = Translations.CPDV, textSize = 3, lastBook = "JHN", lastChapter = 3,
            marks = mapOf(FaithState.markKey("JHN", 3, 16) to Mark(bookmark = true, color = 2, note = "God so loved", updatedAt = 5)),
            favourites = setOf("our_father"), saintFavourites = setOf("thomas"),
            plans = mapOf("year" to PlanProgress(20_000, mapOf(0 to 20_000L, 1 to 20_001L))),
            rosary = RosaryPlace("joyful", 12, 20_001), reminderMinute = 390,
        )
        assertEquals(s, FaithCodec.decode(FaithCodec.encode(s)))
        assertNull(FaithCodec.decode("{}"))
        assertNull(FaithCodec.decode("garbage"))
        val repaired = FaithCodec.decode("""{"faith":1,"textSize":99,"translation":"kjv","lastBook":"zzzz","marks":{"bad":{"b":true},"JHN.3.16":{"c":99}},"reminderMinute":5000,"saintFavourites":["ok","bad id"]}""")!!
        assertEquals(FaithState.MAX_SIZE, repaired.textSize)
        assertEquals(Translations.DRB, repaired.translation)
        assertEquals("", repaired.lastBook)
        assertEquals(FaithState.COLORS, repaired.marks.values.single().color)
        assertEquals(-1, repaired.reminderMinute)
        assertEquals(setOf("ok"), repaired.saintFavourites)
    }

    @Test fun notesSearch() {
        val s = FaithState().withMarks("JHN", 3, 16..17, now = 10) { it.copy(note = "Love of God") }
            .withMarks("PSA", 22, 1..1, now = 20) { it.copy(bookmark = true) }
        assertEquals(2, FaithMarks.searchNotes(s, "love", 10).size)
        assertTrue(FaithMarks.searchNotes(s, "nothing", 10).isEmpty())
        assertEquals("PSA", FaithMarks.list(s).first().code) // newest first
        val cleared = s.withMarks("PSA", 22, 1..1, now = 30) { Mark() }
        assertEquals(2, cleared.marks.size)
    }

    @Test fun biPicking() {
        assertEquals("a · b", Bi("a", "b").pick(Lang.BOTH))
        assertEquals("b", Bi("", "b").pick(Lang.EN))
        assertTrue(Bi().isEmpty)
    }

    @Test fun realBundledLectionaryAndSaintsIfPresent() {
        val dir = FaithAssets.dir ?: return
        val lectFile = java.io.File(dir, "lectionary_sm.json")
        if (lectFile.isFile) {
            val l = FaithParsers.lectionary(lectFile.readText(Charsets.UTF_8))
            assertNotNull("lectionary_sm.json parses", l)
            assertTrue(l!!.days.isNotEmpty())
        }
        val saintsFile = java.io.File(dir, "saints.json")
        if (saintsFile.isFile) {
            val book = Saints.parse(saintsFile.readText(Charsets.UTF_8))
            assertNotNull("saints.json parses", book)
            for ((day, list) in book!!.days) assertTrue(day, list.isNotEmpty())
        }
    }
}
