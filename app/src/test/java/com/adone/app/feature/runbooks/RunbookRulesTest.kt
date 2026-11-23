package com.adone.app.feature.runbooks

import com.adone.app.feature.runbooks.data.RunbooksStore
import com.adone.app.feature.runbooks.domain.Run
import com.adone.app.feature.runbooks.domain.RunStep
import com.adone.app.feature.runbooks.domain.Runbook
import com.adone.app.feature.runbooks.domain.RunbookJson
import com.adone.app.feature.runbooks.domain.RunbookRules
import com.adone.app.feature.runbooks.domain.RunbookTemplates
import com.adone.app.feature.runbooks.domain.RunbooksData
import com.adone.app.feature.runbooks.domain.Step
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RunbookRulesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val book = Runbook(
        id = "b1", title = "Launch", description = "Go live", tag = "Launch",
        steps = listOf(Step("s1", "Back up", "Off the server"), Step("s2", "Check DNS", "", "dig +short example.com"), Step("s3", "Tell the client")),
        createdAt = 1, updatedAt = 2,
    )
    private fun ids(): () -> String { var n = 0; return { "new${n++}" } }

    // ---- Reorder ----

    @Test fun steps_can_be_moved_up_and_down() {
        val l = listOf("a", "b", "c", "d")
        assertEquals(listOf("b", "a", "c", "d"), RunbookRules.move(l, 0, 1))
        assertEquals(listOf("a", "c", "b", "d"), RunbookRules.move(l, 2, 1))
        assertEquals(listOf("b", "c", "d", "a"), RunbookRules.move(l, 0, 3))
        assertEquals(listOf("d", "a", "b", "c"), RunbookRules.move(l, 3, 0))
        assertEquals(l.sorted(), RunbookRules.move(l, 1, 3).sorted())
    }

    @Test fun a_move_outside_the_list_changes_nothing() {
        val l = listOf("a", "b", "c")
        assertSame(l, RunbookRules.move(l, 0, -1))
        assertSame(l, RunbookRules.move(l, 2, 3))
        assertSame(l, RunbookRules.move(l, -1, 0))
        assertSame(l, RunbookRules.move(l, 5, 0))
        assertSame(l, RunbookRules.move(l, 1, 1))
        assertTrue(RunbookRules.move(emptyList<String>(), 0, 0).isEmpty())
    }

    // ---- Duplicate ----

    @Test fun a_duplicate_is_a_separate_copy_with_new_ids() {
        val copy = RunbookRules.duplicate(book, listOf("Launch"), 99, ids())
        assertEquals("Launch (copy)", copy.title)
        assertEquals("new0", copy.id)
        assertEquals(listOf("new1", "new2", "new3"), copy.steps.map { it.id })
        assertEquals(book.steps.map { Triple(it.text, it.note, it.command) }, copy.steps.map { Triple(it.text, it.note, it.command) })
        assertEquals(book.description, copy.description); assertEquals(book.tag, copy.tag)
        assertEquals(99L, copy.createdAt); assertEquals(99L, copy.updatedAt)
        assertEquals("b1", book.id)   // the original is untouched
    }

    @Test fun copy_titles_do_not_repeat_and_stay_within_the_limit() {
        assertEquals("Launch (copy)", RunbookRules.copyTitle("Launch", emptyList()))
        assertEquals("Launch (copy 2)", RunbookRules.copyTitle("Launch", listOf("Launch", "launch (COPY)")))
        assertEquals("Launch (copy 3)", RunbookRules.copyTitle("Launch (copy)", listOf("Launch", "Launch (copy)", "Launch (copy 2)")))
        assertEquals("Launch (copy)", RunbookRules.copyTitle("Launch (copy 7)", listOf("Launch (copy 7)")))
        assertEquals("Runbook (copy)", RunbookRules.copyTitle("  ", emptyList()))
        val long = RunbookRules.copyTitle("x".repeat(RunbookRules.MAX_TITLE), emptyList())
        assertEquals(RunbookRules.MAX_TITLE, long.length)
        assertTrue(long.endsWith(" (copy)"))
    }

    // ---- Runs ----

    @Test fun a_run_copies_the_steps_and_starts_with_nothing_done() {
        val run = RunbookRules.startRun(book, 1000, "r1")
        assertEquals("r1", run.id); assertEquals("b1", run.runbookId); assertEquals("Launch", run.title)
        assertEquals(listOf("Back up", "Check DNS", "Tell the client"), run.steps.map { it.text })
        assertEquals("dig +short example.com", run.steps[1].command)
        assertEquals(1000L, run.startedAt); assertEquals(0L, run.finishedAt)
        assertEquals(0, RunbookRules.doneCount(run))
        assertEquals(0f, RunbookRules.progress(run), 0f)
        assertFalse(RunbookRules.isComplete(run))
        assertEquals("0 of 3 done", RunbookRules.progressText(run))
    }

    @Test fun ticking_steps_records_the_time_and_moves_progress() {
        var run = RunbookRules.startRun(book, 1000, "r1")
        run = RunbookRules.toggle(run, 1, 2000)
        assertEquals(listOf(0L, 2000L, 0L), run.steps.map { it.doneAt })
        assertEquals(1f / 3, RunbookRules.progress(run), 0.0001f)
        assertEquals("1 of 3 done", RunbookRules.progressText(run))
        run = RunbookRules.toggle(run, 0, 3000)
        run = RunbookRules.toggle(run, 2, 4000)
        assertTrue(RunbookRules.isComplete(run))
        assertEquals(1f, RunbookRules.progress(run), 0f)
        assertEquals("All 3 done", RunbookRules.progressText(run))
        // Ticking again clears it.
        run = RunbookRules.toggle(run, 1, 5000)
        assertEquals(listOf(3000L, 0L, 4000L), run.steps.map { it.doneAt })
        assertFalse(RunbookRules.isComplete(run))
        // A tick at time 0 still counts as done.
        assertEquals(1L, RunbookRules.toggle(run, 1, 0).steps[1].doneAt)
    }

    @Test fun a_wrong_index_or_a_finished_run_changes_nothing() {
        val run = RunbookRules.startRun(book, 1000, "r1")
        assertSame(run, RunbookRules.toggle(run, -1, 5))
        assertSame(run, RunbookRules.toggle(run, 3, 5))
        val done = RunbookRules.finish(run, 9000)
        assertEquals(9000L, done.finishedAt)
        assertSame(done, RunbookRules.toggle(done, 0, 9500))
        assertSame(done, RunbookRules.finish(done, 9999))
        val again = RunbookRules.reopen(done)
        assertEquals(0L, again.finishedAt)
        assertEquals(9600L, RunbookRules.toggle(again, 0, 9600).steps[0].doneAt)
    }

    @Test fun a_run_without_steps_counts_as_complete() {
        val run = Run("r", "b", "Empty")
        assertEquals(1f, RunbookRules.progress(run), 0f)
        assertTrue(RunbookRules.isComplete(run))
        assertEquals("No steps", RunbookRules.progressText(run))
    }

    @Test fun history_is_newest_first_and_bounded_keeping_open_runs() {
        val old = (1..RunbookRules.MAX_RUNS).map { Run("r$it", "b", "T", startedAt = it.toLong(), finishedAt = if (it == 1) 0 else it + 1L) }
        val added = RunbookRules.withRun(old, Run("new", "b", "T", startedAt = 10_000))
        assertEquals(RunbookRules.MAX_RUNS, added.size)
        assertEquals("new", added.first().id)
        assertTrue("the oldest run is still open, so it is kept", added.any { it.id == "r1" })
        assertFalse("the oldest finished run is dropped", added.any { it.id == "r2" })
        assertEquals(added.sortedByDescending { it.startedAt }, added)
        // Adding a run that is already there replaces it.
        assertEquals(1, RunbookRules.withRun(listOf(Run("a", "b", "Old")), Run("a", "b", "New")).size)
    }

    // ---- Text ----

    @Test fun runbook_as_text() {
        val text = RunbookRules.shareText(book)
        assertEquals(
            "Launch\nTag: Launch\nGo live\n\n1. Back up\n     Off the server\n2. Check DNS\n     \$ dig +short example.com\n3. Tell the client\n",
            text,
        )
    }

    @Test fun run_as_text_shows_ticks_times_and_the_note() {
        var run = RunbookRules.startRun(book, 1000, "r1")
        run = RunbookRules.toggle(run, 0, 2000).copy(note = "DNS still on old TTL")
        val text = RunbookRules.shareText(run) { "t$it" }
        assertTrue(text.startsWith("Launch\nStarted: t1000\nIn progress\n1 of 3 done\n\n"))
        assertTrue(text.contains("[x] 1. Back up  (t2000)\n"))
        assertTrue(text.contains("[ ] 2. Check DNS\n     \$ dig +short example.com\n"))
        assertTrue(text.endsWith("\nNotes\nDNS still on old TTL\n"))
        assertTrue(RunbookRules.shareText(RunbookRules.finish(run, 7000)) { "t$it" }.contains("Finished: t7000\n"))
    }

    // ---- Validation and search ----

    @Test fun titles_and_steps_are_validated_and_cleaned() {
        assertNull(RunbookRules.titleError("Launch"))
        assertNotNull(RunbookRules.titleError("  "))
        assertNotNull(RunbookRules.titleError("x".repeat(RunbookRules.MAX_TITLE + 1)))
        assertNull(RunbookRules.stepError("Do it"))
        assertNotNull(RunbookRules.stepError(""))
        assertNotNull(RunbookRules.stepError("x".repeat(RunbookRules.MAX_STEP + 1)))
        val s = RunbookRules.step("id", "  Do\u0000 it\n", " note\nline 2 ", "cmd one\ncmd\u0007 two")
        assertEquals(Step("id", "Do it", "note\nline 2", "cmd one\ncmd two"), s)
        assertEquals(RunbookRules.MAX_COMMAND, RunbookRules.step("id", "t", "", "c".repeat(9000)).command.length)
    }

    @Test fun search_looks_at_title_description_tag_and_steps() {
        val other = Runbook("b2", "Monthly round", tag = "Maintenance", steps = listOf(Step("x", "Update plugins")), updatedAt = 9)
        assertTrue(RunbookRules.matches(book, ""))
        assertTrue(RunbookRules.matches(book, "LAUNCH"))
        assertTrue(RunbookRules.matches(book, "go live"))
        assertTrue(RunbookRules.matches(book, "dig +short"))
        assertTrue(RunbookRules.matches(book, "off the server"))
        assertFalse(RunbookRules.matches(book, "plugins"))
        assertEquals(listOf("b2", "b1"), RunbookRules.search(listOf(book, other), "a", 10).map { it.id })
        assertEquals(listOf("b2"), RunbookRules.search(listOf(book, other), "a", 1).map { it.id })
        assertTrue(RunbookRules.search(listOf(book, other), " ", 10).isEmpty())
    }

    // ---- Templates ----

    @Test fun templates_are_complete_and_within_the_limits() {
        val all = RunbookTemplates.all
        assertTrue(all.size in 5..6)
        assertEquals(all.size, all.map { it.key }.toSet().size)
        assertEquals(all.size, all.map { it.title.lowercase() }.toSet().size)
        for (t in all) {
            assertTrue(t.key, Regex("[a-z][a-z0-9-]{2,40}").matches(t.key))
            assertNull(t.key, RunbookRules.titleError(t.title))
            assertTrue(t.key, t.description.isNotBlank() && t.description.length <= RunbookRules.MAX_DESCRIPTION)
            assertTrue(t.key, t.tag.isNotBlank() && t.tag.length <= RunbookRules.MAX_TAG)
            assertTrue(t.key, t.steps.size in 6..RunbookRules.MAX_STEPS)
            assertEquals(t.key, t.steps.size, t.steps.map { it.text }.toSet().size)
            for (s in t.steps) {
                assertNull("${t.key}: ${s.text}", RunbookRules.stepError(s.text))
                assertTrue(s.text, s.note.length <= RunbookRules.MAX_NOTE && s.command.length <= RunbookRules.MAX_COMMAND)
                // Cleaning must not change a template: no control characters, no stray spaces.
                assertEquals(Step("x", s.text, s.note, s.command), RunbookRules.step("x", s.text, s.note, s.command))
            }
            assertSame(t, RunbookTemplates.byKey(t.key))
        }
        assertNull(RunbookTemplates.byKey("nope"))
        for (wanted in listOf("website-launch", "wordpress-migration", "linux-hardening", "ssl-renewal-check", "monthly-maintenance", "client-onboarding")) assertNotNull(wanted, RunbookTemplates.byKey(wanted))
    }

    @Test fun template_commands_are_safe_and_generic() {
        val risky = listOf(
            Regex("""\brm\s"""), Regex("""\bmkfs"""), Regex("""\bdd\s+if="""), Regex("""\bshutdown\b"""), Regex("""\breboot\b"""), Regex("""\bchmod\s+-R\s+777"""),
            Regex("""\|\s*(sudo\s+)?(ba)?sh\b"""), Regex("""(?i)\bdrop\s+(table|database)"""), Regex("""(?i)\btruncate\b"""), Regex("""(?i)password\s*="""), Regex("""(?i)-----BEGIN"""),
            Regex(""">\s*/dev/sd"""), Regex("""(?i)\bwget\b"""), Regex("""--force\b"""), Regex(""":\(\)\s*\{"""),
        )
        val hosts = Regex("""[a-z0-9-]+(\.[a-z0-9-]+)*\.(com|net|org|io|dev|in|co)\b""")
        for (t in RunbookTemplates.all) for (s in t.steps) {
            if (s.command.isBlank()) continue
            for (r in risky) assertFalse("${t.key}: \"${s.command}\" matches ${r.pattern}", r.containsMatchIn(s.command))
            // Only the reserved example names appear as hosts.
            for (h in hosts.findAll(s.command)) assertTrue("${t.key}: ${h.value}", h.value == "example.com" || h.value.endsWith(".example.com"))
            // The only search-and-replace is a preview.
            if (s.command.contains("search-replace")) assertTrue(s.command.contains("--dry-run"))
        }
        assertTrue("some steps carry a command to copy", RunbookTemplates.all.sumOf { t -> t.steps.count { it.command.isNotBlank() } } >= 15)
    }

    @Test fun a_template_becomes_an_ordinary_runbook() {
        val t = RunbookTemplates.all.first()
        val made = RunbookRules.fromTemplate(t, emptyList(), 50, ids())
        assertEquals(t.title, made.title); assertEquals(t.tag, made.tag); assertEquals(t.description, made.description)
        assertEquals(t.steps.map { it.text }, made.steps.map { it.text })
        assertEquals(made.steps.size, made.steps.map { it.id }.toSet().size)
        assertFalse(made.steps.any { it.id == made.id })
        assertEquals(50L, made.createdAt)
        // Adding it a second time gives a title that tells them apart.
        assertEquals(t.title + " (copy)", RunbookRules.fromTemplate(t, listOf(t.title), 50, ids()).title)
        assertNotEquals(made.title, RunbookRules.fromTemplate(t, listOf(made.title.uppercase()), 50, ids()).title)
    }

    // ---- JSON and store ----

    private val data = RunbooksData(
        runbooks = listOf(book, Runbook("b2", "Empty")),
        runs = listOf(
            Run("r2", "b1", "Launch", listOf(RunStep("Back up", "Off the server", "", 2000), RunStep("Check DNS", "", "dig +short example.com")), "note\nline", 5000, 0),
            Run("r1", "b1", "Launch", listOf(RunStep("Back up", doneAt = 1500)), "", 1000, 1600),
        ),
    )

    @Test fun data_survives_encode_and_decode() {
        assertEquals(data, RunbookJson.fromText(RunbookJson.toText(data)))
        assertEquals(RunbooksData(), RunbookJson.fromText(""))
        assertEquals(RunbooksData(), RunbookJson.fromText("{}"))
        val templates = RunbooksData(RunbookTemplates.all.map { RunbookRules.fromTemplate(it, emptyList(), 7, ids()) }.mapIndexed { i, b -> b.copy(id = "t$i", steps = b.steps.mapIndexed { j, s -> s.copy(id = "t$i-$j") }) })
        assertEquals(templates, RunbookJson.fromText(RunbookJson.toText(templates)))
    }

    @Test fun damaged_text_is_reported_not_thrown() {
        for (bad in listOf("{", "[]", "x", "{\"runbooks\":[" + "{\"steps\":[".repeat(2000), "\u0000")) assertNull(RunbookJson.fromText(bad))
    }

    @Test fun hostile_values_are_dropped_or_brought_into_range() {
        val text = """
            {"runbooks":[
              {"id":"b1","title":"Ok","tag":"${"t".repeat(500)}","steps":[
                 {"id":"s1","text":"One","command":"${"c".repeat(9000)}"},
                 {"id":"s1","text":"Duplicate id"},
                 {"id":"s2","text":""},
                 {"id":"","text":"No id"},
                 "junk", 3
               ],"createdAt":-9},
              {"id":"b1","title":"Duplicate"},
              {"id":"b2","title":""},
              {"id":"b3","title":"No steps","steps":"none"},
              null, 4
            ],"runs":[
              {"id":"r1","runbookId":"../b1","title":"","steps":[{"text":"A","doneAt":-5},{"text":""},{"note":"no text"},7],"startedAt":"abc","finishedAt":-1},
              {"id":"","title":"No id"},
              {"id":"r2","title":"Later","startedAt":50}
            ]}
        """.trimIndent()
        val d = RunbookJson.fromText(text)
        assertNotNull(d)
        assertEquals(listOf("b1", "b3"), d!!.runbooks.map { it.id })
        val b = d.runbooks[0]
        assertEquals(RunbookRules.MAX_TAG, b.tag.length)
        assertEquals(listOf("s1"), b.steps.map { it.id })
        assertEquals(RunbookRules.MAX_COMMAND, b.steps[0].command.length)
        assertEquals(0L, b.createdAt)
        assertTrue(d.runbooks[1].steps.isEmpty())
        assertEquals(listOf("r2", "r1"), d.runs.map { it.id })   // newest first
        val r = d.runs[1]
        assertEquals("b1", r.runbookId)
        assertEquals("Run", r.title)
        assertEquals(listOf(RunStep("A")), r.steps)
        assertEquals(0L, r.startedAt); assertEquals(0L, r.finishedAt)
    }

    @Test fun list_sizes_are_bounded() {
        val big = RunbooksData(
            runbooks = List(RunbookRules.MAX_RUNBOOKS + 5) { i -> Runbook("b$i", "B$i", steps = if (i == 0) List(RunbookRules.MAX_STEPS + 5) { Step("s$it", "Step $it") } else emptyList()) },
            runs = List(RunbookRules.MAX_RUNS + 5) { Run("r$it", "b0", "B0", startedAt = it.toLong()) },
        )
        val back = RunbookJson.fromText(RunbookJson.toText(big))!!
        assertEquals(RunbookRules.MAX_RUNBOOKS, back.runbooks.size)
        assertEquals(RunbookRules.MAX_STEPS, back.runbooks[0].steps.size)
        assertEquals(RunbookRules.MAX_RUNS, back.runs.size)
    }

    @Test fun store_saves_reads_back_and_survives_a_damaged_file() = runBlocking {
        val dir = File(tmp.root, "runbooks")
        val store = RunbooksStore(dir)
        assertNull(store.state.value)
        assertEquals(RunbooksData(), store.load())
        assertTrue(store.update { data })
        assertTrue(store.update { it.copy(runbooks = it.runbooks.dropLast(1)) })
        assertEquals(data.copy(runbooks = listOf(book)), RunbooksStore(dir).load())

        File(dir, "runbooks.json").writeText("[1,2,3]")
        val fresh = RunbooksStore(dir)
        assertEquals(RunbooksData(), fresh.load())
        assertEquals("[1,2,3]", File(dir, "runbooks.json.damaged").readText())
        assertTrue(fresh.update { it.copy(runbooks = listOf(book)) })
        assertEquals(listOf(book), RunbooksStore(dir).load().runbooks)
    }
}
