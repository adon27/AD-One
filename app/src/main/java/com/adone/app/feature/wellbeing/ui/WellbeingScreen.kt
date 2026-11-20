package com.adone.app.feature.wellbeing.ui

import android.content.Context
import android.content.Intent
import android.provider.Settings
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
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.adone.app.core.database.entity.AppLimit
import com.adone.app.core.database.entity.FocusSession
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.BarChart
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ConfirmDialog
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
import com.adone.app.feature.wellbeing.data.WellbeingRepository
import com.adone.app.feature.wellbeing.data.info
import com.adone.app.feature.wellbeing.domain.FocusMachine
import com.adone.app.feature.wellbeing.domain.FocusStatus
import com.adone.app.feature.wellbeing.domain.UsageMath
import kotlinx.coroutines.delay
import java.time.format.TextStyle
import java.util.Locale

private val TABS = listOf("Screen time", "Focus", "Limits")
private val listPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WellbeingScreen(onBack: () -> Unit) {
    val vm = adViewModel { WellbeingViewModel(WellbeingRepository(it)) }
    val state by vm.state.collectState()

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var showGoal by rememberSaveable { mutableStateOf(false) }
    var stoppingId by rememberSaveable { mutableStateOf<String?>(null) }
    var renamingSessionId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingSessionId by rememberSaveable { mutableStateOf<String?>(null) }
    var showLimitCreate by rememberSaveable { mutableStateOf(false) }
    var editingLimitId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingLimitId by rememberSaveable { mutableStateOf<String?>(null) }

    // Usage access is granted in system settings, so re-check every time we come back.
    LifecycleResumeEffect(Unit) {
        vm.refresh()
        onPauseOrDispose { }
    }

    ScreenScaffold(
        title = "Digital Wellbeing",
        onBack = onBack,
        fab = if (tab == 2) ({ AddFab("New limit") { showLimitCreate = true } }) else null,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            PrimaryTabRow(selectedTabIndex = tab, containerColor = AdColors.Black, contentColor = AdColors.Blue) {
                TABS.forEachIndexed { i, title ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title) }, modifier = Modifier.testTag("tab_$title"))
                }
            }
            when {
                state.loading -> CenterMessage("Loading…")
                tab == 0 -> ScreenTimeTab(state, onEditGoal = { showGoal = true })
                tab == 1 -> FocusTab(
                    state, vm,
                    onStop = { stoppingId = it }, onRename = { renamingSessionId = it }, onDelete = { deletingSessionId = it },
                )
                else -> LimitsTab(state, onEdit = { editingLimitId = it }, onDelete = { deletingLimitId = it })
            }
        }
    }

    if (showGoal) GoalForm(state.goalMinutes, vm, onClose = { showGoal = false })

    state.active?.takeIf { it.id == stoppingId }?.let { s ->
        ConfirmDialog(
            title = "Stop session?",
            text = "The minutes completed so far will be recorded. A session stopped within its first minute is not kept.",
            confirmLabel = "Stop",
            onConfirm = { vm.cancelFocus(s.id); stoppingId = null },
            onDismiss = { stoppingId = null },
        )
    }
    state.history.firstOrNull { it.session.id == renamingSessionId }?.let { row ->
        RenameSessionForm(row.session, vm, onClose = { renamingSessionId = null })
    }
    state.history.firstOrNull { it.session.id == deletingSessionId }?.let { row ->
        ConfirmDialog(
            title = "Delete session?",
            text = "\"${sessionTitle(row.session)}\" from ${Dates.formatDateTime(row.session.startedAt)} will be deleted.",
            onConfirm = { vm.deleteSession(row.session.id); deletingSessionId = null },
            onDismiss = { deletingSessionId = null },
        )
    }

    if (showLimitCreate) LimitForm(null, state, vm, onClose = { showLimitCreate = false })
    state.limits.firstOrNull { it.limit.id == editingLimitId }?.let { row -> LimitForm(row.limit, state, vm, onClose = { editingLimitId = null }) }
    state.limits.firstOrNull { it.limit.id == deletingLimitId }?.let { row ->
        ConfirmDialog(
            title = "Delete limit?",
            text = "The daily limit for ${row.limit.appLabel} will be deleted.",
            onConfirm = { vm.deleteLimit(row.limit.id); deletingLimitId = null },
            onDismiss = { deletingLimitId = null },
        )
    }
}

