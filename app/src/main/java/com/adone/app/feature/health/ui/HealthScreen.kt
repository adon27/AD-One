package com.adone.app.feature.health.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.adone.app.core.database.entity.HealthMetric
import com.adone.app.core.database.entity.MetricType
import com.adone.app.core.database.entity.Workout
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.BarChart
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DateInput
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.LabeledProgress
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.NumberInput
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.StatTile
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.util.Dates
import com.adone.app.feature.health.data.HealthRepository
import com.adone.app.feature.health.domain.HealthRules

private val TABS = listOf("Today", "Metrics", "Workouts")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HealthScreen(onBack: () -> Unit) {
    val vm = adViewModel { HealthViewModel(HealthRepository(it)) }
    val state by vm.state.collectState()

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var metricType by rememberSaveable { mutableStateOf(MetricType.WEIGHT) }
    // Dialog state: ids / flags only, so rotation and process death keep it.
    var creatingMetricType by rememberSaveable { mutableStateOf<String?>(null) }
    var editingMetricId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingMetricId by rememberSaveable { mutableStateOf<String?>(null) }
    var showWorkoutCreate by rememberSaveable { mutableStateOf(false) }
    var editingWorkoutId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingWorkoutId by rememberSaveable { mutableStateOf<String?>(null) }
    var showGoals by rememberSaveable { mutableStateOf(false) }

    ScreenScaffold(
        title = "Health & Fitness",
        onBack = onBack,
        fab = {
            when (tab) {
                1 -> AddFab("Log ${HealthRules.spec(metricType).label.lowercase()}") { creatingMetricType = metricType }
                2 -> AddFab("New workout") { showWorkoutCreate = true }
                else -> AddFab("Log metric") { creatingMetricType = MetricType.WEIGHT }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            PrimaryTabRow(selectedTabIndex = tab, containerColor = AdColors.Black, contentColor = AdColors.Blue) {
                TABS.forEachIndexed { i, title ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title) }, modifier = Modifier.testTag("tab_$title"))
                }
            }
            when {
                state.loading -> CenterMessage("Loading…")
                tab == 0 -> TodayTab(state, onAddWater = { vm.addWater(it) }, onLog = { creatingMetricType = it }, onEditGoals = { showGoals = true })
                tab == 1 -> MetricsTab(
                    state, metricType, onType = { metricType = it },
                    onEdit = { editingMetricId = it }, onDelete = { deletingMetricId = it },
                )
                else -> WorkoutsTab(state, onEdit = { editingWorkoutId = it }, onDelete = { deletingWorkoutId = it })
            }
        }
    }

    val allMetrics = remember(state.byType) { state.byType.values.flatten() }
    creatingMetricType?.let { type -> MetricForm(null, type, vm, onClose = { creatingMetricType = null }) }
    allMetrics.firstOrNull { it.id == editingMetricId }?.let { m -> MetricForm(m, m.type, vm, onClose = { editingMetricId = null }) }
    allMetrics.firstOrNull { it.id == deletingMetricId }?.let { m ->
        ConfirmDialog(
            title = "Delete entry?",
            text = "${HealthRules.spec(m.type).label} ${HealthRules.format(m.type, m.value, m.value2)} on ${Dates.formatDate(m.date)} will be deleted.",
            onConfirm = { vm.deleteMetric(m.id); deletingMetricId = null },
            onDismiss = { deletingMetricId = null },
        )
    }
    if (showWorkoutCreate) WorkoutForm(null, vm, onClose = { showWorkoutCreate = false })
    state.workouts.firstOrNull { it.id == editingWorkoutId }?.let { w -> WorkoutForm(w, vm, onClose = { editingWorkoutId = null }) }
    state.workouts.firstOrNull { it.id == deletingWorkoutId }?.let { w ->
        ConfirmDialog(
            title = "Delete workout?",
            text = "\"${w.name}\" on ${Dates.formatDate(w.date)} will be deleted.",
            onConfirm = { vm.deleteWorkout(w.id); deletingWorkoutId = null },
            onDismiss = { deletingWorkoutId = null },
        )
    }
    if (showGoals) GoalsForm(state.summary, vm, onClose = { showGoals = false })
}

private val listPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp)

private fun goalText(reached: Boolean) = if (reached) " · Goal reached" else ""

