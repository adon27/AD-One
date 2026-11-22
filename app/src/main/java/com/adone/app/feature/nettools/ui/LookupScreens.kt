package com.adone.app.feature.nettools.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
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
import com.adone.app.core.util.Dates
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.nettools.data.DnsOutcome
import com.adone.app.feature.nettools.data.IfaceInfo
import com.adone.app.feature.nettools.data.LinkDetails
import com.adone.app.feature.nettools.data.Lookups
import com.adone.app.feature.nettools.data.NetInfo
import com.adone.app.feature.nettools.data.PublicIp
import com.adone.app.feature.nettools.data.RdapOutcome
import com.adone.app.feature.nettools.domain.Dns
import com.adone.app.feature.nettools.domain.DnsResolver
import com.adone.app.feature.nettools.domain.DnsType
import com.adone.app.feature.nettools.domain.HostRules
import com.adone.app.feature.nettools.domain.Rdap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** The button of the three lookup screens: one request (or a pair), so there is nothing to stop, only to wait for. */
@Composable
private fun LookupButton(label: String, loading: Boolean, tag: String, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = !loading, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag(tag)) {
        Text(if (loading) "Looking up…" else label)
    }
}

// ───────────────────────── DNS lookup ─────────────────────────

internal data class DnsUi(
    val name: String = "",
    val nameError: String? = null,
    val type: DnsType = DnsType.A,
    val loading: Boolean = false,
    val asked: String = "",
    val askedType: DnsType = DnsType.A,
    val results: List<DnsOutcome> = emptyList(),
    val agree: Boolean? = null,
)

internal class DnsViewModel : ViewModel() {
    var ui by mutableStateOf(DnsUi())
        private set
    private var job: Job? = null
    private var runs = 0

    fun setName(text: String) { ui = ui.copy(name = text, nameError = null) }
    fun setType(type: DnsType) { ui = ui.copy(type = type, nameError = null) }

    fun lookup() {
        val type = ui.type
        val name = Dns.queryName(ui.name, type)
        if (name == null) {
            ui = ui.copy(nameError = if (type == DnsType.PTR) "Type an IP address to look up in reverse" else "Type a domain name, like example.com")
            return
        }
        job?.cancel()
        ui = ui.copy(loading = true, nameError = null, results = emptyList(), agree = null, asked = name, askedType = type)
        val run = ++runs
        job = viewModelScope.launch {
            try {
                // Both resolvers are asked at once: if one is down or blocked the other still answers, and when
                // both answer the two can be compared.
                val both = coroutineScope {
                    val a = async { Lookups.dns(DnsResolver.CLOUDFLARE, name, type) }
                    val b = async { Lookups.dns(DnsResolver.GOOGLE, name, type) }
                    listOf(a.await(), b.await())
                }
                val x = both[0].answer
                val y = both[1].answer
                ui = ui.copy(results = both, agree = if (x != null && y != null) Dns.agree(x, y, type) else null)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                ui = ui.copy(results = DnsResolver.entries.map { DnsOutcome(it, null, "The lookup failed unexpectedly.", 0) })
            } finally {
                if (run == runs) ui = ui.copy(loading = false)
            }
        }
    }
}

@Composable
fun DnsLookupScreen(onBack: () -> Unit) {
    val vm = adViewModel { DnsViewModel() }
    val ui = vm.ui

    NetScreen(title = "DNS lookup", onBack = onBack) {
        HostField(
            value = ui.name, onChange = vm::setName, tag = "net_dns_host", label = if (ui.type == DnsType.PTR) "IP address" else "Domain name",
            error = ui.nameError, onGo = vm::lookup, modifier = Modifier.enterStagger(0),
        )
        AdCard(Modifier.enterStagger(1)) {
            Text("Record type", style = MaterialTheme.typography.titleSmall)
            ChipRow(DnsType.entries, ui.type, onSelect = vm::setType, label = { it.name })
            Note(ui.type.hint)
        }
        LookupButton("Look up", ui.loading, "net_dns_start", vm::lookup)
        Note("The question is sent over HTTPS to Cloudflare and to Google at the same time, so the answers can be compared and one still works when the other is unreachable.")

        if (ui.loading) {
            ShimmerBlock()
            ShimmerBlock()
        }
        if (ui.results.isNotEmpty()) {
            SectionHeader("${ui.askedType.name} records for ${ui.asked}")
            AdCard(Modifier.testTag("net_dns_compare")) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ui.results.forEach { r ->
                        Column(Modifier.weight(1f)) {
                            Text(r.resolver.label, style = MaterialTheme.typography.labelMedium, color = AdColors.BlueSoft)
                            val answer = r.answer
                            if (answer == null) {
                                Text("Failed", style = MaterialTheme.typography.titleMedium, color = AdColors.Bad)
                            } else {
                                val n = answer.records.count { it.type == ui.askedType.name }
                                Text(if (answer.status == 0) "$n record" + (if (n == 1) "" else "s") else "Error ${answer.status}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text("${r.ms} ms", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                            }
                        }
                    }
                }
                ui.agree?.let { same ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (same) "Both resolvers give the same answer." else "The two resolvers give different answers. That is normal for services that answer by location or rotate addresses; for anything else it can mean a change is still spreading.",
                        style = MaterialTheme.typography.bodySmall, color = if (same) AdColors.Good else AdColors.Warn,
                    )
                }
            }
            ui.results.forEachIndexed { i, r -> DnsResultCard(r, i) }
        }
    }
}

