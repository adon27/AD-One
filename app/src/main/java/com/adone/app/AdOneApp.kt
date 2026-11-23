package com.adone.app

import android.app.Application
import android.content.Intent
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.adone.app.core.di.AppContainer
import com.adone.app.core.reminders.Notifier
import com.adone.app.core.resilience.CrashGuard
import com.adone.app.core.resilience.DatabaseGuard
import com.adone.app.core.resilience.SelfHeal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class AdOneApp : Application() {
    /** Null only when the app's storage could not be set up at all; the main screen then opens in safe mode. */
    var containerOrNull: AppContainer? = null
        private set
    val container: AppContainer get() = containerOrNull ?: error("AD ONE storage is not available")

    // A failure in one background job never cancels the others (SupervisorJob) and never ends the process (CrashGuard).
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Monotonic time (elapsedRealtime) the app last went to the background; 0 while in the foreground. Drives the app lock. */
    val backgroundedAt = MutableStateFlow(0L)

    override fun onCreate() {
        super.onCreate()
        // First thing: from here on an exception in AD ONE's own code is handled instead of ending the app.
        CrashGuard.install(this) {
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
        val safeMode = CrashGuard.isSafeMode(this)

        // Check the records file before anything opens it; a damaged file is replaced by the newest good safety copy.
        val fileReport = if (safeMode) null else DatabaseGuard.checkBeforeOpen(this)
        when (fileReport?.outcome) {
            DatabaseGuard.Outcome.RESTORED_FROM_COPY ->
                CrashGuard.post("Your records file was damaged, so AD ONE put back its safety copy from ${SelfHeal.stamp(fileReport.restoredFrom ?: 0)}.")
            DatabaseGuard.Outcome.DAMAGED_NO_COPY ->
                CrashGuard.post("Your records file was damaged and there was no safety copy yet. AD ONE started empty and kept the old file aside. Restore your latest backup in Settings.")
            else -> Unit
        }

        try {
            containerOrNull = AppContainer(this)
        } catch (t: Throwable) {
            CrashGuard.record(this, t, "start", "Storage could not be set up: opened in safe mode")
            CrashGuard.enterSafeMode(this, "AD ONE could not set up its storage.")
        }
        runCatching { Notifier.createChannels(this) }.onFailure { CrashGuard.record(this, it, "start", "Notification channels not created") }

        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                backgroundedAt.value = android.os.SystemClock.elapsedRealtime()
                // The vault never stays open while the app is not visible.
                containerOrNull?.vaultSession?.lock()
                // Home-screen widgets show what was just edited.
                com.adone.app.core.widgets.WidgetUpdater.refreshAll(this@AdOneApp)
            }
        })

        // Long-press shortcuts on the app icon.
        appScope.launch { com.adone.app.core.shortcuts.Shortcuts.publish(this@AdOneApp) }

        val c = containerOrNull ?: return
        if (safeMode) return // only the safe-mode screen runs; alarms already set keep firing

        // Features with their own storage feed the briefing, search, "expiring soon" and the widgets through the hub.
        runCatching {
            com.adone.app.core.hub.Hub.register(
                com.adone.app.feature.weather.WeatherHub, com.adone.app.feature.news.NewsHub,
                com.adone.app.feature.bills.BillsHub, com.adone.app.feature.lend.LendHub, com.adone.app.feature.expiry.ExpiryHub,
                com.adone.app.feature.webadmin.WebAdminHub, com.adone.app.feature.snippets.SnippetsHub,
                com.adone.app.feature.worklog.WorklogHub, com.adone.app.feature.clients.ClientsHub, com.adone.app.feature.runbooks.RunbooksHub,
                com.adone.app.feature.faith.FaithHub, com.adone.app.feature.aichat.AiChatHub,
            )
            // On-device Apertus: registers the engine other features can ask, and its memory housekeeping.
            com.adone.app.feature.aichat.AiChat.install(this)
            // "Save to AD ONE" can file shared text as a snippet without the two features knowing each other.
            com.adone.app.feature.capture.data.CaptureSinks.saveSnippet = { ctx, title, text ->
                com.adone.app.feature.snippets.data.SnippetStore.get(ctx).addCaptured(title, text) != null
            }
            // The work log suggests client names from Clients & Servers.
            com.adone.app.feature.worklog.domain.WorklogClientNames.provider =
                com.adone.app.feature.worklog.domain.ClientNameProvider { ctx -> com.adone.app.feature.clients.data.ClientsStore.get(ctx).clientNames() }
        }.onFailure { CrashGuard.record(this, it, "start", "Hub sources not registered") }
        com.adone.app.core.widgets.WidgetUpdater.refreshAll(this)

        // Start-up self-check and repair. Each step is isolated; see SelfHeal.
        appScope.launch {
            val report = SelfHeal.run(
                this@AdOneApp, c.db, fileReport,
                extra = listOf(
                    "Settings" to { c.settings.deviceId(); "Readable" },
                    // Photos left in the temp area by a process that died mid-capture are never needed again.
                    "Temporary files" to { c.fileStore.clearTemp(); c.fileStore.clearShare(); "Cleared" },
                    // Alarms are derived state: rebuild them on every cold start (covers force-stop and updates).
                    "Reminders" to { c.reminderCenter.rescheduleAll(); "Alarms rebuilt from your records" },
                    "Scheduled jobs" to { c.workScheduler.ensureScheduled(); "In place" },
                    // Website monitoring runs only when at least one site is being watched.
                    "Website monitor" to { com.adone.app.feature.webadmin.work.WebAdminMonitor.ensureScheduled(this@AdOneApp); "In place" },
                    // Weekly library updates run only when the reader switched them on.
                    "Reading updates" to { com.adone.app.feature.reading.data.ReadingUpdates.ensureScheduled(this@AdOneApp); "In place" },
                ),
            )
            if (report.steps.any { it.name == "Database opens" && !it.ok }) {
                // Without the database no screen can work: stop here rather than fail screen by screen.
                CrashGuard.enterSafeMode(this@AdOneApp, "AD ONE could not open its records file.")
                if (ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) CrashGuard.restartProcess()
            }
        }

        // Show an active voice recording on the dashboard. Sampled, because the recorder updates 10 times a second.
        appScope.launch {
            com.adone.app.feature.recorder.RecorderService.state
                .map { s -> Triple(s.status, s.title, if (s.status == com.adone.app.feature.recorder.RecorderStatus.PAUSED) s.elapsedMs else s.elapsedMs / 5_000) }
                .distinctUntilChanged()
                .collect {
                    val s = com.adone.app.feature.recorder.RecorderService.state.value
                    com.adone.app.core.live.LiveActivities.publish(
                        "recorder",
                        if (!s.isActive) null else com.adone.app.core.live.LiveActivity(
                            route = "recorder", title = "Voice recording", detail = s.title,
                            startedAt = if (s.status == com.adone.app.feature.recorder.RecorderStatus.RECORDING) System.currentTimeMillis() - s.elapsedMs else null,
                            paused = s.status == com.adone.app.feature.recorder.RecorderStatus.PAUSED, elapsedMs = s.elapsedMs,
                        ),
                    )
                }
        }
    }
}
