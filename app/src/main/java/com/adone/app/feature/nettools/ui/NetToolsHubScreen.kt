package com.adone.app.feature.nettools.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.NetworkPing
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Troubleshoot
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AuroraBox
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.enterStagger
import com.adone.app.core.ui.pulse
import com.adone.app.feature.nettools.data.NetInfo

/**
 * The twelve tools. [key] is the last part of the route ("nettools/<key>") and of the test tags
 * ("net_card_<key>", "net_<key>_start"...). [contacts] is the tool's line in the privacy summary.
 */
internal enum class NetTool(val key: String, val title: String, val hint: String, val icon: ImageVector, val contacts: String) {
    SPEED("speed", "Speed test", "Download, upload, ping, jitter, loss", Icons.Filled.Speed, "speed.cloudflare.com (Cloudflare), or the one server you type"),
    PING("ping", "Ping", "Latency and loss to one host", Icons.Filled.NetworkPing, "only the host you type"),
    MULTI("multiping", "Multi-ping", "Up to 16 hosts side by side", Icons.Filled.Hub, "only the hosts you type"),
    TRACE("traceroute", "Traceroute", "The path to a host, hop by hop", Icons.Filled.Route, "the host you type and the routers on the way; hop names come from your own DNS"),
    DNS("dns", "DNS lookup", "A, MX, TXT and more, two resolvers", Icons.Filled.Dns, "cloudflare-dns.com and dns.google (they see the name you look up)"),
    WHOIS("whois", "WHOIS / domain info", "Registrar, dates, name servers", Icons.Filled.Language, "rdap.org and the registry it forwards to"),
    IP("ip", "IP checker", "Private and public addresses", Icons.Filled.Public, "1.1.1.1 and www.cloudflare.com (Cloudflare), and ipinfo.io; only when you tap Check"),
    SUBNET("subnet", "Subnet calculator", "CIDR, masks, ranges, splitting", Icons.Filled.Calculate, "nothing: works offline"),
    PORTS("ports", "Port checker", "Is a service on your server reachable?", Icons.Filled.Lan, "only the host you type"),
    WIFI("wifi", "Wi-Fi analyser", "Signal, channels, neighbours", Icons.Filled.Wifi, "nothing: reads the phone's Wi-Fi radio"),
    MONITOR("monitor", "Network monitor", "Live upload and download rate", Icons.Filled.SwapVert, "nothing: reads the phone's traffic counters"),
    LOSS("loss", "Packet loss test", "Is it the Wi-Fi or the ISP?", Icons.Filled.Troubleshoot, "your router, 1.1.1.1 (Cloudflare) and the host you type"),
}

@Composable
fun NetToolsHubScreen(onBack: () -> Unit, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    // Read once per visit: this is a label, not a monitor.
    val snapshot = remember { NetInfo(context).snapshot() }
    val beat by pulse(1600)

    NetScreen(title = "Network Diagnostics", onBack = onBack) {
        AuroraBox(Modifier.fillMaxWidth().enterStagger(0)) {
            Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        if (snapshot.type == "Wi-Fi") Icons.Filled.Wifi else Icons.Filled.Public, contentDescription = null,
                        tint = if (snapshot.online) AdColors.Blue.copy(alpha = 0.55f + 0.45f * beat) else AdColors.TextDim, modifier = Modifier.size(32.dp),
                    )
                }
                Spacer(Modifier.size(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(snapshot.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text(
                        when {
                            !snapshot.online -> "Not connected. The calculator and the Wi-Fi analyser still work."
                            snapshot.metered -> "Metered connection: tests that move data will ask before they start."
                            else -> "Tools for checking your own connections and servers."
                        },
                        style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                    )
                }
            }
        }

        NetTool.entries.chunked(2).forEachIndexed { rowIndex, pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEachIndexed { i, tool ->
                    AdCard(
                        Modifier.weight(1f).heightIn(min = 124.dp).enterStagger(1 + rowIndex * 2 + i).testTag("net_card_${tool.key}"),
                        onClick = { onOpen(tool.key) },
                    ) {
                        Icon(tool.icon, contentDescription = null, tint = AdColors.Blue, modifier = Modifier.size(28.dp))
                        Spacer(Modifier.height(10.dp))
                        Text(tool.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(tool.hint, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }

        SectionHeader("Privacy: who each tool contacts")
        AdCard(Modifier.testTag("net_privacy")) {
            Text(
                "AD ONE has no server of its own. A tool talks only to the services listed here, only while you run it, and sends no account, " +
                    "device name or identifier. Those services do see your public IP address, as any website does.",
                style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
            )
            Spacer(Modifier.height(8.dp))
            NetTool.entries.forEach { tool ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Text(tool.title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(0.38f))
                    Text(tool.contacts, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.weight(0.62f))
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Results stay on this phone: favourite hosts, hosts you confirmed as your own and the speed test history are kept in the app's private storage.",
                style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
            )
        }
    }
}
