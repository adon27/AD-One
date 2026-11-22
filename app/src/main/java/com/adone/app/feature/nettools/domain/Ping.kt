package com.adone.app.feature.nettools.domain

import kotlin.math.abs
import kotlin.math.sqrt

/** One line of ping output, understood. */
sealed interface PingLine {
    data class Reply(val seq: Int?, val ttl: Int?, val ms: Double, val from: String) : PingLine
    /** A router on the way answered because the packet's hop limit ran out: the basis of traceroute. */
    data class TtlExceeded(val from: String, val seq: Int?) : PingLine
    data class Unreachable(val from: String, val reason: String) : PingLine
    data class Timeout(val seq: Int?) : PingLine
    data class Summary(val transmitted: Int, val received: Int, val lossPercent: Double?) : PingLine
    data class Rtt(val min: Double, val avg: Double, val max: Double, val mdev: Double?) : PingLine
    data class Error(val message: String) : PingLine
    data object Other : PingLine
}

/**
 * Reads the output of the ping programs found on Android phones: iputils (most devices), toybox and busybox.
 * It is fed whatever the process prints, so every pattern is anchored to short fixed text, the line length is
 * capped before any pattern runs, and a line that matches nothing is simply [PingLine.Other].
 */
object PingParser {
    const val MAX_LINE = 400

    private val seqRe = Regex("""\b(?:icmp_seq|icmp_req|seq)[= ](\d{1,6})\b""")
    private val ttlRe = Regex("""\b(?:ttl|hlim)=(\d{1,3})\b""")
    private val timeRe = Regex("""\btime\s?[=<]\s?(\d{1,7}(?:\.\d{1,6})?)\s?(ms|usec|us|s)?""")
    private val replyFromRe = Regex("""^\d{1,6} bytes from (\S{1,260})(?: \(([0-9a-fA-F:.%\w]{2,80})\))?""")
    private val fromRe = Regex("""^From (\S{1,260})(?: \(([0-9a-fA-F:.%\w]{2,80})\))?:? ?(.*)$""")
    private val transmittedRe = Regex("""(\d{1,9}) packets transmitted""")
    private val receivedRe = Regex("""(\d{1,9}) (?:packets )?received""")
    private val lossRe = Regex("""(\d{1,3}(?:\.\d{1,6})?)% packet loss""")
    private val rttRe = Regex("""^(?:rtt|round-trip) min/avg/max(?:/(?:mdev|stddev))? = (\d{1,7}(?:\.\d{1,6})?)/(\d{1,7}(?:\.\d{1,6})?)/(\d{1,7}(?:\.\d{1,6})?)(?:/(\d{1,7}(?:\.\d{1,6})?))? ms""")

    fun parse(raw: String): PingLine {
        if (raw.length > MAX_LINE) return PingLine.Other
        val line = raw.trim()
        if (line.isEmpty()) return PingLine.Other

        if (line.contains(" bytes from ")) {
            val from = replyFromRe.find(line) ?: return PingLine.Other
            val time = timeRe.find(line) ?: return PingLine.Other
            val value = time.groupValues[1].toDoubleOrNull() ?: return PingLine.Other
            val ms = when (time.groupValues[2]) { "s" -> value * 1000.0; "us", "usec" -> value / 1000.0; else -> value }
            if (ms.isNaN() || ms < 0 || ms > 600_000) return PingLine.Other
            return PingLine.Reply(
                seq = seqRe.find(line)?.groupValues?.get(1)?.toIntOrNull(),
                ttl = ttlRe.find(line)?.groupValues?.get(1)?.toIntOrNull(),
                ms = ms,
                from = address(from.groupValues[1], from.groupValues[2]),
            )
        }
        if (line.startsWith("From ")) {
            val m = fromRe.find(line) ?: return PingLine.Other
            val from = address(m.groupValues[1], m.groupValues[2])
            val rest = m.groupValues[3]
            val seq = seqRe.find(rest)?.groupValues?.get(1)?.toIntOrNull()
            return when {
                rest.contains("exceeded", ignoreCase = true) || rest.contains("Hop limit", ignoreCase = true) -> PingLine.TtlExceeded(from, seq)
                rest.contains("unreachable", ignoreCase = true) -> PingLine.Unreachable(from, "Destination unreachable")
                rest.contains("prohibited", ignoreCase = true) || rest.contains("filtered", ignoreCase = true) -> PingLine.Unreachable(from, "Blocked by a firewall")
                else -> PingLine.Other
            }
        }
        if (line.contains("packets transmitted")) {
            val sent = transmittedRe.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: return PingLine.Other
            val got = receivedRe.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: return PingLine.Other
            return PingLine.Summary(sent, got, lossRe.find(line)?.groupValues?.get(1)?.toDoubleOrNull())
        }
        if (line.startsWith("rtt ") || line.startsWith("round-trip ")) {
            val m = rttRe.find(line) ?: return PingLine.Other
            val min = m.groupValues[1].toDoubleOrNull() ?: return PingLine.Other
            val avg = m.groupValues[2].toDoubleOrNull() ?: return PingLine.Other
            val max = m.groupValues[3].toDoubleOrNull() ?: return PingLine.Other
            return PingLine.Rtt(min, avg, max, m.groupValues[4].toDoubleOrNull())
        }
        if (line.startsWith("Request timeout") || line.startsWith("no answer yet")) {
            return PingLine.Timeout(seqRe.find(line)?.groupValues?.get(1)?.toIntOrNull())
        }
        if (line.startsWith("ping:") || line.startsWith("ping6:") || line.startsWith("connect:")) {
            val lower = line.lowercase()
            return PingLine.Error(
                when {
                    "unknown host" in lower || "name or service not known" in lower || "bad address" in lower -> "That host name could not be found."
                    "unreachable" in lower -> "The network is unreachable. Check that you are connected."
                    "not permitted" in lower || "permission denied" in lower -> "This phone does not allow ping for apps."
                    "invalid" in lower || "usage" in lower || "bad " in lower -> "This phone's ping does not accept these options."
                    else -> "Ping could not run on this phone."
                }
            )
        }
        return PingLine.Other
    }

