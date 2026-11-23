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
            title = "Today, ${Dates.formatDay(Dates.today())}", text = text, route = Briefing.ROUTE,
        )
        return Result.success()
    }

    companion object { const val NOTIFICATION_ID = 1001 }
}

object BriefingComposer {
    suspend fun compose(c: com.adone.app.core.di.AppContainer): String {
        // The same data the "Today" screen shows (core/work/Briefing.kt); a failure never stops the notification.
        return com.adone.app.core.util.safelyOrNull { Briefing.notificationText(Briefing.load(c, System.currentTimeMillis())) }
            ?: "Open AD ONE to see your day."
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
        // Folder, passphrase, options, verification, retention and the recorded result all live in
        // BackupManager.runAutoBackup, shared with the "Back up now" button. It does not throw for ordinary failures.
        val outcome = try {
            applicationContext.container.backupManager.runAutoBackup()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            com.adone.app.core.backup.AutoBackupOutcome(true, false, "Automatic backup failed (${e.javaClass.simpleName})")
        }
        if (outcome.attempted && !outcome.ok) {
            Notifier.post(applicationContext, Notifier.CH_STATUS, FAILED_NOTIFICATION_ID, "Automatic backup failed", outcome.message, route = "settings")
        } else if (outcome.ok) {
            Notifier.cancel(applicationContext, FAILED_NOTIFICATION_ID)
            Notifier.cancel(applicationContext, STALE_NOTIFICATION_ID)
        }
        return Result.success()
    }

    companion object {
        const val FAILED_NOTIFICATION_ID = 1003
        const val STALE_NOTIFICATION_ID = 1004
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
        scheduleAutoBackup(s.autoBackupEnabled, com.adone.app.core.backup.AutoBackupRules.plan(s.autoBackupFrequency, s.autoBackupUnmeteredOnly, s.autoBackupChargingOnly)); warnIfBackupIsStale()
    }

    /**
     * Posts the "no automatic backup for a week" warning when it is due (at most once a day). Runs with
     * [ensureScheduled], that is at every app start and after a reboot; never throws.
     */
    suspend fun warnIfBackupIsStale() {
        try {
            val text = (context.applicationContext as AdOneApp).container.backupManager.staleWarningDue() ?: return
            Notifier.post(context, Notifier.CH_STATUS, AutoBackupWorker.STALE_NOTIFICATION_ID, "Automatic backup is not working", text, route = "settings")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // A warning that cannot be posted must not stop the jobs from being scheduled.
        }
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

    /**
     * @param plan interval and constraints chosen in Settings; the default is the schedule used before the
     *   options existed (daily, battery not low). The destination is a folder reached through the system file
     *   picker, so a network is required only when the user asked for "unmetered only".
     * @param replace true after the user changed an option: the running schedule is updated in place.
     */
    fun scheduleAutoBackup(
        enabled: Boolean,
        plan: com.adone.app.core.backup.AutoBackupRules.Plan = com.adone.app.core.backup.AutoBackupRules.Plan(),
        replace: Boolean = false,
    ) {
        if (!enabled) { wm.cancelUniqueWork("auto_backup"); return }
        val constraints = Constraints.Builder().setRequiresBatteryNotLow(plan.batteryNotLow)
        if (plan.unmeteredOnly) constraints.setRequiredNetworkType(NetworkType.UNMETERED)
        if (plan.chargingOnly) constraints.setRequiresCharging(true)
        wm.enqueueUniquePeriodicWork(
            "auto_backup",
            if (replace) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<AutoBackupWorker>(plan.intervalDays, TimeUnit.DAYS)
                .setConstraints(constraints.build()).build(),
        )
    }
}
