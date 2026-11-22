package com.adone.app.feature.nettools.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ProgressRings
import com.adone.app.core.ui.RingArc
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.enterStagger
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.nettools.data.NetInfo
import com.adone.app.feature.nettools.data.TrafficSample
import com.adone.app.feature.nettools.domain.SpeedMath
import kotlinx.coroutines.delay
import java.util.Locale

internal data class MonitorUi(
    val supported: Boolean = true,
    val paused: Boolean = false,
    val network: String = "",
    /** Current rates in bytes per second. */
    val rxRate: Double = 0.0,
    val txRate: Double = 0.0,
    val appRxRate: Double = 0.0,
    val appTxRate: Double = 0.0,
    /** The last minute in megabits per second, oldest first. */
    val rxGraph: List<Float> = emptyList(),
    val txGraph: List<Float> = emptyList(),
    val sessionRx: Long = 0,
    val sessionTx: Long = 0,
    val appSessionRx: Long = 0,
    val appSessionTx: Long = 0,
    val peakRx: Double = 0.0,
    val peakTx: Double = 0.0,
    val seconds: Long = 0,
)

/**
 * Reads the system's byte counters once a second and turns the differences into rates. Nothing is sent or
 * received by this screen itself, so AD ONE's own share stays at zero unless another of its tools is running.
 */
internal class MonitorViewModel(private val info: NetInfo) : ViewModel() {
    var ui by mutableStateOf(MonitorUi())
        private set
    private var last: TrafficSample? = null
    private var lastAt = 0L
    private var ticks = 0

    fun sample() {
        val clock = SystemClock.elapsedRealtime()
        val now = safelyOrNull { info.traffic() }
        if (now == null) {
            ui = ui.copy(supported = false)
            return
        }
        val before = last
        val elapsed = clock - lastAt
        last = now
        lastAt = clock
        // The network label changes rarely; asking every fifth second is plenty.
        val network = if (ticks++ % 5 == 0) info.snapshot().label else ui.network
        if (ui.paused || before == null || elapsed <= 0) {
            ui = ui.copy(supported = true, network = network)
            return
        }
        // Counters restart from zero when a network interface is re-created; a negative step is treated as none.
        val rx = (now.deviceRx - before.deviceRx).coerceAtLeast(0)
        val tx = (now.deviceTx - before.deviceTx).coerceAtLeast(0)
        val appRx = (now.appRx - before.appRx).coerceAtLeast(0)
        val appTx = (now.appTx - before.appTx).coerceAtLeast(0)
        val seconds = elapsed / 1000.0
        val s = ui
        ui = s.copy(
            supported = true, network = network,
            rxRate = rx / seconds, txRate = tx / seconds, appRxRate = appRx / seconds, appTxRate = appTx / seconds,
            rxGraph = (s.rxGraph + (rx * 8 / seconds / 1e6).toFloat()).takeLast(GRAPH_SECONDS),
            txGraph = (s.txGraph + (tx * 8 / seconds / 1e6).toFloat()).takeLast(GRAPH_SECONDS),
            sessionRx = s.sessionRx + rx, sessionTx = s.sessionTx + tx, appSessionRx = s.appSessionRx + appRx, appSessionTx = s.appSessionTx + appTx,
            peakRx = maxOf(s.peakRx, rx / seconds), peakTx = maxOf(s.peakTx, tx / seconds), seconds = s.seconds + Math.round(seconds),
        )
    }

    /** The app was in the background: the first reading after returning only sets a new starting point. */
    fun resumed() { last = null }

    fun setPaused(paused: Boolean) { ui = ui.copy(paused = paused, rxRate = if (paused) 0.0 else ui.rxRate, txRate = if (paused) 0.0 else ui.txRate, appRxRate = 0.0, appTxRate = 0.0) }

    fun reset() { ui = MonitorUi(supported = ui.supported, paused = ui.paused, network = ui.network) }

    companion object { const val GRAPH_SECONDS = 60 }
}

