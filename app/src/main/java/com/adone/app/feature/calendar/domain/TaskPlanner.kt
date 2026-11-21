package com.adone.app.feature.calendar.domain

import com.adone.app.core.database.entity.Recurrence
import com.adone.app.core.database.entity.TaskItem
import com.adone.app.core.reminders.Recur
import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters

// ───────────────────────── Quick add ─────────────────────────

/** What the quick-add line was understood as. Anything not recognised stays in [title]. */
data class QuickTask(
    val title: String,
    val dueDate: Long? = null,
    val dueMinute: Int? = null,
    /** TaskRules.PRIORITY_*, or null when the text named none. */
    val priority: Int? = null,
    val project: String? = null,
    val recurrence: String = Recurrence.NONE,
) {
    val valid: Boolean get() = title.isNotBlank()
}

/**
 * Deterministic one-line task entry (unit tested with an injected "now"), for example
 * `Buy milk tomorrow 6pm p1 #Home every week`.
 *
 * Recognised, in any order, as whole words:
 * - priority: `p1` (high), `p2` (normal), `p3` (low), `!!` (high)
 * - project: `#Name` (use `_` for a space: `#Side_project`)
 * - repeat: `every day|week|month|year`, `daily`, `weekly`, `monthly`, `yearly`
 * - date: `today`, `tomorrow`, a weekday name (the next one, never today), `next week`, `in N days`,
 *   `yyyy-mm-dd`, `dd/mm` or `dd/mm/yyyy`
 * - time: `6pm`, `6:30pm`, `18:30`, `noon`, `midnight`, or `at 9` (24-hour clock when no am/pm is given)
 *
 * A time without a date means today, or tomorrow when that time has already passed.
 * A repeat without a date starts today.
 */
object TaskQuickAdd {
    const val MAX_TITLE = 120
    const val MAX_PROJECT = 60

    private val WEEKDAYS = mapOf(
        "monday" to DayOfWeek.MONDAY, "tuesday" to DayOfWeek.TUESDAY, "wednesday" to DayOfWeek.WEDNESDAY,
        "thursday" to DayOfWeek.THURSDAY, "friday" to DayOfWeek.FRIDAY, "saturday" to DayOfWeek.SATURDAY, "sunday" to DayOfWeek.SUNDAY,
    )
    private val EVERY = mapOf(
        "day" to Recurrence.DAILY, "week" to Recurrence.WEEKLY, "month" to Recurrence.MONTHLY, "year" to Recurrence.YEARLY,
    )
    private val SINGLE_REPEAT = mapOf(
        "daily" to Recurrence.DAILY, "weekly" to Recurrence.WEEKLY, "monthly" to Recurrence.MONTHLY, "yearly" to Recurrence.YEARLY,
    )
    private val PRIORITY = mapOf("p1" to TaskRules.PRIORITY_HIGH, "p2" to TaskRules.PRIORITY_NORMAL, "p3" to TaskRules.PRIORITY_LOW, "!!" to TaskRules.PRIORITY_HIGH)
    private val TIME_12 = Regex("""^(\d{1,2})(?::(\d{2}))?(am|pm)$""")
    private val TIME_24 = Regex("""^(\d{1,2}):(\d{2})$""")
    private val HOUR = Regex("""^\d{1,2}$""")
    private val ISO = Regex("""^(\d{4})-(\d{1,2})-(\d{1,2})$""")
    private val SLASH = Regex("""^(\d{1,2})/(\d{1,2})(?:/(\d{4}))?$""")
    private val PROJECT = Regex("""^#([\p{L}\p{N}][\p{L}\p{N}_\-]*)$""")

    private fun time(word: String): Int? {
        when (word) { "noon" -> return 12 * 60; "midnight" -> return 0 }
        TIME_12.matchEntire(word)?.let { m ->
            val h = m.groupValues[1].toInt()
            val min = m.groupValues[2].ifEmpty { "0" }.toInt()
            if (h !in 1..12 || min !in 0..59) return null
            return ((h % 12) + if (m.groupValues[3] == "pm") 12 else 0) * 60 + min
        }
        TIME_24.matchEntire(word)?.let { m ->
            val h = m.groupValues[1].toInt()
            val min = m.groupValues[2].toInt()
            return if (h in 0..23 && min in 0..59) h * 60 + min else null
        }
        return null
    }

    private fun date(y: Int, m: Int, d: Int): LocalDate? = try {
        LocalDate.of(y, m, d)
    } catch (e: DateTimeException) {
        null
    }

