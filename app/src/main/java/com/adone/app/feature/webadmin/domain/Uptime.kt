package com.adone.app.feature.webadmin.domain

/** Uptime figures, incident detection and expiry thresholds. Pure rules, shared by the screen and the worker. */
object Uptime {
    const val HOUR = 3_600_000L
    const val DAY = 24 * HOUR

    /** A site is reported down only after this many failed checks in a row, so one lost packet is not an incident. */
    const val FAILURES_BEFORE_DOWN = 2
    const val SLOW_BEFORE_ALERT = 2

    /**
     * Share of successful checks in the last [windowMs], 0..100. Null when no check falls in the window.
     * It is a share of checks, not of time: with a 1-hour interval one failed check is 1/24 of a day.
     */
    fun percent(history: List<CheckRecord>, now: Long, windowMs: Long): Double? {
        var total = 0; var ok = 0
        for (r in history) if (r.at > now - windowMs && r.at <= now) { total++; if (r.ok) ok++ }
        return if (total == 0) null else ok * 100.0 / total
    }

    fun formatPercent(p: Double?): String = when {
        p == null -> "—"
        p >= 100.0 -> "100%"
        p >= 99.995 -> "99.99%" // never rounds a real failure up to 100
        else -> String.format(java.util.Locale.US, "%.2f%%", p)
    }

    /** Response times of the last [count] successful checks, oldest first (for the sparkline). */
    fun recentMs(history: List<CheckRecord>, count: Int = 40): List<Long> = history.filter { it.ok }.takeLast(count).map { it.ms }

    fun averageMs(history: List<CheckRecord>, now: Long, windowMs: Long): Long? {
        val v = history.filter { it.ok && it.at > now - windowMs }.map { it.ms }
        return if (v.isEmpty()) null else v.sum() / v.size
    }

    fun status(site: Site, data: SiteData): SiteStatus {
        val last = data.history.lastOrNull() ?: return SiteStatus.UNKNOWN
        return when {
            data.state.down || !last.ok -> SiteStatus.DOWN
            site.watch.responseTime && last.ms > site.slowMs -> SiteStatus.SLOW
            else -> SiteStatus.UP
        }
    }

    /** True when the site's interval has passed. One minute of slack keeps a 15-minute site on every 15-minute run. */
    fun isDue(site: Site, state: SiteState, now: Long): Boolean =
        state.lastCheckAt <= 0 || now < state.lastCheckAt || now - state.lastCheckAt >= site.intervalMin * 60_000L - 60_000L

    /** Whether the answer counts as "up" under the site's own rules, and if not, why. Empty string = fine. */
    fun judge(site: Site, status: Int, body: String?, transportError: String?): String {
        if (transportError != null) return transportError
        if (site.expectedStatus == 0) { if (status !in 200..399) return "HTTP $status" }
        else if (status != site.expectedStatus) return "HTTP $status (expected ${site.expectedStatus})"
        val k = site.keyword.trim()
        if (k.isNotEmpty() && (body == null || !body.contains(k, ignoreCase = true))) return "Keyword \"${k.take(40)}\" not found"
        return ""
    }

    enum class Event { NONE, WENT_DOWN, RECOVERED }

    class Step(val state: SiteState, val incidents: List<Incident>, val event: Event)

    /**
     * Feeds one check result into the site's state. Flap damping: the first failure only starts counting; the
     * site goes DOWN at the [FAILURES_BEFORE_DOWN]th failure in a row (the incident is dated from the first
     * of them), and one success afterwards means RECOVERED. A failure followed by a success raises nothing.
     */
    fun step(state: SiteState, incidents: List<Incident>, ok: Boolean, at: Long, reason: String): Step {
        if (ok) {
            if (!state.down) return Step(state.copy(consecutiveFailures = 0, firstFailureAt = 0), incidents, Event.NONE)
            val closed = incidents.toMutableList()
            val i = closed.indexOfLast { it.recoveredAt == 0L }
            if (i >= 0) closed[i] = closed[i].copy(recoveredAt = at)
            return Step(state.copy(consecutiveFailures = 0, firstFailureAt = 0, down = false), closed, Event.RECOVERED)
        }
        val failures = state.consecutiveFailures + 1
        val first = if (state.consecutiveFailures == 0 || state.firstFailureAt == 0L) at else state.firstFailureAt
        if (state.down || failures < FAILURES_BEFORE_DOWN) {
            return Step(state.copy(consecutiveFailures = failures, firstFailureAt = first), incidents, Event.NONE)
        }
        val opened = (incidents + Incident(first, 0, reason.take(200))).takeLast(Site.INCIDENT_LIMIT)
        return Step(state.copy(consecutiveFailures = failures, firstFailureAt = first, down = true), opened, Event.WENT_DOWN)
    }

