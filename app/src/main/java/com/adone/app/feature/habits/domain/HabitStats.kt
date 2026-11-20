package com.adone.app.feature.habits.domain

import java.time.LocalDate

/** Pure habit arithmetic (unit tested). Dates are epoch days; daysMask bit 0 = Monday … bit 6 = Sunday. */
object HabitStats {
    fun isScheduled(daysMask: Int, epochDay: Long): Boolean {
        val bit = LocalDate.ofEpochDay(epochDay).dayOfWeek.value - 1
        return (daysMask shr bit) and 1 == 1
    }

    private fun isDone(counts: Map<Long, Int>, day: Long, target: Int) = (counts[day] ?: 0) >= target.coerceAtLeast(1)

    /**
     * Consecutive scheduled days completed, counting back from [today].
     * Unscheduled days neither break nor extend a streak. Today not being done yet does not break it.
     */
    fun currentStreak(daysMask: Int, target: Int, counts: Map<Long, Int>, today: Long, createdDay: Long = today - 3650): Int {
        if (daysMask and 127 == 0) return 0
        var streak = 0
        var day = today
        val floor = minOf(createdDay, counts.keys.minOrNull() ?: today)
        while (day >= floor) {
            if (isScheduled(daysMask, day)) {
                if (isDone(counts, day, target)) streak++
                else if (day != today) break
            }
            day--
        }
        return streak
    }

    fun bestStreak(daysMask: Int, target: Int, counts: Map<Long, Int>, today: Long): Int {
        if (daysMask and 127 == 0 || counts.isEmpty()) return 0
        var best = 0
        var run = 0
        for (day in counts.keys.min()..today) {
            if (!isScheduled(daysMask, day)) continue
            if (isDone(counts, day, target)) { run++; if (run > best) best = run } else run = 0
        }
        return best
    }

    /** Share (0..1) of scheduled days completed in the [window] days ending today, not counting days before creation. */
    fun completionRate(daysMask: Int, target: Int, counts: Map<Long, Int>, today: Long, createdDay: Long, window: Int = 30): Float {
        var scheduled = 0
        var done = 0
        for (day in maxOf(today - window + 1, createdDay)..today) {
            if (!isScheduled(daysMask, day)) continue
            scheduled++
            if (isDone(counts, day, target)) done++
        }
        return if (scheduled == 0) 0f else done.toFloat() / scheduled
    }

    /** Next count after a tap: counts up to the target, then wraps to zero so a mistaken tap can be undone. */
    fun nextCount(current: Int, target: Int): Int = if (current >= target.coerceAtLeast(1)) 0 else current + 1
}
