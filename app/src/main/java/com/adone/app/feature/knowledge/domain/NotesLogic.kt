package com.adone.app.feature.knowledge.domain

import com.adone.app.core.database.entity.Note

enum class NoteSort(val label: String) { UPDATED("Last edited"), CREATED("Date created"), TITLE("Title") }

/** Listing, searching and highlighting of notes (unit tested). */
object NoteQuery {
    /**
     * Notes for the list: active or archived, optionally limited to one tag and a search text
     * (title, content and tags, case-insensitive). Pinned notes always come first.
     */
    fun list(notes: List<Note>, archived: Boolean, tag: String, query: String, sort: NoteSort): List<Note> {
        val order: Comparator<Note> = when (sort) {
            NoteSort.UPDATED -> compareByDescending { it.updatedAt }
            NoteSort.CREATED -> compareByDescending { it.createdAt }
            NoteSort.TITLE -> compareBy { it.title.lowercase() }
        }
        return notes.asSequence()
            .filter { !it.deleted && it.archived == archived }
            .filter { tag.isEmpty() || Tags.has(it.tags, tag) }
            .filter { KnowledgeText.matches(query, it.title, it.content, it.tags) }
            .sortedWith(compareByDescending<Note> { it.pinned }.then(order))
            .toList()
    }

    /** Every non-overlapping occurrence of [query] in [text], case-insensitive. Empty for a blank query. */
    fun ranges(text: String, query: String): List<IntRange> {
        val q = query.trim()
        if (q.isEmpty() || text.isEmpty()) return emptyList()
        val out = ArrayList<IntRange>()
        var from = 0
        while (from <= text.length - q.length) {
            val at = text.indexOf(q, from, ignoreCase = true)
            if (at < 0) break
            out += at until at + q.length
            from = at + q.length
        }
        return out
    }

    /**
     * One line of preview for the list: the text around the first match in the content when there is one
     * (with "…" where it was cut), otherwise the first non-blank line.
     */
    fun snippet(content: String, query: String, radius: Int = 40): String {
        val flat = content.replace(Regex("\\s+"), " ").trim()
        val q = query.trim()
        val at = if (q.isEmpty()) -1 else flat.indexOf(q, ignoreCase = true)
        if (at < 0) return content.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(radius * 3).orEmpty()
        val start = (at - radius).coerceAtLeast(0)
        val end = (at + q.length + radius).coerceAtMost(flat.length)
        return (if (start > 0) "…" else "") + flat.substring(start, end) + (if (end < flat.length) "…" else "")
    }
}

/** Renaming and removing a tag across notes (unit tested). */
object TagOps {
    /** [raw] with [old] replaced by [new] (normalised); merging into an existing tag leaves no duplicate. */
    fun rename(raw: String, old: String, new: String): String {
        val target = Tags.parse(new).firstOrNull() ?: return raw
        return Tags.parse(raw).map { if (it == old) target else it }.distinct().joinToString(", ")
    }

    fun remove(raw: String, tag: String): String = Tags.parse(raw).filter { it != tag }.joinToString(", ")

    /** How many notes carry each tag, alphabetical. */
    fun counts(rawTags: List<String>): List<Pair<String, Int>> =
        rawTags.flatMap { Tags.parse(it) }.groupingBy { it }.eachCount().toList().sortedBy { it.first }

    /** Error for a new tag name, or null when it is usable. */
    fun validate(name: String): String? = when {
        Tags.parse(name).isEmpty() -> "Enter a tag name"
        name.contains(',') -> "A tag cannot contain a comma"
        name.trim().trimStart('#').length > Tags.MAX_TAG_LENGTH -> "A tag can be at most ${Tags.MAX_TAG_LENGTH} characters"
        else -> null
    }
}

object NoteStats {
    fun words(text: String): Int = Regex("""\S+""").findAll(text).count { m -> m.value.any { it.isLetterOrDigit() } }
    fun characters(text: String): Int = text.codePointCount(0, text.length)
    fun label(text: String): String {
        val w = words(text)
        val c = characters(text)
        return "$w ${if (w == 1) "word" else "words"} · $c ${if (c == 1) "character" else "characters"}"
    }
}

/**
 * Undo / redo for the editor (unit tested). Edits that arrive within [mergeWindowMs] of each other form one
 * step, so undo removes a burst of typing rather than a single letter. Time is passed in, never read here.
 */
class TextHistory(initial: String, private val limit: Int = 200, private val mergeWindowMs: Long = 800) {
    private val past = ArrayDeque<String>()
    private val future = ArrayDeque<String>()
    private var lastEditAt: Long? = null

    var current: String = initial
        private set

    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    fun edit(text: String, now: Long) {
        if (text == current) return
        val last = lastEditAt
        if (last == null || now - last > mergeWindowMs || past.isEmpty()) {
            past.addLast(current)
            while (past.size > limit) past.removeFirst()
        }
        current = text
        future.clear()
        lastEditAt = now
    }

