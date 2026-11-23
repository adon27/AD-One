package com.adone.app.core.ai

import kotlinx.coroutines.CancellationException

/**
 * A small, app-wide door to the on-device language model, so any feature can ask for a summary or a short
 * rewrite without importing the AI chat feature (same idea as [com.adone.app.core.hub.Hub]).
 *
 * The AI chat feature installs the one implementation at start; until then, or when no model is downloaded,
 * every call answers [AiResult.Unavailable]. Nothing here ever sends data off the phone: the implementation
 * registered by the chat feature only uses downloaded models for these calls.
 */
enum class AiTask {
    /** Short, fast work (a one-line summary, a title): the small model when it is there, else the main one. */
    QUICK,

    /** Heavier work (a longer summary, a rewrite): the main model when it is there, else the small one. */
    MAIN,
}

sealed interface AiResult {
    data class Ok(val text: String) : AiResult

    /** No model is downloaded, the device cannot run one, or the engine is not installed. [reason] is fit to show. */
    data class Unavailable(val reason: String) : AiResult

    /** The model failed while working. [message] is fit to show. */
    data class Failed(val message: String) : AiResult
}

/** What the chat feature implements. Must not throw for ordinary reasons. */
interface AiCompleter {
    /** True when [task] can run right now (a usable model is downloaded). Cheap; no model is loaded. */
    fun isAvailable(task: AiTask): Boolean

    /**
     * Runs [prompt] as a single user message and returns the whole answer.
     * Cancelling the calling coroutine stops the generation.
     */
    suspend fun complete(task: AiTask, prompt: String, maxTokens: Int): AiResult
}

object AiEngine {
    const val NOT_INSTALLED = "On-device AI is not set up. Open Apertus AI to download a model."

    @Volatile
    private var impl: AiCompleter? = null

    /** Registering again replaces the earlier implementation. */
    fun register(completer: AiCompleter) {
        impl = completer
    }

    /** For tests. */
    fun clear() {
        impl = null
    }

    fun isAvailable(task: AiTask): Boolean = try {
        impl?.isAvailable(task) == true
    } catch (t: Throwable) {
        false
    }

    suspend fun complete(task: AiTask, prompt: String, maxTokens: Int = 256): AiResult {
        val engine = impl ?: return AiResult.Unavailable(NOT_INSTALLED)
        return try {
            engine.complete(task, prompt, maxTokens.coerceIn(1, 4096))
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            AiResult.Failed("The on-device model could not answer. Please try again.")
        }
    }
}
