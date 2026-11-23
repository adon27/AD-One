package com.adone.app.core.widgets

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.adone.app.R
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Shared behaviour of the live widgets: every callback is guarded (a widget must never take the app's process
 * down) and the drawing happens off the main thread while the broadcast is kept alive.
 */
abstract class LiveWidget(private val kind: WidgetKind) : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        try {
            super.onReceive(context, intent)
        } catch (t: Throwable) {
            WidgetUpdater.note(context, t)
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = redraw(context)

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = redraw(context)

    override fun onEnabled(context: Context) = WidgetUpdater.scheduleNextDay(context)

    override fun onDisabled(context: Context) = WidgetUpdater.scheduleNextDay(context)

    private fun redraw(context: Context) {
        val pending = try { goAsync() } catch (t: Throwable) { null }
        WidgetUpdater.fromBroadcast(context, pending) { app ->
            WidgetUpdater.refreshNow(app, kind)
            WidgetUpdater.scheduleNextDay(app)
        }
    }
}

/** Today's events and the tasks that are due, in a list that scrolls. */
class AgendaWidget : LiveWidget(WidgetKind.AGENDA)

/** Spent this month, spent today and the next bill. */
class MoneyWidget : LiveWidget(WidgetKind.MONEY)

/** Today's habits; a tap on a habit counts it. */
class HabitsWidget : LiveWidget(WidgetKind.HABITS)

/** Four buttons: new task, expense, note or voice note. Shows no records. */
class QuickAddWidget : LiveWidget(WidgetKind.QUICK_ADD)

/**
 * Not exported: reached only by AD ONE's own PendingIntents (a tap on a habit, the redraw after midnight) and by
 * the system (start-up, app update, clock, time zone or date change).
 */
class WidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        try {
            val action = intent.action ?: return
            val habitId = if (action == WidgetUpdater.ACTION_HABIT_TAP) intent.getStringExtra(WidgetUpdater.EXTRA_HABIT_ID) else null
            val pending = try { goAsync() } catch (t: Throwable) { null }
            WidgetUpdater.fromBroadcast(context, pending) { app ->
                if (habitId != null) {
                    try {
                        WidgetUpdater.tapHabit(app, habitId)
                    } catch (t: Throwable) {
                        WidgetUpdater.note(app, t)
                    }
                    WidgetUpdater.refreshNow(app, WidgetKind.HABITS)
                } else {
                    WidgetUpdater.refreshAllNow(app)
                }
            }
        } catch (t: Throwable) {
            WidgetUpdater.note(context, t)
        }
    }
}

/** Supplies the rows of the agenda list. Only the system can bind to it (BIND_REMOTEVIEWS in the manifest). */
class AgendaWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = AgendaFactory(applicationContext)
}

private class AgendaFactory(private val context: Context) : RemoteViewsService.RemoteViewsFactory {
    @Volatile private var rows: List<AgendaRow> = emptyList()

    override fun onCreate() = Unit

    /** Called on a background thread by the system, so waiting for the database here is allowed. */
    override fun onDataSetChanged() {
        rows = try {
            runBlocking { withTimeoutOrNull(8_000L) { WidgetUpdater.agendaRows(context) } } ?: emptyList()
        } catch (t: Throwable) {
            WidgetUpdater.note(context, t)
            emptyList()
        }
    }

    override fun onDestroy() { rows = emptyList() }

    override fun getCount(): Int = rows.size

    override fun getViewAt(position: Int): RemoteViews = try {
        WidgetUpdater.agendaRowView(context, rows.getOrNull(position))
    } catch (t: Throwable) {
        WidgetUpdater.note(context, t)
        RemoteViews(context.packageName, R.layout.widget_agenda_section)
    }

    override fun getLoadingView(): RemoteViews? = null

    override fun getViewTypeCount(): Int = 2

    override fun getItemId(position: Int): Long = position.toLong()

    override fun hasStableIds(): Boolean = false
}
