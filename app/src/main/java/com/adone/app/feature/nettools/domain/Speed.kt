package com.adone.app.feature.nettools.domain

import com.adone.app.core.util.JsonGuard
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.sqrt

/**
 * How a speed test runs. [bursts] > 0 means the test is a series of short samples [BURST_EVERY_S] apart
 * rather than one continuous transfer: that charts stability over minutes without using data all the time.
 */
enum class SpeedMode(val label: String, val hint: String, val bursts: Int) {
    STANDARD("Standard", "About 10 s down and 10 s up", 0),
    STABILITY_5("5-minute stability", "A short sample every 30 s for 5 minutes", 10),
    MONITOR_15("15-minute monitoring", "A short sample every 30 s for 15 minutes", 30),
    STRESS("Stress test", "Continuous download and upload at full rate", 0);

    companion object {
        const val STANDARD_PHASE_S = 10
        const val BURST_PHASE_S = 5
        const val BURST_EVERY_S = 30
        fun of(name: String?): SpeedMode = entries.firstOrNull { it.name == name } ?: STANDARD
    }
}

sealed interface SpeedServer {
    data object Cloudflare : SpeedServer
    /** A LibreSpeed-compatible backend. [base] is "https://host[:port]/path/" and already validated. */
    data class Libre(val base: String) : SpeedServer
}

sealed interface ServerChoice {
    data class Ok(val server: SpeedServer) : ServerChoice
    data class Bad(val reason: String) : ServerChoice
}

object SpeedUrls {
    const val CLOUDFLARE_HOST = "speed.cloudflare.com"

    /** Blank means Cloudflare. Otherwise an https base URL of a LibreSpeed backend folder. */
    fun choose(text: String): ServerChoice {
        val t = text.trim()
        if (t.isEmpty()) return ServerChoice.Ok(SpeedServer.Cloudflare)
        if (t.length > 200) return ServerChoice.Bad("That address is too long")
        if (t.any { it.code <= 32 || it.code > 126 }) return ServerChoice.Bad("The address contains spaces or unusual characters")
        val uri = try { URI(if (t.contains("://")) t else "https://$t") } catch (e: Exception) { return ServerChoice.Bad("That is not a valid address") }
        // Cleartext is switched off for the whole app, and a speed test over http would also be easy to tamper with.
        if (!"https".equals(uri.scheme, ignoreCase = true)) return ServerChoice.Bad("Only https:// servers can be used")
        if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) return ServerChoice.Bad("Give only the folder address, without ? or # parts")
        val host = uri.host?.lowercase() ?: return ServerChoice.Bad("That is not a valid address")
        if (HostRules.kind(host.removePrefix("[").removeSuffix("]")) == null) return ServerChoice.Bad("The server name is not valid")
        if (uri.port == 0 || uri.port > 65535) return ServerChoice.Bad("The port is not valid")
        val path = (uri.rawPath ?: "").trimEnd('/')
        if (path.length > 120 || path.contains("..") || path.contains("//") ||
            !path.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '/' || it == '-' || it == '_' || it == '.' || it == '~' }
        ) return ServerChoice.Bad("The folder part of the address is not valid")
        val port = if (uri.port > 0 && uri.port != 443) ":${uri.port}" else ""
        return ServerChoice.Ok(SpeedServer.Libre("https://$host$port$path/"))
    }

    fun host(server: SpeedServer): String = when (server) {
        SpeedServer.Cloudflare -> CLOUDFLARE_HOST
        is SpeedServer.Libre -> try { URI(server.base).host ?: "" } catch (e: Exception) { "" }
    }

    /** [nonce] only defeats caches; it carries no information. */
    fun down(server: SpeedServer, bytes: Long, nonce: Long): String = when (server) {
        SpeedServer.Cloudflare -> "https://$CLOUDFLARE_HOST/__down?bytes=${bytes.coerceIn(0, 100_000_000)}"
        // LibreSpeed sends ckSize chunks of 1 MiB each.
        is SpeedServer.Libre -> "${server.base}garbage.php?ckSize=${(bytes / 1_048_576).coerceIn(1, 100)}&r=$nonce"
    }

    fun up(server: SpeedServer, nonce: Long): String = when (server) {
        SpeedServer.Cloudflare -> "https://$CLOUDFLARE_HOST/__up"
        is SpeedServer.Libre -> "${server.base}empty.php?r=$nonce"
    }

    fun ping(server: SpeedServer, nonce: Long): String = when (server) {
        SpeedServer.Cloudflare -> "https://$CLOUDFLARE_HOST/__down?bytes=0"
        is SpeedServer.Libre -> "${server.base}empty.php?r=$nonce"
    }
}