@Composable
private fun TodayTab(state: HealthUiState, onAddWater: (Int) -> Unit, onLog: (String) -> Unit, onEditGoals: () -> Unit) {
    val s = state.summary
    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "header") { SectionHeader(Dates.formatDay(state.today), actionLabel = "Edit goals", onAction = onEditGoals) }
        item(key = "water") {
            AdCard {
                LabeledProgress(
                    "Water", HealthRules.progress(s.waterMl, s.waterGoalMl.toDouble()),
                    "${HealthRules.formatNumber(s.waterMl)} / ${s.waterGoalMl} ml" + goalText(s.waterMl >= s.waterGoalMl),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onAddWater(250) }, modifier = Modifier.testTag("water_250")) { Text("+250 ml") }
                    OutlinedButton(onClick = { onAddWater(500) }, modifier = Modifier.testTag("water_500")) { Text("+500 ml") }
                }
            }
        }
        item(key = "steps") {
            AdCard {
                LabeledProgress(
                    "Steps", HealthRules.progress(s.steps, s.stepsGoal.toDouble()),
                    "${HealthRules.formatNumber(s.steps)} / ${s.stepsGoal}" + goalText(s.steps >= s.stepsGoal),
                )
                OutlinedButton(onClick = { onLog(MetricType.STEPS) }) { Text("Log steps") }
            }
        }
        item(key = "sleep") {
            AdCard {
                LabeledProgress(
                    "Sleep", HealthRules.progress(s.sleepHours, s.sleepGoalHours.toDouble()),
                    "${HealthRules.formatNumber(s.sleepHours)} / ${s.sleepGoalHours} h" + goalText(s.sleepHours >= s.sleepGoalHours),
                )
                OutlinedButton(onClick = { onLog(MetricType.SLEEP) }) { Text("Log sleep") }
            }
        }
        item(key = "weight") {
            AdCard {
                Text("Weight", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
                val w = s.weight
                if (w == null) {
                    Text("No weight logged yet", style = MaterialTheme.typography.bodyLarge)
                } else {
                    Text("${HealthRules.formatNumber(w.latest)} kg", style = MaterialTheme.typography.headlineSmall)
                    val change = w.delta?.let { "${HealthRules.formatDelta(it, "kg")} since the previous entry" } ?: "No previous entry to compare"
                    Text("$change · ${Dates.relative(w.latestDate, state.today)}", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { onLog(MetricType.WEIGHT) }) { Text("Log weight") }
            }
        }
    }
}

@Composable
private fun MetricsTab(state: HealthUiState, type: String, onType: (String) -> Unit, onEdit: (String) -> Unit, onDelete: (String) -> Unit) {
    val spec = HealthRules.spec(type)
    val entries = state.byType[type].orEmpty()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding) {
        item(key = "types") {
            ChipRow(MetricType.all, type, onType, label = { HealthRules.spec(it).label })
        }
        item(key = "chart") {
            Spacer(Modifier.height(8.dp))
            AdCard {
                Text("Last 7 days (${spec.unit})", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
                Spacer(Modifier.height(8.dp))
                BarChart(state.charts[type].orEmpty(), description = "${spec.label} in ${spec.unit} over the last 7 days")
            }
        }
        item(key = "entries_header") { SectionHeader("Entries") }
        if (entries.isEmpty()) {
            item(key = "empty") {
                EmptyState(Icons.Filled.MonitorHeart, "No ${spec.label.lowercase()} entries", "Use the button below to log your first one.")
            }
        }
        items(entries, key = { it.id }) { m ->
            ListRow(
                title = HealthRules.format(m.type, m.value, m.value2),
                subtitle = listOf(Dates.formatDay(m.date), m.note).filter { it.isNotBlank() }.joinToString(" · "),
                onClick = { onEdit(m.id) }, onEdit = { onEdit(m.id) }, onDelete = { onDelete(m.id) },
            )
        }
    }
}

@Composable
private fun WorkoutsTab(state: HealthUiState, onEdit: (String) -> Unit, onDelete: (String) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding) {
        item(key = "stats") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile("Minutes this week", Dates.formatDuration(state.week.minutes), Modifier.weight(1f))
                StatTile("Workouts this week", "${state.week.count}", Modifier.weight(1f), sub = if (state.week.calories > 0) "${state.week.calories} kcal" else null)
            }
        }
        if (state.workouts.isEmpty()) {
            item(key = "empty") { EmptyState(Icons.Filled.FitnessCenter, "No workouts yet", "Add a workout to track your active minutes.") }
        } else {
            item(key = "header") { SectionHeader("History") }
        }
        items(state.workouts, key = { it.id }) { w ->
            val details = listOfNotNull(
                w.kind, Dates.formatDuration(w.durationMin),
                if (w.calories > 0) "${w.calories} kcal" else null,
                Dates.formatDay(w.date), w.note.takeIf { it.isNotBlank() },
            )
            ListRow(
                title = w.name, subtitle = details.joinToString(" · "),
                onClick = { onEdit(w.id) }, onEdit = { onEdit(w.id) }, onDelete = { onDelete(w.id) },
            )
        }
    }
}