    fun parse(text: String, now: LocalDateTime): QuickTask {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val used = BooleanArray(words.size)
        val lower = words.map { it.lowercase() }
        val today = now.toLocalDate()

        var due: LocalDate? = null
        var minute: Int? = null
        var priority: Int? = null
        var project: String? = null
        var recurrence = Recurrence.NONE

        var i = 0
        while (i < words.size) {
            val w = lower[i]
            val next = lower.getOrNull(i + 1)
            val afterNext = lower.getOrNull(i + 2)
            when {
                priority == null && w in PRIORITY -> { priority = PRIORITY[w]; used[i] = true }
                project == null && PROJECT.matches(words[i]) -> {
                    project = words[i].drop(1).replace('_', ' ').trim().take(MAX_PROJECT); used[i] = true
                }
                recurrence == Recurrence.NONE && w == "every" && next in EVERY -> {
                    recurrence = EVERY.getValue(next!!); used[i] = true; used[i + 1] = true; i++
                }
                recurrence == Recurrence.NONE && w in SINGLE_REPEAT -> { recurrence = SINGLE_REPEAT.getValue(w); used[i] = true }
                due == null && w == "today" -> { due = today; used[i] = true }
                due == null && w == "tomorrow" -> { due = today.plusDays(1); used[i] = true }
                due == null && w == "next" && next == "week" -> { due = today.plusWeeks(1); used[i] = true; used[i + 1] = true; i++ }
                due == null && w == "in" && next != null && HOUR.matches(next) && (afterNext == "days" || afterNext == "day") -> {
                    due = today.plusDays(next.toLong()); used[i] = true; used[i + 1] = true; used[i + 2] = true; i += 2
                }
                due == null && w in WEEKDAYS -> {
                    due = today.with(TemporalAdjusters.next(WEEKDAYS.getValue(w))); used[i] = true
                    // "on friday" / "next friday": the little word belongs to the date, not the title.
                    if (i > 0 && !used[i - 1] && lower[i - 1] in setOf("on", "next")) used[i - 1] = true
                }
                due == null && ISO.matches(w) -> ISO.matchEntire(w)!!.let { m ->
                    date(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())?.let { due = it; used[i] = true }
                }
                due == null && SLASH.matches(w) -> SLASH.matchEntire(w)!!.let { m ->
                    val day = m.groupValues[1].toInt()
                    val month = m.groupValues[2].toInt()
                    val explicitYear = m.groupValues[3].toIntOrNull()
                    val candidate = date(explicitYear ?: today.year, month, day)
                    // Without a year, a date that has already passed means next year.
                    val resolved = if (candidate != null && explicitYear == null && candidate.isBefore(today)) date(today.year + 1, month, day) else candidate
                    if (resolved != null) { due = resolved; used[i] = true }
                }
                minute == null && w == "at" && next != null && (time(next) != null || (HOUR.matches(next) && next.toInt() in 0..23)) -> {
                    minute = time(next) ?: (next.toInt() * 60); used[i] = true; used[i + 1] = true; i++
                }
                minute == null && time(w) != null -> { minute = time(w); used[i] = true }
            }
            i++
        }

        if (due == null && minute != null) {
            due = if (minute > now.hour * 60 + now.minute) today else today.plusDays(1)
        }
        if (due == null && recurrence != Recurrence.NONE) due = today

        val title = words.filterIndexed { index, _ -> !used[index] }.joinToString(" ").trim().take(MAX_TITLE)
        return QuickTask(title, due?.toEpochDay(), minute, priority, project?.ifBlank { null }, recurrence)
    }
}

// ───────────────────────── Repeating tasks ─────────────────────────

/** Recurrence of tasks (unit tested). Dates are epoch days. */
object TaskRecurrence {
    private const val DAY_MS = 86_400_000L

    /**
     * The next due date of a repeating task completed on [today]: the series continues from the task's own
     * due date (so "monthly on the 31st" stays on the last day of shorter months), skipping any occurrences
     * that are already in the past. A task without a due date repeats from [today]. Null when it does not repeat.
     */
    fun nextDue(dueDate: Long?, recurrence: String, today: Long): Long? {
        if (recurrence == Recurrence.NONE || recurrence !in Recurrence.all) return null
        val anchorDay = dueDate ?: today
        // Noon UTC keeps the arithmetic clear of daylight-saving shifts; only the date part is used.
        val anchor = anchorDay * DAY_MS + DAY_MS / 2
        val after = maxOf(anchorDay, today - 1) * DAY_MS + DAY_MS / 2
        val next = Recur.nextAfter(anchor, recurrence, after, ZoneOffset.UTC) ?: return null
        return Math.floorDiv(next, DAY_MS)
    }