/**
 * Throughput from a running byte counter sampled over time. The first second is left out of the result:
 * TCP is still ramping up then, and including it would understate what the line can carry.
 */
class ThroughputMeter {
    private val times = ArrayList<Long>()
    private val bytes = ArrayList<Long>()

    val totalBytes: Long get() = bytes.lastOrNull() ?: 0L
    val elapsedMs: Long get() = times.lastOrNull() ?: 0L

    fun add(elapsedMs: Long, totalBytes: Long) {
        if (times.isNotEmpty() && (elapsedMs <= times.last() || totalBytes < bytes.last())) return
        times.add(elapsedMs)
        bytes.add(totalBytes)
    }

    /** Megabits per second over everything after [discardMs]; over the whole run when it was too short for that. */
    fun mbps(discardMs: Long = 1000): Double {
        if (times.size < 2) return 0.0
        var i = times.indexOfFirst { it >= discardMs }
        if (i < 0 || times.last() - times[i] < 500) i = 0
        return SpeedMath.mbps(bytes.last() - bytes[i], times.last() - times[i])
    }

    /** Speed over the last [windowMs]: what the gauge shows. */
    fun instant(windowMs: Long = 1000): Double {
        if (times.size < 2) return 0.0
        val end = times.last()
        var i = times.size - 2
        while (i > 0 && end - times[i] < windowMs) i--
        return SpeedMath.mbps(bytes.last() - bytes[i], end - times[i])
    }
}

data class BurstStats(val samples: Int, val min: Double, val avg: Double, val max: Double, val stddev: Double, val dips: Int, val outages: Int)

object SpeedMath {
    const val GB = 1_000_000_000L
    const val MB = 1_000_000L

    /** Decimal megabits per second, the unit ISPs sell. */
    fun mbps(bytes: Long, ms: Long): Double = if (ms <= 0 || bytes <= 0) 0.0 else bytes * 8.0 / 1_000_000.0 / (ms / 1000.0)

    /** Seconds of download and of upload a mode performs. */
    fun seconds(mode: SpeedMode, stressMinutes: Int): Pair<Int, Int> = when {
        mode == SpeedMode.STRESS -> (stressMinutes.coerceIn(1, 15) * 60).let { it to it }
        mode.bursts > 0 -> (mode.bursts * SpeedMode.BURST_PHASE_S).let { it to it }
        else -> SpeedMode.STANDARD_PHASE_S to SpeedMode.STANDARD_PHASE_S
    }

    /** Data a mode would use on a line of the given speeds. */
    fun estimateBytes(mode: SpeedMode, stressMinutes: Int, downMbps: Double, upMbps: Double): Long {
        val (d, u) = seconds(mode, stressMinutes)
        val bits = downMbps.coerceIn(0.0, 100_000.0) * d + upMbps.coerceIn(0.0, 100_000.0) * u
        return (bits * 1_000_000.0 / 8.0).toLong()
    }

    /**
     * Summary of a burst series. A sample that failed or measured nothing is an outage; a dip is a sample
     * below half of the average of the samples that worked.
     */
    fun burstStats(values: List<Double?>): BurstStats? {
        if (values.isEmpty()) return null
        val ok = values.filterNotNull().filter { it > 0.0 && !it.isNaN() && !it.isInfinite() }
        val outages = values.size - ok.size
        if (ok.isEmpty()) return BurstStats(values.size, 0.0, 0.0, 0.0, 0.0, 0, outages)
        val avg = ok.sum() / ok.size
        val sd = sqrt(ok.sumOf { (it - avg) * (it - avg) } / ok.size)
        return BurstStats(values.size, ok.min(), avg, ok.max(), sd, ok.count { it < avg * 0.5 }, outages)
    }

    /** Decimal units (1 GB = 1000 MB), the way data plans are counted. */
    fun formatBytes(bytes: Long): String = when {
        bytes < 1000 -> "$bytes B"
        bytes < MB -> String.format(Locale.US, "%.0f kB", bytes / 1000.0)
        bytes < 100 * MB -> String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)
        bytes < GB -> String.format(Locale.US, "%.0f MB", bytes / 1_000_000.0)
        else -> String.format(Locale.US, "%.2f GB", bytes / 1_000_000_000.0)
    }

    fun formatMbps(value: Double?): String = when {
        value == null || value.isNaN() -> "–"
        value < 10 -> String.format(Locale.US, "%.2f", value)
        value < 100 -> String.format(Locale.US, "%.1f", value)
        else -> String.format(Locale.US, "%.0f", value)
    }

    /** Position on the gauge (0..1): logarithmic, so 5 Mbps and 500 Mbps are both readable on one dial. */
    fun gaugeFraction(mbps: Double, fullScale: Double = 1000.0): Float {
        if (mbps <= 0 || mbps.isNaN()) return 0f
        return (Math.log10(1 + mbps) / Math.log10(1 + fullScale)).toFloat().coerceIn(0f, 1f)
    }
}

