package com.adone.app.feature.webadmin

import com.adone.app.feature.webadmin.data.FailKind
import com.adone.app.feature.webadmin.data.HttpOptions
import com.adone.app.feature.webadmin.data.HttpResult
import com.adone.app.feature.webadmin.data.WebHttp
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.zip.GZIPOutputStream

/**
 * The socket HTTP client against a tiny server on the loopback address: real bytes on a real connection,
 * including the answers a hostile or broken server gives. No internet is needed.
 */
class WebHttpLoopbackTest {
    private lateinit var server: ServerSocket
    private lateinit var thread: Thread
    private val requests = java.util.Collections.synchronizedList(ArrayList<String>())

    /** Path to the raw bytes to send back. A null answer closes the connection without a word. */
    @Volatile private var handler: (String) -> ByteArray? = { null }

    private val base: String get() = "http://127.0.0.1:${server.localPort}"

    @Before fun start() {
        server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread = Thread {
            while (!server.isClosed) {
                val socket: Socket = try { server.accept() } catch (e: Exception) { break }
                try {
                    socket.soTimeout = 5000
                    val input = socket.getInputStream()
                    val head = StringBuilder()
                    while (!head.endsWith("\r\n\r\n")) {
                        val b = input.read()
                        if (b < 0) break
                        head.append(b.toChar())
                    }
                    requests.add(head.toString())
                    val path = head.lineSequence().firstOrNull()?.split(' ')?.getOrNull(1) ?: "/"
                    val answer = handler(path)
                    if (answer != null) { socket.getOutputStream().write(answer); socket.getOutputStream().flush() }
                } catch (e: Exception) {
                    // the client went away: that is part of what is being tested
                } finally {
                    try { socket.close() } catch (e: Exception) { /* closed */ }
                }
            }
        }.apply { isDaemon = true; start() }
    }

    @After fun stop() { server.close() }

    private fun response(status: String, headers: List<String>, body: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(("HTTP/1.1 $status\r\n" + headers.joinToString("") { "$it\r\n" } + "\r\n").toByteArray(Charsets.ISO_8859_1))
        out.write(body)
        return out.toByteArray()
    }

    private fun plain(status: String, body: String, vararg headers: String) = response(status, headers.toList() + "Content-Length: ${body.toByteArray().size}", body.toByteArray())

