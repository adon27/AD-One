package com.adone.app.feature.knowledge

import com.adone.app.feature.knowledge.domain.CardSchedule
import com.adone.app.feature.knowledge.domain.DeckSummary
import com.adone.app.feature.knowledge.domain.Grade
import com.adone.app.feature.knowledge.domain.QueueCard
import com.adone.app.feature.knowledge.domain.Sm2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Sm2Test {
    private val today = 20_000L
    private fun fresh() = CardSchedule(dueDate = today)

    // ── Ease ──

    @Test fun easeChangePerGrade() {
        assertEquals(2.18, Sm2.nextEase(2.5, Grade.AGAIN), 1e-9)
        assertEquals(2.36, Sm2.nextEase(2.5, Grade.HARD), 1e-9)
        assertEquals(2.5, Sm2.nextEase(2.5, Grade.GOOD), 1e-9)
        assertEquals(2.6, Sm2.nextEase(2.5, Grade.EASY), 1e-9)
    }

    @Test fun easeNeverDropsBelowFloor() {
        assertEquals(Sm2.MIN_EASE, Sm2.nextEase(1.3, Grade.AGAIN), 1e-9)
        assertEquals(Sm2.MIN_EASE, Sm2.nextEase(1.35, Grade.HARD), 1e-9)
        assertEquals(Sm2.MIN_EASE, Sm2.nextEase(1.3, Grade.GOOD), 1e-9)
        var card = fresh()
        repeat(40) { card = Sm2.review(card, if (it % 2 == 0) Grade.AGAIN else Grade.HARD, today + it) }
        assertEquals(Sm2.MIN_EASE, card.ease, 1e-9)
    }

    @Test fun corruptEaseBelowFloorIsRepaired() {
        assertEquals(Sm2.MIN_EASE, Sm2.nextEase(0.2, Grade.GOOD), 1e-9)
        assertEquals(1.4, Sm2.nextEase(-3.0, Grade.EASY), 1e-9)
    }

    @Test fun easyRaisesEaseWithoutCeiling() {
        var ease = 2.5
        repeat(5) { ease = Sm2.nextEase(ease, Grade.EASY) }
        assertEquals(3.0, ease, 1e-9)
    }

    // ── First reviews ──

    @Test fun goodOnNewCard() {
        val next = Sm2.review(fresh(), Grade.GOOD, today)
        assertEquals(CardSchedule(ease = 2.5, intervalDays = 1, reps = 1, dueDate = today + 1), next)
    }

    @Test fun hardOnNewCard() {
        val next = Sm2.review(fresh(), Grade.HARD, today)
        assertEquals(1, next.intervalDays)
        assertEquals(1, next.reps)
        assertEquals(2.36, next.ease, 1e-9)
        assertEquals(today + 1, next.dueDate)
    }

    @Test fun easyOnNewCard() {
        val next = Sm2.review(fresh(), Grade.EASY, today)
        assertEquals(1, next.intervalDays)
        assertEquals(1, next.reps)
        assertEquals(2.6, next.ease, 1e-9)
    }

    @Test fun againOnNewCardIsDueAgainToday() {
        val next = Sm2.review(fresh(), Grade.AGAIN, today)
        assertEquals(0, next.reps)
        assertEquals(0, next.intervalDays)
        assertEquals(today, next.dueDate)
        assertTrue(Sm2.isDue(next.dueDate, today))
        assertTrue(Sm2.isDue(next.dueDate, today + 1))
        assertEquals(2.18, next.ease, 1e-9)
    }

    // ── Interval growth ──

    @Test fun intervalsGrowOneSixThenByEase() {
        var card = fresh()
        var day = today
        val intervals = mutableListOf<Int>()
        repeat(5) {
            card = Sm2.review(card, Grade.GOOD, day)
            intervals += card.intervalDays
            assertEquals(day + card.intervalDays, card.dueDate)
            day = card.dueDate
        }
        // 1, 6, 6×2.5 = 15, 15×2.5 = 37.5 → 38, 38×2.5 = 95
        assertEquals(listOf(1, 6, 15, 38, 95), intervals)
        assertEquals(5, card.reps)
        assertEquals(2.5, card.ease, 1e-9)
    }

    @Test fun easyGrowsFasterThanGoodWhichGrowsFasterThanHard() {
        val mature = CardSchedule(ease = 2.5, intervalDays = 10, reps = 3, dueDate = today)
        val hard = Sm2.review(mature, Grade.HARD, today)
        val good = Sm2.review(mature, Grade.GOOD, today)
        val easy = Sm2.review(mature, Grade.EASY, today)
        assertEquals(24, hard.intervalDays)   // 10 × 2.36 = 23.6
        assertEquals(25, good.intervalDays)   // 10 × 2.5
        assertEquals(26, easy.intervalDays)   // 10 × 2.6
        assertTrue(hard.intervalDays < good.intervalDays && good.intervalDays < easy.intervalDays)
        assertEquals(4, good.reps)
    }

    @Test fun intervalAlwaysMovesForwardAtTheEaseFloor() {
        val stuck = CardSchedule(ease = 1.3, intervalDays = 1, reps = 5, dueDate = today)
        val next = Sm2.review(stuck, Grade.HARD, today)
        assertEquals(2, next.intervalDays)     // round(1 × 1.3) = 1 would never grow
        assertEquals(Sm2.MIN_EASE, next.ease, 1e-9)
    }

    @Test fun intervalIsCapped() {
        val huge = CardSchedule(ease = 3.0, intervalDays = 30_000, reps = 20, dueDate = today)
        assertEquals(Sm2.MAX_INTERVAL_DAYS, Sm2.review(huge, Grade.EASY, today).intervalDays)
    }

    @Test fun corruptZeroIntervalOnMatureCardStillSchedulesAhead() {
        val odd = CardSchedule(ease = 2.5, intervalDays = 0, reps = 4, dueDate = today)
        val next = Sm2.review(odd, Grade.GOOD, today)
        assertTrue(next.intervalDays >= 2)
        assertTrue(next.dueDate > today)
    }

    // ── Reset ──

    @Test fun againResetsAMatureCard() {
        val mature = CardSchedule(ease = 2.5, intervalDays = 38, reps = 4, dueDate = today)
        val lapsed = Sm2.review(mature, Grade.AGAIN, today)
        assertEquals(0, lapsed.reps)
        assertEquals(0, lapsed.intervalDays)
        assertEquals(today, lapsed.dueDate)
        assertEquals(2.18, lapsed.ease, 1e-9)

        // Relearning starts from the beginning: 1 day, then 6 days.
        val first = Sm2.review(lapsed, Grade.GOOD, today)
        assertEquals(1, first.intervalDays)
        val second = Sm2.review(first, Grade.GOOD, first.dueDate)
        assertEquals(6, second.intervalDays)
        assertEquals(2, second.reps)
    }

    @Test fun reviewDoesNotMutateItsInput() {
        val card = fresh()
        Sm2.review(card, Grade.EASY, today)
        assertEquals(CardSchedule(dueDate = today), card)
    }

    // ── Due, queue and decks ──

    @Test fun dueMeansTodayOrEarlier() {
        assertTrue(Sm2.isDue(today, today))
        assertTrue(Sm2.isDue(today - 30, today))
        assertFalse(Sm2.isDue(today + 1, today))
    }

    @Test fun reviewQueueHoldsDueCardsOfTheDeckLeastRecentlyTouchedFirst() {
        val cards = listOf(
            QueueCard("a", "es", today, lastTouched = 300),
            QueueCard("b", "es", today - 2, lastTouched = 100),
            QueueCard("c", "es", today + 1, lastTouched = 50),     // not due
            QueueCard("d", "fr", today, lastTouched = 10),          // other deck
            QueueCard("e", "es", today, lastTouched = 200),
        )
        assertEquals(listOf("b", "e", "a"), Sm2.reviewQueue(cards, "es", today).map { it.id })
        assertEquals(emptyList<QueueCard>(), Sm2.reviewQueue(cards, "de", today))
        assertEquals(emptyList<QueueCard>(), Sm2.reviewQueue(emptyList(), "es", today))
    }

    @Test fun cardAnsweredAgainGoesToTheBackOfTheQueue() {
        val before = listOf(QueueCard("a", "es", today, 100), QueueCard("b", "es", today, 200))
        assertEquals("a", Sm2.reviewQueue(before, "es", today).first().id)
        // "a" was answered Again: still due today, but touched just now.
        val after = listOf(QueueCard("a", "es", today, 900), QueueCard("b", "es", today, 200))
        assertEquals(listOf("b", "a"), Sm2.reviewQueue(after, "es", today).map { it.id })
    }

    @Test fun sessionEndsWhenEveryCardIsAnsweredCorrectly() {
        var schedules = mapOf("a" to fresh(), "b" to fresh())
        var clock = 0L
        var touched = mapOf("a" to 0L, "b" to 0L)
        var shown = 0
        while (true) {
            val queue = Sm2.reviewQueue(schedules.map { QueueCard(it.key, "es", it.value.dueDate, touched.getValue(it.key)) }, "es", today)
            val card = queue.firstOrNull() ?: break
            shown++
            // First showing of "a" is failed, everything else is known.
            val grade = if (card.id == "a" && shown == 1) Grade.AGAIN else Grade.GOOD
            schedules = schedules + (card.id to Sm2.review(schedules.getValue(card.id), grade, today))
            touched = touched + (card.id to ++clock)
            assertTrue("session must terminate", shown < 10)
        }
        assertEquals(3, shown)
        assertTrue(schedules.values.all { it.dueDate == today + 1 })
    }

    @Test fun decksAreDerivedFromDeckNames() {
        val cards = listOf(
            QueueCard("1", "Spanish", today, 0), QueueCard("2", "Spanish", today + 3, 0), QueueCard("3", "Spanish", today - 1, 0),
            QueueCard("4", "anatomy", today + 9, 0),
        )
        assertEquals(listOf(DeckSummary("anatomy", 1, 0), DeckSummary("Spanish", 3, 2)), Sm2.decks(cards, today))
        assertEquals(emptyList<DeckSummary>(), Sm2.decks(emptyList(), today))
    }

    @Test fun intervalFormatting() {
        assertEquals("today", Sm2.formatInterval(0))
        assertEquals("1 day", Sm2.formatInterval(1))
        assertEquals("6 days", Sm2.formatInterval(6))
        assertEquals("3 mo", Sm2.formatInterval(95))
        assertEquals("2.0 y", Sm2.formatInterval(730))
    }
}