    /**
     * The task that replaces a completed repeating task: same content, next due date, open again.
     * Null when [task] does not repeat.
     */
    fun nextOccurrence(task: TaskItem, today: Long, newId: String, now: Long): TaskItem? {
        val due = nextDue(task.dueDate, task.recurrence, today) ?: return null
        return task.copy(id = newId, dueDate = due, done = false, completedAt = null, createdAt = now, updatedAt = now, deleted = false)
    }

    fun label(recurrence: String): String = when (recurrence) {
        Recurrence.DAILY -> "Every day"
        Recurrence.WEEKLY -> "Every week"
        Recurrence.MONTHLY -> "Every month"
        Recurrence.YEARLY -> "Every year"
        else -> "Does not repeat"
    }
}

// ───────────────────────── Views ─────────────────────────

enum class TaskSort(val label: String) { DUE("Due date"), PRIORITY("Priority"), CREATED("Newest first") }

/** Which list the Tasks tab shows. [key] is what the screen saves; a project view is "p:<name>". */
sealed class TaskView(val key: String) {
    data object Today : TaskView("today")
    data object Upcoming : TaskView("upcoming")
    data object Inbox : TaskView("inbox")
    data object All : TaskView("all")
    data object Completed : TaskView("done")
    data class Project(val name: String) : TaskView("p:$name")

    companion object {
        fun fromKey(key: String, projects: List<String>): TaskView = when {
            key == Upcoming.key -> Upcoming
            key == Inbox.key -> Inbox
            key == All.key -> All
            key == Completed.key -> Completed
            // A project that no longer has any task falls back to Today.
            key.startsWith("p:") && key.drop(2) in projects -> Project(key.drop(2))
            else -> Today
        }
    }
}

sealed interface TaskListItem {
    val key: String

    data class Header(override val key: String, val title: String) : TaskListItem

    /**
     * One task. [isSub] rows are shown indented under their parent; [parentTitle] is set when a sub-task
     * appears on its own (its parent is not in this view). [subDone]/[subTotal] is the parent's "2/5".
     */
    data class Row(
        override val key: String, val task: TaskItem, val isSub: Boolean = false, val parentTitle: String? = null,
        val subDone: Int = 0, val subTotal: Int = 0,
    ) : TaskListItem
}

/** Builds the lists of the Tasks tab (unit tested). */
object TaskViews {
    const val UPCOMING_DAYS = 7

    /** Projects in use, alphabetical (case-insensitive), from tasks that are not deleted. */
    fun projects(tasks: List<TaskItem>): List<String> =
        tasks.asSequence().filter { !it.deleted && it.project.isNotBlank() }.map { it.project.trim() }.distinct().sortedBy { it.lowercase() }.toList()

    /** Sections in use inside [project], in order of first appearance. */
    fun sections(tasks: List<TaskItem>, project: String): List<String> =
        tasks.asSequence().filter { !it.deleted && it.project == project && it.section.isNotBlank() }
            .sortedBy { it.createdAt }.map { it.section.trim() }.distinct().toList()

    fun comparator(sort: TaskSort): Comparator<TaskItem> = when (sort) {
        TaskSort.DUE -> compareBy<TaskItem>({ it.dueDate == null }, { it.dueDate ?: 0L }, { it.dueMinute ?: 1440 }, { -it.priority }, { it.createdAt })
        TaskSort.PRIORITY -> compareBy<TaskItem>({ -it.priority }, { it.dueDate == null }, { it.dueDate ?: 0L }, { it.createdAt })
        TaskSort.CREATED -> compareByDescending<TaskItem> { it.createdAt }.thenBy { it.title.lowercase() }
    }

    private fun inView(t: TaskItem, view: TaskView, today: Long): Boolean = when (view) {
        TaskView.Today -> !t.done && t.dueDate != null && t.dueDate <= today
        TaskView.Upcoming -> !t.done && t.dueDate != null && t.dueDate > today && t.dueDate <= today + UPCOMING_DAYS
        TaskView.Inbox -> !t.done && t.project.isBlank()
        TaskView.All -> !t.done
        TaskView.Completed -> t.done
        is TaskView.Project -> !t.done && t.project == view.name
    }

