package com.adone.app.feature.nettools.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.animatedFraction
import com.adone.app.core.ui.enterStagger
import com.adone.app.core.ui.pulse
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.nettools.data.NetStore
import com.adone.app.feature.nettools.data.PingEngine
import com.adone.app.feature.nettools.domain.HostRules
import com.adone.app.feature.nettools.domain.NetMath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** One step of the path. [address] is null while the hop is being probed and when nothing answered. */
internal data class Hop(
    val ttl: Int, val pending: Boolean = true, val address: String? = null, val name: String? = null,
    val times: List<Double?> = emptyList(), val destination: Boolean = false,
)

internal data class TraceUi(
    val host: String = "",
    val hostError: String? = null,
    val running: Boolean = false,
    val target: String = "",
    val hops: List<Hop> = emptyList(),
    val message: String? = null,
    val messageBad: Boolean = false,
)

internal class TracerouteViewModel(store: NetStore) : NetViewModel(store) {
    var ui by mutableStateOf(TraceUi())
        private set
    private var job: Job? = null
    private var runs = 0

    fun setHost(text: String) { if (!ui.running) ui = ui.copy(host = text, hostError = null) }

    private fun replace(hop: Hop) { ui = ui.copy(hops = ui.hops.map { if (it.ttl == hop.ttl) hop else it }) }

    fun start() {
        if (ui.running) return
        val host = HostRules.normalise(ui.host)
        val problem = HostRules.error(host)
        if (problem != null) {
            ui = ui.copy(hostError = problem)
            return
        }
        ui = ui.copy(host = host, hostError = null, running = true, target = "", hops = emptyList(), message = null, messageBad = false)
        val run = ++runs
        job = viewModelScope.launch {
            try {
                trace(host, run)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                ui = ui.copy(message = "The trace stopped because of an unexpected problem.", messageBad = true)
            } finally {
                if (run == runs) ui = ui.copy(running = false, hops = ui.hops.filter { !it.pending })
            }
        }
    }

    private suspend fun trace(host: String, run: Int) {
        val address = PingEngine.resolve(host)
        val literal = address?.hostAddress
        if (address == null || literal == null) {
            ui = ui.copy(message = "That host name could not be found. Check the spelling and your connection.", messageBad = true)
            return
        }
        if (!PingEngine.icmpAvailable()) {
            ui = ui.copy(message = "Traceroute needs the phone's ping program, and this phone does not let apps run it.", messageBad = true)
            return
        }
        ui = ui.copy(target = literal)
        val overhead = PingEngine.spawnOverheadMs()
        var silent = 0
        for (ttl in 1..MAX_HOPS) {
            ui = ui.copy(hops = ui.hops + Hop(ttl))
            val probes = coroutineScope { List(PROBES) { async { PingEngine.ttlProbe(address, ttl) } }.awaitAll() }
            if (probes.all { it == null }) {
                ui = ui.copy(message = "The phone's ping program could not be run.", messageBad = true)
                return
            }
            val answered = probes.filterNotNull().filter { it.from != null }
            val from = answered.firstOrNull()?.from?.takeIf { HostRules.isSafeIpArgument(it) || HostRules.isName(it) }
            val reached = answered.any { it.reached }
            // Only the destination's reply carries a measured time. For routers on the way the time is the wait
            // for their answer, less what starting the ping program costs on this phone: close, but an estimate.
            val times = probes.map { p ->
                when {
                    p == null || p.from == null -> null
                    p.reached -> p.ms
                    else -> (p.wallMs - overhead).coerceAtLeast(0.1)
                }
            }
            replace(Hop(ttl, pending = false, address = from, times = times, destination = reached))
            if (from != null) {
                // Names are a courtesy and can take seconds: looked up on the side, never holding the trace back.
                viewModelScope.launch {
                    val name = safelyOrNull { PingEngine.reverseName(from) }
                    if (name != null && run == runs) ui = ui.copy(hops = ui.hops.map { if (it.ttl == ttl && it.address == from) it.copy(name = name) else it })
                }
            }
            if (reached) {
                ui = ui.copy(message = "Reached $literal in $ttl hop" + (if (ttl == 1) "" else "s") + ".")
                return
            }
            if (answered.any { it.unreachable }) {
                ui = ui.copy(message = "The router at hop $ttl reports that the destination cannot be reached from there.", messageBad = true)
                return
            }
            silent = if (from == null) silent + 1 else 0
            if (silent >= MAX_SILENT) {
                ui = ui.copy(
                    hops = ui.hops.dropLast(MAX_SILENT - 1),
                    message = "Stopped: $MAX_SILENT hops in a row gave no answer. The destination, or a firewall in front of it, does not reply to ping, so the rest of the path cannot be seen.",
                )
                return
            }
        }
        ui = ui.copy(message = "Stopped at the limit of $MAX_HOPS hops without reaching the destination.")
    }

