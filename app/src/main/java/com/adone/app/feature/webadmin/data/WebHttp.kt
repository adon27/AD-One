package com.adone.app.feature.webadmin.data

import com.adone.app.feature.webadmin.domain.ChunkedInputStream
import com.adone.app.feature.webadmin.domain.HeaderSet
import com.adone.app.feature.webadmin.domain.HttpHead
import com.adone.app.feature.webadmin.domain.HttpParse
import com.adone.app.feature.webadmin.domain.UrlParts
import com.adone.app.feature.webadmin.domain.WebUrls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** Milliseconds per phase of one request. [tlsMs] is -1 for plain http. Each is measured, none is estimated. */
class HttpTimings(val dnsMs: Long, val connectMs: Long, val tlsMs: Long, val firstByteMs: Long, val totalMs: Long) {
    fun line(): String = "DNS $dnsMs ms · connect $connectMs ms" + (if (tlsMs >= 0) " · TLS $tlsMs ms" else "") + " · first byte $firstByteMs ms · total $totalMs ms"
}

class HttpResponse(
    val url: String,
    val status: Int,
    val reason: String,
    val headers: HeaderSet,
    val body: ByteArray,
    /** True when the body was longer than the cap and reading stopped. */
    val truncated: Boolean,
    /** Body bytes as sent (before decompression). */
    val wireBytes: Long,
    val timings: HttpTimings,
    val ip: String,
    val tlsProtocol: String,
    val tlsCipher: String,
) {
    fun text(): String = try { String(body, HttpParse.charsetOf(headers.first("Content-Type"))) } catch (e: Exception) { String(body, Charsets.ISO_8859_1) }
    val contentType: String get() = headers.first("Content-Type").orEmpty()
}

/** One redirect that was followed. */
class Hop(val url: String, val status: Int, val location: String, val ms: Long)

enum class FailKind { BAD_URL, DNS, TIMEOUT, REFUSED, TLS, TOO_MANY_REDIRECTS, PROTOCOL, NETWORK }

sealed interface HttpResult {
    val chain: List<Hop>
    val totalMs: Long

    class Ok(val response: HttpResponse, override val chain: List<Hop>, override val totalMs: Long) : HttpResult
    /** [message] is fit to show. */
    class Failed(val kind: FailKind, val message: String, val url: String, override val chain: List<Hop>, override val totalMs: Long) : HttpResult
}

class HttpOptions(
    val method: String = "GET",
    val headers: List<Pair<String, String>> = emptyList(),
    val maxBody: Int = WebHttp.MAX_BODY,
    val connectTimeout: Int = 10_000,
    val readTimeout: Int = 15_000,
    /** Whole-request limit per hop, so a server that drips one byte at a time cannot hold a check for ever. */
    val totalTimeout: Int = 30_000,
    val followRedirects: Boolean = true,
    val maxRedirects: Int = WebHttp.MAX_REDIRECTS,
)

/**
 * A small HTTP/1.1 client on plain sockets. It exists because the tools need what `HttpsURLConnection` hides:
 * the time of each phase (DNS, connect, TLS, first byte), every redirect hop, and a look at plain-http
 * addresses (to see whether they redirect to https). Certificates are validated with the system trust store
 * and the host name is verified on every https request; the inspection-only trust manager of [TlsInspector]
 * is never used here.
 *
 * Hostile answers are bounded everywhere: head at most 64 KB, body at most the caller's cap (2 MB by default)
 * both before and after decompression, at most five redirects, per-read and whole-request timeouts.
 */
object WebHttp {
    const val MAX_BODY = 2 * 1024 * 1024
    const val MAX_REDIRECTS = 5
    /** Fixed and non-identifying: nothing about the phone or the user is sent. */
    const val USER_AGENT = "ADONE-WebAdmin/1.0"

