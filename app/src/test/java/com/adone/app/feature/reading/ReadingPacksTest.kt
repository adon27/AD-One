package com.adone.app.feature.reading

import com.adone.app.feature.reading.data.LibraryParser
import com.adone.app.feature.reading.domain.Book
import com.adone.app.feature.reading.domain.BookSort
import com.adone.app.feature.reading.domain.Covers
import com.adone.app.feature.reading.domain.DailyPicker
import com.adone.app.feature.reading.domain.IdeaCard
import com.adone.app.feature.reading.domain.IndexEntry
import com.adone.app.feature.reading.domain.IndexException
import com.adone.app.feature.reading.domain.Library
import com.adone.app.feature.reading.domain.LibraryMerge
import com.adone.app.feature.reading.domain.NewBooks
import com.adone.app.feature.reading.domain.PackFile
import com.adone.app.feature.reading.domain.PackIndex
import com.adone.app.feature.reading.domain.PackOrigin
import com.adone.app.feature.reading.domain.PackPreview
import com.adone.app.feature.reading.domain.PackRules
import com.adone.app.feature.reading.domain.ReadingCategories
import com.adone.app.feature.reading.domain.ReadingChoices
import com.adone.app.feature.reading.domain.ReadingCodec
import com.adone.app.feature.reading.domain.ReadingPack
import com.adone.app.feature.reading.domain.ReadingState
import com.adone.app.feature.reading.domain.UpdateChoice
import com.adone.app.feature.reading.domain.UpdateResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Packs, the merged library, updates and covers: every rule that needs no Android. */
class ReadingPacksTest {

    // ── Building pack text ──

    private val body = "B".repeat(200)
    private val why = "A short and honest reason to read this book."

    private fun card(id: String, title: String = "A card title", text: String = body, extra: String = "") =
        """{"id":"$id","title":"$title","body":"$text"$extra}"""

    private fun bookJson(
        id: String, title: String = "Title $id", category: String = "mind", cards: Int = 4,
        cardJson: (Int) -> String = { card("$id$it") }, minutes: String = "3", year: String = "\"2001\"",
    ) = """{"id":"$id","title":"$title","author":"An Author","year":$year,"category":"$category","why":"$why","minutes":$minutes,""" +
        """"cards":[${(1..cards).joinToString(",") { cardJson(it) }}]}"""

    private fun pack(name: String = "testpack", version: String = "1", title: String = "\"Test pack\"", books: List<String> = emptyList()) =
        """{"pack":"$name","version":$version,"title":$title,"books":[${books.joinToString(",")}]}"""

    private fun check(text: String, anyCategory: Boolean = false) = PackRules.check(text, anyCategory = anyCategory)

    // ── Pack validation ──

    @Test fun aGoodPackPasses() {
        val v = check(pack(books = listOf(bookJson("aa"), bookJson("bb", category = "faith"))))
        assertTrue(v.errors.toString(), v.ok)
        val p = v.pack!!
        assertEquals("testpack", p.name)
        assertEquals(1, p.version)
        assertEquals("Test pack", p.title)
        assertEquals(listOf("aa", "bb"), p.books.map { it.id })
        assertEquals(8, p.cardCount)
        assertTrue(p.books.all { it.pack == "testpack" })
    }

    @Test fun textThatIsNotAPackIsRefusedWithoutACrash() {
        val hostile = listOf(
            "", "   ", "null", "[]", "[1,2]", "{", "not json at all", "{\"pack\":", "\u0000\u0001",
            "{\"books\":" + "[".repeat(50_000) + "]".repeat(50_000) + "}",
            "{\"a\":" + "{\"a\":".repeat(5_000) + "1" + "}".repeat(5_001),
            " ".repeat(PackRules.MAX_CHARS + 1),
        )
        for (text in hostile) {
            val v = check(text)
            assertFalse("should refuse: ${text.take(30)}", v.ok)
            assertNull(v.pack)
            assertTrue(v.errors.isNotEmpty())
        }
    }