    private fun gzip(text: String): ByteArray = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(text.toByteArray()) } }.toByteArray()

    private fun fetch(path: String, options: HttpOptions = HttpOptions()): HttpResult = runBlocking { WebHttp.fetch(base + path, options) }

    @Test fun plainAnswerWithTimings() {
        handler = { plain("200 OK", "<h1>hello</h1>", "Content-Type: text/html; charset=utf-8", "X-Test: one", "X-Test: two") }
        val r = fetch("/page?x=1") as HttpResult.Ok
        assertEquals(200, r.response.status); assertEquals("OK", r.response.reason); assertEquals("<h1>hello</h1>", r.response.text())
        assertEquals(listOf("one", "two"), r.response.headers.values("x-test")); assertFalse(r.response.truncated); assertTrue(r.chain.isEmpty())
        assertEquals("$base/page?x=1", r.response.url); assertEquals("127.0.0.1", r.response.ip); assertEquals("", r.response.tlsProtocol)
        val t = r.response.timings
        assertEquals("plain http has no TLS phase", -1L, t.tlsMs)
        assertTrue(t.dnsMs >= 0 && t.connectMs >= 0 && t.firstByteMs >= 0 && t.totalMs >= t.connectMs)
        val sent = requests.single()
        assertTrue(sent.startsWith("GET /page?x=1 HTTP/1.1\r\n")); assertTrue(sent.contains("\r\nHost: 127.0.0.1:${server.localPort}\r\n"))
        assertTrue(sent.contains("\r\nUser-Agent: ${WebHttp.USER_AGENT}\r\n")); assertTrue(sent.contains("\r\nConnection: close\r\n")); assertTrue(sent.contains("\r\nAccept-Encoding: gzip\r\n"))
    }

    @Test fun chunkedAndCompressedBody() {
        val zipped = gzip("hello world, ".repeat(500))
        val half = zipped.size / 2
        val body = ByteArrayOutputStream().apply {
            write((Integer.toHexString(half) + "\r\n").toByteArray()); write(zipped, 0, half); write("\r\n".toByteArray())
            write((Integer.toHexString(zipped.size - half) + ";note=x\r\n").toByteArray()); write(zipped, half, zipped.size - half); write("\r\n0\r\n\r\n".toByteArray())
        }.toByteArray()
        handler = { response("200 OK", listOf("Transfer-Encoding: chunked", "Content-Encoding: gzip", "Content-Type: text/plain"), body) }
        val r = fetch("/z") as HttpResult.Ok
        assertEquals("hello world, ".repeat(500), r.response.text())
        assertEquals(zipped.size.toLong(), r.response.wireBytes); assertFalse(r.response.truncated)
    }

    @Test fun bodyWithoutLengthIsReadUntilTheServerCloses() {
        handler = { response("200 OK", listOf("Content-Type: text/plain"), "until close".toByteArray()) }
        assertEquals("until close", (fetch("/") as HttpResult.Ok).response.text())
    }

    @Test fun redirectsAreFollowedByHandAndEveryHopIsKept() {
        handler = { path ->
            when (path) {
                "/a" -> plain("301 Moved Permanently", "", "Location: /b")
                "/b" -> plain("302 Found", "", "Location: $base/c?done=1")
                else -> plain("200 OK", "arrived")
            }
        }
        val r = fetch("/a") as HttpResult.Ok
        assertEquals("arrived", r.response.text()); assertEquals("$base/c?done=1", r.response.url)
        assertEquals(listOf(301, 302), r.chain.map { it.status }); assertEquals(listOf("$base/a", "$base/b"), r.chain.map { it.url }); assertEquals("$base/b", r.chain[0].location)
        val notFollowed = fetch("/a", HttpOptions(followRedirects = false)) as HttpResult.Ok
        assertEquals(301, notFollowed.response.status); assertEquals("/b", notFollowed.response.headers.first("Location")); assertTrue(notFollowed.chain.isEmpty())
    }

    @Test fun endlessRedirectsStopAfterFive() {
        var n = 0
        handler = { plain("302 Found", "", "Location: /again${n++}") }
        val r = fetch("/start") as HttpResult.Failed
        assertEquals(FailKind.TOO_MANY_REDIRECTS, r.kind); assertEquals(WebHttp.MAX_REDIRECTS + 1, r.chain.size); assertEquals(WebHttp.MAX_REDIRECTS + 1, requests.size)
    }

    @Test fun redirectToSomethingThatIsNotAWebAddressIsShownAsTheAnswer() {
        handler = { plain("302 Found", "", "Location: javascript:alert(1)") }
        val r = fetch("/") as HttpResult.Ok
        assertEquals(302, r.response.status); assertTrue(r.chain.isEmpty())
    }

    @Test fun hugeBodyIsCutAtTheCap() {
        handler = { response("200 OK", listOf("Content-Length: 500000"), ByteArray(500_000) { 'a'.code.toByte() }) }
        val r = fetch("/big", HttpOptions(maxBody = 1000)) as HttpResult.Ok
        assertEquals(1000, r.response.body.size); assertTrue(r.response.truncated)
        val none = fetch("/big", HttpOptions(maxBody = 0)) as HttpResult.Ok
        assertEquals(0, none.response.body.size); assertEquals(200, none.response.status)
    }

    @Test fun compressedBombIsCutAtTheCapAfterDecoding() {
        val bomb = gzip("0".repeat(5_000_000))
        handler = { response("200 OK", listOf("Content-Encoding: gzip", "Content-Length: ${bomb.size}"), bomb) }
        val r = fetch("/bomb", HttpOptions(maxBody = 50_000)) as HttpResult.Ok
        assertEquals(50_000, r.response.body.size); assertTrue(r.response.truncated)
    }

    @Test fun headRequestHasNoBody() {
        handler = { response("200 OK", listOf("Content-Length: 1234", "Content-Type: text/html"), ByteArray(0)) }
        val r = fetch("/", HttpOptions(method = "HEAD")) as HttpResult.Ok
        assertEquals(200, r.response.status); assertEquals(0, r.response.body.size); assertTrue(requests.single().startsWith("HEAD / HTTP/1.1"))
    }

    @Test fun interimAnswersAreSkipped() {
        handler = { "HTTP/1.1 103 Early Hints\r\nLink: </s.css>; rel=preload\r\n\r\n".toByteArray() + plain("200 OK", "real") }
        val r = fetch("/") as HttpResult.Ok
        assertEquals(200, r.response.status); assertEquals("real", r.response.text())
    }

    @Test fun brokenAnswersFailCleanly() {
        handler = { "SSH-2.0-OpenSSH_9.6\r\n".toByteArray() }
        assertEquals(FailKind.PROTOCOL, (fetch("/") as HttpResult.Failed).kind)
        handler = { null }
        assertEquals(FailKind.NETWORK, (fetch("/") as HttpResult.Failed).kind)
        handler = { ("HTTP/1.1 200 OK\r\n" + "X-Pad: ${"p".repeat(1000)}\r\n".repeat(200)).toByteArray() }
        assertTrue("an endless header block is refused", fetch("/") is HttpResult.Failed)
        // Broken framing after a valid head: the status is still reported, with whatever body arrived.
        handler = { response("200 OK", listOf("Transfer-Encoding: chunked"), "zz\r\nnot hex\r\n".toByteArray()) }
        assertEquals(200, (fetch("/") as HttpResult.Ok).response.status)
        handler = { response("200 OK", listOf("Content-Encoding: gzip", "Content-Length: 9"), "not gzip!".toByteArray()) }
        val notGzip = fetch("/") as HttpResult.Ok
        assertEquals(200, notGzip.response.status); assertEquals(0, notGzip.response.body.size)
        handler = { response("200 OK", listOf("Content-Length: 100"), "short".toByteArray()) }
        assertEquals("short", (fetch("/") as HttpResult.Ok).response.text())
    }

    @Test fun slowServerHitsTheTimeout() {
        handler = { Thread.sleep(1500); plain("200 OK", "late") }
        val r = fetch("/", HttpOptions(readTimeout = 300, totalTimeout = 1000)) as HttpResult.Failed
        assertEquals(FailKind.TIMEOUT, r.kind)
    }

    @Test fun refusedConnectionAndBadAddresses() {
        val closed = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val refused = runBlocking { WebHttp.fetch("http://127.0.0.1:$closed/") } as HttpResult.Failed
        assertTrue(refused.kind == FailKind.REFUSED || refused.kind == FailKind.TIMEOUT || refused.kind == FailKind.NETWORK)
        assertEquals(FailKind.BAD_URL, (runBlocking { WebHttp.fetch("ftp://example.com/") } as HttpResult.Failed).kind)
        assertEquals(FailKind.BAD_URL, (runBlocking { WebHttp.fetch("not a url") } as HttpResult.Failed).kind)
    }

    @Test fun requestLineCannotBeSplitByTheAddress() {
        handler = { plain("200 OK", "ok") }
        fetch("/a%0d%0aX-Injected:%201")
        assertFalse(requests.single().contains("\r\nX-Injected"))
        requests.clear()
        runBlocking { WebHttp.fetch("$base/x", HttpOptions(headers = listOf("X-A" to "1\r\nX-Injected: 1"))) }
        assertFalse(requests.single().contains("\r\nX-Injected"))
    }
}
