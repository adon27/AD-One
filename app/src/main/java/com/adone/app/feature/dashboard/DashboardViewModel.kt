package com.adone.app.feature.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.CalendarEvent
import com.adone.app.core.database.entity.MetricType
import com.adone.app.core.database.entity.Reminder
import com.adone.app.core.database.entity.TaskItem
import com.adone.app.core.database.entity.TxType
import com.adone.app.core.di.AppContainer
import com.adone.app.core.live.LiveActivities
import com.adone.app.core.live.LiveActivity
import com.adone.app.core.reminders.Recur
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.Dates
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import java.time.YearMonth

data class TodayEvent(val title: String, val startMillis: Long, val allDay: Boolean)

data class DashboardState(
    val loading: Boolean = true,
    val today: Long = Dates.today(),
    val dueTasks: List<TaskItem> = emptyList(),
    val overdueTasks: Int = 0,
    val events: List<TodayEvent> = emptyList(),
    val habitsScheduled: Int = 0,
    val habitsDone: Int = 0,
    val waterMl: Int = 0,
    val waterGoalMl: Int = 0,
    val monthIncomeMinor: Long = 0,
    val monthExpenseMinor: Long = 0,
    val reminders: List<Reminder> = emptyList(),
    val alerts: List<DashboardAlert> = emptyList(),
) {
    /** True when the user has not entered anything yet: the dashboard then explains how to start. */
    val isEmpty: Boolean
        get() = dueTasks.isEmpty() && events.isEmpty() && habitsScheduled == 0 && waterMl == 0 &&
            monthIncomeMinor == 0L && monthExpenseMinor == 0L && reminders.isEmpty() && alerts.isEmpty()
}

data class DashboardAlert(val route: String, val text: String, val urgent: Boolean = false)

private data class TodayPart(
    val tasks: List<TaskItem>, val events: List<TodayEvent>, val habitsScheduled: Int, val habitsDone: Int, val waterMl: Int,
)
private data class MoneyPart(val income: Long, val expense: Long, val reminders: List<Reminder>)

/** Read-only aggregation across modules. Recomputed live from Room flows; nothing is cached or duplicated. */
@OptIn(ExperimentalCoroutinesApi::class)
class DashboardViewModel(private val c: AppContainer) : ViewModel() {
    private val day = MutableStateFlow(Dates.today())

    /** Called on every resume so the dashboard rolls over at midnight. */
    fun refreshDay() { day.value = Dates.today() }

    private fun todayPart(today: Long): Flow<TodayPart> {
        val db = c.db
        val from = Dates.startOfDayMillis(today)
        val to = Dates.startOfDayMillis(today + 1)
        val events: Flow<List<TodayEvent>> = combine(
            db.eventDao().observeBetween(from, to), db.eventDao().observeRecurringBefore(to),
        ) { single, recurring ->
            val out = single.map { TodayEvent(it.title, maxOf(it.startMillis, from), it.allDay) }.toMutableList()
            for (e: CalendarEvent in recurring) {
                Recur.occurrencesBetween(e.startMillis, e.recurrence, from, to).forEach { out += TodayEvent(e.title, it, e.allDay) }
            }
            out.sortedBy { it.startMillis }
        }
        val habits = combine(db.habitDao().observeAll(), db.habitCheckinDao().observeForDate(today)) { habits, checkins ->
            val bit = Dates.dayBit(today)
            val scheduled = habits.filter { !it.archived && (it.daysMask shr bit) and 1 == 1 }
            val counts = checkins.associate { it.habitId to it.count }
            scheduled.size to scheduled.count { (counts[it.id] ?: 0) >= it.targetPerDay }
        }
        return combine(
            db.taskDao().observeOpenDueThrough(today), events, habits,
            db.healthMetricDao().observeSumForDate(MetricType.WATER, today),
        ) { tasks, ev, h, water -> TodayPart(tasks, ev, h.first, h.second, water.toInt()) }
    }

    private fun moneyPart(today: Long): Flow<MoneyPart> {
        val ym = YearMonth.from(Dates.date(today))
        val tx = c.db.transactionDao()
        return combine(
            tx.observeSum(TxType.INCOME, Dates.monthStart(ym), Dates.monthEnd(ym)),
            tx.observeSum(TxType.EXPENSE, Dates.monthStart(ym), Dates.monthEnd(ym)),
            c.db.reminderDao().observePending(),
        ) { income, expense, reminders -> MoneyPart(income, expense, reminders.take(4)) }
    }

