package com.adone.app.feature.aichat.domain

/** Where one model download stands. Pure data; [DownloadMachine] moves between states. */
sealed interface DownloadState {
    data object NotDownloaded : DownloadState
    /** Waiting to start, for example for Wi-Fi when the download is Wi-Fi only. */
    data class Queued(val done: Long, val total: Long, val waitingForWifi: Boolean) : DownloadState
    data class Running(val done: Long, val total: Long) : DownloadState
    data class Paused(val done: Long, val total: Long) : DownloadState
    data class Verifying(val total: Long) : DownloadState
    data object Ready : DownloadState
    data class Failed(val done: Long, val total: Long, val message: String) : DownloadState
}

sealed interface DownloadEvent {
    data class Start(val total: Long, val waitingForWifi: Boolean) : DownloadEvent
    data class Progress(val done: Long, val total: Long) : DownloadEvent
    data object Pause : DownloadEvent
    data class Resume(val waitingForWifi: Boolean) : DownloadEvent
    data object Cancel : DownloadEvent
    data object Downloaded : DownloadEvent
    data object Verified : DownloadEvent
    data object HashMismatch : DownloadEvent
    data class Error(val message: String) : DownloadEvent
    data object Delete : DownloadEvent
}

/** What the background download job reports, reduced to what the screen needs (no Android types). */
data class WorkSnapshot(
    val status: Status,
    val done: Long = 0,
    val verifying: Boolean = false,
    val message: String? = null,
    val waitingForWifi: Boolean = false,
) {
    enum class Status { ENQUEUED, RUNNING, SUCCEEDED, FAILED, CANCELLED }
}

object DownloadMachine {
    const val HASH_MISMATCH = "The downloaded file did not match its published checksum and was deleted. Please download it again."

    /**
     * The state shown for a model, from what is on disk and what the download job says. The job is the truth
     * while it exists; without one, a partial file means "paused" (the job was stopped by the user or Android).
     */
    fun derive(installed: Boolean, partBytes: Long, total: Long, work: WorkSnapshot?): DownloadState {
        if (installed) return DownloadState.Ready
        return when (work?.status) {
            WorkSnapshot.Status.ENQUEUED -> DownloadState.Queued(maxOf(partBytes, work.done), total, work.waitingForWifi)
            WorkSnapshot.Status.RUNNING ->
                if (work.verifying) DownloadState.Verifying(total) else DownloadState.Running(maxOf(partBytes, work.done).coerceAtMost(total), total)
            WorkSnapshot.Status.FAILED -> DownloadState.Failed(partBytes, total, work.message ?: "The download did not finish. Try again.")
            // Finished without the file being there means it was deleted since: start over.
            WorkSnapshot.Status.SUCCEEDED, WorkSnapshot.Status.CANCELLED, null ->
                if (partBytes > 0) DownloadState.Paused(partBytes, total) else DownloadState.NotDownloaded
        }
    }

    /** Events that make no sense in the current state leave it unchanged. */
    fun reduce(s: DownloadState, e: DownloadEvent): DownloadState = when (e) {
        is DownloadEvent.Start -> when (s) {
            DownloadState.NotDownloaded, is DownloadState.Failed -> DownloadState.Queued(doneOf(s), e.total, e.waitingForWifi)
            else -> s
        }
        is DownloadEvent.Progress -> when (s) {
            is DownloadState.Queued, is DownloadState.Running ->
                DownloadState.Running(e.done.coerceIn(0, e.total.coerceAtLeast(0)), e.total)
            else -> s
        }
        DownloadEvent.Pause -> when (s) {
            is DownloadState.Queued -> DownloadState.Paused(s.done, s.total)
            is DownloadState.Running -> DownloadState.Paused(s.done, s.total)
            else -> s
        }
        is DownloadEvent.Resume -> when (s) {
            is DownloadState.Paused -> DownloadState.Queued(s.done, s.total, e.waitingForWifi)
            is DownloadState.Failed -> DownloadState.Queued(s.done, s.total, e.waitingForWifi)
            else -> s
        }
        DownloadEvent.Cancel -> when (s) {
            is DownloadState.Queued, is DownloadState.Running, is DownloadState.Paused, is DownloadState.Failed,
            is DownloadState.Verifying -> DownloadState.NotDownloaded
            else -> s
        }
        DownloadEvent.Downloaded -> when (s) {
            is DownloadState.Running, is DownloadState.Queued -> DownloadState.Verifying(totalOf(s))
            else -> s
        }
        DownloadEvent.Verified -> if (s is DownloadState.Verifying) DownloadState.Ready else s
        DownloadEvent.HashMismatch -> if (s is DownloadState.Verifying) DownloadState.Failed(0, s.total, HASH_MISMATCH) else s
        is DownloadEvent.Error -> when (s) {
            is DownloadState.Queued, is DownloadState.Running, is DownloadState.Verifying ->
                DownloadState.Failed(doneOf(s), totalOf(s), e.message)
            else -> s
        }
        DownloadEvent.Delete -> DownloadState.NotDownloaded
    }

