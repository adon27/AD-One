package com.adone.app.feature.nettools.ui

import android.content.Intent
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.nettools.data.NetInfo
import com.adone.app.feature.nettools.data.NetStore
import com.adone.app.feature.nettools.data.PingEngine
import com.adone.app.feature.nettools.data.PingEvent
import com.adone.app.feature.nettools.data.PingPreference
import com.adone.app.feature.nettools.data.SpeedEngine
import com.adone.app.feature.nettools.domain.NetMath
import com.adone.app.feature.nettools.domain.ServerChoice
import com.adone.app.feature.nettools.domain.SpeedHistory
import com.adone.app.feature.nettools.domain.SpeedMath
import com.adone.app.feature.nettools.domain.SpeedMode
import com.adone.app.feature.nettools.domain.SpeedRecord
import com.adone.app.feature.nettools.domain.SpeedServer
import com.adone.app.feature.nettools.domain.SpeedUrls
import com.adone.app.feature.nettools.domain.ThroughputMeter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class SpeedPhase { IDLE, LATENCY, DOWNLOAD, UPLOAD, BOTH, WAITING, DONE }

/** One sample of a stability or monitoring run. A null speed means that sample moved no data (an outage). */
internal data class Burst(val down: Double?, val up: Double?, val ping: Double?)

/** What the user is asked to confirm before any data moves. */
internal data class SpeedConfirm(val estimate: String, val metered: Boolean, val network: String)

internal data class SpeedUi(
    val mode: SpeedMode = SpeedMode.STANDARD,
    val stressMinutes: Int = 1,
    val capBytes: Long = 2 * SpeedMath.GB,
    val server: String = "",
    val serverError: String? = null,
    val running: Boolean = false,
    val phase: SpeedPhase = SpeedPhase.IDLE,
    val status: String = "",
    val progress: Float = 0f,
    val liveMbps: Double = 0.0,
    val liveUpMbps: Double = 0.0,
    val down: Double? = null,
    val up: Double? = null,
    val ping: Double? = null,
    val jitter: Double? = null,
    val loss: Double? = null,
    val bytesUsed: Long = 0,
    val downGraph: List<Float> = emptyList(),
    val upGraph: List<Float> = emptyList(),
    val bursts: List<Burst> = emptyList(),
    val message: String? = null,
    val messageBad: Boolean = false,
    val confirm: SpeedConfirm? = null,
    val history: List<SpeedRecord> = emptyList(),
)

internal class SpeedTestViewModel(private val store: NetStore, private val info: NetInfo) : ViewModel() {
    var ui by mutableStateOf(SpeedUi())
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    private var job: Job? = null
    private var runs = 0

    init {
        viewModelScope.launch {
            val saved = safelyOrNull { store.history() } ?: emptyList()
            ui = ui.copy(history = saved)
        }
    }

    fun noticeShown() { notice = null }

    fun setMode(mode: SpeedMode) { if (!ui.running) ui = ui.copy(mode = mode) }
    fun setStressMinutes(minutes: Int) { if (!ui.running) ui = ui.copy(stressMinutes = minutes.coerceIn(1, 15)) }
    fun setCap(bytes: Long) { if (!ui.running) ui = ui.copy(capBytes = bytes.coerceIn(100 * SpeedMath.MB, 50 * SpeedMath.GB)) }
    fun setServer(text: String) { if (!ui.running) ui = ui.copy(server = text.take(200), serverError = null) }