/** A rate in the unit people compare with their plan: bits per second, scaled. */
private fun rateText(bytesPerSecond: Double): String {
    val bits = bytesPerSecond * 8
    return when {
        bits < 1000 -> String.format(Locale.US, "%.0f bit/s", bits)
        bits < 1_000_000 -> String.format(Locale.US, "%.1f kbps", bits / 1000)
        else -> String.format(Locale.US, "%.2f Mbps", bits / 1_000_000)
    }
}

private fun duration(seconds: Long): String = if (seconds < 60) "$seconds s" else "${seconds / 60} min ${seconds % 60} s"

@Composable
fun NetworkMonitorScreen(onBack: () -> Unit) {
    val vm = adViewModel { MonitorViewModel(NetInfo(it.appContext)) }
    val ui = vm.ui
    WhileVisible {
        vm.resumed()
        while (true) {
            vm.sample()
            delay(1000)
        }
    }

    NetScreen(title = "Network monitor", onBack = onBack) {
        if (!ui.supported) {
            MessageCard("This phone does not provide traffic counters to apps, so there is nothing to show here.", bad = true)
        } else {
            MonitorBody(ui, vm)
        }
    }
}

@Composable
private fun MonitorBody(ui: MonitorUi, vm: MonitorViewModel) {
        AdCard(Modifier.enterStagger(0).testTag("net_monitor_live")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Two rings on the same logarithmic scale as the speed test dial: outer download, inner upload.
                ProgressRings(
                    listOf(
                        RingArc(SpeedMath.gaugeFraction(ui.rxRate * 8 / 1e6), AdColors.Blue),
                        RingArc(SpeedMath.gaugeFraction(ui.txRate * 8 / 1e6), AdColors.Good),
                    ),
                    diameter = 112.dp, stroke = 10.dp,
                )
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text("Download", style = MaterialTheme.typography.labelMedium, color = AdColors.Blue)
                    Text(rateText(ui.rxRate), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.size(6.dp))
                    Text("Upload", style = MaterialTheme.typography.labelMedium, color = AdColors.Good)
                    Text(rateText(ui.txRate), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                }
            }
            Spacer(Modifier.height(4.dp))
            Note((if (ui.paused) "Paused · " else "") + ui.network.ifBlank { "Reading the connection…" })
        }

        AdCard(Modifier.enterStagger(1)) {
            Text("Last minute, Mbps", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            LineChart(
                listOf(ChartLine(ui.rxGraph, AdColors.Blue, fill = true), ChartLine(ui.txGraph, AdColors.Good)),
                minTop = 0.1f, slots = MonitorViewModel.GRAPH_SECONDS, description = "Download and upload rate of the device over the last minute",
            )
            Spacer(Modifier.height(8.dp))
            ChartLegend("Download" to AdColors.Blue, "Upload" to AdColors.Good)
        }

        Column(Modifier.enterStagger(2), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StatRow("Received" to SpeedMath.formatBytes(ui.sessionRx), "Sent" to SpeedMath.formatBytes(ui.sessionTx), "Watching for" to duration(ui.seconds))
            StatRow("Peak download" to rateText(ui.peakRx), "Peak upload" to rateText(ui.peakTx))
        }

        AdCard(Modifier.enterStagger(3)) {
            Text("AD ONE's own share", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(4.dp))
            InfoRow("Right now", "down ${rateText(ui.appRxRate)} · up ${rateText(ui.appTxRate)}")
            InfoRow("This session", "received ${SpeedMath.formatBytes(ui.appSessionRx)} · sent ${SpeedMath.formatBytes(ui.appSessionTx)}")
            Note("The totals count everything on the phone, all apps and all networks together, since you opened this screen.")
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { vm.setPaused(!ui.paused) },
                modifier = Modifier.weight(1f).heightIn(min = 52.dp).testTag(if (ui.paused) "net_monitor_start" else "net_monitor_stop"),
            ) { Text(if (ui.paused) "Resume" else "Pause") }
            OutlinedButton(onClick = vm::reset, modifier = Modifier.weight(1f).heightIn(min = 52.dp).testTag("net_monitor_reset")) { Text("Reset totals") }
        }
        Note("Readings are taken once a second while this screen is visible; nothing is recorded in the background or saved.")
}
