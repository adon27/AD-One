package com.adone.app.feature.reading

import com.adone.app.feature.reading.data.LibraryParser
import com.adone.app.feature.reading.domain.Library
import com.adone.app.feature.reading.domain.LibraryMerge
import com.adone.app.feature.reading.domain.PackOrigin
import com.adone.app.feature.reading.domain.PackRules
import com.adone.app.feature.reading.domain.ReadingCategories
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Checks the library file that ships in the app, and that a damaged file is refused or repaired, never fatal. */
class LibraryContentTest {

    /** Unit tests normally run with the module as working directory; the second path covers a run from the project root. */
    private fun assetDir(): File {
        val dir = listOf("src/main/assets/reading", "app/src/main/assets/reading").map { File(it) }.firstOrNull { File(it, "library.json").isFile }
        assertNotNull("assets/reading not found from ${File("").absolutePath}", dir)
        return dir!!
    }

    private fun assetText(): String = File(assetDir(), "library.json").readText(Charsets.UTF_8)

    /** Every bundled pack file, in the order the app reads them (by file name). */
    private fun packFiles(): List<File> =
        File(assetDir(), "packs").listFiles()?.filter { it.name.endsWith(".json") }?.sortedBy { it.name }.orEmpty()

    private fun words(text: String): Int = text.trim().split(Regex("\\s+")).count { it.isNotEmpty() }

    private val library: Library by lazy { LibraryParser.parse(assetText()) }

    // ── The shipped file ──

    @Test fun nothingInTheFileIsSkippedByTheParser() {
        val raw = JSONObject(assetText()).getJSONArray("books")
        var rawCards = 0
        for (i in 0 until raw.length()) rawCards += raw.getJSONObject(i).getJSONArray("cards").length()
        assertEquals(raw.length(), library.books.size)
        assertEquals(rawCards, library.cards.size)
    }

    @Test fun sizeOfTheLibrary() {
        assertTrue("books: ${library.books.size}", library.books.size >= 60)
        assertTrue("cards: ${library.cards.size}", library.cards.size >= 330)
    }

    @Test fun everyBookHasFiveToSevenCardsAndItsDetails() {
        for (book in library.books) {
            assertTrue("${book.id}: ${book.cards.size} cards", book.cards.size in 5..7)
            assertTrue("${book.id}: title", book.title.isNotBlank())
            assertTrue("${book.id}: author", book.author.isNotBlank())
            assertTrue("${book.id}: year", book.year.isNotBlank())
            assertTrue("${book.id}: why", book.why.isNotBlank() && !book.why.contains('\n'))
            assertTrue("${book.id}: minutes ${book.minutes}", book.minutes in 1..15)
            assertTrue("${book.id}: card belongs to another book", book.cards.all { it.bookId == book.id })
        }
    }

    @Test fun idsAreUniqueShortAndPlain() {
        val id = Regex("[a-z0-9]{2,12}")
        assertEquals(library.books.size, library.books.map { it.id }.toSet().size)
        assertEquals(library.cards.size, library.cardIds.toSet().size)
        assertTrue(library.books.all { id.matches(it.id) })
        assertTrue(library.cards.all { id.matches(it.id) })
        // A book id and a card id never collide either: both are used in routes and test tags.
        assertTrue(library.books.map { it.id }.intersect(library.cardIds.toSet()).isEmpty())
    }

    @Test fun everyCardHasATitleAndABodyOfComfortableLength() {
        for (card in library.cards) {
            assertTrue("${card.id}: title", card.title.isNotBlank())
            assertTrue("${card.id}: title has ${words(card.title)} words", words(card.title) <= 8)
            val n = words(card.body)
            assertTrue("${card.id}: body has $n words", n in 40..100)
            assertFalse("${card.id}: body must be one paragraph", card.body.contains('\n'))
            assertTrue("${card.id}: try-this too long", words(card.tryThis) <= 30)
        }
    }

    @Test fun categoriesComeFromTheFixedListAndNoneIsEmpty() {
        assertEquals(14, ReadingCategories.all.size)
        assertTrue(library.books.all { it.category in ReadingCategories.keys })
        // The first eleven shelves are filled by the built-in library; faith, work and family by the packs.
        for (category in ReadingCategories.all.take(11)) {
            assertTrue("${category.key}: ${library.inCategory(category.key).size} books", library.inCategory(category.key).size >= 5)
        }
    }

    // ── The whole bundled library: library.json and every pack ──

    @Test fun everyBundledFilePassesThePackRulesWithIdsAndTitlesUniqueEverywhere() {
        val ids = HashMap<String, String>()
        val titles = HashMap<String, String>()
        val base = PackRules.checkLibrary(assetText(), "library.json", ids, titles)
        assertTrue("library.json: ${base.errors}", base.ok)
        val files = packFiles()
        assertTrue("bundled packs: ${files.size}", files.size >= 6)
        val names = HashSet<String>()
        for (file in files) {
            val verdict = PackRules.check(file.readText(Charsets.UTF_8), file.name, ids, titles)
            assertTrue("${file.name}: ${verdict.errors}", verdict.ok)
            val pack = verdict.pack!!
            assertEquals("${file.name}: pack name and file name", file.name.removeSuffix(".json"), pack.name)
            assertTrue("${file.name}: pack name used twice", names.add(pack.name))
        }
    }

