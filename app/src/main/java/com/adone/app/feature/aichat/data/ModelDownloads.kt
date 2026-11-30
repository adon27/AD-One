package com.adone.app.feature.aichat.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.adone.app.feature.aichat.domain.DeviceGate
import com.adone.app.feature.aichat.domain.DownloadMachine
import com.adone.app.feature.aichat.domain.DownloadRules
import com.adone.app.feature.aichat.domain.DownloadState
import com.adone.app.feature.aichat.domain.ModelCatalog
import com.adone.app.feature.aichat.domain.ModelEntry
import com.adone.app.feature.aichat.domain.WorkSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Model downloads, run by WorkManager so they survive leaving the screen and process death, and resume where
 * they stopped (HTTP Range requests on the `.part` file).
 *
 *  - Wi-Fi only by default (an unmetered network constraint); WorkManager waits for one.
 *  - Pause = the job is cancelled and the partial file kept. Resume = a new job that continues it.
 *  - Cancel = the job is cancelled and the partial file deleted.
 *  - Free space is checked before a job is started and again when it runs.
 *  - The file's SHA-256 is compared with the value published in the Hugging Face repository before the file is
 *    made usable. No account, cookie or token is ever sent to Hugging Face.
 */
object ModelDownloads {
    private const val PREFIX = "aichat_dl_"
    const val KEY_ID = "id"
    const val KEY_DONE = "done"
    const val KEY_VERIFYING = "verifying"
    const val KEY_MESSAGE = "message"

    /** Bumped when files change outside a job (delete), so the screen re-reads the disk. */
    val revision = MutableStateFlow(0)

    fun workName(e: ModelEntry) = PREFIX + e.id

    /** Starts or resumes. Returns a message to show when it cannot start, else null. */
    fun start(context: Context, e: ModelEntry, wifiOnly: Boolean): String? {
        val app = context.applicationContext
        val gate = DeviceGate.check(e, ModelFiles.totalRam(app), ModelFiles.freeBytes(app), ModelFiles.partialBytes(app, e))
        if (!gate.offered || !gate.canDownload) return gate.reason
        val request = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .setInputData(workDataOf(KEY_ID to e.id))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                    .setRequiresStorageNotLow(true)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag("aichat_download")
            .build()
        WorkManager.getInstance(app).enqueueUniqueWork(workName(e), ExistingWorkPolicy.KEEP, request)
        return null
    }

    fun pause(context: Context, e: ModelEntry) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(workName(e))
        revision.value++
    }

    fun cancel(context: Context, e: ModelEntry) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(workName(e))
        ModelFiles.partFile(context, e).delete()
        revision.value++
    }

    /** Deletes the model (and any partial download). The engine must have unloaded it first. */
    fun delete(context: Context, e: ModelEntry) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(workName(e))
        ModelFiles.delete(context, e)
        revision.value++
    }

    /** For "Erase all data": stops every model job. The caller deletes [ModelFiles.FOLDER]. */
    fun cancelAll(context: Context) {
        val wm = WorkManager.getInstance(context.applicationContext)
        for (e in ModelCatalog.ALL) wm.cancelUniqueWork(workName(e))
        revision.value++
    }

    /** State of every catalogue model, updated as jobs progress. */
    fun observe(context: Context, wifiOnly: () -> Boolean): Flow<Map<String, DownloadState>> {
        val app = context.applicationContext
        val wm = WorkManager.getInstance(app)
        val perModel: List<Flow<Pair<String, DownloadState>>> = ModelCatalog.ALL.map { e ->
            combine(wm.getWorkInfosForUniqueWorkFlow(workName(e)), revision) { infos, _ ->
                val info = infos.lastOrNull()
                e.id to DownloadMachine.derive(ModelFiles.isInstalled(app, e), ModelFiles.partialBytes(app, e), e.bytes, info?.let { snapshot(it, wifiOnly()) })
            }
        }
        if (perModel.isEmpty()) return flowOf(emptyMap())
        return combine(perModel) { it.toMap() }
    }

    private fun snapshot(info: WorkInfo, wifiOnly: Boolean): WorkSnapshot {
        val status = when (info.state) {
            WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> WorkSnapshot.Status.ENQUEUED
            WorkInfo.State.RUNNING -> WorkSnapshot.Status.RUNNING
            WorkInfo.State.SUCCEEDED -> WorkSnapshot.Status.SUCCEEDED
            WorkInfo.State.FAILED -> WorkSnapshot.Status.FAILED
            WorkInfo.State.CANCELLED -> WorkSnapshot.Status.CANCELLED
        }
        return WorkSnapshot(
            status = status,
            done = info.progress.getLong(KEY_DONE, 0),
            verifying = info.progress.getBoolean(KEY_VERIFYING, false),
            message = info.outputData.getString(KEY_MESSAGE),
            waitingForWifi = status == WorkSnapshot.Status.ENQUEUED && wifiOnly,
        )
    }
}

class ModelDownloadWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    private companion object {
        const val CHANNEL = "aichat_downloads"
        const val MAX_REDIRECTS = 5
        const val MAX_ATTEMPTS = 8
        val USER_AGENT = com.adone.app.core.util.AppAgent.USER_AGENT
    }

    private val notificationId: Int get() = 41_000 + (inputData.getString(ModelDownloads.KEY_ID)?.hashCode()?.and(0xFFF) ?: 0)

    private fun fail(message: String) = Result.failure(workDataOf(ModelDownloads.KEY_MESSAGE to message))

    override suspend fun doWork(): Result {
        val e = ModelCatalog.byId(inputData.getString(ModelDownloads.KEY_ID)) ?: return fail("Unknown model.")
        val ctx = applicationContext
        val dir = ModelFiles.dir(ctx).apply { mkdirs() }
        val part = ModelFiles.partFile(ctx, e)
        val target = ModelFiles.file(ctx, e)
        if (ModelFiles.isInstalled(ctx, e)) return Result.success()
        val gate = DeviceGate.check(e, ModelFiles.totalRam(ctx), ModelFiles.freeBytes(ctx), ModelFiles.partialBytes(ctx, e))
        if (!gate.canDownload) return fail(gate.reason ?: "Not enough free storage.")
        promote(e, 0)
        return try {
            var restarts = 0
            while (true) {
                val have = if (part.isFile) part.length() else 0L
                if (have > e.bytes) part.delete()
                if (have == e.bytes) break
                when (val r = fetch(e, part, have)) {
                    FetchResult.Done -> break
                    FetchResult.Restart -> { part.delete(); if (++restarts > 2) return fail("The server keeps restarting the download. Try again later.") }
                    is FetchResult.Failed -> return if (r.retry && runAttemptCount < MAX_ATTEMPTS) Result.retry() else fail(r.message)
                }
                if (isStopped) return Result.retry()
            }
            if (part.length() != e.bytes) return fail("The downloaded file has the wrong size. Please download it again.")
            setProgress(workDataOf(ModelDownloads.KEY_DONE to e.bytes, ModelDownloads.KEY_VERIFYING to true))
            if (e.sha256.isNotEmpty()) {
                val actual = sha256(part)
                if (isStopped) return Result.retry()
                if (!actual.equals(e.sha256, ignoreCase = true)) {
                    part.delete()
                    return fail(DownloadMachine.HASH_MISMATCH)
                }
            }
            target.delete()
            if (!part.renameTo(target)) return fail("The model could not be saved.")
            dir.listFiles()?.filter { it.name.endsWith(".tmp") }?.forEach { it.delete() }
            ModelDownloads.revision.value++
            Result.success()
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else fail("The download did not finish. Try again.")
        }
    }

    private sealed interface FetchResult {
        data object Done : FetchResult
        data object Restart : FetchResult
        data class Failed(val message: String, val retry: Boolean) : FetchResult
    }

    /** One HTTP exchange, following at most [MAX_REDIRECTS] redirects to allowed hosts only. */
    private suspend fun fetch(e: ModelEntry, part: File, have: Long): FetchResult {
        var url = e.url
        for (hop in 0..MAX_REDIRECTS) {
            if (!DownloadRules.allowedUrl(url)) return FetchResult.Failed("The download was sent to an address AD ONE does not trust.", false)
            var c: HttpURLConnection? = null
            try {
                c = (URL(url).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    useCaches = false
                    setRequestProperty("User-Agent", USER_AGENT)
                    setRequestProperty("Accept-Encoding", "identity")
                    if (have > 0) setRequestProperty("Range", "bytes=$have-")
                }
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location") ?: return FetchResult.Failed(DownloadRules.message(code), true)
                    url = URL(URL(url), loc.trim()).toString()
                    continue
                }
                return when (DownloadRules.onResponse(code, have, e.bytes)) {
                    DownloadRules.Action.COMPLETE -> FetchResult.Done
                    DownloadRules.Action.FAIL -> FetchResult.Failed(DownloadRules.message(code), code == 429 || code >= 500)
                    DownloadRules.Action.RESTART -> {
                        if (have > 0) return FetchResult.Restart
                        copy(c, part, 0, e)
                    }
                    DownloadRules.Action.APPEND -> copy(c, part, have, e)
                }
            } catch (x: CancellationException) {
                throw x
            } catch (x: SocketTimeoutException) {
                return FetchResult.Failed("The connection timed out.", true)
            } catch (x: IOException) {
                return FetchResult.Failed(if (x.message?.contains("ENOSPC") == true) "The phone ran out of storage." else "The connection was lost.", true)
            } finally {
                runCatching { c?.disconnect() }
            }
        }
        return FetchResult.Failed("Too many redirects.", true)
    }

    private suspend fun copy(c: HttpURLConnection, part: File, offset: Long, e: ModelEntry): FetchResult {
        var done = offset
        var lastReport = 0L
        FileOutputStream(part, offset > 0).use { out ->
            c.inputStream.use { input ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    if (isStopped) return FetchResult.Failed("Stopped.", true)
                    val n = input.read(buf)
                    if (n < 0) break
                    if (done + n > e.bytes) return FetchResult.Restart // more data than the file has: not our file
                    out.write(buf, 0, n)
                    done += n
                    val now = System.currentTimeMillis()
                    if (now - lastReport > 1000) {
                        lastReport = now
                        setProgress(workDataOf(ModelDownloads.KEY_DONE to done))
                        promote(e, done)
                    }
                }
                out.fd.sync()
            }
        }
        return if (done == e.bytes) FetchResult.Done else FetchResult.Failed("The connection was lost.", true)
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(f).use { input ->
            val buf = ByteArray(1024 * 1024)
            while (true) {
                if (isStopped) break
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Shows the download as a foreground job when the manifest allows it; otherwise it simply runs in the background. */
    private suspend fun promote(e: ModelEntry, done: Long) {
        try {
            val nm = applicationContext.getSystemService(NotificationManager::class.java)
            if (nm?.getNotificationChannel(CHANNEL) == null) {
                nm?.createNotificationChannel(NotificationChannel(CHANNEL, "AI model downloads", NotificationManager.IMPORTANCE_LOW))
            }
            val pct = if (e.bytes > 0) (done * 100 / e.bytes).toInt() else 0
            val n = NotificationCompat.Builder(applicationContext, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("Downloading ${e.name}")
                .setContentText("$pct%")
                .setProgress(100, pct, false)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build()
            setForeground(ForegroundInfo(notificationId, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC))
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            // No foreground permission or notifications are off: the job continues as an ordinary background job.
        }
    }
}
