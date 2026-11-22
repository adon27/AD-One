package com.adone.app.core.resilience

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.system.exitProcess

/**
 * Keeps AD ONE running when its own code throws.
 *
 *  1. The main thread's message loop is wrapped: an exception thrown while handling a tap, drawing a screen or
 *     in an activity callback is caught instead of ending the process. AD ONE records it and responds in
 *     steps (see [CrashPolicy]): reopen on the home screen, then restart cleanly, then safe mode.
 *  2. Exceptions that escape a background thread or a coroutine are recorded and contained: the action that
 *     failed stops, everything else keeps running, and the user is told that the action did not finish.
 *  3. In safe mode no feature code runs; the user can retry, restore a safety copy or share diagnostics.
 *
 * What this cannot do: survive the system killing the process (memory pressure, force stop), or a fault
 * inside native library code. Those are noticed on the next start ([SelfHeal]) and the repair path runs then.
 */
object CrashGuard {
    private const val PREFS = "resilience"
    private const val KEY_RECENT = "recent_restarts"
    private const val KEY_SAFE_MODE = "safe_mode"
    private const val KEY_SAFE_REASON = "safe_reason"
    private const val KEY_PENDING_NOTICE = "pending_notice"

    private val _notice = MutableStateFlow<RecoveryNotice?>(null)
    val notice: StateFlow<RecoveryNotice?> = _notice
    fun consumeNotice() { _notice.value = null }
    fun post(text: String) { _notice.value = RecoveryNotice(text) }

    /** Route of the screen currently shown; set by the navigation host, used only to label diagnostics. */
    @Volatile var currentRoute: String = "start"

    @Volatile private var installed = false
    @Volatile private var loopGuarded = false
    private lateinit var app: Application
    private lateinit var journal: CrashLog
    private var launcher: (() -> Intent)? = null

    fun log(context: Context): CrashLog = if (::journal.isInitialized) journal else CrashLog.forContext(context)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isSafeMode(context: Context): Boolean = prefs(context).getBoolean(KEY_SAFE_MODE, false)
    fun safeModeReason(context: Context): String = prefs(context).getString(KEY_SAFE_REASON, "") ?: ""

    fun enterSafeMode(context: Context, reason: String) {
        prefs(context).edit().putBoolean(KEY_SAFE_MODE, true).putString(KEY_SAFE_REASON, reason.take(200)).commit()
    }

    fun leaveSafeMode(context: Context) {
        prefs(context).edit().putBoolean(KEY_SAFE_MODE, false).remove(KEY_SAFE_REASON).remove(KEY_RECENT).commit()
    }

    /** Record something AD ONE handled by itself (shown in Settings > Health and diagnostics). */
    fun record(context: Context, error: Throwable, where: String, outcome: String) {
        runCatching { log(context).add(CrashLog.describe(error, where, "handled", outcome)) }
    }

    /** @param relaunch builds the intent that reopens the app's main screen in a fresh task. */
    fun install(application: Application, relaunch: () -> Intent) {
        if (installed) return
        installed = true
        app = application
        journal = CrashLog.forContext(application)
        launcher = relaunch

        // A notice left by the previous process just before it restarted itself.
        runCatching {
            val p = prefs(app)
            p.getString(KEY_PENDING_NOTICE, null)?.let { _notice.value = RecoveryNotice(it); p.edit().remove(KEY_PENDING_NOTICE).apply() }
        }

        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            if (thread === Looper.getMainLooper().thread && !loopGuarded) {
                // The system's own message loop just ended with this exception (very early in start-up, before
                // our loop took over). Handle it and keep the main thread alive by looping here.
                onMainLoopFailure(error)
                guardedLoop()
            } else if (thread === Looper.getMainLooper().thread) {
                // Reported on the main thread while our loop is running: a screen's own coroutine failed, or
                // Compose could not redraw. Compose stops updating that window after such a failure, so the
                // screen is rebuilt exactly as for any other main-thread failure rather than left frozen.
                onMainLoopFailure(error)
            } else {
                // A background thread or background coroutine: nothing else is affected.
                onContained(thread, error)
            }
        }

