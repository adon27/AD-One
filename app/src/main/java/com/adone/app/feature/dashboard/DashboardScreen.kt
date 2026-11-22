package com.adone.app.feature.dashboard

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.navigation.NavHostController
import com.adone.app.core.live.LiveActivity
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AuroraBox
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.Motion
import com.adone.app.core.ui.ProgressRings
import com.adone.app.core.ui.RingArc
import com.adone.app.core.ui.Routes
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.ShimmerBlock
import com.adone.app.core.ui.SplitBar
import com.adone.app.core.ui.TOOLS
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.animatedFraction
import com.adone.app.core.ui.animatedInt
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.cycle
import com.adone.app.core.ui.enterStagger
import com.adone.app.core.ui.money
import com.adone.app.core.ui.pulse
import com.adone.app.core.ui.rememberReducedMotion
import com.adone.app.core.util.Dates
import kotlinx.coroutines.delay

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

    if (state.loading) {
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ShimmerBlock(height = 190.dp); ShimmerBlock(height = 84.dp); ShimmerBlock(); ShimmerBlock()
        }
        return
    }

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding().testTag("dashboard"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "hero") { Hero(state, running.size, now, Modifier.enterStagger(0)) }

        item(key = "running") {
            // Things in progress slide in under the header and slide away when they end.
            AnimatedVisibility(running.isNotEmpty(), enter = expandVertically(tween(Motion.STANDARD)) + fadeIn(), exit = shrinkVertically(tween(Motion.STANDARD)) + fadeOut()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionHeader("Running now")
                    running.forEach { item -> RunningCard(item, now) { open(item.route) } }
                }
            }
        }

        item(key = "quick") {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).enterStagger(1), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DashboardText.quickTools.forEach { route ->
                    val tool = TOOLS.firstOrNull { it.route == route } ?: return@forEach
                    QuickAction(tool.icon, DashboardText.quickLabel(tool.title), "quick_${tool.route}") { open(tool.route) }
                }
                QuickAction(Icons.Filled.Apps, "All tools", "quick_all_tools", onOpenTools)
            }
        }

        if (state.isEmpty) {
            item(key = "empty") {
                EmptyState(
                    Icons.Filled.RocketLaunch, "Your dashboard is empty",
                    "Open the Modules tab and add a task, a habit or an expense. Summaries appear here as you record things.",
                    Modifier.enterStagger(2),
                )
            }
            return@LazyColumn
        }

        items(state.alerts.size, key = { "alert_$it" }) { i ->
            val alert = state.alerts[i]
            val tint = if (alert.urgent) AdColors.Bad else AdColors.Blue
            AdCard(onClick = { open(alert.route) }, modifier = Modifier.enterStagger(2 + i)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(36.dp).clip(CircleShape).background(tint.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                        Icon(if (alert.urgent) Icons.Filled.ErrorOutline else Icons.Filled.Info, contentDescription = if (alert.urgent) "Urgent" else "Notice", tint = tint, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(alert.text, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        item(key = "today_h") { SectionHeader("Today") }
        item(key = "today_stats") {
            Row(Modifier.enterStagger(3), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CountTile(
                    Icons.Filled.TaskAlt, "Tasks due", state.dueTasks.size, Modifier.weight(1f).testTag("stat_tasks"),
                    sub = if (state.overdueTasks > 0) "${state.overdueTasks} overdue" else null,
                    color = if (state.overdueTasks > 0) AdColors.Warn else AdColors.Text, onClick = { open(Routes.CALENDAR) },
                )
                CountTile(Icons.Filled.Event, "Events", state.events.size, Modifier.weight(1f).testTag("stat_events"), onClick = { open(Routes.CALENDAR) })
                CountTile(
                    Icons.Filled.Repeat, "Habits", state.habitsDone, Modifier.weight(1f).testTag("stat_habits"),
                    suffix = "/${state.habitsScheduled}", onClick = { open(Routes.HABITS) },
                )
            }
        }
        if (state.events.isNotEmpty() || state.dueTasks.isNotEmpty()) {
            item(key = "agenda") {
                AdCard(onClick = { open(Routes.CALENDAR) }, modifier = Modifier.enterStagger(4)) {
                    val rows = state.events.take(3).map { e -> Triple(if (e.allDay) "All day" else Dates.formatTimeOf(e.startMillis), e.title, AdColors.Blue) } +
                        state.dueTasks.take(4).map { t ->
                            val overdue = (t.dueDate ?: state.today) < state.today
                            Triple(if (overdue) "Overdue" else "Task", t.title, if (overdue) AdColors.Warn else AdColors.BlueSoft)
                        }
                    rows.forEachIndexed { i, (label, title, color) -> TimelineRow(label, title, color, first = i == 0, last = i == rows.lastIndex) }
                    val more = (state.events.size - 3).coerceAtLeast(0) + (state.dueTasks.size - 4).coerceAtLeast(0)
                    if (more > 0) Text("+$more more", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 26.dp, top = 4.dp))
                }
            }
        }
        if (state.habitsScheduled > 0 || state.waterMl > 0) {
            item(key = "progress") {
                AdCard(modifier = Modifier.enterStagger(5)) {
                    if (state.habitsScheduled > 0) {
                        Meter("Habits", state.habitsDone.toFloat() / state.habitsScheduled, "${state.habitsDone} of ${state.habitsScheduled} done", AdColors.Blue) { open(Routes.HABITS) }
                    }
                    if (state.waterMl > 0) {
                        Meter("Water", if (state.waterGoalMl > 0) state.waterMl.toFloat() / state.waterGoalMl else 0f, "${state.waterMl} / ${state.waterGoalMl} ml", AdColors.BlueSoft) { open(Routes.HEALTH) }
                    }
                }
            }
        }

        if (state.monthIncomeMinor != 0L || state.monthExpenseMinor != 0L) {
            item(key = "month_h") { SectionHeader("This month") }
            item(key = "month") {
                val net = state.monthIncomeMinor - state.monthExpenseMinor
                val total = (state.monthIncomeMinor + state.monthExpenseMinor).coerceAtLeast(1)
                AdCard(onClick = { open(Routes.FINANCE) }, modifier = Modifier.enterStagger(6)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Column(Modifier.weight(1f)) {
                            Text("Net", color = AdColors.TextDim, style = MaterialTheme.typography.labelMedium)
                            Text(
                                (if (net >= 0) "+" else "") + money(net), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold,
                                color = if (net >= 0) AdColors.Good else AdColors.Bad, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    SplitBar(state.monthIncomeMinor.toFloat() / total, AdColors.Good, AdColors.Blue)
                    Spacer(Modifier.height(10.dp))
                    Row {
                        Legend(AdColors.Good, "Income", money(state.monthIncomeMinor), Modifier.weight(1f).testTag("stat_income"))
                        Legend(AdColors.Blue, "Spent", money(state.monthExpenseMinor), Modifier.weight(1f).testTag("stat_spent"))
                    }
                }
            }
        }

        if (state.reminders.isNotEmpty()) {
            item(key = "rem_h") { SectionHeader("Upcoming reminders") }
            item(key = "rem") {
                AdCard(onClick = { open(Routes.ASSISTANT) }, modifier = Modifier.enterStagger(7)) {
                    state.reminders.forEachIndexed { i, r ->
                        TimelineRow(Dates.formatShort(Dates.epochDayOf(r.triggerAt)) + ", " + Dates.formatTimeOf(r.triggerAt), r.title, AdColors.Blue, first = i == 0, last = i == state.reminders.lastIndex)
                    }
                }
            }
        }
        item(key = "end") { Spacer(Modifier.height(8.dp)) }
    }
}

/** The header: a moving glow, the greeting, a clock whose digits roll, and rings for how the day is going. */
@Composable
private fun Hero(state: DashboardState, runningCount: Int, now: Long, modifier: Modifier = Modifier) {
    val minute = Dates.minuteOfDayOf(now)
    val habits = if (state.habitsScheduled > 0) state.habitsDone.toFloat() / state.habitsScheduled else null
    val water = if (state.waterGoalMl > 0 && state.waterMl > 0) state.waterMl.toFloat() / state.waterGoalMl else null
    val arcs = buildList {
        add(RingArc(minute / 1440f, AdColors.BlueDim))              // how much of the day has passed
        if (habits != null) add(RingArc(habits, AdColors.Blue))
        if (water != null) add(RingArc(water, AdColors.BlueSoft))
    }
    val headline = DashboardText.headline(state.dueTasks.size, state.overdueTasks, state.events.size, state.habitsScheduled - state.habitsDone, runningCount)
    AuroraBox(modifier.fillMaxWidth().border(1.dp, AdColors.Hairline, RoundedCornerShape(28.dp))) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(DashboardText.greeting(minute), color = AdColors.BlueSoft, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                RollingClock(Dates.formatTimeOf(now))
                Text(Dates.formatDay(state.today), style = MaterialTheme.typography.titleSmall, color = AdColors.Text)
                Spacer(Modifier.height(10.dp))
                Text(headline, color = AdColors.TextDim, style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.width(12.dp))
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                ProgressRings(arcs, diameter = 104.dp, modifier = Modifier.clearAndSetSemantics { contentDescription = DashboardText.ringsDescription(minute, state.habitsDone, state.habitsScheduled, state.waterMl, state.waterGoalMl) }) {
                    Text("${minute * 100 / 1440}%", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = AdColors.Text)
                }
                Spacer(Modifier.height(6.dp))
                Text("of today", style = MaterialTheme.typography.labelSmall, color = AdColors.TextDim)
            }
        }
    }
}

/** The time, each change sliding up into place. Read by screen readers as plain text. */
@Composable
private fun RollingClock(time: String) {
    val reduced = rememberReducedMotion()
    AnimatedContent(
        time,
        transitionSpec = {
            if (reduced) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
            else (slideInVertically(tween(Motion.STANDARD)) { it / 2 } + fadeIn(tween(Motion.STANDARD))) togetherWith (slideOutVertically(tween(Motion.STANDARD)) { -it / 2 } + fadeOut(tween(Motion.QUICK)))
        },
        label = "clock",
    ) { shown ->
        Text(shown, fontSize = 44.sp, fontWeight = FontWeight.Light, color = AdColors.Text, maxLines = 1, modifier = Modifier.testTag("dash_clock"))
    }
}

@Composable
private fun QuickAction(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    Column(
        Modifier.width(76.dp).clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button, onClickLabel = "Open $label", onClick = onClick).padding(vertical = 6.dp).testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(52.dp).clip(CircleShape).background(AdColors.Blue.copy(alpha = 0.14f)).border(1.dp, AdColors.Blue.copy(alpha = 0.45f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = AdColors.Blue, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = AdColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A number tile whose figure counts up to its value. */
@Composable
private fun CountTile(icon: ImageVector, label: String, value: Int, modifier: Modifier = Modifier, suffix: String = "", sub: String? = null, color: Color = AdColors.Text, onClick: () -> Unit) {
    val shown by animatedInt(value)
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(AdColors.Surface1).border(1.dp, AdColors.Hairline, RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = "$label: $value$suffix" + (sub?.let { ", $it" } ?: "") }.padding(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = AdColors.Blue, modifier = Modifier.size(18.dp))
        Spacer(Modifier.height(6.dp))
        Text("$shown$suffix", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1)
        Text(label, style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (sub != null) Text(sub, style = MaterialTheme.typography.labelSmall, color = AdColors.Warn, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** One line of the agenda: a dot on a vertical rail, a short label, the title. */
@Composable
private fun TimelineRow(label: String, text: String, color: Color, first: Boolean, last: Boolean) {
    val rail = AdColors.Hairline
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.width(14.dp).height(34.dp).drawBehind {
                val x = size.width / 2f; val mid = size.height / 2f
                if (!first) drawLine(rail, Offset(x, 0f), Offset(x, mid), strokeWidth = 2.dp.toPx())
                if (!last) drawLine(rail, Offset(x, mid), Offset(x, size.height), strokeWidth = 2.dp.toPx())
                drawCircle(color, radius = 4.5.dp.toPx(), center = Offset(x, mid))
            }
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(label, color = AdColors.TextDim, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A labelled bar that fills to its value. */
@Composable
private fun Meter(label: String, fraction: Float, trailing: String, color: Color, onClick: () -> Unit) {
    val shown by animatedFraction(fraction)
    val track = AdColors.Surface2
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClickLabel = "Open $label", onClick = onClick).padding(vertical = 8.dp).semantics(mergeDescendants = true) {}) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            if (fraction >= 1f) { Icon(Icons.Filled.CheckCircle, contentDescription = "Done", tint = AdColors.Good, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)) }
            Text(trailing, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(track)) {
            Box(Modifier.fillMaxWidth(shown).height(8.dp).clip(RoundedCornerShape(4.dp)).background(color))
        }
    }
}

@Composable
private fun Legend(color: Color, label: String, value: String, modifier: Modifier = Modifier) {
    Row(modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(8.dp))
        Column {
            Text(label, style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
            Text(value, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A card for something in progress: a light travelling along its edge, a breathing dot, live time and progress. */
@Composable
private fun RunningCard(item: LiveActivity, now: Long, onClick: () -> Unit) {
    val breathe by pulse(900)
    val sweep by cycle(2600)
    val time = DashboardText.runningTime(item, now)
    val accent = if (item.paused) AdColors.Warn else AdColors.Blue
    val edge = AdColors.Hairline
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier.fillMaxWidth()
            .border(
                1.5.dp,
                if (item.paused) Brush.linearGradient(listOf(accent, accent))
                else Brush.linearGradient(listOf(edge, accent, edge), start = Offset(sweep * 1400f - 400f, 0f), end = Offset(sweep * 1400f, 200f)),
                shape,
            )
            .clip(shape).background(AdColors.Surface1)
            .clickable(role = Role.Button, onClickLabel = "Open ${item.title}", onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = "${item.title}, ${item.detail}, $time" }
            .testTag("running_${item.route}").padding(16.dp),
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).graphicsLayer { val s = if (item.paused) 1f else 0.7f + 0.3f * breathe; scaleX = s; scaleY = s; alpha = if (item.paused) 1f else 0.45f + 0.55f * breathe }.clip(CircleShape).background(accent))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (item.detail.isNotBlank()) Text(item.detail, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(time, style = MaterialTheme.typography.titleLarge, color = accent, fontWeight = FontWeight.SemiBold)
            }
            val progress = DashboardText.runningProgress(item, now)
            if (progress != null) {
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)), color = accent, trackColor = AdColors.Surface2)
            }
        }
    }
}
