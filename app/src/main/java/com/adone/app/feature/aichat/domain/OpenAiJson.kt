package com.adone.app.feature.aichat.domain

import com.adone.app.core.util.JsonGuard
import org.json.JSONArray
import org.json.JSONObject

/** Why a request to an online provider failed, in words the screen can show. Never contains the key. */
enum class ChatError(val message: String) {
    BAD_KEY("The provider did not accept the API key. Check the key in the online setup."),
    FORBIDDEN("This key is not allowed to use that model. Check your plan or the model id."),
    NOT_FOUND("The provider does not know this address or model. Check the base URL and the model id."),
    BAD_REQUEST("The provider refused the request. Try a smaller max tokens value or another model."),
    RATE_LIMITED("Too many requests or your usage limit is reached. Wait a moment and try again."),
    SERVER("The provider has a problem right now. Try again later."),
    OFFLINE("You are offline. Online mode needs an internet connection."),
    TIMEOUT("The provider took too long to answer. Try again."),
    TOO_LARGE("The answer was larger than AD ONE accepts and was cut off."),
    BAD_RESPONSE("The provider sent an answer AD ONE could not read."),
    INSECURE("Only https:// addresses are allowed."),
    NO_KEY("Add your API key in the online setup first."),
    NO_MODEL("Enter the model id in the online setup first."),
    ;

    companion object {
        fun forStatus(code: Int): ChatError? = when (code) {
            in 200..299 -> null
            401 -> BAD_KEY
            402, 403 -> FORBIDDEN
            404 -> NOT_FOUND
            408 -> TIMEOUT
            413 -> BAD_REQUEST
            429 -> RATE_LIMITED
            in 400..499 -> BAD_REQUEST
            else -> SERVER
        }
    }
}

/** A message as sent to the provider. [role] is "system", "user" or "assistant". */
data class WireMessage(val role: String, val content: String)

/** One parsed streaming chunk. All parts are optional. */
data class StreamDelta(
    val content: String = "",
    /** `reasoning_content` or `reasoning`, which some servers fill for thinking models. */
    val reasoning: String = "",
    val finishReason: String? = null,
    /** An `error` object inside the stream (some servers report failures that way). */
    val error: String? = null,
)

/**
 * JSON for the OpenAI-compatible Chat Completions API. Pure Kotlin + org.json, unit tested.
 * Nothing user-facing is taken from provider error bodies (they could echo anything); only status codes are mapped.
 */
object OpenAiJson {
    const val MAX_MODELS = 500

    fun request(model: String, messages: List<WireMessage>, temperature: Double, maxTokens: Int, stream: Boolean): String {
        val arr = JSONArray()
        for (m in messages) arr.put(JSONObject().put("role", m.role).put("content", m.content))
        val o = JSONObject()
            .put("model", model)
            .put("messages", arr)
            .put("temperature", temperature.coerceIn(0.0, 2.0))
            .put("max_tokens", maxTokens.coerceIn(1, ChatDefaults.MAX_TOKENS_LIMIT))
            .put("stream", stream)
        return o.toString()
    }

    /** Parses one `data:` payload of a stream. Null when it is not a chunk this client understands. */
    fun delta(data: String): StreamDelta? {
        val o = obj(data) ?: return null
        o.optJSONObject("error")?.let { e -> return StreamDelta(error = e.optString("type").ifBlank { "error" }.take(80)) }
        val choices = o.optJSONArray("choices") ?: return null
        if (choices.length() == 0) return StreamDelta()
        val c = choices.optJSONObject(0) ?: return null
        val d = c.optJSONObject("delta") ?: c.optJSONObject("message")
        val finish = if (c.isNull("finish_reason")) null else c.optString("finish_reason").ifBlank { null }
        return StreamDelta(
            content = d?.let { str(it, "content") }.orEmpty(),
            reasoning = d?.let { str(it, "reasoning_content").ifEmpty { str(it, "reasoning") } }.orEmpty(),
            finishReason = finish,
        )
    }

    /** The text of a non-streaming answer, or null. */
    fun completionText(body: String): String? {
        val o = obj(body) ?: return null
        val c = o.optJSONArray("choices")?.optJSONObject(0) ?: return null
        return c.optJSONObject("message")?.let { str(it, "content") }
    }

    /** Model ids from `GET /models` (`{"data":[{"id":…}]}`), sorted, capped. Null when the body is not that. */
    fun models(body: String): List<String>? {
        val o = obj(body) ?: return null
        val arr = o.optJSONArray("data") ?: return null
        val out = LinkedHashSet<String>()
        for (i in 0 until minOf(arr.length(), MAX_MODELS)) {
            val id = arr.optJSONObject(i)?.optString("id").orEmpty().trim()
            if (id.isNotEmpty() && id.length <= 200 && id.none { it.isISOControl() }) out += id
        }
        return out.sortedWith(String.CASE_INSENSITIVE_ORDER)
    }

    private fun str(o: JSONObject, key: String): String = if (o.isNull(key)) "" else (o.opt(key) as? String).orEmpty()

    private fun obj(text: String): JSONObject? = try {
        if (text.isBlank() || JsonGuard.tooDeep(text, 32)) null else JSONObject(text)
    } catch (e: Exception) {
        null
    } catch (e: StackOverflowError) {
        null
    }
}
