package com.adone.app.feature.aichat.engine

import android.content.Context
import com.adone.app.core.ai.AiCompleter
import com.adone.app.core.ai.AiEngine
import com.adone.app.core.ai.AiResult
import com.adone.app.core.ai.AiTask
import com.adone.app.feature.aichat.data.ModelFiles
import com.adone.app.feature.aichat.domain.ModelRouting
import com.adone.app.feature.aichat.domain.WireMessage

/**
 * The on-device implementation behind [AiEngine], for other features (summaries, titles). It only ever uses
 * downloaded models: it never falls back to an online provider, so no feature can send data off the phone
 * through it.
 */
class AiChatEngine(context: Context) : AiCompleter {
    private val app = context.applicationContext

    private fun modelFor(task: AiTask) = ModelRouting.forTask(task == AiTask.QUICK, ModelFiles.installed(app))

    override fun isAvailable(task: AiTask): Boolean = LocalLlm.available && modelFor(task) != null

    override suspend fun complete(task: AiTask, prompt: String, maxTokens: Int): AiResult {
        if (!LocalLlm.available) return AiResult.Unavailable("On-device AI is not included in this build of AD ONE yet.")
        val model = modelFor(task) ?: return AiResult.Unavailable(AiEngine.NOT_INSTALLED)
        val out = StringBuilder()
        var failure: String? = null
        LocalLlm.get(app).generate(
            model,
            system = "You are a careful assistant. Follow the instruction exactly and answer only with the result.",
            history = listOf(WireMessage("user", prompt.take(16_000))),
            thinking = false,
            params = GenParams(maxTokens = maxTokens, temperature = 0.3f),
        ).collect { e ->
            when (e) {
                is LocalEvent.Piece -> out.append(e.answer)
                is LocalEvent.Failed -> failure = e.message
                else -> Unit
            }
        }
        return failure?.let { AiResult.Failed(it) } ?: AiResult.Ok(out.toString().trim())
    }

    companion object {
        /** Call once from the Application: registers this engine with [AiEngine]. Cheap; loads nothing. */
        fun install(context: Context) {
            AiEngine.register(AiChatEngine(context))
        }
    }
}
