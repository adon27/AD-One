package com.adone.app.feature.worklog.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.BarChart
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DateInput
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.LabeledProgress
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.LocalCurrencySymbol
import com.adone.app.core.ui.MoneyInput
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.StatTile
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Money
import com.adone.app.feature.worklog.data.WorkStore
import com.adone.app.feature.worklog.domain.WorkEntry
import com.adone.app.feature.worklog.domain.WorkExport
import com.adone.app.feature.worklog.domain.WorkFormErrors
import com.adone.app.feature.worklog.domain.WorkRules
import com.adone.app.feature.worklog.domain.WorkSummary
import com.adone.app.feature.worklog.domain.WorkTimer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth

private val TABS = listOf("Today", "Week", "Clients", "Summary")
private val SCOPES = listOf("This month", "All time")
private val PRESETS = listOf("This week", "Last week", "This month", "Last month")

/** Text longer than this is not put inside a share intent; the user is asked to save a file instead. */
private const val SHARE_MAX = 60_000

private fun Context.startSafely(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (e: ActivityNotFoundException) {
    false
} catch (e: RuntimeException) {
    false
}

private fun presetRange(preset: String, today: Long): LongRange = when (preset) {
    "Last week" -> WorkRules.weekRange(today - 7)
    "This month" -> WorkRules.monthRange(today)
    "Last month" -> WorkRules.monthRange(WorkRules.shiftMonth(today, -1))
    else -> WorkRules.weekRange(today)
}

@Composable
fun WorkLogScreen(onBack: () -> Unit) {
    val vm = adViewModel { WorkLogViewModel(WorkStore.get(it.appContext), it.appContext) }
    val data by vm.data.collectState()
    val context = LocalContext.current
    val currency = LocalCurrencySymbol.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val notify: (String) -> Unit = remember(snackbar) {
        { message: String ->
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                snackbar.showSnackbar(message)
            }
            Unit
        }
    }
    val notice = vm.notice
    LaunchedEffect(notice) { if (notice != null) { notify(notice); vm.notice = null } }

    val today = remember { Dates.today().coerceIn(WorkRules.MIN_DAY, WorkRules.MAX_DAY) }
    var tab by rememberSaveable { mutableStateOf(TABS[0]) }
    var weekOffset by rememberSaveable { mutableIntStateOf(0) }
    var monthOffset by rememberSaveable { mutableIntStateOf(0) }
    var clientScope by rememberSaveable { mutableStateOf(SCOPES[0]) }
    var openClient by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) } // an id, or "" for a new one
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    var startingTimer by rememberSaveable { mutableStateOf(false) }
    var discarding by rememberSaveable { mutableStateOf(false) }
    var exporting by rememberSaveable { mutableStateOf(false) }
    var exportFrom by rememberSaveable { mutableLongStateOf(WorkRules.weekRange(today).first) }
    var exportTo by rememberSaveable { mutableLongStateOf(WorkRules.weekRange(today).last) }

    val csvSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) vm.export(uri, exportFrom, exportTo, csv = true, currency = currency)
    }
    val textSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) vm.export(uri, exportFrom, exportTo, csv = false, currency = currency)
    }
    fun openExport(range: LongRange) { exportFrom = range.first; exportTo = range.last; exporting = true }

    val weekDay = (today + 7L * weekOffset).coerceIn(WorkRules.MIN_DAY, WorkRules.MAX_DAY)
    val week = WorkRules.weekRange(weekDay)
    val month = WorkRules.monthRange(WorkRules.shiftMonth(today, monthOffset).coerceIn(WorkRules.MIN_DAY, WorkRules.MAX_DAY))
    val weekLabel = (if (weekOffset == 0) "This week · " else "") + Dates.formatShort(week.first) + " to " + Dates.formatShort(week.last)
    val monthLabel = Dates.formatMonth(YearMonth.from(LocalDate.ofEpochDay(month.first)))

    ScreenScaffold(
        title = "Work log", onBack = onBack, snackbar = snackbar,
        actions = {
            IconButton(onClick = { openExport(if (tab == "Summary" || tab == "Clients") month else week) }, modifier = Modifier.testTag("worklog_export")) {
                Icon(Icons.Filled.IosShare, contentDescription = "Export")
            }
        },
        fab = { if (data != null) AddFab("Log work") { editing = "" } },
    ) { padding ->
        val d = data
        if (d == null) {
            CenterMessage("Loading…")
        } else {
            val entries = d.entries
            LazyColumn(
                Modifier.fillMaxSize().testTag("worklog_list"),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 96.dp),
            ) {
                item(key = "timer") { TimerCard(d.timer, onStart = { startingTimer = true }, onStop = { vm.stopTimer() }, onDiscard = { discarding = true }) }
                item(key = "tabs") { ChipRow(TABS, tab, { tab = it }, Modifier.padding(top = 12.dp)) }
                val row: @Composable (WorkEntry, Boolean) -> Unit = { e, showDay ->
                    EntryRow(e, currency, showDay, onEdit = { editing = e.id }, onDelete = { deleting = e.id }, onRepeat = { vm.repeat(e, today) })
                }
                when (tab) {
                    "Week" -> {
                        val list = WorkRules.inRange(entries, week.first, week.last)
                        item(key = "week_nav") { PeriodNav(weekLabel, { if (weekOffset > -1040) weekOffset-- }, { if (weekOffset < 52) weekOffset++ }, "worklog_week") }
                        item(key = "week_totals") { Totals(WorkRules.summarise(list), currency) }
                        if (list.isEmpty()) item(key = "week_none") { Note("Nothing logged in this week.") }
                        list.groupBy { it.day }.forEach { (day, ofDay) ->
                            item(key = "day_$day") { SectionHeader(Dates.formatDay(day) + " · " + WorkRules.durationText(ofDay.sumOf { it.minutes })) }
                            items(ofDay, key = { it.id }) { e -> row(e, false) }
                        }
                    }
                    "Clients" -> {
                        val list = if (clientScope == SCOPES[0]) WorkRules.inRange(entries, month.first, month.last) else entries
                        item(key = "scope") { ChipRow(SCOPES, clientScope, { clientScope = it }, Modifier.padding(top = 4.dp)) }
                        if (clientScope == SCOPES[0]) item(key = "month_nav") { PeriodNav(monthLabel, { if (monthOffset > -240) monthOffset-- }, { if (monthOffset < 12) monthOffset++ }, "worklog_month") }
                        val clients = WorkRules.byClient(list)
                        if (clients.isEmpty()) item(key = "clients_none") { Note("Nothing logged in this period.") }
                        clients.forEach { (name, s) ->
                            val open = openClient == name
                            item(key = "client_$name") {
                                ListRow(
                                    title = name,
                                    modifier = Modifier.testTag("worklog_client_row"),
                                    subtitle = summaryLine(s, currency) + (if (open) "" else " · tap to see the entries"),
                                    trailing = { Text(WorkRules.durationText(s.minutes), color = AdColors.Blue, fontWeight = FontWeight.SemiBold) },
                                    onClick = { openClient = if (open) null else name },
                                )
                            }
                            if (open) {
                                val mine = WorkRules.inRange(list.filter { it.client.trim().ifEmpty { WorkRules.NO_CLIENT }.equals(name, ignoreCase = true) }, WorkRules.MIN_DAY, WorkRules.MAX_DAY)
                                items(mine.take(200), key = { it.id }) { e -> row(e, true) }
                                if (mine.size > 200) item(key = "client_more") { Note("Showing the newest 200 of ${mine.size} entries. Export to see them all.") }
                            }
                        }
                    }
                    "Summary" -> {
                        val ofWeek = WorkRules.inRange(entries, week.first, week.last)
                        val ofMonth = WorkRules.inRange(entries, month.first, month.last)
                        item(key = "sum_week") {
                            SectionHeader("Week", actionLabel = "Export", onAction = { openExport(week) })
                            PeriodNav(weekLabel, { if (weekOffset > -1040) weekOffset-- }, { if (weekOffset < 52) weekOffset++ }, "worklog_week")
                            Totals(WorkRules.summarise(ofWeek), currency)
                            Spacer(Modifier.height(8.dp))
                            AdCard {
                                BarChart(
                                    WorkRules.minutesPerDay(ofWeek, week.first, week.last).map { Dates.formatDay(it.day).take(2) to it.minutes / 60f },
                                    description = "Hours per day",
                                )
                            }
                        }
                        item(key = "sum_month") {
                            SectionHeader("Month", actionLabel = "Export", onAction = { openExport(month) })
                            PeriodNav(monthLabel, { if (monthOffset > -240) monthOffset-- }, { if (monthOffset < 12) monthOffset++ }, "worklog_month")
                            val total = WorkRules.summarise(ofMonth)
                            Totals(total, currency)
                            val top = WorkRules.byClient(ofMonth).take(6)
                            if (top.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                AdCard {
                                    Text("Time by client", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
                                    top.forEach { (name, s) ->
                                        LabeledProgress(name, if (total.minutes > 0) s.minutes.toFloat() / total.minutes else 0f, summaryLine(s, currency))
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        val list = WorkRules.inRange(entries, today, today)
                        item(key = "today_totals") { Spacer(Modifier.height(8.dp)); Totals(WorkRules.summarise(list), currency) }
                        when {
                            entries.isEmpty() && d.timer == null -> item(key = "empty") {
                                EmptyState(Icons.Filled.Timer, "No work logged yet", "Start the timer when you begin a job, or tap Log work to add time by hand.")
                            }
                            list.isEmpty() -> item(key = "today_none") { Note("Nothing logged today yet.") }
                            else -> items(list, key = { it.id }) { e -> row(e, false) }
                        }
                    }
                }
            }
        }
    }

    val d = data
    if (d != null) {
        val current = d.entries.firstOrNull { it.id == editing }
        if (editing != null && (editing == "" || current != null)) {
            EntryForm(
                existing = current, timerMode = false, today = today, entries = d.entries, clientNames = vm.clientNames, onClose = { editing = null },
                onSubmit = { day, client, task, duration, billable, rate, tags, ticket -> vm.save(current, day, client, task, duration, billable, rate, tags, ticket) },
            )
        }
        if (startingTimer) {
            EntryForm(
                existing = null, timerMode = true, today = today, entries = d.entries, clientNames = vm.clientNames, onClose = { startingTimer = false },
                onSubmit = { _, client, task, _, billable, rate, tags, ticket -> vm.startTimer(client, task, billable, rate, tags, ticket) },
            )
        }
        d.entries.firstOrNull { it.id == deleting }?.let { e ->
            ConfirmDialog(
                title = "Delete entry?",
                text = "\"${e.task.take(80)}\" (${WorkRules.durationText(e.minutes)}) will be removed from the work log.",
                onConfirm = { vm.delete(e.id); deleting = null },
                onDismiss = { deleting = null },
            )
        }
        if (discarding) {
            ConfirmDialog(
                title = "Discard timer?", text = "The time on the timer will not be logged.", confirmLabel = "Discard",
                onConfirm = { vm.discardTimer(); discarding = false }, onDismiss = { discarding = false },
            )
        }
        if (exporting) {
            val list = WorkRules.inRange(d.entries, exportFrom, exportTo)
            fun pick(launch: () -> Unit) {
                if (list.isEmpty()) notify("There is nothing to export in this period")
                else try { launch() } catch (e: ActivityNotFoundException) { notify("No file picker is available on this phone") }
            }
            ExportDialog(
                from = exportFrom, to = exportTo, today = today, summary = WorkRules.summarise(list), currency = currency,
                onRange = { from, to ->
                    val a = from.coerceIn(WorkRules.MIN_DAY, WorkRules.MAX_DAY)
                    val b = to.coerceIn(WorkRules.MIN_DAY, WorkRules.MAX_DAY)
                    exportFrom = minOf(a, b); exportTo = maxOf(a, b)
                },
                onCsv = { pick { csvSaver.launch(WorkExport.fileName(exportFrom, exportTo, "csv")) } },
                onReport = { pick { textSaver.launch(WorkExport.fileName(exportFrom, exportTo, "txt")) } },
                onShare = {
                    val text = WorkExport.report(list, exportFrom, exportTo, currency)
                    when {
                        list.isEmpty() -> notify("There is nothing to share in this period")
                        text.length > SHARE_MAX -> notify("This report is long. Save it as a file instead.")
                        !context.startSafely(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share report")) ->
                            notify("No app on this phone can take this")
                        else -> Unit
                    }
                },
                onClose = { exporting = false },
            )
        }
    }
}

private fun summaryLine(s: WorkSummary, currency: String): String =
    listOfNotNull(
        WorkRules.durationText(s.minutes),
        if (s.billableMinutes != s.minutes) "billable " + WorkRules.durationText(s.billableMinutes) else null,
        if (s.amountMinor > 0) Money.format(s.amountMinor, currency) else null,
    ).joinToString(" · ")

@Composable
private fun Note(text: String) {
    Text(text, color = AdColors.TextDim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp))
}

@Composable
private fun Totals(s: WorkSummary, currency: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StatTile("Hours", WorkRules.durationText(s.minutes), Modifier.weight(1f), sub = if (s.count == 1) "1 entry" else "${s.count} entries")
        StatTile("Billable", WorkRules.durationText(s.billableMinutes), Modifier.weight(1f))
        StatTile("Amount", Money.format(s.amountMinor, currency), Modifier.weight(1f))
    }
}

@Composable
private fun PeriodNav(label: String, onEarlier: () -> Unit, onLater: () -> Unit, tag: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onEarlier, modifier = Modifier.testTag("${tag}_prev")) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Earlier", tint = AdColors.Blue)
        }
        Text(label, Modifier.weight(1f).testTag("${tag}_label"), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleSmall)
        IconButton(onClick = onLater, modifier = Modifier.testTag("${tag}_next")) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Later", tint = AdColors.Blue)
        }
    }
}