    private fun estimate(): String {
        val s = ui
        val last = s.history.lastOrNull { it.down != null }
        val lastDown = last?.down
        val capText = "The test stops by itself at ${SpeedMath.formatBytes(s.capBytes)}."
        return if (last != null && lastDown != null) {
            val bytes = SpeedMath.estimateBytes(s.mode, s.stressMinutes, lastDown, last.up ?: 0.0)
            "About ${SpeedMath.formatBytes(minOf(bytes, s.capBytes))} at the speed measured last time " +
                "(${SpeedMath.formatMbps(lastDown)} down, ${SpeedMath.formatMbps(last.up)} up Mbps). $capText"
        } else {
            val typical = SpeedMath.estimateBytes(s.mode, s.stressMinutes, 100.0, 20.0)
            val fast = SpeedMath.estimateBytes(s.mode, s.stressMinutes, 500.0, 100.0)
            "About ${SpeedMath.formatBytes(minOf(typical, s.capBytes))} on a 100/20 Mbps line, about ${SpeedMath.formatBytes(minOf(fast, s.capBytes))} on a 500/100 Mbps line. " +
                "Faster lines use more. $capText"
        }
    }

    /** Step one of starting: validate, then show what the test will cost. Nothing is transferred yet. */
    fun requestStart() {
        if (ui.running) return
        val choice = SpeedUrls.choose(ui.server)
        if (choice is ServerChoice.Bad) {
            ui = ui.copy(serverError = choice.reason)
            return
        }
        val snapshot = info.snapshot()
        if (!snapshot.online) {
            ui = ui.copy(message = "You are offline. Connect to Wi-Fi or mobile data first.", messageBad = true)
            return
        }
        ui = ui.copy(serverError = null, confirm = SpeedConfirm(estimate(), snapshot.metered, snapshot.label))
    }

    fun dismissConfirm() { ui = ui.copy(confirm = null) }

