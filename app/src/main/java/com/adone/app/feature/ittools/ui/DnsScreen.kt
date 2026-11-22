package com.adone.app.feature.ittools.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ShimmerBlock
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.animatedFraction
import com.adone.app.core.ui.enterStagger
import com.adone.app.feature.ittools.data.ItNet
import com.adone.app.feature.ittools.data.NetReply
import com.adone.app.feature.ittools.domain.DnsDomain
import com.adone.app.feature.ittools.domain.DnsType
import com.adone.app.feature.ittools.domain.DohResolver
import com.adone.app.feature.ittools.domain.IpTools
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch

internal sealed class DnsState {
    object Busy : DnsState()
    /** [values] are comparable across resolvers; [lines] are what is shown (value plus TTL or a note). */
    class Answer(val values: List<String>, val lines: List<String>, val status: String, val millis: Long) : DnsState()
    class Failed(val message: String, val millis: Long) : DnsState()
    /** This resolver cannot answer this record type at all; it is left out of the comparison. */
    class NotApplicable(val message: String) : DnsState()
}

internal class DnsViewModel : ViewModel() {
    companion object { const val PHONE = "This phone's resolver" }

    var asked by mutableStateOf<String?>(null)
        private set
    var results by mutableStateOf<Map<String, DnsState>>(emptyMap())
        private set
    var verdict by mutableStateOf<DnsDomain.Verdict?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    private var job: Job? = null

    private fun put(label: String, state: DnsState) { results = results + (label to state) }

    private suspend fun doh(resolver: DohResolver, name: String, type: DnsType): DnsState =
        when (val r = ItNet.get(DnsDomain.queryUrl(resolver, name, type), "application/dns-json")) {
            is NetReply.Failed -> DnsState.Failed(r.message, r.millis)
            is NetReply.Http -> {
                val answer = if (r.code in 200..299) DnsDomain.parse(r.body) else null
                if (answer == null) DnsState.Failed("The service answered with code ${r.code} and no readable result", r.millis)
                else {
                    val wanted = answer.answers.filter { it.type == type.code }
                    val chain = answer.answers.filter { it.type != type.code }.map { "${DnsType.ofCode(it.type)}  ${DnsDomain.canonical(it.data, it.type)}   (followed)" }
                    val lines = wanted.map { DnsDomain.canonical(it.data, it.type) + "   TTL ${it.ttl} s" }.sorted()
                    val soa = if (wanted.isEmpty()) answer.authority.filter { it.type == DnsType.SOA.code }.map { "Zone: ${it.name.trimEnd('.')}" } else emptyList()
                    DnsState.Answer(DnsDomain.values(answer, type), chain + lines + soa, DnsDomain.statusName(answer.status) + if (answer.authenticated) " · DNSSEC validated" else "", r.millis)
                }
            }
        }

    private suspend fun phone(name: String, input: String, type: DnsType): DnsState = when (type) {
        DnsType.A, DnsType.AAAA -> {
            val (list, ms) = ItNet.resolveSystem(name)
            if (list == null) DnsState.Failed("The phone's resolver gave no answer", ms)
            else {
                val values = list.filter { (type == DnsType.AAAA) == it.contains(':') }.map { if (it.contains(':')) IpTools.parseV6(it)?.let(IpTools::compressV6) ?: it else it }.distinct().sorted()
                DnsState.Answer(values, values, if (list.isEmpty()) "No such name" else "Answered", ms)
            }
        }
        DnsType.PTR -> {
            val ip = input.trim()
            if (IpTools.parseDotted(ip) == null && IpTools.parseV6(ip) == null) DnsState.NotApplicable("Reverse lookups on the phone need an IP address as input.")
            else {
                val (list, ms) = ItNet.reverseSystem(ip)
                if (list == null) DnsState.Failed("The phone's resolver gave no answer", ms) else DnsState.Answer(list.map { it.lowercase().trimEnd('.') }, list, if (list.isEmpty()) "No name" else "Answered", ms)
            }
        }
        else -> DnsState.NotApplicable("Android only lets apps ask the phone's resolver for addresses, so ${type.name} records are compared between Cloudflare and Google only.")
    }

    /** Runs only from the Look up button. Returns an error for the input field, or null once the lookups have started. */
    fun run(input: String, type: DnsType): String? {
        val name = DnsDomain.queryName(input, type) ?: return if (type == DnsType.PTR) "Enter an IP address (or an in-addr.arpa name)" else "Enter a host name such as example.com"
        job?.cancel()
        asked = "$name  ${type.name}"
        verdict = null
        busy = true
        results = (DohResolver.entries.map { it.label } + PHONE).associateWith { DnsState.Busy }
        job = viewModelScope.launch {
            try {
                // All three at once: the timings then compare the resolvers, not the order they were asked in.
                val jobs = DohResolver.entries.map { r -> async { doh(r, name, type).also { put(r.label, it) } } } + async { phone(name, input, type).also { put(PHONE, it) } }
                jobs.awaitAll()
                verdict = DnsDomain.compare(results.filterValues { it !is DnsState.NotApplicable }.mapValues { (it.value as? DnsState.Answer)?.values })
            } finally {
                busy = false
            }
        }
        return null
    }

    fun clear() { job?.cancel(); asked = null; results = emptyMap(); verdict = null; busy = false }