@Composable
private fun EntryRow(e: WorkEntry, currency: String, showDay: Boolean, onEdit: () -> Unit, onDelete: () -> Unit, onRepeat: () -> Unit) {
    val amount = WorkRules.amountOf(e)
    val bits = listOfNotNull(
        if (showDay) Dates.formatShort(e.day) else null,
        e.client.ifBlank { WorkRules.NO_CLIENT },
        if (!e.billable) "Not billable" else if (amount > 0) Money.format(amount, currency) else "Billable",
        e.ticket.takeIf { it.isNotBlank() },
        e.tags.takeIf { it.isNotEmpty() }?.joinToString(" ") { "#$it" },
    )
    ListRow(
        title = e.task,
        modifier = Modifier.testTag("worklog_row"),
        subtitle = bits.joinToString(" · "),
        trailing = { Text(WorkRules.durationText(e.minutes), color = AdColors.Blue, fontWeight = FontWeight.SemiBold) },
        onClick = onEdit, onEdit = onEdit, onDelete = onDelete,
        extraMenu = listOf("Log again today" to onRepeat),
    )
}

@Composable
private fun TimerCard(timer: WorkTimer?, onStart: () -> Unit, onStop: () -> Unit, onDiscard: () -> Unit) {
    AdCard(Modifier.padding(top = 8.dp).testTag("worklog_timer")) {
        if (timer == null) {
            Text("Timer", style = MaterialTheme.typography.titleMedium)
            Text(
                "Start it when you begin a job. It keeps counting when you leave this screen or close the app.",
                style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
            )
            Spacer(Modifier.height(8.dp))
            Button(onClick = onStart, modifier = Modifier.testTag("worklog_timer_start")) { Text("Start timer") }
        } else {
            var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
            LaunchedEffect(timer.startedAt) {
                while (true) {
                    now = System.currentTimeMillis()
                    delay(1000)
                }
            }
            Text(timer.client + (if (timer.task.isBlank()) "" else " · " + timer.task), style = MaterialTheme.typography.titleSmall, maxLines = 2)
            Text(
                WorkRules.clockText(WorkRules.elapsedMillis(timer.startedAt, now)),
                style = MaterialTheme.typography.displaySmall, color = AdColors.Blue, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("worklog_timer_elapsed"),
            )
            Text("Started " + Dates.formatDateTime(timer.startedAt), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onStop, modifier = Modifier.testTag("worklog_timer_stop")) { Text("Stop and log") }
                OutlinedButton(onClick = onDiscard, modifier = Modifier.testTag("worklog_timer_discard")) { Text("Discard") }
            }
        }
    }
}

