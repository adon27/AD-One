package com.adone.app.core.backup

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** The decisions of the automatic backup that need no Android: schedule, file names, retention, staleness. Unit tested. */
object AutoBackupRules {
    const val DAILY = "daily"
    const val WEEKLY = "weekly"
    val FREQUENCIES = listOf(DAILY, WEEKLY)

    val KEEP_OPTIONS = listOf(3, 7, 14, 30)
    const val DEFAULT_KEEP = 7

    private const val DAY_MS = 24L * 60 * 60 * 1000
    /** "No automatic backup has succeeded for more than 7 days." */
    const val STALE_AFTER_MS = 7 * DAY_MS
    /** A weekly schedule is normally 7 days and a little apart, so it gets a few days of slack before the warning. */
    const val STALE_AFTER_WEEKLY_MS = 10 * DAY_MS
    /** The stale warning is repeated at most this often. */
    const val STALE_REMIND_EVERY_MS = DAY_MS

    fun frequency(value: String): String = if (value == WEEKLY) WEEKLY else DAILY
    fun keep(value: Int): Int = if (value in KEEP_OPTIONS) value else DEFAULT_KEEP

    /**
     * What the periodic job needs. The destination is a folder on the phone or a provider's folder reached
     * through the system file picker, so no network is required unless the user asks for "unmetered only".
     */
    data class Plan(
        val intervalDays: Long = 1,
        val unmeteredOnly: Boolean = false,
        val chargingOnly: Boolean = false,
        val batteryNotLow: Boolean = true,
    )

    /** The defaults reproduce the schedule used before these options existed: daily, battery not low, nothing else. */
    fun plan(frequency: String, unmeteredOnly: Boolean, chargingOnly: Boolean): Plan =
        Plan(intervalDays = if (frequency(frequency) == WEEKLY) 7 else 1, unmeteredOnly = unmeteredOnly, chargingOnly = chargingOnly)

    // ───────────── names and retention ─────────────

    private val TIME = DateTimeFormatter.ofPattern("HHmmss")
    private val NAME = Regex("""^adone-backup-(\d{4}-\d{2}-\d{2})(?:-(\d{6}))?\.adone$""")

    /** A new name per run, so a backup that fails verification never costs the copy made earlier the same day. */
    fun newName(now: LocalDateTime): String = "adone-backup-${now.toLocalDate()}-${now.format(TIME)}.${BackupManager.EXTENSION}"

    /** Date and time-of-day of a backup file name, or null when the name is not one of ours. Time is null for the older "one per day" names. */
    fun parse(name: String): Pair<String, String?>? =
        NAME.matchEntire(name)?.let { m -> m.groupValues[1] to m.groupValues[2].ifEmpty { null } }

    /**
     * Which files in the backup folder to delete after [justWritten] was written AND verified.
     *  - Files whose names are not ours are never touched.
     *  - Of the timestamped copies of one day only the newest stays (so "Back up now" pressed five times does
     *    not push five days of history out).
     *  - Then the [keep] newest remain. [justWritten] is always kept.
     */
    fun toDelete(names: Collection<String>, keep: Int, justWritten: String?): List<String> {
        class Entry(val name: String, val date: String, val time: String?)
        val ours = names.distinct().mapNotNull { n -> parse(n)?.let { Entry(n, it.first, it.second) } }
        val doomed = LinkedHashSet<String>()
        for ((_, sameDay) in ours.filter { it.time != null }.groupBy { it.date }) {
            val winner = sameDay.firstOrNull { it.name == justWritten } ?: sameDay.maxByOrNull { it.time!! }!!
            sameDay.filter { it !== winner }.forEach { doomed += it.name }
        }
        ours.filter { it.name !in doomed }
            .sortedWith(compareByDescending<Entry> { it.date }.thenByDescending { it.time ?: "000000" }.thenByDescending { it.name })
            .drop(keep.coerceAtLeast(1))
            .forEach { doomed += it.name }
        if (justWritten != null) doomed -= justWritten
        return doomed.sorted()
    }

    // ───────────── staleness ─────────────

    /**
     * True when automatic backup is on but none has succeeded for too long.
     * The clock starts at the later of the last success and the moment it was switched on, so a user who
     * enabled it yesterday is not warned today. [enabledAt] = 0 (set up before this was tracked, and no success
     * recorded since) gives no warning: the caller records "now" as the start instead.
     */
    fun isStale(enabled: Boolean, frequency: String, lastSuccessAt: Long, enabledAt: Long, now: Long): Boolean {
        if (!enabled) return false
        val since = maxOf(lastSuccessAt, enabledAt)
        if (since <= 0) return false
        val limit = if (frequency(frequency) == WEEKLY) STALE_AFTER_WEEKLY_MS else STALE_AFTER_MS
        return now - since > limit
    }

    /** Whole days since the clock of [isStale] started; 0 when unknown. */
    fun daysWithout(lastSuccessAt: Long, enabledAt: Long, now: Long): Int {
        val since = maxOf(lastSuccessAt, enabledAt)
        return if (since <= 0 || now <= since) 0 else ((now - since) / DAY_MS).toInt()
    }

    fun shouldRemind(lastWarnedAt: Long, now: Long): Boolean = lastWarnedAt <= 0 || now - lastWarnedAt >= STALE_REMIND_EVERY_MS || now < lastWarnedAt
}
