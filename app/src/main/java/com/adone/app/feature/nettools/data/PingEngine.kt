package com.adone.app.feature.nettools.data

import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.nettools.domain.HostRules
import com.adone.app.feature.nettools.domain.PingLine
import com.adone.app.feature.nettools.domain.PingParser
import com.adone.app.feature.nettools.domain.PingTracker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.net.ConnectException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

enum class PingMethod(val label: String) { ICMP("ICMP ping"), TCP("TCP ping") }

enum class PingPreference(val label: String) { AUTO("Auto"), ICMP("ICMP only"), TCP("TCP only") }

sealed interface PingEvent {
    /** Probing begins (or, with a [note], switches method). [address] is the IP actually probed. */
    data class Started(val address: String, val method: PingMethod, val note: String? = null) : PingEvent
    /** One probe in sending order; [ms] is null when it was lost. */
    data class Sample(val seq: Int, val ms: Double?) : PingEvent
    data class Failed(val message: String) : PingEvent
    /** The run ended by itself. The counts are ping's own summary, when it printed one. */
    data class Done(val transmitted: Int?, val received: Int?) : PingEvent
}

/** One hop probe of a traceroute. [wallMs] is measured around the whole ping process and includes its start-up. */
data class TtlProbe(val from: String?, val reached: Boolean, val ms: Double?, val wallMs: Double, val unreachable: Boolean = false)

/**
 * Reads a process's output line by line with hard limits, so a program that prints something unexpected
 * (one endless line, or lines without end) costs a bounded amount of memory. An over-long line comes back
 * as "" and is thereby ignored by the parser.
 */
internal class BoundedLines(stream: InputStream, private val maxLine: Int = PingParser.MAX_LINE, private val maxLines: Int = 200_000) : Closeable {
    private val reader = BufferedReader(InputStreamReader(stream, Charsets.UTF_8), 4096)
    private var lines = 0

    fun next(): String? {
        if (lines++ >= maxLines) return null
        val sb = StringBuilder()
        var any = false
        var overflow = false
        while (true) {
            val c = reader.read()
            if (c < 0) return if (!any) null else if (overflow) "" else sb.toString()
            any = true
            if (c == '\n'.code) return if (overflow) "" else sb.toString()
            if (sb.length < maxLine) sb.append(c.toChar()) else overflow = true
        }
    }

    override fun close() { runCatching { reader.close() } }
}

/**
 * Ping through the phone's own ping program, with TCP connect timing as the fallback.
 *
 * Safety of the process call: the host typed by the user is validated ([HostRules]) and then resolved here;
 * the only thing handed to the program is the resulting numeric address, checked once more to be nothing but
 * an address. Arguments are passed as a list (no shell is involved), so there is nothing to quote or escape.
 */
object PingEngine {
    private const val PING = "/system/bin/ping"
    private const val PING6 = "/system/bin/ping6"
    const val TIMEOUT_S = 2
    /** "Continuous" still ends: ping's sequence numbers wrap at 65 536, and nobody watches a ping for longer than this. */
    const val MAX_PROBES = 50_000
    private const val AUTO_FALLBACK_AFTER = 3

    /** The first IPv4 address of [host], else its first address; null when the name is invalid or does not resolve. */
    suspend fun resolve(host: String): InetAddress? = withContext(Dispatchers.IO) {
        if (HostRules.kind(host) == null) return@withContext null
        safelyOrNull {
            val all = InetAddress.getAllByName(host)
            all.firstOrNull { it is Inet4Address } ?: all.firstOrNull()
        }
    }

    /** Best-effort reverse DNS through the system resolver; null when there is no name. */
    suspend fun reverseName(address: String): String? = withContext(Dispatchers.IO) {
        if (!HostRules.isIpv4(address) && !HostRules.isIpv6(address)) return@withContext null
        safelyOrNull {
            val name = InetAddress.getByName(address).canonicalHostName
            name?.takeIf { it.isNotEmpty() && it != address && HostRules.isName(it.removeSuffix("."), allowUnderscore = true) }?.take(120)
        }
    }

    fun icmpAvailable(): Boolean = safelyOrNull { File(PING).canExecute() } ?: false

    /** The program (and family switch) for [address]; null when this phone has none that can be run. */
    private fun binary(address: InetAddress): List<String>? = safelyOrNull {
        val v6 = address is Inet6Address
        when {
            !v6 && File(PING).canExecute() -> listOf(PING)
            v6 && File(PING6).canExecute() -> listOf(PING6)
            v6 && File(PING).canExecute() -> listOf(PING, "-6")
            else -> null
        }
    }

    private fun literal(address: InetAddress): String? = address.hostAddress?.takeIf { HostRules.isSafeIpArgument(it) }

