package com.adone.app.feature.calendar.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.adone.app.core.database.entity.Recurrence
import com.adone.app.core.database.entity.TaskItem
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.DateInput
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.TimeInput
import com.adone.app.core.ui.tagsAsIds
import com.adone.app.core.util.Dates
import com.adone.app.feature.calendar.domain.QuickTask
import com.adone.app.feature.calendar.domain.TaskListItem
import com.adone.app.feature.calendar.domain.TaskPriority
import com.adone.app.feature.calendar.domain.TaskQuickAdd
import com.adone.app.feature.calendar.domain.TaskRecurrence
import com.adone.app.feature.calendar.domain.TaskRules
import com.adone.app.feature.calendar.domain.TaskSort
import com.adone.app.feature.calendar.domain.TaskView
import com.adone.app.feature.calendar.domain.TaskViews
import java.time.LocalDateTime

/** High = red, normal = blue, low = grey. The same level is always written out as "P1 · High" next to it. */
private fun priorityColor(priority: Int): Color = when (priority) {
    TaskRules.PRIORITY_HIGH -> AdColors.Bad
    TaskRules.PRIORITY_LOW -> AdColors.Outline
    else -> AdColors.Blue
}

/**
 * One task line, used by the agenda, the month view and the Tasks tab. The optional parameters add what
 * only the Tasks tab knows: sub-task indentation and progress, and the extra menu actions.
 */
@Composable
internal fun TaskRow(
    task: TaskItem, today: Long, onToggle: (Boolean) -> Unit, onEdit: () -> Unit, onDelete: () -> Unit,
    isSub: Boolean = false, parentTitle: String? = null, subDone: Int = 0, subTotal: Int = 0,
    onAddSub: (() -> Unit)? = null, onMove: (() -> Unit)? = null,
) {
    val due = task.dueDate
    val overdue = TaskViews.overdueDays(task, today)
    val parts = buildList {
        when {
            task.done -> add("Done" + (task.completedAt?.let { " ${Dates.relative(Dates.epochDayOf(it), today).lowercase()}" } ?: ""))
            due == null -> if (!isSub) add("No due date")
            // An overdue task rolls over: it stays on today's list until it is done or rescheduled.
            overdue > 0 -> add("Overdue by $overdue ${if (overdue == 1L) "day" else "days"} · rolled over from ${Dates.formatShort(due)}")
            else -> add("Due ${Dates.relative(due, today).lowercase()}" + (task.dueMinute?.let { ", ${Dates.formatTime(it)}" } ?: ""))
        }
        add(TaskPriority.label(task.priority))
        if (subTotal > 0) add("$subDone/$subTotal sub-tasks")
        if (task.recurrence != Recurrence.NONE) add(TaskRecurrence.label(task.recurrence))
        if (parentTitle != null) add("Sub-task of $parentTitle")
        if (task.project.isNotBlank() && !isSub) add(if (task.section.isBlank()) "#${task.project}" else "#${task.project} / ${task.section}")
    }
    val menu = buildList<Pair<String, () -> Unit>> {
        if (onAddSub != null && task.parentId == null && !task.done) add("Add sub-task" to onAddSub)
        if (onMove != null) add("Move to project" to onMove)
    }
    ListRow(
        title = task.title,
        subtitle = parts.joinToString(" · "),
        modifier = if (isSub) Modifier.padding(start = 28.dp) else Modifier,
        leading = {
            Checkbox(
                checked = task.done,
                onCheckedChange = onToggle,
                colors = CheckboxDefaults.colors(
                    checkedColor = priorityColor(task.priority), uncheckedColor = priorityColor(task.priority), checkmarkColor = AdColors.Black,
                ),
                modifier = Modifier.testTag("task_check_${task.title}").semantics {
                    contentDescription = if (task.done) "Mark ${task.title} as not done" else "Mark ${task.title} as done"
                },
            )
        },
        onClick = onEdit, onEdit = onEdit, onDelete = onDelete, extraMenu = menu,
    )
}

private fun viewLabel(view: TaskView): String = when (view) {
    TaskView.Today -> "Today"
    TaskView.Upcoming -> "Upcoming"
    TaskView.Inbox -> "Inbox"
    TaskView.All -> "All open"
    TaskView.Completed -> "Completed"
    is TaskView.Project -> "#${view.name}"
}

/** What quick add understood, in words, so nothing is applied silently. */
private fun describe(q: QuickTask, today: Long): String = buildList {
    q.dueDate?.let { add(Dates.relative(it, today) + (q.dueMinute?.let { m -> ", ${Dates.formatTime(m)} (reminder)" } ?: "")) }
    q.priority?.let { add(TaskPriority.label(it)) }
    q.project?.let { add("#$it") }
    if (q.recurrence != Recurrence.NONE) add(TaskRecurrence.label(q.recurrence))
}.joinToString(" · ")

