package com.adone.app.feature.nettools.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.animatedFraction
import com.adone.app.core.ui.enterStagger
import com.adone.app.core.ui.pulse
import com.adone.app.feature.nettools.data.NetInfo
import com.adone.app.feature.nettools.data.NetStore
import com.adone.app.feature.nettools.data.PingMethod
import com.adone.app.feature.nettools.data.PingPreference
import com.adone.app.feature.nettools.domain.NetMath

private fun countLabel(count: Int): String = if (count == 0) "Continuous" else "$count"

private fun intervalLabel(ms: Long): String = if (ms % 1000 == 0L) "${ms / 1000} s" else "0.${ms / 100} s"

/** Loss in the warning colours, but always with its number: colour only underlines it. */
@Composable
private fun lossColor(percent: Double) = when {
    percent <= 0.0 -> AdColors.Good
    percent < 5.0 -> AdColors.Warn
    else -> AdColors.Bad
}

@Composable
fun PingScreen(onBack: () -> Unit) {
    val vm = adViewModel { PingViewModel(NetStore(it)) }
    val ui = vm.ui
    KeepScreenOn(ui.running)
    StopWhenHidden { vm.stop() }

    NetScreen(title = "Ping", onBack = onBack) {
        HostField(
            value = ui.host, onChange = vm::setHost, tag = "net_ping_host", error = ui.hostError, enabled = !ui.running,
            favourites = vm.favourites, onToggleFavourite = vm::toggleFavourite, onGo = vm::start, modifier = Modifier.enterStagger(0),
        )
        AdCard(Modifier.enterStagger(1)) {
            Text("Probes", style = MaterialTheme.typography.titleSmall)
            ChipRow(listOf(1, 5, 10, 50, 0), ui.count, onSelect = vm::setCount, label = { countLabel(it) })
            Text("Interval", style = MaterialTheme.typography.titleSmall)
            ChipRow(listOf(200L, 500L, 1000L), ui.intervalMs, onSelect = vm::setInterval, label = { intervalLabel(it) })
            Text("Method", style = MaterialTheme.typography.titleSmall)
            ChipRow(PingPreference.entries, ui.preference, onSelect = vm::setPreference, label = { it.label })
            Note("Auto uses real ICMP ping and switches to TCP connect timing (port 443, then 80) when ICMP gets no answer.")
        }
        RunButton(running = ui.running, onStart = vm::start, onStop = vm::stop, startTag = "net_ping_start", stopTag = "net_ping_stop", startLabel = "Start ping")

        ui.message?.let { MessageCard(it, bad = true) }

        val stats = ui.stats
        if (ui.method != null || stats != null) {
            AdCard(Modifier.testTag("net_ping_result")) {
                val beat by pulse(900)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        (ui.method?.label ?: "Ping") + if (ui.address.isNotEmpty()) " to ${ui.address}" else "",
                        style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f),
                        color = if (ui.running) AdColors.Blue.copy(alpha = 0.6f + 0.4f * beat) else AdColors.Text,
                    )
                    Text(if (ui.running) "running" else "finished", style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
                }
                ui.note?.let { Note(it, Modifier.padding(top = 4.dp), color = AdColors.Warn) }
                Spacer(Modifier.height(8.dp))
                LineChart(
                    listOf(ChartLine(ui.chart, AdColors.Blue, fill = true)), minTop = 10f, slots = if (ui.count in 1..PingViewModel.CHART_POINTS) ui.count else 0,
                    description = "Latency of each probe in milliseconds; marks on the baseline are lost probes",
                )
                Note("Latency per probe. A red mark on the baseline is a lost probe.", Modifier.padding(top = 4.dp))
            }
        }
        if (stats != null) {
            StatRow("Sent" to "${stats.sent}", "Received" to "${stats.received}", "Loss" to NetMath.percent(stats.lossPercent))
            StatRow("Min" to NetMath.ms(stats.min), "Average" to NetMath.ms(stats.avg), "Max" to NetMath.ms(stats.max))
            StatRow("Std dev" to NetMath.ms(stats.stddev), "Jitter" to NetMath.ms(stats.jitter), "Median" to NetMath.ms(stats.median))
            ui.summary?.let { Note(it) }
        }
        Note("The ping stops when you leave this screen or the app.")
    }
}

/** One target in a table: name, method, sparkline, last/average latency and loss. */
@Composable
private fun ProbeRowCard(row: ProbeRow, index: Int, onRemove: (() -> Unit)? = null) {
    AdCard(Modifier.enterStagger(index, key = row.key).testTag("net_row_${row.key}")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(row.label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val detail = listOf(
                    if (row.label != row.host) row.host else "", if (row.address.isNotEmpty() && row.address != row.host) row.address else "",
                    row.method?.takeIf { it == PingMethod.TCP }?.label ?: "",
                ).filter { it.isNotEmpty() }.joinToString(" · ")
                if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(NetMath.percent(row.lossPercent) + " loss", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = if (row.sent == 0) AdColors.TextDim else lossColor(row.lossPercent))
                Text("${row.received} of ${row.sent}", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            }
            if (onRemove != null) {
                IconButton(onClick = onRemove) { Icon(Icons.Filled.Close, contentDescription = "Remove ${row.host}", tint = AdColors.TextDim) }
            }
        }
        val error = row.error
        if (error != null) {
            Note(error, Modifier.padding(top = 4.dp), color = AdColors.Bad)
        } else {
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                LineChart(
                    listOf(ChartLine(row.spark, AdColors.Blue)), modifier = Modifier.weight(1f), height = 36.dp, minTop = 5f, slots = ProbeRow.SPARK, grid = false,
                    description = "Recent latency of ${row.host}",
                )
                Spacer(Modifier.width(12.dp))
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.width(96.dp)) {
                    Text("last " + NetMath.ms(row.lastMs), style = MaterialTheme.typography.bodySmall)
                    Text("avg " + NetMath.ms(row.avgMs), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                    Text("max " + NetMath.ms(row.maxMs), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                }
            }
        }
    }
}

