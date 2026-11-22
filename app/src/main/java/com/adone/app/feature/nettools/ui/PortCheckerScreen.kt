package com.adone.app.feature.nettools.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.animatedFraction
import com.adone.app.core.ui.enterStagger
import com.adone.app.core.ui.selectedChipColors
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.nettools.data.Lookups
import com.adone.app.feature.nettools.data.NetStore
import com.adone.app.feature.nettools.data.PingEngine
import com.adone.app.feature.nettools.data.PortResult
import com.adone.app.feature.nettools.data.PortState
import com.adone.app.feature.nettools.domain.HostList
import com.adone.app.feature.nettools.domain.HostRules
import com.adone.app.feature.nettools.domain.NetMath
import com.adone.app.feature.nettools.domain.PortPreset
import com.adone.app.feature.nettools.domain.PortSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal data class PortsUi(
    val host: String = "",
    val hostError: String? = null,
    val portsText: String = "",
    val portsError: String? = null,
    /** The tick for the host currently typed. Reset whenever the host changes. */
    val ticked: Boolean = false,
    val needTick: Boolean = false,
    val authorised: List<String> = emptyList(),
    val running: Boolean = false,
    val address: String = "",
    val total: Int = 0,
    val results: List<PortResult> = emptyList(),
    val message: String? = null,
    val messageBad: Boolean = false,
)

internal class PortCheckerViewModel(store: NetStore) : NetViewModel(store) {
    var ui by mutableStateOf(PortsUi())
        private set
    private var job: Job? = null
    private var runs = 0

    init {
        viewModelScope.launch {
            val saved = safelyOrNull { store.authorised() } ?: emptyList()
            ui = ui.copy(authorised = saved)
        }
    }

    fun setHost(text: String) { if (!ui.running) ui = ui.copy(host = text, hostError = null, ticked = false, needTick = false) }
    fun setPorts(text: String) { if (!ui.running) ui = ui.copy(portsText = text.take(600), portsError = null) }
    fun setTicked(value: Boolean) { if (!ui.running) ui = ui.copy(ticked = value, needTick = false) }

    fun ports(): List<Int> = (PortSpec.parse(ui.portsText) as? PortSpec.Parsed.Ok)?.ports ?: emptyList()

    /** Adds a preset's ports to the list, or takes them out again when all of them are already in it. */
    fun togglePreset(preset: PortPreset) {
        if (ui.running) return
        val current = ports()
        val next = if (current.containsAll(preset.ports)) current - preset.ports.toSet() else (current + preset.ports).distinct().sorted()
        ui = ui.copy(portsText = next.joinToString(", "), portsError = null)
    }

    fun isAuthorised(host: String): Boolean = HostRules.normalise(host) in ui.authorised

    fun forget(host: String) {
        val list = ui.authorised - HostRules.normalise(host)
        ui = ui.copy(authorised = list, ticked = false)
        viewModelScope.launch { safelyOrNull { store.saveAuthorised(list) } }
    }

    fun start() {
        if (ui.running) return
        val host = HostRules.normalise(ui.host)
        val problem = HostRules.error(host)
        if (problem != null) {
            ui = ui.copy(hostError = problem)
            return
        }
        val ports = when (val parsed = PortSpec.parse(ui.portsText)) {
            is PortSpec.Parsed.Bad -> {
                ui = ui.copy(portsError = parsed.reason)
                return
            }
            is PortSpec.Parsed.Ok -> parsed.ports
        }
        // The confirmation is asked once per host and remembered; without it no connection is attempted.
        val known = host in ui.authorised
        if (!known && !ui.ticked) {
            ui = ui.copy(needTick = true)
            return
        }
        var authorised = ui.authorised
        if (!known) {
            authorised = (listOf(host) + authorised).take(HostList.MAX_AUTHORISED)
            viewModelScope.launch { safelyOrNull { store.saveAuthorised(authorised) } }
        }
        ui = ui.copy(host = host, hostError = null, portsError = null, needTick = false, authorised = authorised, running = true, address = "", total = ports.size, results = emptyList(), message = null, messageBad = false)
        val run = ++runs
        job = viewModelScope.launch {
            try {
                val address = PingEngine.resolve(host)
                if (address == null) {
                    ui = ui.copy(message = "That host name could not be found. Check the spelling and your connection.", messageBad = true)
                    return@launch
                }
                ui = ui.copy(address = address.hostAddress ?: "")
                Lookups.ports(address, ports).collect { r -> ui = ui.copy(results = (ui.results + r).sortedBy { it.port }) }
                val open = ui.results.count { it.state == PortState.OPEN }
                val closed = ui.results.count { it.state == PortState.CLOSED }
                val filtered = ui.results.size - open - closed
                ui = ui.copy(message = "$open open, $closed closed, $filtered filtered or unreachable, out of ${ui.results.size} checked.")
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                ui = ui.copy(message = "The check stopped because of an unexpected problem.", messageBad = true)
            } finally {
                if (run == runs) ui = ui.copy(running = false)
            }
        }
    }

    fun stop() {
        job?.cancel()
        if (ui.running) ui = ui.copy(running = false)
    }
}