/** One finished test in the history. Speeds in Mbps, times in ms; null where a part did not complete. */
data class SpeedRecord(
    val time: Long, val mode: String, val network: String,
    val down: Double?, val up: Double?, val ping: Double?, val jitter: Double?, val loss: Double?, val bytes: Long,
)

object SpeedHistory {
    const val MAX = 200

    fun add(list: List<SpeedRecord>, record: SpeedRecord): List<SpeedRecord> = (list + record).takeLast(MAX)

    fun encode(list: List<SpeedRecord>): String {
        val arr = JSONArray()
        for (r in list.takeLast(MAX)) {
            val o = JSONObject()
            o.put("t", r.time); o.put("m", r.mode); o.put("n", r.network); o.put("b", r.bytes)
            r.down?.let { o.put("d", it) }; r.up?.let { o.put("u", it) }
            r.ping?.let { o.put("p", it) }; r.jitter?.let { o.put("j", it) }; r.loss?.let { o.put("l", it) }
            arr.put(o)
        }
        return JSONObject().put("v", 1).put("items", arr).toString()
    }

    /** Never throws: a damaged or hostile file gives an empty (or shorter) history. */
    fun decode(text: String): List<SpeedRecord> {
        if (text.length > 1_000_000 || JsonGuard.tooDeep(text, 8)) return emptyList()
        return try {
            val arr = JSONObject(text).optJSONArray("items") ?: return emptyList()
            val out = ArrayList<SpeedRecord>()
            for (i in 0 until minOf(arr.length(), MAX * 2)) {
                val o = arr.optJSONObject(i) ?: continue
                val time = o.optLong("t", 0L)
                if (time <= 0) continue
                out.add(
                    SpeedRecord(
                        time = time, mode = o.str("m", 24), network = o.str("n", 60),
                        down = o.num("d", 100_000.0), up = o.num("u", 100_000.0), ping = o.num("p", 600_000.0),
                        jitter = o.num("j", 600_000.0), loss = o.num("l", 100.0), bytes = o.optLong("b", 0L).coerceAtLeast(0L),
                    )
                )
            }
            out.sortedBy { it.time }.takeLast(MAX)
        } catch (e: Throwable) {
            emptyList()
        }
    }

    private fun JSONObject.num(key: String, max: Double): Double? =
        if (!has(key) || isNull(key)) null else optDouble(key).takeIf { !it.isNaN() && !it.isInfinite() && it >= 0.0 && it <= max }

    fun csv(list: List<SpeedRecord>, zone: ZoneId): String {
        val time = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US).withZone(zone)
        fun n(v: Double?) = if (v == null) "" else String.format(Locale.US, "%.2f", v)
        val sb = StringBuilder("date,mode,network,download_mbps,upload_mbps,ping_ms,jitter_ms,packet_loss_percent,data_used_bytes\r\n")
        for (r in list) {
            sb.append(time.format(Instant.ofEpochMilli(r.time))).append(',')
                .append(cell(SpeedMode.entries.firstOrNull { it.name == r.mode }?.label ?: r.mode)).append(',')
                .append(cell(r.network)).append(',')
                .append(n(r.down)).append(',').append(n(r.up)).append(',').append(n(r.ping)).append(',')
                .append(n(r.jitter)).append(',').append(n(r.loss)).append(',').append(r.bytes).append("\r\n")
        }
        return sb.toString()
    }

    /**
     * A Wi-Fi name is chosen by whoever set up the access point. Quoting keeps commas and line breaks inside
     * one cell, and a leading apostrophe stops a spreadsheet from running a name like "=cmd()" as a formula.
     */
    fun cell(value: String): String {
        var v = value.filter { it.code >= 32 }.take(80)
        if (v.isNotEmpty() && v[0] in "=+-@") v = "'$v"
        return if (v.any { it == ',' || it == '"' || it == '\'' }) "\"" + v.replace("\"", "\"\"") + "\"" else v
    }
}
