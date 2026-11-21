package com.adone.app.feature.calendar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.adone.app.core.database.entity.CalendarEvent
import com.adone.app.core.database.entity.Recurrence
import com.adone.app.core.database.entity.TaskItem
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DateInput
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.TimeInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.util.Dates
import com.adone.app.feature.calendar.data.CalendarRepository
import com.adone.app.feature.calendar.domain.CalendarLogic
import com.adone.app.feature.calendar.domain.TaskSort
import com.adone.app.feature.calendar.domain.TaskView
import com.adone.app.feature.calendar.domain.TaskViews
import com.adone.app.feature.calendar.domain.TaskRules
import java.time.YearMonth

private const val TAB_AGENDA = 0
private const val TAB_MONTH = 1
private const val TAB_TASKS = 2
private const val NO_REMINDER = -1

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarScreen(onBack: () -> Unit) {
    val vm = adViewModel { CalendarViewModel(CalendarRepository(it)) }
    val state by vm.state.collectState()

    // Only ids / flags are saved, so rotation and process death keep the open dialog and selection.
    var tab by rememberSaveable { mutableStateOf(TAB_AGENDA) }
    var monthKey by rememberSaveable { mutableStateOf(Dates.monthKey(Dates.today())) }
    var selectedDay by rememberSaveable { mutableStateOf(Dates.today()) }
    var taskViewKey by rememberSaveable { mutableStateOf(TaskView.Today.key) }
    var taskSort by rememberSaveable { mutableStateOf(TaskSort.DUE.name) }
    var quickText by rememberSaveable { mutableStateOf("") }
    var newEventDay by rememberSaveable { mutableStateOf<Long?>(null) }
    var editEventId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteEventId by rememberSaveable { mutableStateOf<String?>(null) }
    var newTask by rememberSaveable { mutableStateOf(false) }
    var editTaskId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteTaskId by rememberSaveable { mutableStateOf<String?>(null) }
    var subTaskParentId by rememberSaveable { mutableStateOf<String?>(null) }
    var moveTaskId by rememberSaveable { mutableStateOf<String?>(null) }
    var completeParentId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmClearCompleted by rememberSaveable { mutableStateOf(false) }

    val projects = remember(state.tasks) { TaskViews.projects(state.tasks) }
    val taskView = TaskView.fromKey(taskViewKey, projects)

    /** Ticking a parent that still has open sub-tasks asks what to do with them first. */
    fun requestToggle(task: TaskItem, done: Boolean) {
        if (done && task.parentId == null && state.tasks.any { it.parentId == task.id && !it.done }) completeParentId = task.id
        else vm.setTaskDone(task, done)
    }

    LaunchedEffect(monthKey) { vm.showMonth(monthKey) }

    ScreenScaffold(
        title = "Calendar & Tasks",
        onBack = onBack,
        fab = {
            if (tab == TAB_TASKS) AddFab("New task") { newTask = true }
            else AddFab("New event") { newEventDay = if (tab == TAB_MONTH) selectedDay else state.today }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            PrimaryTabRow(selectedTabIndex = tab, containerColor = AdColors.Black, contentColor = AdColors.Blue) {
                listOf("Agenda", "Month", "Tasks").forEachIndexed { i, label ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(label) }, modifier = Modifier.testTag("tab_$label"))
                }
            }
            if (state.loading) {
                CenterMessage("Loading…")
            } else when (tab) {
                TAB_AGENDA -> AgendaTab(
                    state,
                    onEditEvent = { editEventId = it }, onDeleteEvent = { deleteEventId = it },
                    onToggleTask = { t, done -> requestToggle(t, done) },
                    onEditTask = { editTaskId = it }, onDeleteTask = { deleteTaskId = it },
                )
                TAB_MONTH -> MonthTab(
                    state, monthKey, selectedDay,
                    onMonth = { key, day -> monthKey = key; selectedDay = day },
                    onSelectDay = { selectedDay = it },
                    onAddEvent = { newEventDay = selectedDay },
                    onEditEvent = { editEventId = it }, onDeleteEvent = { deleteEventId = it },
                    onToggleTask = { t, done -> requestToggle(t, done) },
                    onEditTask = { editTaskId = it }, onDeleteTask = { deleteTaskId = it },
                )
                else -> TasksTab(
                    state = state, projects = projects, view = taskView, onView = { taskViewKey = it.key },
                    sort = TaskSort.entries.firstOrNull { it.name == taskSort } ?: TaskSort.DUE, onSort = { taskSort = it.name },
                    quickText = quickText, onQuickText = { quickText = it },
                    onQuickAdd = { vm.quickAdd(quickText, (taskView as? TaskView.Project)?.name ?: "").also { error -> if (error == null) quickText = "" } },
                    onToggleTask = { t, done -> requestToggle(t, done) },
                    onEditTask = { editTaskId = it }, onDeleteTask = { deleteTaskId = it },
                    onAddSubTask = { subTaskParentId = it }, onMoveTask = { moveTaskId = it },
                    onClearCompleted = { confirmClearCompleted = true },
                )
            }
        }
    }

    newEventDay?.let { day -> EventForm(null, day, state.today, vm, onClose = { newEventDay = null }) }
    state.events[editEventId]?.let { event -> EventForm(event, Dates.epochDayOf(event.startMillis), state.today, vm, onClose = { editEventId = null }) }
    state.events[deleteEventId]?.let { event ->
        ConfirmDialog(
            title = "Delete event?",
            text = if (event.recurrence != Recurrence.NONE) "\"${event.title}\" repeats. The whole series and its reminder will be deleted."
            else "\"${event.title}\" and its reminder will be deleted.",
            onConfirm = { vm.deleteEvent(event.id); deleteEventId = null },
            onDismiss = { deleteEventId = null },
        )
    }
    if (newTask) TaskForm(null, null, (taskView as? TaskView.Project)?.name ?: "", state.tasks, projects, vm, onClose = { newTask = false })
    state.tasks.firstOrNull { it.id == editTaskId }?.let { task ->
        TaskForm(task, state.tasks.firstOrNull { it.id == task.parentId }, task.project, state.tasks, projects, vm, onClose = { editTaskId = null })
    }
    state.tasks.firstOrNull { it.id == subTaskParentId }?.let { parent ->
        TaskForm(null, parent, parent.project, state.tasks, projects, vm, onClose = { subTaskParentId = null })
    }
    state.tasks.firstOrNull { it.id == moveTaskId }?.let { task -> MoveTaskDialog(task, projects, vm, onClose = { moveTaskId = null }) }
    state.tasks.firstOrNull { it.id == deleteTaskId }?.let { task ->
        val subs = state.tasks.count { it.parentId == task.id }
        ConfirmDialog(
            title = "Delete task?",
            text = "\"${task.title}\" will be deleted" + when (subs) {
                0 -> "."
                1 -> ", together with its sub-task."
                else -> ", together with its $subs sub-tasks."
            },
            onConfirm = { vm.deleteTask(task.id); deleteTaskId = null },
            onDismiss = { deleteTaskId = null },
        )
    }
    state.tasks.firstOrNull { it.id == completeParentId }?.let { task ->
        val open = state.tasks.count { it.parentId == task.id && !it.done }
        CompleteParentDialog(
            task.title, open,
            onAll = { vm.setTaskDone(task, true, withSubtasks = true); completeParentId = null },
            onOnlyThis = { vm.setTaskDone(task, true); completeParentId = null },
            onDismiss = { completeParentId = null },
        )
    }
    if (confirmClearCompleted) {
        val done = state.tasks.count { it.done }
        ConfirmDialog(
            title = "Clear completed tasks?",
            text = "$done completed ${if (done == 1) "task" else "tasks"} will be deleted. Open tasks are not touched.",
            confirmLabel = "Clear",
            onConfirm = { vm.clearCompleted(); confirmClearCompleted = false },
            onDismiss = { confirmClearCompleted = false },
        )
    }
}

