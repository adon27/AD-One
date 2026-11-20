package com.adone.app.feature.calendar.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.CalendarEvent
import com.adone.app.core.database.entity.Recurrence
import com.adone.app.core.database.entity.TaskItem
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Validate
import com.adone.app.feature.calendar.data.CalendarRepository
import com.adone.app.feature.calendar.domain.CalendarLogic
import com.adone.app.feature.calendar.domain.TaskRules
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** One occurrence of an event, with the event it belongs to. */
data class EventOccurrence(val event: CalendarEvent, val start: Long, val end: Long)

/** Everything that happens on one day. [tasks] are the tasks due that day. */
data class DayAgenda(val day: Long, val events: List<EventOccurrence> = emptyList(), val tasks: List<TaskItem> = emptyList()) {
    val openTasks get() = tasks.count { !it.done }
}

data class CalendarUiState(
    val loading: Boolean = true,
    val today: Long = Dates.today(),
    /** Next 14 days, only days that have something. */
    val agenda: List<DayAgenda> = emptyList(),
    val overdue: List<TaskItem> = emptyList(),
    val monthKey: Int = Dates.monthKey(Dates.today()),
    val monthDays: Map<Long, DayAgenda> = emptyMap(),
    val tasks: List<TaskItem> = emptyList(),
    /** Events currently loaded (agenda window + visible month), for edit / delete dialogs. */
    val events: Map<String, CalendarEvent> = emptyMap(),
)

data class EventFormErrors(val title: String? = null, val start: String? = null, val end: String? = null) {
    val ok get() = title == null && start == null && end == null
}

data class TaskFormErrors(val title: String? = null, val dueTime: String? = null) {
    val ok get() = title == null && dueTime == null
}

@OptIn(ExperimentalCoroutinesApi::class)
class CalendarViewModel(private val repo: CalendarRepository) : ViewModel() {
    private val today = Dates.today()
    private val monthKey = MutableStateFlow(Dates.monthKey(today))

    private val agendaEvents = repo.observeEvents(Dates.startOfDayMillis(today), Dates.startOfDayMillis(today + AGENDA_DAYS))

    private val monthEvents = monthKey.flatMapLatest { key ->
        val ym = Dates.yearMonth(key)
        repo.observeEvents(Dates.startOfDayMillis(Dates.monthStart(ym)), Dates.startOfDayMillis(Dates.monthEnd(ym) + 1))
            .map { key to it }
    }

    val state: StateFlow<CalendarUiState> =
        combine(agendaEvents, monthEvents, repo.observeTasks()) { agendaList, (key, monthList), tasks ->
            val ym = Dates.yearMonth(key)
            val tasksByDay = tasks.filter { it.dueDate != null }.groupBy { it.dueDate!! }
            val agendaDays = expand(agendaList, today, today + AGENDA_DAYS - 1)
            val monthEventDays = expand(monthList, Dates.monthStart(ym), Dates.monthEnd(ym))
            CalendarUiState(
                loading = false,
                today = today,
                agenda = (today until today + AGENDA_DAYS).mapNotNull { day ->
                    val events = agendaDays[day].orEmpty()
                    val due = tasksByDay[day].orEmpty().filter { !it.done }
                    if (events.isEmpty() && due.isEmpty()) null else DayAgenda(day, events, due)
                },
                overdue = tasks.filter { TaskRules.isOverdue(it, today) },
                monthKey = key,
                monthDays = (Dates.monthStart(ym)..Dates.monthEnd(ym)).associateWith { day ->
                    DayAgenda(day, monthEventDays[day].orEmpty(), tasksByDay[day].orEmpty())
                },
                tasks = tasks,
                events = (agendaList + monthList).associateBy { it.id },
            )
        }.stateInVm(viewModelScope, CalendarUiState())

    private fun expand(events: List<CalendarEvent>, fromDay: Long, toDay: Long): Map<Long, List<EventOccurrence>> {
        val byId = events.associateBy { it.id }
        val from = Dates.startOfDayMillis(fromDay)
        val to = Dates.startOfDayMillis(toDay + 1)
        val occurrences = byId.values.flatMap { e ->
            CalendarLogic.occurrences(e.id, e.startMillis, e.endMillis, e.allDay, e.recurrence, from, to)
        }
        return CalendarLogic.groupByDay(occurrences, fromDay, toDay)
            .mapValues { (_, list) -> list.mapNotNull { o -> byId[o.eventId]?.let { EventOccurrence(it, o.start, o.end) } } }
    }

    fun showMonth(key: Int) { monthKey.value = key }

    fun validateEvent(title: String, allDay: Boolean, startDay: Long?, startMinute: Int?, endDay: Long?, endMinute: Int?): EventFormErrors {
        val times = CalendarLogic.validateTimes(allDay, startDay, startMinute, endDay, endMinute)
        return EventFormErrors(title = Validate.name(title, "Title", max = 120), start = times.start, end = times.end)
    }

    /** Returns the validation result; saves only when valid. */
    fun saveEvent(
        existing: CalendarEvent?, title: String, allDay: Boolean, startDay: Long?, startMinute: Int?,
        endDay: Long?, endMinute: Int?, location: String, description: String, recurrence: String, reminderMinutes: Int?,
    ): EventFormErrors {
        val errors = validateEvent(title, allDay, startDay, startMinute, endDay, endMinute)
        if (!errors.ok) return errors
        val (start, end) = CalendarLogic.toRange(allDay, startDay!!, startMinute ?: 0, endDay!!, endMinute ?: 0)
        val event = (existing ?: CalendarEvent(title = title.trim(), startMillis = start, endMillis = end)).copy(
            title = title.trim(), description = description.trim().take(2000), location = location.trim().take(120),
            startMillis = start, endMillis = end, allDay = allDay,
            reminderMinutesBefore = reminderMinutes?.takeIf { it in 0..40320 },
            recurrence = if (recurrence in Recurrence.all) recurrence else Recurrence.NONE,
        )
        viewModelScope.launch { repo.saveEvent(event) }
        return errors
    }

    fun deleteEvent(id: String) = viewModelScope.launch { repo.deleteEvent(id) }

    fun validateTask(title: String, dueDate: Long?, dueMinute: Int?) = TaskFormErrors(
        title = Validate.name(title, "Title", max = 120),
        dueTime = TaskRules.validateDueTime(dueDate, dueMinute),
    )

    /** Returns the validation result; saves only when valid. */
    fun saveTask(existing: TaskItem?, title: String, notes: String, dueDate: Long?, dueMinute: Int?, priority: Int, project: String): TaskFormErrors {
        val errors = validateTask(title, dueDate, dueMinute)
        if (!errors.ok) return errors
        val task = (existing ?: TaskItem(title = title.trim())).copy(
            title = title.trim(), notes = notes.trim().take(2000), dueDate = dueDate, dueMinute = dueMinute,
            priority = priority.coerceIn(TaskRules.PRIORITY_LOW, TaskRules.PRIORITY_HIGH), project = project.trim().take(60),
        )
        viewModelScope.launch { repo.saveTask(task) }
        return errors
    }

    fun setTaskDone(task: TaskItem, done: Boolean) = viewModelScope.launch { repo.setTaskDone(task.id, done) }
    fun deleteTask(id: String) = viewModelScope.launch { repo.deleteTask(id) }

    companion object { const val AGENDA_DAYS = 14L }
}