    /** Fraction for a progress bar, or null when unknown. */
    fun fraction(s: DownloadState): Float? = when (s) {
        is DownloadState.Running -> frac(s.done, s.total)
        is DownloadState.Paused -> frac(s.done, s.total)
        is DownloadState.Queued -> frac(s.done, s.total)
        is DownloadState.Failed -> frac(s.done, s.total)
        else -> null
    }

    private fun frac(done: Long, total: Long): Float? = if (total <= 0) null else (done.toDouble() / total).toFloat().coerceIn(0f, 1f)

    private fun doneOf(s: DownloadState): Long = when (s) {
        is DownloadState.Queued -> s.done
        is DownloadState.Running -> s.done
        is DownloadState.Paused -> s.done
        is DownloadState.Failed -> s.done
        else -> 0
    }

    private fun totalOf(s: DownloadState): Long = when (s) {
        is DownloadState.Queued -> s.total
        is DownloadState.Running -> s.total
        is DownloadState.Paused -> s.total
        is DownloadState.Failed -> s.total
        is DownloadState.Verifying -> s.total
        else -> 0
    }
}

/** Rules of the model download that do not need Android. */
object DownloadRules {
    /**
     * Hugging Face serves files from huggingface.co and redirects to its CDN hosts (*.hf.co, *.huggingface.co,
     * *.xethub.hf.co). Only those, and only over https, are ever contacted.
     */
    fun allowedUrl(url: String): Boolean {
        val uri = try { java.net.URI(url) } catch (e: Exception) { return false }
        if (uri.scheme?.lowercase() != "https" || uri.rawUserInfo != null) return false
        val host = uri.host?.lowercase() ?: return false
        if (uri.port != -1 && uri.port != 443) return false
        return host == "huggingface.co" || host.endsWith(".huggingface.co") || host == "hf.co" || host.endsWith(".hf.co")
    }

    enum class Action { APPEND, RESTART, COMPLETE, FAIL }

    /**
     * What to do with an answer to a request that asked for `Range: bytes=<partBytes>-`.
     * 206 continues the file; 200 means the server sent the whole file again, so the partial file is replaced;
     * 416 with a complete partial file means there is nothing left to fetch.
     */
    fun onResponse(code: Int, partBytes: Long, total: Long): Action = when {
        code == 206 && partBytes > 0 -> Action.APPEND
        code == 206 -> Action.RESTART
        code == 200 -> Action.RESTART
        code == 416 && partBytes == total -> Action.COMPLETE
        else -> Action.FAIL
    }

    /** Friendly message for an HTTP status of the download. */
    fun message(code: Int): String = when (code) {
        401, 403 -> "Hugging Face refused the download. The model may now require signing in."
        404 -> "The model file is no longer at its published address."
        416 -> "The partial download no longer matches the file. Delete it and download again."
        429 -> "Hugging Face asked to slow down. The download will try again later."
        in 500..599 -> "Hugging Face has a problem right now. The download will try again later."
        else -> "The download failed (error $code)."
    }
}