    private fun interval(ms: Long): String = String.format(Locale.US, "%.1f", ms.coerceIn(200, 10_000) / 1000.0)

    /**
     * Pings [host] [count] times ([count] <= 0: until cancelled, at most [MAX_PROBES]) every [intervalMs]
     * (200 ms is the fastest Android allows an app). Cancelling the collection stops the process.
     */
    fun run(host: String, count: Int, intervalMs: Long, preference: PingPreference = PingPreference.AUTO): Flow<PingEvent> = flow {
        val address = resolve(host)
        val literal = address?.let { literal(it) }
        if (address == null || literal == null) {
            emit(PingEvent.Failed(if (HostRules.kind(host) == null) "That is not a valid host name or IP address." else "That host name could not be found. Check the spelling and your connection."))
            return@flow
        }
        val total = if (count <= 0) MAX_PROBES else count.coerceAtMost(MAX_PROBES)
        val step = intervalMs.coerceIn(200, 10_000)
        val program = if (preference == PingPreference.TCP) null else binary(address)
        if (program == null && preference == PingPreference.ICMP) {
            emit(PingEvent.Failed("This phone has no ping program an app can run. Choose Auto or TCP."))
            return@flow
        }
        var useTcp = program == null
        var note: String? = if (program == null && preference == PingPreference.AUTO) "This phone has no usable ping program, so the time to open a TCP connection is measured instead." else null
        if (program != null) {
            emit(PingEvent.Started(literal, PingMethod.ICMP))
            val auto = preference == PingPreference.AUTO
            var answered = false
            // In Auto mode the first probes are held back: if none of them is answered they were never a fair
            // measurement (ICMP is filtered), and the run starts again over TCP without three false losses.
            val held = ArrayList<PingEvent.Sample>()
            icmp(program, literal, total, step).transformWhile { e ->
                if (!auto || answered) {
                    emit(e)
                    true
                } else when (e) {
                    is PingEvent.Sample ->
                        if (e.ms != null) {
                            answered = true
                            held.forEach { emit(it) }
                            held.clear()
                            emit(e)
                            true
                        } else {
                            held.add(e)
                            held.size < AUTO_FALLBACK_AFTER
                        }
                    is PingEvent.Failed, is PingEvent.Done -> false
                    is PingEvent.Started -> true
                }
            }.collect { emit(it) }
            useTcp = auto && !answered
            if (useTcp) note = "ICMP ping got no answer (many hosts and networks block it), so the time to open a TCP connection is measured instead."
        }
        if (useTcp) {
            emit(PingEvent.Started(literal, PingMethod.TCP, note))
            emitAll(tcp(address, total, step))
        }
    }.flowOn(Dispatchers.IO)

    private fun icmp(program: List<String>, literal: String, count: Int, intervalMs: Long): Flow<PingEvent> = channelFlow {
        val args = program + listOf("-c", count.toString(), "-i", interval(intervalMs), "-W", TIMEOUT_S.toString(), literal)
        val process = try {
            ProcessBuilder(args).redirectErrorStream(true).start()
        } catch (t: Throwable) {
            send(PingEvent.Failed("Ping could not be started on this phone."))
            return@channelFlow
        }
        val tracker = PingTracker(intervalMs, TIMEOUT_S * 1000L, count)
        val lock = Any()
        val started = System.nanoTime()
        val finished = CompletableDeferred<Unit>()
        val summary = arrayOfNulls<Int>(2)
        val error = AtomicReference<String?>(null)
        // Reading a process's output blocks and cannot be cancelled, so it gets its own thread; stopping the
        // process (in the finally below) is what ends it.
        val reader = Thread({
            try {
                BoundedLines(process.inputStream).use { lines ->
                    while (true) {
                        val line = lines.next() ?: break
                        when (val parsed = PingParser.parse(line)) {
                            is PingLine.Reply -> {
                                val seq = parsed.seq
                                if (seq != null) {
                                    val out = synchronized(lock) { tracker.onReply(seq, parsed.ms) }
                                    out.forEach { trySend(PingEvent.Sample(it.seq, it.ms)) }
                                }
                            }
                            is PingLine.Summary -> { summary[0] = parsed.transmitted; summary[1] = parsed.received }
                            is PingLine.Error -> error.set(parsed.message)
                            else -> Unit
                        }
                    }
                }
            } catch (t: Throwable) {
                // The stream closes under the reader when the process is stopped: that is the normal way out.
            } finally {
                finished.complete(Unit)
            }
        }, "adone-ping")
        reader.isDaemon = true
        try {
            reader.start()
            val ticker = launch {
                while (true) {
                    delay(250)
                    val out = synchronized(lock) { tracker.onTick((System.nanoTime() - started) / 1_000_000) }
                    out.forEach { send(PingEvent.Sample(it.seq, it.ms)) }
                }
            }
            finished.await()
            ticker.cancel()
            val out = synchronized(lock) { tracker.finish(summary[0]) }
            out.forEach { send(PingEvent.Sample(it.seq, it.ms)) }
            if (tracker.resolved == 0 && summary[0] == null) {
                send(PingEvent.Failed(error.get() ?: "Ping printed nothing usable on this phone."))
            } else {
                send(PingEvent.Done(summary[0], summary[1]))
            }
        } finally {
            runCatching { process.destroy() }
        }
    }.buffer(Channel.UNLIMITED)