        // Take over the main thread's message loop once the current start-up message has finished.
        Handler(Looper.getMainLooper()).post { guardedLoop() }
    }

    private fun guardedLoop() {
        loopGuarded = true
        while (true) {
            try {
                Looper.loop()
                return // the looper was asked to quit (never happens for the main thread)
            } catch (t: Throwable) {
                onMainLoopFailure(t)
            }
        }
    }

    private fun friendly(route: String): String = when {
        route.isBlank() || route == "start" || route == "home" -> "the app"
        else -> route.substringBefore('/').substringBefore('?').replace('_', ' ').replaceFirstChar { it.uppercase() }
    }

    private fun inForeground(): Boolean = try {
        ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    } catch (t: Throwable) { false }

    private fun onContained(thread: Thread, error: Throwable) {
        try {
            val where = currentRoute
            val onMain = thread === Looper.getMainLooper().thread
            journal.add(CrashLog.describe(error, where, if (onMain) "action" else "background", "Contained: that action stopped, the app kept running"))
            if (inForeground()) {
                _notice.value = RecoveryNotice(
                    if (error is OutOfMemoryError) "That needed more memory than this phone could give, so it was stopped. Nothing was changed. Try a smaller file."
                    else "Something went wrong in ${friendly(where)}, so that action did not finish. Nothing else was affected."
                )
            }
        } catch (t: Throwable) {
            // The guard itself must never fail.
        }
    }

    private fun onMainLoopFailure(error: Throwable) {
        try {
            val now = System.currentTimeMillis()
            val where = currentRoute
            if (!inForeground()) {
                // Nothing is on screen (an alarm, a boot event, a background service): there is no screen to
                // rebuild. Record it and carry on; the next thing the system asks for is handled normally.
                journal.add(CrashLog.describe(error, where, "background", "Contained while in the background", now))
                return
            }
            val p = prefs(app)
            val recent = (p.getString(KEY_RECENT, "") ?: "").split(',').mapNotNull { it.toLongOrNull() }
            val action = CrashPolicy.decide(recent, now)
            p.edit().putString(KEY_RECENT, (CrashPolicy.prune(recent, now) + now).joinToString(",")).commit()
            currentRoute = "start"
            when (action) {
                CrashPolicy.Action.RECOVER -> {
                    journal.add(CrashLog.describe(error, where, "screen", "Recovered: reopened on the home screen", now))
                    _notice.value = RecoveryNotice("AD ONE hit a problem in ${friendly(where)} and recovered. Your data is safe.")
                    launcher?.invoke()?.let { app.startActivity(it) }
                }
                CrashPolicy.Action.RESTART_PROCESS -> {
                    journal.add(CrashLog.describe(error, where, "screen", "Second failure in a minute: restarted cleanly", now))
                    p.edit().putString(KEY_PENDING_NOTICE, "AD ONE restarted itself after a repeated problem in ${friendly(where)}. Your data is safe.").commit()
                    restartProcess()
                }
                CrashPolicy.Action.SAFE_MODE -> {
                    journal.add(CrashLog.describe(error, where, "screen", "Repeated failure: opened in safe mode", now))
                    enterSafeMode(app, "AD ONE had to recover ${CrashPolicy.LIMIT} times within a minute (last problem in ${friendly(where)}).")
                    restartProcess()
                }
            }
        } catch (t: Throwable) {
            // Last resort: leave a mark so the next start opens in safe mode, then end this process quietly.
            runCatching { enterSafeMode(app, "AD ONE could not recover on its own.") }
            runCatching { restartProcess() }
        }
    }

    /** Ends this process and has the system start a fresh one on the main screen. */
    fun restartProcess() {
        runCatching { launcher?.invoke()?.let { app.startActivity(it) } }
        android.os.Process.killProcess(android.os.Process.myPid())
        exitProcess(10)
    }
}
