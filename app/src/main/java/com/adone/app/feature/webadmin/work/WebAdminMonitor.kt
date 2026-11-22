package com.adone.app.feature.webadmin.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.adone.app.AdOneApp
import com.adone.app.core.resilience.CrashGuard
import com.adone.app.feature.webadmin.data.WebAdminRepository
import com.adone.app.feature.webadmin.data.WebStore
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/**
 * Background monitoring of the user's sites: one unique periodic job that needs a network connection.
 *
 * It runs every 15 minutes, which is the shortest period WorkManager allows, and on each run checks only the
 * sites whose own interval (15 min to 24 h) has passed. Android may delay a run (Doze, battery saver), so a
 * "15 minute" site is checked about every 15 minutes, not exactly. The worker never audits ports and never
 * takes screenshots.
 */
class WebAdminMonitorWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        // Safe mode, or storage that could not be set up: do nothing and report success so the job is not retried in a loop.
        val app = applicationContext as? AdOneApp ?: return Result.success()
        if (app.containerOrNull == null) return Result.success()
        if (runCatching { CrashGuard.isSafeMode(applicationContext) }.getOrDefault(false)) return Result.success()
        return try {
            WebAdminRepository(applicationContext).runDue()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            // Whatever a site sent back, the monitor itself must not fail: the next run starts fresh.
            runCatching { CrashGuard.record(applicationContext, t, "webadmin", "Website check skipped this time") }
            Result.success()
        }
    }
}

object WebAdminMonitor {
    const val WORK_NAME = "webadmin_monitor"
    const val PERIOD_MINUTES = 15L

    /**
     * (Re)schedules the monitoring job when at least one site exists and cancels it when none does.
     * Idempotent and cheap: call it at app start, after boot, and after a site is added or removed.
     */
    fun ensureScheduled(context: Context) {
        try {
            val wm = WorkManager.getInstance(context.applicationContext)
            if (!WebStore.hasSites(context)) { wm.cancelUniqueWork(WORK_NAME); return }
            wm.enqueueUniquePeriodicWork(
                WORK_NAME, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<WebAdminMonitorWorker>(PERIOD_MINUTES, TimeUnit.MINUTES)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build(),
            )
        } catch (t: Throwable) {
            // WorkManager not ready (safe mode start): monitoring starts on the next call.
        }
    }
}