    /** Returns the text to show, or null when there is nothing to undo. */
    fun undo(): String? {
        if (past.isEmpty()) return null
        future.addLast(current)
        current = past.removeLast()
        lastEditAt = null   // the next edit starts a new step
        return current
    }

    fun redo(): String? {
        if (future.isEmpty()) return null
        past.addLast(current)
        current = future.removeLast()
        lastEditAt = null
        return current
    }
}

data class ImportedNote(val title: String, val content: String, val truncated: Boolean)

/** Titles, import and export of notes as plain files (unit tested). */
object NoteFiles {
    const val MAX_TITLE = 100
    const val MAX_CONTENT = 50_000
    const val UNTITLED = "Untitled note"

    /** A title for a note that has none: its first line without Markdown markers. */
    fun titleFromContent(content: String): String {
        val first = content.lineSequence().firstOrNull { it.isNotBlank() } ?: return UNTITLED
        val clean = first.trim()
            .replace(Regex("""^(#{1,6}\s+|[-*+]\s+\[[ xX]]\s*|[-*+]\s+|\d{1,9}[.)]\s+|>\s?)"""), "")
            .let { Markdown.inline(it).joinToString("") { s -> s.text } }
            .trim()
        return clean.take(60).trim().ifBlank { UNTITLED }
    }

    fun resolveTitle(title: String, content: String): String = title.trim().take(MAX_TITLE).ifBlank { titleFromContent(content) }

    fun isImportable(fileName: String): Boolean =
        fileName.substringAfterLast('.', "").lowercase() in setOf("md", "markdown", "txt", "text")

    /**
     * Turns a text file into a note. A leading "# Heading" becomes the title (and is removed from the body);
     * otherwise the file name without its extension is used. Windows line endings and a byte-order mark are removed.
     */
    fun fromFile(fileName: String, text: String): ImportedNote {
        val body = text.removePrefix("﻿").replace("\r\n", "\n").replace('\r', '\n')
        val lines = body.split('\n')
        val firstIndex = lines.indexOfFirst { it.isNotBlank() }
        val heading = if (firstIndex >= 0) Regex("""^#\s+(.+?)\s*$""").matchEntire(lines[firstIndex]) else null
        val (title, content) = if (heading != null) {
            heading.groupValues[1] to lines.drop(firstIndex + 1).joinToString("\n").trim('\n')
        } else {
            fileName.substringAfterLast('/').substringBeforeLast('.').replace('_', ' ').trim() to body.trim('\n')
        }
        val truncated = content.length > MAX_CONTENT
        return ImportedNote(title.take(MAX_TITLE).ifBlank { titleFromContent(content) }, content.take(MAX_CONTENT), truncated)
    }

    /** File name for an export: safe characters only, never empty. */
    fun exportName(title: String, extension: String): String {
        val base = title.trim().replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_").replace(Regex("\\s+"), " ").trim('.', ' ').take(60)
        return base.ifBlank { "note" } + "." + extension.trimStart('.')
    }

    /** The note as a Markdown document: the title as a level-1 heading, then the content as written. */
    fun markdown(title: String, content: String): String {
        val t = title.trim()
        val alreadyHeaded = content.trimStart().lineSequence().firstOrNull()?.trim() == "# $t"
        return (if (t.isEmpty() || alreadyHeaded) content.trim() else "# $t\n\n${content.trim()}").trimEnd() + "\n"
    }

    /** The note as plain text without Markdown markers. */
    fun plainText(title: String, content: String): String =
        listOf(title.trim(), Markdown.toPlainText(content)).filter { it.isNotBlank() }.joinToString("\n\n") + "\n"
}

/** Text edits behind the editor's formatting buttons (unit tested). Each returns the new text and selection. */
object EditorOps {
    data class Edit(val text: String, val selectionStart: Int, val selectionEnd: Int)

    /** Wraps the selection in [marker] (e.g. "**"); with nothing selected, inserts a pair and puts the cursor between. */
    fun wrap(text: String, start: Int, end: Int, marker: String): Edit {
        val a = minOf(start, end).coerceIn(0, text.length)
        val b = maxOf(start, end).coerceIn(0, text.length)
        val out = text.substring(0, a) + marker + text.substring(a, b) + marker + text.substring(b)
        return Edit(out, a + marker.length, b + marker.length)
    }

    /** Puts [prefix] (e.g. "- [ ] ") at the start of the line holding the cursor; removes it when it is already there. */
    fun toggleLinePrefix(text: String, cursor: Int, prefix: String): Edit {
        val at = cursor.coerceIn(0, text.length)
        val lineStart = if (at == 0) 0 else text.lastIndexOf('\n', at - 1) + 1
        return if (text.startsWith(prefix, lineStart)) {
            val out = text.removeRange(lineStart, lineStart + prefix.length)
            val c = (at - prefix.length).coerceAtLeast(lineStart)
            Edit(out, c, c)
        } else {
            val out = text.substring(0, lineStart) + prefix + text.substring(lineStart)
            Edit(out, at + prefix.length, at + prefix.length)
        }
    }
}