// ───────────────────────── Agenda ─────────────────────────

@Composable
private fun AgendaTab(
    state: CalendarUiState,
    onEditEvent: (String) -> Unit, onDeleteEvent: (String) -> Unit,
    onToggleTask: (TaskItem, Boolean) -> Unit, onEditTask: (String) -> Unit, onDeleteTask: (String) -> Unit,
) {
    if (state.agenda.isEmpty() && state.overdue.isEmpty()) {
        EmptyState(Icons.Filled.DateRange, "Nothing in the next 14 days", "Add an event, or a task with a due date, and it will show up here.")
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp)) {
        if (state.overdue.isNotEmpty()) {
            item(key = "h:overdue") { SectionHeader("Overdue tasks (${state.overdue.size})") }
            items(state.overdue, key = { "ov:${it.id}" }) { task ->
                TaskRow(task, state.today, onToggle = { onToggleTask(task, it) }, onEdit = { onEditTask(task.id) }, onDelete = { onDeleteTask(task.id) })
            }
        }
        state.agenda.forEach { day ->
            item(key = "h:${day.day}") {
                SectionHeader("${Dates.relative(day.day, state.today)} · ${Dates.formatDay(day.day)}")
            }
            items(day.events, key = { "o:${day.day}:${it.event.id}:${it.start}" }) { o ->
                EventRow(o, day.day, onEdit = { onEditEvent(o.event.id) }, onDelete = { onDeleteEvent(o.event.id) })
            }
            items(day.tasks, key = { "t:${day.day}:${it.id}" }) { task ->
                TaskRow(task, state.today, onToggle = { onToggleTask(task, it) }, onEdit = { onEditTask(task.id) }, onDelete = { onDeleteTask(task.id) })
            }
        }
    }
}

