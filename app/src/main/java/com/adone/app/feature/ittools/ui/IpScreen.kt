package com.adone.app.feature.ittools.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.ShimmerBlock
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.enterStagger
import com.adone.app.feature.ittools.data.ItNet
import com.adone.app.feature.ittools.data.ItRepository
import com.adone.app.feature.ittools.data.NetReply
import com.adone.app.feature.ittools.domain.IpKind
import com.adone.app.feature.ittools.domain.IpTools
import com.adone.app.feature.ittools.domain.MacTools
import com.adone.app.feature.ittools.domain.OuiTable
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Result of one online lookup. [asked] is the value it belongs to, so a result is never shown under another input. */
internal sealed class OnlineLookup {
    object Idle : OnlineLookup()
    class Busy(val asked: String) : OnlineLookup()
    class Rows(val asked: String, val rows: List<Pair<String, String>>, val millis: Long) : OnlineLookup()
    class Message(val asked: String, val text: String) : OnlineLookup()
}

internal class IpViewModel(private val repo: ItRepository) : ViewModel() {
    var table by mutableStateOf<OuiTable?>(null)
        private set
    var ipOnline by mutableStateOf<OnlineLookup>(OnlineLookup.Idle)
        private set
    var macOnline by mutableStateOf<OnlineLookup>(OnlineLookup.Idle)
        private set
    private var ipJob: Job? = null
    private var macJob: Job? = null

    init { viewModelScope.launch { table = repo.ouiTable() } }

    /** Only ever called from the button. Sends the address to ipinfo.io and nothing else. */
    fun lookupIp(ip: String) {
        ipJob?.cancel()
        ipOnline = OnlineLookup.Busy(ip)
        ipJob = viewModelScope.launch {
            ipOnline = when (val r = ItNet.get("https://ipinfo.io/$ip/json", "application/json")) {
                is NetReply.Failed -> OnlineLookup.Message(ip, r.message)
                is NetReply.Http -> when {
                    r.code == 429 -> OnlineLookup.Message(ip, "ipinfo.io allows a limited number of free lookups per day; that limit is reached.")
                    r.code !in 200..299 -> OnlineLookup.Message(ip, "ipinfo.io answered with error ${r.code}.")
                    else -> IpTools.parseIpInfo(r.body)?.let { OnlineLookup.Rows(ip, it, r.millis) } ?: OnlineLookup.Message(ip, "ipinfo.io sent an answer that could not be read.")
                }
            }
        }
    }

    /** Only ever called from the button. Sends the three-byte vendor prefix, never the whole address. */
    fun lookupMac(oui: String) {
        macJob?.cancel()
        macOnline = OnlineLookup.Busy(oui)
        macJob = viewModelScope.launch {
            macOnline = when (val r = ItNet.get("https://api.macvendors.com/" + oui.chunked(2).joinToString("-"), "text/plain")) {
                is NetReply.Failed -> OnlineLookup.Message(oui, r.message)
                is NetReply.Http -> when {
                    r.code == 404 -> OnlineLookup.Message(oui, "macvendors.com does not know this prefix either.")
                    r.code == 429 -> OnlineLookup.Message(oui, "Too many lookups in a short time. Wait a few seconds and try again.")
                    r.code !in 200..299 || r.body.isBlank() || r.body.length > 200 || r.body.trimStart().startsWith("{") || r.body.trimStart().startsWith("<") ->
                        OnlineLookup.Message(oui, "macvendors.com did not give a usable answer (code ${r.code}).")
                    else -> OnlineLookup.Rows(oui, listOf("Vendor (macvendors.com)" to r.body.trim()), r.millis)
                }
            }
        }
    }
}