@Composable
fun MultiPingScreen(onBack: () -> Unit) {
    val vm = adViewModel { MultiPingViewModel(NetStore(it)) }
    val ui = vm.ui
    KeepScreenOn(ui.running)
    StopWhenHidden { vm.stop() }

    NetScreen(title = "Multi-ping", onBack = onBack) {
        HostField(
            value = ui.input, onChange = vm::setInput, tag = "net_multiping_host", label = "Host to add", error = ui.inputError, enabled = !ui.running,
            favourites = vm.favourites.filter { it !in ui.hosts }, onGo = { vm.addInput() }, modifier = Modifier.enterStagger(0),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { vm.addInput() }, enabled = !ui.running && ui.hosts.size < MultiPingViewModel.MAX_HOSTS, modifier = Modifier.heightIn(min = 48.dp).testTag("net_multiping_add")) {
                Text("Add host")
            }
            Text("${ui.hosts.size} of ${MultiPingViewModel.MAX_HOSTS}", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        }
        Note("Type the hosts you want to compare, one at a time or separated by spaces. Tapping a favourite fills the field. Address ranges and subnets are not accepted.")

        AdCard(Modifier.enterStagger(1)) {
            Text("Probes per host (one a second)", style = MaterialTheme.typography.titleSmall)
            ChipRow(listOf(10, 30, 100, 0), ui.count, onSelect = vm::setCount, label = { countLabel(it) })
        }
        RunButton(
            running = ui.running, onStart = vm::start, onStop = vm::stop, startTag = "net_multiping_start", stopTag = "net_multiping_stop",
            startLabel = "Ping ${ui.hosts.size} host" + if (ui.hosts.size == 1) "" else "s", enabled = ui.hosts.isNotEmpty() || ui.input.isNotBlank(),
        )

        if (ui.rows.isNotEmpty()) {
            SectionHeader(if (ui.running) "Live" else "Results")
            ui.rows.forEachIndexed { i, row -> ProbeRowCard(row, i) }
        } else if (ui.hosts.isNotEmpty()) {
            SectionHeader("Hosts")
            ui.hosts.forEachIndexed { i, host -> ProbeRowCard(ProbeRow(host, host, host), i, onRemove = { vm.remove(host) }) }
        }
        Note("The test stops when you leave this screen or the app.")
    }
}

@Composable
fun PacketLossScreen(onBack: () -> Unit) {
    val vm = adViewModel { PacketLossViewModel(NetStore(it), NetInfo(it.appContext)) }
    val ui = vm.ui
    KeepScreenOn(ui.running)
    StopWhenHidden { vm.stop() }

    NetScreen(title = "Packet loss test", onBack = onBack) {
        Note(
            "Pings three places at the same time, twice a second: your router, a public server on the internet (Cloudflare's 1.1.1.1) and, if you like, " +
                "a host of your own. Where the loss starts tells you whether the Wi-Fi or the ISP is at fault.",
            Modifier.enterStagger(0),
        )
        HostField(
            value = ui.host, onChange = vm::setHost, tag = "net_loss_host", label = "Your host (optional)", error = ui.hostError, enabled = !ui.running,
            favourites = vm.favourites, onToggleFavourite = vm::toggleFavourite, modifier = Modifier.enterStagger(1),
        )
        AdCard(Modifier.enterStagger(2)) {
            Text("Duration", style = MaterialTheme.typography.titleSmall)
            ChipRow(listOf(1, 2, 5, 10), ui.minutes, onSelect = vm::setMinutes, label = { "$it min" })
        }
        RunButton(running = ui.running, onStart = vm::start, onStop = vm::stop, startTag = "net_loss_start", stopTag = "net_loss_stop", startLabel = "Start ${ui.minutes}-minute test")

        if (ui.rows.isNotEmpty()) {
            val progress by animatedFraction(ui.progress)
            if (ui.running) {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(6.dp), color = AdColors.Blue, trackColor = AdColors.Surface2)
            }
            ui.verdict?.let { verdict ->
                AdCard(Modifier.testTag("net_loss_verdict")) {
                    Text(if (ui.finished) "Verdict" else "Verdict so far", style = MaterialTheme.typography.labelMedium, color = AdColors.BlueSoft)
                    Spacer(Modifier.size(4.dp))
                    Text(verdict, style = MaterialTheme.typography.bodyMedium)
                }
            }
            ui.rows.forEachIndexed { i, row -> ProbeRowCard(row, i) }
            if (ui.rows.none { it.key == PacketLossViewModel.KEY_GATEWAY }) {
                Note("No local router address was found (mobile data, or a VPN is active), so the local part is not tested separately.")
            }
        }
        Note("The test stops when you leave this screen or the app. It sends about 60 bytes per probe: a 10-minute run uses well under 1 MB.")
    }
}