    /** The socket currently in use, so that cancelling the coroutine can close it and unblock the read. */
    internal class Conn {
        @Volatile var socket: Socket? = null
        /** Set once the caller was cancelled; work that opens further sockets checks it first. */
        @Volatile var cancelled = false
        fun abort() { try { socket?.close() } catch (t: Throwable) { /* closing is best effort */ } }
        fun open(s: Socket) { socket = s; if (cancelled) { abort(); throw IOException("Cancelled") } }
    }

    /** Runs blocking socket work on the IO dispatcher; when the caller is cancelled the socket is closed at once. */
    internal suspend fun <T> blocking(block: (Conn) -> T): T = withContext(Dispatchers.IO) {
        val conn = Conn()
        var finished = false
        val watcher = launch { try { awaitCancellation() } finally { if (!finished) { conn.cancelled = true; conn.abort() } } }
        try { block(conn) } finally { finished = true; watcher.cancel() }
    }

    suspend fun fetch(url: String, options: HttpOptions = HttpOptions()): HttpResult = blocking { conn -> fetchBlocking(url, options, conn) }

    private fun fetchBlocking(url: String, o: HttpOptions, conn: Conn): HttpResult {
        val started = System.nanoTime()
        fun elapsed() = (System.nanoTime() - started) / 1_000_000
        val chain = ArrayList<Hop>()
        var current = WebUrls.parse(url)?.toString() ?: return HttpResult.Failed(FailKind.BAD_URL, "That is not a web address.", url, chain, 0)
        while (true) {
            val parts = WebUrls.parse(current) ?: return HttpResult.Failed(FailKind.BAD_URL, "The site redirected to an address that is not valid.", current, chain, elapsed())
            val response = try {
                once(parts, o, conn)
            } catch (t: Throwable) {
                val (kind, message) = describe(t)
                return HttpResult.Failed(kind, message, current, chain, elapsed())
            } finally {
                conn.abort()
            }
            if (o.followRedirects && HttpParse.isRedirect(response.status)) {
                val location = response.headers.first("Location").orEmpty()
                val next = WebUrls.resolve(current, location)
                // A redirect without a usable Location is shown as the answer it is.
                if (next == null) return HttpResult.Ok(response, chain, elapsed())
                chain.add(Hop(current, response.status, next, response.timings.totalMs))
                if (chain.size > o.maxRedirects) return HttpResult.Failed(FailKind.TOO_MANY_REDIRECTS, "More than ${o.maxRedirects} redirects in a row.", current, chain, elapsed())
                current = next
                continue
            }
            return HttpResult.Ok(response, chain, elapsed())
        }
    }

    fun describe(t: Throwable): Pair<FailKind, String> {
        var expired = false
        var c: Throwable? = t
        var hops = 0
        while (c != null && hops++ < 8) {
            if (c is java.security.cert.CertificateExpiredException) expired = true
            c = c.cause?.takeIf { it !== c }
        }
        return when (t) {
            is UnknownHostException -> FailKind.DNS to "The host name could not be found (DNS)."
            is SocketTimeoutException -> FailKind.TIMEOUT to "No answer in time (timed out)."
            is ConnectException -> FailKind.REFUSED to "The connection was refused."
            is SSLPeerUnverifiedException -> FailKind.TLS to "The certificate does not match the host name."
            is SSLHandshakeException -> FailKind.TLS to if (expired) "The certificate has expired." else "Secure connection failed: the certificate is not trusted, or the server and this phone share no TLS version."
            is SSLException -> FailKind.TLS to "The secure connection failed."
            is TimedOut -> FailKind.TIMEOUT to "The answer took too long to arrive."
            is IOException -> FailKind.NETWORK to "Connection problem: the server closed the connection or the network dropped."
            is OutOfMemoryError -> FailKind.PROTOCOL to "The answer was too large for this phone."
            else -> FailKind.PROTOCOL to "The answer was not valid HTTP."
        }
    }

    private class TimedOut : IOException("Deadline passed")

