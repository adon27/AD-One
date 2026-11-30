package com.adone.app.feature.aichat.data

import com.adone.app.BuildConfig
import com.adone.app.feature.aichat.domain.BaseUrlCheck
import com.adone.app.feature.aichat.domain.BaseUrls
import com.adone.app.feature.aichat.domain.ChatError
import com.adone.app.feature.aichat.domain.OpenAiJson
import com.adone.app.feature.aichat.domain.SseEvent
import com.adone.app.feature.aichat.domain.SseParser
import com.adone.app.feature.aichat.domain.WireMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

sealed interface OnlineEvent {
    data class Delta(val content: String, val reasoning: String) : OnlineEvent
    data class Done(val finishReason: String?, val truncated: Boolean) : OnlineEvent
    data class Failed(val error: ChatError) : OnlineEvent
}

sealed interface TestResult {
    /** [models] is empty when the provider does not list models and a 1-token request was used instead. */
    data class Ok(val models: List<String>) : TestResult
    data class Failed(val error: ChatError) : TestResult
}

/**
 * The only code in the feature that talks to the internet, and only when the user chose Online mode and sends
 * a message (or taps "Test connection"). Built like the News tool's client, with these rules:
 *  - HTTPS only (plain http only to localhost in debug builds), checked before every request;
 *  - redirects are never followed, so the API key is only ever sent to the address the user typed;
 *  - no cookies, no caches; a fixed User-Agent that says nothing about the phone (Public AI requires one);
 *  - timeouts, and caps on everything read: [MAX_STREAM_CHARS] for a streamed answer, [MAX_BODY_BYTES] otherwise;
 *  - the key is never logged and never part of an error; provider error bodies are read, capped and discarded;
 *  - cancelling the collecting coroutine disconnects the socket at once (Stop, leaving the screen).
 */
class OnlineClient {
    companion object {
        val USER_AGENT = com.adone.app.core.util.AppAgent.USER_AGENT
        const val MAX_STREAM_CHARS = 400_000
        const val MAX_BODY_BYTES = 2 * 1024 * 1024
        private const val CONNECT_TIMEOUT = 15_000
        private const val READ_TIMEOUT = 90_000
    }

    private fun base(raw: String): String? = (BaseUrls.check(raw, allowLocalHttp = BuildConfig.DEBUG) as? BaseUrlCheck.Ok)?.url

    private fun open(url: String, key: String, method: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.instanceFollowRedirects = false
        c.connectTimeout = CONNECT_TIMEOUT
        c.readTimeout = READ_TIMEOUT
        c.useCaches = false
        c.setRequestProperty("User-Agent", USER_AGENT)
        c.setRequestProperty("Accept", if (method == "POST") "text/event-stream, application/json" else "application/json")
        c.setRequestProperty("Authorization", "Bearer $key")
        return c
    }

    private fun mapThrowable(t: Throwable): ChatError = when (t) {
        is SocketTimeoutException -> ChatError.TIMEOUT
        is javax.net.ssl.SSLException -> ChatError.SERVER
        is IOException -> ChatError.OFFLINE
        is SecurityException -> ChatError.OFFLINE
        else -> ChatError.BAD_RESPONSE
    }

