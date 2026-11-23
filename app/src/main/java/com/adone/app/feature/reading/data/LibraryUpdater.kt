package com.adone.app.feature.reading.data

import android.content.Context
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.reading.domain.IndexException
import com.adone.app.feature.reading.domain.LibraryMerge
import com.adone.app.feature.reading.domain.PackIndex
import com.adone.app.feature.reading.domain.PackRules
import com.adone.app.feature.reading.domain.UpdateResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URL
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException
import kotlin.coroutines.coroutineContext

/**
 * Minimal HTTPS GET for Reading Corner, built like the News tool's: HTTPS only (default port), only hosts the
 * caller allows, short timeouts and a hard size cap. A redirect is followed by hand, a few times at most, and
 * only to an address that passes the same checks, so nothing a server answers can send the request to plain
 * http or to a host nobody chose. No cookies are sent or kept (the app installs no cookie store for these
 * connections), nothing is cached, and the User-Agent is a fixed string that says nothing about this phone.
 * The answer is returned as bytes and is never executed, rendered as a page, or followed as a link.
 */
internal object ReadingHttp {
    private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 20_000

    enum class Why { OFFLINE, TIMEOUT, SERVICE }

    sealed interface Reply {
        class Ok(val bytes: ByteArray) : Reply

        /** The server answered "not there" (404 or 410). */
        object NotFound : Reply
        class Failed(val why: Why) : Reply
    }

    private sealed interface Step {
        class Done(val reply: Reply) : Step
        class Redirect(val to: String) : Step
    }

    /** Blocking; call it off the main thread. Never throws (cancellation aside, which cannot reach a blocking call). */
    fun get(url: String, maxBytes: Int, accept: String, maxRedirects: Int, hostAllowed: (String) -> Boolean): Reply {
        var current = url
        for (hop in 0..maxRedirects.coerceIn(0, 5)) {
            when (val step = once(current, maxBytes, accept, hostAllowed)) {
                is Step.Done -> return step.reply
                is Step.Redirect -> current = step.to
            }
        }
        return Reply.Failed(Why.SERVICE)
    }

    private fun failed(why: Why): Step = Step.Done(Reply.Failed(why))

    private fun once(url: String, maxBytes: Int, accept: String, hostAllowed: (String) -> Boolean): Step {
        val parsed = try { URL(url) } catch (e: Exception) { return failed(Why.SERVICE) }
        val portOk = parsed.port == -1 || parsed.port == 443
        if (parsed.protocol != "https" || !portOk || parsed.userInfo != null || !hostAllowed(parsed.host.orEmpty())) return failed(Why.SERVICE)
        var connection: HttpsURLConnection? = null
        return try {
            connection = (parsed.openConnection() as HttpsURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                useCaches = false
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", accept)
            }
            val code = connection.responseCode
            when {
                code == 404 || code == 410 -> Step.Done(Reply.NotFound)
                code in 300..399 -> {
                    val location = connection.getHeaderField("Location")
                    val target = if (location.isNullOrBlank()) null else runCatching { URL(parsed, location.trim()).toString() }.getOrNull()
                    if (target == null) failed(Why.SERVICE) else Step.Redirect(target)
                }
                code !in 200..299 -> failed(Why.SERVICE)
                // A server that says up front it will send too much is not read at all.
                connection.contentLengthLong > maxBytes -> failed(Why.SERVICE)
                else -> {
                    val bytes = readCapped(connection.inputStream, maxBytes)
                    if (bytes == null) failed(Why.SERVICE) else Step.Done(Reply.Ok(bytes))
                }
            }
        } catch (e: SocketTimeoutException) {
            failed(Why.TIMEOUT)
        } catch (e: SSLException) {
            failed(Why.SERVICE)
        } catch (e: IOException) {
            // UnknownHostException, ConnectException, "network unreachable": no usable connection.
            failed(Why.OFFLINE)
        } catch (e: SecurityException) {
            failed(Why.OFFLINE)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // A malformed header, no memory for the body: a failed request like any other.
            failed(Why.SERVICE)
        } finally {
            runCatching { connection?.disconnect() }
        }
    }

    /** Reads at most [maxBytes]; null when the body is larger. */
    private fun readCapped(stream: java.io.InputStream, maxBytes: Int): ByteArray? = stream.use { input ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > maxBytes) return null
        }
        out.toByteArray()
    }

    /** The bytes as text when they are well-formed UTF-8 (a leading byte-order mark is dropped), else null. */
    fun utf8(bytes: ByteArray): String? = try {
        val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
        if (text.startsWith('﻿')) text.substring(1) else text
    } catch (e: Exception) {
        null
    }
}