@Composable
private fun EntryForm(
    existing: WorkEntry?,
    timerMode: Boolean,
    today: Long,
    entries: List<WorkEntry>,
    clientNames: List<String>,
    onClose: () -> Unit,
    onSubmit: (day: Long?, client: String, task: String, duration: String, billable: Boolean, rate: String, tags: String, ticket: String) -> WorkFormErrors,
) {
    val k = (existing?.id ?: "new") + timerMode
    var day by rememberSaveable(k) { mutableStateOf<Long?>(existing?.day ?: today) }
    var client by rememberSaveable(k) { mutableStateOf(existing?.client ?: "") }
    var task by rememberSaveable(k) { mutableStateOf(existing?.task ?: "") }
    var duration by rememberSaveable(k) { mutableStateOf(existing?.let { WorkRules.durationText(it.minutes) } ?: "") }
    var billable by rememberSaveable(k) { mutableStateOf(existing?.billable ?: true) }
    var rate by rememberSaveable(k) { mutableStateOf(existing?.let { Money.editable(it.rateMinor) } ?: "") }
    var tags by rememberSaveable(k) { mutableStateOf(existing?.tags?.joinToString(", ") ?: "") }
    var ticket by rememberSaveable(k) { mutableStateOf(existing?.ticket ?: "") }
    var errors by remember { mutableStateOf(WorkFormErrors()) }
    val suggestions = remember(client, entries, clientNames) { WorkRules.clientSuggestions(entries, clientNames, client) }

    FormDialog(
        title = if (timerMode) "Start timer" else if (existing == null) "Log work" else "Edit entry",
        onDismiss = onClose,
        saveLabel = if (timerMode) "Start" else "Save",
        onSave = {
            errors = onSubmit(day, client, task, duration, billable, rate, tags, ticket)
            if (errors.ok) onClose()
        },
    ) {
        if (!timerMode) DateInput("Date", day, { day = it ?: day }, error = errors.day)
        TextInput(client, { client = it }, "Client or project", error = errors.client, maxLength = WorkRules.MAX_CLIENT)
        if (suggestions.isNotEmpty()) {
            ChipRow(suggestions, null, { picked ->
                client = picked
                if (rate.isBlank()) rate = Money.editable(WorkRules.lastRateFor(entries, picked))
            })
        }
        TextInput(task, { task = it }, if (timerMode) "What you are working on" else "What was done", error = errors.task, singleLine = false, maxLength = WorkRules.MAX_TASK)
        if (!timerMode) {
            TextInput(duration, { duration = it }, "Time spent", error = errors.duration, placeholder = "1h 30m, 1:30 or 90", maxLength = 24)
            ChipRow(listOf("15m", "30m", "1h", "2h"), duration.trim().takeIf { it.isNotEmpty() }, { duration = it })
        }
        SwitchRow("Billable", billable, { billable = it })
        MoneyInput(rate, { rate = it }, label = "Hourly rate", error = errors.rate)
        TextInput(tags, { tags = it }, "Tags", placeholder = "wordpress, ssl", maxLength = 200)
        TextInput(ticket, { ticket = it }, "Ticket or reference", maxLength = WorkRules.MAX_TICKET)
    }
}