private fun occurrenceTime(o: EventOccurrence, day: Long): String {
    if (o.event.allDay) return "All day"
    val startDay = Dates.epochDayOf(o.start)
    val endDay = Dates.epochDayOf(o.end)
    return when {
        startDay == endDay && o.start == o.end -> Dates.formatTimeOf(o.start)
        startDay == endDay -> "${Dates.formatTimeOf(o.start)} – ${Dates.formatTimeOf(o.end)}"
        day == startDay -> "From ${Dates.formatTimeOf(o.start)}"
        day == endDay -> "Until ${Dates.formatTimeOf(o.end)}"
        else -> "All day"
    }
}

@Composable
private fun EventRow(o: EventOccurrence, day: Long, onEdit: () -> Unit, onDelete: () -> Unit) {
    val e = o.event
    val parts = buildList {
        add(occurrenceTime(o, day))
        if (e.location.isNotBlank()) add(e.location)
        if (e.recurrence != Recurrence.NONE) add(CalendarLogic.recurrenceLabel(e.recurrence))
        if (e.reminderMinutesBefore != null) add("Reminder on")
    }
    ListRow(
        title = e.title,
        subtitle = parts.joinToString(" · "),
        leading = { Icon(Icons.Filled.DateRange, contentDescription = "Event", tint = AdColors.Blue) },
        onClick = onEdit, onEdit = onEdit, onDelete = onDelete,
    )
}

// TaskRow, the Tasks tab and the task dialogs live in TasksUi.kt.

// ───────────────────────── Month ─────────────────────────

