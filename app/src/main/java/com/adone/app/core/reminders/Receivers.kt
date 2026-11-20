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

private fun BroadcastReceiver.async(block: suspend () -> Unit) {
    val pending = goAsync()
    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
        try {
            // A receiver has roughly 10 s; never hold the broadcast longer than that.
            withTimeoutOrNull(9_000) { block() }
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
        val center = (context.applicationContext as AdOneApp).container.reminderCenter
        when (intent.action) {
            ACTION_FIRE -> async { center.onAlarm(id) }
            Notifier.ACTION_SNOOZE -> async { center.snooze(id) }
            Notifier.ACTION_DONE -> async { center.setDone(id, true) }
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
                val app = context.applicationContext as AdOneApp
                async {
                    app.container.reminderCenter.rescheduleAll()
                    app.container.workScheduler.ensureScheduled()
                }
            }
        }
    }
}
