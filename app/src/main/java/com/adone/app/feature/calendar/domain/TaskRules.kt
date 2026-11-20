package com.adone.app.feature.calendar.domain

import com.adone.app.core.database.entity.TaskItem

enum class TaskFilter(val label: String) { OPEN("Open"), TODAY("Today"), OVERDUE("Overdue"), DONE("Done") }

/** Pure task logic (unit tested). Due dates are epoch days. */
object TaskRules {
    const val PRIORITY_LOW = 0
    const val PRIORITY_NORMAL = 1
    const val PRIORITY_HIGH = 2
    val priorities = listOf(PRIORITY_LOW, PRIORITY_NORMAL, PRIORITY_HIGH)

    fun priorityLabel(priority: Int): String = when (priority) {
        PRIORITY_LOW -> "Low"
        PRIORITY_HIGH -> "High"
        else -> "Normal"
    }

    /** A task is overdue when it is still open and its due date is before today. Due today is not overdue. */
    fun isOverdue(task: TaskItem, today: Long): Boolean = !task.done && task.dueDate != null && task.dueDate < today

    fun isDueToday(task: TaskItem, today: Long): Boolean = !task.done && task.dueDate == today

    fun matches(task: TaskItem, filter: TaskFilter, today: Long): Boolean = when (filter) {
        TaskFilter.OPEN -> !task.done
        TaskFilter.TODAY -> isDueToday(task, today)
        TaskFilter.OVERDUE -> isOverdue(task, today)
        TaskFilter.DONE -> task.done
    }

    /**
     * Tasks for a filter. Open lists are ordered by due date (undated last), then priority (high first);
     * the Done list shows the most recently completed first.
     */
    fun filter(tasks: List<TaskItem>, filter: TaskFilter, today: Long): List<TaskItem> {
        val matching = tasks.filter { !it.deleted && matches(it, filter, today) }
        return if (filter == TaskFilter.DONE) {
            matching.sortedByDescending { it.completedAt ?: it.updatedAt }
        } else {
            matching.sortedWith(compareBy<TaskItem>({ it.dueDate == null }, { it.dueDate ?: 0L }, { -it.priority }, { it.dueMinute ?: 1440 }))
        }
    }

    /** A due time only makes sense together with a due date. Returns the error for the time field. */
    fun validateDueTime(dueDate: Long?, dueMinute: Int?): String? = when {
        dueMinute == null -> null
        dueDate == null -> "Pick a due date first, or clear the time"
        dueMinute !in 0..1439 -> "Pick a valid time"
        else -> null
    }

    /** True when the task should have a reminder: open, with both a due date and a due time. */
    fun wantsReminder(task: TaskItem): Boolean = !task.done && !task.deleted && task.dueDate != null && task.dueMinute != null

    /** Result of ticking / unticking a task. */
    fun toggled(task: TaskItem, done: Boolean, now: Long): TaskItem =
        task.copy(done = done, completedAt = if (done) now else null)
}
