package com.adone.app.feature.aichat.domain

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction

/**
 * Turns the raw bytes of generated tokens into text. A token is a piece of UTF-8 that may end in the middle of
 * a character (Malayalam, Devanagari and emoji take 3 or 4 bytes and are often split over two or three tokens),
 * so the incomplete tail is kept until the next token completes it. Invalid bytes become U+FFFD; nothing throws.
 */
class Utf8Assembler {
    private var pending = ByteArray(0)
    private val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPLACE)
        .onUnmappableCharacter(CodingErrorAction.REPLACE)

    fun feed(bytes: ByteArray): String {
        if (bytes.isEmpty() && pending.isEmpty()) return ""
        val all = if (pending.isEmpty()) bytes else pending + bytes
        val cut = completeLength(all)
        pending = all.copyOfRange(cut, all.size)
        return decode(all, cut)
    }

    /** End of the stream: whatever is left is decoded (an incomplete character becomes U+FFFD). */
    fun finish(): String {
        val rest = pending
        pending = ByteArray(0)
        return decode(rest, rest.size)
    }

    private fun decode(bytes: ByteArray, length: Int): String {
        if (length == 0) return ""
        decoder.reset()
        val out = CharBuffer.allocate(length * 2 + 4)
        decoder.decode(ByteBuffer.wrap(bytes, 0, length), out, true)
        decoder.flush(out)
        out.flip()
        return out.toString()
    }

    companion object {
        /** Length of the prefix of [b] that does not end inside a multi-byte character. */
        fun completeLength(b: ByteArray): Int {
            val n = b.size
            // Look back at most 3 bytes for the lead byte of the last character.
            var i = n - 1
            var back = 0
            while (i >= 0 && back < 4) {
                val v = b[i].toInt() and 0xFF
                if (v and 0xC0 != 0x80) {
                    val need = when {
                        v and 0x80 == 0 -> 1
                        v and 0xE0 == 0xC0 -> 2
                        v and 0xF0 == 0xE0 -> 3
                        v and 0xF8 == 0xF0 -> 4
                        else -> 1 // invalid lead byte: let the decoder replace it
                    }
                    return if (n - i < need) i else n
                }
                i--; back++
            }
            return n // only continuation bytes: invalid, decode (and replace) them now
        }
    }
}

/** Text that came out of the model, split into the visible answer and the thinking part. */
data class StreamPiece(val answer: String = "", val thoughts: String = "", val stop: Boolean = false)

/**
 * Splits generated text at the chat template's control strings: the end of the assistant turn (or the start
 * of another turn) stops the answer; the inner-thought markers switch between thinking and answer text; any
 * other control string is dropped. A control string split over two tokens is found because the end of the
 * text that could still be the start of one is held back until the next piece arrives.
 */
class TurnScanner(private val tokens: ApertusTokens) {
    private enum class Action { STOP, THINK_OPEN, THINK_CLOSE, DROP }

    private val markers: List<Pair<String, Action>> = buildList {
        add(tokens.endAssistant to Action.STOP)
        add(tokens.user to Action.STOP)
        add(tokens.system to Action.STOP)
        add(tokens.developer to Action.STOP)
        add(tokens.inner to Action.THINK_OPEN)
        add(tokens.outer to Action.THINK_CLOSE)
        add(tokens.assistant to Action.DROP)
        for (t in tokens.others) add(t to Action.DROP)
        add("</s>" to Action.STOP)
        add("<s>" to Action.DROP)
    }.filter { it.first.isNotEmpty() }.distinctBy { it.first }

    private val held = StringBuilder()
    private var thinking = false
    private var stopped = false

    fun feed(text: String): StreamPiece {
        if (stopped) return StreamPiece(stop = true)
        held.append(text)
        val answer = StringBuilder()
        val thoughts = StringBuilder()
        while (true) {
            var bestAt = -1
            var best: Pair<String, Action>? = null
            for (m in markers) {
                val at = held.indexOf(m.first)
                if (at >= 0 && (bestAt < 0 || at < bestAt)) { bestAt = at; best = m }
            }
            if (best == null) break
            (if (thinking) thoughts else answer).append(held, 0, bestAt)
            held.delete(0, bestAt + best.first.length)
            when (best.second) {
                Action.STOP -> { stopped = true; held.setLength(0); return StreamPiece(answer.toString(), thoughts.toString(), true) }
                Action.THINK_OPEN -> thinking = true
                Action.THINK_CLOSE -> thinking = false
                Action.DROP -> Unit
            }
        }
        val keep = partialMarkerLength()
        (if (thinking) thoughts else answer).append(held, 0, held.length - keep)
        held.delete(0, held.length - keep)
        return StreamPiece(answer.toString(), thoughts.toString(), false)
    }

    /** End of generation: held-back text that never became a marker is real text. */
    fun finish(): StreamPiece {
        if (stopped) return StreamPiece(stop = true)
        val rest = held.toString()
        held.setLength(0)
        return if (thinking) StreamPiece(thoughts = rest) else StreamPiece(answer = rest)
    }

