package com.adone.app.core.widgets

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import com.adone.app.AdOneApp
import com.adone.app.R
import com.adone.app.core.database.entity.TxType
import com.adone.app.core.di.AppContainer
import com.adone.app.core.hub.Hub
import com.adone.app.core.resilience.CrashGuard
import com.adone.app.core.shortcuts.Shortcuts
import com.adone.app.core.ui.Routes
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Money
import com.adone.app.feature.habits.data.HabitsRepository
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.YearMonth

/** The four live widgets. */
enum class WidgetKind(val provider: Class<*>) {
    AGENDA(AgendaWidget::class.java),
    MONEY(MoneyWidget::class.java),
    HABITS(HabitsWidget::class.java),
    QUICK_ADD(QuickAddWidget::class.java),
}

/**
 * Draws the home-screen widgets. [refreshAll] is the one call the rest of the app needs: call it after anything
 * that changes tasks, events, money, bills or habits, and when the app goes to the background.
 *
 * Nothing here throws: a widget that cannot be drawn is left as it was and the problem is recorded.
 */
object WidgetUpdater {
    const val ACTION_REFRESH = "com.adone.app.action.WIDGETS_REFRESH"
    const val ACTION_HABIT_TAP = "com.adone.app.action.WIDGET_HABIT_TAP"
    const val ACTION_QUICK_CAPTURE = "com.adone.app.action.QUICK_CAPTURE"
    const val EXTRA_HABIT_ID = "habit_id"
    const val EXTRA_KIND = "kind"

    /** A broadcast receiver has about ten seconds; stay well inside it. */
    private const val WORK_TIMEOUT_MS = 8_000L

    // Request codes. 100-107 belong to the shortcuts widget.
    private const val RC_AGENDA_HEADER = 200
    private const val RC_AGENDA_ROW = 201
    private const val RC_AGENDA_EMPTY = 202
    private const val RC_MONEY = 210
    private const val RC_HABITS = 220
    private const val RC_HABIT_ROW = 230 // + row index (0..5)
    private const val RC_QUICK = 240 // + button index (0..3)
    private const val RC_NEXT_DAY = 250

