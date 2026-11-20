package com.adone.app.feature.knowledge.domain

import kotlin.math.max
import kotlin.math.roundToInt

/** Answer buttons of a review, with the SM-2 "quality of response" each one stands for. */
enum class Grade(val label: String, val quality: Int) {
    AGAIN("Again", 2),
    HARD("Hard", 3),
    GOOD("Good", 4),
    EASY("Easy", 5),
}

/** Scheduling state of one card. [dueDate] is an epoch day. */
data class CardSchedule(
    val ease: Double = Sm2.DEFAULT_EASE,
    val intervalDays: Int = 0,
    val reps: Int = 0,
    val dueDate: Long,
)

/** A card reduced to what ordering a review session needs. */
data class QueueCard(val id: String, val deck: String, val dueDate: Long, val lastTouched: Long)

data class DeckSummary(val name: String, val total: Int, val due: Int)

/**
 * SM-2 spaced repetition (unit tested).
 *
 * - Ease changes by `0.1 - (5 - q) * (0.08 + (5 - q) * 0.02)` and never drops below [MIN_EASE].
 * - A successful answer (Hard / Good / Easy) grows the interval: 1 day, then 6 days, then previous × ease.
 * - "Again" resets the repetition count and makes the card due again today, so it comes back
 *   later in the same session (or tomorrow, if the session is left).
 */
object Sm2 {
    const val MIN_EASE = 1.3
    const val DEFAULT_EASE = 2.5
    const val MAX_INTERVAL_DAYS = 36_500

    fun nextEase(ease: Double, grade: Grade): Double {
        val d = 5 - grade.quality
        return max(MIN_EASE, max(MIN_EASE, ease) + (0.1 - d * (0.08 + d * 0.02)))
    }

    fun review(card: CardSchedule, grade: Grade, today: Long): CardSchedule {
        val ease = nextEase(card.ease, grade)
        if (grade == Grade.AGAIN) return CardSchedule(ease = ease, intervalDays = 0, reps = 0, dueDate = today)
        val reps = card.reps.coerceAtLeast(0) + 1
        val interval = when (reps) {
            1 -> 1
            2 -> 6
            else -> {
                val previous = card.intervalDays.coerceAtLeast(1)
                // Always move forward by at least one day, even at the ease floor.
                max(previous + 1, (previous * ease).roundToInt())
            }
        }.coerceAtMost(MAX_INTERVAL_DAYS)
        return CardSchedule(ease = ease, intervalDays = interval, reps = reps, dueDate = today + interval)
    }

    fun isDue(dueDate: Long, today: Long): Boolean = dueDate <= today

    /**
     * Due cards of [deck] in the order they should be shown: least recently touched first, so a card
     * answered "Again" goes to the back of the queue instead of being repeated immediately.
     */
    fun reviewQueue(cards: List<QueueCard>, deck: String, today: Long): List<QueueCard> =
        cards.filter { it.deck == deck && isDue(it.dueDate, today) }
            .sortedWith(compareBy<QueueCard> { it.lastTouched }.thenBy { it.dueDate }.thenBy { it.id })

    /** Decks derived from the deck names on the cards, alphabetical, with total and due counts. */
    fun decks(cards: List<QueueCard>, today: Long): List<DeckSummary> =
        cards.groupBy { it.deck }
            .map { (name, list) -> DeckSummary(name, list.size, list.count { isDue(it.dueDate, today) }) }
            .sortedBy { it.name.lowercase() }

    fun formatInterval(days: Int): String = when {
        days <= 0 -> "today"
        days == 1 -> "1 day"
        days < 30 -> "$days days"
        days < 365 -> "${(days / 30.0).roundToInt()} mo"
        else -> "${Math.round(days / 36.5) / 10.0} y"
    }
}
