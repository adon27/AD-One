package com.adone.app.feature.aichat.domain

/** One Server-Sent Event: the joined `data:` lines and the `event:` name ("" when none). */
data class SseEvent(val data: String, val event: String = "") {
    val isDone: Boolean get() = data.trim() == "[DONE]"
}

/**
 * Incremental Server-Sent Events parser (the WHATWG rules the OpenAI-style APIs use).
 *
 * Text is fed in whatever pieces the network delivers: a piece may end in the middle of a line, or hold several
 * events. Lines end with LF, CRLF or CR (a CR at the very end of a piece waits for the next piece, in case an LF
 * follows). An event is dispatched at a blank line. Lines starting with ":" are comments (keep-alives) and are
 * ignored, as are fields this client does not use (`id`, `retry`) and lines without a known field name.
 *
 * Caps: a single line or event longer than [maxEventChars] is dropped (counted in [dropped]) instead of growing
 * without bound. Pure Kotlin; never throws.
 */
class SseParser(private val maxEventChars: Int = 256 * 1024) {
    private val line = StringBuilder()
    private val data = StringBuilder()
    private var event = ""
    private var hasData = false
    private var pendingCr = false
    private var lineTooLong = false
    private var eventTooLong = false

    /** Lines or events thrown away because they were over the cap. */
    var dropped = 0
        private set

    fun feed(chunk: CharSequence): List<SseEvent> {
        val out = ArrayList<SseEvent>(2)
        for (c in chunk) {
            if (pendingCr) {
                pendingCr = false
                if (c == '\n') continue // the LF of a CRLF already handled at the CR
            }
            when (c) {
                '\n' -> endLine(out)
                '\r' -> { endLine(out); pendingCr = true }
                else -> if (!lineTooLong) {
                    if (line.length >= maxEventChars) { lineTooLong = true; line.setLength(0) } else line.append(c)
                }
            }
        }
        return out
    }

    /** End of stream: a last event without its blank line is still delivered (lenient, like browsers are not). */
    fun finish(): List<SseEvent> {
        val out = ArrayList<SseEvent>(1)
        if (line.isNotEmpty() || lineTooLong) endLine(out)
        dispatch(out)
        return out
    }

    private fun endLine(out: MutableList<SseEvent>) {
        if (lineTooLong) {
            lineTooLong = false
            dropped++
            line.setLength(0)
            return
        }
        if (line.isEmpty()) {
            dispatch(out)
            return
        }
        val text = line.toString()
        line.setLength(0)
        if (text.startsWith(':')) return
        val colon = text.indexOf(':')
        val field = if (colon < 0) text else text.substring(0, colon)
        var value = if (colon < 0) "" else text.substring(colon + 1)
        if (value.startsWith(' ')) value = value.substring(1)
        when (field) {
            "data" -> {
                if (eventTooLong) return
                if (data.length + value.length + 1 > maxEventChars) {
                    eventTooLong = true
                    data.setLength(0)
                    return
                }
                if (hasData) data.append('\n')
                data.append(value)
                hasData = true
            }
            "event" -> event = value.take(64)
            else -> Unit
        }
    }

    private fun dispatch(out: MutableList<SseEvent>) {
        if (eventTooLong) {
            dropped++
        } else if (hasData) {
            out += SseEvent(data.toString(), event)
        }
        data.setLength(0)
        hasData = false
        eventTooLong = false
        event = ""
    }
}
