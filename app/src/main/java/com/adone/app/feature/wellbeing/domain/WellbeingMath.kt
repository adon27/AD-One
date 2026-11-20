package com.adone.app.feature.wellbeing.domain

import java.util.Locale

// ───────────────────────── Screen time ─────────────────────────

enum class UsageEventKind {
    /** An activity of the package came to the foreground. */
    RESUME,
    /** The foreground activity of the package was paused. */
    PAUSE,
    /** The activity was stopped; closes an open stretch but never starts or back-dates one. */
    STOP,
    /** Screen off, keyguard shown or shutdown: nothing is in the foreground any more. */
    SCREEN_OFF,
}

data class UsageEvent(val packageName: String, val time: Long, val kind: UsageEventKind)

data class AppUsage(val packageName: String, val millis: Long)

/** Pure screen-time arithmetic over plain events (unit tested). All times are epoch millis. */
object UsageMath {
    const val MINUTE = 60_000L

    /**
     * Foreground time per package inside [windowStart]..[windowEnd].
     * A package already in the foreground when the window opens is counted from [windowStart];
     * one still in the foreground at the end is counted up to [windowEnd].
     */
    fun foregroundMillis(events: List<UsageEvent>, windowStart: Long, windowEnd: Long): Map<String, Long> {
        if (windowEnd <= windowStart) return emptyMap()
        val totals = HashMap<String, Long>()
        val open = HashMap<String, Long>()
        val seen = HashSet<String>()
        var screenWentOff = false
        fun add(pkg: String, from: Long, to: Long) {
            if (to > from) totals[pkg] = (totals[pkg] ?: 0L) + (to - from)
        }
        for (e in events.sortedBy { it.time }) {
            if (e.time < windowStart || e.time > windowEnd) continue
            when (e.kind) {
                UsageEventKind.RESUME -> {
                    seen += e.packageName
                    if (e.packageName !in open) open[e.packageName] = e.time
                }
                UsageEventKind.PAUSE -> {
                    val start = open.remove(e.packageName)
                        ?: if (e.packageName !in seen && !screenWentOff) windowStart else null
                    seen += e.packageName
                    if (start != null) add(e.packageName, start, e.time)
                }
                UsageEventKind.STOP -> {
                    seen += e.packageName
                    open.remove(e.packageName)?.let { add(e.packageName, it, e.time) }
                }
                UsageEventKind.SCREEN_OFF -> {
                    screenWentOff = true
                    open.forEach { (pkg, start) -> add(pkg, start, e.time) }
                    open.clear()
                }
            }
        }
        open.forEach { (pkg, start) -> add(pkg, start, windowEnd) }
        return totals
    }

    /** Packages that are not "apps the user chose to spend time in": this app, the home screen, system UI. */
    fun isNoise(packageName: String, ownPackage: String, homePackage: String?): Boolean {
        if (packageName == ownPackage || packageName == homePackage) return true
        if (packageName == "android" || packageName == "com.android.systemui") return true
        return packageName.lowercase(Locale.ROOT).split('.').any { it == "launcher" || it == "launcher3" || it.endsWith("launcher") }
    }

    fun withoutNoise(usage: Map<String, Long>, ownPackage: String, homePackage: String?): Map<String, Long> =
        usage.filterKeys { !isNoise(it, ownPackage, homePackage) }

    fun totalMillis(usage: Map<String, Long>): Long = usage.values.sumOf { it.coerceAtLeast(0L) }

    /** Most used first; apps used for less than [minMillis] are left out. */
    fun topApps(usage: Map<String, Long>, limit: Int = 10, minMillis: Long = MINUTE): List<AppUsage> =
        usage.filterValues { it >= minMillis }
            .map { AppUsage(it.key, it.value) }
            .sortedWith(compareByDescending<AppUsage> { it.millis }.thenBy { it.packageName })
            .take(limit.coerceAtLeast(0))

    fun minutes(millis: Long): Int = (millis.coerceAtLeast(0L) / MINUTE).toInt()

    /** Total (noise already removed by the caller) per window, in window order. */
    fun dailyTotals(events: List<UsageEvent>, windows: List<Pair<Long, Long>>, keep: (String) -> Boolean): List<Long> =
        windows.map { (start, end) -> totalMillis(foregroundMillis(events, start, end).filterKeys(keep)) }

    fun validateGoalMinutes(raw: String): String? {
        if (raw.isBlank()) return "Daily goal is required"
        val n = raw.trim().toIntOrNull() ?: return "Daily goal must be a whole number"
        return if (n < 15 || n > 1440) "Daily goal must be between 15 and 1440 minutes" else null
    }
}

// ───────────────────────── Focus sessions ─────────────────────────

/** A focus session row reduced to the fields the state machine needs. */
data class FocusInfo(
    val id: String,
    val startedAt: Long,
    val plannedMinutes: Int,
    val actualMinutes: Int = 0,
    val completed: Boolean = false,
)

