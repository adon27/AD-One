package com.adone.app.feature.nettools.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import com.adone.app.feature.nettools.data.NetInfo
import com.adone.app.feature.nettools.data.NetStore
import com.adone.app.feature.nettools.data.PingEngine
import com.adone.app.feature.nettools.data.PingEvent
import com.adone.app.feature.nettools.data.PingMethod
import com.adone.app.feature.nettools.data.PingPreference
import com.adone.app.feature.nettools.domain.HostRules
import com.adone.app.feature.nettools.domain.LatencyStats
import com.adone.app.feature.nettools.domain.LossVerdict
import com.adone.app.feature.nettools.domain.NetMath
import com.adone.app.feature.nettools.domain.TargetLoss
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

// ───────────────────────── Ping ─────────────────────────

internal data class PingUi(
    val host: String = "",
    val hostError: String? = null,
    /** 0 = continuous. */
    val count: Int = 10,
    val intervalMs: Long = 1000,
    val preference: PingPreference = PingPreference.AUTO,
    val running: Boolean = false,
    val address: String = "",
    val method: PingMethod? = null,
    val note: String? = null,
    val stats: LatencyStats? = null,
    val chart: List<Float?> = emptyList(),
    val message: String? = null,
    val summary: String? = null,
)

internal class PingViewModel(store: NetStore) : NetViewModel(store) {
    var ui by mutableStateOf(PingUi())
        private set
    private var job: Job? = null
    private var runs = 0
    /** Every probe of the current run in order (null = lost). Kept outside the state: it can reach tens of thousands. */
    private val all = ArrayList<Double?>()

    fun setHost(text: String) { if (!ui.running) ui = ui.copy(host = text, hostError = null) }
    fun setCount(count: Int) { if (!ui.running) ui = ui.copy(count = count) }
    fun setInterval(ms: Long) { if (!ui.running) ui = ui.copy(intervalMs = ms) }
    fun setPreference(p: PingPreference) { if (!ui.running) ui = ui.copy(preference = p) }

