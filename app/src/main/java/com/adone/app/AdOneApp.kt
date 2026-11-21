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
            runCatching { container.fileStore.clearTemp() }
            // Alarms are derived state: rebuild them on every cold start (covers force-stop and updates).
            container.reminderCenter.rescheduleAll()
            container.workScheduler.ensureScheduled()
        }
    }
}
