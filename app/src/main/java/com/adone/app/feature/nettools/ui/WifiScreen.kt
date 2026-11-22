package com.adone.app.feature.nettools.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ProgressRings
import com.adone.app.core.ui.RingArc
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.animatedFraction
import com.adone.app.core.ui.enterStagger
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.nettools.data.NetInfo
import com.adone.app.feature.nettools.data.WifiNow
import com.adone.app.feature.nettools.domain.ScanThrottle
import com.adone.app.feature.nettools.domain.WifiBand
import com.adone.app.feature.nettools.domain.WifiMath
import com.adone.app.feature.nettools.domain.WifiNet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal data class WifiUi(
    val permission: Boolean = false,
    val locationOn: Boolean = true,
    val wifiOn: Boolean = true,
    val denied: Boolean = false,
    val now: WifiNow? = null,
    /** Signal of the last minute, one reading a second, as "dB above -100" so that stronger is higher. */
    val signal: List<Float?> = emptyList(),
    val nets: List<WifiNet> = emptyList(),
    val scanning: Boolean = false,
    /** elapsedRealtime of the last scan that brought fresh results; null when none yet. */
    val lastScan: Long? = null,
    val clock: Long = 0,
    val waitMs: Long = 0,
    val scanNote: String? = null,
)

internal class WifiViewModel(private val info: NetInfo) : ViewModel() {
    var ui by mutableStateOf(WifiUi(permission = info.hasFineLocation()))
        private set
    private val scanTimes = ArrayList<Long>()
    private var backOffUntil = 0L
    private var autoScanned = false

    /** One reading of the current connection; called once a second while the screen is visible. */
    fun tick() {
        val clock = SystemClock.elapsedRealtime()
        val now = safelyOrNull { info.wifiNow() }
        val permission = info.hasFineLocation()
        ui = ui.copy(
            permission = permission, locationOn = info.locationOn(), wifiOn = info.wifiEnabled(), now = now,
            signal = (ui.signal + now?.let { (it.rssi + 100).coerceIn(0, 100).toFloat() }).takeLast(60),
            clock = clock, waitMs = waitMs(clock),
        )
        if (permission && !autoScanned) {
            autoScanned = true
            // What the system already knows is shown at once; a fresh scan follows.
            ui = ui.copy(nets = info.scanResults())
            scan()
        }
    }

    private fun waitMs(clock: Long): Long = maxOf(ScanThrottle.waitMs(scanTimes, clock), backOffUntil - clock, 0L)

    fun permissionResult(granted: Boolean) {
        ui = ui.copy(permission = granted, denied = !granted)
    }

