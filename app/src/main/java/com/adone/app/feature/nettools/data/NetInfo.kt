package com.adone.app.feature.nettools.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Process
import androidx.core.content.ContextCompat
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.nettools.domain.WifiMath
import com.adone.app.feature.nettools.domain.WifiNet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.NetworkInterface
import kotlin.coroutines.resume

/** The connection in a few words, for labels and for the data-use warning. */
data class NetSnapshot(val online: Boolean, val type: String, val ssid: String?, val metered: Boolean) {
    val label: String get() = if (!online) "Offline" else if (ssid != null) "$type · $ssid" else type
}

data class LinkDetails(
    val interfaceName: String, val type: String, val ipv4: List<String>, val ipv6: List<String>, val gateways: List<String>,
    val dns: List<String>, val privateDns: String, val domains: String, val mtu: Int, val downKbps: Int, val upKbps: Int, val wifiLinkMbps: Int?,
)

data class IfaceInfo(val name: String, val ipv4: List<String>, val ipv6: List<String>, val mtu: Int)

data class WifiNow(
    val ssid: String?, val bssid: String?, val rssi: Int, val linkMbps: Int, val txMbps: Int, val rxMbps: Int,
    val frequency: Int, val standard: String, val security: String,
)

data class TrafficSample(val deviceRx: Long, val deviceTx: Long, val appRx: Long, val appTx: Long)

/**
 * Read-only view of the phone's network state. Every call is wrapped: these system services throw
 * SecurityException when a permission is missing and RuntimeException when a system service has died, and
 * either way the screen should show "not available", not stop.
 */
class NetInfo(context: Context) {
    private val context = context.applicationContext
    private val cm: ConnectivityManager? get() = context.getSystemService(ConnectivityManager::class.java)
    private val wifi: WifiManager? get() = context.getSystemService(WifiManager::class.java)

