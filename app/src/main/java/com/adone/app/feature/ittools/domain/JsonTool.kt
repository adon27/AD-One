package com.adone.app.feature.ittools.domain

/**
 * A JSON value as it was written. Numbers keep their source text ("1.0", "1e3", 20-digit integers) and objects
 * keep the order of their keys, so formatting a document never changes what it says. org.json does neither.
 */
sealed class JNode {
    class Obj(val entries: List<Pair<String, JNode>>) : JNode() {
        fun get(key: String): JNode? = entries.firstOrNull { it.first == key }?.second
    }
    class Arr(val items: List<JNode>) : JNode()

    /** [raw] is the literal as written, quotes included, when it was a standard double-quoted string; it is printed back unchanged. */
    class Str(val value: String, val raw: String? = null) : JNode()
    class Num(val text: String) : JNode()
    class Bool(val value: Boolean) : JNode()
    object Null : JNode()
}

/** [line] and [column] are 1-based and point at the first character that cannot be part of valid JSON. */
class JsonError(val reason: String, val offset: Int, val line: Int, val column: Int) : Exception("$reason at line $line, column $column")

object JsonTool {
    /** Characters. A larger document is refused before parsing: the tree costs several times the text. */
    const val MAX_CHARS = 5 * 1024 * 1024

    /** Recursion is one frame per level; 200 is far above real documents and far below what a thread stack holds. */
    const val MAX_DEPTH = 200

    private class Parser(val s: String, val lenient: Boolean) {
        var i = 0

        fun fail(reason: String, at: Int = i): Nothing {
            var line = 1
            var col = 1
            val end = at.coerceIn(0, s.length)
            for (k in 0 until end) if (s[k] == '\n') { line++; col = 1 } else col++
            throw JsonError(reason, end, line, col)
        }

        fun ws() {
            while (i < s.length) {
                val c = s[i]
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') i++
                else if (lenient && c == '/' && i + 1 < s.length && s[i + 1] == '/') { while (i < s.length && s[i] != '\n') i++ }
                else if (lenient && c == '/' && i + 1 < s.length && s[i + 1] == '*') {
                    val end = s.indexOf("*/", i + 2)
                    if (end < 0) fail("Comment is never closed")
                    i = end + 2
                } else break
            }
        }

        fun value(depth: Int): JNode {
            ws()
            if (i >= s.length) fail("Unexpected end of text: a value is missing")
            return when (val c = s[i]) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> str('"')
                '\'' -> if (lenient) str('\'') else fail("Strings need double quotes")
                't' -> word("true", JNode.Bool(true))
                'f' -> word("false", JNode.Bool(false))
                'n' -> word("null", JNode.Null)
                else -> if (c == '-' || c in '0'..'9') num() else fail("Unexpected character '${show(c)}'")
            }
        }

        fun show(c: Char): String = if (c < ' ') "\\u%04x".format(c.code) else c.toString()

        fun word(w: String, node: JNode): JNode {
            if (!s.startsWith(w, i)) fail("Unexpected text; expected $w")
            i += w.length
            return node
        }

