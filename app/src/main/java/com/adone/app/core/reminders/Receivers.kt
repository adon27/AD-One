package com.adone.app.core.reminders

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.adone.app.AdOneApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private fun BroadcastReceiver.async(context: Context, block: suspend () -> Unit) {
    val pending = goAsync()
    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
        try {
            // A receiver has roughly 10 s; never hold the broadcast longer than that.
            withTimeoutOrNull(9_000) { block() }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            // A reminder that cannot be handled right now must not take the process down; alarms are rebuilt on the next start.
            runCatching { com.adone.app.core.resilience.CrashGuard.record(context, t, "reminders", "Contained in a reminder event") }
        } finally {
            pending.finish()
        }
    }
}

/** Fires reminders and handles the notification actions. Not exported. */
class AlarmReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_FIRE = "com.adone.app.action.FIRE"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(Notifier.EXTRA_REMINDER_ID) ?: return
        val center = (context.applicationContext as? AdOneApp)?.containerOrNull?.reminderCenter ?: return
        when (intent.action) {
            ACTION_FIRE -> async(context) { center.onAlarm(id) }
            Notifier.ACTION_SNOOZE -> async(context) { center.snooze(id) }
            Notifier.ACTION_DONE -> async(context) { center.setDone(id, true) }
        }
    }
}

/** Alarms do not survive a reboot, an app update or a clock change: rebuild them from the database. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> {
                val c = (context.applicationContext as? AdOneApp)?.containerOrNull ?: return
                async(context) {
                    c.reminderCenter.rescheduleAll()
                    c.workScheduler.ensureScheduled()
                }
            }
        }
    }
}