    @Test fun theHeaderMustBeRight() {
        val b = bookJson("aa")
        assertFalse(check(pack(name = "Bad Name", books = listOf(b))).ok)
        assertFalse(check(pack(name = "x".repeat(PackRules.MAX_NAME + 1), books = listOf(b))).ok)
        assertFalse(check(pack(name = "../evil", books = listOf(b))).ok)
        for (version in listOf("0", "-1", "1.5", "\"1\"", "true", "null", "99999999999")) {
            assertFalse("version $version", check(pack(version = version, books = listOf(b))).ok)
        }
        assertFalse(check(pack(title = "\"  \"", books = listOf(b))).ok)
        assertFalse(check(pack(title = "7", books = listOf(b))).ok)
        assertFalse("no books", check(pack()).ok)
        assertFalse("books not a list", check("""{"pack":"p","version":1,"title":"T","books":{"a":1}}""").ok)
    }

    @Test fun everyBookRuleOfTheScriptIsApplied() {
        fun refused(book: String) = assertFalse(book.take(80), check(pack(books = listOf(book))).ok)
        refused(bookJson("Bad Id"))
        refused(bookJson("x".repeat(PackRules.MAX_BOOK_ID + 1)))
        refused(bookJson("aa", category = "cooking"))
        refused(bookJson("aa", cards = 3))
        refused(bookJson("aa", cards = 9))
        refused(bookJson("aa", minutes = "0"))
        refused(bookJson("aa", minutes = "11"))
        refused(bookJson("aa", minutes = "2.5"))
        refused(bookJson("aa", year = "2001"))
        refused(bookJson("aa", title = " "))
        refused(bookJson("aa", cardJson = { card("aa${it + 1}") }))
        refused(bookJson("aa", cardJson = { card("aa$it", text = "too short") }))
        refused(bookJson("aa", cardJson = { card("aa$it", text = "C".repeat(651)) }))
        refused(bookJson("aa", cardJson = { card("aa$it", title = "abc") }))
        refused(bookJson("aa", cardJson = { card("aa$it", extra = ""","try":"short"""") }))
        refused(bookJson("aa", cardJson = { card("aa$it", extra = ""","script":"x"""") }))
        refused(bookJson("aa", cardJson = { if (it == 2) "7" else card("aa$it") }))
        refused("""{"id":"aa","title":"T"}""")
        refused("\"a book\"")
        // A "try" line of the right length is fine.
        assertTrue(check(pack(books = listOf(bookJson("aa", cardJson = { card("aa$it", extra = ""","try":"Do one small thing today."""") })))).ok)
    }

    @Test fun anUnknownButPlainCategoryIsAcceptedOnlyWhenAsked() {
        val text = pack(books = listOf(bookJson("aa", category = "cooking")))
        assertFalse(check(text).ok)
        val v = check(text, anyCategory = true)
        assertTrue(v.errors.toString(), v.ok)
        assertEquals("cooking", v.pack!!.books.single().category)
        // Not a plain word: refused either way.
        assertFalse(check(pack(books = listOf(bookJson("aa", category = "Cook ing!"))), anyCategory = true).ok)
    }

    @Test fun idsAndTitlesMustBeUniqueWithinAndAcrossFiles() {
        assertFalse(check(pack(books = listOf(bookJson("aa"), bookJson("aa", title = "Other")))).ok)
        assertFalse("same title once normalised", check(pack(books = listOf(bookJson("aa", title = "The  Book!"), bookJson("bb", title = "the book")))).ok)
        val ids = HashMap<String, String>()
        val titles = HashMap<String, String>()
        assertTrue(PackRules.check(pack(name = "one", books = listOf(bookJson("aa"))), "one.json", ids, titles).ok)
        val second = PackRules.check(pack(name = "two", books = listOf(bookJson("aa", title = "Fresh"))), "two.json", ids, titles)
        assertFalse(second.ok)
        assertTrue(second.errors.single().contains("one.json"))
    }

    @Test fun aHostileFileCannotMakeTheCheckSlowOrTheReportLong() {
        // Thousands of cards are not walked one by one; thousands of errors are counted but only a few kept.
        val manyCards = bookJson("aa", cards = 5000)
        val v = check(pack(books = listOf(manyCards)))
        assertFalse(v.ok)
        val bad = (1..300).map { bookJson("Bad$it") }
        val many = check(pack(books = bad))
        assertTrue(many.errorCount >= 300)
        assertEquals(PackRules.MAX_ERRORS, many.errors.size)
        assertTrue(many.errors.all { it.length <= 300 })
        val tooMany = (1..PackRules.MAX_BOOKS + 1).joinToString(",") { "1" }
        assertFalse(check("""{"pack":"p","version":1,"title":"T","books":[$tooMany]}""").ok)
    }

    @Test fun controlAndDirectionCharactersNeverReachTheScreen() {
        assertEquals("a b", PackRules.clean("a‮b"))
        assertEquals("a b", PackRules.clean("\u0007a\u0000b\n"))
        assertEquals("plain", PackRules.clean("  plain  "))
        val v = check(pack(books = listOf(bookJson("aa", title = "Evil\\u202Etitle"))))
        assertTrue(v.errors.toString(), v.ok)
        assertEquals("Evil title", v.pack!!.books.single().title)
        // Lengths are counted as Python counts them: one emoji is one character.
        assertEquals(1, PackRules.len("😀"))
    }

    @Test fun packBytesAreCheckedForSizeAndEncodingFirst() {
        val good = pack(books = listOf(bookJson("aa"))).toByteArray(Charsets.UTF_8)
        assertTrue(PackFile.check(good).verdict.ok)
        assertNotNull(PackFile.check(good).text)
        assertNotNull(PackFile.check(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + good).pack)
        assertNull(PackFile.check(ByteArray(0)).pack)
        assertNull(PackFile.check(ByteArray(PackRules.MAX_BYTES + 1) { ' '.code.toByte() }).pack)
        assertNull(PackFile.check(byteArrayOf(0xC3.toByte(), 0x28)).pack)
        assertNull(PackFile.check(pack().toByteArray()).text)
    }

    // ── The forgiving reader used every day ──

    @Test fun theEverydayReaderKeepsGoodBooksOfABrokenPack() {
        val p = LibraryParser.parsePack(pack(books = listOf(bookJson("aa"), "7", """{"id":"bad id"}""", bookJson("bb", category = "newshelf"))))
        assertEquals(listOf("aa", "bb"), p.books.map { it.id })
        assertThrows(Exception::class.java) { LibraryParser.parsePack(pack(name = "Bad Name", books = listOf(bookJson("aa")))) }
        assertThrows(Exception::class.java) { LibraryParser.parsePack(pack(version = "0", books = listOf(bookJson("aa")))) }
        assertThrows(Exception::class.java) { LibraryParser.parsePack("[]") }
    }

    // ── Merging ──

    private fun book(id: String, title: String = "Book $id", category: String = "mind", pack: String = "", cards: Int = 2, text: String = "text") =
        Book(id, title, "Author", "2000", category, "why", 2, (1..cards).map { IdeaCard("$id$it", id, "Card $it", "$text $it") }, pack)

    private fun rp(name: String, version: Int, vararg books: Book) = ReadingPack(name, version, "Pack $name", books.map { it.copy(pack = name) })

    @Test fun mergeOrderIsBaseThenBundledThenInstalled() {
        val merged = LibraryMerge.merge(
            listOf(book("a")),
            listOf(rp("zeta", 1, book("z")), rp("alpha", 1, book("b"))),
            listOf(rp("local", 1, book("l"))),
        )
        assertEquals(listOf("a", "b", "z", "l"), merged.books.map { it.id })
        assertEquals(listOf("", "alpha", "zeta", "local"), merged.books.map { it.pack })
        assertEquals(listOf("alpha", "zeta", "local"), merged.packs.map { it.name })
        assertEquals(PackOrigin.INSTALLED, merged.packs.last().origin)
        assertTrue(merged.packs.last().removable)
        assertFalse(merged.packs.first().removable)
    }

    @Test fun aNewerInstalledPackReplacesTheBundledOne() {
        val bundled = listOf(rp("faith", 1, book("f1"), book("f2")))
        val newer = LibraryMerge.merge(emptyList(), bundled, listOf(rp("faith", 2, book("f1"), book("f2"), book("f3"))))
        assertEquals(listOf("f1", "f2", "f3"), newer.books.map { it.id })
        val info = newer.packs.single()
        assertEquals(2, info.version)
        assertEquals(PackOrigin.INSTALLED, info.origin)
        assertEquals(3, info.books)
        assertEquals(mapOf("faith" to 2), LibraryMerge.versions(newer.packs))

        // The same or an older version on the phone is not used, but is listed so it can be removed.
        for (v in listOf(1, 0)) {
            val same = LibraryMerge.merge(emptyList(), bundled, listOf(rp("faith", v.coerceAtLeast(1), book("f1"))))
            assertEquals(listOf("f1", "f2"), same.books.map { it.id })
            assertEquals(PackOrigin.BUNDLED, same.packs.first().origin)
            assertTrue(same.packs[1].superseded)
            assertTrue(same.packs[1].removable)
        }
    }

    @Test fun duplicatesFromALaterSourceAreDroppedNeverACrash() {
        val base = listOf(book("a", title = "The Art of Thinking", text = "original"))
        val later = rp(
            "p", 1,
            book("a", title = "Different", text = "replacement"),       // same id
            book("b", title = "the art of  thinking!"),                // same title once normalised
            book("a1", title = "Card id clash"),                       // id of a card already in the library
            book("c", title = "Fine"),
        )
        val merged = LibraryMerge.merge(base, listOf(later), emptyList())
        assertEquals(listOf("a", "c"), merged.books.map { it.id })
        assertEquals("original 1", Library(merged.books).card("a1")!!.body)
        assertEquals(3, merged.packs.single().dropped)
        assertEquals(1, merged.packs.single().books)
    }

    @Test fun theResultDoesNotDependOnTheOrderFilesAreListed() {
        val packs = listOf(rp("b", 1, book("x", title = "Same")), rp("a", 1, book("y", title = "same")), rp("a", 3, book("w")))
        val one = LibraryMerge.merge(emptyList(), packs, emptyList())
        val two = LibraryMerge.merge(emptyList(), packs.reversed(), emptyList())
        assertEquals(one.books.map { it.id }, two.books.map { it.id })
        // Of two copies of one pack, the higher version is the one used.
        assertEquals(listOf("w", "x"), one.books.map { it.id })
    }

    @Test fun progressSurvivesAddingAndRemovingPacks() {
        val base = listOf(book("a", cards = 5), book("b", cards = 5))
        val before = Library(LibraryMerge.merge(base, emptyList(), emptyList()).books)
        val today = 20_000L
        var state = DailyPicker.forDay(ReadingState(read = setOf("a1", "b2")), before, today)
        state = state.copy(saved = mapOf("a1" to com.adone.app.feature.reading.domain.SavedLink("note-1", "abcd")), lastBook = "a")
        val stored = ReadingCodec.encode(state)

        // A pack arrives during the day: today's cards and every mark stay exactly as they were.
        val grown = Library(LibraryMerge.merge(base, emptyList(), listOf(rp("new", 1, book("n", cards = 5)))).books)
        val after = DailyPicker.forDay(ReadingCodec.decode(stored), grown, today)
        assertEquals(state, after)
        assertNotNull(grown.card("a1"))

        // The pack is removed again: marks are kept; only today's choice is made again if it used the pack.
        val withPackToday = state.copy(todayIds = listOf("n1", "a2"))
        val shrunk = DailyPicker.forDay(withPackToday, before, today)
        assertEquals(state.read, shrunk.read)
        assertEquals(state.saved, shrunk.saved)
        assertEquals("a", shrunk.lastBook)
        assertTrue(shrunk.todayIds.all { before.card(it) != null })
    }

    @Test fun aPreviewCountsOnlyBooksThatAreReallyNew() {
        val library = Library(LibraryMerge.merge(listOf(book("a", title = "Known")), listOf(rp("p", 1, book("b"))), emptyList()).books)
        val incoming = rp("p", 2, book("b"), book("c"), book("d", title = "known"))
        val preview = PackPreview.of(incoming, library, 1)
        assertEquals(3, preview.books)
        assertEquals(1, preview.newBooks)
        assertFalse(preview.isOlder)
        assertFalse(preview.isSame)
        assertTrue(PackPreview.of(rp("p", 1, book("b")), library, 1).isSame)
        assertTrue(PackPreview.of(rp("p", 1, book("b")), library, 2).isOlder)
    }

    // ── Shelves ──

    @Test fun anUnknownCategoryShowsUnderMore() {
        assertEquals("more", ReadingCategories.shelf("astrology").key)
        assertEquals("More", ReadingCategories.name("astrology"))
        assertEquals("Faith & Spirit", ReadingCategories.name("faith"))
        assertEquals("work", ReadingCategories.shelfKey("work"))
        assertEquals("Family & Relationships", ReadingCategories.name("family"))
        val lib = Library(listOf(book("a", category = "astrology"), book("b", category = "faith")))
        assertEquals(listOf("faith", "more"), lib.shelves.map { it.key })
        assertEquals(listOf("a"), lib.inCategory("more").map { it.id })
        assertTrue(lib.inCategory("astrology").isEmpty())
        assertFalse(ReadingCategories.wellFormed("Bad Key"))
        assertFalse(ReadingCategories.wellFormed(""))
    }

    @Test fun preferredShelvesShapeTodaysFiveButNeverEmptyIt() {
        val lib = Library(listOf(book("a", category = "faith", cards = 6), book("b", category = "mind", cards = 6)))
        assertEquals(lib.cardIds, DailyPicker.pool(lib, emptySet()))
        assertEquals((1..6).map { "a$it" }, DailyPicker.pool(lib, setOf("faith")))
        // Fewer than five unread on the preferred shelf: the whole library is used.
        assertEquals(lib.cardIds, DailyPicker.pool(lib, setOf("faith"), read = setOf("a1", "a2")))
        // A preference that matches nothing (a removed pack): the whole library.
        assertEquals(lib.cardIds, DailyPicker.pool(lib, setOf("family")))
        val day = DailyPicker.forDay(ReadingState(), lib, 100, setOf("faith"))
        assertTrue(day.todayIds.isNotEmpty() && day.todayIds.all { it.startsWith("a") })
        // Changing the preference rearranges today only while nothing of today has been read.
        val begun = day.copy(read = setOf(day.todayIds.first()))
        assertEquals(begun, DailyPicker.afterPreferenceChange(begun, lib, 100, setOf("mind")))
        assertTrue(DailyPicker.afterPreferenceChange(day, lib, 100, setOf("mind")).todayIds.all { it.startsWith("b") })
    }

    @Test fun choicesAreStoredAsPlainTextAndReadBackSafely() {
        assertEquals(setOf("faith", "more"), ReadingChoices.decodePreferred("faith, more,unknown,,<script>"))
        assertEquals("mind,faith", ReadingChoices.encodePreferred(setOf("faith", "mind")))
        assertTrue(ReadingChoices.decodePreferred(null).isEmpty())
        assertEquals(BookSort.SHELF, BookSort.of("nonsense"))
        assertEquals(BookSort.TITLE, BookSort.of("title"))
        assertEquals(UpdateChoice.UNDECIDED, UpdateChoice.of(null))
        assertEquals(UpdateChoice.ON, UpdateChoice.of("on"))
        assertEquals(UpdateResult.NEVER, UpdateResult.of("garbage"))
        assertEquals(UpdateResult.NONE_YET, UpdateResult.of("none"))
        assertEquals("No updates yet", UpdateResult.NONE_YET.text)
    }

    @Test fun sortingAShelf() {
        val books = listOf(
            book("c", title = "The Zebra").copy(author = "Ann Young"),
            book("a", title = "Apples").copy(author = "Zed Adams", minutes = 9),
            book("b", title = "A Mango").copy(author = "Bo Brown", minutes = 1),
        )
        assertEquals(listOf("a", "b", "c"), BookSort.sort(books, BookSort.TITLE, emptySet()).map { it.id })
        assertEquals(listOf("a", "b", "c"), BookSort.sort(books, BookSort.AUTHOR, emptySet()).map { it.id })
        assertEquals(listOf("b", "c", "a"), BookSort.sort(books, BookSort.SHORTEST, emptySet()).map { it.id })
        assertEquals(listOf("b", "c", "a"), BookSort.sort(books, BookSort.SHELF, emptySet(), newIds = setOf("b")).map { it.id })
        // Started first, untouched next, finished last.
        assertEquals(listOf("a", "c", "b"), BookSort.sort(books, BookSort.UNREAD, setOf("b1", "b2", "a1")).map { it.id })
    }

    @Test fun booksFromALaterPackAreMarkedNewForTwoWeeks() {
        val first = NewBooks.update(null, emptyMap(), listOf("a", "b"), 100)
        assertTrue("the first library is not news", first.newIds.isEmpty())
        val later = NewBooks.update(first.seen, first.fresh, listOf("a", "b", "c"), 105)
        assertEquals(setOf("c"), later.newIds)
        assertTrue(later.changed)
        val stored = NewBooks.update(NewBooks.decodeSeen(NewBooks.encodeSeen(later.seen)), NewBooks.decodeFresh(NewBooks.encodeFresh(later.fresh)), listOf("a", "b", "c"), 110)
        assertEquals(setOf("c"), stored.newIds)
        assertTrue(NewBooks.update(stored.seen, stored.fresh, listOf("a", "b", "c"), 105 + NewBooks.DAYS).newIds.isEmpty())
        // Damaged stored values read as nothing, never as a crash.
        assertEquals(mapOf("ok" to 3L), NewBooks.decodeFresh("ok:3,bad id:4,x:,:5,y:zz"))
        assertEquals(setOf("a"), NewBooks.decodeSeen("a,,bad id,"))
    }

    // ── The update list ──

    private val sha = "ab".repeat(32)

    private fun entry(name: String = "faith", version: String = "2", file: String = "\"$name.json\"", sha256: String = "\"$sha\"", bytes: String = "1000") =
        """{"name":"$name","version":$version,"title":"Faith","file":$file,"sha256":$sha256,"bytes":$bytes,"books":40}"""

    private fun index(vararg entries: String, format: String = "1") = """{"version":$format,"packs":[${entries.joinToString(",")}]}"""

    @Test fun theUpdateListIsReadStrictly() {
        val list = PackIndex.parse(index(entry(), entry("work", version = "1")))
        assertEquals(listOf("faith", "work"), list.map { it.name })
        val faith = list.first()
        assertEquals(2, faith.version)
        assertEquals("faith.json", faith.file)
        assertEquals(1000, faith.bytes)
        assertEquals(40, faith.books)
        assertEquals(sha, faith.sha256)
        assertEquals("upper-case hex is accepted", sha, PackIndex.parse(index(entry(sha256 = "\"${sha.uppercase()}\""))).single().sha256)
    }

    @Test fun badEntriesAreLeftOutAndAWrongListIsRefused() {
        val bad = listOf(
            entry(name = "Bad Name"), entry(file = "\"../etc/passwd\""), entry(file = "\"https://evil.example/x.json\""),
            entry(file = "\"faith.exe\""), entry(file = "\"sub/faith.json\""), entry(sha256 = "\"abc\""), entry(sha256 = "\"${"zz".repeat(32)}\""),
            entry(bytes = "0"), entry(bytes = "${PackIndex.MAX_PACK_BYTES + 1}"), entry(version = "0"), entry(version = "\"3\""),
            "7", "null", "\"x\"",
        )
        assertTrue(PackIndex.parse(index(*bad.toTypedArray())).isEmpty())
        // The same pack twice: the higher version is the one meant.
        assertEquals(5, PackIndex.parse(index(entry(version = "5"), entry(version = "3"))).single().version)

        for (text in listOf("", "[]", "{}", "not json", """{"version":1}""", """{"version":"1","packs":[]}""", """{"version":0,"packs":[]}""",
            "{\"version\":1,\"packs\":" + "[".repeat(1000) + "]".repeat(1000) + "}", " ".repeat(PackIndex.MAX_INDEX_BYTES + 1))) {
            val e = assertThrows(IndexException::class.java) { PackIndex.parse(text) }
            assertFalse(e.newerFormat)
        }
        assertTrue(assertThrows(IndexException::class.java) { PackIndex.parse(index(format = "2")) }.newerFormat)
    }

    @Test fun onlyNewOrNewerPacksAreWanted() {
        assertTrue(PackIndex.isNewer(2, 1))
        assertTrue(PackIndex.isNewer(1, 0))
        assertFalse(PackIndex.isNewer(1, 1))
        assertFalse(PackIndex.isNewer(1, 2))
        val entries = PackIndex.parse(index(entry("work", version = "1"), entry("faith", version = "2"), entry("family", version = "1")))
        val wanted = PackIndex.wanted(entries, mapOf("faith" to 2, "family" to 0, "work" to 0, "other" to 9))
        assertEquals(listOf("family", "work"), wanted.map { it.name })
        assertTrue(PackIndex.wanted(entries, mapOf("faith" to 3, "family" to 1, "work" to 1)).isEmpty())
    }

    @Test fun downloadsComeOnlyFromTheFixedAddress() {
        assertTrue(PackIndex.BASE_URL.startsWith("https://${PackIndex.HOST}/"))
        assertEquals(PackIndex.BASE_URL + "faith.json", PackIndex.url("faith.json"))
        for (bad in listOf("../x.json", "a/b.json", "//evil.com/x.json", "x.json?y", "X.JSON", "")) assertNull(bad, PackIndex.url(bad))
    }

    @Test fun theHashAndLengthMustMatchTheList() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", PackIndex.sha256Hex("abc".toByteArray()))
        val bytes = "abc".toByteArray()
        val good = IndexEntry("p", 1, "P", "p.json", PackIndex.sha256Hex(bytes), 3, 1)
        assertTrue(PackIndex.matches(bytes, good))
        assertFalse(PackIndex.matches("abd".toByteArray(), good))
        assertFalse(PackIndex.matches(bytes, good.copy(bytes = 4)))
        assertFalse(PackIndex.matches(bytes, good.copy(sha256 = sha)))
        val pack = ReadingPack("p", 1, "P", emptyList())
        assertTrue(PackIndex.sameAsListed(pack, good))
        assertFalse(PackIndex.sameAsListed(pack.copy(name = "q"), good))
        assertFalse(PackIndex.sameAsListed(pack.copy(version = 2), good))
    }

    // ── Covers ──

    @Test fun theDrawnCoverIsStable() {
        assertEquals(Covers.hue("faith", "fa_imitation"), Covers.hue("faith", "fa_imitation"))
        for (id in listOf("a", "b", "zz_top")) {
            assertTrue(Covers.hue("faith", id) in 0..359)
            assertTrue(Covers.hue("never-heard-of", id) in 0..359)
            assertTrue(Covers.style(id) in 0..2)
        }
        assertTrue(Covers.hash("") >= 0)
    }

    @Test fun openLibraryIsAskedOnlyForTitleAndAuthor() {
        val url = Covers.searchUrl("Deep Work & Focus", "Cal Newport and Someone Else")
        assertTrue(url, url.startsWith("https://openlibrary.org/search.json?title=Deep+Work+%26+Focus&author=Cal+Newport&limit=1&fields=cover_i"))
        assertEquals("https://covers.openlibrary.org/b/id/12345-M.jpg", Covers.imageUrl(12345))
        assertNull(Covers.imageUrl(0))
        assertNull(Covers.imageUrl(-5))
        assertEquals(12345L, Covers.coverId("""{"numFound":1,"docs":[{"cover_i":12345}]}"""))
        for (reply in listOf("", "{}", """{"docs":[]}""", """{"docs":[{"cover_i":"1"}]}""", """{"docs":[{"cover_i":-1}]}""", "garbage", "[".repeat(10_000))) {
            assertNull(reply.take(20), Covers.coverId(reply))
        }
        assertTrue(Covers.hostAllowed("covers.openlibrary.org"))
        assertTrue(Covers.hostAllowed("ia800100.us.archive.org"))
        assertFalse(Covers.hostAllowed("openlibrary.org.evil.example"))
        assertFalse(Covers.hostAllowed("notarchive.org"))
        assertFalse(Covers.hostAllowed("example.com"))
    }

    @Test fun theCoverCacheDropsTheLeastRecentlyUsedFirst() {
        val files = listOf(
            Covers.Cached("old.jpg", 10, 1), Covers.Cached("mid.jpg", 10, 2), Covers.Cached("new.jpg", 10, 3),
            Covers.Cached("misses.txt", 5, 0), Covers.Cached("left.part", 5, 9), Covers.Cached("Bad Name.jpg", 1, 9),
        )
        val bySize = Covers.toEvict(files, maxBytes = 25, maxFiles = 100, keep = setOf("misses.txt"))
        assertEquals(setOf("old.jpg", "left.part", "Bad Name.jpg"), bySize.toSet())
        val byCount = Covers.toEvict(files, maxBytes = 1000, maxFiles = 1, keep = setOf("misses.txt"))
        assertEquals(setOf("old.jpg", "mid.jpg", "left.part", "Bad Name.jpg"), byCount.toSet())
        assertTrue(Covers.toEvict(files.take(3)).isEmpty())
        assertEquals("aa.jpg", Covers.fileName("aa"))
        assertNull(Covers.fileName("../aa"))
        assertNull(Covers.fileName("AA"))
    }

    @Test fun booksWithoutACoverAreNotAskedAboutAgainForThirtyDays() {
        val misses = mapOf("a" to 100L, "b" to 50L)
        assertTrue(Covers.isMiss(misses, "a", 100))
        assertTrue(Covers.isMiss(misses, "a", 100 + Covers.MISS_DAYS - 1))
        assertFalse(Covers.isMiss(misses, "a", 100 + Covers.MISS_DAYS))
        assertFalse(Covers.isMiss(misses, "c", 100))
        val text = Covers.encodeMisses(misses, 100)
        assertEquals(mapOf("a" to 100L), Covers.decodeMisses(text))
        assertEquals(mapOf("ok" to 1L), Covers.decodeMisses("ok 1\nbad id 2\n../x 3\nnum x\n"))
    }

    @Test fun picturesAreCheckedBeforeTheyAreDecoded() {
        assertTrue(Covers.plausible(300, 450))
        assertFalse(Covers.plausible(1, 1))
        assertFalse(Covers.plausible(50_000, 70_000))
        assertFalse(Covers.plausible(4000, 100))
        assertEquals(1, Covers.sampleSize(360, 540))
        assertEquals(2, Covers.sampleSize(800, 1200))
        assertEquals(8, Covers.sampleSize(4000, 6000))
        assertEquals(1, Covers.sampleSize(0, -1))
    }
}