    private fun alertsPart(today: Long): Flow<List<DashboardAlert>> {
        val db = c.db
        val a = combine(
            db.summaryDao().observeLowStockCount(), db.flashcardDao().observeDueCount(today),
            db.choreDao().observeDueThrough(today), db.vehicleDocDao().observeAll(),
        ) { lowStock, cards, chores, docs ->
            buildList {
                val expiring = docs.filter { it.expiryDate <= today + 30 }
                val expired = expiring.count { it.expiryDate < today }
                if (expired > 0) add(DashboardAlert("vehicle", "$expired vehicle document${s(expired)} expired", urgent = true))
                if (expiring.size - expired > 0) add(DashboardAlert("vehicle", "${expiring.size - expired} vehicle document${s(expiring.size - expired)} expiring within 30 days"))
                if (chores.isNotEmpty()) add(DashboardAlert("shopping", "${chores.size} home chore${s(chores.size)} due"))
                if (lowStock > 0) add(DashboardAlert("shopping", "$lowStock inventory item${s(lowStock)} low on stock"))
                if (cards > 0) add(DashboardAlert("knowledge", "$cards flashcard${s(cards)} to review"))
            }
        }
        return combine(a, db.safetyCheckinDao().observeAll(), db.inboxItemDao().observeOpenCount()) { base, checkins, inbox ->
            buildList {
                checkins.firstOrNull { it.status == "MISSED" && it.deadlineAt > System.currentTimeMillis() - 86_400_000L }
                    ?.let { add(DashboardAlert("safety", "Missed safety check-in: ${it.label}", urgent = true)) }
                checkins.firstOrNull { it.status == "ACTIVE" }
                    ?.let { add(DashboardAlert("safety", "Safety check-in active until ${Dates.formatTimeOf(it.deadlineAt)}")) }
                addAll(base)
                if (inbox > 0) add(DashboardAlert("assistant", "$inbox item${s(inbox)} in your inbox"))
            }
        }
    }

    private fun s(n: Int) = if (n == 1) "" else "s"

    /**
     * Everything that is in progress right now: an active focus session and safety check-in (derived from
     * their database rows, so they survive process death) plus anything published in memory (voice recording).
     */
    val running: StateFlow<List<LiveActivity>> = combine(
        c.db.focusSessionDao().observeAll(), c.db.safetyCheckinDao().observeActive(), LiveActivities.items,
    ) { sessions, checkins, live ->
        val now = System.currentTimeMillis()
        buildList {
            sessions.firstOrNull { !it.completed && it.actualMinutes == 0 && it.startedAt + it.plannedMinutes * 60_000L > now }?.let {
                add(LiveActivity("wellbeing", "Focus session", it.label.ifBlank { "${it.plannedMinutes} min" }, startedAt = it.startedAt, endsAt = it.startedAt + it.plannedMinutes * 60_000L))
            }
            checkins.firstOrNull { it.deadlineAt > now }?.let {
                add(LiveActivity("safety", "Safety check-in", it.label, startedAt = it.startedAt, endsAt = it.deadlineAt))
            }
            addAll(live.values)
        }
    }.stateInVm(viewModelScope, emptyList())

    val state: StateFlow<DashboardState> = day.flatMapLatest { today ->
        combine(todayPart(today), moneyPart(today), alertsPart(today), c.settings.settings) { t, m, alerts, settings ->
            DashboardState(
                loading = false,
                today = today,
                dueTasks = t.tasks,
                overdueTasks = t.tasks.count { (it.dueDate ?: today) < today },
                events = t.events,
                habitsScheduled = t.habitsScheduled,
                habitsDone = t.habitsDone,
                waterMl = t.waterMl,
                waterGoalMl = settings.waterGoalMl,
                monthIncomeMinor = m.income,
                monthExpenseMinor = m.expense,
                reminders = m.reminders,
                alerts = alerts,
            )
        }
    }.stateInVm(viewModelScope, DashboardState())
}
