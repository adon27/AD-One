package com.adone.app.feature.habits.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.adone.app.core.database.entity.Habit
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DaysOfWeekPicker
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.NumberInput
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.StatTile
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.TimeInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.feature.habits.data.HabitsRepository

@Composable
fun HabitsScreen(onBack: () -> Unit) {
    val vm = adViewModel { HabitsViewModel(HabitsRepository(it)) }
    val state by vm.state.collectState()

    // Dialog state survives rotation by keeping only ids / flags in rememberSaveable.
    var showCreate by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }

    ScreenScaffold(
        title = "Habits",
        onBack = onBack,
        fab = { AddFab("New habit") { showCreate = true } },
    ) { padding ->
        when {
            state.loading -> CenterMessage("Loading…")
            state.rows.isEmpty() -> EmptyState(Icons.Filled.Repeat, "No habits yet", "Add a habit to start building a streak.", Modifier.padding(padding))
            else -> {
                val active = state.rows.filter { !it.habit.archived }
                val archived = state.rows.filter { it.habit.archived }
                val dueToday = active.filter { it.scheduledToday }
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 96.dp),
                ) {
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatTile("Done today", "${dueToday.count { it.todayCount >= it.habit.targetPerDay }}/${dueToday.size}", Modifier.weight(1f))
                            StatTile("Best streak", "${active.maxOfOrNull { it.streak } ?: 0} days", Modifier.weight(1f))
                        }
                    }
                    if (active.isNotEmpty()) item { SectionHeader("Active") }
                    items(active, key = { it.habit.id }) { row ->
                        HabitListRow(row, onTap = { vm.tap(row.habit) }, onOpen = { detailId = row.habit.id },
                            onEdit = { editingId = row.habit.id }, onDelete = { deletingId = row.habit.id },
                            onArchive = { vm.setArchived(row.habit, true) })
                    }
                    if (archived.isNotEmpty()) item { SectionHeader("Archived") }
                    items(archived, key = { it.habit.id }) { row ->
                        ListRow(
                            title = row.habit.name, subtitle = "Archived",
                            onDelete = { deletingId = row.habit.id },
                            extraMenu = listOf("Restore" to { vm.setArchived(row.habit, false) }),
                        )
                    }
                }
            }
        }
    }

    if (showCreate) HabitForm(null, vm, onClose = { showCreate = false })
    state.rows.firstOrNull { it.habit.id == editingId }?.let { HabitForm(it.habit, vm, onClose = { editingId = null }) }
    state.rows.firstOrNull { it.habit.id == detailId }?.let { HabitDetail(it, onClose = { detailId = null }) }
    state.rows.firstOrNull { it.habit.id == deletingId }?.let { row ->
        ConfirmDialog(
            title = "Delete habit?",
            text = "\"${row.habit.name}\" and its history will be deleted.",
            onConfirm = { vm.delete(row.habit); deletingId = null },
            onDismiss = { deletingId = null },
        )
    }
}

@Composable
private fun HabitListRow(row: HabitRow, onTap: () -> Unit, onOpen: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit, onArchive: () -> Unit) {
    val h = row.habit
    val done = row.todayCount >= h.targetPerDay
    val status = when {
        !row.scheduledToday -> "Not scheduled today"
        h.targetPerDay > 1 -> "${row.todayCount}/${h.targetPerDay} today"
        done -> "Done today"
        else -> "Due today"
    }
    ListRow(
        title = h.name,
        subtitle = "$status · ${row.streak} day streak",
        onClick = onOpen, onEdit = onEdit, onDelete = onDelete,
        extraMenu = listOf("Archive" to onArchive),
        leading = {
            FilledIconButton(
                onClick = onTap,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = if (done) AdColors.Blue else AdColors.Surface2,
                    contentColor = if (done) AdColors.Black else AdColors.TextDim,
                ),
                modifier = Modifier.testTag("habit_check_${h.name}").semantics {
                    contentDescription = if (done) "Undo ${h.name}" else "Mark ${h.name} done"
                },
            ) { Icon(Icons.Filled.Check, contentDescription = null) }
        },
    )
}

@Composable
private fun HabitForm(existing: Habit?, vm: HabitsViewModel, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(existing?.name ?: "") }
    var description by rememberSaveable { mutableStateOf(existing?.description ?: "") }
    var target by rememberSaveable { mutableStateOf((existing?.targetPerDay ?: 1).toString()) }
    var mask by rememberSaveable { mutableStateOf(existing?.daysMask ?: 127) }
    var reminder by rememberSaveable { mutableStateOf(existing?.reminderMinute) }
    var errors by remember { mutableStateOf(HabitFormErrors()) }

    FormDialog(
        title = if (existing == null) "New habit" else "Edit habit",
        onDismiss = onClose,
        onSave = {
            errors = vm.save(existing, name, description, target, mask, reminder)
            if (errors.ok) onClose()
        },
    ) {
        TextInput(name, { name = it }, "Habit name", error = errors.name, maxLength = 60)
        TextInput(description, { description = it }, "Description", singleLine = false, maxLength = 300)
        NumberInput(target, { target = it }, "Times per day", error = errors.target)
        Text("Days", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
        DaysOfWeekPicker(mask, { mask = it })
        if (errors.days != null) Text(errors.days!!, color = AdColors.Bad, style = MaterialTheme.typography.bodySmall)
        TimeInput("Reminder time", reminder, { reminder = it }, allowClear = true)
    }
}

@Composable
private fun HabitDetail(row: HabitRow, onClose: () -> Unit) {
    FormDialog(title = row.habit.name, onDismiss = onClose, onSave = onClose, saveLabel = "Close") {
        if (row.habit.description.isNotBlank()) Text(row.habit.description, color = AdColors.TextDim)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile("Streak", "${row.streak}", Modifier.weight(1f))
            StatTile("Best", "${row.best}", Modifier.weight(1f))
            StatTile("30 days", "${(row.rate30 * 100).toInt()}%", Modifier.weight(1f))
        }
        AdCard {
            Text("Last 5 weeks", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
            Spacer(Modifier.height(8.dp))
            val done = row.history.count { it == true }
            val scheduled = row.history.count { it != null }
            Column(
                Modifier.semantics { contentDescription = "$done of $scheduled scheduled days completed in the last 5 weeks" },
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                row.history.chunked(7).forEach { week ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        week.forEach { d ->
                            Box(
                                Modifier.weight(1f).height(22.dp).clip(RoundedCornerShape(6.dp)).background(
                                    when (d) { true -> AdColors.Blue; false -> AdColors.Surface2; null -> AdColors.Black }
                                )
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(AdColors.Blue))
                Text("  Done    ", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                Box(Modifier.size(10.dp).clip(CircleShape).background(AdColors.Surface2))
                Text("  Missed", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            }
        }
    }
}
