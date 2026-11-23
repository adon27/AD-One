package com.adone.app.core.widgets

import com.adone.app.core.database.entity.CalendarEvent
import com.adone.app.core.database.entity.Habit
import com.adone.app.core.database.entity.HabitCheckin
import com.adone.app.core.database.entity.TaskItem
import com.adone.app.core.hub.HubItem
import com.adone.app.core.reminders.Recur
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Money
import java.time.ZoneId

/** Whether a widget may show the user's records right now. */
enum class WidgetState {
    READY,
    /** The app is in safe mode: no feature code runs, so the widgets do not read the records either. */
    SAFE_MODE,
    /** The app's storage could not be set up. */
    NO_STORAGE,
    /** The app lock is on: nothing personal is shown outside the app. */
    LOCKED,
}

/** One occurrence of an event on a given day. */
data class AgendaEvent(val title: String, val startMillis: Long, val allDay: Boolean)

/** One line of the agenda list. [lead] is the short text on the left (a time, "All day", "To do", "Overdue"). */
data class AgendaRow(val kind: Kind, val lead: String, val title: String, val alert: Boolean = false) {
    enum class Kind { SECTION, EVENT, TASK }
}

/** One habit scheduled for today. */
data class HabitRow(val id: String, val name: String, val done: Boolean, val label: String)

/** Pure selection and wording for the home-screen widgets (unit tested). Nothing here touches Android or the database. */
object WidgetLogic {
    const val AGENDA_MAX_ROWS = 25
    const val HABIT_MAX_ROWS = 6
    /** How far ahead the money widget looks for the next bill. */
    const val BILL_LOOKAHEAD_DAYS = 60L

    const val MARK_DONE = "✓"
    const val MARK_OPEN = "○"
    private const val SEP = " · "

    fun state(safeMode: Boolean, hasStorage: Boolean, appLockOn: Boolean): WidgetState = when {
        safeMode -> WidgetState.SAFE_MODE
        !hasStorage -> WidgetState.NO_STORAGE
        appLockOn -> WidgetState.LOCKED
        else -> WidgetState.READY
    }

    // ───────────────────────── Agenda ─────────────────────────