@Composable
internal fun TasksTab(
    state: CalendarUiState, projects: List<String>, view: TaskView, onView: (TaskView) -> Unit,
    sort: TaskSort, onSort: (TaskSort) -> Unit,
    quickText: String, onQuickText: (String) -> Unit, onQuickAdd: () -> String?,
    onToggleTask: (TaskItem, Boolean) -> Unit, onEditTask: (String) -> Unit, onDeleteTask: (String) -> Unit,
    onAddSubTask: (String) -> Unit, onMoveTask: (String) -> Unit, onClearCompleted: () -> Unit,
) {
    val views = remember(projects) {
        listOf(TaskView.Today, TaskView.Upcoming, TaskView.Inbox, TaskView.All) + projects.map { TaskView.Project(it) } + TaskView.Completed
    }
    val items = remember(state.tasks, view, sort, state.today) {
        TaskViews.build(state.tasks, view, state.today, sort) { day -> "${Dates.relative(day, state.today)} · ${Dates.formatDay(day)}" }
    }
    var quickError by remember { mutableStateOf<String?>(null) }
    val parsed = remember(quickText) { if (quickText.isBlank()) null else TaskQuickAdd.parse(quickText, LocalDateTime.now()) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp)) {
        item(key = "quick") {
            Column {
                Row(verticalAlignment = Alignment.Top) {
                    TextInput(
                        quickText, { onQuickText(it); quickError = null }, "Quick add", error = quickError, maxLength = 200,
                        placeholder = "Buy milk tomorrow 6pm p1 #Home every week", modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = { quickError = onQuickAdd() }, modifier = Modifier.padding(top = 8.dp).testTag("task_quick_add")) { Text("Add") }
                }
                val understood = parsed?.let { describe(it, state.today) }.orEmpty()
                Text(
                    when {
                        parsed == null -> "Understands: today, tomorrow, a weekday, 6pm, p1–p3 or !!, #Project, every day/week/month/year."
                        understood.isEmpty() -> "Task: \"${parsed.title}\""
                        else -> "Task: \"${parsed.title}\" · $understood"
                    },
                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                )
            }
        }
        item(key = "views") {
            ChipRow(views, view, onView, label = { v -> "${viewLabel(v)} (${TaskViews.count(state.tasks, v, state.today)})" })
        }
        if (view != TaskView.Completed) {
            item(key = "sort") { DropdownInput("Sort by", TaskSort.entries, sort, onSort, optionLabel = { it.label }) }
        } else if (items.isNotEmpty()) {
            item(key = "clear") {
                SectionHeader("Most recently completed first", actionLabel = "Clear completed", onAction = onClearCompleted)
            }
        }
        if (items.isEmpty()) {
            item(key = "empty") {
                val (title, hint) = when {
                    state.tasks.isEmpty() -> "No tasks yet" to "Type a task above, or tap New task."
                    view == TaskView.Today -> "Nothing due today" to "Tasks due today, and overdue ones, appear here."
                    view == TaskView.Upcoming -> "Nothing in the next 7 days" to "Tasks due in the coming week appear here, grouped by day."
                    view == TaskView.Inbox -> "Inbox is empty" to "Tasks without a project land here."
                    view == TaskView.Completed -> "No completed tasks" to "Tick a task to mark it done."
                    view is TaskView.Project -> "No open tasks in this project" to "Add one above; it goes into #${view.name}."
                    else -> "All done" to "There are no open tasks."
                }
                EmptyState(Icons.Filled.CheckCircle, title, hint)
            }
        }
        items(items, key = { it.key }) { item ->
            when (item) {
                is TaskListItem.Header -> SectionHeader(item.title)
                is TaskListItem.Row -> TaskRow(
                    item.task, state.today,
                    onToggle = { onToggleTask(item.task, it) }, onEdit = { onEditTask(item.task.id) }, onDelete = { onDeleteTask(item.task.id) },
                    isSub = item.isSub, parentTitle = item.parentTitle, subDone = item.subDone, subTotal = item.subTotal,
                    onAddSub = { onAddSubTask(item.task.id) }, onMove = { onMoveTask(item.task.id) },
                )
            }
        }
    }
}

// ───────────────────────── Dialogs ─────────────────────────

