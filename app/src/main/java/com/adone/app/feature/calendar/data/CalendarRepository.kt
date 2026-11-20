package com.adone.app.feature.calendar.data

import com.adone.app.core.database.dao.EventDao
import com.adone.app.core.database.dao.TaskDao
import com.adone.app.core.database.entity.CalendarEvent
import com.adone.app.core.database.entity.Recurrence
import com.adone.app.core.database.entity.Repeat
import com.adone.app.core.database.entity.TaskItem
import com.adone.app.core.di.AppContainer
import com.adone.app.core.reminders.ReminderCenter
import com.adone.app.core.ui.Routes
import com.adone.app.core.util.Dates
import com.adone.app.feature.calendar.domain.CalendarLogic
import com.adone.app.feature.calendar.domain.TaskRules
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

class CalendarRepository(
    private val events: EventDao,
    private val tasks: TaskDao,
    private val reminders: ReminderCenter,
) {
    constructor(c: AppContainer) : this(c.db.eventDao(), c.db.taskDao(), c.reminderCenter)

    /**
     * Every event that can have an occurrence in [from, to): one-off events overlapping the window plus
     * all recurring series that started before its end (their occurrences are expanded in the domain layer).
     */
    fun observeEvents(from: Long, to: Long): Flow<List<CalendarEvent>> =
        combine(events.observeBetween(from, to), events.observeRecurringBefore(to)) { single, recurring -> single + recurring }

    fun observeTasks(): Flow<List<TaskItem>> = tasks.observeAll()

    suspend fun saveEvent(event: CalendarEvent) {
        events.save(event)
        val minutes = event.reminderMinutesBefore
        if (minutes == null) {
            reminders.clearFor(Routes.CALENDAR, event.id)
        } else {
            // setFor drops a one-off reminder whose time has already passed and advances recurring ones.
            reminders.setFor(
                Routes.CALENDAR, event.id, title = event.title, note = eventNote(event),
                triggerAt = CalendarLogic.reminderTrigger(event.startMillis, minutes),
                repeat = if (event.recurrence in Recurrence.all) event.recurrence else Repeat.NONE,
            )
        }
    }

    suspend fun deleteEvent(id: String) {
        events.softDelete(id)
        reminders.clearFor(Routes.CALENDAR, id)
    }

    suspend fun saveTask(task: TaskItem) {
        tasks.save(task)
        syncTaskReminder(task)
    }

    suspend fun setTaskDone(id: String, done: Boolean) {
        val task = tasks.get(id) ?: return
        if (task.done == done) return
        saveTask(TaskRules.toggled(task, done, System.currentTimeMillis()))
    }

    suspend fun deleteTask(id: String) {
        tasks.softDelete(id)
        reminders.clearFor(Routes.CALENDAR, taskSourceId(id))
    }

    private suspend fun syncTaskReminder(task: TaskItem) {
        val day = task.dueDate
        val minute = task.dueMinute
        if (!TaskRules.wantsReminder(task) || day == null || minute == null) {
            reminders.clearFor(Routes.CALENDAR, taskSourceId(task.id))
        } else {
            reminders.setFor(
                Routes.CALENDAR, taskSourceId(task.id), title = task.title,
                note = if (task.project.isBlank()) "Task due" else "Task due · ${task.project}",
                triggerAt = Dates.toMillis(day, minute),
            )
        }
    }

    private fun eventNote(event: CalendarEvent): String {
        val time = if (event.allDay) "All day" else "Starts at ${Dates.formatTimeOf(event.startMillis)}"
        return if (event.location.isBlank()) time else "$time · ${event.location}"
    }

    companion object {
        fun taskSourceId(taskId: String) = "task:$taskId"
    }
}
