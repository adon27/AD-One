package com.adone.app.feature.calendar.data

import com.adone.app.core.database.dao.EventDao
import com.adone.app.core.database.dao.TaskDao
import com.adone.app.core.database.entity.CalendarEvent
import com.adone.app.core.database.entity.Recurrence
import com.adone.app.core.database.entity.Repeat
import com.adone.app.core.database.entity.TaskItem
import com.adone.app.core.database.entity.newId
import com.adone.app.core.di.AppContainer
import com.adone.app.core.reminders.ReminderCenter
import com.adone.app.core.ui.Routes
import com.adone.app.core.util.Dates
import com.adone.app.feature.calendar.domain.CalendarLogic
import com.adone.app.feature.calendar.domain.TaskRecurrence
import com.adone.app.feature.calendar.domain.TaskRules
import com.adone.app.feature.calendar.domain.TaskRecurrence.label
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

    /**
     * Saves an edited task. Sub-tasks always live in their parent's project and section, so a change of
     * either on the parent is carried over to them.
     */
    suspend fun saveTaskWithChildren(task: TaskItem) {
        saveTask(task)
        if (task.parentId == null) {
            tasks.getChildren(task.id).filter { it.project != task.project || it.section != task.section }
                .forEach { saveTask(it.copy(project = task.project, section = task.section)) }
        }
    }

    /**
     * Ticks or unticks a task.
     *
     * Completing a repeating task keeps the completed one as history (no longer repeating) and creates the
     * next occurrence from its due date, with the same reminder time and a fresh, open copy of its sub-tasks.
     * [withSubtasks] also completes the open sub-tasks of the task being ticked.
     */
    suspend fun setTaskDone(id: String, done: Boolean, withSubtasks: Boolean = false) {
        val task = tasks.get(id) ?: return
        if (task.done == done) return
        val now = System.currentTimeMillis()
        if (!done) {
            saveTask(TaskRules.toggled(task, false, now))
            return
        }
        val children = if (task.parentId == null) tasks.getChildren(task.id) else emptyList()
        val next = if (task.parentId == null) TaskRecurrence.nextOccurrence(task, Dates.today(), newId(), now) else null
        if (next != null) {
            saveTask(next)
            children.forEach { child ->
                saveTask(child.copy(id = newId(), parentId = next.id, done = false, completedAt = null, createdAt = now))
            }
        }
        if (withSubtasks) children.filter { !it.done }.forEach { saveTask(TaskRules.toggled(it, true, now)) }
        saveTask(TaskRules.toggled(task, true, now).copy(recurrence = if (next != null) Recurrence.NONE else task.recurrence))
    }

    /** Deletes a task; its sub-tasks go with it and every reminder involved is cleared. */
    suspend fun deleteTask(id: String) {
        val children = tasks.getChildren(id)
        if (children.isNotEmpty()) {
            tasks.softDeleteByParent(id, System.currentTimeMillis())
            children.forEach { reminders.clearFor(Routes.CALENDAR, taskSourceId(it.id)) }
        }
        tasks.softDelete(id)
        reminders.clearFor(Routes.CALENDAR, taskSourceId(id))
    }

    /** Soft-deletes every completed task (and the sub-tasks of completed parents). Returns how many were cleared. */
    suspend fun clearCompleted(): Int {
        val done = tasks.getCompleted()
        done.forEach { deleteTask(it.id) }
        return done.size
    }

    /** Moves a task, and its sub-tasks, to another project ("" = Inbox). The section does not carry over. */
    suspend fun moveToProject(id: String, project: String) {
        val task = tasks.get(id) ?: return
        // A sub-task moved on its own becomes a normal task in the new project.
        saveTask(task.copy(project = project, section = "", parentId = if (task.parentId != null && project != task.project) null else task.parentId))
        tasks.getChildren(id).forEach { saveTask(it.copy(project = project, section = "")) }
    }

    private suspend fun syncTaskReminder(task: TaskItem) {
        val day = task.dueDate
        val minute = task.dueMinute
        if (!TaskRules.wantsReminder(task) || day == null || minute == null) {
            reminders.clearFor(Routes.CALENDAR, taskSourceId(task.id))
        } else {
            val parts = listOfNotNull(
                "Task due", task.project.takeIf { it.isNotBlank() },
                label(task.recurrence).takeIf { task.recurrence != Recurrence.NONE },
            )
            reminders.setFor(
                Routes.CALENDAR, taskSourceId(task.id), title = task.title, note = parts.joinToString(" · "),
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
