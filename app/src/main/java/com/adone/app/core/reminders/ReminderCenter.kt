package com.adone.app.core.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.adone.app.core.database.dao.ReminderDao
import com.adone.app.core.database.dao.SafetyCheckinDao
import com.adone.app.core.database.entity.CheckinStatus
import com.adone.app.core.database.entity.Reminder
import com.adone.app.core.database.entity.Repeat
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The only place that talks to AlarmManager.
 *
 * Every time-based notification in the app is a row in the `reminders` table. Feature modules call
 * [setFor] / [clearFor] with their own (sourceModule, sourceId); the Assistant module manages
 * free-standing reminders with [save] / [delete]. Alarms are derived state: [rescheduleAll] rebuilds
 * them from the table after boot, app update, restore or sync.
 *
 * Concurrency: every public mutator takes [mutex]; the private `*Locked` functions assume it is held.
 */
class ReminderCenter(
    private val context: Context,
    private val reminderDao: ReminderDao,
    private val checkinDao: SafetyCheckinDao,
) {
    companion object {
        /** Android allows at most 500 concurrent alarms per app; stay well below and re-arm daily. */
        const val MAX_ALARMS = 400
    }

    private val alarmManager = context.getSystemService(AlarmManager::class.java)
    private val mutex = Mutex()

    fun canScheduleExact(): Boolean = alarmManager.canScheduleExactAlarms()

    private fun pendingIntent(reminderId: String, flags: Int): PendingIntent? {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_FIRE
            // A unique data URI makes PendingIntents distinct per reminder even if two ids share a hashCode.
            data = android.net.Uri.parse("adone://reminder/$reminderId")
            putExtra(Notifier.EXTRA_REMINDER_ID, reminderId)
        }
        return PendingIntent.getBroadcast(context, reminderId.hashCode(), intent, flags or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun schedule(reminder: Reminder) {
        val pi = pendingIntent(reminder.id, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
        val at = reminder.triggerAt
        try {
            if (alarmManager.canScheduleExactAlarms()) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            } else {
                // Exact alarms were revoked by the user: degrade to an inexact, doze-tolerant alarm.
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            }
        } catch (e: SecurityException) {
            runCatching { alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) }
        } catch (e: IllegalStateException) {
            // System alarm limit reached. The reminder stays in the table and is picked up by the next
            // rescheduleAll (app start, boot or the daily maintenance job).
        }
    }

    private fun cancelAlarm(reminderId: String) {
        pendingIntent(reminderId, PendingIntent.FLAG_NO_CREATE)?.let {
            alarmManager.cancel(it)
            it.cancel()
        }
    }

    private suspend fun persistLocked(reminder: Reminder) {
        reminderDao.save(reminder)
        if (reminder.done || reminder.deleted) cancelAlarm(reminder.id) else schedule(reminder)
    }

    private suspend fun deleteLocked(id: String) {
        reminderDao.softDelete(id)
        cancelAlarm(id)
        Notifier.cancel(context, id.hashCode())
    }

    /**
     * Creates or updates a reminder from user input and (re)schedules its alarm.
     * The given [Reminder.triggerAt] becomes the anchor of a repeating series.
     */
    suspend fun save(reminder: Reminder) = mutex.withLock {
        persistLocked(reminder.copy(anchorAt = reminder.triggerAt))
    }

    suspend fun delete(id: String) = mutex.withLock { deleteLocked(id) }

    suspend fun setDone(id: String, done: Boolean) = mutex.withLock {
        val r = reminderDao.getRaw(id) ?: return@withLock
        if (r.deleted) return@withLock
        persistLocked(r.copy(done = done))
        if (done) Notifier.cancel(context, id.hashCode())
    }

    suspend fun snooze(id: String, minutes: Int = 10) = mutex.withLock {
        val r = reminderDao.getRaw(id) ?: return@withLock
        if (r.deleted) return@withLock
        Notifier.cancel(context, id.hashCode())
        val at = System.currentTimeMillis() + minutes * 60_000L
        if (r.repeat == Repeat.NONE) {
            persistLocked(r.copy(done = false, triggerAt = at, anchorAt = at))
        } else {
            // Keep the repeating series intact; add a one-off nudge instead of shifting the series.
            persistLocked(
                Reminder(
                    title = r.title, note = r.note, repeat = Repeat.NONE, triggerAt = at, anchorAt = at,
                    sourceModule = r.sourceModule, sourceId = r.sourceId?.let { "$it#snooze" },
                )
            )
        }
    }

    /**
     * Ensures exactly one pending reminder exists for (sourceModule, sourceId).
     *
     * [triggerAt] may be in the past for a repeating reminder (it is advanced to the next occurrence,
     * keeping [triggerAt] as the anchor so month-end and leap-day series do not drift).
     * For a one-off reminder whose time has already passed, [ifPast] is used instead when it is given
     * and still in the future (e.g. "remind 15 days before expiry" set only 10 days before: remind
     * tomorrow morning rather than never); otherwise nothing is scheduled.
     */
    suspend fun setFor(
        sourceModule: String, sourceId: String, title: String, note: String = "",
        triggerAt: Long, repeat: String = Repeat.NONE, ifPast: Long? = null,
    ) = mutex.withLock {
        val now = System.currentTimeMillis()
        val effective = when {
            triggerAt > now -> triggerAt
            repeat != Repeat.NONE -> Recur.nextAfter(triggerAt, repeat, now) ?: triggerAt
            ifPast != null && ifPast > now -> ifPast
            else -> triggerAt
        }
        val existing = reminderDao.getBySource(sourceModule, sourceId)
        existing.drop(1).forEach { deleteLocked(it.id) }
        if (effective <= now) {
            // A one-off time that has already passed: nothing to schedule.
            existing.firstOrNull()?.let { deleteLocked(it.id) }
            return@withLock
        }
        val base = existing.firstOrNull()
            ?: Reminder(title = title, triggerAt = effective, sourceModule = sourceModule, sourceId = sourceId)
        persistLocked(
            base.copy(
                title = title, note = note, triggerAt = effective, repeat = repeat, done = false, lastFiredAt = null,
                anchorAt = if (repeat != Repeat.NONE) triggerAt else effective,
            )
        )
    }

    suspend fun clearFor(sourceModule: String, sourceId: String) = mutex.withLock {
        reminderDao.getBySource(sourceModule, sourceId).forEach { deleteLocked(it.id) }
        reminderDao.getBySource(sourceModule, "$sourceId#snooze").forEach { deleteLocked(it.id) }
    }

    /**
     * Rebuilds all alarms from the database.
     *
     * @param deliverOverdue true after boot / app start: reminders whose time passed while the device was
     *   off are delivered now instead of being lost. false after a restore or sync: reminders that are
     *   already in the past are settled silently, so restoring an old backup does not flood the user.
     */
    suspend fun rescheduleAll(deliverOverdue: Boolean = true) = mutex.withLock {
        val now = System.currentTimeMillis()
        var scheduled = 0
        for (r in reminderDao.getPending()) {
            when {
                r.triggerAt <= now && deliverOverdue -> fireLocked(r, now)
                r.triggerAt <= now -> settleSilentlyLocked(r, now)
                scheduled < MAX_ALARMS -> { schedule(r); scheduled++ }
                // Beyond the cap: getPending() is ordered by time, so these are the furthest away.
            }
        }
    }

    /** Called by [AlarmReceiver] when an alarm goes off. */
    suspend fun onAlarm(reminderId: String) = mutex.withLock {
        val r = reminderDao.getRaw(reminderId) ?: return@withLock
        if (r.deleted || r.done) return@withLock
        val now = System.currentTimeMillis()
        // Alarm delivered early by more than a minute (clock change): put it back.
        if (r.triggerAt - now > 60_000) { schedule(r); return@withLock }
        fireLocked(r, now)
    }

    private suspend fun advanceOrFinishLocked(r: Reminder, now: Long, fired: Boolean) {
        // Always step from the series anchor, never from the previous occurrence.
        val next = Recur.nextAfter(r.anchorAt ?: r.triggerAt, r.repeat, now)
        val lastFired = if (fired) now else r.lastFiredAt
        if (next != null) {
            val updated = r.copy(triggerAt = next, lastFiredAt = lastFired, updatedAt = now)
            reminderDao.upsert(updated)
            schedule(updated)
        } else {
            reminderDao.upsert(r.copy(done = true, lastFiredAt = lastFired, updatedAt = now))
        }
    }

    private suspend fun settleSilentlyLocked(r: Reminder, now: Long) {
        if (r.sourceModule == "safety") {
            checkinDao.getActive().firstOrNull { it.id == r.sourceId }
                ?.let { checkinDao.save(it.copy(status = CheckinStatus.MISSED)) }
        }
        advanceOrFinishLocked(r, now, fired = false)
    }

    private suspend fun fireLocked(r: Reminder, now: Long) {
        val isSafety = r.sourceModule == "safety"
        if (isSafety) {
            // Only alert if the check-in is still active; mark it missed.
            val active = checkinDao.getActive().firstOrNull { it.id == r.sourceId }
            if (active == null) {
                reminderDao.upsert(r.copy(done = true, lastFiredAt = now, updatedAt = now))
                return
            }
            checkinDao.save(active.copy(status = CheckinStatus.MISSED))
        }
        Notifier.post(
            context,
            channel = if (isSafety) Notifier.CH_SAFETY else Notifier.CH_REMINDERS,
            notificationId = r.id.hashCode(),
            title = r.title,
            text = r.note.ifBlank { if (isSafety) "You did not check in on time. Open AD ONE to alert your contacts." else "Reminder" },
            route = routeFor(r.sourceModule),
            reminderIdForActions = if (isSafety) null else r.id,
        )
        advanceOrFinishLocked(r, now, fired = true)
    }

    private fun routeFor(sourceModule: String): String = when (sourceModule) {
        "calendar", "habits", "relationships", "vehicle", "shopping", "safety", "travel", "health", "knowledge",
        "wellbeing", "finance", "journal", "wallet", "bills", "lend", "expiry", "faith" -> sourceModule
        else -> "assistant"
    }
}
