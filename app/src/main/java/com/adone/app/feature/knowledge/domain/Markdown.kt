package com.adone.app.feature.knowledge.domain

/** A run of text with one style. [link] is an http(s) or mailto address when the run is a link. */
data class MdSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false,
    val link: String? = null,
)

sealed interface MdBlock {
    data class Heading(val level: Int, val spans: List<MdSpan>) : MdBlock
    data class Paragraph(val spans: List<MdSpan>) : MdBlock
    data class Bullet(val spans: List<MdSpan>, val depth: Int = 0) : MdBlock
    data class Numbered(val number: Int, val spans: List<MdSpan>, val depth: Int = 0) : MdBlock
    /** [line] is the zero-based line of the source text, used to tick the box. */
    data class Check(val checked: Boolean, val spans: List<MdSpan>, val line: Int, val depth: Int = 0) : MdBlock
    data class Code(val text: String) : MdBlock
    data class Quote(val spans: List<MdSpan>) : MdBlock
    data object Rule : MdBlock
}

/**
 * A deliberately small Markdown subset ("Markdown-lite"), parsed by hand and unit tested:
 * `#` headings, `**bold**`, `*italic*` / `_italic_`, `` `code` ``, fenced code blocks, `-` / `*` bullets,
 * `1.` numbered lists, `- [ ]` / `- [x]` checklists, `>` quotes, `---` rules and `[text](https://link)`.
 * Anything else is shown as plain text. No HTML, images or tables.
 */
object Markdown {
    private val HEADING = Regex("""^(#{1,6})\s+(.*?)\s*$""")
    private val CHECK = Regex("""^(\s*)[-*+]\s+\[([ xX])]\s*(.*)$""")
    private val BULLET = Regex("""^(\s*)[-*+]\s+(.*)$""")
    private val NUMBERED = Regex("""^(\s*)(\d{1,9})[.)]\s+(.*)$""")
    private val QUOTE = Regex("""^>\s?(.*)$""")
    private val RULE = Regex("""^\s*(-{3,}|\*{3,}|_{3,})\s*$""")
    private val LINK = Regex("""^\[([^\]\n]{1,300})]\(([^)\s]{1,2000})\)""")
    /** Longest text [LINK] can match: "[" + 300 + "](" + 2000 + ")". */
    private const val MAX_LINK_SPAN = 2304

    private fun depth(indent: String): Int = (indent.sumOf { if (it == '\t') 2 else 1 } / 2).coerceIn(0, 3)

    /**
     * Never throws: this runs while the preview is being drawn, where a failure would take the screen down.
     * Text the rules cannot digest (Android's regex engine reports a pattern that backtracks too far on a very
     * long line as StackOverflowError) is shown as it was typed.
     */
    fun parse(source: String): List<MdBlock> = try {
        parseBlocks(source)
    } catch (e: Throwable) {
        listOf(MdBlock.Code(source))
    }