    /** Streams one answer. Emits deltas, then exactly one [OnlineEvent.Done] or [OnlineEvent.Failed]. */
    fun stream(baseUrl: String, key: String, model: String, messages: List<WireMessage>, temperature: Double, maxTokens: Int): Flow<OnlineEvent> = flow {
        val base = base(baseUrl)
        when {
            base == null -> { emit(OnlineEvent.Failed(ChatError.INSECURE)); return@flow }
            key.isBlank() -> { emit(OnlineEvent.Failed(ChatError.NO_KEY)); return@flow }
            model.isBlank() -> { emit(OnlineEvent.Failed(ChatError.NO_MODEL)); return@flow }
        }
        val body = OpenAiJson.request(model, messages, temperature, maxTokens, stream = true).toByteArray(Charsets.UTF_8)
        var connection: HttpURLConnection? = null
        val job = currentCoroutineContext().job
        val handle = job.invokeOnCompletion { runCatching { connection?.disconnect() } }
        try {
            val c = open(BaseUrls.chatUrl(base!!), key, "POST")
            connection = c
            c.doOutput = true
            c.setFixedLengthStreamingMode(body.size)
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.outputStream.use { it.write(body) }
            val code = c.responseCode
            val status = ChatError.forStatus(code) ?: if (code in 300..399) ChatError.NOT_FOUND else null
            if (status != null) {
                runCatching { c.errorStream?.let { drain(it) } }
                emit(OnlineEvent.Failed(status)); return@flow
            }
            val parser = SseParser()
            var total = 0
            var sawEvent = false
            var finish: String? = null
            InputStreamReader(c.inputStream, Charsets.UTF_8).use { reader ->
                val buf = CharArray(4096)
                loop@ while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = reader.read(buf)
                    val events: List<SseEvent> = if (n < 0) parser.finish() else parser.feed(String(buf, 0, n))
                    for (e in events) {
                        if (e.isDone) { emit(OnlineEvent.Done(finish, false)); return@flow }
                        val d = OpenAiJson.delta(e.data) ?: continue
                        sawEvent = true
                        if (d.error != null) { emit(OnlineEvent.Failed(ChatError.SERVER)); return@flow }
                        if (d.content.isNotEmpty() || d.reasoning.isNotEmpty()) {
                            total += d.content.length + d.reasoning.length
                            if (total > MAX_STREAM_CHARS) { emit(OnlineEvent.Done(finish, true)); return@flow }
                            emit(OnlineEvent.Delta(d.content, d.reasoning))
                        }
                        if (d.finishReason != null) finish = d.finishReason
                    }
                    if (n < 0) break@loop
                }
            }
            // The stream ended without [DONE]: fine when the server sent a finish reason, else it was cut off.
            emit(if (sawEvent && finish != null) OnlineEvent.Done(finish, false) else if (sawEvent) OnlineEvent.Done(null, false) else OnlineEvent.Failed(ChatError.BAD_RESPONSE))
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            emit(OnlineEvent.Failed(mapThrowable(t)))
        } finally {
            handle.dispose()
            runCatching { connection?.disconnect() }
        }
    }.flowOn(Dispatchers.IO)

    /** Lists models (`GET {base}/models`) when [listsModels], else sends a 1-token request. */
    suspend fun test(baseUrl: String, key: String, model: String, listsModels: Boolean): TestResult = withContext(Dispatchers.IO) {
        val base = base(baseUrl) ?: return@withContext TestResult.Failed(ChatError.INSECURE)
        if (key.isBlank()) return@withContext TestResult.Failed(ChatError.NO_KEY)
        var connection: HttpURLConnection? = null
        try {
            if (listsModels) {
                val c = open(BaseUrls.modelsUrl(base), key, "GET").also { connection = it }
                val code = c.responseCode
                ChatError.forStatus(code)?.let { runCatching { c.errorStream?.let(::drain) }; return@withContext TestResult.Failed(it) }
                if (code !in 200..299) return@withContext TestResult.Failed(ChatError.NOT_FOUND)
                val bytes = readCapped(c.inputStream) ?: return@withContext TestResult.Failed(ChatError.TOO_LARGE)
                val models = OpenAiJson.models(String(bytes, Charsets.UTF_8)) ?: return@withContext TestResult.Failed(ChatError.BAD_RESPONSE)
                TestResult.Ok(models)
            } else {
                if (model.isBlank()) return@withContext TestResult.Failed(ChatError.NO_MODEL)
                val body = OpenAiJson.request(model, listOf(WireMessage("user", "Hi")), 0.0, 1, stream = false).toByteArray(Charsets.UTF_8)
                val c = open(BaseUrls.chatUrl(base), key, "POST").also { connection = it }
                c.doOutput = true
                c.setFixedLengthStreamingMode(body.size)
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.setRequestProperty("Accept", "application/json")
                c.outputStream.use { it.write(body) }
                val code = c.responseCode
                ChatError.forStatus(code)?.let { runCatching { c.errorStream?.let(::drain) }; return@withContext TestResult.Failed(it) }
                if (code !in 200..299) return@withContext TestResult.Failed(ChatError.NOT_FOUND)
                val bytes = readCapped(c.inputStream) ?: return@withContext TestResult.Failed(ChatError.TOO_LARGE)
                if (OpenAiJson.completionText(String(bytes, Charsets.UTF_8)) == null) TestResult.Failed(ChatError.BAD_RESPONSE) else TestResult.Ok(emptyList())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            TestResult.Failed(mapThrowable(t))
        } finally {
            runCatching { connection?.disconnect() }
        }
    }

    private fun drain(stream: InputStream) {
        stream.use { s -> val buf = ByteArray(4096); var total = 0; while (total < 64 * 1024) { val n = s.read(buf); if (n < 0) break; total += n } }
    }

    private fun readCapped(stream: InputStream): ByteArray? = stream.use { input ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > MAX_BODY_BYTES) return null
        }
        out.toByteArray()
    }
}
