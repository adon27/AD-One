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
 */
class ReminderCenter(
    private val context: Context,
    private val reminderDao: ReminderDao,
    private val checkinDao: SafetyCheckinDao,
) {
    private val alarmManager = context.getSystemService(AlarmManager::class.java)
    private val mutex = Mutex()

    fun canScheduleExact(): Boolean = alarmManager.canScheduleExactAlarms()

    private fun pendingIntent(reminderId: String, flags: Int): PendingIntent? {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_FIRE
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
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    private fun cancelAlarm(reminderId: String) {
        pendingIntent(reminderId, PendingIntent.FLAG_NO_CREATE)?.let {
            alarmManager.cancel(it)
            it.cancel()
        }
    }

    /** Creates or updates a reminder and (re)schedules its alarm. */
    suspend fun save(reminder: Reminder) {
        reminderDao.save(reminder)
        if (reminder.done || reminder.deleted) cancelAlarm(reminder.id) else schedule(reminder)
    }

    suspend fun delete(id: String) {
        reminderDao.softDelete(id)
        cancelAlarm(id)
        Notifier.cancel(context, id.hashCode())
    }

    suspend fun setDone(id: String, done: Boolean) {
        val r = reminderDao.getRaw(id) ?: return
        if (r.deleted) return
        save(r.copy(done = done))
        if (done) Notifier.cancel(context, id.hashCode())
    }

    suspend fun snooze(id: String, minutes: Int = 10) {
        val r = reminderDao.getRaw(id) ?: return
        if (r.deleted) return
        Notifier.cancel(context, id.hashCode())
        if (r.repeat == Repeat.NONE) {
            save(r.copy(done = false, triggerAt = System.currentTimeMillis() + minutes * 60_000L))
        } else {
            // Keep the repeating series intact; add a one-off nudge instead of shifting the series.
            save(
                Reminder(
                    title = r.title, note = r.note, repeat = Repeat.NONE,
                    triggerAt = System.currentTimeMillis() + minutes * 60_000L,
                    sourceModule = r.sourceModule, sourceId = r.sourceId?.let { "$it#snooze" },
                )
            )
        }
    }

    /**
     * Ensures exactly one pending reminder exists for (sourceModule, sourceId).
     * Pass a [triggerAt] in the past only for repeating reminders (it is advanced to the next occurrence).
     */
    suspend fun setFor(
        sourceModule: String, sourceId: String, title: String, note: String = "",
        triggerAt: Long, repeat: String = Repeat.NONE,
    ) = mutex.withLock {
        val now = System.currentTimeMillis()
        val effective = if (triggerAt <= now && repeat != Repeat.NONE) {
            Recur.nextAfter(triggerAt, repeat, now) ?: triggerAt
        } else triggerAt
        val existing = reminderDao.getBySource(sourceModule, sourceId)
        existing.drop(1).forEach { delete(it.id) }
        if (effective <= now) {
            // A one-off time that has already passed: nothing to schedule.
            existing.firstOrNull()?.let { delete(it.id) }
            return@withLock
        }
        val base = existing.firstOrNull() ?: Reminder(title = title, triggerAt = effective, sourceModule = sourceModule, sourceId = sourceId)
        save(base.copy(title = title, note = note, triggerAt = effective, repeat = repeat, done = false, lastFiredAt = null))
    }

    suspend fun clearFor(sourceModule: String, sourceId: String) = mutex.withLock {
        reminderDao.getBySource(sourceModule, sourceId).forEach { delete(it.id) }
        reminderDao.getBySource(sourceModule, "$sourceId#snooze").forEach { delete(it.id) }
    }

    /**
     * Rebuilds all alarms from the database. Reminders whose time passed while the device was off
     * (or the app was force-stopped) are delivered immediately instead of being lost.
     */
    suspend fun rescheduleAll() = mutex.withLock {
        val now = System.currentTimeMillis()
        for (r in reminderDao.getPending()) {
            if (r.triggerAt <= now) fire(r, now) else schedule(r)
        }
    }

    /** Called by [AlarmReceiver] when an alarm goes off. */
    suspend fun onAlarm(reminderId: String) = mutex.withLock {
        val r = reminderDao.getRaw(reminderId) ?: return@withLock
        if (r.deleted || r.done) return@withLock
        val now = System.currentTimeMillis()
        // Alarm delivered early by more than a minute (clock change): put it back.
        if (r.triggerAt - now > 60_000) { schedule(r); return@withLock }
        fire(r, now)
    }

    private suspend fun fire(r: Reminder, now: Long) {
        val isSafety = r.sourceModule == "safety"
        if (isSafety) {
            // Only alert if the check-in is still active; mark it missed.
            val checkinId = r.sourceId
            val active = checkinDao.getActive().firstOrNull { it.id == checkinId }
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
        val next = Recur.nextAfter(r.triggerAt, r.repeat, now)
        if (next != null) {
            val updated = r.copy(triggerAt = next, lastFiredAt = now, updatedAt = now)
            reminderDao.upsert(updated)
            schedule(updated)
        } else {
            reminderDao.upsert(r.copy(done = true, lastFiredAt = now, updatedAt = now))
        }
    }

    private fun routeFor(sourceModule: String): String = when (sourceModule) {
        "calendar", "habits", "relationships", "vehicle", "shopping", "safety", "travel", "health", "knowledge", "wellbeing", "finance", "journal" -> sourceModule
        else -> "assistant"
    }
}
