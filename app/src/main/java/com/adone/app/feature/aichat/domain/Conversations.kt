package com.adone.app.feature.aichat.domain

import com.adone.app.core.util.JsonSafe
import org.json.JSONArray
import org.json.JSONObject

object ChatDefaults {
    const val SYSTEM_PROMPT =
        "You are a helpful, honest assistant. Answer clearly and briefly. " +
            "If you are not sure about something, say so instead of guessing. " +
            "If a question is unclear, ask a short follow-up question."
    const val TEMPERATURE = 0.7
    const val MAX_TOKENS = 512
    const val MAX_TOKENS_LIMIT = 4096

    const val MAX_CONVERSATIONS = 300
    const val MAX_MESSAGES = 400
    const val MAX_MESSAGE_CHARS = 32_000
    const val MAX_SYSTEM_CHARS = 4_000
    const val MAX_TITLE = 80
    const val MAX_INPUT_CHARS = 8_000
}

enum class Role(val wire: String) {
    USER("user"), ASSISTANT("assistant");

    companion object {
        fun of(s: String?): Role? = entries.firstOrNull { it.wire == s }
    }
}

/** Where a conversation's answers come from. */
enum class Engine(val key: String, val label: String) {
    LOCAL("local", "On this phone"), ONLINE("online", "Online provider");

    companion object {
        fun of(s: String?): Engine = entries.firstOrNull { it.key == s } ?: LOCAL
    }
}

data class ChatMessage(
    val role: Role,
    val text: String,
    val at: Long,
    /** Thinking text shown folded above the answer (thinking mode only). */
    val thoughts: String = "",
    /** Set when the answer failed or was stopped part way; shown under the message. */
    val error: String? = null,
)

data class Conversation(
    val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val engine: Engine = Engine.LOCAL,
    val systemPrompt: String = ChatDefaults.SYSTEM_PROMPT,
    val temperature: Double = ChatDefaults.TEMPERATURE,
    val maxTokens: Int = ChatDefaults.MAX_TOKENS,
    val thinking: Boolean = false,
    val messages: List<ChatMessage> = emptyList(),
)

object ConversationRules {
    /** Title from the first user message: first line, trimmed, at most [ChatDefaults.MAX_TITLE] characters. */
    fun titleFrom(text: String): String {
        val line = text.trim().lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        val clean = line.filter { !it.isISOControl() }.replace(Regex("\\s+"), " ")
        return when {
            clean.isEmpty() -> "New chat"
            clean.length <= ChatDefaults.MAX_TITLE -> clean
            else -> clean.take(ChatDefaults.MAX_TITLE - 1).trimEnd() + "…"
        }
    }

    fun newConversation(id: String, now: Long, engine: Engine) = Conversation(id, "New chat", now, now, engine)

    fun sorted(all: List<Conversation>) = all.sortedByDescending { it.updatedAt }

    /** Case-insensitive search over titles only (message text is never searched from outside the feature). */
    fun search(all: List<Conversation>, query: String, limit: Int): List<Conversation> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return sorted(all).filter { it.title.contains(q, ignoreCase = true) }.take(limit)
    }

    /** Validated settings; out-of-range values are brought back into range. */
    fun clampTemperature(v: Double) = if (v.isNaN()) ChatDefaults.TEMPERATURE else v.coerceIn(0.0, 2.0)
    fun clampMaxTokens(v: Int) = v.coerceIn(16, ChatDefaults.MAX_TOKENS_LIMIT)
}

/**
 * The store's file: `{"version":1,"conversations":[…]}`. Decoding is defensive: an unreadable file gives
 * null (the store then sets it aside); a single bad conversation or message is skipped.
 */
object ConversationJson {
    const val VERSION = 1

    fun encode(all: List<Conversation>): String {
        val arr = JSONArray()
        for (c in all) {
            val msgs = JSONArray()
            for (m in c.messages) {
                val o = JSONObject().put("r", m.role.wire).put("t", m.text).put("at", m.at)
                if (m.thoughts.isNotEmpty()) o.put("th", m.thoughts)
                if (m.error != null) o.put("e", m.error)
                msgs.put(o)
            }
            arr.put(
                JSONObject()
                    .put("id", c.id).put("title", c.title)
                    .put("created", c.createdAt).put("updated", c.updatedAt)
                    .put("engine", c.engine.key).put("system", c.systemPrompt)
                    .put("temp", c.temperature).put("max", c.maxTokens).put("think", c.thinking)
                    .put("messages", msgs),
            )
        }
        return JSONObject().put("version", VERSION).put("conversations", arr).toString()
    }

    fun decode(text: String): List<Conversation>? {
        val root = JsonSafe.obj(text) ?: return null
        if (root.optInt("version", -1) != VERSION) return null
        val arr = root.optJSONArray("conversations") ?: return null
        val out = ArrayList<Conversation>()
        val seen = HashSet<String>()
        for (i in 0 until arr.length()) {
            if (out.size >= ChatDefaults.MAX_CONVERSATIONS) break
            val o = arr.optJSONObject(i) ?: continue
            val c = conversation(o) ?: continue
            if (seen.add(c.id)) out += c
        }
        return out
    }

    private fun conversation(o: JSONObject): Conversation? {
        val id = JsonSafe.id(o.optString("id", "")) ?: return null
        val created = o.optLong("created", 0).coerceAtLeast(0)
        val msgs = ArrayList<ChatMessage>()
        val a = o.optJSONArray("messages")
        if (a != null) {
            for (i in 0 until a.length()) {
                if (msgs.size >= ChatDefaults.MAX_MESSAGES) break
                val m = a.optJSONObject(i) ?: continue
                val role = Role.of(m.optString("r")) ?: continue
                msgs += ChatMessage(
                    role = role,
                    text = JsonSafe.text(m, "t", ChatDefaults.MAX_MESSAGE_CHARS),
                    at = m.optLong("at", 0).coerceAtLeast(0),
                    thoughts = JsonSafe.text(m, "th", ChatDefaults.MAX_MESSAGE_CHARS),
                    error = if (m.has("e") && !m.isNull("e")) JsonSafe.line(m, "e", 300) else null,
                )
            }
        }
        val temp = o.optDouble("temp", ChatDefaults.TEMPERATURE)
        return Conversation(
            id = id,
            title = JsonSafe.line(o, "title", ChatDefaults.MAX_TITLE).ifEmpty { "New chat" },
            createdAt = created,
            updatedAt = o.optLong("updated", created).coerceAtLeast(0),
            engine = Engine.of(o.optString("engine")),
            systemPrompt = if (o.has("system")) JsonSafe.text(o, "system", ChatDefaults.MAX_SYSTEM_CHARS) else ChatDefaults.SYSTEM_PROMPT,
            temperature = ConversationRules.clampTemperature(temp),
            maxTokens = ConversationRules.clampMaxTokens(o.optInt("max", ChatDefaults.MAX_TOKENS)),
            thinking = o.optBoolean("think", false),
            messages = msgs,
        )
    }
}
