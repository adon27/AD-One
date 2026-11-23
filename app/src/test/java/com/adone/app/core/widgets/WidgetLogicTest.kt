package com.adone.app.core.widgets

import com.adone.app.core.database.entity.CalendarEvent
import com.adone.app.core.database.entity.Habit
import com.adone.app.core.database.entity.HabitCheckin
import com.adone.app.core.database.entity.Recurrence
import com.adone.app.core.database.entity.TaskItem
import com.adone.app.core.hub.HubItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class WidgetLogicTest {
    private val hour = 3_600_000L
    private val day = 24 * hour
    private val utc = ZoneOffset.UTC

    // ───────────────────────── State ─────────────────────────

    @Test fun recordsAreShownOnlyWhenNothingStandsInTheWay() {
        assertEquals(WidgetState.READY, WidgetLogic.state(safeMode = false, hasStorage = true, appLockOn = false))
        assertEquals(WidgetState.LOCKED, WidgetLogic.state(safeMode = false, hasStorage = true, appLockOn = true))
        assertEquals(WidgetState.NO_STORAGE, WidgetLogic.state(safeMode = false, hasStorage = false, appLockOn = false))
        // Safe mode wins over everything else.
        assertEquals(WidgetState.SAFE_MODE, WidgetLogic.state(safeMode = true, hasStorage = true, appLockOn = false))
        assertEquals(WidgetState.SAFE_MODE, WidgetLogic.state(safeMode = true, hasStorage = false, appLockOn = true))
    }

    // ───────────────────────── Agenda ─────────────────────────

    private fun event(title: String, start: Long, end: Long = start + hour, allDay: Boolean = false, recurrence: String = Recurrence.NONE) =
        CalendarEvent(title = title, startMillis = start, endMillis = end, allDay = allDay, recurrence = recurrence)

    @Test fun occurrencesIncludeRepeatingAndContinuingEvents() {
        val from = 20_000 * day
        val to = from + day
        val single = listOf(
            event("Meeting", from + 10 * hour),
            event("Trip", from - 20 * hour, end = from + 5 * hour), // began yesterday, still on today
            event("Yesterday", from - 5 * hour, end = from - 4 * hour),
            event("Tomorrow", to + hour),
        )
        val recurring = listOf(
            event("Standup", from - 5 * day + 8 * hour, recurrence = Recurrence.DAILY),
            event("Weekly review", from - 3 * day + 9 * hour, recurrence = Recurrence.WEEKLY), // not today
            event("Birthday", from - 365 * day, allDay = true, recurrence = Recurrence.DAILY),
        )
        val out = WidgetLogic.occurrences(single, recurring, from, to, utc)
        assertEquals(listOf("Birthday", "Trip", "Standup", "Meeting"), out.map { it.title })
        assertEquals(listOf(true, true, false, false), out.map { it.allDay })
        assertEquals(from + 8 * hour, out[2].startMillis)
        assertEquals(from, out[1].startMillis)
    }

    @Test fun occurrencesSkipDeletedEvents() {
        val from = 20_000 * day
        val gone = event("Gone", from + hour).copy(deleted = true)
        val goneSeries = event("Gone series", from - day, recurrence = Recurrence.DAILY).copy(deleted = true)
        assertTrue(WidgetLogic.occurrences(listOf(gone), listOf(goneSeries), from, from + day, utc).isEmpty())
    }

    private fun task(title: String, due: Long?, minute: Int? = null, priority: Int = 1, done: Boolean = false) =
        TaskItem(title = title, dueDate = due, dueMinute = minute, priority = priority, done = done)

    private fun rows(
        todayEvents: List<AgendaEvent> = emptyList(), tomorrowEvents: List<AgendaEvent> = emptyList(),
        tasks: List<TaskItem> = emptyList(), max: Int = WidgetLogic.AGENDA_MAX_ROWS,
    ) = WidgetLogic.agendaRows(100, todayEvents, tomorrowEvents, tasks, max, timeOf = { "T$it" }, minuteLabel = { "M$it" })

    @Test fun agendaShowsTodayThenTomorrow() {
        val out = rows(
            todayEvents = listOf(AgendaEvent("Holiday", 0, true), AgendaEvent("Call", 5, false)),
            tomorrowEvents = listOf(AgendaEvent("Dinner", 9, false)),
            tasks = listOf(
                task("Plain", 100),
                task("Timed", 100, minute = 600),
                task("Important", 100, priority = 2),
                task("Late", 98),
                task("Later still", 99),
                task("Next day", 101),
                task("Next week", 107),
                task("No date", null),
                task("Finished", 100, done = true),
            ),
        )
        assertEquals(
            listOf(
                AgendaRow(AgendaRow.Kind.EVENT, "All day", "Holiday"),
                AgendaRow(AgendaRow.Kind.EVENT, "T5", "Call"),
                AgendaRow(AgendaRow.Kind.TASK, "Overdue", "Late", alert = true),
                AgendaRow(AgendaRow.Kind.TASK, "Overdue", "Later still", alert = true),
                AgendaRow(AgendaRow.Kind.TASK, "M600", "Timed"),
                AgendaRow(AgendaRow.Kind.TASK, "To do", "Important"),
                AgendaRow(AgendaRow.Kind.TASK, "To do", "Plain"),
                AgendaRow(AgendaRow.Kind.SECTION, "", "Tomorrow"),
                AgendaRow(AgendaRow.Kind.EVENT, "T9", "Dinner"),
                AgendaRow(AgendaRow.Kind.TASK, "To do", "Next day"),
            ),
            out,
        )
    }

    @Test fun agendaIsEmptyWhenNothingIsDue() {
        assertTrue(rows().isEmpty())
        assertTrue(rows(tasks = listOf(task("No date", null), task("Next week", 107), task("Finished", 99, done = true))).isEmpty())
    }

    @Test fun agendaShowsTomorrowEvenWhenTodayIsFree() {
        val out = rows(tomorrowEvents = listOf(AgendaEvent("Dinner", 9, false)))
        assertEquals(listOf("Tomorrow", "Dinner"), out.map { it.title })
        assertEquals(AgendaRow.Kind.SECTION, out[0].kind)
    }

    @Test fun agendaKeepsToTheRowLimit() {
        val five = (1..5).map { task("Task $it", 100) }
        val tomorrow = listOf(AgendaEvent("Dinner", 9, false), AgendaEvent("Film", 10, false))

        // Too much for today: the last line says how many are left out, and tomorrow is not shown.
        val cut = rows(tasks = five, tomorrowEvents = tomorrow, max = 3)
        assertEquals(listOf("Task 1", "Task 2", "+3 more today"), cut.map { it.title })

        // Today fits exactly: no room for a heading plus a line.
        assertEquals(5, rows(tasks = five, tomorrowEvents = tomorrow, max = 5).size)
        assertEquals(5, rows(tasks = five, tomorrowEvents = tomorrow, max = 6).size)

        // Room for the heading and one line.
        val one = rows(tasks = five, tomorrowEvents = tomorrow, max = 7)
        assertEquals(listOf("Tomorrow", "Dinner"), one.drop(5).map { it.title })

        assertEquals(8, rows(tasks = five, tomorrowEvents = tomorrow, max = 20).size)
    }

    @Test fun agendaTitlesAreOneLineAndNeverBlank() {
        val out = rows(todayEvents = listOf(AgendaEvent("  ", 1, false)), tasks = listOf(task("Buy\nmilk ", 100)))
        assertEquals(listOf("Event", "Buy milk"), out.map { it.title })
    }

    // ───────────────────────── Money ─────────────────────────

    private fun item(id: String, kind: String, dueAt: Long, amount: Long? = null) =
        HubItem(source = "bills", id = id, title = "Item $id", detail = "", dueAt = dueAt, route = "bills", kind = kind, amountMinor = amount)

    @Test fun nextBillIsTheEarliestBill() {
        val items = listOf(item("a", HubItem.EXPIRY, 1), item("b", HubItem.BILL, 50), item("c", HubItem.BILL, 20), item("d", HubItem.DEBT, 5))
        assertEquals("c", WidgetLogic.nextBill(items)?.id)
        assertNull(WidgetLogic.nextBill(items.filter { it.kind != HubItem.BILL }))
        assertNull(WidgetLogic.nextBill(emptyList()))
    }

    @Test fun billLineSaysWhatIsDueAndWhen() {
        assertEquals(
            "Next bill: Electricity · ₹1,200.00 · Tomorrow",
            WidgetLogic.billLine("Electricity", 120_000, dueDay = 101, today = 100, symbol = "₹"),
        )
        assertEquals(
            "Next bill: Rent · ₹15,000.00 · Today",
            WidgetLogic.billLine("Rent", 1_500_000, dueDay = 100, today = 100, symbol = "₹"),
        )
        assertEquals(
            "Overdue: Water · 3 days ago",
            WidgetLogic.billLine("Water", null, dueDay = 97, today = 100, symbol = "₹"),
        )
        // No amount is shown for a bill without one, and a blank name still reads sensibly.
        assertEquals(
            "Next bill: Bill · in 5 days",
            WidgetLogic.billLine(" ", 0, dueDay = 105, today = 100, symbol = "$"),
        )
        assertTrue(WidgetLogic.isOverdue(99, 100))
        assertFalse(WidgetLogic.isOverdue(100, 100))
    }

    // ───────────────────────── Habits ─────────────────────────

    @Test fun habitRowsShowTodaysHabitsWithProgress() {
        val monday = LocalDate.of(2026, 11, 23).toEpochDay()
        val habits = listOf(
            Habit(id = "a", name = "Walk"),
            Habit(id = "b", name = "Water", daysMask = 1, targetPerDay = 3), // Mondays only
            Habit(id = "c", name = "Gym", daysMask = 2), // Tuesdays only
            Habit(id = "d", name = "Old", archived = true),
            Habit(id = "e", name = "Read"),
            Habit(id = "f", name = "Stretch", targetPerDay = 2),
        )
        val checkins = listOf(
            HabitCheckin(id = "a_1", habitId = "a", date = monday),
            HabitCheckin(id = "b_1", habitId = "b", date = monday, count = 2),
            HabitCheckin(id = "e_1", habitId = "e", date = monday, deleted = true), // unchecked again
            HabitCheckin(id = "e_0", habitId = "e", date = monday - 1), // yesterday does not count
            HabitCheckin(id = "f_1", habitId = "f", date = monday, count = 5),
        )
        val rows = WidgetLogic.habitRows(habits, checkins, monday)
        assertEquals(listOf("a", "b", "e", "f"), rows.map { it.id })
        assertEquals(listOf(true, false, false, true), rows.map { it.done })
        assertEquals(
            listOf("✓  Walk", "○  Water  (2/3)", "○  Read", "✓  Stretch  (2/2)"),
            rows.map { it.label },
        )
        assertEquals("2 of 4 done", WidgetLogic.habitSummary(rows))

        // On Tuesday the Monday habit is gone and the Tuesday one appears.
        assertEquals(listOf("a", "c", "e", "f"), WidgetLogic.habitRows(habits, checkins, monday + 1).map { it.id })
    }

    @Test fun habitSummaryWording() {
        assertEquals("No habits today", WidgetLogic.habitSummary(emptyList()))
        assertEquals("All 2 done", WidgetLogic.habitSummary(listOf(HabitRow("a", "A", true, ""), HabitRow("b", "B", true, ""))))
        assertEquals("0 of 1 done", WidgetLogic.habitSummary(listOf(HabitRow("a", "A", false, ""))))
    }

    @Test fun habitLinesFollowTheWidgetHeight() {
        assertEquals(4, WidgetLogic.habitRowCount(0)) // height not known yet
        assertEquals(1, WidgetLogic.habitRowCount(40))
        assertEquals(1, WidgetLogic.habitRowCount(110))
        assertEquals(4, WidgetLogic.habitRowCount(180))
        assertEquals(WidgetLogic.HABIT_MAX_ROWS, WidgetLogic.habitRowCount(600))
        assertEquals("+2 more", WidgetLogic.moreLabel(6, 4))
        assertEquals("", WidgetLogic.moreLabel(4, 4))
        assertEquals("", WidgetLogic.moreLabel(2, 4))
    }
}
