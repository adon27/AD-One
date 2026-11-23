package com.adone.app.feature.worklog

import com.adone.app.feature.worklog.data.WorkStore
import com.adone.app.feature.worklog.domain.WorkData
import com.adone.app.feature.worklog.domain.WorkEntry
import com.adone.app.feature.worklog.domain.WorkExport
import com.adone.app.feature.worklog.domain.WorkJson
import com.adone.app.feature.worklog.domain.WorkRules
import com.adone.app.feature.worklog.domain.WorkTimer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate

class WorkExportAndStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).toEpochDay()
    private val a = WorkEntry("a", day(2026, 11, 23), "Acme, Inc.", "Fixed the \"contact\" form", 90, true, 100_000, listOf("wordpress", "forms"), "T-12", 1, 1)
    private val b = WorkEntry("b", day(2026, 11, 24), "Beta", "Call", 30, false, 0, emptyList(), "", 2, 2)

    // ---- CSV ----

    @Test fun cells_are_quoted_and_quotes_doubled() {
        assertEquals("\"plain\"", WorkExport.cell("plain"))
        assertEquals("\"a,b\"", WorkExport.cell("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", WorkExport.cell("say \"hi\""))
        assertEquals("\"line1\nline2\"", WorkExport.cell("line1\nline2"))
        assertEquals("\"\"", WorkExport.cell(""))
        assertEquals("\"ab\"", WorkExport.cell("a\u0000b"))
    }

    @Test fun cells_that_look_like_formulas_are_neutralised() {
        assertEquals("\"'=SUM(A1:A9)\"", WorkExport.cell("=SUM(A1:A9)"))
        assertEquals("\"'+1+1\"", WorkExport.cell("+1+1"))
        assertEquals("\"'-2+3\"", WorkExport.cell("-2+3"))
        assertEquals("\"'@cmd\"", WorkExport.cell("@cmd"))
        assertEquals("\"'  =1+1\"", WorkExport.cell("  =1+1"))
        assertEquals("\"'\t=1\"", WorkExport.cell("\t=1"))
        assertEquals("\"'\rx\"", WorkExport.cell("\rx"))
        assertEquals("\"'=HYPERLINK(\"\"http://x\"\",\"\"y\"\")\"", WorkExport.cell("=HYPERLINK(\"http://x\",\"y\")"))
        // Ordinary text that merely contains these characters is left alone.
        assertEquals("\"a=b\"", WorkExport.cell("a=b"))
        assertEquals("\"T-12\"", WorkExport.cell("T-12"))
        assertEquals("\"me@example.com\"", WorkExport.cell("me@example.com"))
    }

    @Test fun csv_has_a_header_and_one_line_per_entry_oldest_first() {
        val lines = WorkExport.csv(listOf(b, a)).split("\r\n")
        assertEquals(4, lines.size)
        assertEquals("", lines[3])
        assertEquals(WorkExport.HEADER.joinToString(",") { "\"$it\"" }, lines[0])
        assertEquals("\"2026-11-23\",\"Acme, Inc.\",\"Fixed the \"\"contact\"\" form\",90,1.50,\"Yes\",1000.00,1500.00,\"wordpress, forms\",\"T-12\"", lines[1])
        assertEquals("\"2026-11-24\",\"Beta\",\"Call\",30,0.50,\"No\",0.00,0.00,\"\",\"\"", lines[2])
    }

    @Test fun csv_guards_every_free_text_column() {
        val evil = WorkEntry("x", day(2026, 1, 1), "=cmd|' /C calc'!A0", "+SUM(1)", 60, true, 0, listOf("@tag"), "-1")
        val line = WorkExport.csv(listOf(evil)).split("\r\n")[1]
        assertTrue(line.contains("\"'=cmd|' /C calc'!A0\""))
        assertTrue(line.contains("\"'+SUM(1)\""))
        assertTrue(line.contains("\"'@tag\""))
        assertTrue(line.endsWith("\"'-1\""))
        assertEquals("only the header", 2, WorkExport.csv(emptyList()).split("\r\n").size)
    }

    // ---- Report ----

    @Test fun report_has_totals_clients_and_entries() {
        val text = WorkExport.report(listOf(b, a), day(2026, 11, 23), day(2026, 11, 29), "Rs ")
        assertTrue(text.startsWith("Work report\n2026-11-23 to 2026-11-29\n"))
        assertTrue(text.contains("Total: 2h (2.00 h) in 2 entries"))
        assertTrue(text.contains("Billable: 1h 30m (1.50 h)"))
        assertTrue(text.contains("Amount: Rs 1,500.00"))
        assertTrue(text.contains("- Acme, Inc.: 1h 30m, Rs 1,500.00"))
        assertTrue(text.contains("- Beta: 30m (billable 0m)"))
        assertTrue(text.contains("2026-11-23 (Mon)"))
        assertTrue(text.contains("Acme, Inc.: Fixed the \"contact\" form [T-12]  #wordpress #forms"))
        assertTrue(text.contains("Beta: Call (not billable)"))
        assertTrue(text.indexOf("2026-11-23 (Mon)") < text.indexOf("2026-11-24 (Tue)"))
    }

    @Test fun report_of_an_empty_period_says_so() {
        val text = WorkExport.report(emptyList(), 0, 6, "$")
        assertTrue(text.contains("Total: 0m (0.00 h) in 0 entries"))
        assertTrue(text.contains("No work was logged in this period."))
        assertFalse(text.contains("Amount:"))
        assertEquals("worklog_2026-11-01_to_2026-11-30.csv", WorkExport.fileName(day(2026, 11, 1), day(2026, 11, 30), "csv"))
        assertEquals("1970-01-01", WorkExport.isoDate(-99))
    }

    // ---- JSON ----

    @Test fun data_survives_encode_and_decode() {
        val data = WorkData(listOf(a, b), WorkTimer(1_700_000_000_000, "Acme", "Deploy", false, 250_000, listOf("ops"), "REL-1"))
        assertEquals(data, WorkJson.fromText(WorkJson.toText(data)))
        assertEquals(WorkData(), WorkJson.fromText(WorkJson.toText(WorkData())))
        assertEquals(WorkData(), WorkJson.fromText(""))
        assertEquals(WorkData(), WorkJson.fromText("  \n"))
        assertEquals(WorkData(), WorkJson.fromText("{}"))
        assertTrue(WorkJson.toText(data).contains("\"v\":1"))
    }

    @Test fun damaged_text_is_reported_not_thrown() {
        for (bad in listOf("{", "[]", "[1,2]", "null", "hello", "{\"entries\":", "\u0000\u0001", "{\"entries\":[" + "[".repeat(5000))) {
            assertNull("should be damaged: ${bad.take(20)}", WorkJson.fromText(bad))
        }
        assertNull(WorkJson.fromText("{\"a\":" + "{\"a\":".repeat(100) + "1" + "}".repeat(101)))
    }

    @Test fun hostile_values_are_dropped_or_brought_into_range() {
        val text = """
            {"v": 99, "entries": [
              {"id":"ok-1","day":20000,"client":"A","task":"T","minutes":999999,"rate":-5,"billable":"maybe","tags":"nope","createdAt":-3},
              {"id":"ok-1","day":20001,"client":"dup","task":"T","minutes":5},
              {"id":"../../etc","day":20000,"client":"B","task":"T","minutes":0},
              {"id":"","day":20000,"minutes":5},
              {"id":"far","day":99999999999,"minutes":5},
              {"id":"neg","day":-4,"minutes":5},
              {"id":"big","day":1,"client":"${"c".repeat(5000)}","task":"x\u0000y","minutes":"12","rate":1e30,"tags":[1,null,"a,b","${"t".repeat(100)}"],"ticket":{"x":1}},
              "text", 5, null, []
            ], "timer": {"startedAt": -1, "client": "X"}, "junk": [[[[1]]]]}
        """.trimIndent()
        val data = WorkJson.fromText(text)
        assertNotNull(data)
        val e = data!!.entries
        assertEquals(listOf("ok-1", "etc", "big"), e.map { it.id })
        assertEquals(WorkRules.MAX_MINUTES, e[0].minutes)
        assertEquals(0L, e[0].rateMinor)
        assertEquals(0L, e[0].createdAt)
        assertTrue(e[0].tags.isEmpty())
        assertEquals("A", e[0].client)
        assertEquals(1, e[1].minutes)
        assertEquals(WorkRules.MAX_CLIENT, e[2].client.length)
        assertEquals("xy", e[2].task)
        assertEquals(12, e[2].minutes)
        assertTrue(e[2].rateMinor in 0..com.adone.app.core.util.Money.MAX_MINOR)
        assertTrue(e[2].tags.size <= WorkRules.MAX_TAGS && e[2].tags.all { it.length <= WorkRules.MAX_TAG && !it.contains(',') })
        assertTrue(e[2].ticket.length <= WorkRules.MAX_TICKET)
        assertNull(data.timer)
    }

    @Test fun no_more_entries_are_read_than_the_limit() {
        val many = WorkData(List(WorkRules.MAX_ENTRIES + 50) { WorkEntry("id$it", 100, "c", "t", 1) })
        assertEquals(WorkRules.MAX_ENTRIES, WorkJson.fromText(WorkJson.toText(many))!!.entries.size)
        val raw = "{\"entries\":[" + (0 until WorkRules.MAX_ENTRIES + 50).joinToString(",") { "{\"id\":\"i$it\",\"day\":1,\"minutes\":1}" } + "]}"
        assertEquals(WorkRules.MAX_ENTRIES, WorkJson.fromText(raw)!!.entries.size)
    }

    // ---- Store ----

    @Test fun store_saves_and_a_new_instance_reads_it_back() = runBlocking {
        val dir = File(tmp.root, "worklog")
        val store = WorkStore(dir)
        assertNull(store.state.value)
        assertEquals(WorkData(), store.load())
        assertTrue(store.update { it.copy(entries = it.entries + a) })
        assertTrue(store.update { it.copy(entries = it.entries + b, timer = WorkTimer(5, "Acme")) })   // replaces the existing file
        assertEquals(listOf("a", "b"), store.state.value!!.entries.map { it.id })
        assertFalse(File(dir, "worklog.json.tmp").exists())

        val again = WorkStore(dir).load()
        assertEquals(listOf(a, b), again.entries)
        assertEquals(WorkTimer(5, "Acme"), again.timer)
    }

    @Test fun damaged_file_is_moved_aside_and_the_log_starts_empty() = runBlocking {
        val dir = File(tmp.root, "worklog").apply { mkdirs() }
        File(dir, "worklog.json").writeText("{\"entries\":[{\"id\":")
        val store = WorkStore(dir)
        assertEquals(WorkData(), store.load())
        assertFalse(File(dir, "worklog.json").exists())
        assertEquals("{\"entries\":[{\"id\":", File(dir, "worklog.json.damaged").readText())
        // The log is usable straight away.
        assertTrue(store.update { it.copy(entries = listOf(a)) })
        assertEquals(listOf(a), WorkStore(dir).load().entries)
    }

    @Test fun update_without_a_change_writes_nothing() = runBlocking {
        val dir = File(tmp.root, "worklog")
        val store = WorkStore(dir)
        assertTrue(store.update { it })
        assertFalse(File(dir, "worklog.json").exists())
        assertEquals(WorkData(), store.state.value)
    }

    @Test fun a_folder_that_cannot_be_written_reports_failure_and_keeps_the_old_state() = runBlocking {
        // A plain file where the folder should be: every write fails.
        val blocked = tmp.newFile("not-a-folder")
        val store = WorkStore(File(blocked, "worklog"))
        assertEquals(WorkData(), store.load())
        assertFalse(store.update { it.copy(entries = listOf(a)) })
        assertEquals(WorkData(), store.state.value)
    }
}
