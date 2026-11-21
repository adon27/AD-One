package com.adone.app.feature.calendar

import com.adone.app.core.database.entity.Recurrence
import com.adone.app.core.database.entity.TaskItem
import com.adone.app.feature.calendar.domain.QuickTask
import com.adone.app.feature.calendar.domain.TaskListItem
import com.adone.app.feature.calendar.domain.TaskPriority
import com.adone.app.feature.calendar.domain.TaskQuickAdd
import com.adone.app.feature.calendar.domain.TaskRecurrence
import com.adone.app.feature.calendar.domain.TaskRules
import com.adone.app.feature.calendar.domain.TaskSort
import com.adone.app.feature.calendar.domain.TaskView
import com.adone.app.feature.calendar.domain.TaskViews
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class TaskPlannerTest {
    /** Saturday 21 November 2026, 10:30. */
    private val now = LocalDateTime.of(2026, 11, 21, 10, 30)
    private val today = now.toLocalDate().toEpochDay()
    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).toEpochDay()
    private fun parse(text: String) = TaskQuickAdd.parse(text, now)

    // ── Quick add ──

    @Test fun theFullExample() {
        assertEquals(
            QuickTask("Buy milk", today + 1, 18 * 60, TaskRules.PRIORITY_HIGH, "Home", Recurrence.WEEKLY),
            parse("Buy milk tomorrow 6pm p1 #Home every week"),
        )
    }

    @Test fun plainTitleOnly() {
        assertEquals(QuickTask("Call the plumber"), parse("  Call   the plumber "))
        assertTrue(parse("Call the plumber").valid)
    }

    @Test fun emptyOrTokensOnlyIsNotATask() {
        assertFalse(parse("").valid)
        assertFalse(parse("   ").valid)
        assertFalse(parse("tomorrow p1 #Home").valid)
    }

    @Test fun priorities() {
        assertEquals(TaskRules.PRIORITY_HIGH, parse("x p1").priority)
        assertEquals(TaskRules.PRIORITY_NORMAL, parse("x P2").priority)
        assertEquals(TaskRules.PRIORITY_LOW, parse("p3 x").priority)
        assertEquals(TaskRules.PRIORITY_HIGH, parse("x !!").priority)
        assertNull(parse("x").priority)
        assertNull(parse("x p4").priority)
        assertEquals("x p4", parse("x p4").title)
        // Only the first priority counts; a second one stays in the title.
        assertEquals(QuickTask("x p3", priority = TaskRules.PRIORITY_HIGH), parse("x p1 p3"))
    }

    @Test fun projects() {
        assertEquals("Home", parse("x #Home").project)
        assertEquals("Side project", parse("x #Side_project").project)
        assertEquals("Q4-plan", parse("#Q4-plan x").project)
        assertNull(parse("x # y").project)
        assertEquals("x # y", parse("x # y").title)
        assertNull(parse("issue #").project)
    }

    @Test fun recurrence() {
        assertEquals(Recurrence.DAILY, parse("stretch every day").recurrence)
        assertEquals(Recurrence.WEEKLY, parse("stretch weekly").recurrence)
        assertEquals(Recurrence.MONTHLY, parse("pay rent every month").recurrence)
        assertEquals(Recurrence.YEARLY, parse("renew insurance every year").recurrence)
        assertEquals(Recurrence.DAILY, parse("stretch daily").recurrence)
        assertEquals(Recurrence.NONE, parse("see every film").recurrence)
        assertEquals("see every film", parse("see every film").title)
        // A repeat without a date starts today.
        assertEquals(today, parse("stretch every day").dueDate)
        assertEquals("stretch", parse("stretch every day").title)
    }

    @Test fun relativeDates() {
        assertEquals(today, parse("x today").dueDate)
        assertEquals(today + 1, parse("x Tomorrow").dueDate)
        assertEquals(today + 7, parse("x next week").dueDate)
        assertEquals(today + 3, parse("x in 3 days").dueDate)
        assertEquals("x", parse("x in 3 days").title)
        assertNull(parse("x").dueDate)
    }

    @Test fun weekdaysMeanTheNextOne() {
        // "now" is a Saturday.
        assertEquals(today + 2, parse("x monday").dueDate)
        assertEquals(today + 7, parse("x saturday").dueDate)
        assertEquals(today + 1, parse("x on sunday").dueDate)
        assertEquals("x", parse("x on sunday").title)
        assertEquals("x", parse("x next friday").title)
        assertEquals(today + 6, parse("x next friday").dueDate)
    }

    @Test fun explicitDates() {
        assertEquals(day(2026, 12, 5), parse("x 2026-12-05").dueDate)
        assertEquals(day(2026, 12, 5), parse("x 5/12").dueDate)
        assertEquals(day(2027, 3, 1), parse("x 1/3").dueDate)            // already passed this year
        assertEquals(day(2028, 2, 29), parse("x 29/02/2028").dueDate)
        assertNull(parse("x 31/02").dueDate)                             // impossible date stays in the title
        assertEquals("x 31/02", parse("x 31/02").title)
        assertNull(parse("x 2026-13-01").dueDate)
    }

    @Test fun times() {
        assertEquals(18 * 60, parse("x tomorrow 6pm").dueMinute)
        assertEquals(6 * 60 + 30, parse("x tomorrow 6:30am").dueMinute)
        assertEquals(18 * 60 + 5, parse("x tomorrow 18:05").dueMinute)
        assertEquals(0, parse("x tomorrow 12am").dueMinute)
        assertEquals(12 * 60, parse("x tomorrow 12pm").dueMinute)
        assertEquals(12 * 60, parse("x tomorrow noon").dueMinute)
        assertEquals(9 * 60, parse("x tomorrow at 9").dueMinute)
        assertEquals("x", parse("x tomorrow at 9").title)
        assertNull(parse("x tomorrow 25:00").dueMinute)
        assertNull(parse("x tomorrow 13pm").dueMinute)
        assertNull(parse("buy 6 eggs tomorrow").dueMinute)               // a bare number is not a time
        assertEquals("buy 6 eggs", parse("buy 6 eggs tomorrow").title)
    }

    @Test fun timeWithoutDateIsTodayOrTomorrow() {
        assertEquals(today, parse("x 6pm").dueDate)                      // 18:00 is still ahead of 10:30
        assertEquals(today + 1, parse("x 9am").dueDate)                  // already passed today
        assertEquals(today + 1, parse("x 10:30").dueDate)                // exactly now counts as passed
    }

    @Test fun titlesAreCapped() {
        assertEquals(TaskQuickAdd.MAX_TITLE, parse("y".repeat(300)).title.length)
    }

    // ── Recurrence ──

    @Test fun nextDueDates() {
        assertNull(TaskRecurrence.nextDue(today, Recurrence.NONE, today))
        assertNull(TaskRecurrence.nextDue(today, "SOMETIMES", today))
        assertEquals(today + 1, TaskRecurrence.nextDue(today, Recurrence.DAILY, today))
        assertEquals(today + 7, TaskRecurrence.nextDue(today, Recurrence.WEEKLY, today))
        assertEquals(day(2026, 12, 21), TaskRecurrence.nextDue(today, Recurrence.MONTHLY, today))
        assertEquals(day(2027, 11, 21), TaskRecurrence.nextDue(today, Recurrence.YEARLY, today))
    }

    @Test fun nextDueForOverdueAndEarlyCompletion() {
        // Daily, three days late: today's occurrence is still to do.
        assertEquals(today, TaskRecurrence.nextDue(today - 3, Recurrence.DAILY, today))
        // Weekly, three days late: the series keeps its weekday.
        assertEquals(today + 4, TaskRecurrence.nextDue(today - 3, Recurrence.WEEKLY, today))
        // Weekly, three weeks late: missed occurrences are skipped, today's is kept.
        assertEquals(today, TaskRecurrence.nextDue(today - 21, Recurrence.WEEKLY, today))
        // Done two days early: the next one follows the due date, not the completion date.
        assertEquals(today + 9, TaskRecurrence.nextDue(today + 2, Recurrence.WEEKLY, today))
        // No due date: repeats from the day it was completed.
        assertEquals(today + 1, TaskRecurrence.nextDue(null, Recurrence.DAILY, today))
    }

    @Test fun monthEndSeriesDoNotDrift() {
        val jan31 = day(2027, 1, 31)
        assertEquals(day(2027, 2, 28), TaskRecurrence.nextDue(jan31, Recurrence.MONTHLY, jan31))
        // Completed in March: back on the 31st, because the series is anchored on the original date.
        assertEquals(day(2027, 3, 31), TaskRecurrence.nextDue(jan31, Recurrence.MONTHLY, day(2027, 3, 2)))
        val leap = day(2028, 2, 29)
        assertEquals(day(2029, 2, 28), TaskRecurrence.nextDue(leap, Recurrence.YEARLY, leap))
    }

    @Test fun nextOccurrenceIsAFreshOpenCopy() {
        val done = TaskItem(
            id = "a", title = "Water plants", notes = "balcony", dueDate = today, dueMinute = 480, priority = 2, project = "Home",
            section = "Garden", recurrence = Recurrence.WEEKLY, done = true, completedAt = 5,
        )
        val next = TaskRecurrence.nextOccurrence(done, today, "b", 999)!!
        assertEquals("b", next.id)
        assertEquals(today + 7, next.dueDate)
        assertEquals(480, next.dueMinute)                                 // the reminder time is kept
        assertFalse(next.done)
        assertNull(next.completedAt)
        assertEquals(999L, next.createdAt)
        assertEquals(listOf("Water plants", "balcony", "Home", "Garden", Recurrence.WEEKLY), listOf(next.title, next.notes, next.project, next.section, next.recurrence))
        assertTrue(TaskRules.wantsReminder(next))
        assertNull(TaskRecurrence.nextOccurrence(done.copy(recurrence = Recurrence.NONE), today, "c", 1))
    }

    @Test fun recurrenceLabels() {
        assertEquals("Every week", TaskRecurrence.label(Recurrence.WEEKLY))
        assertEquals("Does not repeat", TaskRecurrence.label(Recurrence.NONE))
        assertEquals("Does not repeat", TaskRecurrence.label("x"))
    }

    // ── Views ──

    private fun task(
        id: String, due: Long? = null, priority: Int = 1, project: String = "", section: String = "", parent: String? = null,
        done: Boolean = false, completedAt: Long? = null, created: Long = 0, deleted: Boolean = false, minute: Int? = null,
    ) = TaskItem(
        id = id, title = id, dueDate = due, dueMinute = minute, priority = priority, project = project, section = section, parentId = parent,
        done = done, completedAt = completedAt, createdAt = created, deleted = deleted,
    )

    private fun shape(items: List<TaskListItem>): List<String> = items.map {
        when (it) {
            is TaskListItem.Header -> "[${it.title}]"
            is TaskListItem.Row -> (if (it.isSub) "  " else "") + it.task.id +
                (if (it.subTotal > 0) " ${it.subDone}/${it.subTotal}" else "") + (it.parentTitle?.let { p -> " <$p" } ?: "")
        }
    }

    private val tasks = listOf(
        task("late", due = today - 2, created = 1),
        task("today-low", due = today, priority = 0, created = 2),
        task("today-high", due = today, priority = 2, created = 3),
        task("soon", due = today + 2, project = "Home", created = 4),
        task("later", due = today + 7, created = 5),
        task("far", due = today + 8, created = 6),
        task("someday", project = "Home", section = "Garden", created = 7),
        task("inbox", created = 8),
        task("finished", due = today - 1, done = true, completedAt = 50, created = 9),
        task("gone", due = today, deleted = true, created = 10),
    )

    @Test fun todayShowsOverdueFirstUnderItsOwnHeading() {
        assertEquals(
            listOf("[Overdue (1)]", "late", "[Due today (2)]", "today-high", "today-low"),
            shape(TaskViews.build(tasks, TaskView.Today, today, TaskSort.DUE)),
        )
        // Without anything overdue there are no headings.
        assertEquals(listOf("today-high", "today-low"), shape(TaskViews.build(tasks.drop(1), TaskView.Today, today, TaskSort.DUE)))
    }

    @Test fun upcomingIsTheNextSevenDaysGroupedByDay() {
        assertEquals(
            listOf("[D${today + 2} (1)]", "soon", "[D${today + 7} (1)]", "later"),
            shape(TaskViews.build(tasks, TaskView.Upcoming, today, TaskSort.DUE) { "D$it" }),
        )
    }

    @Test fun inboxAllAndCompleted() {
        assertEquals(setOf("late", "today-low", "today-high", "later", "far", "inbox"), shape(TaskViews.build(tasks, TaskView.Inbox, today, TaskSort.DUE)).toSet())
        assertEquals(8, TaskViews.build(tasks, TaskView.All, today, TaskSort.DUE).size)
        assertEquals(listOf("finished"), shape(TaskViews.build(tasks, TaskView.Completed, today, TaskSort.DUE)))
        assertTrue(TaskViews.build(emptyList(), TaskView.Today, today, TaskSort.DUE).isEmpty())
    }

    @Test fun projectViewGroupsBySection() {
        val home = tasks + task("weed", project = "Home", section = "Garden", created = 11) + task("paint", project = "Home", section = "Hall", created = 12)
        assertEquals(
            listOf("soon", "[Garden (2)]", "someday", "weed", "[Hall (1)]", "paint"),
            shape(TaskViews.build(home, TaskView.Project("Home"), today, TaskSort.DUE)),
        )
        assertEquals(listOf("Home"), TaskViews.projects(home))
        assertEquals(listOf("Garden", "Hall"), TaskViews.sections(home, "Home"))
        assertTrue(TaskViews.sections(home, "Work").isEmpty())
    }

    @Test fun countsMatchTheViews() {
        assertEquals(3, TaskViews.count(tasks, TaskView.Today, today))
        assertEquals(2, TaskViews.count(tasks, TaskView.Upcoming, today))
        assertEquals(6, TaskViews.count(tasks, TaskView.Inbox, today))
        assertEquals(8, TaskViews.count(tasks, TaskView.All, today))
        assertEquals(1, TaskViews.count(tasks, TaskView.Completed, today))
        assertEquals(2, TaskViews.count(tasks, TaskView.Project("Home"), today))
        assertEquals(0, TaskViews.count(tasks, TaskView.Project("Nope"), today))
    }

    @Test fun sorting() {
        val open = TaskViews.build(tasks, TaskView.All, today, TaskSort.PRIORITY)
        assertEquals("today-high", (open.first() as TaskListItem.Row).task.id)
        assertEquals("today-low", (open.last() as TaskListItem.Row).task.id)
        assertEquals(
            listOf("inbox", "someday", "far", "later", "soon", "today-high", "today-low", "late"),
            shape(TaskViews.build(tasks, TaskView.All, today, TaskSort.CREATED)),
        )
        val byDue = shape(TaskViews.build(tasks, TaskView.All, today, TaskSort.DUE))
        assertEquals(listOf("late", "today-high", "today-low", "soon", "later", "far"), byDue.take(6))
        assertEquals(setOf("someday", "inbox"), byDue.drop(6).toSet())                    // undated last
        // On the same day an earlier time comes first.
        val timed = listOf(task("b", due = today, minute = 900), task("a", due = today, minute = 480), task("c", due = today))
        assertEquals(listOf("a", "b", "c"), shape(TaskViews.build(timed, TaskView.Today, today, TaskSort.DUE)))
    }

    @Test fun subTasksSitUnderTheirParentWithProgress() {
        val family = listOf(
            task("trip", due = today, created = 1),
            task("book", parent = "trip", created = 2),
            task("pack", parent = "trip", done = true, completedAt = 9, created = 3),
            task("visa", parent = "trip", created = 4),
        )
        assertEquals(listOf("trip 1/3", "  book", "  visa"), shape(TaskViews.build(family, TaskView.Today, today, TaskSort.DUE)))
        assertEquals(1 to 3, TaskViews.progress(family, "trip"))
        assertEquals(0 to 0, TaskViews.progress(family, "book"))
        // The finished sub-task shows on its own in Completed, labelled with its parent.
        assertEquals(listOf("pack <trip"), shape(TaskViews.build(family, TaskView.Completed, today, TaskSort.DUE)))
        // Chip count includes sub-tasks that match by themselves.
        assertEquals(3, TaskViews.count(family, TaskView.All, today))
    }

    @Test fun aSubTaskDueOnItsOwnAppearsWithItsParentName() {
        val family = listOf(task("trip", created = 1), task("book", parent = "trip", due = today, created = 2))
        assertEquals(listOf("book <trip"), shape(TaskViews.build(family, TaskView.Today, today, TaskSort.DUE)))
        assertEquals(listOf("trip 0/1", "  book"), shape(TaskViews.build(family, TaskView.All, today, TaskSort.DUE)))
    }

    @Test fun completedParentListsAllItsSubTasks() {
        val family = listOf(
            task("trip", done = true, completedAt = 10, created = 1),
            task("book", parent = "trip", done = true, completedAt = 8, created = 2),
            task("pack", parent = "trip", created = 3),
        )
        assertEquals(listOf("trip 1/2", "  book", "  pack"), shape(TaskViews.build(family, TaskView.Completed, today, TaskSort.DUE)))
    }

    @Test fun orphanedSubTaskIsShownAsANormalTask() {
        val orphan = listOf(task("book", parent = "deleted-parent", due = today))
        assertEquals(listOf("book"), shape(TaskViews.build(orphan, TaskView.Today, today, TaskSort.DUE)))
    }

    @Test fun overdueDays() {
        assertEquals(2L, TaskViews.overdueDays(task("a", due = today - 2), today))
        assertEquals(0L, TaskViews.overdueDays(task("a", due = today), today))
        assertEquals(0L, TaskViews.overdueDays(task("a", due = today - 2, done = true), today))
        assertEquals(0L, TaskViews.overdueDays(task("a"), today))
    }

    @Test fun viewKeysRoundTrip() {
        val projects = listOf("Home", "Work")
        listOf(TaskView.Today, TaskView.Upcoming, TaskView.Inbox, TaskView.All, TaskView.Completed, TaskView.Project("Work")).forEach {
            assertEquals(it, TaskView.fromKey(it.key, projects))
        }
        assertEquals(TaskView.Today, TaskView.fromKey("p:Deleted", projects))
        assertEquals(TaskView.Today, TaskView.fromKey("nonsense", projects))
    }

    @Test fun priorityLabels() {
        assertEquals("P1 · High", TaskPriority.label(TaskRules.PRIORITY_HIGH))
        assertEquals("P2 · Normal", TaskPriority.label(TaskRules.PRIORITY_NORMAL))
        assertEquals("P3 · Low", TaskPriority.label(TaskRules.PRIORITY_LOW))
        assertEquals("P2", TaskPriority.tag(9))
    }
}
