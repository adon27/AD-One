package com.adone.app.core.reminders

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.adone.app.MainActivity
import com.adone.app.R

/** Notification channels and posting. Never puts vault or journal content into a notification. */
object Notifier {
    const val CH_REMINDERS = "reminders"
    const val CH_BRIEFING = "briefing"
    const val CH_SAFETY = "safety"
    const val CH_STATUS = "status"

    const val EXTRA_ROUTE = "adone.route"
    const val ACTION_SNOOZE = "com.adone.app.action.SNOOZE"
    const val ACTION_DONE = "com.adone.app.action.DONE"
    const val EXTRA_REMINDER_ID = "adone.reminderId"

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannels(
            listOf(
                NotificationChannel(CH_REMINDERS, "Reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Reminders from tasks, events, habits and other modules"
                },
                NotificationChannel(CH_BRIEFING, "Daily briefing", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "A once-a-day summary of what is due"
                },
                NotificationChannel(CH_SAFETY, "Safety alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Missed safety check-ins"
                },
                NotificationChannel(CH_STATUS, "Backup and sync", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Problems with automatic backup or sync"
                },
            )
        )
    }

    fun canPost(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    private fun openAppIntent(context: Context, route: String?, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (route != null) putExtra(EXTRA_ROUTE, route)
        }
        return PendingIntent.getActivity(
            context, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun actionIntent(context: Context, action: String, reminderId: String): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            this.action = action
            putExtra(EXTRA_REMINDER_ID, reminderId)
        }
        return PendingIntent.getBroadcast(
            context, (action + reminderId).hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /** Posts a notification. Returns false when the user has not granted notification permission. */
    fun post(
        context: Context,
        channel: String,
        notificationId: Int,
        title: String,
        text: String,
        route: String? = null,
        reminderIdForActions: String? = null,
    ): Boolean {
        if (!canPost(context)) return false
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_adone)
            .setColor(0xFF0A84FF.toInt())
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            // On a locked phone show only a generic line; details appear after unlocking.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(context, channel)
                    .setSmallIcon(R.drawable.ic_stat_adone)
                    .setColor(0xFF0A84FF.toInt())
                    .setContentTitle("AD ONE")
                    .setContentText(if (channel == CH_SAFETY) "Safety alert" else if (channel == CH_BRIEFING) "Daily briefing" else "Reminder")
                    .build()
            )
            .setContentIntent(openAppIntent(context, route, notificationId))
            .setPriority(
                if (channel == CH_REMINDERS || channel == CH_SAFETY) NotificationCompat.PRIORITY_HIGH
                else NotificationCompat.PRIORITY_DEFAULT
            )
            .setCategory(
                if (channel == CH_SAFETY) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER
            )
        if (reminderIdForActions != null) {
            builder.addAction(0, "Snooze 10 min", actionIntent(context, ACTION_SNOOZE, reminderIdForActions))
        }
        return try {
            NotificationManagerCompat.from(context).notify(notificationId, builder.build())
            true
        } catch (e: SecurityException) {
            false
        }
    }

    fun cancel(context: Context, notificationId: Int) {
        NotificationManagerCompat.from(context).cancel(notificationId)
    }
}
