package com.adone.app.feature.nettools.domain

enum class WifiBand(val label: String) { GHZ_2_4("2.4 GHz"), GHZ_5("5 GHz"), GHZ_6("6 GHz"), OTHER("Other") }

/** One access point as seen in a scan. Frequencies in MHz, [rssi] in dBm. */
data class WifiNet(
    val ssid: String, val bssid: String, val rssi: Int, val frequency: Int,
    val widthMhz: Int = 20, val centerFrequency: Int = 0,
    val security: String = "", val standard: String = "", val connected: Boolean = false,
)

data class ChannelAdvice(val band: WifiBand, val channel: Int, val overlapping: Int, val current: Int?, val text: String)

object WifiMath {
    val CANDIDATES_2_4 = listOf(1, 6, 11)
    /** The 5 GHz channels every router may use without radar detection (DFS). */
    val CANDIDATES_5 = listOf(36, 40, 44, 48, 149, 153, 157, 161)

    fun band(frequency: Int): WifiBand = when (frequency) {
        in 2400..2500 -> WifiBand.GHZ_2_4
        in 4900..5899 -> WifiBand.GHZ_5
        in 5925..7125 -> WifiBand.GHZ_6
        else -> WifiBand.OTHER
    }

    fun channel(frequency: Int): Int? = when {
        frequency == 2484 -> 14
        frequency in 2412..2472 && (frequency - 2407) % 5 == 0 -> (frequency - 2407) / 5
        frequency in 5160..5885 && frequency % 5 == 0 -> (frequency - 5000) / 5
        frequency == 5935 -> 2
        frequency in 5955..7115 && (frequency - 5950) % 5 == 0 -> (frequency - 5950) / 5
        else -> null
    }

    fun frequency(band: WifiBand, channel: Int): Int? = when (band) {
        WifiBand.GHZ_2_4 -> if (channel == 14) 2484 else if (channel in 1..13) 2407 + channel * 5 else null
        WifiBand.GHZ_5 -> if (channel in 32..177) 5000 + channel * 5 else null
        WifiBand.GHZ_6 -> if (channel in 1..233) 5950 + channel * 5 else null
        WifiBand.OTHER -> null
    }

    /** -35 dBm or better is full strength, -95 dBm is the edge of reception. */
    fun signalFraction(rssi: Int): Float = ((rssi + 95) / 60f).coerceIn(0f, 1f)

    fun quality(rssi: Int): String = when {
        rssi >= -50 -> "Excellent"
        rssi >= -60 -> "Good"
        rssi >= -70 -> "Fair"
        rssi >= -80 -> "Weak"
        else -> "Very weak"
    }

    /** Security from the capability string of a scan result, strongest first. */
    fun security(capabilities: String): String {
        val c = capabilities.uppercase()
        return when {
            "SAE" in c && "PSK" in c -> "WPA2/WPA3"
            "SAE" in c -> "WPA3"
            "EAP_SUITE_B_192" in c || "EAP-SUITE-B-192" in c -> "WPA3 Enterprise"
            "EAP" in c -> "Enterprise (802.1X)"
            "OWE" in c -> "Open, encrypted (OWE)"
            "RSN" in c || "WPA2" in c -> "WPA2"
            "WPA" in c -> "WPA (outdated)"
            "WEP" in c -> "WEP (broken)"
            else -> "Open"
        }
    }

    /** The slice of spectrum a network occupies, in MHz. 2.4 GHz transmissions are 22 MHz wide, not 20. */
    fun span(net: WifiNet): Pair<Int, Int> {
        val wide = net.widthMhz > 20 && net.centerFrequency > 0
        val center = if (wide) net.centerFrequency else net.frequency
        // A wide network whose centre is unknown can only be placed on its primary 20 MHz channel.
        val width = if (wide) net.widthMhz.coerceIn(20, 320) else if (band(net.frequency) == WifiBand.GHZ_2_4) 22 else 20
        return (center - width / 2) to (center + width / 2)
    }

    /** How much of a 20 MHz channel centred on [centerMhz] the network covers, 0..1. */
    fun overlap(net: WifiNet, centerMhz: Int): Double {
        val (lo, hi) = span(net)
        val common = minOf(hi, centerMhz + 10) - maxOf(lo, centerMhz - 10)
        return (common / 20.0).coerceIn(0.0, 1.0)
    }

    /**
     * Crowding of one channel: every other network adds its signal strength times the share of the channel it
     * covers. A strong neighbour on the same channel counts fully, a faint one on an adjacent channel hardly.
     * The network the phone is connected to is left out: the question is where to move it.
     */
    fun score(nets: List<WifiNet>, band: WifiBand, channel: Int): Double {
        val center = frequency(band, channel) ?: return 0.0
        return nets.filter { !it.connected && band(it.frequency) == band }.sumOf { overlap(it, center) * (0.1 + 0.9 * signalFraction(it.rssi)) }
    }

    fun overlapping(nets: List<WifiNet>, band: WifiBand, channel: Int): Int {
        val center = frequency(band, channel) ?: return 0
        return nets.count { !it.connected && band(it.frequency) == band && overlap(it, center) > 0.0 }
    }

    /** Networks per primary channel, for the chart's axis. */
    fun occupancy(nets: List<WifiNet>, band: WifiBand): Map<Int, Int> =
        nets.filter { band(it.frequency) == band }.mapNotNull { channel(it.frequency) }.groupingBy { it }.eachCount().toSortedMap()

    /** The least crowded candidate channel of [band]; null when the scan saw nothing on that band. */
    fun recommend(nets: List<WifiNet>, band: WifiBand): ChannelAdvice? {
        val candidates = when (band) { WifiBand.GHZ_2_4 -> CANDIDATES_2_4; WifiBand.GHZ_5 -> CANDIDATES_5; else -> return null }
        if (nets.none { band(it.frequency) == band }) return null
        val current = nets.firstOrNull { it.connected && band(it.frequency) == band }?.let { channel(it.frequency) }
        // Ties go to the channel already in use (no reason to change), then to the lowest number.
        val best = candidates.minWithOrNull(compareBy<Int> { Math.round(score(nets, band, it) * 1000) }.thenBy { if (it == current) 0 else 1 }.thenBy { it }) ?: return null
        val n = overlapping(nets, band, best)
        val others = if (n == 0) "no other network overlaps it" else if (n == 1) "1 other network overlaps it" else "$n other networks overlap it"
        val text = when {
            current == null -> "Channel $best is the least crowded on ${band.label}: $others."
            current == best -> "Your network is already on the least crowded ${band.label} channel ($best): $others."
            else -> "Channel $best is less crowded than your current channel $current on ${band.label}: $others."
        }
        return ChannelAdvice(band, best, n, current, text)
    }
}

/**
 * Android lets a foreground app start four Wi-Fi scans in any two minutes; further requests fail and only
 * return the old results. Asking within the allowance keeps the results honest.
 */
object ScanThrottle {
    const val WINDOW_MS = 120_000L
    const val MAX_SCANS = 4

    /** Milliseconds to wait before another scan may be started; 0 when one may start now. */
    fun waitMs(previousScans: List<Long>, now: Long): Long {
        val recent = previousScans.filter { it <= now && now - it < WINDOW_MS }.sorted()
        if (recent.size < MAX_SCANS) return 0L
        return (recent[recent.size - MAX_SCANS] + WINDOW_MS - now).coerceAtLeast(0L)
    }
}
