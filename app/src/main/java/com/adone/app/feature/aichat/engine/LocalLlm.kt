package com.adone.app.feature.aichat.engine

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.adone.app.feature.aichat.data.ModelFiles
import com.adone.app.feature.aichat.domain.ApertusPrompt
import com.adone.app.feature.aichat.domain.ApertusTokens
import com.adone.app.feature.aichat.domain.ModelEntry
import com.adone.app.feature.aichat.domain.PromptFit
import com.adone.app.feature.aichat.domain.TurnScanner
import com.adone.app.feature.aichat.domain.Utf8Assembler
import com.adone.app.feature.aichat.domain.WireMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/** What a local generation reports, in order: [Loading] (only when a model has to be loaded), pieces, then one end. */
sealed interface LocalEvent {
    data object Loading : LocalEvent
    data class Piece(val answer: String, val thoughts: String) : LocalEvent
    /** [stopped] is true when the user stopped it; [limit] when it reached the token limit. */
    data class Done(val stopped: Boolean, val limit: Boolean) : LocalEvent
    data class Failed(val message: String) : LocalEvent
}

data class GenParams(
    val maxTokens: Int,
    val temperature: Float,
    val topP: Float = 0.9f,
    val minP: Float = 0.05f,
    val repeatPenalty: Float = 1.1f,
)

/**
 * The on-device model. One model is loaded at a time, on one dedicated worker thread (llama.cpp contexts are not
 * thread-safe), and every native call happens there.
 *
 *  - [generate] is a cold Flow: collecting it loads the model if needed and streams the answer. Cancelling the
 *    collector (Stop, leaving the screen) stops generation within one token, or during prompt processing.
 *  - The model is unloaded 5 minutes after the app goes to the background, and at once when Android reports
 *    memory pressure ([ComponentCallbacks2.onTrimMemory]) and nothing is being generated.
 *  - Nothing here touches the network. Prompts and answers are never logged.
 */
