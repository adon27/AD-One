package com.adone.app

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.adone.app.core.di.AppContainer
import com.adone.app.core.reminders.Notifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class AdOneApp : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Monotonic time (elapsedRealtime) the app last went to the background; 0 while in the foreground. Drives the app lock. */
    val backgroundedAt = MutableStateFlow(0L)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        Notifier.createChannels(this)

        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                backgroundedAt.value = android.os.SystemClock.elapsedRealtime()
                // The vault never stays open while the app is not visible.
                container.vaultSession.lock()
            }
        })

        appScope.launch {
            container.settings.deviceId()
            // Photos left in the temp area by a process that died mid-capture are never needed again.
            runCatching { container.fileStore.clearTemp(); container.fileStore.clearShare() }
            // Alarms are derived state: rebuild them on every cold start (covers force-stop and updates).
            container.reminderCenter.rescheduleAll()
            container.workScheduler.ensureScheduled()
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
