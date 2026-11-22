package com.adone.app.feature.reading

import com.adone.app.feature.reading.data.LibraryParser
import com.adone.app.feature.reading.domain.Library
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
    private fun assetText(): String {
        val file = listOf("src/main/assets/reading/library.json", "app/src/main/assets/reading/library.json")
            .map { File(it) }.firstOrNull { it.isFile }
        assertNotNull("library.json not found from ${File("").absolutePath}", file)
        return file!!.readText(Charsets.UTF_8)
    }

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
        assertEquals(11, ReadingCategories.all.size)
        assertTrue(library.books.all { it.category in ReadingCategories.keys })
        for (category in ReadingCategories.all) {
            assertTrue("${category.key}: ${library.inCategory(category.key).size} books", library.inCategory(category.key).size >= 5)
        }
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
            ${book("badcat", card("badcat1"), category = "cooking")},
            ${book("good", card("dupe1"))},
            ${book("mixed", card("mixed1") + "," + card("good1") + "," + card("mixed2", title = "") + "," + card("mixed3", body = "") + ",7,null")},
            {"id":"untitled","category":"mind","cards":[${card("untitled1")}]},
            {"id":"bad id","title":"x","category":"mind","cards":[${card("space1")}]}
        ]}"""
        val lib = LibraryParser.parse(text)
        assertEquals(listOf("good", "mixed"), lib.books.map { it.id })
        assertEquals(listOf("good1", "good2", "mixed1"), lib.cardIds)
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