enum class FocusStatus {
    /** Running: not completed, nothing recorded, end still in the future. */
    ACTIVE,
    /** Ran to its end while nobody was looking; must be recorded as completed. */
    EXPIRED,
    COMPLETED,
    /** Stopped early with some minutes recorded. */
    CANCELLED,
}

/**
 * Focus session state machine. Nothing is kept in memory: everything derives from the stored
 * `startedAt` + `plannedMinutes`, so the countdown survives leaving the screen and process death.
 */
object FocusMachine {
    const val MIN_MINUTES = 1
    const val MAX_MINUTES = 600

    fun endAt(s: FocusInfo): Long = s.startedAt + s.plannedMinutes.coerceAtLeast(0) * UsageMath.MINUTE

    fun status(s: FocusInfo, now: Long): FocusStatus = when {
        s.completed -> FocusStatus.COMPLETED
        s.actualMinutes > 0 -> FocusStatus.CANCELLED
        now < endAt(s) -> FocusStatus.ACTIVE
        else -> FocusStatus.EXPIRED
    }

    /** The most recently started session that is still running, if any. */
    fun active(sessions: List<FocusInfo>, now: Long): FocusInfo? =
        sessions.filter { status(it, now) == FocusStatus.ACTIVE }.maxByOrNull { it.startedAt }

    fun expired(sessions: List<FocusInfo>, now: Long): List<FocusInfo> =
        sessions.filter { status(it, now) == FocusStatus.EXPIRED }

    /** Never negative and never more than the planned length (guards against clock changes). */
    fun remainingMillis(s: FocusInfo, now: Long): Long =
        (endAt(s) - now).coerceIn(0L, s.plannedMinutes.coerceAtLeast(0) * UsageMath.MINUTE)

    /** Whole minutes elapsed so far, clamped to 0..planned. */
    fun elapsedMinutes(s: FocusInfo, now: Long): Int =
        ((now - s.startedAt) / UsageMath.MINUTE).coerceIn(0L, s.plannedMinutes.coerceAtLeast(0).toLong()).toInt()

    fun progress(s: FocusInfo, now: Long): Float {
        val total = s.plannedMinutes * UsageMath.MINUTE
        return if (total <= 0) 1f else (1f - remainingMillis(s, now).toFloat() / total).coerceIn(0f, 1f)
    }

    /** Minutes this session counts for in statistics. A running session counts nothing yet. */
    fun countedMinutes(s: FocusInfo, now: Long): Int = when (status(s, now)) {
        FocusStatus.ACTIVE -> 0
        FocusStatus.EXPIRED -> s.plannedMinutes.coerceAtLeast(0)
        FocusStatus.COMPLETED, FocusStatus.CANCELLED -> s.actualMinutes.coerceAtLeast(0)
    }

    /** Focus minutes of sessions started inside [from]..[to]. */
    fun minutesBetween(sessions: List<FocusInfo>, from: Long, to: Long, now: Long): Int =
        sessions.filter { it.startedAt in from..to }.sumOf { countedMinutes(it, now) }

    fun validatePlanned(raw: String): String? {
        if (raw.isBlank()) return "Minutes are required"
        val n = raw.trim().toIntOrNull() ?: return "Minutes must be a whole number"
        return if (n < MIN_MINUTES || n > MAX_MINUTES) "Minutes must be between $MIN_MINUTES and $MAX_MINUTES" else null
    }

    /** "24:59" or "1:05:09". Rounds up so the display reaches 00:00 exactly when the session ends. */
    fun formatCountdown(millis: Long): String {
        val totalSeconds = (millis.coerceAtLeast(0L) + 999) / 1000
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%02d:%02d", m, s)
    }
}

// ───────────────────────── App limits ─────────────────────────

data class LimitStatus(val usedMinutes: Int, val limitMinutes: Int) {
    /** Reaching the limit counts as exceeding it. */
    val exceeded: Boolean get() = usedMinutes >= limitMinutes
    val remainingMinutes: Int get() = (limitMinutes - usedMinutes).coerceAtLeast(0)
    val overMinutes: Int get() = (usedMinutes - limitMinutes).coerceAtLeast(0)
    val fraction: Float get() = if (limitMinutes <= 0) 1f else (usedMinutes.toFloat() / limitMinutes).coerceIn(0f, 1f)
}

object Limits {
    const val MIN_MINUTES = 1
    const val MAX_MINUTES = 1440

    fun status(usedMillis: Long, limitMinutes: Int): LimitStatus = LimitStatus(UsageMath.minutes(usedMillis), limitMinutes)

    fun validateMinutes(raw: String): String? {
        if (raw.isBlank()) return "Daily limit is required"
        val n = raw.trim().toIntOrNull() ?: return "Daily limit must be a whole number"
        return if (n < MIN_MINUTES || n > MAX_MINUTES) "Daily limit must be between $MIN_MINUTES and $MAX_MINUTES minutes" else null
    }
}
