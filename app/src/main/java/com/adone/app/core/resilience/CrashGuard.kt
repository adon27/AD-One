package com.adone.app.core.resilience

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** What to do after a failure, decided from how often failures have been happening (pure, unit tested). */
object CrashPolicy {
    const val WINDOW_MS = 60_000L
    const val LIMIT = 3

    enum class Action { RECOVER, RESTART_PROCESS, SAFE_MODE }

    /**
     * [recent] are the wall-clock times of earlier screen failures. The response is graded:
     *  - first failure in a minute: throw the broken screen away and reopen on the home screen, in the same
     *    process, so background work (a recording, a sync) is not interrupted;
     *  - second: something in memory is probably in a bad state, so restart the whole process cleanly;
     *  - third: recovering is not working (the same thing fails again on start). Stop looping and open in
     *    safe mode, where no feature code runs and the user can repair or restore.
     */
    fun decide(recent: List<Long>, now: Long): Action = when (recent.count { now - it in 0..WINDOW_MS } + 1) {
        1 -> Action.RECOVER
        2 -> Action.RESTART_PROCESS
        else -> Action.SAFE_MODE
    }

    fun prune(recent: List<Long>, now: Long): List<Long> = recent.filter { now - it in 0..WINDOW_MS }
}

/** One recorded problem. Kept only on this phone; shared only if the user chooses "Share diagnostics". */
data class CrashEntry(
    val at: Long,
    val where: String,
    val kind: String,
    val error: String,
    val message: String,
    val frames: List<String>,
    val outcome: String,
)

/**
 * Small local journal of failures and repairs (newest first, capped). It never contains record content
 * on purpose: only the error type, a short message, the top stack frames and what AD ONE did about it.
 */
class CrashLog(private val file: File) {
    companion object {
        const val MAX_ENTRIES = 40
        fun forContext(context: Context) = CrashLog(File(File(context.filesDir, "diagnostics").apply { mkdirs() }, "journal.json"))

        fun describe(t: Throwable, where: String, kind: String, outcome: String, now: Long = System.currentTimeMillis()): CrashEntry {
            // Walk to the root cause, guarding against cause cycles.
            var root = t; var guard = 0
            while (root.cause != null && root.cause !== root && guard++ < 10) root = root.cause!!
            val frames = (root.stackTrace.takeIf { it.isNotEmpty() } ?: t.stackTrace).take(12).map { "${it.className}.${it.methodName}:${it.lineNumber}" }
            return CrashEntry(
                at = now, where = where.take(60), kind = kind, error = root.javaClass.name,
                message = (root.message ?: "").replace(Regex("\\s+"), " ").take(200), frames = frames, outcome = outcome,
            )
        }
    }

    @Synchronized fun read(): List<CrashEntry> = try {
        if (!file.isFile) emptyList() else {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val f = o.optJSONArray("frames")
                CrashEntry(
                    o.optLong("at"), o.optString("where"), o.optString("kind"), o.optString("error"), o.optString("message"),
                    if (f == null) emptyList() else (0 until f.length()).map { f.optString(it) }, o.optString("outcome"),
                )
            }
        }
    } catch (e: Exception) {
        // A damaged journal must never be a reason to fail: start a new one.
        runCatching { file.delete() }
        emptyList()
    }

    @Synchronized fun add(entry: CrashEntry) {
        try {
            val all = (listOf(entry) + read()).take(MAX_ENTRIES)
            val arr = JSONArray()
            for (e in all) {
                arr.put(
                    JSONObject().put("at", e.at).put("where", e.where).put("kind", e.kind).put("error", e.error)
                        .put("message", e.message).put("frames", JSONArray(e.frames)).put("outcome", e.outcome)
                )
            }
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(arr.toString())
            if (!tmp.renameTo(file)) { file.writeText(arr.toString()); tmp.delete() }
        } catch (e: Throwable) {
            // Recording a failure must never cause another one.
        }
    }

    @Synchronized fun clear() { runCatching { file.delete() } }

    fun asText(appVersion: String): String = buildString {
        append("AD ONE diagnostics (version ").append(appVersion).append(")\n")
        append("Contains error types and code locations only, no record content.\n\n")
        val entries = read()
        if (entries.isEmpty()) append("No problems recorded.\n")
        for (e in entries) {
            append(java.time.Instant.ofEpochMilli(e.at)).append("  ").append(e.kind).append(" in ").append(e.where.ifBlank { "?" }).append('\n')
            append("  ").append(e.error).append(if (e.message.isNotBlank()) ": ${e.message}" else "").append('\n')
            append("  -> ").append(e.outcome).append('\n')
            e.frames.forEach { append("     at ").append(it).append('\n') }
            append('\n')
        }
    }
}

/** A short, human message about something AD ONE just recovered from. Shown once by the main screen. */
data class RecoveryNotice(val text: String, val at: Long = System.currentTimeMillis())