    /**
     * Every event occurrence in [from, to): one-off events that overlap the day (an event that began earlier
     * counts from the start of the day) and each occurrence of the repeating ones. Sorted by start time.
     */
    fun occurrences(
        single: List<CalendarEvent>, recurring: List<CalendarEvent>, from: Long, to: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<AgendaEvent> {
        val out = ArrayList<AgendaEvent>()
        for (e in single) {
            if (e.deleted || e.startMillis >= to || e.endMillis < from) continue
            out += AgendaEvent(e.title, maxOf(e.startMillis, from), e.allDay || e.startMillis < from)
        }
        for (e in recurring) {
            if (e.deleted) continue
            Recur.occurrencesBetween(e.startMillis, e.recurrence, from, to, zone).forEach { out += AgendaEvent(e.title, it, e.allDay) }
        }
        return out.sortedWith(compareBy<AgendaEvent>({ !it.allDay }, { it.startMillis }, { it.title }))
    }

    /**
     * The agenda list: today's events, then open tasks that are overdue or due today, then (only while there is
     * room) a "Tomorrow" section. [tasks] may hold any open tasks; those without a date or due later are ignored.
     */
    fun agendaRows(
        today: Long,
        todayEvents: List<AgendaEvent>,
        tomorrowEvents: List<AgendaEvent>,
        tasks: List<TaskItem>,
        maxRows: Int = AGENDA_MAX_ROWS,
        timeOf: (Long) -> String = Dates::formatTimeOf,
        minuteLabel: (Int) -> String = Dates::formatTime,
    ): List<AgendaRow> {
        val max = maxRows.coerceAtLeast(1)
        fun eventRow(e: AgendaEvent) = AgendaRow(AgendaRow.Kind.EVENT, if (e.allDay) "All day" else timeOf(e.startMillis), clean(e.title, "Event"))
        fun taskRow(t: TaskItem): AgendaRow {
            val due = t.dueDate ?: today
            val lead = when {
                due < today -> "Overdue"
                t.dueMinute != null -> minuteLabel(t.dueMinute)
                else -> "To do"
            }
            return AgendaRow(AgendaRow.Kind.TASK, lead, clean(t.title, "Task"), alert = due < today)
        }

        val open = tasks.filter { !it.done && !it.deleted && it.dueDate != null }
        val overdue = open.filter { it.dueDate!! < today }.sortedWith(compareBy<TaskItem>({ it.dueDate }, { -it.priority }))
        val dueToday = open.filter { it.dueDate == today }.sortedWith(compareBy<TaskItem>({ it.dueMinute ?: Int.MAX_VALUE }, { -it.priority }))
        val dueTomorrow = open.filter { it.dueDate == today + 1 }.sortedWith(compareBy<TaskItem>({ it.dueMinute ?: Int.MAX_VALUE }, { -it.priority }))

        val todayRows = todayEvents.map(::eventRow) + (overdue + dueToday).map(::taskRow)
        val out = ArrayList<AgendaRow>()
        if (todayRows.size > max) {
            out += todayRows.take(max - 1)
            out += AgendaRow(AgendaRow.Kind.SECTION, "", "+${todayRows.size - (max - 1)} more today")
            return out
        }
        out += todayRows

        val tomorrowRows = tomorrowEvents.map(::eventRow) + dueTomorrow.map(::taskRow)
        // A section needs its heading and at least one line under it.
        val room = max - out.size - 1
        if (tomorrowRows.isNotEmpty() && room >= 1) {
            out += AgendaRow(AgendaRow.Kind.SECTION, "", "Tomorrow")
            out += tomorrowRows.take(room)
        }
        return out
    }

    // ───────────────────────── Money ─────────────────────────

    /** The bill to show: the earliest one (an overdue bill comes before one that is still ahead). */
    fun nextBill(items: List<HubItem>): HubItem? = items.filter { it.kind == HubItem.BILL }.minByOrNull { it.dueAt }

    /** "Next bill: Electricity · ₹1,200.00 · Tomorrow" or "Overdue: Rent · ₹15,000.00 · 3 days ago". */
    fun billLine(
        title: String, amountMinor: Long?, dueDay: Long, today: Long, symbol: String,
        relative: (Long, Long) -> String = { day, now -> Dates.relative(day, now) },
    ): String {
        val parts = buildList {
            add(clean(title, "Bill"))
            if (amountMinor != null && amountMinor > 0) add(Money.format(amountMinor, symbol))
            add(relative(dueDay, today))
        }
        return (if (dueDay < today) "Overdue: " else "Next bill: ") + parts.joinToString(SEP)
    }

    fun isOverdue(dueDay: Long, today: Long): Boolean = dueDay < today

    // ───────────────────────── Habits ─────────────────────────

    /** Habits scheduled for [today] (not archived, not deleted), in the order given, each with today's progress. */
    fun habitRows(habits: List<Habit>, checkins: List<HabitCheckin>, today: Long): List<HabitRow> {
        val bit = Dates.dayBit(today)
        val counts = checkins.filter { !it.deleted && it.date == today }.associate { it.habitId to it.count }
        return habits.filter { !it.archived && !it.deleted && (it.daysMask shr bit) and 1 == 1 }.map { h ->
            val target = h.targetPerDay.coerceAtLeast(1)
            val count = (counts[h.id] ?: 0).coerceAtLeast(0)
            val done = count >= target
            val name = clean(h.name, "Habit")
            val progress = if (target > 1) "  (${count.coerceAtMost(target)}/$target)" else ""
            HabitRow(h.id, name, done, "${if (done) MARK_DONE else MARK_OPEN}  $name$progress")
        }
    }

    fun habitSummary(rows: List<HabitRow>): String {
        val done = rows.count { it.done }
        return when {
            rows.isEmpty() -> "No habits today"
            done == rows.size -> "All ${rows.size} done"
            else -> "$done of ${rows.size} done"
        }
    }

    /** How many habit lines fit a widget that is [heightDp] tall (unknown height: a middle value). */
    fun habitRowCount(heightDp: Int): Int =
        if (heightDp <= 0) 4 else ((heightDp - 64) / 26).coerceIn(1, HABIT_MAX_ROWS)

    /** "+2 more" under the last visible habit, or "" when all of them fit. */
    fun moreLabel(total: Int, shown: Int): String = if (total > shown) "+${total - shown} more" else ""

    /** Titles come from user input: one line, trimmed, never blank. */
    private fun clean(text: String, fallback: String): String =
        text.replace('\n', ' ').replace('\r', ' ').trim().take(80).ifEmpty { fallback }
}