    private fun partialMarkerLength(): Int {
        var keep = 0
        for ((m, _) in markers) {
            val max = minOf(m.length - 1, held.length)
            for (len in max downTo 1) {
                if (len <= keep) break
                if (held.regionMatches(held.length - len, m, 0, len)) { keep = len; break }
            }
        }
        return keep
    }

    private fun StringBuilder.regionMatches(start: Int, other: String, otherStart: Int, len: Int): Boolean {
        for (k in 0 until len) if (this[start + k] != other[otherStart + k]) return false
        return true
    }
}

/** The control strings of an Apertus chat template. The GGUF's own template says which strings it uses. */
data class ApertusTokens(
    val system: String = "<|system_start|>",
    val endSystem: String = "<|system_end|>",
    val developer: String = "<|developer_start|>",
    val endDeveloper: String = "<|developer_end|>",
    val user: String = "<|user_start|>",
    val endUser: String = "<|user_end|>",
    val assistant: String = "<|assistant_start|>",
    val endAssistant: String = "<|assistant_end|>",
    val inner: String = "<|inner_prefix|>",
    val outer: String = "<|inner_suffix|>",
    /** Further control strings the template defines (tool calls, images); dropped from output. */
    val others: List<String> = emptyList(),
)

/**
 * Builds the prompt for an Apertus model by hand. llama.cpp's built-in template list (used by
 * `llama_chat_apply_template`) does not include Apertus at b12653, so the format is reproduced from the
 * model's published Jinja template:
 *
 *   {system}SYSTEM{end_system}{developer}Deliberation: disabled\nTool Capabilities: disabled{end_developer}
 *   {user}TEXT{end_user}{assistant}REPLY{end_assistant}…{user}TEXT{end_user}{assistant}
 *
 * The BOS token is added by the tokenizer. The template's control strings are read from the GGUF's
 * `tokenizer.chat_template` (`{%- set user_token = '<|user_start|>' -%}`), because the small v1.1 models
 * name them `<SPECIAL_65>` and so on.
 */
object ApertusPrompt {
    private val SET_TOKEN = Regex("""set\s+(\w+?)_token\s*=\s*'([^'\n]{1,40})'""")
    private val CONTROL = Regex("""<\|[A-Za-z0-9_]{1,40}\|>|<SPECIAL_\d{1,4}>|</?s>""")

    fun tokensFrom(template: String?): ApertusTokens {
        if (template.isNullOrBlank()) return ApertusTokens()
        val found = HashMap<String, String>()
        for (m in SET_TOKEN.findAll(template)) found.putIfAbsent(m.groupValues[1], m.groupValues[2])
        val d = ApertusTokens()
        val known = setOf("system", "end_system", "developer", "end_developer", "user", "end_user", "assistant", "end_assistant", "inner", "outer")
        return ApertusTokens(
            system = found["system"] ?: d.system,
            endSystem = found["end_system"] ?: d.endSystem,
            developer = found["developer"] ?: d.developer,
            endDeveloper = found["end_developer"] ?: d.endDeveloper,
            user = found["user"] ?: d.user,
            endUser = found["end_user"] ?: d.endUser,
            assistant = found["assistant"] ?: d.assistant,
            endAssistant = found["end_assistant"] ?: d.endAssistant,
            inner = found["inner"] ?: d.inner,
            outer = found["outer"] ?: d.outer,
            others = found.filterKeys { it !in known }.values.distinct(),
        )
    }

    /**
     * Removes anything that looks like a control string from text typed by the user or stored in a chat, so
     * text can never open or close a turn (the prompt is tokenised with special-token parsing on).
     */
    fun clean(text: String, t: ApertusTokens): String {
        var s = CONTROL.replace(text, "")
        for (c in listOf(t.system, t.endSystem, t.developer, t.endDeveloper, t.user, t.endUser, t.assistant, t.endAssistant, t.inner, t.outer) + t.others) {
            if (c.isNotEmpty()) s = s.replace(c, "")
        }
        return s
    }

    fun format(system: String, history: List<WireMessage>, thinking: Boolean, t: ApertusTokens): String {
        val sb = StringBuilder()
        sb.append(t.system).append(clean(system.ifBlank { ChatDefaults.SYSTEM_PROMPT }, t)).append(t.endSystem)
        sb.append(t.developer).append("Deliberation: ").append(if (thinking) "enabled" else "disabled").append('\n')
            .append("Tool Capabilities: disabled").append(t.endDeveloper)
        for (m in history) {
            when (m.role) {
                "user" -> sb.append(t.user).append(clean(m.content, t)).append(t.endUser)
                "assistant" -> sb.append(t.assistant).append(clean(m.content, t)).append(t.endAssistant)
            }
        }
        sb.append(t.assistant)
        return sb.toString()
    }
}
