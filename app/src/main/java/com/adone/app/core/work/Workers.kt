package com.adone.app.core.work

import android.content.Context
import android.net.Uri
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.adone.app.AdOneApp
import com.adone.app.core.reminders.Notifier
import com.adone.app.core.security.PassphraseCrypto
import com.adone.app.core.sync.SyncOutcome
import com.adone.app.core.util.Dates
import kotlinx.coroutines.flow.first
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.TimeUnit

private val Context.container get() = (applicationContext as AdOneApp).container

/** Once-a-day summary notification built purely from local data (no AI). */
class DailyBriefingWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        if (!c.settings.current().briefingEnabled) return Result.success()
        val text = BriefingComposer.compose(c)
        Notifier.post(
            applicationContext, Notifier.CH_BRIEFING, NOTIFICATION_ID,
            title = "Today, ${Dates.formatDay(Dates.today())}", text = text, route = "dashboard",
        )
        return Result.success()
    }

    companion object { const val NOTIFICATION_ID = 1001 }
}

object BriefingComposer {
    suspend fun compose(c: com.adone.app.core.di.AppContainer): String {
        val today = Dates.today()
        val db = c.db
        val tasks = db.taskDao().observeOpenDueThrough(today).first()
        val dayStart = Dates.startOfDayMillis(today)
        val dayEnd = Dates.startOfDayMillis(today + 1)
        val recurringToday = db.eventDao().observeRecurringBefore(dayEnd).first()
            .filter { com.adone.app.core.reminders.Recur.occurrencesBetween(it.startMillis, it.recurrence, dayStart, dayEnd).isNotEmpty() }
        val events = db.eventDao().observeBetween(dayStart, dayEnd).first() + recurringToday
        val habits = db.habitDao().getAll().count { !it.archived && (it.daysMask shr Dates.dayBit(today)) and 1 == 1 }
        val chores = db.choreDao().observeDueThrough(today).first()
        val cards = db.flashcardDao().observeDueCount(today).first()
        val lines = buildList {
            if (events.isNotEmpty()) add("${events.size} event${if (events.size == 1) "" else "s"}: " + events.take(2).joinToString { it.title })
            if (tasks.isNotEmpty()) add("${tasks.size} task${if (tasks.size == 1) "" else "s"} due: " + tasks.take(2).joinToString { it.title })
            if (habits > 0) add("$habits habit${if (habits == 1) "" else "s"} scheduled")
            if (chores.isNotEmpty()) add("${chores.size} home chore${if (chores.size == 1) "" else "s"} due")
            if (cards > 0) add("$cards flashcard${if (cards == 1) "" else "s"} to review")
        }
        return if (lines.isEmpty()) "Nothing is due today." else lines.joinToString("\n")
    }
}

/** Housekeeping: purge old tombstones and re-arm alarms as a safety net. */
class MaintenanceWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        c.snapshotCodec.purgeTombstones(System.currentTimeMillis() - TOMBSTONE_RETENTION_MS)
        c.reminderCenter.rescheduleAll()
        return Result.success()
    }

    companion object { const val TOMBSTONE_RETENTION_MS = 90L * 24 * 60 * 60 * 1000 }
}

class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result =
        when (val outcome = applicationContext.container.syncEngine.sync(vault = null)) {
            is SyncOutcome.Success -> { runCatching { applicationContext.container.fileJanitor.clean() }; Result.success() }
            SyncOutcome.NotConfigured -> Result.success()
            is SyncOutcome.Failure -> when {
                outcome.retryable && runAttemptCount < 3 -> Result.retry()
                else -> {
                    if (!outcome.retryable) {
                        Notifier.post(
                            applicationContext, Notifier.CH_STATUS, 1002,
                            "Sync needs attention", outcome.message, route = "settings",
                        )
                    }
                    Result.success()
                }
            }
        }
}

class AutoBackupWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        val s = c.settings.current()
        if (!s.autoBackupEnabled || s.backupFolderUri.isEmpty()) return Result.success()
        val passphrase = c.prefsCrypto.decryptStringOrEmpty(s.backupPassphraseEnc)
        if (passphrase.length < PassphraseCrypto.MIN_PASSPHRASE_LENGTH) {
            c.settings.setBackupResult(System.currentTimeMillis(), "Backup passphrase is missing")
            return Result.success()
        }
        return try {
            c.backupManager.autoBackup(Uri.parse(s.backupFolderUri), passphrase.toCharArray())
            c.settings.setBackupResult(System.currentTimeMillis(), "OK")
            Result.success()
        } catch (e: Exception) {
            val message = e.message ?: "Automatic backup failed"
            c.settings.setBackupResult(System.currentTimeMillis(), message)
            Notifier.post(applicationContext, Notifier.CH_STATUS, 1003, "Automatic backup failed", message, route = "settings")
            Result.success()
        }
    }
}

/** Registers the periodic jobs. Idempotent; safe to call on every app start and after boot. */
class WorkScheduler(private val context: Context) {
    private val wm get() = WorkManager.getInstance(context)

    private fun delayUntil(minuteOfDay: Int): Long {
        val now = LocalDateTime.now()
        var next = now.toLocalDate().atTime(LocalTime.of(minuteOfDay / 60, minuteOfDay % 60))
        if (!next.isAfter(now)) next = next.plusDays(1)
        return Duration.between(now, next).toMillis()
    }

    suspend fun ensureScheduled() {
        val s = (context.applicationContext as AdOneApp).container.settings.current()
        scheduleBriefing(s.briefingEnabled, s.briefingMinute, replace = false)
        wm.enqueueUniquePeriodicWork(
            "maintenance", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<MaintenanceWorker>(1, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build()).build(),
        )
        scheduleSync(s.syncEnabled)
        scheduleAutoBackup(s.autoBackupEnabled)
    }

    fun scheduleBriefing(enabled: Boolean, minuteOfDay: Int, replace: Boolean = true) {
        if (!enabled) { wm.cancelUniqueWork("briefing"); return }
        wm.enqueueUniquePeriodicWork(
            "briefing",
            if (replace) ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE else ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<DailyBriefingWorker>(1, TimeUnit.DAYS)
                .setInitialDelay(delayUntil(minuteOfDay), TimeUnit.MILLISECONDS).build(),
        )
    }

    fun scheduleSync(enabled: Boolean) {
        if (!enabled) { wm.cancelUniqueWork("sync"); return }
        wm.enqueueUniquePeriodicWork(
            "sync", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build()
                ).build(),
        )
    }

    fun scheduleAutoBackup(enabled: Boolean) {
        if (!enabled) { wm.cancelUniqueWork("auto_backup"); return }
        wm.enqueueUniquePeriodicWork(
            "auto_backup", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<AutoBackupWorker>(1, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build()).build(),
        )
    }
}
