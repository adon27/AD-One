package com.adone.app.feature.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.adone.app.core.live.LiveActivity
import com.adone.app.core.ui.TOOLS
import kotlinx.coroutines.delay
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.navigation.NavHostController
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.LabeledProgress
import com.adone.app.core.ui.Routes
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.StatTile
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.money
import com.adone.app.core.util.Dates

@Composable
fun DashboardScreen(nav: NavHostController, onOpenTools: () -> Unit = {}) {
    val vm = adViewModel { DashboardViewModel(it) }
    val state by vm.state.collectState()
    val running by vm.running.collectState()
    LifecycleResumeEffect(Unit) { vm.refreshDay(); onPauseOrDispose { } }
    // One clock for the whole dashboard: ticks every second only while something is running, otherwise every 30 s.
    val now by produceState(System.currentTimeMillis(), running.isNotEmpty()) {
        while (true) { value = System.currentTimeMillis(); delay(if (running.isNotEmpty()) 1_000 else 30_000) }
    }
    fun open(route: String) = nav.navigate(route) { launchSingleTop = true }

    ScreenScaffold(title = "AD ONE") { padding ->
        if (state.loading) { CenterMessage("Loading…"); return@ScreenScaffold }
        LazyColumn(
            Modifier.fillMaxSize().testTag("dashboard"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.Bottom) {
                    Column(Modifier.weight(1f)) {
                        Text(DashboardText.greeting(Dates.minuteOfDayOf(now)), color = AdColors.BlueSoft, style = MaterialTheme.typography.titleMedium)
                        Text(Dates.formatDay(state.today), style = MaterialTheme.typography.headlineSmall)
                    }
                    Text(Dates.formatTimeOf(now), style = MaterialTheme.typography.headlineSmall, color = AdColors.Text, modifier = Modifier.testTag("dash_clock"))
                }
                Text(
                    DashboardText.headline(state.dueTasks.size, state.overdueTasks, state.events.size, state.habitsScheduled - state.habitsDone, running.size),
                    color = AdColors.TextDim, style = MaterialTheme.typography.bodyMedium,
                )
            }

            if (running.isNotEmpty()) {
                item { SectionHeader("Running now") }
                items(running.size, key = { "run_" + running[it].route + running[it].title }) { i ->
                    RunningCard(running[i], now) { open(running[i].route) }
                }
            }

            item {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DashboardText.quickTools.forEach { route ->
                        val tool = TOOLS.firstOrNull { it.route == route } ?: return@forEach
                        AssistChip(
                            onClick = { open(tool.route) },
                            label = { Text(tool.title.substringBefore(" (")) },
                            leadingIcon = { Icon(tool.icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = AdColors.Blue) },
                            modifier = Modifier.testTag("quick_${tool.route}"),
                        )
                    }
                    AssistChip(onClick = onOpenTools, label = { Text("All tools") }, modifier = Modifier.testTag("quick_all_tools"))
                }
            }

            if (state.isEmpty) {
                item {
                    EmptyState(
                        Icons.Filled.RocketLaunch, "Your dashboard is empty",
                        "Open the Modules tab and add a task, a habit or an expense. Summaries appear here as you record things.",
                    )
                }
                return@LazyColumn
            }

            items(state.alerts.size, key = { "alert_$it" }) { i ->
                val alert = state.alerts[i]
                AdCard(onClick = { open(alert.route) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (alert.urgent) Icons.Filled.ErrorOutline else Icons.Filled.Info,
                            contentDescription = if (alert.urgent) "Urgent" else "Notice",
                            tint = if (alert.urgent) AdColors.Bad else AdColors.Blue, modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(alert.text, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            item { SectionHeader("Today") }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile(
                        "Tasks due", state.dueTasks.size.toString(), Modifier.weight(1f).testTag("stat_tasks"),
                        sub = if (state.overdueTasks > 0) "${state.overdueTasks} overdue" else null,
                        valueColor = if (state.overdueTasks > 0) AdColors.Warn else AdColors.Text,
                    )
                    StatTile("Events", state.events.size.toString(), Modifier.weight(1f).testTag("stat_events"))
                    StatTile("Habits", "${state.habitsDone}/${state.habitsScheduled}", Modifier.weight(1f).testTag("stat_habits"))
                }
            }
            if (state.events.isNotEmpty() || state.dueTasks.isNotEmpty()) {
                item {
                    AdCard(onClick = { open(Routes.CALENDAR) }) {
                        state.events.take(3).forEach { e ->
                            Line(if (e.allDay) "All day" else Dates.formatTimeOf(e.startMillis), e.title)
                        }
                        state.dueTasks.take(4).forEach { t ->
                            Line(if ((t.dueDate ?: state.today) < state.today) "Overdue" else "Task", t.title)
                        }
                        val more = (state.events.size - 3).coerceAtLeast(0) + (state.dueTasks.size - 4).coerceAtLeast(0)
                        if (more > 0) Text("+$more more", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (state.habitsScheduled > 0) {
                item {
                    AdCard(onClick = { open(Routes.HABITS) }) {
                        LabeledProgress(
                            "Habits", state.habitsDone.toFloat() / state.habitsScheduled,
                            "${state.habitsDone} of ${state.habitsScheduled} done",
                        )
                    }
                }
            }
            if (state.waterMl > 0) {
                item {
                    AdCard(onClick = { open(Routes.HEALTH) }) {
                        LabeledProgress(
                            "Water", if (state.waterGoalMl > 0) state.waterMl.toFloat() / state.waterGoalMl else 0f,
                            "${state.waterMl} / ${state.waterGoalMl} ml",
                        )
                    }
                }
            }

            if (state.monthIncomeMinor != 0L || state.monthExpenseMinor != 0L) {
                item { SectionHeader("This month") }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile("Income", money(state.monthIncomeMinor), Modifier.weight(1f).testTag("stat_income"), valueColor = AdColors.Good)
                        StatTile("Spent", money(state.monthExpenseMinor), Modifier.weight(1f).testTag("stat_spent"))
                    }
                }
                item {
                    val net = state.monthIncomeMinor - state.monthExpenseMinor
                    AdCard(onClick = { open(Routes.FINANCE) }) {
                        Text("Net", color = AdColors.TextDim, style = MaterialTheme.typography.labelMedium)
                        Text(
                            (if (net >= 0) "+" else "") + money(net), style = MaterialTheme.typography.titleLarge,
                            color = if (net >= 0) AdColors.Good else AdColors.Bad,
                        )
                    }
                }
            }

            if (state.reminders.isNotEmpty()) {
                item { SectionHeader("Upcoming reminders") }
                item {
                    AdCard(onClick = { open(Routes.ASSISTANT) }) {
                        state.reminders.forEach { r -> Line(Dates.formatShort(Dates.epochDayOf(r.triggerAt)) + ", " + Dates.formatTimeOf(r.triggerAt), r.title) }
                    }
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
    }
}

@Composable
private fun Line(label: String, text: String) {
    Row(Modifier.padding(vertical = 4.dp)) {
        Text(label, color = AdColors.BlueSoft, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(132.dp), maxLines = 2)
        Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A card for something in progress: pulsing dot, live countdown or elapsed time, progress bar when it has an end. */
@Composable
private fun RunningCard(item: LiveActivity, now: Long, onClick: () -> Unit) {
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(
        initialValue = 1f, targetValue = 0.25f, animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "pulseAlpha",
    )
    val time = DashboardText.runningTime(item, now)
    AdCard(onClick = onClick, modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = "${item.title}, ${item.detail}, $time" }.testTag("running_${item.route}")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).alpha(if (item.paused) 1f else pulse).background(if (item.paused) AdColors.Warn else AdColors.Blue))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (item.detail.isNotBlank()) Text(item.detail, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(time, style = MaterialTheme.typography.titleLarge, color = AdColors.Blue)
        }
        val progress = DashboardText.runningProgress(item, now)
        if (progress != null) {
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(4.dp), color = AdColors.Blue, trackColor = AdColors.Surface2)
        }
    }
}