    /**
     * "TCP ping": how long the three-way handshake takes. A refused connection is an answer too (the host
     * replied with a reset), so it counts as a reply with its time. Port 443 is tried first, then 80.
     */
    private fun tcp(address: InetAddress, count: Int, intervalMs: Long): Flow<PingEvent> = flow {
        var port = 443
        var seq = 0
        while (seq < count) {
            seq++
            val began = System.nanoTime()
            var ms = connectMs(address, port)
            if (ms == null && seq == 1) {
                val alt = connectMs(address, 80)
                if (alt != null) { ms = alt; port = 80 }
            }
            emit(PingEvent.Sample(seq, ms))
            val spent = (System.nanoTime() - began) / 1_000_000
            delay((intervalMs - spent).coerceAtLeast(50))
        }
        emit(PingEvent.Done(null, null))
    }

    /** Milliseconds until the host answered the connection attempt (accepting or refusing it); null when it did not. */
    fun connectMs(address: InetAddress, port: Int, timeoutMs: Int = TIMEOUT_S * 1000): Double? {
        val began = System.nanoTime()
        return try {
            Socket().use { it.connect(InetSocketAddress(address, port), timeoutMs) }
            (System.nanoTime() - began) / 1e6
        } catch (e: ConnectException) {
            val text = e.message ?: ""
            if (text.contains("refused", ignoreCase = true)) (System.nanoTime() - began) / 1e6 else null
        } catch (e: IOException) {
            null
        } catch (e: SecurityException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    /**
     * One traceroute probe: a single ping whose hop limit is [ttl]. Either a router on the way reports that the
     * limit ran out (its address is the hop), or the destination answers, or nothing comes back.
     * Null when this phone has no ping program.
     */
    suspend fun ttlProbe(address: InetAddress, ttl: Int): TtlProbe? = withContext(Dispatchers.IO) {
        val program = binary(address) ?: return@withContext null
        val literal = literal(address) ?: return@withContext null
        val args = program + listOf("-c", "1", "-t", ttl.coerceIn(1, 255).toString(), "-W", TIMEOUT_S.toString(), literal)
        val process = try { ProcessBuilder(args).redirectErrorStream(true).start() } catch (t: Throwable) { return@withContext null }
        val started = System.nanoTime()
        // Stops the process when the caller is cancelled; that closes the stream the loop below is blocked on.
        val watcher = launch { try { awaitCancellation() } finally { runCatching { process.destroy() } } }
        try {
            var result = TtlProbe(null, false, null, 0.0)
            BoundedLines(process.inputStream, maxLines = 200).use { lines ->
                while (true) {
                    val line = lines.next() ?: break
                    val wall = (System.nanoTime() - started) / 1e6
                    val parsed = PingParser.parse(line)
                    if (parsed is PingLine.Reply) { result = TtlProbe(parsed.from, true, parsed.ms, wall); break }
                    if (parsed is PingLine.TtlExceeded) { result = TtlProbe(parsed.from, false, null, wall); break }
                    if (parsed is PingLine.Unreachable) { result = TtlProbe(parsed.from, false, null, wall, unreachable = true); break }
                }
            }
            ensureActive()
            result
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            TtlProbe(null, false, null, 0.0)
        } finally {
            watcher.cancel()
            runCatching { process.destroy() }
        }
    }

    /**
     * What starting a ping process costs on this phone, measured against the loopback address: the part of
     * [TtlProbe.wallMs] that is not network time. 0 when it cannot be measured.
     */
    suspend fun spawnOverheadMs(): Double {
        val loopback = safelyOrNull { InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)) } ?: return 0.0
        var best = Double.MAX_VALUE
        repeat(2) {
            val p = ttlProbe(loopback, 64)
            val ms = p?.ms
            if (p != null && p.reached && ms != null) best = minOf(best, p.wallMs - ms)
        }
        return if (best == Double.MAX_VALUE) 0.0 else best.coerceIn(0.0, 500.0)
    }
}