/**
 * Looks for new book packs and installs them. Used by the weekly background job and by "Check now"; the two
 * never run at the same time.
 *
 * What is requested: `index.json` from [PackIndex.BASE_URL], then only the packs that are new or newer than
 * what is in use. Nothing is sent but the request itself. A pack is installed only when its length and
 * SHA-256 are what the list said, its text is well-formed, it passes every rule of [PackRules], and it is
 * the pack the list named. Anything else is dropped without a trace on screen beyond the status line. Read
 * marks, streak and saved ideas live elsewhere and are never touched.
 */
class LibraryUpdater(context: Context) {
    private val app = context.applicationContext
    private val store = LibraryStore(app)
    private val prefs = ReadingPrefs(app)

    /** Never throws. The result is also stored, with the time, for the status line. */
    suspend fun check(): UpdateResult = running.withLock {
        val result = withContext(Dispatchers.IO) { safelyOrNull { run() } ?: UpdateResult.SERVICE }
        prefs.recordCheck(System.currentTimeMillis(), result)
        result
    }

    private suspend fun run(): UpdateResult {
        val hostAllowed: (String) -> Boolean = { it.equals(PackIndex.HOST, ignoreCase = true) }
        val indexBytes = when (val reply = ReadingHttp.get(PackIndex.BASE_URL + PackIndex.INDEX_FILE, PackIndex.MAX_INDEX_BYTES, ACCEPT, REDIRECTS, hostAllowed)) {
            is ReadingHttp.Reply.Ok -> reply.bytes
            // The library of packs is not published yet (or was taken down): that is not an error.
            ReadingHttp.Reply.NotFound -> return UpdateResult.NONE_YET
            is ReadingHttp.Reply.Failed -> return failure(reply.why)
        }
        val indexText = ReadingHttp.utf8(indexBytes) ?: return UpdateResult.UNREADABLE
        val entries = try {
            PackIndex.parse(indexText)
        } catch (e: IndexException) {
            return if (e.newerFormat) UpdateResult.NEEDS_APP_UPDATE else UpdateResult.UNREADABLE
        }
        val current = LibraryMerge.versions(store.load()?.packs.orEmpty())
        val wanted = PackIndex.wanted(entries, current).take(PackIndex.MAX_PER_RUN)
        if (wanted.isEmpty()) return UpdateResult.UP_TO_DATE

        var added = 0
        var failed = 0
        var full = false
        var lastFailure: ReadingHttp.Why? = null
        for (entry in wanted) {
            coroutineContext.ensureActive()
            val url = PackIndex.url(entry.file)
            if (url == null) { failed++; continue }
            val bytes = when (val reply = ReadingHttp.get(url, entry.bytes.coerceAtMost(PackIndex.MAX_PACK_BYTES), ACCEPT, REDIRECTS, hostAllowed)) {
                is ReadingHttp.Reply.Ok -> reply.bytes
                ReadingHttp.Reply.NotFound -> { failed++; continue }
                is ReadingHttp.Reply.Failed -> {
                    failed++; lastFailure = reply.why
                    // No connection any more: the remaining packs would fail the same way.
                    if (reply.why == ReadingHttp.Why.OFFLINE) break else continue
                }
            }
            if (!PackIndex.matches(bytes, entry)) { failed++; continue }
            val text = ReadingHttp.utf8(bytes)
            if (text == null) { failed++; continue }
            val verdict = PackRules.check(text, anyCategory = true)
            val pack = verdict.pack
            if (!verdict.ok || pack == null || !PackIndex.sameAsListed(pack, entry)) { failed++; continue }
            when (store.install(pack, text)) {
                InstallResult.DONE -> added++
                InstallResult.NO_ROOM -> { full = true; break }
                InstallResult.FAILED -> failed++
            }
            if (full) break
        }
        return when {
            full -> UpdateResult.FULL
            failed == 0 -> UpdateResult.ADDED
            added == 0 && lastFailure != null -> failure(lastFailure)
            else -> UpdateResult.PARTLY
        }
    }

    private fun failure(why: ReadingHttp.Why): UpdateResult = when (why) {
        ReadingHttp.Why.OFFLINE -> UpdateResult.OFFLINE
        ReadingHttp.Why.TIMEOUT -> UpdateResult.TIMEOUT
        ReadingHttp.Why.SERVICE -> UpdateResult.SERVICE
    }

    companion object {
        private const val ACCEPT = "application/json, text/plain;q=0.9, */*;q=0.5"

        /** Same host only (see the host check); two hops is more than the service ever uses. */
        private const val REDIRECTS = 2
        private val running = Mutex()
    }
}
