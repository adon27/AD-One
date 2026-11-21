package com.adone.app.feature.vault.domain

/**
 * RFC 4180 CSV reader and writer.
 *
 * Reader: fields may be quoted; a quoted field may contain commas, line breaks and doubled quotes (`""`).
 * Records end with CRLF, LF or CR. A leading byte-order mark is ignored, and so is one trailing line break.
 * Being lenient where files in the wild are sloppy: a quote inside an unquoted field is kept as text, and
 * text after a closing quote is appended to the field.
 */
object Csv {
    fun parse(text: String, delimiter: Char = ','): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val field = StringBuilder()
        var inQuotes = false
        var fieldStarted = false // true once the current record has any content (so "" is a record with one empty field)
        var i = if (text.startsWith("﻿")) 1 else 0
        val n = text.length

        fun endField() { row.add(field.toString()); field.setLength(0) }
        fun endRow() { endField(); rows.add(row); row = ArrayList(); fieldStarted = false }

        while (i < n) {
            val c = text[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < n && text[i + 1] == '"') { field.append('"'); i += 2 } else { inQuotes = false; i++ }
                } else {
                    field.append(c); i++
                }
                continue
            }
            when {
                c == '"' && field.isEmpty() -> { inQuotes = true; fieldStarted = true; i++ }
                c == delimiter -> { endField(); fieldStarted = true; i++ }
                c == '\r' || c == '\n' -> {
                    endRow()
                    i += if (c == '\r' && i + 1 < n && text[i + 1] == '\n') 2 else 1
                }
                else -> { field.append(c); fieldStarted = true; i++ }
            }
        }
        // The last record has no line break after it (or the text ended inside a quoted field).
        if (fieldStarted || field.isNotEmpty() || row.isNotEmpty()) endRow()
        return rows
    }

    /** Quotes a field only when it has to be: it contains a comma, a quote, a line break or outer spaces. */
    fun escape(value: String): String {
        val needs = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' } || value.startsWith(' ') || value.endsWith(' ')
        return if (needs) "\"" + value.replace("\"", "\"\"") + "\"" else value
    }

    fun write(rows: List<List<String>>): String {
        val sb = StringBuilder()
        for (r in rows) {
            r.forEachIndexed { i, v -> if (i > 0) sb.append(','); sb.append(escape(v)) }
            sb.append("\r\n")
        }
        return sb.toString()
    }
}