    private fun parseBlocks(source: String): List<MdBlock> {
        val blocks = ArrayList<MdBlock>()
        val paragraph = ArrayList<String>()
        fun flush() {
            if (paragraph.isNotEmpty()) {
                blocks += MdBlock.Paragraph(inline(paragraph.joinToString("\n")))
                paragraph.clear()
            }
        }
        val lines = source.split('\n').map { it.trimEnd('\r') }
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.trimStart().startsWith("```")) {
                flush()
                val code = ArrayList<String>()
                i++
                while (i < lines.size && !lines[i].trimStart().startsWith("```")) { code += lines[i]; i++ }
                blocks += MdBlock.Code(code.joinToString("\n"))
                i++   // skip the closing fence (or run past the end when it is missing)
                continue
            }
            val heading = HEADING.matchEntire(line)
            val check = CHECK.matchEntire(line)
            when {
                line.isBlank() -> flush()
                RULE.matches(line) -> { flush(); blocks += MdBlock.Rule }
                heading != null -> { flush(); blocks += MdBlock.Heading(heading.groupValues[1].length, inline(heading.groupValues[2])) }
                check != null -> {
                    flush()
                    blocks += MdBlock.Check(check.groupValues[2] != " ", inline(check.groupValues[3]), i, depth(check.groupValues[1]))
                }
                BULLET.matches(line) -> {
                    val m = BULLET.matchEntire(line)!!
                    flush(); blocks += MdBlock.Bullet(inline(m.groupValues[2]), depth(m.groupValues[1]))
                }
                NUMBERED.matches(line) -> {
                    val m = NUMBERED.matchEntire(line)!!
                    flush(); blocks += MdBlock.Numbered(m.groupValues[2].toInt(), inline(m.groupValues[3]), depth(m.groupValues[1]))
                }
                QUOTE.matches(line) -> { flush(); blocks += MdBlock.Quote(inline(QUOTE.matchEntire(line)!!.groupValues[1])) }
                else -> paragraph += line.trim()
            }
            i++
        }
        flush()
        return blocks
    }

    private fun allowedLink(url: String): Boolean =
        url.startsWith("https://", true) || url.startsWith("http://", true) || url.startsWith("mailto:", true)

    /** Inline styles of one line or paragraph. Unmatched markers stay as literal text. */
    fun inline(text: String): List<MdSpan> {
        val out = ArrayList<MdSpan>()
        parseInline(text, bold = false, italic = false, out = out)
        // Merge neighbours with the same style so the result is stable and compact.
        val merged = ArrayList<MdSpan>()
        for (s in out) {
            if (s.text.isEmpty()) continue
            val last = merged.lastOrNull()
            if (last != null && last.link == null && s.link == null && last.bold == s.bold && last.italic == s.italic && last.code == s.code) {
                merged[merged.size - 1] = last.copy(text = last.text + s.text)
            } else merged += s
        }
        return merged
    }

    private fun isWord(c: Char?) = c != null && c.isLetterOrDigit()

    private fun parseInline(text: String, bold: Boolean, italic: Boolean, out: MutableList<MdSpan>) {
        val plain = StringBuilder()
        fun flush() {
            if (plain.isNotEmpty()) { out += MdSpan(plain.toString(), bold, italic); plain.clear() }
        }
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c == '\\' && i + 1 < text.length && text[i + 1] in "\\`*_[]()#>-" -> { plain.append(text[i + 1]); i += 2 }
                c == '`' -> {
                    val end = text.indexOf('`', i + 1)
                    if (end > i + 1) { flush(); out += MdSpan(text.substring(i + 1, end), code = true); i = end + 1 } else { plain.append(c); i++ }
                }
                c == '[' -> {
                    // Only as much text as a link can span (label 300 + address 2000 + brackets): copying the whole
                    // rest of the note for every "[" made a note full of brackets freeze the preview.
                    val m = LINK.find(text.substring(i, minOf(text.length, i + MAX_LINK_SPAN)))
                    if (m != null && allowedLink(m.groupValues[2])) {
                        flush(); out += MdSpan(m.groupValues[1], bold, italic, link = m.groupValues[2]); i += m.value.length
                    } else { plain.append(c); i++ }
                }
                (c == '*' || c == '_') && i + 1 < text.length && text[i + 1] == c -> {
                    val marker = "$c$c"
                    val end = text.indexOf(marker, i + 2)
                    if (end > i + 2 && !text[i + 2].isWhitespace()) {
                        flush(); parseInline(text.substring(i + 2, end), true, italic, out); i = end + 2
                    } else { plain.append(marker); i += 2 }
                }
                c == '*' || c == '_' -> {
                    val end = text.indexOf(c, i + 1)
                    val opens = i + 1 < text.length && !text[i + 1].isWhitespace()
                    // An underscore inside a word (snake_case) is not emphasis.
                    val wordSafe = c == '*' || (!isWord(text.getOrNull(i - 1)) && (end < 0 || !isWord(text.getOrNull(end + 1))))
                    if (end > i + 1 && opens && wordSafe && !text[end - 1].isWhitespace()) {
                        flush(); parseInline(text.substring(i + 1, end), bold, true, out); i = end + 1
                    } else { plain.append(c); i++ }
                }
                else -> { plain.append(c); i++ }
            }
        }
        flush()
    }

    /** Ticks or unticks the checklist item on [line] (zero-based). Other text is left untouched. */
    fun toggleCheck(source: String, line: Int): String {
        val lines = source.split('\n').toMutableList()
        if (line !in lines.indices) return source
        val m = Regex("""^(\s*[-*+]\s+\[)([ xX])(].*)$""", RegexOption.DOT_MATCHES_ALL).matchEntire(lines[line]) ?: return source
        lines[line] = m.groupValues[1] + (if (m.groupValues[2] == " ") "x" else " ") + m.groupValues[3]
        return lines.joinToString("\n")
    }

    /** Checklist progress of a note: done to total, or null when it has no checklist. */
    fun checkProgress(source: String): Pair<Int, Int>? {
        val checks = parse(source).filterIsInstance<MdBlock.Check>()
        return if (checks.isEmpty()) null else checks.count { it.checked } to checks.size
    }

    private fun text(spans: List<MdSpan>) = spans.joinToString("") { if (it.link != null && it.link != it.text) "${it.text} (${it.link})" else it.text }

    /** Readable text without Markdown markers, for ".txt" export and sharing. */
    fun toPlainText(source: String): String = parse(source).joinToString("\n") { b ->
        when (b) {
            is MdBlock.Heading -> text(b.spans).uppercase().let { if (b.level <= 2) "\n$it\n" else it }
            is MdBlock.Paragraph -> text(b.spans) + "\n"
            is MdBlock.Bullet -> "  ".repeat(b.depth) + "• " + text(b.spans)
            is MdBlock.Numbered -> "  ".repeat(b.depth) + "${b.number}. " + text(b.spans)
            is MdBlock.Check -> "  ".repeat(b.depth) + (if (b.checked) "[x] " else "[ ] ") + text(b.spans)
            is MdBlock.Code -> b.text + "\n"
            is MdBlock.Quote -> "> " + text(b.spans)
            MdBlock.Rule -> "----------"
        }
    }.trim().replace(Regex("\n{3,}"), "\n\n")
}