    fun start() {
        if (ui.running) return
        val host = HostRules.normalise(ui.host)
        val problem = HostRules.error(host)
        if (problem != null) {
            ui = ui.copy(hostError = problem)
            return
        }
        all.clear()
        ui = ui.copy(host = host, hostError = null, running = true, address = "", method = null, note = null, stats = null, chart = emptyList(), message = null, summary = null)
        val settings = ui
        val run = ++runs
        job = viewModelScope.launch {
            try {
                PingEngine.run(host, settings.count, settings.intervalMs, settings.preference).collect { e ->
                    when (e) {
                        is PingEvent.Started -> {
                            // A switch to TCP starts the measurement again: the unanswered ICMP probes are not part of it.
                            if (e.method == PingMethod.TCP) all.clear()
                            ui = ui.copy(address = e.address, method = e.method, note = e.note)
                        }
                        is PingEvent.Sample -> {
                            all.add(e.ms)
                            // Statistics over a very long run are refreshed every tenth probe; the chart always moves.
                            val fresh = all.size < 5000 || all.size % 10 == 0
                            ui = ui.copy(stats = if (fresh) NetMath.stats(all) else ui.stats, chart = (ui.chart + e.ms?.toFloat()).takeLast(CHART_POINTS))
                        }
                        is PingEvent.Failed -> { ui = ui.copy(message = e.message) }
                        is PingEvent.Done -> {
                            val sent = e.transmitted
                            val got = e.received
                            ui = ui.copy(stats = NetMath.stats(all), summary = if (sent != null && got != null) "ping's own count: $sent sent, $got received" else null)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                ui = ui.copy(message = "Ping stopped because of an unexpected problem.")
            } finally {
                if (run == runs) ui = ui.copy(running = false, stats = if (all.isEmpty()) ui.stats else NetMath.stats(all))
            }
        }
    }

    fun stop() {
        job?.cancel()
        if (ui.running) ui = ui.copy(running = false)
    }

    companion object { const val CHART_POINTS = 240 }
}

// ───────────────────────── Shared by multi-ping and the packet loss test ─────────────────────────

/** Running figures for one target. Only the last [SPARK] probes are kept for the sparkline; the counts cover the whole run. */
internal data class ProbeRow(
    val key: String, val label: String, val host: String,
    val address: String = "", val method: PingMethod? = null,
    val sent: Int = 0, val received: Int = 0, val sumMs: Double = 0.0,
    val minMs: Double? = null, val maxMs: Double? = null, val lastMs: Double? = null,
    val spark: List<Float?> = emptyList(), val error: String? = null, val done: Boolean = false,
) {
    val lossPercent: Double get() = NetMath.lossPercent(sent, received)
    val avgMs: Double? get() = if (received > 0) sumMs / received else null

    fun plus(ms: Double?): ProbeRow = copy(
        sent = sent + 1,
        received = if (ms != null) received + 1 else received,
        sumMs = sumMs + (ms ?: 0.0),
        minMs = if (ms == null) minMs else minOf(ms, minMs ?: ms),
        maxMs = if (ms == null) maxMs else maxOf(ms, maxMs ?: ms),
        lastMs = ms,
        spark = (spark + ms?.toFloat()).takeLast(SPARK),
    )

    fun restarted(address: String, method: PingMethod): ProbeRow =
        ProbeRow(key = key, label = label, host = host, address = address, method = method)

    companion object { const val SPARK = 60 }
}

/** Pings one target and feeds everything that happens into its row through [edit]. Returns when the run ends. */
internal suspend fun collectPing(host: String, count: Int, intervalMs: Long, preference: PingPreference, edit: ((ProbeRow) -> ProbeRow) -> Unit) {
    try {
        PingEngine.run(host, count, intervalMs, preference).collect { e ->
            when (e) {
                is PingEvent.Started -> edit { if (e.method == PingMethod.TCP) it.restarted(e.address, e.method) else it.copy(address = e.address, method = e.method) }
                is PingEvent.Sample -> edit { it.plus(e.ms) }
                is PingEvent.Failed -> edit { it.copy(error = e.message) }
                is PingEvent.Done -> edit { it.copy(done = true) }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        // One target failing in an unexpected way must not end the others.
        edit { it.copy(error = "Stopped because of an unexpected problem.") }
    }
}

// ───────────────────────── Multi-ping ─────────────────────────

internal data class MultiUi(
    val input: String = "",
    val inputError: String? = null,
    val hosts: List<String> = emptyList(),
    val count: Int = 30,
    val running: Boolean = false,
    val rows: List<ProbeRow> = emptyList(),
)

internal class MultiPingViewModel(store: NetStore) : NetViewModel(store) {
    var ui by mutableStateOf(MultiUi())
        private set
    private var job: Job? = null
    private var runs = 0

    fun setInput(text: String) { ui = ui.copy(input = text.take(2000), inputError = null) }
    fun setCount(count: Int) { if (!ui.running) ui = ui.copy(count = count) }

    /**
     * Adds what is in the field: one host, or several separated by spaces, commas or new lines. Each must be a
     * single host name or address on its own; anything that describes a range ("10.0.0.0/24", "10.0.0.1-50") is refused.
     */
    fun addInput(): Boolean = add(ui.input.split(',', ';', ' ', '\n', '\t', '\r').filter { it.isNotBlank() }, fromField = true)

    fun addHost(host: String) { add(listOf(host), fromField = false) }

    private fun add(tokens: List<String>, fromField: Boolean): Boolean {
        if (ui.running) return false
        if (tokens.isEmpty()) {
            if (fromField) ui = ui.copy(inputError = "Type a host name or an IP address")
            return false
        }
        val list = ui.hosts.toMutableList()
        for (token in tokens) {
            val host = HostRules.normalise(token)
            val problem = HostRules.error(host)
            if (problem != null) {
                ui = ui.copy(inputError = "\"${token.take(40)}\": $problem")
                return false
            }
            if (host in list) continue
            if (list.size >= MAX_HOSTS) {
                ui = ui.copy(hosts = list, inputError = "At most $MAX_HOSTS hosts at a time")
                return false
            }
            list.add(host)
        }
        ui = ui.copy(hosts = list, input = if (fromField) "" else ui.input, inputError = null)
        return true
    }

    fun remove(host: String) { if (!ui.running) ui = ui.copy(hosts = ui.hosts - host, rows = ui.rows.filter { it.host != host }) }

    private fun edit(key: String, change: (ProbeRow) -> ProbeRow) {
        ui = ui.copy(rows = ui.rows.map { if (it.key == key) change(it) else it })
    }

    fun start() {
        if (ui.running) return
        if (ui.input.isNotBlank() && !addInput()) return
        val hosts = ui.hosts.take(MAX_HOSTS)
        if (hosts.isEmpty()) {
            ui = ui.copy(inputError = "Add at least one host first")
            return
        }
        ui = ui.copy(running = true, rows = hosts.map { ProbeRow(key = it, label = it, host = it) })
        val count = ui.count
        val run = ++runs
        job = viewModelScope.launch {
            try {
                coroutineScope {
                    hosts.forEach { host -> launch { collectPing(host, count, 1000, PingPreference.AUTO) { change -> edit(host, change) } } }
                }
            } finally {
                if (run == runs) ui = ui.copy(running = false)
            }
        }
    }

    fun stop() {
        job?.cancel()
        if (ui.running) ui = ui.copy(running = false)
    }

    companion object { const val MAX_HOSTS = 16 }
}

// ───────────────────────── Packet loss test ─────────────────────────

internal data class LossUi(
    val host: String = "",
    val hostError: String? = null,
    val minutes: Int = 1,
    val running: Boolean = false,
    val rows: List<ProbeRow> = emptyList(),
    val progress: Float = 0f,
    val verdict: String? = null,
    val finished: Boolean = false,
)

internal class PacketLossViewModel(store: NetStore, private val info: NetInfo) : NetViewModel(store) {
    var ui by mutableStateOf(LossUi())
        private set
    private var job: Job? = null
    private var runs = 0

    fun setHost(text: String) { if (!ui.running) ui = ui.copy(host = text, hostError = null) }
    fun setMinutes(minutes: Int) { if (!ui.running) ui = ui.copy(minutes = minutes.coerceIn(1, 10)) }

    private fun edit(key: String, change: (ProbeRow) -> ProbeRow) {
        val rows = ui.rows.map { if (it.key == key) change(it) else it }
        val expected = ui.minutes * 60_000 / INTERVAL_MS
        val most = rows.maxOfOrNull { it.sent } ?: 0
        ui = ui.copy(rows = rows, progress = (most.toFloat() / expected).coerceIn(0f, 1f), verdict = verdict(rows))
    }

    private fun verdict(rows: List<ProbeRow>): String {
        fun loss(key: String) = rows.firstOrNull { it.key == key }?.let { TargetLoss(it.sent, it.received) }
        val hostRow = rows.firstOrNull { it.key == KEY_HOST }
        return LossVerdict.verdict(loss(KEY_GATEWAY), loss(KEY_INTERNET), loss(KEY_HOST), hostRow?.host ?: "the chosen host")
    }

    fun start() {
        if (ui.running) return
        val host = HostRules.normalise(ui.host)
        if (host.isNotEmpty()) {
            val problem = HostRules.error(host)
            if (problem != null) {
                ui = ui.copy(hostError = problem)
                return
            }
        }
        val gateway = info.gateway()?.takeIf { HostRules.kind(it) != null }
        val rows = listOfNotNull(
            gateway?.let { ProbeRow(KEY_GATEWAY, "Your router (local network)", it) },
            ProbeRow(KEY_INTERNET, "Internet (Cloudflare 1.1.1.1)", INTERNET),
            host.takeIf { it.isNotEmpty() }?.let { ProbeRow(KEY_HOST, "Your host", it) },
        )
        val count = (ui.minutes * 60_000 / INTERVAL_MS).toInt()
        ui = ui.copy(host = host, hostError = null, running = true, rows = rows, progress = 0f, verdict = null, finished = false)
        val run = ++runs
        job = viewModelScope.launch {
            try {
                coroutineScope {
                    // ICMP only: a TCP handshake to a router or to 1.1.1.1 would not measure the same thing.
                    rows.forEach { row -> launch { collectPing(row.host, count, INTERVAL_MS, PingPreference.ICMP) { change -> edit(row.key, change) } } }
                }
                ui = ui.copy(finished = true, progress = 1f)
            } finally {
                if (run == runs) ui = ui.copy(running = false)
            }
        }
    }

    fun stop() {
        job?.cancel()
        if (ui.running) ui = ui.copy(running = false)
    }

    companion object {
        const val INTERVAL_MS = 500L
        const val INTERNET = "1.1.1.1"
        const val KEY_GATEWAY = "gateway"
        const val KEY_INTERNET = "internet"
        const val KEY_HOST = "host"
    }
}