    /** Step two: the user has seen the estimate (and, on a metered connection, ticked the extra box). */
    fun start() {
        if (ui.running) return
        val server = (SpeedUrls.choose(ui.server) as? ServerChoice.Ok)?.server ?: return
        val network = ui.confirm?.network ?: info.snapshot().label
        val mode = ui.mode
        ui = ui.copy(
            confirm = null, running = true, phase = SpeedPhase.LATENCY, status = "Starting", progress = 0f, liveMbps = 0.0, liveUpMbps = 0.0,
            down = null, up = null, ping = null, jitter = null, loss = null, bytesUsed = 0, downGraph = emptyList(), upGraph = emptyList(),
            bursts = emptyList(), message = null, messageBad = false,
        )
        val run = ++runs
        job = viewModelScope.launch {
            try {
                when {
                    mode == SpeedMode.STRESS -> stress(server, network)
                    mode.bursts > 0 -> bursts(server, network, mode.bursts)
                    else -> standard(server, network)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                ui = ui.copy(message = "The test stopped because of an unexpected problem. Nothing was saved.", messageBad = true)
            } finally {
                // Whatever happened (finished, failed, stopped, screen left), the screen must not stay "running".
                // A run that was stopped and already replaced by a newer one leaves the newer one's state alone.
                if (run == runs) {
                    ui = ui.copy(running = false, liveMbps = 0.0, liveUpMbps = 0.0, status = "", phase = if (ui.phase == SpeedPhase.DONE) SpeedPhase.DONE else SpeedPhase.IDLE)
                }
            }
        }
    }

    fun stop(reason: String = "Stopped. This run was not saved to the history.") {
        if (!ui.running) return
        job?.cancel()
        ui = ui.copy(running = false, phase = SpeedPhase.IDLE, status = "", liveMbps = 0.0, liveUpMbps = 0.0, message = "$reason Data used: ${SpeedMath.formatBytes(ui.bytesUsed)}.", messageBad = false)
    }

    // ── The three kinds of run ──

    private suspend fun standard(server: SpeedServer, network: String) {
        measureLatency(server, samples = 12, pings = 20)
        val d = transferPhase(server, SpeedPhase.DOWNLOAD, SpeedMode.STANDARD_PHASE_S * 1000L, "Download", 0.05f, 0.52f)
        ui = ui.copy(down = d.down.takeIf { it > 0 })
        var cap = d.capReached
        var error = d.error
        if (!cap && d.error == null) {
            val u = transferPhase(server, SpeedPhase.UPLOAD, SpeedMode.STANDARD_PHASE_S * 1000L, "Upload", 0.52f, 1f)
            ui = ui.copy(up = u.up.takeIf { it > 0 })
            cap = u.capReached
            error = u.error
        }
        finish(network, cap, error)
    }

    private suspend fun stress(server: SpeedServer, network: String) {
        measureLatency(server, samples = 8, pings = 0)
        val r = transferPhase(server, SpeedPhase.BOTH, ui.stressMinutes * 60_000L, "Stress test: download and upload together", 0.02f, 1f)
        ui = ui.copy(down = r.down.takeIf { it > 0 }, up = r.up.takeIf { it > 0 })
        finish(network, r.capReached, r.error)
    }

    private suspend fun bursts(server: SpeedServer, network: String, count: Int) {
        val began = SystemClock.elapsedRealtime()
        var cap = false
        for (i in 0 until count) {
            val from = i.toFloat() / count
            val share = 1f / count
            ui = ui.copy(phase = SpeedPhase.LATENCY, status = "Sample ${i + 1} of $count", progress = from)
            val times = SpeedEngine.latency(server, 4).filterNotNull()
            var down: Double? = null
            var up: Double? = null
            // No latency answer at all means the connection is down right now: that sample is an outage, recorded as such.
            if (times.isNotEmpty()) {
                val d = transferPhase(server, SpeedPhase.DOWNLOAD, SpeedMode.BURST_PHASE_S * 1000L, "Sample ${i + 1} of $count: download", from, from + share * 0.15f, graph = false)
                down = d.down.takeIf { it > 0 }
                cap = d.capReached
                if (!cap) {
                    val u = transferPhase(server, SpeedPhase.UPLOAD, SpeedMode.BURST_PHASE_S * 1000L, "Sample ${i + 1} of $count: upload", from + share * 0.15f, from + share * 0.3f, graph = false)
                    up = u.up.takeIf { it > 0 }
                    cap = u.capReached
                }
            }
            val all = ui.bursts + Burst(down, up, NetMath.median(times))
            ui = ui.copy(
                bursts = all, liveMbps = 0.0, liveUpMbps = 0.0,
                down = SpeedMath.burstStats(all.map { it.down })?.avg?.takeIf { it > 0 },
                up = SpeedMath.burstStats(all.map { it.up })?.avg?.takeIf { it > 0 },
                ping = NetMath.median(all.mapNotNull { it.ping }), jitter = NetMath.jitter(all.mapNotNull { it.ping }),
            )
            if (cap) break
            if (i < count - 1) {
                val next = began + (i + 1) * SpeedMode.BURST_EVERY_S * 1000L
                while (true) {
                    val left = next - SystemClock.elapsedRealtime()
                    if (left <= 0) break
                    ui = ui.copy(phase = SpeedPhase.WAITING, status = "Next sample in ${(left + 999) / 1000} s", progress = from + share * (0.3f + 0.7f * (1f - left / (SpeedMode.BURST_EVERY_S * 1000f)).coerceIn(0f, 1f)))
                    delay(minOf(left, 1000L))
                }
            }
        }
        finish(network, cap, null)
    }

    // ── Building blocks ──

    /** HTTP round-trip times give ping and jitter; packet loss needs real ICMP and is left empty when the server does not answer it. */
    private suspend fun measureLatency(server: SpeedServer, samples: Int, pings: Int) = coroutineScope {
        ui = ui.copy(phase = SpeedPhase.LATENCY, status = "Measuring latency")
        val loss = async { if (pings > 0) icmpLoss(SpeedUrls.host(server), pings) else null }
        val times = SpeedEngine.latency(server, samples).filterNotNull()
        ui = ui.copy(ping = NetMath.median(times), jitter = NetMath.jitter(times), loss = loss.await())
    }

    private suspend fun icmpLoss(host: String, count: Int): Double? {
        var sent = 0
        var received = 0
        var failed = false
        PingEngine.run(host.removePrefix("[").removeSuffix("]"), count, 200, PingPreference.ICMP).collect { e ->
            if (e is PingEvent.Sample) { sent++; if (e.ms != null) received++ }
            if (e is PingEvent.Failed) failed = true
        }
        return if (failed || sent == 0 || received == 0) null else NetMath.lossPercent(sent, received)
    }

    private class PhaseResult(val down: Double, val up: Double, val capReached: Boolean, val error: String?)

    private suspend fun transferPhase(
        server: SpeedServer, phase: SpeedPhase, durationMs: Long, label: String, progressFrom: Float, progressTo: Float, graph: Boolean = true,
    ): PhaseResult {
        val wantDown = phase == SpeedPhase.DOWNLOAD || phase == SpeedPhase.BOTH
        val wantUp = phase == SpeedPhase.UPLOAD || phase == SpeedPhase.BOTH
        val downMeter = ThroughputMeter()
        val upMeter = ThroughputMeter()
        val before = ui.bytesUsed
        var cap = false
        var error: String? = null
        ui = ui.copy(phase = phase, status = label, liveMbps = 0.0, liveUpMbps = 0.0)
        SpeedEngine.transfer(
            server, if (wantDown) SpeedEngine.DOWN_STREAMS else 0, if (wantUp) SpeedEngine.UP_STREAMS else 0, durationMs, (ui.capBytes - before).coerceAtLeast(0L),
        ).collect { t ->
            downMeter.add(t.elapsedMs, t.downBytes)
            upMeter.add(t.elapsedMs, t.upBytes)
            if (t.done) { cap = t.capReached; error = t.error }
            val liveDown = if (wantDown) downMeter.instant() else 0.0
            val liveUp = if (wantUp) upMeter.instant() else 0.0
            val s = ui
            ui = s.copy(
                bytesUsed = before + t.downBytes + t.upBytes,
                liveMbps = if (phase == SpeedPhase.UPLOAD) liveUp else liveDown,
                liveUpMbps = liveUp,
                progress = progressFrom + (progressTo - progressFrom) * (t.elapsedMs.toFloat() / durationMs).coerceIn(0f, 1f),
                downGraph = if (graph && wantDown && !t.done) (s.downGraph + liveDown.toFloat()).takeLast(GRAPH_POINTS) else s.downGraph,
                upGraph = if (graph && wantUp && !t.done) (s.upGraph + liveUp.toFloat()).takeLast(GRAPH_POINTS) else s.upGraph,
            )
        }
        return PhaseResult(downMeter.mbps(), upMeter.mbps(), cap, error)
    }

    private suspend fun finish(network: String, capReached: Boolean, error: String?) {
        val s = ui
        val measured = s.down != null || s.up != null
        val used = SpeedMath.formatBytes(s.bytesUsed)
        val message = when {
            !measured -> error ?: "No data could be moved. Check the connection, or the custom server address."
            capReached -> "Stopped at the data limit of ${SpeedMath.formatBytes(s.capBytes)}. The results up to that point are shown. Data used: $used."
            error != null -> "$error The results up to that point are shown. Data used: $used."
            else -> "Finished. Data used: $used."
        }
        ui = s.copy(phase = SpeedPhase.DONE, status = "", progress = 1f, message = message, messageBad = !measured)
        if (measured) {
            val list = SpeedHistory.add(s.history, SpeedRecord(System.currentTimeMillis(), s.mode.name, network, s.down, s.up, s.ping, s.jitter, s.loss, s.bytesUsed))
            ui = ui.copy(history = list)
            // The result exists now; leaving the screen in this instant must not lose it.
            withContext(NonCancellable) { safelyOrNull { store.saveHistory(list) } }
        }
    }

    // ── History ──

    suspend fun csvIntent(): Intent? = if (ui.history.isEmpty()) null else store.historyCsvIntent(ui.history)

    fun showNotice(text: String) { notice = text }

    fun clearHistory() {
        ui = ui.copy(history = emptyList())
        viewModelScope.launch { safelyOrNull { store.saveHistory(emptyList()) } }
    }

    companion object {
        /** Points kept for the live graph: 50 cover a ten-second phase at five readings a second; longer runs scroll. */
        const val GRAPH_POINTS = 300
    }
}
