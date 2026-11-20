package com.adone.app.feature.calendar

import com.adone.app.core.database.entity.TaskItem
import com.adone.app.feature.calendar.domain.TaskFilter
import com.adone.app.feature.calendar.domain.TaskRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskRulesTest {
    private val today = 20_000L

    private fun task(
        title: String, due: Long? = null, minute: Int? = null, priority: Int = 1, done: Boolean = false,
        completedAt: Long? = null, deleted: Boolean = false,
    ) = TaskItem(id = title, title = title, dueDate = due, dueMinute = minute, priority = priority, done = done, completedAt = completedAt, deleted = deleted)

    @Test fun overdueOnlyWhenOpenAndDueBeforeToday() {
        assertTrue(TaskRules.isOverdue(task("a", due = today - 1), today))
        assertFalse(TaskRules.isOverdue(task("b", due = today), today))
        assertFalse(TaskRules.isOverdue(task("c", due = today + 1), today))
        assertFalse(TaskRules.isOverdue(task("d"), today))
        assertFalse(TaskRules.isOverdue(task("e", due = today - 5, done = true), today))
    }

    @Test fun dueTodayOnlyWhenOpen() {
        assertTrue(TaskRules.isDueToday(task("a", due = today), today))
        assertFalse(TaskRules.isDueToday(task("b", due = today, done = true), today))
        assertFalse(TaskRules.isDueToday(task("c"), today))
    }

    @Test fun filtersSelectTheRightTasks() {
        val tasks = listOf(
            task("undated"), task("today", due = today), task("late", due = today - 3), task("future", due = today + 3),
            task("done", due = today - 3, done = true, completedAt = 5), task("gone", due = today, deleted = true),
        )
        assertEquals(setOf("undated", "today", "late", "future"), TaskRules.filter(tasks, TaskFilter.OPEN, today).map { it.title }.toSet())
        assertEquals(listOf("today"), TaskRules.filter(tasks, TaskFilter.TODAY, today).map { it.title })
        assertEquals(listOf("late"), TaskRules.filter(tasks, TaskFilter.OVERDUE, today).map { it.title })
        assertEquals(listOf("done"), TaskRules.filter(tasks, TaskFilter.DONE, today).map { it.title })
    }

    @Test fun filterOfNothingIsEmpty() {
        TaskFilter.entries.forEach { assertTrue(TaskRules.filter(emptyList(), it, today).isEmpty()) }
    }

    @Test fun openTasksSortByDueDateThenPriorityWithUndatedLast() {
        val tasks = listOf(
            task("undated-high", priority = 2), task("later", due = today + 2), task("soon-low", due = today, priority = 0),
            task("soon-high", due = today, priority = 2), task("late", due = today - 1),
        )
        assertEquals(
            listOf("late", "soon-high", "soon-low", "later", "undated-high"),
            TaskRules.filter(tasks, TaskFilter.OPEN, today).map { it.title },
        )
    }

    @Test fun doneTasksShowMostRecentlyCompletedFirst() {
        val tasks = listOf(task("old", done = true, completedAt = 100), task("new", done = true, completedAt = 300), task("mid", done = true, completedAt = 200))
        assertEquals(listOf("new", "mid", "old"), TaskRules.filter(tasks, TaskFilter.DONE, today).map { it.title })
    }

    @Test fun dueTimeNeedsADate() {
        assertNull(TaskRules.validateDueTime(null, null))
        assertNull(TaskRules.validateDueTime(today, null))
        assertNull(TaskRules.validateDueTime(today, 0))
        assertNull(TaskRules.validateDueTime(today, 1439))
        assertNotNull(TaskRules.validateDueTime(null, 600))
        assertNotNull(TaskRules.validateDueTime(today, 1440))
    }

    @Test fun reminderOnlyForOpenTasksWithDateAndTime() {
        assertTrue(TaskRules.wantsReminder(task("a", due = today, minute = 600)))
        assertFalse(TaskRules.wantsReminder(task("b", due = today)))
        assertFalse(TaskRules.wantsReminder(task("c", minute = 600)))
        assertFalse(TaskRules.wantsReminder(task("d", due = today, minute = 600, done = true)))
        assertFalse(TaskRules.wantsReminder(task("e", due = today, minute = 600, deleted = true)))
    }

    @Test fun togglingSetsAndClearsCompletedAt() {
        val done = TaskRules.toggled(task("a"), true, 1234L)
        assertTrue(done.done)
        assertEquals(1234L, done.completedAt)
        val reopened = TaskRules.toggled(done, false, 9999L)
        assertFalse(reopened.done)
        assertNull(reopened.completedAt)
    }

    @Test fun priorityLabels() {
        assertEquals(listOf("Low", "Normal", "High"), TaskRules.priorities.map { TaskRules.priorityLabel(it) })
        assertEquals("Normal", TaskRules.priorityLabel(7))
    }
}