    @Test fun theMergedLibraryHoldsEveryBookOnceAndEveryShelfHasBooks() {
        val base = LibraryParser.parseBooks(assetText())
        val packs = packFiles().map { LibraryParser.parsePack(it.readText(Charsets.UTF_8)) }
        val merged = LibraryMerge.merge(base, packs, emptyList())
        val all = Library(merged.books)
        val raw = base.size + packs.sumOf { it.books.size }
        assertEquals("nothing is dropped from the bundled files", raw, all.books.size)
        assertTrue("books: ${all.books.size}", all.books.size >= 250)
        assertEquals(all.books.size, all.books.map { it.id }.toSet().size)
        assertEquals(all.books.size, all.books.map { PackRules.norm(it.title) }.toSet().size)
        assertEquals(all.cards.size, all.cardIds.toSet().size)
        assertTrue(all.books.map { it.id }.intersect(all.cardIds.toSet()).isEmpty())
        assertTrue(merged.packs.all { it.origin == PackOrigin.BUNDLED && it.dropped == 0 && !it.superseded })
        for (category in ReadingCategories.all) {
            assertTrue("${category.key}: ${all.inCategory(category.key).size} books", all.inCategory(category.key).size >= 5)
        }
        assertTrue("no bundled book should land on More", all.inCategory(ReadingCategories.MORE.key).isEmpty())
        // The everyday (forgiving) reader keeps exactly what the strict checker passes.
        for (pack in packs) assertTrue(pack.books.all { b -> b.cards.size in 4..8 && b.pack == pack.name })
    }

    @Test fun noCardTextIsRepeated() {
        assertEquals(library.cards.size, library.cards.map { it.body }.toSet().size)
        for (book in library.books) assertEquals("${book.id}: repeated card title", book.cards.size, book.cards.map { it.title }.toSet().size)
    }

    @Test fun lookupsWork() {
        val card = library.cards.first()
        assertEquals(card, library.card(card.id))
        assertEquals(card.bookId, library.bookOf(card)?.id)
        assertEquals(library.books.size, ReadingCategories.all.sumOf { library.inCategory(it.key).size })
    }

    // ── A damaged file ──

    private fun book(id: String, cards: String, category: String = "mind") =
        """{"id":"$id","title":"T $id","author":"A","year":"2000","category":"$category","why":"W","minutes":2,"cards":[$cards]}"""

    private fun card(id: String, title: String = "Title", body: String = "Body text") = """{"id":"$id","title":"$title","body":"$body"}"""

    @Test fun textThatIsNotALibraryIsRefused() {
        for (bad in listOf("", "   ", "not json", "[]", "{}", """{"books":7}""", """{"books":[]}""", """{"books":[1,2,"x",null]}""", "{\"books\":[{\"id\":")) {
            assertThrows("should refuse: $bad", Exception::class.java) { LibraryParser.parse(bad) }
        }
    }

    @Test fun brokenEntriesAreSkippedAndTheRestKept() {
        val text = """{"books":[
            ${book("good", card("good1") + "," + card("good2"))},
            ${book("nocards", "")},
            ${book("badcat", card("badcat1"), category = "Cooking!")},
            ${book("future", card("future1"), category = "cooking")},
            ${book("good", card("dupe1"))},
            ${book("mixed", card("mixed1") + "," + card("good1") + "," + card("mixed2", title = "") + "," + card("mixed3", body = "") + ",7,null")},
            {"id":"untitled","category":"mind","cards":[${card("untitled1")}]},
            {"id":"bad id","title":"x","category":"mind","cards":[${card("space1")}]}
        ]}"""
        val lib = LibraryParser.parse(text)
        // A malformed category is refused; a well-formed one this version does not know goes to the "More" shelf.
        assertEquals(listOf("good", "future", "mixed"), lib.books.map { it.id })
        assertEquals(listOf("good1", "good2", "future1", "mixed1"), lib.cardIds)
        assertEquals(listOf("future"), lib.inCategory("more").map { it.id })
    }

    @Test fun wrongTypesReadAsEmptyNotAsACrash() {
        val text = """{"books":[{"id":"b1","title":"T","author":5,"year":null,"category":"mind","why":["x"],"minutes":"soon","cards":[
            {"id":"b1c1","title":"One","body":"Body","try":3}]}]}"""
        val b = LibraryParser.parse(text).books.single()
        assertEquals("", b.author)
        assertEquals("", b.year)
        assertEquals("", b.why)
        assertEquals(1, b.minutes)
        assertEquals("", b.cards.single().tryThis)
    }

    @Test fun absurdlyNestedOrHugeTextIsRefusedBeforeParsing() {
        assertThrows(Exception::class.java) { LibraryParser.parse("{\"books\":" + "[".repeat(5_000) + "]".repeat(5_000) + "}") }
        assertThrows(Exception::class.java) { LibraryParser.parse(" ".repeat(LibraryParser.MAX_CHARS + 1)) }
    }
}