    /** "host.example (203.0.113.9):" and "203.0.113.9:" both give the address. */
    private fun address(first: String, inParens: String): String = inParens.ifEmpty { first.removeSuffix(":") }
}

/** One probe in order of sending: [ms] is null when no answer came in time. */
data class PingSample(val seq: Int, val ms: Double?)

/**
 * Turns the replies of one ping process into an ordered list of probes, each either answered or lost.
 *
 * ping prints a line when a reply arrives and nothing when one does not, so a loss has to be inferred: probe
 * `n` is sent at about `(n - 1) x interval` after the start, and when its timeout (plus a little slack for
 * scheduling) has passed without a reply it is counted as lost. Replies are released in sequence order, so the
 * chart and the loss figure never go backwards. A reply that turns up after its probe was given up is ignored,
 * the same rule ping applies with its own timeout.
 */
class PingTracker(private val intervalMs: Long, private val timeoutMs: Long, private val count: Int, private val graceMs: Long = 500) {
    private var next = 1
    private var zeroBased = false
    private val early = HashMap<Int, Double>()

    /** How many probes have been decided so far. */
    val resolved: Int get() = next - 1

    fun onReply(rawSeq: Int, ms: Double): List<PingSample> {
        // iputils numbers probes from 1, busybox and toybox from 0.
        if (rawSeq == 0 && next == 1 && early.isEmpty()) zeroBased = true
        val seq = if (zeroBased) rawSeq + 1 else rawSeq
        if (seq < next || seq > next + 10_000 || (count > 0 && seq > count)) return emptyList()
        if (seq == next) {
            // The usual case: the probe everyone is waiting for. Anything that arrived ahead of it follows.
            next++
            return listOf(PingSample(seq, ms)) + drain()
        }
        // Ahead of its turn: kept (within a limit) until the probes before it are decided.
        if (early.size < 4096 && !early.containsKey(seq)) early[seq] = ms
        return emptyList()
    }

    private fun drain(): List<PingSample> {
        val out = ArrayList<PingSample>()
        while (true) {
            val ms = early.remove(next) ?: break
            out.add(PingSample(next, ms))
            next++
        }
        return out
    }

    /** Call regularly with the time since the process started. */
    fun onTick(elapsedMs: Long): List<PingSample> {
        val out = ArrayList<PingSample>()
        while ((count == 0 || next <= count) && elapsedMs > (next - 1) * intervalMs + timeoutMs + graceMs && out.size < 10_000) {
            out.add(PingSample(next, early.remove(next)))
            next++
        }
        out.addAll(drain())
        return out
    }

    /** The process ended by itself. [transmitted] is the count from its summary line, when it printed one. */
    fun finish(transmitted: Int?): List<PingSample> {
        var last = maxOf(transmitted ?: 0, early.keys.maxOrNull() ?: 0)
        if (count > 0) last = minOf(last, count)
        last = minOf(last, next + 100_000)
        val out = ArrayList<PingSample>()
        while (next <= last) {
            out.add(PingSample(next, early.remove(next)))
            next++
        }
        return out
    }
}

data class LatencyStats(
    val sent: Int, val received: Int, val lossPercent: Double,
    val min: Double?, val avg: Double?, val max: Double?, val stddev: Double?, val jitter: Double?, val median: Double?,
) {
    val lost: Int get() = sent - received
}

object NetMath {
    fun lossPercent(sent: Int, received: Int): Double =
        if (sent <= 0) 0.0 else ((sent - received).coerceIn(0, sent) * 100.0 / sent)

    /** Jitter as speed tests report it: the mean absolute difference between consecutive latencies. */
    fun jitter(values: List<Double>): Double? {
        if (values.size < 2) return null
        var sum = 0.0
        for (i in 1 until values.size) sum += abs(values[i] - values[i - 1])
        return sum / (values.size - 1)
    }