@Composable
private fun ExportDialog(
    from: Long,
    to: Long,
    today: Long,
    summary: WorkSummary,
    currency: String,
    onRange: (Long, Long) -> Unit,
    onCsv: () -> Unit,
    onReport: () -> Unit,
    onShare: () -> Unit,
    onClose: () -> Unit,
) {
    val preset = PRESETS.firstOrNull { presetRange(it, today).let { r -> r.first == from && r.last == to } }
    FormDialog(title = "Export work log", onDismiss = onClose, onSave = onClose, saveLabel = "Done") {
        ChipRow(PRESETS, preset, { p -> presetRange(p, today).let { onRange(it.first, it.last) } })
        DateInput("From", from, { if (it != null) onRange(it, maxOf(it, to)) })
        DateInput("To", to, { if (it != null) onRange(minOf(from, it), it) })
        Text(
            (if (summary.count == 1) "1 entry" else "${summary.count} entries") + " · " + summaryLine(summary, currency),
            color = AdColors.TextDim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("worklog_export_summary"),
        )
        Button(onClick = onCsv, modifier = Modifier.fillMaxWidth().testTag("worklog_export_csv")) { Text("Save as spreadsheet (CSV)") }
        OutlinedButton(onClick = onReport, modifier = Modifier.fillMaxWidth().testTag("worklog_export_text")) { Text("Save as text report") }
        OutlinedButton(onClick = onShare, modifier = Modifier.fillMaxWidth().testTag("worklog_export_share")) { Text("Share text report") }
    }
}