    fun scan() {
        if (ui.scanning) return
        val clock = SystemClock.elapsedRealtime()
        if (!info.hasFineLocation()) return
        if (!info.wifiEnabled()) {
            ui = ui.copy(scanNote = "Wi-Fi is switched off. Turn it on to see nearby networks.")
            return
        }
        if (!info.locationOn()) {
            ui = ui.copy(scanNote = "Location is switched off. Android only hands out the list of nearby networks while it is on.")
            return
        }
        val wait = waitMs(clock)
        if (wait > 0) {
            ui = ui.copy(waitMs = wait, scanNote = "Android lets an app scan ${ScanThrottle.MAX_SCANS} times in two minutes. The next scan is possible in ${(wait + 999) / 1000} s.")
            return
        }
        scanTimes.add(clock)
        while (scanTimes.size > 16) scanTimes.removeAt(0)
        ui = ui.copy(scanning = true, scanNote = null)
        viewModelScope.launch {
            try {
                val fresh = info.scan()
                val nets = info.scanResults()
                val done = SystemClock.elapsedRealtime()
                // A refused scan means the system's own limit was hit (other apps count too): wait before asking again.
                if (!fresh) backOffUntil = done + 30_000
                ui = ui.copy(
                    nets = nets, lastScan = if (fresh) done else ui.lastScan, clock = done, waitMs = waitMs(done),
                    scanNote = when {
                        fresh -> null
                        nets.isEmpty() -> "Android did not run a scan just now and has no earlier results. Try again in half a minute."
                        else -> "Android did not run a new scan just now (it limits how often apps may ask). These are the most recent results it has."
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                ui = ui.copy(scanNote = "The scan did not work this time.")
            } finally {
                ui = ui.copy(scanning = false)
            }
        }
    }
}

@Composable
fun WifiAnalyserScreen(onBack: () -> Unit) {
    val vm = adViewModel { WifiViewModel(NetInfo(it.appContext)) }
    val ui = vm.ui
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> vm.permissionResult(granted) }
    WhileVisible {
        while (true) {
            vm.tick()
            delay(1000)
        }
    }

    NetScreen(title = "Wi-Fi analyser", onBack = onBack) {
        val now = ui.now
        if (!ui.wifiOn) {
            MessageCard("Wi-Fi is switched off.", bad = true)
        } else if (now == null) {
            AdCard(Modifier.enterStagger(0)) { Text("Not connected to a Wi-Fi network.", style = MaterialTheme.typography.bodyMedium) }
        } else {
            CurrentCard(now, ui.signal, ui.permission && ui.locationOn)
        }

        SectionHeader("Nearby networks")
        when {
            !ui.permission -> AdCard(Modifier.enterStagger(1)) {
                Text("Location permission is needed", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(4.dp))
                Text(
                    "The list of Wi-Fi networks around you reveals where you are, so Android only gives it to apps with the precise location permission, " +
                        "and only while location is switched on. AD ONE uses it for this screen alone: it does not read your position and nothing leaves the phone.",
                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                )
                if (ui.denied) {
                    Spacer(Modifier.height(6.dp))
                    Note("Not allowed. That is fine: signal strength, speed and channel of your own connection are still shown above. If Android no longer asks, allow Location for AD ONE in the phone's app settings.", color = AdColors.Warn)
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        try { permission.launch(Manifest.permission.ACCESS_FINE_LOCATION) } catch (e: ActivityNotFoundException) { vm.permissionResult(false) }
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("net_wifi_permission"),
                ) { Text("Allow location") }
            }
            !ui.locationOn -> AdCard(Modifier.enterStagger(1)) {
                Text("Location is switched off", style = MaterialTheme.typography.titleSmall)
                Note("Android only hands out the list of nearby networks while location is on. Switch it on, then come back.", Modifier.padding(vertical = 4.dp))
                OutlinedButton(
                    onClick = {
                        try { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: ActivityNotFoundException) { } catch (e: SecurityException) { }
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("net_wifi_location"),
                ) { Text("Open location settings") }
            }
            else -> {
                val waitSeconds = (ui.waitMs + 999) / 1000
                Button(
                    onClick = vm::scan, enabled = !ui.scanning && ui.waitMs <= 0,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("net_wifi_start"),
                ) { Text(if (ui.scanning) "Scanning…" else if (ui.waitMs > 0) "Next scan in $waitSeconds s" else "Scan now") }
                val last = ui.lastScan
                Note(
                    (if (last == null) "Not scanned yet in this visit." else "Last scanned ${agoText(ui.clock - last)}.") +
                        " Android allows an app ${ScanThrottle.MAX_SCANS} scans in two minutes.",
                )
                ui.scanNote?.let { Note(it, color = AdColors.Warn) }

                if (ui.nets.isEmpty() && !ui.scanning) {
                    Note("No networks in the results yet.")
                }
                listOf(WifiBand.GHZ_2_4, WifiBand.GHZ_5, WifiBand.GHZ_6).forEachIndexed { i, band ->
                    val nets = ui.nets.filter { WifiMath.band(it.frequency) == band }.sortedByDescending { it.rssi }
                    if (nets.isNotEmpty()) BandCard(band, nets, ui.nets, i)
                }
            }
        }
    }
}

private fun agoText(ms: Long): String = when {
    ms < 5_000 -> "just now"
    ms < 90_000 -> "${ms / 1000} s ago"
    else -> "${ms / 60_000} min ago"
}

@Composable
private fun CurrentCard(now: WifiNow, signal: List<Float?>, namesVisible: Boolean) {
    val strength = WifiMath.signalFraction(now.rssi)
    val color = when {
        now.rssi >= -60 -> AdColors.Good
        now.rssi >= -75 -> AdColors.Warn
        else -> AdColors.Bad
    }
    AdCard(Modifier.enterStagger(0).testTag("net_wifi_current")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProgressRings(listOf(RingArc(strength, color)), diameter = 104.dp, stroke = 10.dp) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${now.rssi}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text("dBm", style = MaterialTheme.typography.labelSmall, color = AdColors.TextDim)
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(now.ssid ?: "Connected network", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Signal: ${WifiMath.quality(now.rssi)}", style = MaterialTheme.typography.bodyMedium)
                if (now.linkMbps > 0) Text("Link ${now.linkMbps} Mbps", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                if (now.ssid == null && !namesVisible) Text("Name hidden until location is allowed and on", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            }
        }
        Spacer(Modifier.height(10.dp))
        LineChart(listOf(ChartLine(signal, color, fill = true)), height = 64.dp, minTop = 70f, slots = 60, grid = false, description = "Signal strength over the last minute")
        Note("Signal over the last minute (higher is stronger). Walk around to find weak spots.", Modifier.padding(top = 4.dp, bottom = 6.dp))
        val band = WifiMath.band(now.frequency)
        InfoRow("Access point", now.bssid ?: "", copy = now.bssid != null)
        InfoRow("Frequency", "${now.frequency} MHz · ${band.label}")
        InfoRow("Channel", WifiMath.channel(now.frequency)?.toString() ?: "")
        if (now.txMbps > 0 || now.rxMbps > 0) InfoRow("Link speed", "send ${now.txMbps} Mbps · receive ${now.rxMbps} Mbps")
        InfoRow("Standard", now.standard)
        InfoRow("Security", now.security)
    }
}

@Composable
private fun BandCard(band: WifiBand, nets: List<WifiNet>, all: List<WifiNet>, index: Int) {
    val advice = WifiMath.recommend(all, band)
    AdCard(Modifier.enterStagger(2 + index, key = band.name).testTag("net_wifi_band_${band.name.lowercase()}")) {
        Text("${band.label}: ${nets.size} network" + if (nets.size == 1) "" else "s", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(8.dp))
        ChannelChart(band, nets, advice?.channel)
        ChartLegend("Your network" to AdColors.Good, "Others" to AdColors.Blue)
        if (advice != null) {
            Spacer(Modifier.height(8.dp))
            Text(advice.text, style = MaterialTheme.typography.bodyMedium)
            if (band == WifiBand.GHZ_5) Note("Compared: the channels every router may use without radar detection (36 to 48, 149 to 161).")
        }
        Spacer(Modifier.height(8.dp))
        nets.take(40).forEach { net -> NetRow(net) }
        if (nets.size > 40) Note("… and ${nets.size - 40} weaker ones.")
    }
}

@Composable
private fun NetRow(net: WifiNet) {
    val strength by animatedFraction(WifiMath.signalFraction(net.rssi))
    val bar = if (net.connected) AdColors.Good else AdColors.Blue
    val track = AdColors.Surface2
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                net.ssid.ifBlank { "(hidden network)" } + if (net.connected) " · connected" else "",
                style = MaterialTheme.typography.bodyMedium, fontWeight = if (net.connected) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOf("ch ${WifiMath.channel(net.frequency) ?: "?"}", "${net.widthMhz} MHz", net.security, net.standard.substringBefore(" (")).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(horizontalAlignment = Alignment.End, modifier = Modifier.width(72.dp)) {
            Text("${net.rssi} dBm", style = MaterialTheme.typography.bodySmall)
            Canvas(Modifier.fillMaxWidth().height(4.dp)) {
                drawLine(track, Offset(0f, size.height / 2f), Offset(size.width, size.height / 2f), strokeWidth = size.height)
                drawLine(bar, Offset(0f, size.height / 2f), Offset(size.width * strength, size.height / 2f), strokeWidth = size.height)
            }
        }
    }
}

/**
 * Which part of the band each network occupies: one shape per network, as wide as its channel width and as
 * tall as its signal. Overlapping shapes are networks that disturb each other. The recommended channel gets a
 * vertical marker.
 */
@Composable
private fun ChannelChart(band: WifiBand, nets: List<WifiNet>, recommended: Int?) {
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall
    val own = AdColors.Good
    val other = AdColors.Blue
    val axis = AdColors.Hairline
    val labelColor = AdColors.TextDim
    val pick = AdColors.Warn
    val spans = nets.map { WifiMath.span(it) }
    val from = if (band == WifiBand.GHZ_2_4) 2400 else (spans.minOf { it.first } - 10)
    val to = if (band == WifiBand.GHZ_2_4) 2496 else maxOf(spans.maxOf { it.second } + 10, from + 100)
    val channels = if (band == WifiBand.GHZ_2_4) listOf(1, 6, 11) else nets.mapNotNull { WifiMath.channel(it.frequency) }.distinct().sorted()
    val description = "Channel use on ${band.label}: " + WifiMath.occupancy(nets, band).entries.joinToString { "channel ${it.key}: ${it.value}" }
    Canvas(Modifier.fillMaxWidth().height(150.dp).semantics { contentDescription = description }) {
        val labelRoom = 18.dp.toPx()
        val h = size.height - labelRoom
        val w = size.width
        fun x(mhz: Int): Float = (mhz - from).toFloat() / (to - from).toFloat() * w
        drawLine(axis, Offset(0f, h), Offset(w, h), strokeWidth = 1f)
        // Weakest first, so the strong networks (the ones that matter) are drawn on top.
        nets.sortedBy { it.rssi }.forEach { net ->
            val (lo, hi) = WifiMath.span(net)
            val top = h - (0.12f + 0.88f * WifiMath.signalFraction(net.rssi)) * h
            val left = x(lo)
            val right = x(hi)
            val shoulder = (right - left) * 0.18f
            val shape = Path().apply {
                moveTo(left, h)
                lineTo(left + shoulder, top)
                lineTo(right - shoulder, top)
                lineTo(right, h)
            }
            val color = if (net.connected) own else other
            drawPath(Path().apply { addPath(shape); close() }, color.copy(alpha = if (net.connected) 0.28f else 0.12f))
            drawPath(shape, color.copy(alpha = if (net.connected) 1f else 0.75f), style = Stroke(if (net.connected) 2.5.dp.toPx() else 1.5.dp.toPx()))
        }
        if (recommended != null) {
            WifiMath.frequency(band, recommended)?.let { f ->
                drawLine(pick, Offset(x(f), 0f), Offset(x(f), h), strokeWidth = 2.dp.toPx())
            }
        }
        var lastRight = -1f
        channels.forEach { channel ->
            val f = WifiMath.frequency(band, channel) ?: return@forEach
            val layout = measurer.measure(channel.toString(), labelStyle)
            val left = (x(f) - layout.size.width / 2f).coerceIn(0f, maxOf(0f, w - layout.size.width))
            // Labels that would run into the previous one are skipped rather than overprinted.
            if (left > lastRight + 4.dp.toPx()) {
                drawText(layout, color = if (channel == recommended) pick else labelColor, topLeft = Offset(left, h + 3.dp.toPx()))
                lastRight = left + layout.size.width
            }
        }
    }
}