@Composable
private fun stateColor(state: PortState) = when (state) {
    PortState.OPEN -> AdColors.Good
    PortState.CLOSED -> AdColors.TextDim
    PortState.FILTERED -> AdColors.Warn
    PortState.ERROR -> AdColors.Bad
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PortCheckerScreen(onBack: () -> Unit) {
    val vm = adViewModel { PortCheckerViewModel(NetStore(it)) }
    val ui = vm.ui
    val host = HostRules.normalise(ui.host)
    val known = host in ui.authorised
    val selected = vm.ports()
    KeepScreenOn(ui.running)
    StopWhenHidden { vm.stop() }

    NetScreen(title = "Port checker", onBack = onBack) {
        Note("Checks whether specific TCP ports of one server accept connections: for confirming that your own services are reachable and your firewall does what you intended.", Modifier.enterStagger(0))
        HostField(
            value = ui.host, onChange = vm::setHost, tag = "net_ports_host", error = ui.hostError, enabled = !ui.running,
            favourites = vm.favourites, onToggleFavourite = vm::toggleFavourite, modifier = Modifier.enterStagger(1),
        )

        AdCard(Modifier.enterStagger(2)) {
            Text("Ports", style = MaterialTheme.typography.titleSmall)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PortSpec.presets.forEach { preset ->
                    val on = selected.containsAll(preset.ports)
                    FilterChip(
                        selected = on, onClick = { vm.togglePreset(preset) }, enabled = !ui.running,
                        label = { Text(preset.label) },
                        leadingIcon = if (on) ({ Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }) else null,
                        colors = selectedChipColors(), modifier = Modifier.testTag("net_ports_preset_${preset.label.lowercase()}"),
                    )
                }
            }
            OutlinedTextField(
                value = ui.portsText, onValueChange = { text -> vm.setPorts(text.filter { it in '0'..'9' || it == ',' || it == ' ' || it == '-' }) },
                label = { Text("Port list") }, placeholder = { Text("22, 80, 443, 8000-8010") }, enabled = !ui.running, singleLine = false, maxLines = 3,
                isError = ui.portsError != null,
                supportingText = {
                    val error = ui.portsError
                    if (error != null) Text(error, color = AdColors.Bad) else Text("${selected.size} of at most ${PortSpec.MAX_PORTS} ports. Ranges may cover up to ${PortSpec.MAX_RANGE}.")
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth().testTag("net_ports_list"),
            )
        }

        AdCard(Modifier.enterStagger(3)) {
            if (known) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Check, contentDescription = null, tint = AdColors.Good)
                    Spacer(Modifier.width(12.dp))
                    Text("You confirmed that you own or may test $host.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { vm.forget(host) }, enabled = !ui.running) { Text("Forget") }
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .toggleable(value = ui.ticked, enabled = !ui.running, role = Role.Checkbox, onValueChange = vm::setTicked).testTag("net_ports_authorised"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = ui.ticked, onCheckedChange = null)
                    Spacer(Modifier.width(12.dp))
                    Text("I own this host or am authorised to test it", style = MaterialTheme.typography.bodyLarge)
                }
                Note(
                    if (ui.needTick) "Tick the box first. Probing servers without permission can break the law and the rules of your network."
                    else "Asked once per host and remembered on this phone. Probing servers without permission can break the law and the rules of your network.",
                    color = if (ui.needTick) AdColors.Bad else AdColors.TextDim,
                )
            }
        }

        RunButton(running = ui.running, onStart = vm::start, onStop = vm::stop, startTag = "net_ports_start", stopTag = "net_ports_stop", startLabel = "Check ${selected.size} port" + if (selected.size == 1) "" else "s")
        Note("One host per run, at most ${PortSpec.MAX_PORTS} ports, ${Lookups.PORT_PARALLEL} connections at a time, ${Lookups.PORT_TIMEOUT_MS / 1000} s to answer. Nothing is sent to the service; if it greets first (SSH, mail), the start of that greeting is shown.")

        if (ui.running || ui.results.isNotEmpty()) {
            val progress by animatedFraction(if (ui.total == 0) 0f else ui.results.size.toFloat() / ui.total)
            if (ui.running) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(6.dp), color = AdColors.Blue, trackColor = AdColors.Surface2)
        }
        ui.message?.let { MessageCard(it, bad = ui.messageBad) }

        if (ui.results.isNotEmpty()) {
            SectionHeader("Results for ${ui.host}" + if (ui.address.isNotEmpty() && ui.address != ui.host) " (${ui.address})" else "")
            AdCard(Modifier.testTag("net_ports_result")) {
                ui.results.forEach { r ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag("net_port_${r.port}"), verticalAlignment = Alignment.CenterVertically) {
                        Text("${r.port}", style = MaterialTheme.typography.titleSmall, fontFamily = FontFamily.Monospace, modifier = Modifier.width(64.dp))
                        Column(Modifier.weight(1f)) {
                            Text(PortSpec.serviceName(r.port).ifEmpty { "TCP" }, style = MaterialTheme.typography.bodyMedium)
                            if (r.banner.isNotEmpty()) Text(r.banner, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, fontFamily = FontFamily.Monospace, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(r.state.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = stateColor(r.state))
                            if (r.ms != null) Text(NetMath.ms(r.ms), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                        }
                    }
                }
            }
            AdCard {
                Text("What the words mean", style = MaterialTheme.typography.titleSmall)
                PortState.entries.forEach { s ->
                    Text("${s.label}: ${s.hint}.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
        Note("The check stops when you leave this screen or the app.")
    }
}