/** [parent] is set when creating or editing a sub-task: it then follows its parent's project and section. */
@Composable
internal fun TaskForm(
    existing: TaskItem?, parent: TaskItem?, defaultProject: String, allTasks: List<TaskItem>, projects: List<String>,
    vm: CalendarViewModel, onClose: () -> Unit,
) {
    val isSub = parent != null || existing?.parentId != null
    var title by rememberSaveable { mutableStateOf(existing?.title ?: "") }
    var notes by rememberSaveable { mutableStateOf(existing?.notes ?: "") }
    var dueDate by rememberSaveable { mutableStateOf(existing?.dueDate) }
    var dueMinute by rememberSaveable { mutableStateOf(existing?.dueMinute) }
    var priority by rememberSaveable { mutableStateOf(existing?.priority ?: parent?.priority ?: TaskRules.PRIORITY_NORMAL) }
    var project by rememberSaveable { mutableStateOf(existing?.project ?: defaultProject) }
    var section by rememberSaveable { mutableStateOf(existing?.section ?: "") }
    var recurrence by rememberSaveable { mutableStateOf(existing?.recurrence ?: Recurrence.NONE) }
    var errors by remember { mutableStateOf(TaskFormErrors()) }

    FormDialog(
        title = when {
            existing != null -> if (isSub) "Edit sub-task" else "Edit task"
            parent != null -> "New sub-task"
            else -> "New task"
        },
        onDismiss = onClose,
        onSave = {
            errors = vm.saveTask(existing, parent, title, notes, dueDate, dueMinute, priority, project, section, recurrence)
            if (errors.ok) onClose()
        },
    ) {
        if (parent != null) Text("Sub-task of \"${parent.title}\"", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        TextInput(title, { title = it }, "Title", error = errors.title, maxLength = 120)
        TextInput(notes, { notes = it }, "Notes", singleLine = false, maxLength = 2000)
        DateInput("Due date", dueDate, { dueDate = it }, allowClear = true)
        TimeInput("Due time (sets a reminder)", dueMinute, { dueMinute = it }, error = errors.dueTime, allowClear = true)
        DropdownInput("Priority", TaskRules.priorities.reversed(), priority, { priority = it }, optionLabel = { TaskPriority.label(it) })
        if (!isSub) {
            DropdownInput("Repeat", Recurrence.all, recurrence, { recurrence = it }, optionLabel = { TaskRecurrence.label(it) })
            if (recurrence != Recurrence.NONE) {
                Text(
                    "When you complete it, the next one is created from its due date with the same reminder time.",
                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                )
            }
            TextInput(project, { project = it }, "Project (empty = Inbox)", maxLength = TaskQuickAdd.MAX_PROJECT)
            if (projects.isNotEmpty()) ChipRow(projects, project.trim().takeIf { it in projects }, { project = it }, label = { "#$it" })
            if (project.isNotBlank()) {
                TextInput(section, { section = it }, "Section (optional)", maxLength = 60)
                val sections = remember(allTasks, project) { TaskViews.sections(allTasks, project.trim()) }
                if (sections.isNotEmpty()) ChipRow(sections, section.trim().takeIf { it in sections }, { section = it })
            }
        } else {
            Text("A sub-task stays in its parent's project and section.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        }
    }
}

@Composable
internal fun MoveTaskDialog(task: TaskItem, projects: List<String>, vm: CalendarViewModel, onClose: () -> Unit) {
    var project by rememberSaveable { mutableStateOf(task.project) }
    var error by remember { mutableStateOf<String?>(null) }
    FormDialog(
        title = "Move to project", onDismiss = onClose, saveLabel = "Move",
        onSave = {
            error = vm.moveToProject(task, project)
            if (error == null) onClose()
        },
    ) {
        Text("\"${task.title}\"" + if (task.parentId != null) " will become a task of its own when moved to another project." else " and its sub-tasks move together.",
            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        TextInput(project, { project = it }, "Project (empty = Inbox)", error = error, maxLength = TaskQuickAdd.MAX_PROJECT)
        if (projects.isNotEmpty()) ChipRow(projects, project.trim().takeIf { it in projects }, { project = it }, label = { "#$it" })
        TextButton(onClick = { project = "" }) { Text("Move to Inbox (no project)") }
    }
}

/** Asked when a task is ticked while some of its sub-tasks are still open. */
@Composable
internal fun CompleteParentDialog(title: String, open: Int, onAll: () -> Unit, onOnlyThis: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.tagsAsIds(),
        containerColor = AdColors.Surface2,
        title = { Text("Complete sub-tasks too?") },
        text = { Text("\"$title\" still has $open open ${if (open == 1) "sub-task" else "sub-tasks"}.") },
        confirmButton = { TextButton(onClick = onAll, modifier = Modifier.testTag("dialog_confirm")) { Text("Complete all") } },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("dialog_cancel")) { Text("Cancel") }
                TextButton(onClick = onOnlyThis) { Text("Only this task") }
            }
        },
    )
}