        fun num(): JNode {
            val start = i
            if (s[i] == '-') i++
            if (i >= s.length || s[i] !in '0'..'9') fail("A digit is missing after '-'")
            if (s[i] == '0') {
                i++
                if (i < s.length && s[i] in '0'..'9') fail("Numbers cannot start with 0")
            } else while (i < s.length && s[i] in '0'..'9') i++
            if (i < s.length && s[i] == '.') {
                i++
                if (i >= s.length || s[i] !in '0'..'9') fail("A digit is missing after the decimal point")
                while (i < s.length && s[i] in '0'..'9') i++
            }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                i++
                if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
                if (i >= s.length || s[i] !in '0'..'9') fail("A digit is missing in the exponent")
                while (i < s.length && s[i] in '0'..'9') i++
            }
            return JNode.Num(s.substring(start, i))
        }

        fun str(quote: Char): JNode.Str {
            val start = i
            i++
            var sb: StringBuilder? = null
            var run = i
            while (true) {
                if (i >= s.length) fail("String is never closed", start)
                val c = s[i]
                if (c == quote) break
                if (c < ' ' && !(lenient && c == '\t')) fail(if (c == '\n' || c == '\r') "Line break inside a string" else "Control character inside a string")
                if (c == '\\') {
                    val b = sb ?: StringBuilder().also { sb = it }
                    b.append(s, run, i)
                    i++
                    if (i >= s.length) fail("String is never closed", start)
                    when (val e = s[i]) {
                        '"' -> b.append('"'); '\\' -> b.append('\\'); '/' -> b.append('/')
                        'b' -> b.append('\b'); 'f' -> b.append('\u000C'); 'n' -> b.append('\n'); 'r' -> b.append('\r'); 't' -> b.append('\t')
                        'u' -> {
                            if (i + 4 >= s.length) fail("\\u needs four hex digits", i - 1)
                            var v = 0
                            for (k in 1..4) {
                                val d = Character.digit(s[i + k], 16)
                                if (d < 0) fail("\\u needs four hex digits", i - 1)
                                v = v * 16 + d
                            }
                            b.append(v.toChar())
                            i += 4
                        }
                        else -> if (lenient && e == '\'') b.append('\'') else fail("Unknown escape \\${show(e)}", i - 1)
                    }
                    i++
                    run = i
                } else i++
            }
            val text = sb?.append(s, run, i)?.toString() ?: s.substring(run, i)
            i++
            return JNode.Str(text, if (quote == '"') s.substring(start, i) else null)
        }

        fun arr(depth: Int): JNode {
            if (depth >= MAX_DEPTH) fail("Nested more than $MAX_DEPTH levels deep")
            i++
            val items = ArrayList<JNode>()
            ws()
            if (i < s.length && s[i] == ']') { i++; return JNode.Arr(items) }
            while (true) {
                items.add(value(depth + 1))
                ws()
                if (i >= s.length) fail("Array is never closed: ']' is missing")
                when (s[i]) {
                    ',' -> {
                        i++
                        ws()
                        if (i < s.length && s[i] == ']') { if (lenient) { i++; return JNode.Arr(items) } else fail("Trailing comma before ']'") }
                    }
                    ']' -> { i++; return JNode.Arr(items) }
                    else -> fail("Expected ',' or ']'")
                }
            }
        }

        fun obj(depth: Int): JNode {
            if (depth >= MAX_DEPTH) fail("Nested more than $MAX_DEPTH levels deep")
            i++
            val entries = ArrayList<Pair<String, JNode>>()
            ws()
            if (i < s.length && s[i] == '}') { i++; return JNode.Obj(entries) }
            while (true) {
                ws()
                if (i >= s.length) fail("Object is never closed: '}' is missing")
                val key = when {
                    s[i] == '"' -> str('"').value
                    lenient && s[i] == '\'' -> str('\'').value
                    lenient && (s[i].isLetter() || s[i] == '_' || s[i] == '$') -> {
                        val start = i
                        while (i < s.length && (s[i].isLetterOrDigit() || s[i] == '_' || s[i] == '$')) i++
                        s.substring(start, i)
                    }
                    else -> fail("Expected a key in double quotes")
                }
                ws()
                if (i >= s.length || s[i] != ':') fail("Expected ':' after the key")
                i++
                entries.add(key to value(depth + 1))
                ws()
                if (i >= s.length) fail("Object is never closed: '}' is missing")
                when (s[i]) {
                    ',' -> {
                        i++
                        ws()
                        if (i < s.length && s[i] == '}') { if (lenient) { i++; return JNode.Obj(entries) } else fail("Trailing comma before '}'") }
                    }
                    '}' -> { i++; return JNode.Obj(entries) }
                    else -> fail("Expected ',' or '}'")
                }
            }
        }
    }

    /**
     * @param lenient also accepts what people actually paste: comments, trailing commas, single quotes, bare keys.
     * @throws JsonError with the position of the first problem.
     */
    fun parse(text: String, lenient: Boolean = false): JNode {
        if (text.length > MAX_CHARS) throw JsonError("Larger than 5 MB", 0, 1, 1)
        val p = Parser(text, lenient)
        if (text.startsWith('﻿')) p.i = 1
        val node = p.value(0)
        p.ws()
        if (p.i < text.length) p.fail("Unexpected text after the end of the document")
        return node
    }

    /** Null when the text is valid strict JSON. */
    fun validate(text: String): JsonError? = try { parse(text); null } catch (e: JsonError) { e }

    /** A JSON string literal, quotes included. Control characters become escapes; everything else is kept as is. */
    fun quote(value: String): String {
        val sb = StringBuilder(value.length + 2).append('"')
        for (c in value) when (c) {
            '"' -> sb.append("\\\""); '\\' -> sb.append("\\\\")
            '\n' -> sb.append("\\n"); '\r' -> sb.append("\\r"); '\t' -> sb.append("\\t")
            '\b' -> sb.append("\\b"); '\u000C' -> sb.append("\\f")
            else -> if (c < ' ') sb.append("\\u%04x".format(c.code)) else sb.append(c)
        }
        return sb.append('"').toString()
    }

    /** Reads one string literal (with or without its surrounding quotes) back into plain text; null when it is not valid. */
    fun unquote(literal: String): String? {
        val t = literal.trim()
        val quoted = if (t.length >= 2 && t.startsWith('"') && t.endsWith('"')) t else "\"$t\""
        return try { (parse(quoted) as? JNode.Str)?.value } catch (e: JsonError) { null }
    }

    private fun write(n: JNode, sb: StringBuilder, indent: String?, level: Int) {
        when (n) {
            is JNode.Null -> sb.append("null")
            is JNode.Bool -> sb.append(n.value)
            is JNode.Num -> sb.append(n.text)
            is JNode.Str -> sb.append(n.raw ?: quote(n.value))
            is JNode.Arr -> {
                if (n.items.isEmpty()) { sb.append("[]"); return }
                sb.append('[')
                n.items.forEachIndexed { k, item ->
                    if (k > 0) sb.append(',')
                    if (indent != null) { sb.append('\n'); repeat(level + 1) { sb.append(indent) } }
                    write(item, sb, indent, level + 1)
                }
                if (indent != null) { sb.append('\n'); repeat(level) { sb.append(indent) } }
                sb.append(']')
            }
            is JNode.Obj -> {
                if (n.entries.isEmpty()) { sb.append("{}"); return }
                sb.append('{')
                n.entries.forEachIndexed { k, (key, v) ->
                    if (k > 0) sb.append(',')
                    if (indent != null) { sb.append('\n'); repeat(level + 1) { sb.append(indent) } }
                    sb.append(quote(key)).append(':')
                    if (indent != null) sb.append(' ')
                    write(v, sb, indent, level + 1)
                }
                if (indent != null) { sb.append('\n'); repeat(level) { sb.append(indent) } }
                sb.append('}')
            }
        }
    }

    /** @param indent one level of indentation: "  ", "    " or a tab. */
    fun pretty(node: JNode, indent: String = "  "): String = StringBuilder().also { write(node, it, indent, 0) }.toString()

    fun minify(node: JNode): String = StringBuilder().also { write(node, it, null, 0) }.toString()

    /** Keys of every object in plain code-point order; arrays keep their order (it carries meaning). */
    fun sortKeys(node: JNode): JNode = when (node) {
        is JNode.Obj -> JNode.Obj(node.entries.map { it.first to sortKeys(it.second) }.sortedBy { it.first })
        is JNode.Arr -> JNode.Arr(node.items.map(::sortKeys))
        else -> node
    }

    /**
     * Follows a path such as `a.b[0].c`, `$.items[2]` or `["key with.dot"].x`. Null when the path does not exist
     * or is not written correctly.
     */
    fun extract(root: JNode, path: String): JNode? {
        var p = path.trim()
        if (p.startsWith("$")) p = p.substring(1)
        var node = root
        var i = 0
        while (i < p.length) {
            when (p[i]) {
                '.' -> {
                    i++
                    if (i >= p.length || p[i] == '.' || p[i] == '[') return null
                }
                '[' -> {
                    val close: Int
                    if (i + 1 < p.length && (p[i + 1] == '"' || p[i + 1] == '\'')) {
                        val q = p[i + 1]
                        val end = p.indexOf(q, i + 2)
                        if (end < 0 || end + 1 >= p.length || p[end + 1] != ']') return null
                        node = (node as? JNode.Obj)?.get(p.substring(i + 2, end)) ?: return null
                        close = end + 1
                    } else {
                        close = p.indexOf(']', i)
                        if (close < 0) return null
                        val index = p.substring(i + 1, close).trim().toIntOrNull() ?: return null
                        val items = (node as? JNode.Arr)?.items ?: return null
                        node = items.getOrNull(if (index < 0) items.size + index else index) ?: return null
                    }
                    i = close + 1
                }
                else -> {
                    var j = i
                    while (j < p.length && p[j] != '.' && p[j] != '[') j++
                    node = (node as? JNode.Obj)?.get(p.substring(i, j)) ?: return null
                    i = j
                }
            }
        }
        return node
    }

    /** One-line description of a value, for tree rows and summaries. */
    fun preview(n: JNode, max: Int = 80): String = when (n) {
        is JNode.Obj -> if (n.entries.isEmpty()) "{}" else "{ ${n.entries.size} ${if (n.entries.size == 1) "key" else "keys"} }"
        is JNode.Arr -> if (n.items.isEmpty()) "[]" else "[ ${n.items.size} ${if (n.items.size == 1) "item" else "items"} ]"
        is JNode.Str -> quote(if (n.value.length > max) n.value.take(max) + "…" else n.value)
        is JNode.Num -> n.text
        is JNode.Bool -> n.value.toString()
        is JNode.Null -> "null"
    }

    fun typeName(n: JNode): String = when (n) {
        is JNode.Obj -> "object"; is JNode.Arr -> "array"; is JNode.Str -> "string"
        is JNode.Num -> "number"; is JNode.Bool -> "boolean"; is JNode.Null -> "null"
    }
}

