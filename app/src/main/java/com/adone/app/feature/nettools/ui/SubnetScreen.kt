package com.adone.app.feature.nettools.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ProgressRings
import com.adone.app.core.ui.RingArc
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.enterStagger
import com.adone.app.feature.nettools.domain.Ip4
import com.adone.app.feature.nettools.domain.Ip6
import com.adone.app.feature.nettools.domain.Subnet4
import com.adone.app.feature.nettools.domain.Subnet6
import com.adone.app.feature.nettools.domain.SubnetCalc
import java.util.Locale

@Composable
private fun PlainField(value: String, onChange: (String) -> Unit, label: String, tag: String, placeholder: String, error: String? = null, numeric: Boolean = false) {
    val errorText: (@Composable () -> Unit)? = if (error == null) null else ({ Text(error, color = AdColors.Bad) })
    OutlinedTextField(
        value = value, onValueChange = { text -> if (text.length <= 80) onChange(text.filter { it.code in 32..126 }) },
        label = { Text(label) }, placeholder = { Text(placeholder) }, singleLine = true, isError = error != null, supportingText = errorText,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Uri, capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false,
        ),
        modifier = Modifier.fillMaxWidth().testTag(tag),
    )
}

/** Pure arithmetic: nothing on this screen touches the network. */
@Composable
fun SubnetScreen(onBack: () -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
    var parts by rememberSaveable { mutableStateOf("") }
    var probe by rememberSaveable { mutableStateOf("") }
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

    val text = input.trim()
    val v6 = SubnetCalc.looksLikeV6(text)
    val net4 = remember(text) { if (v6) null else SubnetCalc.parse4(text) }
    val net6 = remember(text) { if (v6) SubnetCalc.parse6(text) else null }
    val inputError = when {
        text.isEmpty() || net4 != null || net6 != null -> null
        v6 -> "Type an IPv6 address with a prefix, like 2001:db8:abcd::1/48"
        else -> "Type an address with a prefix or a mask, like 192.168.1.10/24 or 10.0.0.5 255.255.252.0"
    }

    NetScreen(title = "Subnet calculator", onBack = onBack, snackbar = snackbar) {
        Column(Modifier.enterStagger(0)) {
            PlainField(input, { input = it }, "Address and prefix", "net_subnet_host", "192.168.1.10/24", error = inputError)
        }
        if (text.isEmpty()) {
            Note("Works offline. IPv4: address with a prefix (/24) or a netmask (255.255.255.0). IPv6: address with a prefix (/64). Tap a result to copy it.")
        }

        if (net4 != null) {
            Ipv4Result(net4, onPrefix = { p -> input = Ip4.format(net4.address) + "/" + p }, onCopied = onCopied)

            SectionHeader("Is an address inside this network?")
            PlainField(probe, { probe = it }, "Address to check", "net_subnet_check", "192.168.1.77")
            val probeText = probe.trim()
            if (probeText.isNotEmpty()) {
                val ip = Ip4.parse(probeText)
                when {
                    ip == null -> Note("That is not an IPv4 address.", color = AdColors.Bad)
                    net4.contains(ip) -> MessageCard("Yes. $probeText is inside ${net4.cidr}" + if (ip == net4.network && net4.prefix < 31) " (it is the network address itself)." else if (ip == net4.broadcast && net4.prefix < 31) " (it is the broadcast address)." else ".")
                    else -> MessageCard("No. $probeText is outside ${net4.cidr} (${Ip4.format(net4.network)} to ${Ip4.format(net4.broadcast)}).", bad = true)
                }
            }

            SectionHeader("Split into smaller subnets")
            PlainField(parts, { v -> parts = v.filter { it in '0'..'9' }.take(5) }, "How many subnets", "net_subnet_split", "4", numeric = true)
            val wanted = parts.toIntOrNull()
            if (wanted != null) {
                val split = if (wanted >= 2) net4.split(wanted, limit = 64) else null
                if (split == null) {
                    Note(if (wanted < 2) "Type 2 or more." else "${net4.cidr} is too small to be split into $wanted subnets.", color = AdColors.Bad)
                } else {
                    AdCard(Modifier.testTag("net_subnet_split_result")) {
                        Text("${split.count} subnets of /${split.prefix}, ${"%,d".format(Locale.US, split.subnets.first().hostCount)} usable hosts each", style = MaterialTheme.typography.titleSmall)
                        if (split.count != wanted) Note("Subnets come in powers of two: $wanted needs ${split.count}.")
                        Spacer(Modifier.height(6.dp))
                        split.subnets.forEach { s ->
                            Text(
                                "${s.cidr.padEnd(19)} ${Ip4.format(s.firstHost)} – ${Ip4.format(s.lastHost)}",
                                style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(vertical = 2.dp),
                            )
                        }
                        if (split.count > split.subnets.size) Note("… and ${split.count - split.subnets.size} more.")
                    }
                }
            }
        }

        if (net6 != null) {
            Ipv6Result(net6, onCopied)
            SectionHeader("Is an address inside this prefix?")
            PlainField(probe, { probe = it }, "Address to check", "net_subnet_check", "2001:db8:abcd::42")
            val probeText = probe.trim()
            if (probeText.isNotEmpty()) {
                val ip = Ip6.parse(probeText)
                when {
                    ip == null -> Note("That is not an IPv6 address.", color = AdColors.Bad)
                    net6.contains(ip) -> MessageCard("Yes. ${Ip6.format(ip)} is inside ${net6.cidr}.")
                    else -> MessageCard("No. ${Ip6.format(ip)} is outside ${net6.cidr}.", bad = true)
                }
            }
        }
    }
}