private fun sessionTitle(s: FocusSession) = s.label.ifBlank { "Focus session" }

private fun openUsageAccessSettings(context: Context) {
    val flags = Intent.FLAG_ACTIVITY_NEW_TASK
    try {
        context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(flags))
    } catch (e: Exception) {
        // A few devices do not expose the dedicated page; the general settings screen always exists.
        try { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(flags)) } catch (ignored: Exception) { }
    }
}

@Composable
private fun UsageAccessCard(text: String) {
    val context = LocalContext.current
    AdCard {
        Text("Usage access is off", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim)
        Spacer(Modifier.height(12.dp))
        Button(onClick = { openUsageAccessSettings(context) }, modifier = Modifier.testTag("open_usage_access")) {
            Text("Open usage access settings")
        }
    }
}

// ───────────────────────── Screen time ─────────────────────────

@Composable
private fun ScreenTimeTab(state: WellbeingUiState, onEditGoal: () -> Unit) {
    val device = state.device
    val usage = device.usage
    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            device.hasAccess == null -> item(key = "checking") { Text("Checking usage access…", color = AdColors.TextDim) }
            device.hasAccess == false -> item(key = "access") {
                UsageAccessCard(
                    "To show your screen time, AD ONE needs Android's \"Usage access\" permission. " +
                        "Tap the button, choose AD ONE in the list and allow it, then come back. " +
                        "Usage data is read on this device only and is never stored or sent anywhere."
                )
            }
            usage == null -> item(key = "error") {
                Text(
                    if (device.usageError) "Android did not return usage data. Leave this screen and open it again to retry." else "Reading usage data…",
                    color = AdColors.TextDim,
                )
            }
            else -> {
                val usedMin = UsageMath.minutes(usage.todayTotalMillis)
                val over = usedMin > state.goalMinutes
                item(key = "header") { SectionHeader("Today", actionLabel = "Edit goal", onAction = onEditGoal) }
                item(key = "total") {
                    AdCard {
                        LabeledProgress(
                            "Screen time",
                            if (state.goalMinutes <= 0) 0f else usedMin.toFloat() / state.goalMinutes,
                            "${Dates.formatDuration(usedMin)} / ${Dates.formatDuration(state.goalMinutes)}",
                            over = over,
                        )
                        Text(
                            if (over) "Over your daily goal by ${Dates.formatDuration(usedMin - state.goalMinutes)}."
                            else "${Dates.formatDuration(state.goalMinutes - usedMin)} left within your daily goal.",
                            style = MaterialTheme.typography.bodySmall, color = if (over) AdColors.Bad else AdColors.TextDim,
                        )
                        Text(
                            "Time on the home screen and in AD ONE itself is not counted.",
                            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                        )
                    }
                }
                item(key = "chart") {
                    AdCard {
                        Text("Last 7 days (minutes)", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
                        Spacer(Modifier.height(8.dp))
                        BarChart(
                            usage.daily.map { (day, millis) ->
                                Dates.date(day).dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()) to UsageMath.minutes(millis).toFloat()
                            },
                            description = "Screen time in minutes over the last 7 days",
                        )
                    }
                }
                item(key = "apps_header") { SectionHeader("Top apps today") }
                if (usage.topApps.isEmpty()) {
                    item(key = "apps_empty") {
                        EmptyState(Icons.Filled.PhoneAndroid, "No app usage yet today", "Apps used for at least a minute appear here.")
                    }
                } else {
                    item(key = "apps") {
                        AdCard {
                            val top = usage.topApps.first().millis.coerceAtLeast(1L)
                            usage.topApps.forEach { app ->
                                LabeledProgress(app.label, app.millis.toFloat() / top, Dates.formatDuration(UsageMath.minutes(app.millis)))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GoalForm(current: Int, vm: WellbeingViewModel, onClose: () -> Unit) {
    var minutes by rememberSaveable { mutableStateOf(current.toString()) }
    var error by remember { mutableStateOf<String?>(null) }
    FormDialog(
        title = "Daily screen time goal",
        onDismiss = onClose,
        onSave = {
            error = vm.saveGoal(minutes)
            if (error == null) onClose()
        },
    ) {
        NumberInput(minutes, { minutes = it }, "Daily goal (minutes)", error = error)
    }
}

// ───────────────────────── Focus ─────────────────────────

@Composable
private fun FocusTab(state: WellbeingUiState, vm: WellbeingViewModel, onStop: (String) -> Unit, onRename: (String) -> Unit, onDelete: (String) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding) {
        item(key = "current") {
            val active = state.active
            if (active != null) ActiveSessionCard(active, vm, onStop) else StartSessionCard(vm)
        }
        item(key = "stats") {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile("Focus this week", Dates.formatDuration(state.focusWeekMinutes), Modifier.weight(1f))
                StatTile("Sessions", "${state.history.size}", Modifier.weight(1f))
            }
        }
        item(key = "history_header") { SectionHeader("History") }
        if (state.history.isEmpty()) {
            item(key = "empty") { EmptyState(Icons.Filled.Timer, "No focus sessions yet", "Finished and stopped sessions are listed here.") }
        }
        items(state.history, key = { it.session.id }) { row ->
            val s = row.session
            val outcome = if (row.status == FocusStatus.CANCELLED) "Stopped early" else "Completed"
            ListRow(
                title = sessionTitle(s),
                subtitle = "${Dates.formatDuration(row.minutes)} of ${Dates.formatDuration(s.plannedMinutes)} · $outcome · ${Dates.formatDateTime(s.startedAt)}",
                onEdit = { onRename(s.id) }, onDelete = { onDelete(s.id) },
            )
        }
    }
}

@Composable
private fun ActiveSessionCard(session: FocusSession, vm: WellbeingViewModel, onStop: (String) -> Unit) {
    // The clock is only for display: remaining time always derives from the stored start + planned minutes.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(session.id) {
        while (true) {
            now = System.currentTimeMillis()
            if (FocusMachine.status(session.info(), now) != FocusStatus.ACTIVE) { vm.reconcile(); break }
            delay(250)
        }
    }
    val info = session.info()
    val remaining = FocusMachine.remainingMillis(info, now)
    AdCard {
        Text(sessionTitle(session), style = MaterialTheme.typography.titleMedium)
        Text(
            FocusMachine.formatCountdown(remaining),
            style = MaterialTheme.typography.displayMedium, color = AdColors.Blue,
            modifier = Modifier.testTag("focus_countdown").semantics { contentDescription = "${(remaining + 59_999) / 60_000} minutes remaining" },
        )
        LabeledProgress(
            "Ends at ${Dates.formatTimeOf(FocusMachine.endAt(info))}", FocusMachine.progress(info, now),
            "${FocusMachine.elapsedMinutes(info, now)} / ${session.plannedMinutes} min",
        )
        Text(
            "You can leave this screen or close the app: the timer keeps running and you get a notification at the end.",
            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.finishFocus(session.id) }, modifier = Modifier.testTag("focus_finish")) { Text("Finish now") }
            OutlinedButton(onClick = { onStop(session.id) }, modifier = Modifier.testTag("focus_stop")) { Text("Stop session") }
        }
    }
}

@Composable
private fun StartSessionCard(vm: WellbeingViewModel) {
    var label by rememberSaveable { mutableStateOf("") }
    var minutes by rememberSaveable { mutableStateOf("25") }
    var errors by remember { mutableStateOf(FocusFormErrors()) }
    AdCard {
        Text("Start a focus session", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextInput(label, { label = it }, "Label (optional)", error = errors.label, maxLength = 60)
            NumberInput(minutes, { minutes = it }, "Minutes", error = errors.minutes)
            ChipRow(listOf(15, 25, 45, 60), minutes.toIntOrNull(), { minutes = it.toString() }, label = { "$it min" })
            Button(
                onClick = {
                    errors = vm.startFocus(label, minutes)
                    if (errors.ok) label = ""
                },
                modifier = Modifier.testTag("focus_start"),
            ) { Text("Start focus") }
        }
    }
}

@Composable
private fun RenameSessionForm(session: FocusSession, vm: WellbeingViewModel, onClose: () -> Unit) {
    var label by rememberSaveable { mutableStateOf(session.label) }
    var error by remember { mutableStateOf<String?>(null) }
    FormDialog(
        title = "Edit session",
        onDismiss = onClose,
        onSave = {
            error = vm.renameSession(session.id, label)
            if (error == null) onClose()
        },
    ) {
        TextInput(label, { label = it }, "Label (optional)", error = error, maxLength = 60)
    }
}

// ───────────────────────── Limits ─────────────────────────

@Composable
private fun LimitsTab(state: WellbeingUiState, onEdit: (String) -> Unit, onDelete: (String) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding) {
        item(key = "honesty") {
            AdCard {
                Text("Limits are reports, not locks", style = MaterialTheme.typography.titleSmall)
                Text(
                    "AD ONE shows how today's use of an app compares with the limit you set. " +
                        "It cannot block, pause or close other apps: Android only allows that for system apps.",
                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                )
            }
        }
        if (state.device.hasAccess == false) {
            item(key = "access") {
                Spacer(Modifier.height(8.dp))
                UsageAccessCard("Without Android's \"Usage access\" permission AD ONE cannot see today's usage, so limits cannot be checked.")
            }
        }
        item(key = "header") { SectionHeader("Daily limits") }
        if (state.limits.isEmpty()) {
            item(key = "empty") { EmptyState(Icons.Filled.HourglassEmpty, "No limits yet", "Add a daily limit for an app to see how you are doing.") }
        }
        items(state.limits, key = { it.limit.id }) { row ->
            val l = row.limit
            val st = row.status
            val text = when {
                st == null -> "Limit ${Dates.formatDuration(l.dailyLimitMinutes)} per day · today's usage unknown"
                st.exceeded && st.overMinutes == 0 -> "Limit reached: ${Dates.formatDuration(st.usedMinutes)} of ${Dates.formatDuration(st.limitMinutes)} used today"
                st.exceeded -> "Limit exceeded by ${Dates.formatDuration(st.overMinutes)}: ${Dates.formatDuration(st.usedMinutes)} of ${Dates.formatDuration(st.limitMinutes)} used today"
                else -> "${Dates.formatDuration(st.usedMinutes)} of ${Dates.formatDuration(st.limitMinutes)} used today · ${Dates.formatDuration(st.remainingMinutes)} left"
            }
            ListRow(
                title = l.appLabel, subtitle = text,
                onClick = { onEdit(l.id) }, onEdit = { onEdit(l.id) }, onDelete = { onDelete(l.id) },
                trailing = if (st?.exceeded == true) ({ Text("Over", color = AdColors.Bad, style = MaterialTheme.typography.labelMedium) }) else null,
            )
        }
    }
}