@Composable
private fun MonthTab(
    state: CalendarUiState, monthKey: Int, selectedDay: Long,
    onMonth: (Int, Long) -> Unit, onSelectDay: (Long) -> Unit, onAddEvent: () -> Unit,
    onEditEvent: (String) -> Unit, onDeleteEvent: (String) -> Unit,
    onToggleTask: (TaskItem, Boolean) -> Unit, onEditTask: (String) -> Unit, onDeleteTask: (String) -> Unit,
) {
    val ym = Dates.yearMonth(monthKey)
    val weeks = remember(monthKey) { CalendarLogic.monthGrid(ym) }
    val selected = state.monthDays[selectedDay] ?: DayAgenda(selectedDay)

    fun goTo(target: YearMonth) {
        val key = Dates.monthKey(target)
        // Land on today when it is in the month, otherwise on the 1st.
        onMonth(key, if (Dates.monthKey(state.today) == key) state.today else Dates.monthStart(target))
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 96.dp)) {
        item(key = "grid") {
            Column {
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { goTo(ym.minusMonths(1)) }, modifier = Modifier.testTag("month_prev")) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous month")
                    }
                    Text(
                        Dates.formatMonth(ym), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                    TextButton(onClick = { goTo(YearMonth.from(Dates.date(state.today))) }, modifier = Modifier.testTag("month_today")) { Text("Today") }
                    IconButton(onClick = { goTo(ym.plusMonths(1)) }, modifier = Modifier.testTag("month_next")) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next month")
                    }
                }
                Row(Modifier.fillMaxWidth().clearAndSetSemantics {}) {
                    listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").forEach { name ->
                        Text(
                            name, style = MaterialTheme.typography.labelSmall, color = AdColors.TextDim,
                            textAlign = TextAlign.Center, modifier = Modifier.weight(1f).padding(vertical = 4.dp),
                        )
                    }
                }
                weeks.forEach { week ->
                    Row(Modifier.fillMaxWidth()) {
                        week.forEach { day ->
                            val info = day?.let { state.monthDays[it] }
                            DayCell(
                                day = day, isToday = day == state.today, isSelected = day == selectedDay,
                                events = info?.events?.size ?: 0, tasks = info?.openTasks ?: 0,
                                onClick = { if (day != null) onSelectDay(day) },
                            )
                        }
                    }
                }
            }
        }
        item(key = "h:selected") {
            SectionHeader(
                "${Dates.formatDay(selectedDay)} · ${CalendarLogic.dayMarkerDescription(selected.events.size, selected.openTasks)}",
                modifier = Modifier.padding(horizontal = 4.dp), actionLabel = "Add event", onAction = onAddEvent,
            )
        }
        if (selected.events.isEmpty() && selected.tasks.isEmpty()) {
            item(key = "empty") {
                Text(
                    "No events or tasks on this day.", color = AdColors.TextDim, style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 12.dp),
                )
            }
        }
        items(selected.events, key = { "o:${it.event.id}:${it.start}" }) { o ->
            EventRow(o, selectedDay, onEdit = { onEditEvent(o.event.id) }, onDelete = { onDeleteEvent(o.event.id) })
        }
        items(selected.tasks, key = { "t:${it.id}" }) { task ->
            TaskRow(task, state.today, onToggle = { onToggleTask(task, it) }, onEdit = { onEditTask(task.id) }, onDelete = { onDeleteTask(task.id) })
        }
    }
}