    fun report(): String = buildString {
        append(asked ?: return "").append('\n')
        for ((label, s) in results) {
            append('\n').append(label)
            when (s) {
                is DnsState.Answer -> { append("  (").append(s.millis).append(" ms, ").append(s.status).append(")\n"); if (s.lines.isEmpty()) append("  no records\n") else s.lines.forEach { append("  ").append(it).append('\n') } }
                is DnsState.Failed -> append("  failed: ").append(s.message).append('\n')
                is DnsState.NotApplicable -> append("  not available: ").append(s.message).append('\n')
                DnsState.Busy -> append("  …\n")
            }
        }
    }
}

@Composable
fun DnsScreen(onBack: () -> Unit) {
    val vm = adViewModel { DnsViewModel() }
    val snackbar = remember { SnackbarHostState() }
    val notify = rememberNotify(snackbar)
    var input by rememberSaveable { mutableStateOf("") }
    var typeName by rememberSaveable { mutableStateOf(DnsType.A.name) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val type = DnsType.entries.firstOrNull { it.name == typeName } ?: DnsType.A

    ItScreen("DNS diagnostics", onBack, snackbar) {
        ItInput(input, { input = it.trim(); error = null }, if (type == DnsType.PTR) "IP address" else "Host name", tag = "it_dns_input", maxLength = 260, error = error, placeholder = if (type == DnsType.PTR) "8.8.8.8" else "example.com")
        ChipRow(DnsType.entries.map { it.name }, typeName, { typeName = it; error = null })
        ItNote(type.hint)
        Row(verticalAlignment = Alignment.CenterVertically) {
            ItRun("Look up", "dns", Icons.Filled.Search, { error = vm.run(input, type) }, busy = vm.busy)
            Spacer(Modifier.width(10.dp))
            OnlineBadge()
        }
        ItNote("Pressing Look up sends this name to Cloudflare (cloudflare-dns.com) and Google (dns.google) over HTTPS and asks the phone's own resolver. Different answers point to split-horizon DNS, a filter, or a change that has not reached every resolver yet.")

        val asked = vm.asked
        if (asked != null) {
            Text(asked, fontFamily = Mono, fontSize = 15.sp, color = AdColors.BlueSoft, modifier = Modifier.testTag("it_dns_asked"))
            when (val v = vm.verdict) {
                null -> Unit
                DnsDomain.Verdict.Same -> ItStatus("Every resolver that answered gave the same records.", Tone.GOOD, tag = "it_dns_verdict")
                DnsDomain.Verdict.NotEnough -> ItStatus("Fewer than two resolvers answered, so there is nothing to compare.", Tone.WARN, tag = "it_dns_verdict")
                is DnsDomain.Verdict.Different -> ItStatus("The resolvers disagree.\n" + v.detail.joinToString("\n"), Tone.WARN, tag = "it_dns_verdict")
            }
            val slowest = vm.results.values.maxOfOrNull { (it as? DnsState.Answer)?.millis ?: (it as? DnsState.Failed)?.millis ?: 0L }?.coerceAtLeast(1L) ?: 1L
            vm.results.entries.forEachIndexed { index, (label, state) ->
                AdCard(Modifier.enterStagger(index, key = asked).testTag("it_dns_result_$index")) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        val ms = (state as? DnsState.Answer)?.millis ?: (state as? DnsState.Failed)?.millis
                        if (ms != null) Text("$ms ms", fontFamily = Mono, fontSize = 13.sp, color = AdColors.TextDim)
                    }
                    when (state) {
                        DnsState.Busy -> { Spacer(Modifier.height(8.dp)); ShimmerBlock(height = 44.dp) }
                        is DnsState.Failed -> { TimingBar(state.millis, slowest, bad = true); Text(state.message, color = AdColors.Bad, style = MaterialTheme.typography.bodyMedium) }
                        is DnsState.NotApplicable -> Text(state.message, color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
                        is DnsState.Answer -> {
                            TimingBar(state.millis, slowest, bad = false)
                            Text(state.status, style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
                            if (state.lines.isEmpty()) Text("No records of this type", color = AdColors.Warn, style = MaterialTheme.typography.bodyMedium)
                            else Text(state.lines.joinToString("\n").take(4000), fontFamily = Mono, fontSize = 13.sp, color = AdColors.Text)
                        }
                    }
                }
            }
            ItActions("dns", { vm.report() }, notify, onPaste = { input = it.trim().take(260) }, onClear = { vm.clear(); input = ""; error = null })
        } else {
            ItActions("dns", { "" }, notify, onPaste = { input = it.trim().take(260); error = null }, onClear = { input = ""; error = null })
        }
    }
}

/** How long this resolver took, relative to the slowest of the three. */
@Composable
private fun TimingBar(millis: Long, slowest: Long, bad: Boolean) {
    val fraction by animatedFraction(millis.toFloat() / slowest.toFloat())
    val track = AdColors.Surface2
    val color = if (bad) AdColors.Bad else AdColors.Blue
    Canvas(Modifier.fillMaxWidth().height(14.dp)) {
        val h = 6.dp.toPx()
        val top = (size.height - h) / 2f
        drawRoundRect(track, topLeft = androidx.compose.ui.geometry.Offset(0f, top), size = Size(size.width, h), cornerRadius = CornerRadius(h / 2f))
        drawRoundRect(color, topLeft = androidx.compose.ui.geometry.Offset(0f, top), size = Size((size.width * fraction).coerceAtLeast(h), h), cornerRadius = CornerRadius(h / 2f))
    }
}