@Composable
private fun LimitForm(existing: AppLimit?, state: WellbeingUiState, vm: WellbeingViewModel, onClose: () -> Unit) {
    var packageName by rememberSaveable { mutableStateOf(existing?.packageName) }
    var minutes by rememberSaveable { mutableStateOf(existing?.dailyLimitMinutes?.toString() ?: "60") }
    var errors by remember { mutableStateOf(LimitFormErrors()) }
    val taken = remember(state.limits) { state.limits.map { it.limit.packageName }.toSet() }
    val choices = remember(state.device.apps, taken) { state.device.apps.filter { it.packageName !in taken } }

    FormDialog(
        title = if (existing == null) "New limit" else "Edit limit for ${existing.appLabel}",
        onDismiss = onClose,
        onSave = {
            errors = vm.saveLimit(existing, packageName, minutes)
            if (errors.ok) onClose()
        },
    ) {
        if (existing == null) {
            DropdownInput(
                "App", choices, choices.firstOrNull { it.packageName == packageName },
                { packageName = it.packageName }, error = errors.app, optionLabel = { it.label },
            )
            if (choices.isEmpty()) {
                Text("No more apps with a launcher icon are available to limit.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            }
        }
        NumberInput(minutes, { minutes = it }, "Daily limit (minutes)", error = errors.minutes)
    }
}
