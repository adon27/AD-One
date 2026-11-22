package com.adone.app.feature.nettools.data

import com.adone.app.feature.nettools.domain.SpeedServer
import com.adone.app.feature.nettools.domain.SpeedUrls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.Random
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.HttpsURLConnection

/** A reading of the running byte counters. The last one of a transfer has [done] set. */
data class TransferTick(
    val elapsedMs: Long, val downBytes: Long, val upBytes: Long,
    val done: Boolean = false, val capReached: Boolean = false, val error: String? = null,
)

/**
 * The transfers behind the speed test: several parallel HTTPS streams whose bytes are counted as they pass.
 *
 * Only two kinds of host are ever contacted: Cloudflare's public speed test, or the one server the user typed.
 * Each request is checked against that host, redirects are not followed, and compression is switched off
 * (a compressed stream of test data would count bytes that never crossed the line).
 */
object SpeedEngine {
    const val DOWN_STREAMS = 4
    const val UP_STREAMS = 3
    private const val DOWN_CHUNK = 25_000_000L
    private const val UP_CHUNK = 8_000_000L
    private const val TICK_MS = 200L

    private fun open(url: String, host: String): HttpsURLConnection {
        val parsed = URL(url)
        require(parsed.protocol == "https" && parsed.host.equals(host, ignoreCase = true)) { "Unexpected speed test address" }
        return (parsed.openConnection() as HttpsURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 8_000
            readTimeout = 10_000
            useCaches = false
            setRequestProperty("User-Agent", "ADONE")
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("Cache-Control", "no-store")
        }
    }

    /**
     * Round-trip time of [samples] tiny requests on one kept-alive connection, in ms (null = that request failed).
     * One extra request goes first and is thrown away: it carries the TLS handshake.
     */
    suspend fun latency(server: SpeedServer, samples: Int): List<Double?> = withContext(Dispatchers.IO) {
        val host = SpeedUrls.host(server)
        val out = ArrayList<Double?>()
        val nonce = System.nanoTime()
        for (i in 0..samples) {
            ensureActive()
            val began = System.nanoTime()
            val ms: Double? = try {
                val c = open(SpeedUrls.ping(server, nonce + i), host)
                c.requestMethod = "GET"
                val code = c.responseCode
                // The body is read to the end and the stream closed (not disconnect()), so the connection is reused.
                (if (code in 200..299) c.inputStream else c.errorStream)?.use { s -> val b = ByteArray(1024); var n = 0; while (n < 64 && s.read(b) >= 0) n++ }
                if (code in 200..299) (System.nanoTime() - began) / 1e6 else null
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                null
            }
            if (i > 0) out.add(ms)
            if (i == 0 && ms == null) {
                // Not even the first request got through: the remaining ones would only wait for their timeouts.
                repeat(samples) { out.add(null) }
                break
            }
        }
        out
    }

    /**
     * Runs [downStreams] download and [upStreams] upload streams for [durationMs] or until [capBytes] have been
     * transferred, whichever comes first, and reports the byte counters every 200 ms.
     * Cancelling the collection closes every connection at once.
     */
    fun transfer(server: SpeedServer, downStreams: Int, upStreams: Int, durationMs: Long, capBytes: Long): Flow<TransferTick> = channelFlow {
        val host = SpeedUrls.host(server)
        val down = AtomicLong()
        val up = AtomicLong()
        val succeeded = AtomicInteger()
        val failed = AtomicInteger()
        val stop = AtomicBoolean(false)
        val live: MutableSet<HttpURLConnection> = Collections.newSetFromMap(ConcurrentHashMap<HttpURLConnection, Boolean>())
        val nonce = AtomicLong(System.nanoTime())
        val streams = downStreams + upStreams
        if (streams <= 0 || capBytes <= 0) {
            send(TransferTick(0, 0, 0, done = true, capReached = capBytes <= 0))
            return@channelFlow
        }

        suspend fun worker(upload: Boolean) {
            val payload = if (upload) ByteArray(64 * 1024).also { Random().nextBytes(it) } else ByteArray(0)
            val buffer = ByteArray(64 * 1024)
            while (!stop.get()) {
                var c: HttpsURLConnection? = null
                var ok = false
                try {
                    if (upload) {
                        c = open(SpeedUrls.up(server, nonce.incrementAndGet()), host)
                        live.add(c)
                        c.requestMethod = "POST"
                        c.doOutput = true
                        c.setRequestProperty("Content-Type", "application/octet-stream")
                        c.setFixedLengthStreamingMode(UP_CHUNK)
                        c.outputStream.use { o ->
                            var sent = 0L
                            while (!stop.get() && sent < UP_CHUNK) {
                                val n = minOf(payload.size.toLong(), UP_CHUNK - sent).toInt()
                                o.write(payload, 0, n)
                                sent += n
                                up.addAndGet(n.toLong())
                            }
                        }
                        ok = !stop.get() && c.responseCode in 200..299
                    } else {
                        c = open(SpeedUrls.down(server, DOWN_CHUNK, nonce.incrementAndGet()), host)
                        live.add(c)
                        c.requestMethod = "GET"
                        if (c.responseCode in 200..299) {
                            c.inputStream.use { s ->
                                while (!stop.get()) {
                                    val n = s.read(buffer)
                                    if (n < 0) break
                                    down.addAndGet(n.toLong())
                                    ok = true
                                }
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    // A dropped stream is expected when the test stops; otherwise it is counted and the stream retried.
                } finally {
                    val used = c
                    if (used != null) { live.remove(used); runCatching { used.disconnect() } }
                }
                if (stop.get()) break
                if (ok) succeeded.incrementAndGet() else { failed.incrementAndGet(); delay(400) }
            }
        }

        val workers = List(downStreams) { launch(Dispatchers.IO) { worker(false) } } + List(upStreams) { launch(Dispatchers.IO) { worker(true) } }
        val started = System.nanoTime()
        var error: String? = null
        var capReached = false
        try {
            while (true) {
                delay(TICK_MS)
                val elapsed = (System.nanoTime() - started) / 1_000_000
                val d = down.get()
                val u = up.get()
                if (elapsed >= durationMs) break
                if (d + u >= capBytes) { capReached = true; break }
                // Every stream has failed several times and not one byte moved: there is no point in waiting out the duration.
                if (d + u == 0L && succeeded.get() == 0 && failed.get() >= streams * 3) {
                    error = "The speed test server could not be reached, or it refused the test."
                    break
                }
                send(TransferTick(elapsed, d, u))
            }
        } finally {
            stop.set(true)
            // Closing the sockets is what unblocks streams waiting in read() or write().
            live.toList().forEach { runCatching { it.disconnect() } }
            workers.forEach { it.cancel() }
        }
        send(TransferTick((System.nanoTime() - started) / 1_000_000, down.get(), up.get(), done = true, capReached = capReached, error = error))
    }.flowOn(Dispatchers.Default)
}