    class SlowStep(val state: SiteState, val alert: Boolean)

    /** Slow-response alert with the same damping: raised once when two checks in a row are over the limit. */
    fun slowStep(state: SiteState, ms: Long, limitMs: Int): SlowStep {
        if (ms <= limitMs) return SlowStep(state.copy(consecutiveSlow = 0, slow = false), false)
        val n = state.consecutiveSlow + 1
        val raise = !state.slow && n >= SLOW_BEFORE_ALERT
        return SlowStep(state.copy(consecutiveSlow = n, slow = state.slow || raise), raise)
    }

    fun appendHistory(history: List<CheckRecord>, record: CheckRecord): List<CheckRecord> = (history + record).takeLast(Site.HISTORY_LIMIT)

    fun duration(ms: Long): String {
        val m = ms / 60_000
        return when {
            m < 1 -> "under a minute"
            m < 60 -> "$m min"
            m < 48 * 60 -> "${m / 60} h ${m % 60} min"
            else -> "${m / (60 * 24)} days"
        }
    }
}

/** Dates as shown in this feature, in the phone's time zone. */
object WebTime {
    private fun zoned(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault())
    fun date(ms: Long): String = if (ms <= 0) "—" else try {
        zoned(ms).format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.ENGLISH))
    } catch (e: Exception) { "—" }
    fun dateTime(ms: Long): String = if (ms <= 0) "—" else try {
        zoned(ms).format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", java.util.Locale.ENGLISH))
    } catch (e: Exception) { "—" }
    fun ago(ms: Long, now: Long): String {
        if (ms <= 0) return "never"
        val m = (now - ms) / 60_000
        return when {
            m < 1 -> "just now"
            m < 60 -> "$m min ago"
            m < 48 * 60 -> "${m / 60} h ago"
            else -> "${m / (60 * 24)} days ago"
        }
    }
}

/** "Expires within 30 / 14 / 7 / 3 / 1 days" alerts, each raised once. */
object Expiry {
    val THRESHOLDS = listOf(30, 14, 7, 3, 1)

    /** Whole days from [now] to [at]; negative when [at] has passed. */
    fun daysLeft(at: Long, now: Long): Int = Math.floorDiv(at - now, Uptime.DAY).toInt()

    /** The tightest threshold [daysLeft] is inside, or -1 when it is more than 30 days away. Expired counts as 0. */
    fun bucket(daysLeft: Int): Int = when {
        daysLeft < 0 -> 0
        else -> THRESHOLDS.lastOrNull { daysLeft <= it } ?: -1
    }

    class Due(val notify: Boolean, val notified: Int)

    /**
     * [notified] is the tightest threshold already announced (-1 = none). An alert is due when the date has
     * moved into a tighter one. When the date is far away again (renewed), the memory is cleared.
     */
    fun due(daysLeft: Int, notified: Int): Due {
        val b = bucket(daysLeft)
        if (b == -1) return Due(false, -1)
        return if (notified == -1 || b < notified) Due(true, b) else Due(false, notified)
    }

    fun phrase(daysLeft: Int): String = when {
        daysLeft < 0 -> "expired ${-daysLeft} day${if (daysLeft == -1) "" else "s"} ago"
        daysLeft == 0 -> "expires today"
        daysLeft == 1 -> "expires tomorrow"
        else -> "expires in $daysLeft days"
    }
}
