package com.adone.app.feature.aichat.domain

/** A block of an answer, as the chat view draws it. */
sealed interface MdBlock {
    data class Paragraph(val text: String) : MdBlock
    data class Heading(val text: String, val level: Int) : MdBlock
    /** [ordered] lists keep the numbers the model wrote in [markers]. */
    data class ListBlock(val items: List<String>, val ordered: Boolean, val markers: List<String>) : MdBlock
    /** [closed] is false while a streamed answer is still inside the fence. */
    data class Code(val code: String, val language: String, val closed: Boolean) : MdBlock
}

/** Inline emphasis inside a paragraph or list item. */
data class MdSpan(val text: String, val bold: Boolean = false, val code: Boolean = false)

/**
 * A deliberately small Markdown subset, enough for chat answers: paragraphs, `#` headings, `-`/`*`/`+` and
 * `1.` lists, fenced code blocks (``` or ~~~, with an optional language), and inline `**bold**` and `` `code` ``.
 * Everything else is shown as plain text. Never throws; works on partial (still streaming) text.
 */
object MarkdownLite {
    private val BULLET = Regex("^\\s{0,3}[-*+]\\s+(.*)$")
    private val NUMBER = Regex("^\\s{0,3}(\\d{1,4})[.)]\\s+(.*)$")
    private val HEADING = Regex("^\\s{0,3}(#{1,6})\\s+(.*?)\\s*#*\\s*$")
    private val FENCE = Regex("^\\s{0,3}(```|~~~)\\s*([A-Za-z0-9_+.#-]{0,30}).*$")

    fun blocks(text: String): List<MdBlock> {
        val out = ArrayList<MdBlock>()
        val para = StringBuilder()
        var items = ArrayList<String>()
        var markers = ArrayList<String>()
        var ordered = false

        fun flushPara() {
            if (para.isNotBlank()) out += MdBlock.Paragraph(para.toString().trim())
            para.setLength(0)
        }
        fun flushList() {
            if (items.isNotEmpty()) out += MdBlock.ListBlock(items, ordered, markers)
            items = ArrayList(); markers = ArrayList()
        }

        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val fence = FENCE.matchEntire(line)
            if (fence != null) {
                flushPara(); flushList()
                val marker = fence.groupValues[1]
                val lang = fence.groupValues[2]
                val code = StringBuilder()
                var closed = false
                i++
                while (i < lines.size) {
                    if (lines[i].trim().startsWith(marker) && lines[i].trim().trimStart(marker[0]).isBlank()) { closed = true; break }
                    if (code.isNotEmpty()) code.append('\n')
                    code.append(lines[i])
                    i++
                }
                out += MdBlock.Code(code.toString(), lang, closed)
                i++
                continue
            }
            val heading = HEADING.matchEntire(line)
            val bullet = BULLET.matchEntire(line)
            val number = NUMBER.matchEntire(line)
            when {
                line.isBlank() -> { flushPara(); flushList() }
                heading != null -> {
                    flushPara(); flushList()
                    out += MdBlock.Heading(heading.groupValues[2], heading.groupValues[1].length)
                }
                bullet != null -> {
                    flushPara()
                    if (items.isNotEmpty() && ordered) flushList()
                    ordered = false
                    items += bullet.groupValues[1]; markers += "•"
                }
                number != null -> {
                    flushPara()
                    if (items.isNotEmpty() && !ordered) flushList()
                    ordered = true
                    items += number.groupValues[2]; markers += number.groupValues[1] + "."
                }
                items.isNotEmpty() && line.startsWith("  ") -> {
                    // A continuation line of the last list item.
                    items[items.size - 1] = items.last() + " " + line.trim()
                }
                else -> {
                    flushList()
                    if (para.isNotEmpty()) para.append('\n')
                    para.append(line)
                }
            }
            i++
        }
        flushPara(); flushList()
        return out
    }

    /** Splits `**bold**` and `` `code` `` out of one line of text. Unclosed markers are kept as plain text. */
    fun spans(text: String): List<MdSpan> {
        val out = ArrayList<MdSpan>()
        val plain = StringBuilder()
        var i = 0
        fun flush() { if (plain.isNotEmpty()) { out += MdSpan(plain.toString()); plain.setLength(0) } }
        while (i < text.length) {
            if (text.startsWith("**", i)) {
                val end = text.indexOf("**", i + 2)
                if (end > i + 2) { flush(); out += MdSpan(text.substring(i + 2, end), bold = true); i = end + 2; continue }
            } else if (text[i] == '`') {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) { flush(); out += MdSpan(text.substring(i + 1, end), code = true); i = end + 1; continue }
            }
            plain.append(text[i])
            i++
        }
        flush()
        return out
    }
}
