package com.adone.app.feature.dashboard

import com.adone.app.core.live.LiveActivity

/** Pure text and arithmetic behind the dashboard header and the "Running now" cards (unit tested). */
object DashboardText {
    /** Tools offered as one-tap shortcuts at the top of the dashboard, in order. */
    val quickTools = listOf("upi", "receipts", "scanner", "authenticator", "recorder", "weather")

    fun greeting(minuteOfDay: Int): String = when (minuteOfDay) {
        in 300..719 -> "Good morning"
        in 720..1019 -> "Good afternoon"
        in 1020..1319 -> "Good evening"
        else -> "Good night"
    }

    /** One line that says what today looks like, most pressing thing first. */
    fun headline(tasksDue: Int, overdue: Int, events: Int, habitsLeft: Int, running: Int): String {
        val parts = buildList {
            if (running > 0) add(if (running == 1) "1 thing running" else "$running things running")
            if (overdue > 0) add("$overdue overdue")
            val dueToday = (tasksDue - overdue).coerceAtLeast(0)
            if (dueToday > 0) add("$dueToday task${s(dueToday)} due")
            if (events > 0) add("$events event${s(events)}")
            if (habitsLeft > 0) add("$habitsLeft habit${s(habitsLeft)} to go")
        }
        return if (parts.isEmpty()) "Nothing is waiting on you right now" else parts.joinToString(" · ")
    }

    private fun s(n: Int) = if (n == 1) "" else "s"

    fun clock(ms: Long): String {
        val total = (ms.coerceAtLeast(0) / 1000)
        val h = total / 3600; val m = (total % 3600) / 60; val sec = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    /** Countdown when the activity has an end, otherwise elapsed time (frozen while paused). */
    fun runningTime(item: LiveActivity, now: Long): String = when {
        item.endsAt != null -> clock(item.endsAt - now)
        item.paused && item.elapsedMs != null -> clock(item.elapsedMs) + " paused"
        item.elapsedMs != null && item.startedAt == null -> clock(item.elapsedMs)
        item.startedAt != null -> clock(now - item.startedAt)
        else -> ""
    }

    /** Fraction complete (0..1) for activities with both a start and an end; null otherwise. */
    fun runningProgress(item: LiveActivity, now: Long): Float? {
        val start = item.startedAt ?: return null
        val end = item.endsAt ?: return null
        if (end <= start) return null
        return ((now - start).toFloat() / (end - start)).coerceIn(0f, 1f)
    }
}