    private const val COLOR_TEXT = 0xFFFFFFFF.toInt()
    private const val COLOR_DIM = 0xFF9FB0C3.toInt()
    private const val COLOR_ALERT = 0xFFFF9F0A.toInt()
    private const val COLOR_DONE = 0xFF30D158.toInt()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> })

    /** Redraws every AD ONE widget on the home screen. Returns at once; the work runs in the background. Never throws. */
    fun refreshAll(context: Context) {
        try {
            val app = context.applicationContext
            scope.launch { guarded(app) { refreshAllNow(app) } }
        } catch (t: Throwable) {
            note(context, t)
        }
    }

    /** As [refreshAll], but returns when the widgets have been redrawn. Never throws. */
    suspend fun refreshAllNow(context: Context) {
        val app = context.applicationContext
        for (kind in WidgetKind.values()) refreshNow(app, kind)
        scheduleNextDay(app)
    }

    /** Redraws all placed widgets of one kind. Never throws. */
    suspend fun refreshNow(context: Context, kind: WidgetKind) {
        try {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, kind.provider)) ?: return
            if (ids.isEmpty()) return
            when (kind) {
                WidgetKind.AGENDA -> renderAgenda(context, manager, ids)
                WidgetKind.MONEY -> renderMoney(context, manager, ids)
                WidgetKind.HABITS -> renderHabits(context, manager, ids)
                WidgetKind.QUICK_ADD -> renderQuickAdd(context, manager, ids)
            }
        } catch (t: Throwable) {
            note(context, t)
        }
    }

    /**
     * Runs [block] for a broadcast that is still being delivered: the receiver is kept alive until the work is
     * done (or the time limit passes) and is always released.
     */
    internal fun fromBroadcast(context: Context, pending: BroadcastReceiver.PendingResult?, block: suspend (Context) -> Unit) {
        val app = context.applicationContext
        try {
            scope.launch {
                try {
                    guarded(app) { block(app) }
                } finally {
                    runCatching { pending?.finish() }
                }
            }
        } catch (t: Throwable) {
            runCatching { pending?.finish() }
            note(context, t)
        }
    }

    private suspend fun guarded(context: Context, block: suspend () -> Unit) {
        try {
            withTimeoutOrNull(WORK_TIMEOUT_MS) { block() }
        } catch (t: Throwable) {
            note(context, t)
        }
    }

    internal fun note(context: Context, error: Throwable) {
        runCatching { CrashGuard.record(context, error, "widget", "Widget update skipped") }
    }

    // ───────────────────────── State ─────────────────────────

    internal fun container(context: Context): AppContainer? = (context.applicationContext as? AdOneApp)?.containerOrNull

    /** Decides whether records may be shown. The database is not touched unless the answer is READY. */
    internal suspend fun state(context: Context): WidgetState {
        val safe = runCatching { CrashGuard.isSafeMode(context) }.getOrDefault(true)
        if (safe) return WidgetState.SAFE_MODE
        val c = container(context) ?: return WidgetState.NO_STORAGE
        // If the setting cannot be read, assume the lock is on rather than show records by mistake.
        val lock = runCatching { c.settings.current().appLockEnabled }.getOrDefault(true)
        return WidgetLogic.state(safeMode = false, hasStorage = true, appLockOn = lock)
    }

    private fun message(context: Context, state: WidgetState): String = context.getString(
        when (state) {
            WidgetState.LOCKED -> R.string.widget_msg_locked
            WidgetState.SAFE_MODE -> R.string.widget_msg_safe_mode
            WidgetState.NO_STORAGE -> R.string.widget_msg_unavailable
            WidgetState.READY -> R.string.widget_msg_open
        }
    )

    private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    private fun open(context: Context, requestCode: Int, route: String): PendingIntent =
        PendingIntent.getActivity(context, requestCode, Shortcuts.openIntent(context, route), FLAGS)

    // ───────────────────────── Agenda ─────────────────────────

    /** Rows for the agenda list; empty when records may not be shown. Called by [AgendaWidgetService]. */
    internal suspend fun agendaRows(context: Context): List<AgendaRow> {
        if (state(context) != WidgetState.READY) return emptyList()
        val c = container(context) ?: return emptyList()
        val today = Dates.today()
        val start = Dates.startOfDayMillis(today)
        val mid = Dates.startOfDayMillis(today + 1)
        val end = Dates.startOfDayMillis(today + 2)
        val events = c.db.eventDao()
        val recurring = events.observeRecurringBefore(end).first()
        val todayEvents = WidgetLogic.occurrences(events.observeBetween(start, mid).first(), recurring, start, mid)
        val tomorrowEvents = WidgetLogic.occurrences(events.observeBetween(mid, end).first(), recurring, mid, end)
        val tasks = c.db.taskDao().observeOpenDueThrough(today + 1).first()
        return WidgetLogic.agendaRows(today, todayEvents, tomorrowEvents, tasks)
    }

    internal fun agendaRowView(context: Context, row: AgendaRow?): RemoteViews {
        if (row == null || row.kind == AgendaRow.Kind.SECTION) {
            return RemoteViews(context.packageName, R.layout.widget_agenda_section).apply {
                setTextViewText(R.id.agenda_section_text, row?.title ?: "")
                setOnClickFillInIntent(R.id.agenda_section_text, Intent())
            }
        }
        return RemoteViews(context.packageName, R.layout.widget_agenda_row).apply {
            setTextViewText(R.id.agenda_row_lead, row.lead)
            setTextViewText(R.id.agenda_row_title, row.title)
            setTextColor(R.id.agenda_row_lead, if (row.alert) COLOR_ALERT else COLOR_DIM)
            // The list's template opens the calendar; the fill-in adds nothing (the template cannot be changed).
            setOnClickFillInIntent(R.id.agenda_row, Intent())
        }
    }

    @Suppress("DEPRECATION") // RemoteViewsService collections: the non-deprecated API needs every row built up front.
    private suspend fun renderAgenda(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val state = state(context)
        val today = Dates.today()
        for (id in ids) {
            val adapter = Intent(context, AgendaWidgetService::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            // Each widget needs its own intent, otherwise the system reuses one list for all of them.
            adapter.data = Uri.parse(adapter.toUri(Intent.URI_INTENT_SCHEME))
            val views = RemoteViews(context.packageName, R.layout.widget_agenda)
            views.setTextViewText(R.id.agenda_date, Dates.formatDay(today))
            views.setOnClickPendingIntent(R.id.agenda_header, open(context, RC_AGENDA_HEADER, Routes.CALENDAR))
            views.setRemoteAdapter(R.id.agenda_list, adapter)
            views.setEmptyView(R.id.agenda_list, R.id.agenda_empty)
            views.setTextViewText(
                R.id.agenda_empty,
                if (state == WidgetState.READY) context.getString(R.string.widget_agenda_empty) else message(context, state),
            )
            views.setOnClickPendingIntent(R.id.agenda_empty, open(context, RC_AGENDA_EMPTY, Routes.CALENDAR))
            views.setPendingIntentTemplate(R.id.agenda_list, open(context, RC_AGENDA_ROW, Routes.CALENDAR))
            manager.updateAppWidget(id, views)
        }
        manager.notifyAppWidgetViewDataChanged(ids, R.id.agenda_list)
    }

    // ───────────────────────── Money ─────────────────────────

    private suspend fun renderMoney(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val state = state(context)
        val views = RemoteViews(context.packageName, R.layout.widget_money)
        views.setOnClickPendingIntent(R.id.money_root, open(context, RC_MONEY, Routes.FINANCE))
        val c = if (state == WidgetState.READY) container(context) else null
        if (c == null) {
            views.setViewVisibility(R.id.money_body, View.GONE)
            views.setViewVisibility(R.id.money_message, View.VISIBLE)
            views.setTextViewText(R.id.money_message, message(context, if (state == WidgetState.READY) WidgetState.NO_STORAGE else state))
        } else {
            val today = Dates.today()
            val month = YearMonth.from(Dates.date(today))
            val symbol = c.settings.current().currencySymbol
            val tx = c.db.transactionDao()
            val spentMonth = tx.observeSum(TxType.EXPENSE, Dates.monthStart(month), Dates.monthEnd(month)).first()
            val spentToday = tx.observeSum(TxType.EXPENSE, today, today).first()
            // Bills are optional: without them the spending is still shown.
            val bill = runCatching {
                WidgetLogic.nextBill(Hub.due(c, 0, Dates.startOfDayMillis(today + WidgetLogic.BILL_LOOKAHEAD_DAYS)))
            }.getOrNull()

            views.setViewVisibility(R.id.money_body, View.VISIBLE)
            views.setViewVisibility(R.id.money_message, View.GONE)
            views.setTextViewText(R.id.money_month_label, context.getString(R.string.widget_money_month, Dates.formatMonth(month)))
            views.setTextViewText(R.id.money_month, Money.format(spentMonth, symbol))
            views.setTextViewText(R.id.money_today, Money.format(spentToday, symbol))
            if (bill == null) {
                views.setTextViewText(R.id.money_bill, context.getString(R.string.widget_money_no_bill))
                views.setTextColor(R.id.money_bill, COLOR_DIM)
            } else {
                val dueDay = Dates.epochDayOf(bill.dueAt)
                views.setTextViewText(R.id.money_bill, WidgetLogic.billLine(bill.title, bill.amountMinor, dueDay, today, symbol))
                views.setTextColor(R.id.money_bill, if (WidgetLogic.isOverdue(dueDay, today)) COLOR_ALERT else COLOR_TEXT)
            }
        }
        ids.forEach { manager.updateAppWidget(it, views) }
    }

    // ───────────────────────── Habits ─────────────────────────

    private val habitCells = intArrayOf(R.id.habit_1, R.id.habit_2, R.id.habit_3, R.id.habit_4, R.id.habit_5, R.id.habit_6)

    private suspend fun renderHabits(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val state = state(context)
        val c = if (state == WidgetState.READY) container(context) else null
        val today = Dates.today()
        val rows = if (c == null) emptyList() else
            WidgetLogic.habitRows(c.db.habitDao().getAll(), c.db.habitCheckinDao().observeForDate(today).first(), today)
        for (id in ids) {
            val views = RemoteViews(context.packageName, R.layout.widget_habits)
            views.setOnClickPendingIntent(R.id.habits_root, open(context, RC_HABITS, Routes.HABITS))
            habitCells.forEach { views.setViewVisibility(it, View.GONE) }
            if (c == null || rows.isEmpty()) {
                views.setTextViewText(R.id.habits_summary, "")
                views.setViewVisibility(R.id.habits_more, View.GONE)
                views.setViewVisibility(R.id.habits_message, View.VISIBLE)
                views.setTextViewText(
                    R.id.habits_message,
                    when {
                        c != null -> context.getString(R.string.widget_habits_empty)
                        state == WidgetState.READY -> message(context, WidgetState.NO_STORAGE)
                        else -> message(context, state)
                    },
                )
            } else {
                val height = runCatching { manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) }.getOrDefault(0)
                val shown = rows.take(WidgetLogic.habitRowCount(height).coerceAtMost(habitCells.size))
                views.setViewVisibility(R.id.habits_message, View.GONE)
                views.setTextViewText(R.id.habits_summary, WidgetLogic.habitSummary(rows))
                shown.forEachIndexed { i, row ->
                    views.setViewVisibility(habitCells[i], View.VISIBLE)
                    views.setTextViewText(habitCells[i], row.label)
                    views.setTextColor(habitCells[i], if (row.done) COLOR_DONE else COLOR_TEXT)
                    views.setContentDescription(
                        habitCells[i],
                        context.getString(if (row.done) R.string.widget_habit_done_desc else R.string.widget_habit_open_desc, row.name),
                    )
                    views.setOnClickPendingIntent(habitCells[i], habitTap(context, RC_HABIT_ROW + i, row.id))
                }
                val more = WidgetLogic.moreLabel(rows.size, shown.size)
                views.setViewVisibility(R.id.habits_more, if (more.isEmpty()) View.GONE else View.VISIBLE)
                views.setTextViewText(R.id.habits_more, more)
            }
            manager.updateAppWidget(id, views)
        }
    }

    private fun habitTap(context: Context, requestCode: Int, habitId: String): PendingIntent =
        PendingIntent.getBroadcast(
            context, requestCode,
            Intent(context, WidgetActionReceiver::class.java).setAction(ACTION_HABIT_TAP).putExtra(EXTRA_HABIT_ID, habitId),
            FLAGS,
        )

    /**
     * One tap on a habit line: counts it once more for today, exactly as a tap in the app does (a habit that is
     * already done goes back to not done, so a mistaken tap can be undone). Does nothing unless records may be shown.
     */
    internal suspend fun tapHabit(context: Context, habitId: String) {
        if (habitId.isBlank() || state(context) != WidgetState.READY) return
        val c = container(context) ?: return
        val habit = c.db.habitDao().get(habitId) ?: return
        val today = Dates.today()
        if (habit.archived || (habit.daysMask shr Dates.dayBit(today)) and 1 != 1) return
        HabitsRepository(c).tap(habit, today)
    }

    // ───────────────────────── Quick add ─────────────────────────

    private val quickCells = listOf(
        Triple(R.id.quick_task, "task", R.string.widget_quick_task_desc),
        Triple(R.id.quick_expense, "expense", R.string.widget_quick_expense_desc),
        Triple(R.id.quick_note, "note", R.string.widget_quick_note_desc),
        Triple(R.id.quick_voice, "voice", R.string.widget_quick_voice_desc),
    )

    /** Needs no records, so it is drawn the same in every state; the capture screen does its own checks. */
    internal fun renderQuickAdd(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val views = RemoteViews(context.packageName, R.layout.widget_quick_add)
        quickCells.forEachIndexed { i, (viewId, kind, description) ->
            val intent = Intent(ACTION_QUICK_CAPTURE)
                .setPackage(context.packageName)
                .putExtra(EXTRA_KIND, kind)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            // The four intents differ only in an extra, so the request code is what keeps them apart.
            views.setOnClickPendingIntent(viewId, PendingIntent.getActivity(context, RC_QUICK + i, intent, FLAGS))
            views.setContentDescription(viewId, context.getString(description))
        }
        ids.forEach { manager.updateAppWidget(it, views) }
    }

    // ───────────────────────── Day change ─────────────────────────

    private fun anyPlaced(context: Context): Boolean {
        val manager = AppWidgetManager.getInstance(context) ?: return false
        return WidgetKind.values().any { it != WidgetKind.QUICK_ADD && manager.getAppWidgetIds(ComponentName(context, it.provider)).isNotEmpty() }
    }

    /**
     * Asks for one redraw just after midnight so "today" is right in the morning. An ordinary (inexact) alarm:
     * it needs no permission and does not wake the phone; the half-hourly update covers anything it misses.
     */
    internal fun scheduleNextDay(context: Context) {
        try {
            val alarms = context.getSystemService(AlarmManager::class.java) ?: return
            val pending = PendingIntent.getBroadcast(
                context, RC_NEXT_DAY, Intent(context, WidgetActionReceiver::class.java).setAction(ACTION_REFRESH), FLAGS,
            )
            if (anyPlaced(context)) alarms.set(AlarmManager.RTC, Dates.startOfDayMillis(Dates.today() + 1) + 5_000L, pending)
            else alarms.cancel(pending)
        } catch (t: Throwable) {
            note(context, t)
        }
    }
}
