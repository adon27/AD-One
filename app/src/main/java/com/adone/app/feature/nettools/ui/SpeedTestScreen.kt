package com.adone.app.feature.nettools.ui

import android.content.ActivityNotFoundException
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.enterStagger
import com.adone.app.core.ui.tagsAsIds
import com.adone.app.feature.nettools.data.NetInfo
import com.adone.app.feature.nettools.data.NetStore
import com.adone.app.feature.nettools.domain.NetMath
import com.adone.app.feature.nettools.domain.SpeedMath
import com.adone.app.feature.nettools.domain.SpeedMode
import com.adone.app.feature.nettools.domain.SpeedRecord
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val CAPS = listOf(500 * SpeedMath.MB, SpeedMath.GB, 2 * SpeedMath.GB, 5 * SpeedMath.GB, 10 * SpeedMath.GB)

@Composable
fun SpeedTestScreen(onBack: () -> Unit) {
    val vm = adViewModel { SpeedTestViewModel(NetStore(it), NetInfo(it.appContext)) }
    val ui = vm.ui
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var confirmClear by rememberSaveable { mutableStateOf(false) }

    val notice = vm.notice
    LaunchedEffect(notice) {
        if (notice != null) {
            snackbar.showSnackbar(notice)
            vm.noticeShown()
        }
    }
    KeepScreenOn(ui.running)
    StopWhenHidden { vm.stop("Stopped because AD ONE went to the background.") }

    NetScreen(title = "Speed test", onBack = onBack, snackbar = snackbar) {
        Box(Modifier.fillMaxWidth().enterStagger(0), contentAlignment = Alignment.Center) {
            SpeedGauge(
                mbps = if (ui.running) ui.liveMbps else (ui.down ?: 0.0),
                caption = when {
                    ui.running -> ui.status
                    ui.phase == SpeedPhase.DONE -> "Download"
                    else -> "Ready"
                },
                running = ui.running,
            )
        }
        if (ui.running) {
            LinearProgressIndicator(
                progress = { ui.progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(6.dp),
                color = AdColors.Blue, trackColor = AdColors.Surface2,
            )
            if (ui.phase == SpeedPhase.BOTH) Note("Upload right now: ${SpeedMath.formatMbps(ui.liveUpMbps)} Mbps")
        }

        Column(Modifier.enterStagger(1), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StatRow("Download, Mbps" to SpeedMath.formatMbps(ui.down), "Upload, Mbps" to SpeedMath.formatMbps(ui.up))
            StatRow("Ping" to NetMath.ms(ui.ping), "Jitter" to NetMath.ms(ui.jitter), "Packet loss" to (ui.loss?.let { NetMath.percent(it) } ?: "n/a"))
            StatRow("Data used" to SpeedMath.formatBytes(ui.bytesUsed), "Data limit" to SpeedMath.formatBytes(ui.capBytes))
        }

        ui.message?.let { MessageCard(it, bad = ui.messageBad) }

        if (ui.bursts.isNotEmpty()) {
            BurstCard(ui)
        } else if (ui.downGraph.isNotEmpty() || ui.upGraph.isNotEmpty()) {
            AdCard {
                Text("Throughput over time", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                LineChart(
                    listOf(ChartLine(ui.downGraph, AdColors.Blue, fill = true), ChartLine(ui.upGraph, AdColors.Good)),
                    slots = if (ui.mode == SpeedMode.STRESS) 0 else 50, description = "Throughput over time, download and upload in megabits per second",
                )
                Spacer(Modifier.height(8.dp))
                ChartLegend("Download" to AdColors.Blue, "Upload" to AdColors.Good)
            }
        }

        AdCard(Modifier.enterStagger(2)) {
            Text("Mode", style = MaterialTheme.typography.titleSmall)
            ChipRow(SpeedMode.entries, ui.mode, onSelect = vm::setMode, label = { it.label })
            Note(ui.mode.hint + if (ui.mode.bursts > 0) ". Between samples nothing is transferred." else "")
            if (ui.mode == SpeedMode.STRESS) {
                Spacer(Modifier.height(8.dp))
                Text("Duration", style = MaterialTheme.typography.titleSmall)
                ChipRow(listOf(1, 5, 15), ui.stressMinutes, onSelect = vm::setStressMinutes, label = { "$it min" })
            }
            Spacer(Modifier.height(8.dp))
            Text("Data limit", style = MaterialTheme.typography.titleSmall)
            ChipRow(CAPS, ui.capBytes, onSelect = vm::setCap, label = { SpeedMath.formatBytes(it) })
            Note("The test ends by itself as soon as this much data has been used.")
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = ui.server, onValueChange = vm::setServer, enabled = !ui.running, singleLine = true,
                label = { Text("Custom server (optional)") },
                placeholder = { Text("https://speed.example.com/backend") },
                isError = ui.serverError != null,
                supportingText = {
                    val error = ui.serverError
                    if (error != null) Text(error, color = AdColors.Bad)
                    else Text("Leave empty to use Cloudflare. Otherwise the folder of a LibreSpeed server that holds garbage.php and empty.php.")
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth().testTag("net_speed_server"),
            )
        }

        RunButton(
            running = ui.running, onStart = vm::requestStart, onStop = { vm.stop() },
            startTag = "net_speed_start", stopTag = "net_speed_stop", startLabel = "Start " + ui.mode.label.lowercase(),
        )
        Note("The screen stays on during a test. The test stops if you leave this screen or the app: Android limits the network of apps in the background, which would falsify the result.")

        SectionHeader("History")
        if (ui.history.isEmpty()) {
            Note("Finished tests are listed here with date, network, speeds, ping and jitter. They are kept only on this phone (the last 200).")
        } else {
            val recent = ui.history.takeLast(30)
            AdCard {
                Text("Trend, last ${recent.size} tests", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                LineChart(
                    listOf(ChartLine(recent.map { it.down?.toFloat() }, AdColors.Blue, fill = true), ChartLine(recent.map { it.up?.toFloat() }, AdColors.Good)),
                    height = 110.dp, description = "Trend of download and upload speed over the last ${recent.size} tests",
                )
                Spacer(Modifier.height(8.dp))
                ChartLegend("Download" to AdColors.Blue, "Upload" to AdColors.Good)
            }
            ui.history.takeLast(20).reversed().forEach { HistoryRow(it) }
            if (ui.history.size > 20) Note("Showing the latest 20 of ${ui.history.size}. The CSV export contains all of them.")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val intent = vm.csvIntent()
                            if (intent == null) vm.showNotice("The history could not be prepared for sharing")
                            else try {
                                context.startActivity(intent)
                            } catch (e: ActivityNotFoundException) {
                                vm.showNotice("No app on this phone can receive the file")
                            } catch (e: SecurityException) {
                                vm.showNotice("The other app refused the file")
                            }
                        }
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("net_speed_export"),
                ) { Text("Export CSV") }
                TextButton(onClick = { confirmClear = true }, enabled = !ui.running, modifier = Modifier.heightIn(min = 48.dp).testTag("net_speed_clear")) {
                    Text("Clear history", color = AdColors.Bad)
                }
            }
        }
    }

    ui.confirm?.let { c ->
        var accepted by remember(c) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = vm::dismissConfirm,
            modifier = Modifier.tagsAsIds(),
            containerColor = AdColors.Surface2,
            title = { Text("Start " + ui.mode.label.lowercase() + "?") },
            text = {
                Column {
                    Text("Network: ${c.network}", fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Text(c.estimate)
                    if (c.metered) {
                        Spacer(Modifier.height(12.dp))
                        Text("This connection is metered (mobile data or a plan with a limit). The test counts against your allowance and may cost money.", color = AdColors.Warn)
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                                .toggleable(value = accepted, role = Role.Checkbox, onValueChange = { accepted = it }).testTag("net_speed_metered_ok"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = accepted, onCheckedChange = null)
                            Spacer(Modifier.width(12.dp))
                            Text("Yes, use my metered data for this test")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = vm::start, enabled = !c.metered || accepted, modifier = Modifier.testTag("net_speed_confirm")) { Text("Start") }
            },
            dismissButton = { TextButton(onClick = vm::dismissConfirm, modifier = Modifier.testTag("dialog_cancel")) { Text("Cancel") } },
        )
    }

    if (confirmClear) {
        ConfirmDialog(
            title = "Clear the history?",
            text = "All ${ui.history.size} saved speed test results will be deleted from this phone.",
            confirmLabel = "Clear",
            onConfirm = { vm.clearHistory(); confirmClear = false },
            onDismiss = { confirmClear = false },
        )
    }
}

@Composable
private fun BurstCard(ui: SpeedUi) {
    val down = SpeedMath.burstStats(ui.bursts.map { it.down })
    val up = SpeedMath.burstStats(ui.bursts.map { it.up })
    AdCard {
        Text("Stability: sample ${ui.bursts.size} of ${ui.mode.bursts.coerceAtLeast(ui.bursts.size)}", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(8.dp))
        LineChart(
            listOf(ChartLine(ui.bursts.map { it.down?.toFloat() }, AdColors.Blue, fill = true), ChartLine(ui.bursts.map { it.up?.toFloat() }, AdColors.Good)),
            slots = ui.mode.bursts, description = "Download and upload speed of each sample",
        )
        Spacer(Modifier.height(8.dp))
        ChartLegend("Download" to AdColors.Blue, "Upload" to AdColors.Good, "Outage" to AdColors.Bad)
        Spacer(Modifier.height(8.dp))
        listOf("Download" to down, "Upload" to up).forEach { (label, s) ->
            if (s != null) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = AdColors.BlueSoft)
                Text(
                    "min ${SpeedMath.formatMbps(s.min)} · avg ${SpeedMath.formatMbps(s.avg)} · max ${SpeedMath.formatMbps(s.max)} · std dev ${SpeedMath.formatMbps(s.stddev)} Mbps",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "Dips below half of the average: ${s.dips} · Outages: ${s.outages}",
                    style = MaterialTheme.typography.bodySmall, color = if (s.dips + s.outages > 0) AdColors.Warn else AdColors.TextDim,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
            }
        }
    }
}

private val HISTORY_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.getDefault())

@Composable
private fun HistoryRow(r: SpeedRecord) {
    val whenText = remember(r.time) { runCatching { HISTORY_TIME.format(Instant.ofEpochMilli(r.time).atZone(ZoneId.systemDefault())) }.getOrDefault("") }
    val mode = SpeedMode.of(r.mode).label
    ListRow(
        title = "Down ${SpeedMath.formatMbps(r.down)} · Up ${SpeedMath.formatMbps(r.up)} Mbps",
        subtitle = listOf(
            whenText, mode, r.network, "ping " + NetMath.ms(r.ping), "jitter " + NetMath.ms(r.jitter),
            r.loss?.let { "loss " + NetMath.percent(it) } ?: "", SpeedMath.formatBytes(r.bytes),
        ).filter { it.isNotBlank() }.joinToString(" · "),
    )
}