    fun median(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val s = values.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2.0
    }

    /** Population standard deviation (what ping calls mdev is close to this). */
    fun stddev(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val mean = values.sum() / values.size
        return sqrt(values.sumOf { (it - mean) * (it - mean) } / values.size)
    }

    /** [samples] in sending order; null = lost. */
    fun stats(samples: List<Double?>): LatencyStats {
        val got = samples.filterNotNull().filter { !it.isNaN() && !it.isInfinite() }
        return LatencyStats(
            sent = samples.size, received = got.size, lossPercent = lossPercent(samples.size, got.size),
            min = got.minOrNull(), avg = if (got.isEmpty()) null else got.sum() / got.size, max = got.maxOrNull(),
            stddev = stddev(got), jitter = jitter(got), median = median(got),
        )
    }

    fun ms(value: Double?): String = when {
        value == null || value.isNaN() -> "–"
        value < 10 -> String.format(java.util.Locale.US, "%.2f ms", value)
        value < 100 -> String.format(java.util.Locale.US, "%.1f ms", value)
        else -> String.format(java.util.Locale.US, "%.0f ms", value)
    }

    fun percent(value: Double?): String = when {
        value == null || value.isNaN() -> "–"
        value == 0.0 || value >= 10 -> String.format(java.util.Locale.US, "%.0f%%", value)
        else -> String.format(java.util.Locale.US, "%.1f%%", value)
    }
}

/** What one target of the packet loss test saw. */
data class TargetLoss(val sent: Int, val received: Int) {
    val lossPercent: Double get() = NetMath.lossPercent(sent, received)
    val silent: Boolean get() = sent > 0 && received == 0
}

/**
 * Says in plain words where packets are being lost, from pinging three places at once: the router (local
 * network), a public resolver (the internet through the ISP) and a host the user chose.
 */
object LossVerdict {
    /** Below this a path counts as clean: one stray packet in a few hundred is normal on Wi-Fi. */
    const val CLEAN_BELOW = 1.0
    const val MIN_PROBES = 20

    fun verdict(gateway: TargetLoss?, internet: TargetLoss?, host: TargetLoss?, hostName: String = "the chosen host"): String {
        if (internet == null || internet.sent < MIN_PROBES) return "Not enough probes yet for a verdict. Let the test run a little longer."
        val i = internet.lossPercent
        val p = NetMath::percent
        if (internet.silent && (gateway == null || gateway.silent) && (host == null || host.silent)) {
            return "Nothing answered at all. The phone is offline, or this network blocks ping completely."
        }
        val hostNote = when {
            host == null || host.sent < MIN_PROBES -> ""
            host.lossPercent >= CLEAN_BELOW && i < CLEAN_BELOW ->
                if (host.silent) " $hostName did not answer ping at all; many servers are set up that way, so this says nothing about your connection."
                else " Only $hostName loses packets (${p(host.lossPercent)}): the problem is that server or the route to it, not your connection."
            else -> ""
        }
        if (gateway == null || gateway.sent < MIN_PROBES) {
            return if (i >= CLEAN_BELOW) {
                "No local router was found (mobile data, or a VPN), so the local part could not be tested separately. " +
                    "${p(i)} of packets to the internet were lost: on mobile data that points at signal strength or the mobile network."
            } else "No packet loss to the internet. No local router was found to test separately (mobile data, or a VPN).$hostNote"
        }
        val g = gateway.lossPercent
        if (gateway.silent && !internet.silent) {
            return if (i >= CLEAN_BELOW) {
                "Your router does not answer ping, so local loss cannot be measured directly. ${p(i)} of packets to the internet were lost: " +
                    "repeat the test next to the router or on a cable. If the loss stays, it is the ISP."
            } else "Your router does not answer ping, but nothing was lost on the way to the internet, so both the local network and the ISP look healthy.$hostNote"
        }
        return when {
            g >= CLEAN_BELOW && i - g > 2.0 ->
                "Two problems: ${p(g)} of packets are lost before they even reach your router (Wi-Fi signal, interference or the router), " +
                    "and more are lost beyond it (${p(i)} in total to the internet), which points at the ISP as well. Fix the local part first, then test again."
            g >= CLEAN_BELOW ->
                "The loss is on your local network: ${p(g)} of packets never reached your own router. Weak Wi-Fi signal, a crowded channel or the " +
                    "router itself is the cause. Your ISP is not to blame for this. Move closer, change the Wi-Fi channel or use a cable."
            i >= CLEAN_BELOW ->
                "Your local network is clean (${p(g)} loss to the router), but ${p(i)} of packets are lost between the router and the internet. " +
                    "That is the ISP's line or their network. This result is worth showing to their support."
            else -> "No meaningful packet loss: ${p(g)} to your router and ${p(i)} to the internet. Local network and ISP both look healthy.$hostNote"
        }
    }
}
