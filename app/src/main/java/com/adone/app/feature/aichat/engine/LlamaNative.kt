package com.adone.app.feature.aichat.engine

import androidx.annotation.Keep

/**
 * Receives generated tokens from native code, on the engine's worker thread.
 * [piece] is the raw UTF-8 of one token (it may end inside a character). Return false to stop generating.
 */
@Keep // called from native code by name: R8 must not rename it
fun interface TokenCallback {
    @Keep
    fun onToken(piece: ByteArray): Boolean
}

/**
 * The JNI surface of `libadone_llm.so` (app/src/main/cpp/adone_llm.cpp, built on llama.cpp b12653).
 * Every function may only be called from [LocalLlm]'s single worker thread, except [nativeStop].
 *
 * Failures come back as Java exceptions, never as a crash: IllegalStateException with a short code in the
 * message ("load_failed", "context_failed", "decode_failed", "prompt_too_long", "bad_handle"), or
 * OutOfMemoryError when an allocation failed.
 *
 * Text goes in as UTF-8 byte arrays (JNI's own string conversion uses "modified UTF-8", which mangles emoji).
 */
@Keep
internal object LlamaNative {
    /** False when the native library is not part of this build (the native build is not set up yet). */
    val available: Boolean by lazy {
        try {
            System.loadLibrary("adone_llm")
            nativeInit()
            true
        } catch (t: Throwable) {
            false
        }
    }

    @JvmStatic external fun nativeInit()

    /** Returns a handle (never 0). The model file is memory-mapped where the system allows it. */
    @JvmStatic external fun nativeLoad(path: String, nCtx: Int, nThreads: Int): Long

    /** The GGUF's `tokenizer.chat_template`, or null. */
    @JvmStatic external fun nativeChatTemplate(handle: Long): String?

    /** "key=value" lines: arch, desc, size, params, ctx_train, n_ctx. */
    @JvmStatic external fun nativeInfo(handle: Long): String

    /** Number of tokens [utf8] becomes, with the BOS token the model adds and control strings parsed. */
    @JvmStatic external fun nativeCountTokens(handle: Long, utf8: ByteArray): Int

    /**
     * Generates an answer for the already formatted [prompt]. Blocks until done, stopped or failed.
     * Returns the number of tokens generated. The KV cache is cleared first, so each call is independent.
     */
    @JvmStatic external fun nativeGenerate(
        handle: Long,
        prompt: ByteArray,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        minP: Float,
        repeatPenalty: Float,
        seed: Int,
        callback: TokenCallback,
    ): Int

    /** Asks a running [nativeGenerate] (prompt processing included) to stop soon. Safe from any thread. */
    @JvmStatic external fun nativeStop()

    @JvmStatic external fun nativeFree(handle: Long)
}