    /** Number shown on a view's chip: every task (sub-tasks included) that belongs to it. */
    fun count(tasks: List<TaskItem>, view: TaskView, today: Long): Int = tasks.count { !it.deleted && inView(it, view, today) }

    /** Sub-task progress of [parentId]: done to total. */
    fun progress(tasks: List<TaskItem>, parentId: String): Pair<Int, Int> {
        val subs = tasks.filter { !it.deleted && it.parentId == parentId }
        return subs.count { it.done } to subs.size
    }

    /** Days a task is overdue (0 when it is not). */
    fun overdueDays(task: TaskItem, today: Long): Long =
        if (TaskRules.isOverdue(task, today)) today - task.dueDate!! else 0

    /**
     * The rows of [view]. A matching top-level task is followed by its open sub-tasks; a matching sub-task
     * whose parent is not in the view appears on its own, labelled with its parent. Upcoming is grouped by
     * day, a project by section, and Today puts overdue tasks under their own heading.
     */
    fun build(tasks: List<TaskItem>, view: TaskView, today: Long, sort: TaskSort, dayLabel: (Long) -> String = { it.toString() }): List<TaskListItem> {
        val live = tasks.filter { !it.deleted }
        val byId = live.associateBy { it.id }
        val children = live.filter { it.parentId != null && it.parentId in byId }.groupBy { it.parentId!! }
        val order = if (view == TaskView.Completed) compareByDescending<TaskItem> { it.completedAt ?: it.updatedAt } else comparator(sort)

        val matching = live.filter { inView(it, view, today) }
        val matchingIds = matching.map { it.id }.toSet()
        // Top-level rows: real top-level tasks, plus sub-tasks whose parent is not shown here (or no longer exists).
        val tops = matching.filter { it.parentId == null || it.parentId !in matchingIds }.sortedWith(order)

        fun rows(top: TaskItem): List<TaskListItem.Row> {
            val parent = top.parentId?.let { byId[it] }
            if (top.parentId != null && parent != null) {
                return listOf(TaskListItem.Row("t:${top.id}", top, parentTitle = parent.title))
            }
            val subs = children[top.id].orEmpty()
            val head = TaskListItem.Row("t:${top.id}", top, subDone = subs.count { it.done }, subTotal = subs.size)
            // Under a completed parent every sub-task is listed; otherwise only the ones still open.
            val shown = subs.filter { view == TaskView.Completed || !it.done }.sortedWith(comparator(TaskSort.CREATED).reversed())
            return listOf(head) + shown.map { TaskListItem.Row("s:${top.id}:${it.id}", it, isSub = true) }
        }

        fun group(key: String, title: String, items: List<TaskItem>): List<TaskListItem> =
            if (items.isEmpty()) emptyList() else listOf(TaskListItem.Header("h:$key", "$title (${items.size})")) + items.flatMap { rows(it) }

        return when (view) {
            TaskView.Today -> {
                val overdue = tops.filter { TaskRules.isOverdue(it, today) }
                val due = tops.filter { !TaskRules.isOverdue(it, today) }
                if (overdue.isEmpty()) due.flatMap { rows(it) } else group("overdue", "Overdue", overdue) + group("today", "Due today", due)
            }
            TaskView.Upcoming -> tops.groupBy { it.dueDate!! }.toSortedMap().flatMap { (day, items) -> group("d$day", dayLabel(day), items) }
            is TaskView.Project -> {
                val loose = tops.filter { it.section.isBlank() }
                val sectioned = tops.filter { it.section.isNotBlank() }.groupBy { it.section }
                val names = sections(live, view.name).filter { it in sectioned } + sectioned.keys.filter { it !in sections(live, view.name) }
                loose.flatMap { rows(it) } + names.flatMap { name -> group("sec:$name", name, sectioned.getValue(name)) }
            }
            else -> tops.flatMap { rows(it) }
        }
    }
}

/** Priority wording: a short tag and a full label, so the level never depends on colour alone. */
object TaskPriority {
    /** "P1", "P2", "P3" as typed in quick add. */
    fun tag(priority: Int): String = when (priority) {
        TaskRules.PRIORITY_HIGH -> "P1"
        TaskRules.PRIORITY_LOW -> "P3"
        else -> "P2"
    }

    /** "P1 · High" */
    fun label(priority: Int): String = "${tag(priority)} · ${TaskRules.priorityLabel(priority)}"
}