@Composable
private fun DnsResultCard(r: DnsOutcome, index: Int) {
    val context = LocalContext.current
    AdCard(Modifier.enterStagger(index, key = "dns${r.resolver.name}${r.ms}").testTag("net_dns_result_${r.resolver.name.lowercase()}")) {
        Text(r.resolver.label, style = MaterialTheme.typography.titleSmall)
        Text("Resolver ${r.resolver.host} · answered in ${r.ms} ms", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        Spacer(Modifier.height(8.dp))
        val answer = r.answer
        if (answer == null) {
            Text(r.error ?: "No answer.", color = AdColors.Bad, style = MaterialTheme.typography.bodyMedium)
        } else {
            if (answer.status != 0) Text(answer.statusText, color = AdColors.Warn, style = MaterialTheme.typography.bodyMedium)
            if (answer.status == 0 && answer.records.isEmpty()) Text("The name exists, but it has no record of this type.", style = MaterialTheme.typography.bodyMedium)
            answer.records.forEach { rec ->
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Text(rec.data, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
                    Text("${rec.type} · TTL ${Dns.ttlText(rec.ttl)} · ${rec.name}", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                }
            }
            if (answer.records.isEmpty() && answer.authority.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text("Zone authority", style = MaterialTheme.typography.labelMedium, color = AdColors.BlueSoft)
                answer.authority.forEach { rec -> Text("${rec.type}: ${rec.data}", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim) }
            }
            val flags = listOfNotNull(if (answer.authenticated) "DNSSEC validated" else null, if (answer.truncated) "answer was truncated" else null)
            if (flags.isNotEmpty()) Note(flags.joinToString(" · "), Modifier.padding(top = 4.dp))
            if (answer.records.isNotEmpty()) {
                TextButton(onClick = { context.copyText("DNS records", answer.records.joinToString("\n") { "${it.name}\t${it.ttl ?: ""}\t${it.type}\t${it.data}" }) }) { Text("Copy records") }
            }
        }
    }
}

// ───────────────────────── WHOIS (RDAP) ─────────────────────────

internal data class WhoisUi(val query: String = "", val queryError: String? = null, val loading: Boolean = false, val outcome: RdapOutcome? = null)

internal class WhoisViewModel : ViewModel() {
    var ui by mutableStateOf(WhoisUi())
        private set
    private var job: Job? = null
    private var runs = 0

    fun setQuery(text: String) { ui = ui.copy(query = text, queryError = null) }

    fun lookup() {
        val q = HostRules.normalise(ui.query)
        if (!HostRules.isDomain(q) && !HostRules.isIpv4(q) && !HostRules.isIpv6(q)) {
            ui = ui.copy(queryError = "Type a domain like example.com, or an IP address")
            return
        }
        job?.cancel()
        ui = ui.copy(loading = true, queryError = null, outcome = null)
        val run = ++runs
        job = viewModelScope.launch {
            try {
                val outcome = Lookups.rdap(q, Dates.today())
                ui = ui.copy(outcome = outcome)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                ui = ui.copy(outcome = RdapOutcome(error = "The lookup failed unexpectedly."))
            } finally {
                if (run == runs) ui = ui.copy(loading = false)
            }
        }
    }
}

@Composable
fun WhoisScreen(onBack: () -> Unit) {
    val vm = adViewModel { WhoisViewModel() }
    val ui = vm.ui
    val context = LocalContext.current
    var showRaw by rememberSaveable { mutableStateOf(false) }

    NetScreen(title = "WHOIS / domain info", onBack = onBack) {
        HostField(value = ui.query, onChange = vm::setQuery, tag = "net_whois_host", label = "Domain or IP address", error = ui.queryError, onGo = vm::lookup, modifier = Modifier.enterStagger(0))
        LookupButton("Look up", ui.loading, "net_whois_start", vm::lookup)
        Note("Uses RDAP, the modern form of WHOIS. The question goes to rdap.org, which forwards it to the registry responsible for the name. Contact details of private owners are usually withheld by the registry.")

        if (ui.loading) {
            ShimmerBlock(height = 120.dp)
            ShimmerBlock()
        }
        val outcome = ui.outcome
        if (outcome != null) {
            outcome.error?.let { MessageCard(it, bad = true) }
            val info = outcome.info
            if (info != null) {
                AdCard(Modifier.enterStagger(0, key = "whois${info.title}").testTag("net_whois_result")) {
                    Text(info.title.ifBlank { outcome.asked }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (outcome.asked.isNotEmpty() && info.isDomain && !outcome.asked.equals(info.title, ignoreCase = true)) Note("Looked up as ${outcome.asked}")
                    Spacer(Modifier.height(8.dp))
                    if (info.isDomain) {
                        InfoRow("Registrar", info.registrar + if (info.registrarId.isNotEmpty()) " (IANA ${info.registrarId})" else "")
                        InfoRow("Registered", info.created)
                        InfoRow("Last changed", info.updated)
                        val expiry = Rdap.expiryText(info.daysToExpiry)
                        InfoRow("Expires", info.expires + if (expiry.isNotEmpty()) " ($expiry)" else "")
                        val days = info.daysToExpiry
                        if (days != null && days < 30) Note(if (days < 0) "This domain has expired." else "This domain expires within a month. Check that renewal is set up.", color = AdColors.Bad)
                        InfoRow("DNSSEC", info.dnssec)
                    } else {
                        InfoRow("Handle", info.handle)
                        InfoRow("Registered", info.created)
                        InfoRow("Last changed", info.updated)
                    }
                    info.extra.forEach { (label, value) -> InfoRow(label, value) }
                }
                if (info.nameServers.isNotEmpty()) {
                    AdCard {
                        Text("Name servers", style = MaterialTheme.typography.titleSmall)
                        info.nameServers.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(top = 4.dp)) }
                    }
                }
                if (info.status.isNotEmpty()) {
                    AdCard {
                        Text("Status", style = MaterialTheme.typography.titleSmall)
                        info.status.forEach { s ->
                            val hint = Rdap.statusHint(s)
                            Text(s + if (hint.isNotEmpty()) ": $hint" else "", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                }
            }
            if (outcome.source.isNotEmpty()) Note("Answered by ${outcome.source}")
            if (outcome.raw.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { showRaw = !showRaw }, modifier = Modifier.heightIn(min = 48.dp).testTag("net_whois_raw")) { Text(if (showRaw) "Hide raw JSON" else "Show raw JSON") }
                    TextButton(onClick = { context.copyText("RDAP", outcome.raw) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Copy JSON") }
                }
                if (showRaw) {
                    AdCard { Text(outcome.raw, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                }
            }
        }
    }
}

// ───────────────────────── IP checker ─────────────────────────

internal data class IpUi(
    val link: LinkDetails? = null,
    val interfaces: List<IfaceInfo> = emptyList(),
    val loaded: Boolean = false,
    val checking: Boolean = false,
    val publicIp: PublicIp? = null,
)

internal class IpViewModel(private val info: NetInfo) : ViewModel() {
    var ui by mutableStateOf(IpUi())
        private set
    private var job: Job? = null

    init { refreshLocal() }

    /** Local addresses only: nothing leaves the phone. */
    fun refreshLocal() {
        viewModelScope.launch {
            val link = safelyOrNull { info.activeLink() }
            val interfaces = safelyOrNull { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { info.interfaces() } } ?: emptyList()
            ui = ui.copy(link = link, interfaces = interfaces, loaded = true)
        }
    }

    fun checkPublic() {
        if (ui.checking) return
        ui = ui.copy(checking = true)
        job = viewModelScope.launch {
            try {
                val result = Lookups.publicIp()
                ui = ui.copy(publicIp = result)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                ui = ui.copy(publicIp = PublicIp(null, null, null, null, "The lookup failed unexpectedly."))
            } finally {
                ui = ui.copy(checking = false)
            }
        }
    }
}

@Composable
fun IpCheckerScreen(onBack: () -> Unit) {
    val vm = adViewModel { IpViewModel(NetInfo(it.appContext)) }
    val ui = vm.ui
    val snackbar = remember { SnackbarHostState() }
    var copied by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(copied) {
        val text = copied
        if (text != null) {
            snackbar.showSnackbar(text)
            copied = null
        }
    }
    val onCopied: (String) -> Unit = { copied = it }

    NetScreen(title = "IP checker", onBack = onBack, snackbar = snackbar) {
        SectionHeader("This connection", actionLabel = "Refresh", onAction = vm::refreshLocal)
        val link = ui.link
        if (!ui.loaded) {
            ShimmerBlock(height = 160.dp)
        } else if (link == null) {
            MessageCard("The phone is not connected to any network right now.", bad = true)
        } else {
            AdCard(Modifier.enterStagger(0).testTag("net_ip_local")) {
                InfoRow("Network", listOf(link.type, link.interfaceName).filter { it.isNotEmpty() }.joinToString(" · "))
                link.ipv4.forEach { InfoRow("IPv4", it, copy = true, onCopied = onCopied) }
                link.ipv6.forEach { InfoRow("IPv6", it, copy = true, onCopied = onCopied) }
                if (link.ipv4.isEmpty() && link.ipv6.isEmpty()) InfoRow("Address", "")
                link.gateways.forEach { InfoRow("Gateway", it, copy = true, onCopied = onCopied) }
                link.dns.forEach { InfoRow("DNS server", it, copy = true, onCopied = onCopied) }
                InfoRow("Private DNS", link.privateDns)
                if (link.domains.isNotBlank()) InfoRow("Search domain", link.domains)
                if (link.mtu > 0) InfoRow("MTU", "${link.mtu}")
                link.wifiLinkMbps?.let { InfoRow("Wi-Fi link speed", "$it Mbps") }
                if (link.downKbps > 0) InfoRow("Estimated capacity", "${link.downKbps / 1000} Mbps down · ${link.upKbps / 1000} Mbps up (Android's estimate)")
            }
        }
        if (ui.interfaces.isNotEmpty()) {
            SectionHeader("All interfaces")
            AdCard(Modifier.enterStagger(1)) {
                ui.interfaces.forEach { nic ->
                    Text(nic.name + if (nic.mtu > 0) " · MTU ${nic.mtu}" else "", style = MaterialTheme.typography.labelMedium, color = AdColors.BlueSoft, modifier = Modifier.padding(top = 6.dp))
                    nic.ipv4.forEach { InfoRow("IPv4", it, copy = true, onCopied = onCopied) }
                    nic.ipv6.forEach { InfoRow("IPv6", it, copy = true, onCopied = onCopied) }
                }
            }
        }

        SectionHeader("Public address")
        LookupButton(if (ui.publicIp == null) "Check public IP" else "Check again", ui.checking, "net_ip_start", vm::checkPublic)
        Note("Asks Cloudflare (1.1.1.1 and www.cloudflare.com) and ipinfo.io what address your connection appears from. They learn nothing but that address. Nothing is sent until you tap the button.")
        if (ui.checking) ShimmerBlock(height = 120.dp)
        ui.publicIp?.let { p ->
            p.error?.let { MessageCard(it, bad = true) }
            if (p.v4 != null || p.v6 != null) {
                AdCard(Modifier.enterStagger(0, key = "pub${p.v4}${p.v6}").testTag("net_ip_public")) {
                    InfoRow("Public IPv4", p.v4 ?: "none found", copy = p.v4 != null, onCopied = onCopied)
                    InfoRow("Public IPv6", p.v6 ?: "none (this connection is IPv4 only)", copy = p.v6 != null, onCopied = onCopied)
                    val d = p.details
                    if (d != null) {
                        InfoRow("ISP", d.isp)
                        InfoRow("AS number", d.asn)
                        InfoRow("Location", listOf(d.city, d.region, d.country).filter { it.isNotBlank() }.joinToString(", "))
                        if (d.hostname.isNotBlank()) InfoRow("Host name", d.hostname)
                        if (d.timezone.isNotBlank()) InfoRow("Time zone", d.timezone)
                    } else {
                        Note("ISP and location are not available right now (ipinfo.io did not answer).")
                    }
                    p.trace?.let { t ->
                        if (t.colo.isNotBlank()) InfoRow("Cloudflare site", t.colo + if (t.country.isNotBlank()) " · seen from ${t.country}" else "")
                        if (t.tls.isNotBlank() || t.http.isNotBlank()) InfoRow("Connection", listOf(t.http, t.tls).filter { it.isNotBlank() }.joinToString(" · "))
                        if (t.warp.isNotBlank() && t.warp != "off") InfoRow("Cloudflare WARP", t.warp)
                    }
                    Note("Location is where the ISP registered the address, often a city away from you.", Modifier.padding(top = 4.dp))
                }
            }
        }
    }
}