@Composable
fun IpScreen(onBack: () -> Unit) {
    val vm = adViewModel { IpViewModel(ItRepository(it)) }
    val snackbar = remember { SnackbarHostState() }
    val notify = rememberNotify(snackbar)
    var tab by rememberSaveable { mutableStateOf("IP address") }
    var ip by rememberSaveable { mutableStateOf("") }
    var mac by rememberSaveable { mutableStateOf("") }

    ItScreen("IP & MAC lookup", onBack, snackbar) {
        ChipRow(listOf("IP address", "MAC address"), tab, { tab = it })
        if (tab == "IP address") {
            ItInput(ip, { ip = it.trim() }, "IPv4 or IPv6 address", tag = "it_ip_input", maxLength = 60, placeholder = "192.168.1.10 or 2001:db8::1")
            val report = remember(ip) { IpTools.describe(ip) }
            if (ip.isNotEmpty() && report == null) ItStatus("That is not an IP address. Use dotted IPv4 (also a plain number or 0x hex) or IPv6.", Tone.BAD)
            if (ip.isEmpty()) ItNote("Classifies the address and converts it between notations. Works offline.")
            if (report != null) {
                val tone = when (report.kind) { IpKind.PUBLIC -> Tone.INFO; IpKind.PRIVATE, IpKind.LOOPBACK -> Tone.GOOD; else -> Tone.WARN }
                ItStatus("IPv${report.version} · ${report.kind.label}: ${report.kind.meaning}", tone, Modifier.enterStagger(0, key = report.kind), tag = "it_ip_kind")
                ItNote("Range: ${report.range}")
                ItRows(report.rows, notify, Modifier.enterStagger(1, key = report.version), tag = "it_ip_result")
                ItActions("ip", { report.rows.joinToString("\n") { "${it.first}: ${it.second}" } + "\nKind: ${report.kind.label} (${report.range})" }, notify, onPaste = { ip = it.trim().take(60) }, onClear = { ip = "" })

                SectionHeader("Provider and country")
                if (report.kind != IpKind.PUBLIC) {
                    ItNote("Only public addresses have a provider to look up; this one is ${report.kind.label.lowercase()}.")
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ItRun("Look up at ipinfo.io", "ip", Icons.Filled.TravelExplore, { vm.lookupIp(report.canonical) }, busy = vm.ipOnline is OnlineLookup.Busy)
                        Spacer(Modifier.width(10.dp))
                        OnlineBadge()
                    }
                    ItNote("Pressing the button sends this one address to ipinfo.io over HTTPS. Nothing is sent before that.")
                    OnlineResult(vm.ipOnline, report.canonical, notify)
                }
            }
        } else {
            ItInput(mac, { mac = it }, "MAC address", tag = "it_ip_mac_input", maxLength = 40, placeholder = "00:1A:2B:3C:4D:5E")
            val report = remember(mac) { MacTools.describe(mac) }
            if (mac.isNotBlank() && report == null) ItStatus("A MAC address has 12 hex digits, with or without : - . between them.", Tone.BAD)
            if (mac.isBlank()) ItNote("Accepts colon, dash, Cisco dotted and plain notation. The vendor comes from a table inside the app.")
            if (report != null) {
                val table = vm.table
                val vendor = table?.vendor(report.oui)
                val vendorText = when {
                    report.broadcast -> "Broadcast address (every device on the network)"
                    report.local -> "None: this is a locally administered address (set by software, e.g. a randomised Wi-Fi address or a virtual machine)" + (vendor?.let { ". The prefix is the convention of $it" } ?: "")
                    table == null -> "Loading the vendor table…"
                    vendor != null -> vendor
                    else -> "Not in the built-in table (${table.size} prefixes)"
                }
                ItRows(
                    listOf(
                        "Colon" to report.colon, "Dash" to report.dash, "Cisco" to report.cisco, "Plain" to report.bare,
                        "Vendor prefix (OUI)" to report.oui.chunked(2).joinToString(":"), "Vendor" to vendorText,
                        "Delivery" to if (report.multicast) "Multicast / group address" else "Unicast (one device)",
                        "Administration" to if (report.local) "Locally administered (randomised or virtual)" else "Universal (assigned by the manufacturer)",
                    ),
                    notify, Modifier.enterStagger(0, key = report.local), tag = "it_ip_mac_result",
                )
                ItActions("ip", { "${report.colon}\n${report.dash}\n${report.cisco}\nVendor: $vendorText" }, notify, onPaste = { mac = it.trim().take(40) }, onClear = { mac = "" })
                if (!report.local && !report.broadcast && table != null && vendor == null) {
                    SectionHeader("Ask online")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ItRun("Look up at macvendors.com", "ip", Icons.Filled.TravelExplore, { vm.lookupMac(report.oui) }, busy = vm.macOnline is OnlineLookup.Busy, tagSuffix = "mac_run")
                        Spacer(Modifier.width(10.dp))
                        OnlineBadge()
                    }
                    ItNote("Sends only the first three bytes (${report.oui.chunked(2).joinToString("-")}), which identify the manufacturer, not the device.")
                    OnlineResult(vm.macOnline, report.oui, notify)
                }
            }
        }
    }
}

@Composable
private fun OnlineResult(state: OnlineLookup, current: String, notify: (String) -> Unit) {
    when (state) {
        is OnlineLookup.Busy -> if (state.asked == current) ShimmerBlock(height = 96.dp)
        is OnlineLookup.Message -> if (state.asked == current) ItStatus(state.text, Tone.WARN)
        is OnlineLookup.Rows -> if (state.asked == current) {
            ItRows(state.rows, notify, Modifier.enterStagger(0, key = state.asked), tag = "it_ip_online_result")
            AdCard { Text("Answered in ${state.millis} ms. Location data for IP addresses is approximate.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim) }
        }
        OnlineLookup.Idle -> Unit
    }
}
