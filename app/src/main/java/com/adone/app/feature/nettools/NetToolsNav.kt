package com.adone.app.feature.nettools

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.adone.app.feature.nettools.ui.DnsLookupScreen
import com.adone.app.feature.nettools.ui.IpCheckerScreen
import com.adone.app.feature.nettools.ui.MultiPingScreen
import com.adone.app.feature.nettools.ui.NetToolsHubScreen
import com.adone.app.feature.nettools.ui.NetworkMonitorScreen
import com.adone.app.feature.nettools.ui.PacketLossScreen
import com.adone.app.feature.nettools.ui.PingScreen
import com.adone.app.feature.nettools.ui.PortCheckerScreen
import com.adone.app.feature.nettools.ui.SpeedTestScreen
import com.adone.app.feature.nettools.ui.SubnetScreen
import com.adone.app.feature.nettools.ui.TracerouteScreen
import com.adone.app.feature.nettools.ui.WhoisScreen
import com.adone.app.feature.nettools.ui.WifiAnalyserScreen

/** Routes of the Network Diagnostics hub. The hub is "nettools"; each tool is "nettools/<key>". */
object NetToolsRoutes {
    const val HUB = "nettools"
    const val SPEED = "nettools/speed"
    const val PING = "nettools/ping"
    const val MULTI_PING = "nettools/multiping"
    const val TRACEROUTE = "nettools/traceroute"
    const val DNS = "nettools/dns"
    const val WHOIS = "nettools/whois"
    const val IP = "nettools/ip"
    const val SUBNET = "nettools/subnet"
    const val PORTS = "nettools/ports"
    const val WIFI = "nettools/wifi"
    const val MONITOR = "nettools/monitor"
    const val LOSS = "nettools/loss"
}

/**
 * Entry point of Network Diagnostics. Registers every route that starts with "nettools".
 * Each tool is its own destination, so its view model (and with it any running test) ends when the user
 * goes back to the hub.
 */
fun NavGraphBuilder.netToolsGraph(nav: NavHostController) {
    val back: () -> Unit = { nav.popBackStack() }
    composable(NetToolsRoutes.HUB) {
        NetToolsHubScreen(onBack = back, onOpen = { key -> nav.navigate("${NetToolsRoutes.HUB}/$key") { launchSingleTop = true } })
    }
    composable(NetToolsRoutes.SPEED) { SpeedTestScreen(onBack = back) }
    composable(NetToolsRoutes.PING) { PingScreen(onBack = back) }
    composable(NetToolsRoutes.MULTI_PING) { MultiPingScreen(onBack = back) }
    composable(NetToolsRoutes.TRACEROUTE) { TracerouteScreen(onBack = back) }
    composable(NetToolsRoutes.DNS) { DnsLookupScreen(onBack = back) }
    composable(NetToolsRoutes.WHOIS) { WhoisScreen(onBack = back) }
    composable(NetToolsRoutes.IP) { IpCheckerScreen(onBack = back) }
    composable(NetToolsRoutes.SUBNET) { SubnetScreen(onBack = back) }
    composable(NetToolsRoutes.PORTS) { PortCheckerScreen(onBack = back) }
    composable(NetToolsRoutes.WIFI) { WifiAnalyserScreen(onBack = back) }
    composable(NetToolsRoutes.MONITOR) { NetworkMonitorScreen(onBack = back) }
    composable(NetToolsRoutes.LOSS) { PacketLossScreen(onBack = back) }
}