    /** Reads at most [limit] bytes from [source], then reports end of stream (for Content-Length bodies). */
    private class LimitedInputStream(private val source: InputStream, private var left: Long) : InputStream() {
        override fun read(): Int {
            if (left <= 0) return -1
            val b = source.read()
            if (b >= 0) left--
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val n = source.read(b, off, minOf(len.toLong(), left).toInt())
            if (n > 0) left -= n
            return n
        }
    }

    private class CountingInputStream(private val source: InputStream) : InputStream() {
        var count = 0L
        override fun read(): Int = source.read().also { if (it >= 0) count++ }
        override fun read(b: ByteArray, off: Int, len: Int): Int = source.read(b, off, len).also { if (it > 0) count += it }
    }

    private fun once(p: UrlParts, o: HttpOptions, conn: Conn): HttpResponse {
        val t0 = System.nanoTime()
        val deadline = t0 + o.totalTimeout * 1_000_000L
        fun checkDeadline() { if (System.nanoTime() > deadline) throw TimedOut() }
        fun ms(from: Long, to: Long) = (to - from) / 1_000_000

        val addresses = InetAddress.getAllByName(p.host)
        val tDns = System.nanoTime()
        var raw: Socket? = null
        var lastError: IOException? = null
        var ip = ""
        for (address in addresses.take(3)) {
            val s = Socket()
            conn.open(s)
            try {
                s.connect(InetSocketAddress(address, p.port), o.connectTimeout)
                raw = s
                ip = address.hostAddress.orEmpty()
                break
            } catch (e: IOException) {
                lastError = e
                try { s.close() } catch (ignored: IOException) { /* already failed */ }
            }
        }
        val plain = raw ?: throw (lastError ?: ConnectException("No address answered"))
        val tConnect = System.nanoTime()
        plain.soTimeout = o.readTimeout
        plain.tcpNoDelay = true

        var socket: Socket = plain
        var protocol = ""
        var cipher = ""
        var tTls = tConnect
        if (p.https) {
            val ssl = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(plain, p.host, p.port, true) as SSLSocket
            conn.socket = ssl
            val params = ssl.sslParameters
            if (!WebUrls.isIp(p.host)) {
                try { params.serverNames = listOf<javax.net.ssl.SNIServerName>(SNIHostName(p.host)) } catch (e: IllegalArgumentException) { /* a name SNI cannot carry: connect without it */ }
            }
            // The handshake itself checks the certificate against the host name ...
            params.endpointIdentificationAlgorithm = "HTTPS"
            ssl.sslParameters = params
            ssl.startHandshake()
            // ... and it is checked once more explicitly, so a platform that ignored the parameter still cannot slip through.
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(p.host, ssl.session)) throw SSLPeerUnverifiedException("Host name mismatch")
            protocol = ssl.session.protocol.orEmpty()
            cipher = ssl.session.cipherSuite.orEmpty()
            tTls = System.nanoTime()
            socket = ssl
        }

        val request = StringBuilder()
        request.append(o.method).append(' ').append(p.path).append(" HTTP/1.1\r\n")
        val defaults = listOf(
            "Host" to p.hostHeader, "User-Agent" to USER_AGENT, "Accept" to "text/html,application/xhtml+xml,*/*;q=0.8",
            "Accept-Encoding" to "gzip", "Connection" to "close",
        )
        // Header values come from this app only; line breaks are removed all the same so nothing can add a header.
        fun clean(v: String) = v.filter { it != '\r' && it != '\n' }
        defaults.filter { d -> o.headers.none { it.first.equals(d.first, true) } }.forEach { request.append(it.first).append(": ").append(clean(it.second)).append("\r\n") }
        o.headers.forEach { request.append(clean(it.first)).append(": ").append(clean(it.second)).append("\r\n") }
        request.append("\r\n")
        val output = socket.getOutputStream()
        output.write(request.toString().toByteArray(Charsets.ISO_8859_1))
        output.flush()
        val tSent = System.nanoTime()

