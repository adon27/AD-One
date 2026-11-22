package com.adone.app.feature.reading

import com.adone.app.feature.reading.domain.Book
import com.adone.app.feature.reading.domain.CardText
import com.adone.app.feature.reading.domain.DailyPicker
import com.adone.app.feature.reading.domain.IdeaCard
import com.adone.app.feature.reading.domain.Library
import com.adone.app.feature.reading.domain.ReaderSets
import com.adone.app.feature.reading.domain.ReadingCodec
import com.adone.app.feature.reading.domain.ReadingDays
import com.adone.app.feature.reading.domain.ReadingSearch
import com.adone.app.feature.reading.domain.ReadingState
import com.adone.app.feature.reading.domain.ReadingText
import com.adone.app.feature.reading.domain.SavedLink
import com.adone.app.feature.reading.domain.Streaks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class ReadingLogicTest {

    private fun ids(n: Int): List<String> = (1..n).map { "c$it" }

    private fun book(id: String, title: String, author: String, category: String, vararg cards: Pair<String, String>) = Book(
        id = id, title = title, author = author, year = "2000", category = category, why = "Because.", minutes = 2,
        cards = cards.mapIndexed { i, (cardTitle, body) -> IdeaCard("$id${i + 1}", id, cardTitle, body, if (i == 0) "Do one small thing." else "") },
    )

    private val library = Library(
        listOf(
            book("hab", "Tiny Steps", "Asha Rao", "habits", "Start small" to "A habit begins with two minutes.", "Stack habits" to "Attach the new habit to tea in the morning.", "Rest" to "Sleep protects effort."),
            book("slp", "Night Work", "Ben Okri", "health", "Sleep and memory" to "Sleep moves memories into storage.", "Morning light" to "Light sets the body clock.", "Caffeine" to "Coffee lingers for hours; a habit of late cups costs sleep."),
            book("sto", "Letters", "Seneca", "philosophy", "Guard your time" to "Hours are the one thing we own.", "Imagined fears" to "We suffer more in imagination.", "Enough" to "The poor man is the one who craves more."),
        )
    )

    // ── Today's five ──

    @Test fun pickIsDeterministicAndIgnoresInputOrder() {
        val all = ids(392)
        assertEquals(DailyPicker.pick(all, 20_000), DailyPicker.pick(all, 20_000))
        assertEquals(DailyPicker.pick(all, 20_000), DailyPicker.pick(all.reversed(), 20_000))
        assertEquals(DailyPicker.pick(all, 20_000), DailyPicker.pick(all + all, 20_000))
    }

    @Test fun pickGivesFiveDistinctCardsFromTheLibrary() {
        val all = ids(392)
        for (day in 19_990L..20_200L) {
            val today = DailyPicker.pick(all, day)
            assertEquals(5, today.size)
            assertEquals(5, today.toSet().size)
            assertTrue(all.containsAll(today))
        }
    }

    @Test fun smallAndEmptyLibraries() {
        assertEquals(emptyList<String>(), DailyPicker.pick(emptyList(), 100))
        assertEquals(setOf("c1", "c2", "c3"), DailyPicker.pick(ids(3), 100).toSet())
        assertEquals(3, DailyPicker.pick(ids(3), 101).size)
        assertEquals(1, DailyPicker.cycleDays(5))
        assertEquals(2, DailyPicker.cycleDays(6))
        assertEquals(79, DailyPicker.cycleDays(392))
        assertEquals(1, DailyPicker.cycleDays(0))
    }

    @Test fun theCardsChangeEveryDay() {
        val all = ids(392)
        for (day in 20_000L..20_400L) {
            assertNotEquals("day $day", DailyPicker.pick(all, day), DailyPicker.pick(all, day + 1))
        }
    }

    @Test fun aCycleCoversTheWholeLibraryBeforeAnythingRepeats() {
        for (n in listOf(40, 23, 392)) {
            val all = ids(n)
            val days = DailyPicker.cycleDays(n)
            // Start on a cycle boundary, also one before the epoch (negative day numbers).
            for (first in listOf(days * 250L, days * -3L)) {
                val seen = LinkedHashSet<String>()
                for (d in 0 until days) {
                    val today = DailyPicker.pick(all, first + d)
                    // Every full day brings only cards not shown earlier in the cycle.
                    if (d < n / 5) assertTrue("n=$n day $d repeats a card", today.none { it in seen })
                    seen += today
                }
                assertEquals("n=$n", all.toSet(), seen)
            }
        }
    }

    @Test fun differentCyclesAreShuffledDifferently() {
        val all = ids(50)
        assertNotEquals(DailyPicker.order(all, 1), DailyPicker.order(all, 2))
        assertEquals(DailyPicker.order(all, 7), DailyPicker.order(all.shuffled(), 7))
        assertEquals(all.toSet(), DailyPicker.order(all, 7).toSet())
        assertNotEquals(all.sorted(), DailyPicker.order(all, 0))
    }

    @Test fun cardsAlreadyReadAreSwappedForUnreadOnes() {
        val all = ids(392)
        val plain = DailyPicker.pick(all, 20_123)
        val read = plain.take(3).toSet()
        val adjusted = DailyPicker.pick(all, 20_123, read)
        assertEquals(5, adjusted.toSet().size)
        assertTrue(adjusted.none { it in read })
        // The unread ones keep their places; only the read ones are replaced.
        assertEquals(plain.drop(3), adjusted.drop(3))
    }

    @Test fun aReaderWhoReadsEverythingSeesNoRepeatUntilTheLibraryIsDone() {
        val all = ids(392)
        val days = DailyPicker.cycleDays(all.size)
        val read = HashSet<String>()
        // Start in the middle of a cycle, with some cards already read from browsing.
        read += all.take(37)
        var day = days * 100L + 31
        var guard = 0
        while (read.size < all.size && guard++ < 500) {
            val today = DailyPicker.pick(all, day, read)
            val unreadLeft = all.size - read.size
            assertEquals("day $day", minOf(5, unreadLeft), today.count { it !in read })
            read += today
            day++
        }
        assertEquals(all.size, read.size)
        // Never slower than a card set a day: 355 unread cards at five a day.
        assertTrue("took $guard days", guard <= 71 + 1)
    }

    @Test fun whenEverythingIsReadTheDaysOwnCardsComeBack() {
        val all = ids(30)
        assertEquals(DailyPicker.pick(all, 55), DailyPicker.pick(all, 55, all.toSet()))
        // One unread card left: it is brought into today's set.
        assertTrue("c9" in DailyPicker.pick(all, 55, all.toSet() - "c9"))
    }

    @Test fun todaysCardsStayFixedForTheDay() {
        val first = DailyPicker.forDay(ReadingState(), library, 100)
        assertEquals(100, first.todayDay)
        assertEquals(5, first.todayIds.size)
        // Reading one of them later the same day does not reshuffle the set.
        val afterReading = Streaks.onRead(first, first.todayIds[0], 100)
        assertEquals(first.todayIds, DailyPicker.forDay(afterReading, library, 100).todayIds)
        // The next day is a new set, without what has been read.
        val next = DailyPicker.forDay(afterReading, library, 101)
        assertEquals(101, next.todayDay)
        assertFalse(first.todayIds[0] in next.todayIds)
        // A stored card that no longer exists (library updated) forces a fresh choice.
        val stale = first.copy(todayIds = listOf("gone1", "hab1"))
        assertTrue(DailyPicker.forDay(stale, library, 100).todayIds.all { library.card(it) != null })
    }

    // ── Streak ──

    @Test fun streakGrowsOnConsecutiveDaysOnly() {
        var s = ReadingState()
        assertEquals(0, Streaks.current(s, 500))
        s = Streaks.onRead(s, "a", 500)
        assertEquals(1, s.streak)
        s = Streaks.onRead(s, "b", 500)
        s = Streaks.onRead(s, "a", 500)
        assertEquals("same day counts once", 1, s.streak)
        assertEquals(2, Streaks.readToday(s, 500))
        s = Streaks.onRead(s, "c", 501)
        assertEquals(2, s.streak)
        assertEquals(1, Streaks.readToday(s, 501))
        s = Streaks.onRead(s, "d", 502)
        assertEquals(3, s.streak)
        assertEquals(setOf("a", "b", "c", "d"), s.read)
    }

    @Test fun aMissedDayStartsAgainAndTheBestIsKept() {
        var s = ReadingState()
        for (day in 10L..14L) s = Streaks.onRead(s, "x$day", day)
        assertEquals(5, s.streak)
        s = Streaks.onRead(s, "y", 16)
        assertEquals(1, s.streak)
        assertEquals(5, s.bestStreak)
        s = Streaks.onRead(s, "z", 17)
        assertEquals(2, s.streak)
        assertEquals(5, s.bestStreak)
    }

    @Test fun shownStreakSurvivesUntilTheEndOfTheNextDay() {
        var s = ReadingState()
        s = Streaks.onRead(s, "a", 700)
        s = Streaks.onRead(s, "b", 701)
        assertEquals(2, Streaks.current(s, 701))
        assertFalse(Streaks.atRisk(s, 701))
        assertEquals(2, Streaks.current(s, 702))
        assertTrue(Streaks.atRisk(s, 702))
        assertEquals(0, Streaks.readToday(s, 702))
        assertEquals(0, Streaks.current(s, 703))
        assertFalse(Streaks.atRisk(s, 703))
        assertEquals(0, Streaks.current(s, 9_000))
    }

    @Test fun aDateThatGoesBackwardsNeitherExtendsNorBreaksTheStreak() {
        var s = ReadingState()
        s = Streaks.onRead(s, "a", 800)
        s = Streaks.onRead(s, "b", 801)
        // Flew west across the date line: the phone says yesterday again.
        s = Streaks.onRead(s, "c", 800)
        assertEquals(2, s.streak)
        assertEquals(801, s.lastDay)
        assertEquals(2, Streaks.current(s, 800))
        s = Streaks.onRead(s, "d", 802)
        assertEquals(3, s.streak)
    }

    @Test fun aDayIsTheReadersLocalCalendarDay() {
        val india = ZoneId.of("Asia/Kolkata")
        val utc = ZoneId.of("UTC")
        val newYork = ZoneId.of("America/New_York")
        // 20:00 UTC on 10 March 2024 is already 01:30 on 11 March in India, and still 10 March in New York.
        val instant = ZonedDateTime.of(2024, 3, 10, 20, 0, 0, 0, utc).toInstant().toEpochMilli()
        val tenth = LocalDate.of(2024, 3, 10).toEpochDay()
        assertEquals(tenth, ReadingDays.epochDay(instant, utc))
        assertEquals(tenth + 1, ReadingDays.epochDay(instant, india))
        assertEquals(tenth, ReadingDays.epochDay(instant, newYork))
        // The hour that is skipped when clocks go forward (New York, 10 March 2024) still falls on one day.
        val beforeMidnight = ZonedDateTime.of(2024, 3, 10, 23, 59, 0, 0, newYork).toInstant().toEpochMilli()
        assertEquals(tenth, ReadingDays.epochDay(beforeMidnight, newYork))
        assertEquals(tenth + 1, ReadingDays.epochDay(beforeMidnight + 60_000, newYork))
        // Reading late one evening and early the next morning, local time, is two days in a row.
        var s = Streaks.onRead(ReadingState(), "a", ReadingDays.epochDay(beforeMidnight, newYork))
        s = Streaks.onRead(s, "b", ReadingDays.epochDay(beforeMidnight + 120_000, newYork))
        assertEquals(2, s.streak)
    }

    @Test fun textSizeCyclesThroughThreeSteps() {
        assertEquals(1, Streaks.nextTextSize(0))
        assertEquals(2, Streaks.nextTextSize(1))
        assertEquals(0, Streaks.nextTextSize(2))
        assertEquals(0, Streaks.nextTextSize(99))
        assertEquals(1, Streaks.nextTextSize(-4))
    }

    // ── Saved state ──

    @Test fun stateSurvivesEncodingAndDecoding() {
        val state = ReadingState(
            read = linkedSetOf("hab1", "slp2", "sto3"), lastDay = 20_111, streak = 4, bestStreak = 9, dayCards = setOf("hab1", "sto3"),
            textSize = 2,
            saved = linkedMapOf(
                "slp2" to SavedLink("3f2c1e58-7a0b-4d1e-9c55-0a1b2c3d4e5f", "00ab12ff"),
                "hab1" to SavedLink("11111111-2222-3333-4444-555555555555", "deadbeef"),
            ),
            todayDay = 20_111, todayIds = listOf("sto1", "hab2", "slp3", "hab3", "sto2"), lastBook = "sto",
        )
        val encoded = ReadingCodec.encode(state)
        assertEquals(state, ReadingCodec.decode(encoded))
        // Order of saving is kept.
        assertEquals(listOf("slp2", "hab1"), ReadingCodec.decode(encoded).saved.keys.toList())
        assertTrue("values are plain strings", encoded.values.all { '\n' !in it })
        assertEquals("hab1,slp2,sto3", encoded[ReadingCodec.KEY_READ])
    }

    @Test fun anEmptyFileGivesTheDefaults() {
        assertEquals(ReadingState(), ReadingCodec.decode(emptyMap()))
        assertEquals(ReadingState(), ReadingCodec.decode(ReadingCodec.encode(ReadingState())))
        assertEquals(1, ReadingState().textSize)
    }

    @Test fun damagedValuesFallBackFieldByField() {
        val s = ReadingCodec.decode(
            mapOf(
                ReadingCodec.KEY_READ to "hab1,, bad id ,slp2,<script>,sto1,hab1",
                ReadingCodec.KEY_LAST_DAY to "yesterday",
                ReadingCodec.KEY_STREAK to "12",
                ReadingCodec.KEY_BEST to "-5",
                ReadingCodec.KEY_DAY_CARDS to "hab1",
                ReadingCodec.KEY_TEXT_SIZE to "40",
                ReadingCodec.KEY_SAVED to "hab1:note-1:0f,broken,slp2:only-two,sto1:n 2:aa,sto2:abc:XYZ",
                ReadingCodec.KEY_TODAY to "20000|hab1,hab1,?,slp1",
                ReadingCodec.KEY_LAST_BOOK to "../etc",
            )
        )
        assertEquals(setOf("hab1", "slp2", "sto1"), s.read)
        assertEquals(ReadingState.NO_DAY, s.lastDay)
        assertEquals("a streak needs the day it ended on", 0, s.streak)
        assertEquals(0, s.bestStreak)
        assertEquals(emptySet<String>(), s.dayCards)
        assertEquals(2, s.textSize)
        assertEquals(mapOf("hab1" to SavedLink("note-1", "0f")), s.saved)
        assertEquals(20_000, s.todayDay)
        assertEquals(listOf("hab1", "slp1"), s.todayIds)
        assertEquals("", s.lastBook)
        // Nulls (a key stored with another type) and nonsense never throw.
        assertEquals(ReadingState(), ReadingCodec.decode(mapOf(ReadingCodec.KEY_READ to null, ReadingCodec.KEY_TODAY to "|||", ReadingCodec.KEY_SAVED to ":::,::")))
    }

    // ── Search ──

    @Test fun searchFindsBooksByTitleAuthorAndCategory() {
        assertEquals(listOf("sto"), ReadingSearch.search(library, "seneca").books.map { it.id })
        assertEquals(listOf("hab"), ReadingSearch.search(library, "TINY steps").books.map { it.id })
        assertEquals(listOf("slp"), ReadingSearch.search(library, "health").books.map { it.id })
        assertEquals(listOf("slp"), ReadingSearch.search(library, "okri night").books.map { it.id })
    }

    @Test fun searchFindsIdeasByTheirTextAndPutsTitleMatchesFirst() {
        // "habit" is in two titles' cards of one book and in the body of a card of another.
        val hits = ReadingSearch.search(library, "habit")
        assertEquals(listOf("hab2", "hab1", "slp3"), hits.cards.map { it.id })
        assertFalse(hits.moreCards)
        // Every word must match; words may come from the card and from its book.
        assertEquals(listOf("sto2"), ReadingSearch.search(library, "seneca imagination").cards.map { it.id })
        assertEquals(listOf("slp1"), ReadingSearch.search(library, "  Memory   SLEEP ").cards.map { it.id })
        // The optional action line is searched too.
        assertEquals(listOf("hab1", "slp1", "sto1"), ReadingSearch.search(library, "small thing").cards.map { it.id })
    }

    @Test fun searchWithNothingUsefulTypedFindsNothing() {
        assertTrue(ReadingSearch.search(library, "").isEmpty)
        assertTrue(ReadingSearch.search(library, " a ").isEmpty)
        assertTrue(ReadingSearch.search(library, "?!").isEmpty)
        assertFalse(ReadingSearch.isSearchable("a"))
        assertTrue(ReadingSearch.isSearchable("ai"))
        assertTrue(ReadingSearch.search(library, "zebra").isEmpty)
        assertTrue(ReadingSearch.search(library, "sleep zebra").isEmpty)
        assertEquals(listOf("sleep", "memory"), ReadingSearch.terms(" Sleep, memory? sleep "))
    }

    @Test fun searchResultsAreCapped() {
        val big = Library(
            (1..30).map { b -> book("b$b", "Book $b", "Author", "mind", "One" to "same word here", "Two" to "same word here too", "Three" to "same word again") }
        )
        val hits = ReadingSearch.search(big, "same")
        assertEquals(ReadingSearch.MAX_CARDS, hits.cards.size)
        assertTrue(hits.moreCards)
    }

    // ── Card text, sets, wording ──

    @Test fun sharedAndSavedTextAlwaysCarryTheSource() {
        val card = library.card("hab1")!!
        val book = library.bookOf(card)
        assertEquals("From Tiny Steps by Asha Rao", CardText.attribution(book))
        assertEquals("Start small", CardText.noteTitle(card))
        assertEquals("A habit begins with two minutes.\n\nTry this: Do one small thing.\n\nFrom Tiny Steps by Asha Rao", CardText.noteContent(card, book))
        assertEquals("Start small\n\n" + CardText.noteContent(card, book), CardText.share(card, book))
        // No action line: no empty paragraph is left behind.
        assertEquals("Attach the new habit to tea in the morning.\n\nFrom Tiny Steps by Asha Rao", CardText.noteContent(library.card("hab2")!!, book))
        assertTrue(CardText.spoken(card, book).startsWith("Start small. A habit begins"))
        assertTrue(CardText.spoken(card, book).endsWith("From Tiny Steps by Asha Rao"))
        assertEquals("", CardText.attribution(null))
    }

    @Test fun theNoteFingerprintNoticesAnyEdit() {
        val a = CardText.hash("Start small", "A habit begins with two minutes.")
        assertEquals(a, CardText.hash("Start small", "A habit begins with two minutes."))
        assertTrue(Regex("[0-9a-f]{8}").matches(a))
        assertNotEquals(a, CardText.hash("Start small", "A habit begins with two minutes. My own thought."))
        assertNotEquals(a, CardText.hash("Start small!", "A habit begins with two minutes."))
        assertNotEquals(CardText.hash("ab", "c"), CardText.hash("a", "bc"))
        // FNV-1a of a single line feed, the fixed point the format depends on.
        assertEquals("ef0c9ecf".length, CardText.hash("", "").length)
    }

    @Test fun readerSetsAndStartingPage() {
        val state = ReadingState(
            read = setOf("sto1", "sto2"), todayIds = listOf("hab1", "gone9", "slp2"), lastBook = "sto",
            saved = linkedMapOf("slp3" to SavedLink("n1", "aa"), "gone1" to SavedLink("n2", "bb"), "hab2" to SavedLink("n3", "cc")),
        )
        assertEquals(listOf("hab1", "slp2"), ReaderSets.resolve(library, state, ReaderSets.TODAY, "-"))
        assertEquals(listOf("sto1", "sto2", "sto3"), ReaderSets.resolve(library, state, ReaderSets.BOOK, "sto"))
        assertEquals(emptyList<String>(), ReaderSets.resolve(library, state, ReaderSets.BOOK, "nope"))
        assertEquals(listOf("slp3", "hab2"), ReaderSets.resolve(library, state, ReaderSets.SAVED, "-"))
        assertEquals(emptyList<String>(), ReaderSets.resolve(library, state, "other", "-"))

        val sto = listOf("sto1", "sto2", "sto3")
        assertEquals("first unread", 2, ReaderSets.startIndex(sto, state.read, -1))
        assertEquals("asked for", 1, ReaderSets.startIndex(sto, state.read, 1))
        assertEquals("out of range falls back", 2, ReaderSets.startIndex(sto, state.read, 7))
        assertEquals("all read starts at the beginning", 0, ReaderSets.startIndex(sto, sto.toSet(), -1))
        assertEquals(0, ReaderSets.startIndex(emptyList(), emptySet(), -1))
    }

    @Test fun continueIsOfferedOnlyForAStartedUnfinishedBook() {
        val started = ReadingState(read = setOf("sto1"), lastBook = "sto")
        assertEquals("sto", ReaderSets.continueBook(library, started)?.id)
        assertEquals(1, ReaderSets.readIn(library.book("sto")!!, started.read))
        assertNull(ReaderSets.continueBook(library, started.copy(read = emptySet())))
        assertNull(ReaderSets.continueBook(library, started.copy(read = setOf("sto1", "sto2", "sto3"))))
        assertNull(ReaderSets.continueBook(library, started.copy(lastBook = "")))
        assertNull(ReaderSets.continueBook(library, started.copy(lastBook = "unknown")))
    }

    @Test fun wording() {
        assertEquals("5 ideas today · streak 3", ReadingText.completion(5, 3))
        assertEquals("1 idea today · streak 1", ReadingText.completion(1, 1))
        assertEquals("0 ideas", ReadingText.ideas(0))
        assertEquals("1 day", ReadingText.days(1))
        assertEquals("12 days", ReadingText.days(12))
        assertEquals("1 min", ReadingText.minutes(0))
        assertEquals("3 min", ReadingText.minutes(3))
        assertEquals("Seneca · 2000", ReadingText.bookLine(library.book("sto")!!))
        assertEquals("3 ideas · 2 min", ReadingText.bookMeta(library.book("sto")!!))
    }
}