/** One visible line of the collapsible tree. [path] identifies the node and is what the expanded set stores. */
data class JsonTreeRow(val path: String, val depth: Int, val label: String, val preview: String, val expandable: Boolean, val expanded: Boolean, val kind: String)

object JsonTree {
    /** Rows are built only for what is visible, and never more than this many: a huge array cannot stall the list. */
    const val MAX_ROWS = 3000

    /** Visible rows for the nodes in [expanded] (the root "$" must be in it to show its children). */
    fun rows(root: JNode, expanded: Set<String>, limit: Int = MAX_ROWS): List<JsonTreeRow> {
        val out = ArrayList<JsonTreeRow>()
        fun visit(node: JNode, path: String, label: String, depth: Int) {
            if (out.size >= limit) return
            val expandable = (node is JNode.Obj && node.entries.isNotEmpty()) || (node is JNode.Arr && node.items.isNotEmpty())
            val open = expandable && path in expanded
            out.add(JsonTreeRow(path, depth, label, JsonTool.preview(node), expandable, open, JsonTool.typeName(node)))
            if (!open) return
            when (node) {
                is JNode.Obj -> for ((k, v) in node.entries) { if (out.size >= limit) return; visit(v, "$path.${k}", k, depth + 1) }
                is JNode.Arr -> for ((k, v) in node.items.withIndex()) { if (out.size >= limit) return; visit(v, "$path[$k]", "[$k]", depth + 1) }
                else -> Unit
            }
        }
        visit(root, "$", "$", 0)
        return out
    }

    /** Paths of every container down to [depth] levels: what "expand" opens at once. */
    fun pathsTo(root: JNode, depth: Int, limit: Int = MAX_ROWS): Set<String> {
        val out = HashSet<String>()
        fun visit(node: JNode, path: String, level: Int) {
            if (level >= depth || out.size >= limit) return
            when (node) {
                is JNode.Obj -> if (node.entries.isNotEmpty()) { out.add(path); for ((k, v) in node.entries) visit(v, "$path.${k}", level + 1) }
                is JNode.Arr -> if (node.items.isNotEmpty()) { out.add(path); for ((k, v) in node.items.withIndex()) visit(v, "$path[$k]", level + 1) }
                else -> Unit
            }
        }
        visit(root, "$", 0)
        return out
    }
}