        val input = BufferedInputStream(socket.getInputStream(), 16 * 1024)
        val firstByteAt = LongArray(1)
        val head = readHead(input, deadline, firstByteAt)
        val tFirst = firstByteAt[0]
        val headers = head.headers

        var body = ByteArray(0)
        var truncated = false
        var wire = 0L
        if (!HttpParse.hasNoBody(o.method, head.status) && o.maxBody > 0) {
            val transfer = headers.joined("Transfer-Encoding")?.lowercase().orEmpty()
            val length = headers.first("Content-Length")?.trim()?.toLongOrNull()
            val framed: InputStream = when {
                transfer.contains("chunked") -> ChunkedInputStream(input)
                length != null && length >= 0 -> LimitedInputStream(input, length)
                else -> input
            }
            // The cap applies to the bytes on the wire too, so a huge compressed body is not pulled in full.
            val counting = CountingInputStream(LimitedInputStream(framed, o.maxBody.toLong() + 1))
            val encoding = headers.first("Content-Encoding")?.trim()?.lowercase().orEmpty()
            val out = ByteArrayOutputStream(minOf(o.maxBody, 64 * 1024))
            try {
                val decoded: InputStream = when (encoding) {
                    "gzip", "x-gzip" -> GZIPInputStream(counting)
                    "deflate" -> InflaterInputStream(counting)
                    else -> counting
                }
                val chunk = ByteArray(8 * 1024)
                while (true) {
                    checkDeadline()
                    val n = decoded.read(chunk)
                    if (n < 0) break
                    val room = o.maxBody - out.size()
                    if (n > room) { out.write(chunk, 0, room); truncated = true; break }
                    out.write(chunk, 0, n)
                }
            } catch (e: TimedOut) {
                throw e
            } catch (e: IOException) {
                // A body that breaks off or is not valid gzip: the status and headers are still a real answer,
                // so keep what arrived rather than report the whole request as failed.
                if (counting.count > 0) truncated = true
            }
            if (counting.count > o.maxBody) truncated = true
            wire = counting.count
            body = out.toByteArray()
        }
        val tEnd = System.nanoTime()
        try { socket.close() } catch (e: IOException) { /* done with it */ }
        return HttpResponse(
            p.toString(), head.status, head.reason, headers, body, truncated, wire,
            HttpTimings(ms(t0, tDns), ms(tDns, tConnect), if (p.https) ms(tConnect, tTls) else -1, if (tFirst == 0L) 0 else ms(tSent, tFirst), ms(t0, tEnd)),
            ip, protocol, cipher,
        )
    }

    /**
     * Reads the status line and headers one byte at a time (so nothing of the body is consumed), skipping
     * interim 1xx answers. [firstByteAt] receives the time the first byte of the answer arrived.
     */
    private fun readHead(input: InputStream, deadline: Long, firstByteAt: LongArray): HttpHead {
        var interim = 0
        while (true) {
            val buffer = ByteArrayOutputStream(1024)
            var last = -1
            var beforeLast = -1
            while (true) {
                if (buffer.size() >= HttpParse.MAX_HEAD_BYTES) throw IOException("Response headers too large")
                if (System.nanoTime() > deadline) throw TimedOut()
                val b = input.read()
                if (b < 0) break
                if (firstByteAt[0] == 0L) firstByteAt[0] = System.nanoTime()
                buffer.write(b)
                // End of head: an empty line, written as LF LF or CR LF CR LF.
                if (b == '\n'.code && (last == '\n'.code || (last == '\r'.code && beforeLast == '\n'.code))) break
                beforeLast = last
                last = b
            }
            if (buffer.size() == 0) throw IOException("The server closed the connection without answering")
            val parsed = HttpParse.parseHead(String(buffer.toByteArray(), Charsets.ISO_8859_1)) ?: throw IllegalStateException("Not HTTP")
            // 100 Continue / 103 Early Hints come before the real answer.
            if (parsed.status in 100..199 && parsed.status != 101 && interim++ < 3) continue
            return parsed
        }
    }
}
