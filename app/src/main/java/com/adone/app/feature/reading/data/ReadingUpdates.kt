package com.adone.app.feature.reading.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.adone.app.core.resilience.CrashGuard
import com.adone.app.feature.reading.domain.UpdateChoice
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/**
 * The weekly look for new book packs. Runs only while the reader has automatic updates switched on, on an
 * unmetered connection, with the battery not low. A failed check is recorded on the status line and simply
 * waits for next week: the job never retries in a loop and never fails.
 */
class ReadingUpdateWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        if (runCatching { CrashGuard.isSafeMode(applicationContext) }.getOrDefault(false)) return Result.success()
        return try {
            // Switched off since the job was planned: nothing is fetched.
            if (ReadingPrefs(applicationContext).updates == UpdateChoice.ON) LibraryUpdater(applicationContext).check()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            runCatching { CrashGuard.record(applicationContext, t, "reading", "Book update skipped this time") }
            Result.success()
        }
    }
}

object ReadingUpdates {
    const val WORK_NAME = "reading_updates"
    const val PERIOD_DAYS = 7L

    /**
     * Plans the weekly job when the reader switched automatic updates on, and cancels it otherwise.
     * Idempotent and cheap: call it at app start and whenever the choice changes. Never throws.
     */
    fun ensureScheduled(context: Context) {
        try {
            val wm = WorkManager.getInstance(context.applicationContext)
            if (ReadingPrefs(context).updates != UpdateChoice.ON) { wm.cancelUniqueWork(WORK_NAME); return }
            wm.enqueueUniquePeriodicWork(
                WORK_NAME, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<ReadingUpdateWorker>(PERIOD_DAYS, TimeUnit.DAYS)
                    .setConstraints(
                        Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresBatteryNotLow(true).build(),
                    )
                    .build(),
            )
        } catch (t: Throwable) {
            // WorkManager not ready (safe-mode start): the job is planned on the next call.
        }
    }
}
