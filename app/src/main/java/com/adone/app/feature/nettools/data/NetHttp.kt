package com.adone.app.feature.nettools.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException

internal data class HttpReply(val code: Int, val body: String, val host: String, val ms: Long)

internal sealed interface HttpOutcome {
    data class Ok(val reply: HttpReply) : HttpOutcome
    data class Failed(val message: String) : HttpOutcome
}

/**
 * The one HTTPS GET used by the lookup tools (DNS, WHOIS, public IP). Same rules as the weather feature:
 * HTTPS only, short timeouts, a response size cap, a fixed User-Agent instead of Android's default (which
 * names the phone model and build), and no cookies or other identifying headers.
 *
 * Redirects are never followed automatically. A caller may allow a number of them ([redirects]); each hop is
 * then checked here to still be https. Only WHOIS needs that: rdap.org answers with a redirect to whichever
 * registry is responsible for the name.
 */
internal object NetHttp {
    const val OFFLINE = "You are offline, or this network blocks the service."
    const val TIMEOUT = "The service took too long to answer. Try again."
    const val RATE_LIMITED = "Too many requests right now. Wait a minute and try again."
    const val SERVICE = "The service is not available right now. Try again later."
    const val SECURE = "A secure connection could not be made."
    const val TOO_LARGE = "The answer was larger than expected."

    suspend fun get(url: String, accept: String = "application/json", maxBytes: Int = 512 * 1024, redirects: Int = 0): HttpOutcome =
        withContext(Dispatchers.IO) { fetch(url, accept, maxBytes, redirects.coerceIn(0, 5)) }

    private fun fetch(url: String, accept: String, maxBytes: Int, redirects: Int): HttpOutcome {
        var current = try { URL(url) } catch (e: Exception) { return HttpOutcome.Failed(SERVICE) }
        val started = System.nanoTime()
        for (hop in 0..redirects) {
            if (current.protocol != "https" || current.host.isNullOrEmpty()) return HttpOutcome.Failed(SERVICE)
            var connection: HttpsURLConnection? = null
            try {
                connection = (current.openConnection() as HttpsURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                    connectTimeout = 10_000
                    readTimeout = 15_000
                    useCaches = false
                    setRequestProperty("User-Agent", "ADONE")
                    setRequestProperty("Accept", accept)
                }
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location")
                    if (hop >= redirects || location.isNullOrBlank() || location.length > 2000) return HttpOutcome.Failed(SERVICE)
                    current = URL(current, location)
                    continue
                }
                if (code == 429) return HttpOutcome.Failed(RATE_LIMITED)
                // Error answers often explain themselves in a small body (RDAP's "not found" does), so the caller gets it.
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val body = if (stream == null) "" else readCapped(stream, maxBytes) ?: return HttpOutcome.Failed(TOO_LARGE)
                return HttpOutcome.Ok(HttpReply(code, body, current.host, (System.nanoTime() - started) / 1_000_000))
            } catch (e: SocketTimeoutException) {
                return HttpOutcome.Failed(TIMEOUT)
            } catch (e: SSLException) {
                return HttpOutcome.Failed(SECURE)
            } catch (e: IOException) {
                // UnknownHostException, ConnectException, "network unreachable": no usable connection.
                return HttpOutcome.Failed(OFFLINE)
            } catch (e: SecurityException) {
                return HttpOutcome.Failed(OFFLINE)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // A malformed header, a redirect to nonsense, no memory for the body: a failed request like any other.
                return HttpOutcome.Failed(SERVICE)
            } finally {
                runCatching { connection?.disconnect() }
            }
        }
        return HttpOutcome.Failed(SERVICE)
    }

    /** Reads at most [max] bytes; null when the body is larger. */
    private fun readCapped(stream: InputStream, max: Int): String? = stream.use { input ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > max) return null
        }
        out.toString(Charsets.UTF_8.name())
    }
}
