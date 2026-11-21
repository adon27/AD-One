package com.adone.app.feature.knowledge

import com.adone.app.core.database.entity.Note
import com.adone.app.feature.knowledge.domain.EditorOps
import com.adone.app.feature.knowledge.domain.Markdown
import com.adone.app.feature.knowledge.domain.MdBlock
import com.adone.app.feature.knowledge.domain.MdSpan
import com.adone.app.feature.knowledge.domain.NoteFiles
import com.adone.app.feature.knowledge.domain.NoteQuery
import com.adone.app.feature.knowledge.domain.NoteSort
import com.adone.app.feature.knowledge.domain.NoteStats
import com.adone.app.feature.knowledge.domain.TagOps
import com.adone.app.feature.knowledge.domain.TextHistory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotesLogicTest {

    // ── Markdown blocks ──

    @Test fun emptySourceHasNoBlocks() {
        assertTrue(Markdown.parse("").isEmpty())
        assertTrue(Markdown.parse("\n\n   \n").isEmpty())
    }

    @Test fun headings() {
        assertEquals(
            listOf(MdBlock.Heading(1, listOf(MdSpan("Title"))), MdBlock.Heading(3, listOf(MdSpan("Sub")))),
            Markdown.parse("# Title\n### Sub"),
        )
        // No space after the hashes, or more than six: ordinary text.
        assertEquals(listOf(MdBlock.Paragraph(listOf(MdSpan("#hashtag")))), Markdown.parse("#hashtag"))
        assertTrue(Markdown.parse("####### seven").single() is MdBlock.Paragraph)
    }

    @Test fun paragraphsJoinLinesAndSplitOnBlankLines() {
        assertEquals(
            listOf(MdBlock.Paragraph(listOf(MdSpan("one\ntwo"))), MdBlock.Paragraph(listOf(MdSpan("three")))),
            Markdown.parse("one\ntwo\n\nthree"),
        )
    }

    @Test fun listsAndDepth() {
        val blocks = Markdown.parse("- a\n  * b\n1. first\n2) second\n    + deep")
        assertEquals(
            listOf(
                MdBlock.Bullet(listOf(MdSpan("a")), 0), MdBlock.Bullet(listOf(MdSpan("b")), 1),
                MdBlock.Numbered(1, listOf(MdSpan("first")), 0), MdBlock.Numbered(2, listOf(MdSpan("second")), 0),
                MdBlock.Bullet(listOf(MdSpan("deep")), 2),
            ),
            blocks,
        )
    }

    @Test fun checklistsCarryTheirSourceLine() {
        val blocks = Markdown.parse("# Shop\n- [ ] milk\n- [x] eggs\n- [X] tea\n-[ ] not a task")
        assertEquals(MdBlock.Check(false, listOf(MdSpan("milk")), 1), blocks[1])
        assertEquals(MdBlock.Check(true, listOf(MdSpan("eggs")), 2), blocks[2])
        assertEquals(MdBlock.Check(true, listOf(MdSpan("tea")), 3), blocks[3])
        assertTrue(blocks[4] is MdBlock.Paragraph)
        assertEquals(2 to 3, Markdown.checkProgress("- [ ] milk\n- [x] eggs\n- [X] tea"))
        assertNull(Markdown.checkProgress("no tasks here"))
    }

    @Test fun codeBlocksKeepTheirTextVerbatim() {
        val blocks = Markdown.parse("before\n```kotlin\nval x = **1**\n- not a list\n```\nafter")
        assertEquals(MdBlock.Code("val x = **1**\n- not a list"), blocks[1])
        assertEquals(3, blocks.size)
        // An unclosed fence runs to the end instead of losing text.
        assertEquals(listOf(MdBlock.Code("a\nb")), Markdown.parse("```\na\nb"))
    }

    @Test fun quotesAndRules() {
        assertEquals(listOf(MdBlock.Quote(listOf(MdSpan("wise"))), MdBlock.Rule, MdBlock.Rule), Markdown.parse("> wise\n---\n***"))
    }

    @Test fun windowsLineEndings() {
        assertEquals(listOf(MdBlock.Heading(1, listOf(MdSpan("T"))), MdBlock.Bullet(listOf(MdSpan("a")))), Markdown.parse("# T\r\n- a\r\n"))
    }

    // ── Markdown inline ──

    @Test fun boldItalicCode() {
        assertEquals(
            listOf(MdSpan("a "), MdSpan("bold", bold = true), MdSpan(" and "), MdSpan("it", italic = true), MdSpan(" and "), MdSpan("x*y", code = true)),
            Markdown.inline("a **bold** and *it* and `x*y`"),
        )
        assertEquals(listOf(MdSpan("under", italic = true), MdSpan(" "), MdSpan("strong", bold = true)), Markdown.inline("_under_ __strong__"))
    }

    @Test fun nestedEmphasis() {
        assertEquals(
            listOf(MdSpan("very ", bold = true), MdSpan("much", bold = true, italic = true), MdSpan(" so", bold = true)),
            Markdown.inline("**very *much* so**"),
        )
    }

    @Test fun unmatchedMarkersStayLiteral() {
        assertEquals(listOf(MdSpan("2 * 3 * 4")), Markdown.inline("2 * 3 * 4"))
        assertEquals(listOf(MdSpan("snake_case_name")), Markdown.inline("snake_case_name"))
        assertEquals(listOf(MdSpan("**open")), Markdown.inline("**open"))
        assertEquals(listOf(MdSpan("a ` b")), Markdown.inline("a ` b"))
        assertEquals(listOf(MdSpan("*literal*")), Markdown.inline("\\*literal\\*"))
        assertTrue(Markdown.inline("").isEmpty())
    }

    @Test fun links() {
        assertEquals(
            listOf(MdSpan("see "), MdSpan("docs", link = "https://example.com/a?b=1"), MdSpan(".")),
            Markdown.inline("see [docs](https://example.com/a?b=1)."),
        )
        assertEquals(listOf(MdSpan("mail", link = "mailto:a@b.co")), Markdown.inline("[mail](mailto:a@b.co)"))
        // Only web and mail links are ever made clickable.
        assertEquals(listOf(MdSpan("[x](javascript:alert(1))")), Markdown.inline("[x](javascript:alert(1))"))
        assertEquals(listOf(MdSpan("[x](file:///etc/passwd)")), Markdown.inline("[x](file:///etc/passwd)"))
        assertEquals(listOf(MdSpan("[not a link]")), Markdown.inline("[not a link]"))
    }

    @Test fun togglingAChecklistItem() {
        val src = "# Shop\n- [ ] milk\n  * [x] eggs\ntext"
        assertEquals("# Shop\n- [x] milk\n  * [x] eggs\ntext", Markdown.toggleCheck(src, 1))
        assertEquals("# Shop\n- [ ] milk\n  * [ ] eggs\ntext", Markdown.toggleCheck(src, 2))
        assertEquals(src, Markdown.toggleCheck(src, 0))      // not a checklist line
        assertEquals(src, Markdown.toggleCheck(src, 3))
        assertEquals(src, Markdown.toggleCheck(src, 99))
        assertEquals(src, Markdown.toggleCheck(src, -1))
        assertEquals(src, Markdown.toggleCheck(Markdown.toggleCheck(src, 1), 1))
        assertEquals("- [x] a\r\n- [ ] b", Markdown.toggleCheck("- [ ] a\r\n- [ ] b", 0))
    }

    @Test fun plainText() {
        val text = Markdown.toPlainText("# Plan\nDo **this** then [that](https://x.io)\n- one\n- [x] two\n1. three\n> q\n---")
        assertEquals("PLAN\n\nDo this then that (https://x.io)\n\n• one\n[x] two\n1. three\n> q\n----------", text)
        assertEquals("", Markdown.toPlainText(""))
    }

    // ── Stats ──

    @Test fun wordAndCharacterCounts() {
        assertEquals(0, NoteStats.words(""))
        assertEquals(0, NoteStats.words("  \n - ** "))
        assertEquals(4, NoteStats.words("Hello, world!  two\nlines"))
        assertEquals(5, NoteStats.characters("héllo"))
        assertEquals(1, NoteStats.characters("😀"))
        assertEquals("1 word · 1 character", NoteStats.label("a"))
        assertEquals("0 words · 0 characters", NoteStats.label(""))
    }

    // ── Undo / redo ──

    @Test fun undoRedoSteps() {
        val h = TextHistory("")
        assertFalse(h.canUndo)
        assertNull(h.undo())
        h.edit("a", 0)
        h.edit("ab", 5_000)
        h.edit("abc", 10_000)
        assertTrue(h.canUndo)
        assertEquals("ab", h.undo())
        assertEquals("a", h.undo())
        assertTrue(h.canRedo)
        assertEquals("ab", h.redo())
        assertEquals("abc", h.redo())
        assertNull(h.redo())
        assertEquals("abc", h.current)
    }

    @Test fun quickTypingIsOneUndoStep() {
        val h = TextHistory("start")
        h.edit("start h", 1_000)
        h.edit("start he", 1_100)
        h.edit("start hel", 1_300)
        h.edit("start hello", 1_500)
        assertEquals("start", h.undo())
        assertFalse(h.canUndo)
        assertEquals("start hello", h.redo())
    }

    @Test fun editingAfterUndoDropsTheRedoBranchAndStartsANewStep() {
        val h = TextHistory("")
        h.edit("one", 0)
        h.edit("one two", 5_000)
        assertEquals("one", h.undo())
        h.edit("one 2", 5_010)                 // straight after the undo: still its own step
        assertFalse(h.canRedo)
        assertEquals("one", h.undo())
        assertEquals("", h.undo())
    }

    @Test fun historyIgnoresNoOpsAndIsCapped() {
        val h = TextHistory("x", limit = 3)
        h.edit("x", 0)
        assertFalse(h.canUndo)
        (1..10).forEach { h.edit("x$it", it * 10_000L) }
        var steps = 0
        while (h.undo() != null) steps++
        assertEquals(3, steps)
        assertEquals("x7", h.current)
    }

    // ── Listing, search and highlight ──

    private fun note(title: String, content: String = "", tags: String = "", pinned: Boolean = false, archived: Boolean = false,
                     created: Long = 0, updated: Long = 0, deleted: Boolean = false) =
        Note(id = title, title = title, content = content, tags = tags, pinned = pinned, archived = archived, createdAt = created, updatedAt = updated, deleted = deleted)

    private val notes = listOf(
        note("Beta", "about kotlin flows", "kotlin, android", created = 1, updated = 30),
        note("alpha", "shopping list", "home", created = 2, updated = 20),
        note("Gamma", "pinned thing", "home", pinned = true, created = 3, updated = 10),
        note("Old", "archived kotlin note", "kotlin", archived = true, created = 4, updated = 40),
        note("Gone", "deleted", deleted = true),
    )

    @Test fun listsSeparateActiveFromArchived() {
        assertEquals(listOf("Gamma", "Beta", "alpha"), NoteQuery.list(notes, false, "", "", NoteSort.UPDATED).map { it.title })
        assertEquals(listOf("Old"), NoteQuery.list(notes, true, "", "", NoteSort.UPDATED).map { it.title })
        assertTrue(NoteQuery.list(emptyList(), false, "", "", NoteSort.TITLE).isEmpty())
    }

    @Test fun sortingKeepsPinnedFirst() {
        assertEquals(listOf("Gamma", "alpha", "Beta"), NoteQuery.list(notes, false, "", "", NoteSort.TITLE).map { it.title })
        assertEquals(listOf("Gamma", "alpha", "Beta"), NoteQuery.list(notes, false, "", "", NoteSort.CREATED).map { it.title })
    }

    @Test fun searchCoversTitleContentAndTags() {
        assertEquals(listOf("Beta"), NoteQuery.list(notes, false, "", "KOTLIN", NoteSort.UPDATED).map { it.title })
        assertEquals(listOf("alpha"), NoteQuery.list(notes, false, "", "alph", NoteSort.UPDATED).map { it.title })
        assertEquals(listOf("Gamma", "alpha"), NoteQuery.list(notes, false, "", "home", NoteSort.UPDATED).map { it.title })
        assertEquals(listOf("Gamma"), NoteQuery.list(notes, false, "home", "pinned", NoteSort.UPDATED).map { it.title })
        assertTrue(NoteQuery.list(notes, false, "kotlin", "shopping", NoteSort.UPDATED).isEmpty())
        assertEquals(listOf("Old"), NoteQuery.list(notes, true, "kotlin", "", NoteSort.UPDATED).map { it.title })
    }

    @Test fun highlightRanges() {
        assertEquals(listOf(0..1, 7..8), NoteQuery.ranges("Kotlin KOtlin", "ko"))
        assertEquals(listOf(0..1, 2..3), NoteQuery.ranges("aaaa", "aa"))        // non-overlapping
        assertTrue(NoteQuery.ranges("text", "").isEmpty())
        assertTrue(NoteQuery.ranges("text", "   ").isEmpty())
        assertTrue(NoteQuery.ranges("", "x").isEmpty())
        assertTrue(NoteQuery.ranges("ab", "abc").isEmpty())
    }

    @Test fun snippets() {
        assertEquals("first line", NoteQuery.snippet("\n\n  first line  \nsecond", ""))
        assertEquals("", NoteQuery.snippet("", "x"))
        val long = "a".repeat(100) + " needle " + "b".repeat(100)
        val s = NoteQuery.snippet(long, "NEEDLE", radius = 10)
        assertTrue(s.startsWith("…") && s.endsWith("…"))
        assertTrue(s.contains("needle"))
        assertEquals("…aaaaaaaaa needle bbbbbbbbb…", s)
        assertEquals("only line", NoteQuery.snippet("only line", "missing"))
    }

    // ── Tags across notes ──

    @Test fun renamingAndRemovingTags() {
        assertEquals("work, ideas", TagOps.rename("job, ideas", "job", "Work"))
        assertEquals("ideas, work", TagOps.rename("ideas, job, work", "job", "work"))    // merge leaves no duplicate
        assertEquals("a, b", TagOps.rename("a, b", "zzz", "c"))
        assertEquals("a, b", TagOps.rename("a, b", "a", " , "))                          // unusable new name: unchanged
        assertEquals("b", TagOps.remove("a, b", "a"))
        assertEquals("", TagOps.remove("a", "a"))
        assertEquals(listOf("home" to 2, "kotlin" to 1), TagOps.counts(listOf("kotlin, home", "home", "")))
    }

    @Test fun tagNameValidation() {
        assertNull(TagOps.validate("work"))
        assertNull(TagOps.validate("#Side project"))
        assertNotNull(TagOps.validate(""))
        assertNotNull(TagOps.validate(" # "))
        assertNotNull(TagOps.validate("a,b"))
        assertNotNull(TagOps.validate("x".repeat(31)))
    }

    // ── Titles, import, export ──

    @Test fun titlesFromContent() {
        assertEquals("Shopping list", NoteFiles.titleFromContent("\n# Shopping list\n- milk"))
        assertEquals("buy milk", NoteFiles.titleFromContent("- [ ] buy **milk**"))
        assertEquals("first", NoteFiles.titleFromContent("1. first"))
        assertEquals(NoteFiles.UNTITLED, NoteFiles.titleFromContent(""))
        assertEquals(NoteFiles.UNTITLED, NoteFiles.titleFromContent("   \n"))
        assertEquals(60, NoteFiles.titleFromContent("x".repeat(200)).length)
        assertEquals("Given", NoteFiles.resolveTitle(" Given ", "# Other"))
        assertEquals("Other", NoteFiles.resolveTitle("  ", "# Other"))
    }

    @Test fun importableFiles() {
        assertTrue(NoteFiles.isImportable("a.md"))
        assertTrue(NoteFiles.isImportable("A.TXT"))
        assertTrue(NoteFiles.isImportable("notes.markdown"))
        assertFalse(NoteFiles.isImportable("photo.jpg"))
        assertFalse(NoteFiles.isImportable("README"))
    }

    @Test fun importingMarkdownWithAHeading() {
        val n = NoteFiles.fromFile("whatever.md", "﻿# Trip plan\r\n\r\n- [ ] book\r\n- [ ] pack\r\n")
        assertEquals("Trip plan", n.title)
        assertEquals("- [ ] book\n- [ ] pack", n.content)
        assertFalse(n.truncated)
    }

    @Test fun importingPlainText() {
        val n = NoteFiles.fromFile("meeting_notes.txt", "line one\nline two\n")
        assertEquals("meeting notes", n.title)
        assertEquals("line one\nline two", n.content)
        val empty = NoteFiles.fromFile(".txt", "")
        assertEquals(NoteFiles.UNTITLED, empty.title)
        assertEquals("", empty.content)
    }

    @Test fun importIsCapped() {
        val n = NoteFiles.fromFile("big.txt", "y".repeat(NoteFiles.MAX_CONTENT + 10))
        assertTrue(n.truncated)
        assertEquals(NoteFiles.MAX_CONTENT, n.content.length)
    }

    @Test fun exportNamesAndBodies() {
        assertEquals("Trip plan.md", NoteFiles.exportName("Trip plan", "md"))
        assertEquals("a_b_c.txt", NoteFiles.exportName("a/b:c", ".txt"))
        assertEquals("note.md", NoteFiles.exportName("  ", "md"))
        assertEquals("# Trip\n\n- [ ] book\n", NoteFiles.markdown("Trip", "- [ ] book\n\n"))
        assertEquals("# Trip\n\nbody\n", NoteFiles.markdown("Trip", "# Trip\n\nbody"))       // heading not doubled
        assertEquals("body\n", NoteFiles.markdown("", "body"))
        assertEquals("Trip\n\n[ ] book\n", NoteFiles.plainText("Trip", "- [ ] book"))
    }

    @Test fun exportThenImportRoundTrip() {
        val back = NoteFiles.fromFile("x.md", NoteFiles.markdown("Trip plan", "para\n\n- [x] done"))
        assertEquals("Trip plan", back.title)
        assertEquals("para\n\n- [x] done", back.content)
    }

    // ── Editor helpers ──

    @Test fun wrappingASelection() {
        assertEquals(EditorOps.Edit("a **bold** c", 4, 8), EditorOps.wrap("a bold c", 2, 6, "**"))
        assertEquals(EditorOps.Edit("a **bold** c", 4, 8), EditorOps.wrap("a bold c", 6, 2, "**"))    // reversed selection
        assertEquals(EditorOps.Edit("ab``", 3, 3), EditorOps.wrap("ab", 2, 2, "`"))
        assertEquals(EditorOps.Edit("**", 1, 1), EditorOps.wrap("", 5, 9, "*"))                       // out-of-range is clamped
    }

    @Test fun togglingALinePrefix() {
        assertEquals(EditorOps.Edit("one\n- [ ] two", 13, 13), EditorOps.toggleLinePrefix("one\ntwo", 7, "- [ ] "))
        assertEquals(EditorOps.Edit("one\ntwo", 7, 7), EditorOps.toggleLinePrefix("one\n- [ ] two", 13, "- [ ] "))
        assertEquals(EditorOps.Edit("# ", 2, 2), EditorOps.toggleLinePrefix("", 0, "# "))
        assertEquals(EditorOps.Edit("# one\ntwo", 2, 2), EditorOps.toggleLinePrefix("one\ntwo", 0, "# "))
        assertEquals(EditorOps.Edit("one\n# ", 6, 6), EditorOps.toggleLinePrefix("one\n", 4, "# "))
    }
}