    fun stop() {
        job?.cancel()
        if (ui.running) ui = ui.copy(running = false, hops = ui.hops.filter { !it.pending })
    }

    companion object {
        const val MAX_HOPS = 30
        const val PROBES = 3
        const val MAX_SILENT = 8
    }
}

@Composable
fun TracerouteScreen(onBack: () -> Unit) {
    val vm = adViewModel { TracerouteViewModel(NetStore(it)) }
    val ui = vm.ui
    KeepScreenOn(ui.running)
    StopWhenHidden { vm.stop() }

    NetScreen(title = "Traceroute", onBack = onBack) {
        HostField(
            value = ui.host, onChange = vm::setHost, tag = "net_traceroute_host", error = ui.hostError, enabled = !ui.running,
            favourites = vm.favourites, onToggleFavourite = vm::toggleFavourite, onGo = vm::start, modifier = Modifier.enterStagger(0),
        )
        RunButton(running = ui.running, onStart = vm::start, onStop = vm::stop, startTag = "net_traceroute_start", stopTag = "net_traceroute_stop", startLabel = "Trace route")
        Note("Sends pings with a rising hop limit (up to ${TracerouteViewModel.MAX_HOPS} hops, ${TracerouteViewModel.PROBES} probes each). Every router that answers shows up as one step.")

        ui.message?.let { MessageCard(it, bad = ui.messageBad) }

        if (ui.hops.isNotEmpty()) {
            SectionHeader(if (ui.target.isNotEmpty()) "Path to ${ui.target}" else "Path")
            val slowest = ui.hops.maxOfOrNull { hop -> hop.times.filterNotNull().maxOrNull() ?: 0.0 }?.coerceAtLeast(1.0) ?: 1.0
            ui.hops.forEach { hop -> HopRow(hop, slowest) }
            Note("Times with ≈ are estimates (routers do not report one). \"No answer\" on a step in the middle is normal: many routers ignore these probes but still pass traffic on.")
        }
        Note("The trace stops when you leave this screen or the app.")
    }
}

@Composable
private fun HopRow(hop: Hop, slowest: Double) {
    val beat by pulse(700)
    val answered = hop.times.filterNotNull()
    val average = if (answered.isEmpty()) null else answered.sum() / answered.size
    val bar by animatedFraction(if (average == null) 0f else (average / slowest).toFloat())
    AdCard(Modifier.enterStagger(0, key = "hop${hop.ttl}").testTag("net_hop_${hop.ttl}")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(32.dp).clip(CircleShape).background(if (hop.destination) AdColors.Good else if (hop.pending) AdColors.BlueDim.copy(alpha = 0.4f + 0.6f * beat) else AdColors.BlueDim),
                contentAlignment = Alignment.Center,
            ) {
                Text("${hop.ttl}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = if (hop.destination) AdColors.Black else AdColors.BlueSoft)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        hop.pending -> "Probing…"
                        hop.address == null -> "No answer"
                        else -> hop.address
                    },
                    style = MaterialTheme.typography.titleSmall, color = if (hop.address == null) AdColors.TextDim else AdColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                val sub = listOfNotNull(hop.name, if (hop.destination) "destination" else null).joinToString(" · ")
                if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (!hop.pending && hop.address != null) {
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(AdColors.Surface2)) {
                Box(Modifier.fillMaxWidth(bar.coerceIn(0.02f, 1f)).height(4.dp).clip(RoundedCornerShape(2.dp)).background(if (hop.destination) AdColors.Good else AdColors.Blue))
            }
            Text(
                hop.times.joinToString("   ") { t -> if (t == null) "*" else (if (hop.destination) "" else "≈ ") + NetMath.ms(t) },
                style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}