@Composable
private fun MetricForm(existing: HealthMetric?, initialType: String, vm: HealthViewModel, onClose: () -> Unit) {
    var type by rememberSaveable { mutableStateOf(existing?.type ?: initialType) }
    var value by rememberSaveable { mutableStateOf(existing?.let { HealthRules.editText(it.value) } ?: "") }
    var value2 by rememberSaveable { mutableStateOf(existing?.value2?.let { HealthRules.editText(it) } ?: "") }
    var date by rememberSaveable { mutableStateOf<Long?>(existing?.date ?: Dates.today()) }
    var note by rememberSaveable { mutableStateOf(existing?.note ?: "") }
    var errors by remember { mutableStateOf(MetricFormErrors()) }
    val spec = HealthRules.spec(type)
    val isBp = type == MetricType.BLOOD_PRESSURE

    FormDialog(
        title = if (existing == null) "Log ${spec.label.lowercase()}" else "Edit ${spec.label.lowercase()}",
        onDismiss = onClose,
        onSave = {
            errors = vm.saveMetric(existing, type, value, value2, date, note)
            if (errors.ok) onClose()
        },
    ) {
        if (existing == null) {
            DropdownInput("Type", MetricType.all, type, { type = it; errors = MetricFormErrors() }, optionLabel = { HealthRules.spec(it).label })
        }
        NumberInput(
            value, { value = it }, if (isBp) "Systolic (${spec.unit})" else "${spec.label} (${spec.unit})",
            error = errors.value, decimal = !spec.wholeNumber,
        )
        if (isBp) NumberInput(value2, { value2 = it }, "Diastolic (${spec.unit})", error = errors.value2)
        DateInput("Date", date, { date = it }, error = errors.date)
        TextInput(note, { note = it }, "Note", maxLength = 300)
    }
}

@Composable
private fun WorkoutForm(existing: Workout?, vm: HealthViewModel, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(existing?.name ?: "") }
    var kind by rememberSaveable { mutableStateOf(existing?.kind ?: HealthViewModel.WORKOUT_KINDS.first()) }
    var duration by rememberSaveable { mutableStateOf(existing?.durationMin?.toString() ?: "") }
    var calories by rememberSaveable { mutableStateOf(existing?.calories?.takeIf { it > 0 }?.toString() ?: "") }
    var date by rememberSaveable { mutableStateOf<Long?>(existing?.date ?: Dates.today()) }
    var note by rememberSaveable { mutableStateOf(existing?.note ?: "") }
    var errors by remember { mutableStateOf(WorkoutFormErrors()) }
    // Keep a kind that is no longer in the list (e.g. from a restored backup) selectable.
    val kinds = remember(existing) { (HealthViewModel.WORKOUT_KINDS + listOfNotNull(existing?.kind)).distinct() }

    FormDialog(
        title = if (existing == null) "New workout" else "Edit workout",
        onDismiss = onClose,
        onSave = {
            errors = vm.saveWorkout(existing, name, kind, duration, calories, date, note)
            if (errors.ok) onClose()
        },
    ) {
        TextInput(name, { name = it }, "Workout name", error = errors.name, maxLength = 60)
        DropdownInput("Kind", kinds, kind, { kind = it })
        NumberInput(duration, { duration = it }, "Duration (minutes)", error = errors.duration)
        NumberInput(calories, { calories = it }, "Calories (optional)", error = errors.calories)
        DateInput("Date", date, { date = it }, error = errors.date)
        TextInput(note, { note = it }, "Note", singleLine = false, maxLength = 500)
    }
}

@Composable
private fun GoalsForm(summary: TodaySummary, vm: HealthViewModel, onClose: () -> Unit) {
    var water by rememberSaveable { mutableStateOf(summary.waterGoalMl.toString()) }
    var steps by rememberSaveable { mutableStateOf(summary.stepsGoal.toString()) }
    var sleep by rememberSaveable { mutableStateOf(summary.sleepGoalHours.toString()) }
    var errors by remember { mutableStateOf(GoalFormErrors()) }

    FormDialog(
        title = "Daily goals",
        onDismiss = onClose,
        onSave = {
            errors = vm.saveGoals(water, steps, sleep)
            if (errors.ok) onClose()
        },
    ) {
        NumberInput(water, { water = it }, "Water goal (ml)", error = errors.water)
        NumberInput(steps, { steps = it }, "Steps goal", error = errors.steps)
        NumberInput(sleep, { sleep = it }, "Sleep goal (hours)", error = errors.sleep)
    }
}