    fun snapshot(): NetSnapshot = safelyOrNull {
        val manager = cm ?: return@safelyOrNull null
        val caps = manager.activeNetwork?.let { manager.getNetworkCapabilities(it) } ?: return@safelyOrNull NetSnapshot(false, "Offline", null, false)
        val type = typeOf(caps)
        NetSnapshot(true, type, if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) wifiNow()?.ssid else null, manager.isActiveNetworkMetered)
    } ?: NetSnapshot(false, "Unknown", null, true)   // when the state cannot be read, assume the costly case

    private fun typeOf(caps: NetworkCapabilities): String = when {
        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> "Bluetooth"
        else -> "Other"
    }

    fun activeLink(): LinkDetails? = safelyOrNull {
        val manager = cm ?: return@safelyOrNull null
        val network = manager.activeNetwork ?: return@safelyOrNull null
        val link = manager.getLinkProperties(network) ?: return@safelyOrNull null
        val caps = manager.getNetworkCapabilities(network)
        val addresses = link.linkAddresses
        LinkDetails(
            interfaceName = link.interfaceName ?: "",
            type = caps?.let { typeOf(it) } ?: "",
            ipv4 = addresses.filter { it.address is Inet4Address }.map { "${it.address.hostAddress}/${it.prefixLength}" },
            ipv6 = addresses.filter { it.address is Inet6Address }.map { "${clean(it.address.hostAddress)}/${it.prefixLength}" },
            gateways = link.routes.filter { it.isDefaultRoute && it.hasGateway() }.mapNotNull { r -> r.gateway?.hostAddress?.let { clean(it) } }
                .filter { it.isNotEmpty() && it != "0.0.0.0" && it != "::" }.distinct(),
            dns = link.dnsServers.mapNotNull { d -> d.hostAddress?.let { clean(it) } },
            privateDns = if (link.isPrivateDnsActive) (link.privateDnsServerName ?: "Automatic") else "Off",
            domains = link.domains ?: "",
            mtu = link.mtu,
            downKbps = caps?.linkDownstreamBandwidthKbps ?: 0,
            upKbps = caps?.linkUpstreamBandwidthKbps ?: 0,
            wifiLinkMbps = if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) wifiNow()?.linkMbps?.takeIf { it > 0 } else null,
        )
    }

    /** The IPv4 default gateway of the active network (the home router), when there is one. */
    fun gateway(): String? = activeLink()?.gateways?.let { g -> g.firstOrNull { !it.contains(':') } ?: g.firstOrNull() }

    /** Every interface that is up and has an address, loopback left out. */
    fun interfaces(): List<IfaceInfo> = safelyOrNull {
        val all = NetworkInterface.getNetworkInterfaces() ?: return@safelyOrNull emptyList<IfaceInfo>()
        all.toList().mapNotNull { nic ->
            safelyOrNull {
                if (!nic.isUp || nic.isLoopback) return@safelyOrNull null
                val addresses = nic.interfaceAddresses
                val v4 = addresses.filter { it.address is Inet4Address }.map { "${it.address.hostAddress}/${it.networkPrefixLength}" }
                val v6 = addresses.filter { it.address is Inet6Address }.map { "${clean(it.address.hostAddress)}/${it.networkPrefixLength}" }
                if (v4.isEmpty() && v6.isEmpty()) null else IfaceInfo(nic.name ?: "", v4, v6, nic.mtu)
            }
        }.sortedBy { it.name }
    } ?: emptyList()

    /** "fe80::1%wlan0" is shown as "fe80::1": the zone is this phone's interface name, not part of the address. */
    private fun clean(address: String?): String = (address ?: "").substringBefore('%')

    // ── Wi-Fi ──

    fun hasFineLocation(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun locationOn(): Boolean = safelyOrNull { context.getSystemService(LocationManager::class.java)?.isLocationEnabled } ?: false

    fun wifiEnabled(): Boolean = safelyOrNull { wifi?.isWifiEnabled } ?: false

    /**
     * The current Wi-Fi connection, or null when not on Wi-Fi. Android only reveals the network's name and the
     * access point's address to apps holding the location permission (with location switched on); without it
     * those two are null and everything else still works.
     */
    @Suppress("DEPRECATION")
    fun wifiNow(): WifiNow? = safelyOrNull {
        val info = wifi?.connectionInfo ?: return@safelyOrNull null
        if (info.networkId == -1 && info.rssi <= -127) return@safelyOrNull null
        val ssid = info.ssid?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" }?.removeSurrounding("\"")?.take(64)
        val bssid = info.bssid?.takeIf { it.isNotEmpty() && it != "02:00:00:00:00:00" }
        WifiNow(
            ssid = ssid, bssid = bssid, rssi = info.rssi, linkMbps = info.linkSpeed, txMbps = info.txLinkSpeedMbps, rxMbps = info.rxLinkSpeedMbps,
            frequency = info.frequency, standard = standardName(info.wifiStandard), security = securityName(info.currentSecurityType),
        )
    }

    /** Values of ScanResult.WIFI_STANDARD_*. */
    private fun standardName(code: Int): String = when (code) {
        1 -> "Wi-Fi 1-3 (802.11a/b/g)"; 4 -> "Wi-Fi 4 (802.11n)"; 5 -> "Wi-Fi 5 (802.11ac)"; 6 -> "Wi-Fi 6 (802.11ax)"
        7 -> "WiGig (802.11ad)"; 8 -> "Wi-Fi 7 (802.11be)"
        else -> ""
    }

    /** Values of WifiInfo.SECURITY_TYPE_*. */
    private fun securityName(code: Int): String = when (code) {
        0 -> "Open"; 1 -> "WEP (broken)"; 2 -> "WPA/WPA2 Personal"; 3 -> "WPA/WPA2 Enterprise"; 4 -> "WPA3 Personal"
        5 -> "WPA3 Enterprise (192-bit)"; 6 -> "Open, encrypted (OWE)"; 9 -> "WPA3 Enterprise"; 11, 12 -> "Passpoint"
        else -> ""
    }

    /** The networks of the last scan the system holds (possibly minutes old). Empty without the location permission. */
    @SuppressLint("MissingPermission")
    fun scanResults(): List<WifiNet> = safelyOrNull {
        val connected = wifiNow()?.bssid
        (wifi?.scanResults ?: emptyList()).take(300).mapNotNull { r -> safelyOrNull { toNet(r, connected) } }
    } ?: emptyList()

    @Suppress("DEPRECATION")
    private fun toNet(r: ScanResult, connectedBssid: String?): WifiNet {
        val width = when (r.channelWidth) { 1 -> 40; 2, 4 -> 80; 3 -> 160; 5 -> 320; else -> 20 }
        // Names come from whoever set up the access point: control characters are dropped and the length capped.
        val name = (r.SSID ?: "").filter { it.code >= 32 }.take(64)
        return WifiNet(
            ssid = name, bssid = r.BSSID ?: "", rssi = r.level, frequency = r.frequency, widthMhz = width, centerFrequency = r.centerFreq0,
            security = WifiMath.security(r.capabilities ?: ""), standard = standardName(r.wifiStandard),
            connected = connectedBssid != null && connectedBssid.equals(r.BSSID, ignoreCase = true),
        )
    }

    /**
     * Asks the system for a fresh scan and waits for it. True when new results arrived; false when the system
     * refused (scan throttling, Wi-Fi off, missing permission) or did not answer in time: the caller then
     * shows the older results it already has.
     */
    @Suppress("DEPRECATION")
    suspend fun scan(timeoutMs: Long = 12_000): Boolean = withContext(Dispatchers.Main) {
        val manager = wifi ?: return@withContext false
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<Boolean> { cont ->
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(c: Context?, intent: Intent?) {
                        runCatching { context.unregisterReceiver(this) }
                        if (cont.isActive) cont.resume(intent?.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false) ?: false)
                    }
                }
                val registered = runCatching {
                    // A broadcast from the system itself: not exported, so no other app can fake "results are ready".
                    ContextCompat.registerReceiver(context, receiver, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
                }.isSuccess
                cont.invokeOnCancellation { runCatching { context.unregisterReceiver(receiver) } }
                val started = registered && runCatching { manager.startScan() }.getOrDefault(false)
                if (!started) {
                    runCatching { context.unregisterReceiver(receiver) }
                    if (cont.isActive) cont.resume(false)
                }
            }
        } ?: false
    }

    // ── Traffic counters ──

    /** Bytes since boot for the whole device and for AD ONE; null when this phone does not keep the counters. */
    fun traffic(): TrafficSample? = safelyOrNull {
        val rx = TrafficStats.getTotalRxBytes()
        val tx = TrafficStats.getTotalTxBytes()
        if (rx == TrafficStats.UNSUPPORTED.toLong() || tx == TrafficStats.UNSUPPORTED.toLong()) return@safelyOrNull null
        val uid = Process.myUid()
        TrafficSample(rx, tx, TrafficStats.getUidRxBytes(uid).coerceAtLeast(0L), TrafficStats.getUidTxBytes(uid).coerceAtLeast(0L))
    }
}