@Composable
private fun Ipv4Result(net: Subnet4, onPrefix: (Int) -> Unit, onCopied: (String) -> Unit) {
    AdCard(Modifier.enterStagger(1).testTag("net_subnet_result")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // The ring shows how much of the 32 bits is network; the rest is room for hosts.
            ProgressRings(listOf(RingArc(net.prefix / 32f, AdColors.Blue)), diameter = 84.dp) {
                Text("/${net.prefix}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(net.cidr, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("%,d usable hosts".format(Locale.US, net.hostCount), style = MaterialTheme.typography.bodyMedium)
                Text(Ip4.scope(net.address), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            }
        }
        Slider(
            value = net.prefix.toFloat(), onValueChange = { onPrefix(Math.round(it).coerceIn(0, 32)) }, valueRange = 0f..32f, steps = 31,
            modifier = Modifier.testTag("net_subnet_prefix").semantics { contentDescription = "Prefix length" },
        )
        InfoRow("Network", Ip4.format(net.network), copy = true, onCopied = onCopied)
        InfoRow("Netmask", Ip4.format(net.mask), copy = true, onCopied = onCopied)
        InfoRow("Wildcard", Ip4.format(net.wildcard), copy = true, onCopied = onCopied)
        InfoRow("Broadcast", if (net.prefix >= 31) "none (/${net.prefix})" else Ip4.format(net.broadcast), copy = net.prefix < 31, onCopied = onCopied)
        InfoRow("First host", Ip4.format(net.firstHost), copy = true, onCopied = onCopied)
        InfoRow("Last host", Ip4.format(net.lastHost), copy = true, onCopied = onCopied)
        InfoRow("Addresses", "%,d in total".format(Locale.US, net.total))
    }
    AdCard(Modifier.enterStagger(2)) {
        Text("Binary view", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(6.dp))
        listOf("Address" to net.address, "Netmask" to net.mask, "Network" to net.network, "Broadcast" to net.broadcast).forEach { (label, value) ->
            Text(label, style = MaterialTheme.typography.labelSmall, color = AdColors.TextDim)
            Text(Ip4.binary(value), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(bottom = 4.dp))
        }
        Note("The first ${net.prefix} bits name the network, the remaining ${32 - net.prefix} the host.")
    }
}

@Composable
private fun Ipv6Result(net: Subnet6, onCopied: (String) -> Unit) {
    AdCard(Modifier.enterStagger(1).testTag("net_subnet_result")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProgressRings(listOf(RingArc(net.prefix / 128f, AdColors.Blue)), diameter = 84.dp) {
                Text("/${net.prefix}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(net.cidr, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(Ip6.scope(net.address), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            }
        }
        Spacer(Modifier.height(8.dp))
        InfoRow("Address", Ip6.format(net.address), copy = true, onCopied = onCopied)
        InfoRow("Written in full", Ip6.expanded(net.address), copy = true, onCopied = onCopied)
        InfoRow("Network", Ip6.format(net.network), copy = true, onCopied = onCopied)
        InfoRow("First address", Ip6.format(net.network), copy = true, onCopied = onCopied)
        InfoRow("Last address", Ip6.format(net.last), copy = true, onCopied = onCopied)
        InfoRow("Addresses", net.countText())
        val lans = net.lansText()
        if (lans.isNotEmpty()) InfoRow("/64 networks", lans)
        if (net.prefix > 64) Note("Prefixes longer than /64 break automatic address configuration (SLAAC) on ordinary LANs.")
    }
}