class LocalLlm private constructor(private val app: Context) {
    companion object {
        const val IDLE_UNLOAD_MS = 5 * 60 * 1000L
        const val MAX_CONTEXT = 4096

        @Volatile private var instance: LocalLlm? = null

        fun get(context: Context): LocalLlm = instance ?: synchronized(this) {
            instance ?: LocalLlm(context.applicationContext).also { it.install(); instance = it }
        }

        val available: Boolean get() = LlamaNative.available

        fun friendly(t: Throwable): String = when {
            t is OutOfMemoryError -> "There is not enough free memory for this model. Close other apps, or use the Mini model."
            t.message == "load_failed" -> "The model could not be loaded. The file may be damaged or made for a newer engine. Delete it and download again, or try the other model."
            t.message == "context_failed" -> "There is not enough free memory to start the model. Close other apps, or use the Mini model."
            t.message == "missing" -> "The model file is missing. Download it again in Models."
            t.message == "prompt_too_long" -> "This chat is too long for the model. Start a new chat."
            t.message == "decode_failed" -> "The model stopped with an error. Try again."
            else -> "The on-device model stopped with an error. Try again."
        }
    }

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "adone-llm").apply { isDaemon = true } }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Mutex()

    private var handle = 0L
    private var loadedId: String? = null
    private var tokens = ApertusTokens()
    private var nCtx = MAX_CONTEXT

    @Volatile private var busy = false
    /** Counts generations, so a late stop request from a finished one never stops the next. */
    private val runs = java.util.concurrent.atomic.AtomicInteger()
    private var idleJob: Job? = null

    private val _loaded = MutableStateFlow<String?>(null)
    /** Id of the model in memory, or null. */
    val loaded: StateFlow<String?> = _loaded

    private fun install() {
        // Lifecycle observers must be added on the main thread; get() may be called from any thread.
        scope.launch(Dispatchers.Main.immediate) {
            try {
                ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
                    override fun onStart(owner: LifecycleOwner) { idleJob?.cancel(); idleJob = null }
                    override fun onStop(owner: LifecycleOwner) {
                        idleJob?.cancel()
                        idleJob = scope.launch { delay(IDLE_UNLOAD_MS); unload() }
                    }
                })
            } catch (t: Throwable) { /* no process lifecycle: the model stays until memory pressure or an explicit unload */ }
        }
        app.registerComponentCallbacks(object : ComponentCallbacks2 {
            @Suppress("DEPRECATION")
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) {
                    if (!busy) scope.launch { unload() }
                }
            }
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
            @Deprecated("Deprecated in Java")
            override fun onLowMemory() { if (!busy) scope.launch { unload() } }
        })
    }

    private fun threads(): Int = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 6)

    /** Must run on [worker] with [lock] held. */
    private fun ensureLoaded(e: ModelEntry) {
        if (handle != 0L && loadedId == e.id) return
        freeLocked()
        val file = ModelFiles.file(app, e)
        if (!file.isFile) throw IllegalStateException("missing")
        val ctx = minOf(e.contextLength, MAX_CONTEXT)
        handle = LlamaNative.nativeLoad(file.absolutePath, ctx, threads())
        loadedId = e.id
        nCtx = ctx
        tokens = ApertusPrompt.tokensFrom(runCatching { LlamaNative.nativeChatTemplate(handle) }.getOrNull())
        _loaded.value = e.id
    }

    private fun freeLocked() {
        if (handle != 0L) {
            runCatching { LlamaNative.nativeFree(handle) }
            handle = 0L
            loadedId = null
            _loaded.value = null
        }
    }

    /** Frees the model's memory. Waits for a running generation to end first. */
    suspend fun unload() {
        if (!LlamaNative.available) return
        withContext(worker) { lock.withLock { freeLocked() } }
    }

    /**
     * Streams an answer from [model] for [history] (user and assistant turns, oldest first, the last one the
     * new user message). The prompt is built with the model's own control strings and trimmed to fit.
     */
    fun generate(model: ModelEntry, system: String, history: List<WireMessage>, thinking: Boolean, params: GenParams): Flow<LocalEvent> = channelFlow {
        if (!LlamaNative.available) {
            send(LocalEvent.Failed("On-device AI is not included in this build of AD ONE yet."))
            return@channelFlow
        }
        // Stops native work as soon as this flow is cancelled (the worker thread itself cannot be interrupted).
        val myRun = runs.incrementAndGet()
        var finished = false
        val watcher = launch {
            try { awaitCancellation() } finally { if (!finished && runs.get() == myRun) LlamaNative.nativeStop() }
        }
        try {
            withContext(worker) {
                lock.withLock {
                    busy = true
                    try {
                        if (handle == 0L || loadedId != model.id) {
                            send(LocalEvent.Loading)
                            ensureLoaded(model)
                        }
                        val count = { text: String -> LlamaNative.nativeCountTokens(handle, text.toByteArray(Charsets.UTF_8)) }
                        val wanted = params.maxTokens.coerceAtLeast(16)
                        val prompt = PromptFit.fit(system, history, thinking, tokens, nCtx, minOf(wanted, nCtx / 2), count)
                            ?: throw IllegalStateException("prompt_too_long")
                        val budget = PromptFit.answerBudget(nCtx, count(prompt), wanted)
                        val utf8 = Utf8Assembler()
                        val scanner = TurnScanner(tokens)
                        var ended = false
                        val producer = this@channelFlow
                        val n = LlamaNative.nativeGenerate(
                            handle, prompt.toByteArray(Charsets.UTF_8), budget,
                            params.temperature, params.topP, params.minP, params.repeatPenalty, (System.nanoTime() and 0x7FFFFFFF).toInt(),
                        ) { piece ->
                            if (!producer.isActive) return@nativeGenerate false
                            val p = scanner.feed(utf8.feed(piece))
                            if (p.answer.isNotEmpty() || p.thoughts.isNotEmpty()) producer.trySend(LocalEvent.Piece(p.answer, p.thoughts))
                            if (p.stop) { ended = true; false } else true
                        }
                        if (!ended) {
                            val tail = scanner.feed(utf8.finish())
                            val rest = scanner.finish()
                            val answer = tail.answer + rest.answer
                            val thoughts = tail.thoughts + rest.thoughts
                            if (answer.isNotEmpty() || thoughts.isNotEmpty()) send(LocalEvent.Piece(answer, thoughts))
                        }
                        val stopped = !producer.isActive
                        send(LocalEvent.Done(stopped = stopped, limit = !ended && !stopped && n >= budget))
                    } finally {
                        busy = false
                    }
                }
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            // A failed load leaves nothing half-loaded behind.
            if (t.message == "load_failed" || t is OutOfMemoryError) runCatching { withContext(worker) { lock.withLock { freeLocked() } } }
            send(LocalEvent.Failed(friendly(t)))
        } finally {
            finished = true
            watcher.cancel()
        }
    }.buffer(Channel.UNLIMITED)
}