@Composable
private fun RowScope.DayCell(day: Long?, isToday: Boolean, isSelected: Boolean, events: Int, tasks: Int, onClick: () -> Unit) {
    if (day == null) {
        Spacer(Modifier.weight(1f).height(52.dp))
        return
    }
    val shape = RoundedCornerShape(12.dp)
    val description = buildString {
        append(Dates.formatDay(day))
        if (isToday) append(", today")
        append(", ").append(CalendarLogic.dayMarkerDescription(events, tasks))
    }
    Box(
        Modifier.weight(1f).height(52.dp).padding(1.dp).clip(shape)
            .then(if (isSelected) Modifier.background(AdColors.BlueDim) else Modifier)
            .then(if (isToday) Modifier.border(2.dp, AdColors.Blue, shape) else Modifier)
            .selectable(selected = isSelected, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .testTag("day_$day"),
        contentAlignment = Alignment.Center,
    ) {
        Column(Modifier.clearAndSetSemantics {}, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                Dates.date(day).dayOfMonth.toString(),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (isToday || isSelected) FontWeight.Bold else FontWeight.Normal,
                color = AdColors.Text,
            )
            Spacer(Modifier.height(3.dp))
            // Marker: a dot per kind (round = events, square = tasks due). The cell's description carries the counts.
            Row(Modifier.height(6.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                if (events > 0) Box(Modifier.size(6.dp).clip(CircleShape).background(AdColors.Blue))
                if (tasks > 0) Box(Modifier.size(6.dp).background(AdColors.Warn))
            }
        }
    }
}

// ───────────────────────── Forms ─────────────────────────

@Composable
private fun EventForm(existing: CalendarEvent?, day: Long, today: Long, vm: CalendarViewModel, onClose: () -> Unit) {
    // New events start at the next full hour when created for today, otherwise at 09:00, and last one hour.
    val defaultStart = remember {
        if (day == today) ((Dates.minuteOfDayOf(System.currentTimeMillis()) / 60 + 1) * 60).coerceAtMost(23 * 60) else 9 * 60
    }
    var title by rememberSaveable { mutableStateOf(existing?.title ?: "") }
    var allDay by rememberSaveable { mutableStateOf(existing?.allDay ?: false) }
    var startDay by rememberSaveable { mutableStateOf<Long?>(existing?.let { Dates.epochDayOf(it.startMillis) } ?: day) }
    var startMinute by rememberSaveable {
        mutableStateOf<Int?>(existing?.takeIf { !it.allDay }?.let { Dates.minuteOfDayOf(it.startMillis) } ?: defaultStart)
    }
    var endDay by rememberSaveable { mutableStateOf<Long?>(existing?.let { Dates.epochDayOf(it.endMillis) } ?: day) }
    var endMinute by rememberSaveable {
        mutableStateOf<Int?>(existing?.takeIf { !it.allDay }?.let { Dates.minuteOfDayOf(it.endMillis) } ?: (defaultStart + 60).coerceAtMost(1439))
    }
    var location by rememberSaveable { mutableStateOf(existing?.location ?: "") }
    var description by rememberSaveable { mutableStateOf(existing?.description ?: "") }
    var recurrence by rememberSaveable { mutableStateOf(existing?.recurrence ?: Recurrence.NONE) }
    var reminder by rememberSaveable { mutableStateOf(existing?.reminderMinutesBefore ?: NO_REMINDER) }
    var errors by remember { mutableStateOf(EventFormErrors()) }

    FormDialog(
        title = if (existing == null) "New event" else "Edit event",
        onDismiss = onClose,
        onSave = {
            errors = vm.saveEvent(
                existing, title, allDay, startDay, startMinute, endDay, endMinute, location, description,
                recurrence, reminder.takeIf { it != NO_REMINDER },
            )
            if (errors.ok) onClose()
        },
    ) {
        TextInput(title, { title = it }, "Title", error = errors.title, maxLength = 120)
        SwitchRow("All day", allDay, { allDay = it })
        DateInput("Start date", startDay, { picked ->
            startDay = picked
            // Keep the end on or after the start so a new date does not immediately produce an error.
            val end = endDay
            if (picked != null && (end == null || end < picked)) endDay = picked
        }, error = errors.start.takeIf { allDay || startDay == null })
        if (!allDay) TimeInput("Start time", startMinute, { startMinute = it }, error = errors.start.takeIf { startDay != null })
        DateInput("End date", endDay, { endDay = it }, error = errors.end.takeIf { allDay || endDay == null })
        if (!allDay) TimeInput("End time", endMinute, { endMinute = it }, error = errors.end.takeIf { endDay != null })
        TextInput(location, { location = it }, "Location", maxLength = 120)
        TextInput(description, { description = it }, "Description", singleLine = false, maxLength = 2000)
        DropdownInput("Repeat", Recurrence.all, recurrence, { recurrence = it }, optionLabel = { CalendarLogic.recurrenceLabel(it) })
        DropdownInput(
            "Reminder", CalendarLogic.reminderOptions.map { it ?: NO_REMINDER }, reminder, { reminder = it },
            optionLabel = { CalendarLogic.reminderLabel(it.takeIf { m -> m != NO_REMINDER }) },
        )
        if (existing != null && existing.recurrence != Recurrence.NONE) {
            Text("Changes apply to every occurrence of this repeating event.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        }
    }
}

