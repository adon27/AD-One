package com.adone.app.feature.briefing.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.HourglassBottom
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Newspaper
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewModelScope
import com.adone.app.core.di.AppContainer
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.ShimmerBlock
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.enterStagger
import com.adone.app.core.util.Dates
import com.adone.app.core.util.safelyOrNull
import com.adone.app.core.work.Briefing
import com.adone.app.core.work.BriefingData
import com.adone.app.core.work.BriefingRow
import com.adone.app.core.work.DaySection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class BriefingUiState(
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val data: BriefingData? = null,
    val sections: List<DaySection> = emptyList(),
    /** The last refresh could not read the phone's data; what is shown (if anything) is from before. */
    val failed: Boolean = false,
)

class BriefingViewModel(private val c: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow(BriefingUiState())
    val state: StateFlow<BriefingUiState> = _state
    private var job: Job? = null

    init { refresh() }

    /** Gathers the day again. A refresh that is already running is left to finish. */
    fun refresh() {
        if (job?.isActive == true) return
        _state.update { it.copy(refreshing = true) }
        job = viewModelScope.launch {
            val loaded = withContext(Dispatchers.Default) {
                safelyOrNull {
                    val data = Briefing.load(c, System.currentTimeMillis())
                    data to Briefing.sections(data)
                }
            }
            _state.update {
                if (loaded == null) it.copy(loading = false, refreshing = false, failed = true)
                else it.copy(loading = false, refreshing = false, failed = false, data = loaded.first, sections = loaded.second)
            }
        }
    }
}

/** How many rows of one section are listed before "+N more". */
private const val ROWS_SHOWN = 8

/** "Today": everything that needs attention today, from every part of the app, in one list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BriefingScreen(onBack: () -> Unit, onOpen: (String) -> Boolean) {
    val vm = adViewModel { BriefingViewModel(it) }
    val state by vm.state.collectState()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    // Coming back from a screen where something was ticked off shows the day as it is now.
    LifecycleResumeEffect(Unit) { vm.refresh(); onPauseOrDispose { } }

    fun open(route: String) {
        if (!onOpen(route)) scope.launch { snackbar.showSnackbar("That screen is not available.") }
    }

    ScreenScaffold(
        title = "Today",
        onBack = onBack,
        snackbar = snackbar,
        actions = {
            IconButton(onClick = { vm.refresh() }, enabled = !state.refreshing, modifier = Modifier.testTag("briefing_refresh")) {
                Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
            }
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = state.refreshing && !state.loading,
            onRefresh = { vm.refresh() },
            modifier = Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()),
        ) {
            LazyColumn(
                Modifier.fillMaxSize().testTag("briefing_list"),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            ) {
                val data = state.data
                if (state.loading || data == null) {
                    item(key = "loading") {
                        if (state.loading) {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { ShimmerBlock(height = 96.dp); ShimmerBlock(); ShimmerBlock() }
                        } else {
                            EmptyState(Icons.Filled.ErrorOutline, "Today could not be put together", "Pull down or tap refresh to try again.", Modifier.testTag("briefing_failed"))
                        }
                    }
                    return@LazyColumn
                }

                item(key = "header") {
                    AdCard(modifier = Modifier.enterStagger(0, "briefing").testTag("briefing_header")) {
                        Text(
                            safelyOrNull { Dates.formatDay(data.today) } ?: "Today",
                            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.semantics { heading() },
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(Briefing.summary(data), style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim)
                        if (state.failed) {
                            Spacer(Modifier.height(4.dp))
                            Text("The last refresh did not work. This is from earlier.", style = MaterialTheme.typography.bodySmall, color = AdColors.Warn)
                        }
                    }
                }

                if (state.sections.isEmpty()) {
                    item(key = "empty") {
                        EmptyState(
                            Icons.Filled.WbSunny, "A clear day",
                            "Nothing is due, nothing is late and nothing expires soon. Add a task, a habit or a bill and it will show up here.",
                            Modifier.testTag("briefing_empty"),
                        )
                    }
                    return@LazyColumn
                }

                state.sections.forEachIndexed { s, section ->
                    val sectionRoute = section.route
                    item(key = "h_${section.key}") {
                        SectionHeader(
                            "${section.title} · ${section.rows.size}",
                            modifier = Modifier.testTag("briefing_section_${section.key}"),
                            actionLabel = if (sectionRoute != null) "Open" else null,
                            onAction = if (sectionRoute != null) ({ open(sectionRoute) }) else null,
                        )
                    }
                    val shown = section.rows.take(ROWS_SHOWN)
                    items(shown.size, key = { "r_${section.key}_$it" }) { i ->
                        val row = shown[i]
                        ListRow(
                            title = row.title,
                            subtitle = row.detail,
                            leading = { RowIcon(section.key, row) },
                            onClick = { open(row.route) },
                            modifier = Modifier.enterStagger(s + 1, "briefing").testTag("briefing_${section.key}_$i"),
                        )
                    }
                    val more = section.rows.size - shown.size
                    if (more > 0) {
                        item(key = "m_${section.key}") {
                            Text("+$more more", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 12.dp, top = 4.dp))
                        }
                    }
                }
            }
        }
    }
}

/** The icon in front of a row. Late and done are also said in words under the title, never by colour alone. */
@Composable
private fun RowIcon(sectionKey: String, row: BriefingRow) {
    val icon: ImageVector
    val tint: Color
    var description: String? = null
    when {
        sectionKey == "habits" -> {
            icon = if (row.done) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked
            tint = if (row.done) AdColors.Good else AdColors.TextDim
            description = if (row.done) "Done" else "Not done"
        }
        row.urgent -> { icon = Icons.Filled.ErrorOutline; tint = AdColors.Bad; description = "Late" }
        sectionKey == "events" -> { icon = Icons.Filled.Event; tint = AdColors.Blue }
        sectionKey == "tasks" || sectionKey == "more" -> { icon = Icons.Filled.TaskAlt; tint = AdColors.Blue }
        sectionKey == "due" -> { icon = Icons.Filled.ReceiptLong; tint = AdColors.Blue }
        sectionKey == "expiring" -> { icon = Icons.Filled.HourglassBottom; tint = AdColors.Warn }
        sectionKey == "money" -> { icon = Icons.Filled.AccountBalanceWallet; tint = AdColors.Blue }
        row.route == "weather" -> { icon = Icons.Filled.WbSunny; tint = AdColors.Blue }
        row.route == "news" -> { icon = Icons.Filled.Newspaper; tint = AdColors.Blue }
        else -> { icon = Icons.Filled.Info; tint = AdColors.Blue }
    }
    Icon(icon, contentDescription = description, tint = tint)
}
