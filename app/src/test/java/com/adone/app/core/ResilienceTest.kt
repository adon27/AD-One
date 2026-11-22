package com.adone.app.core

import com.adone.app.core.resilience.CrashLog
import com.adone.app.core.resilience.CrashPolicy
import com.adone.app.core.resilience.HealReport
import com.adone.app.core.resilience.HealStep
import com.adone.app.core.resilience.RecordRepairs
import com.adone.app.core.resilience.SafetyCopyPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ResilienceTest {
    // ───────── how to respond to repeated failures ─────────

    @Test fun responseIsGradedRecoverThenRestartThenSafeMode() {
        val now = 1_000_000L
        assertEquals(CrashPolicy.Action.RECOVER, CrashPolicy.decide(emptyList(), now))
        assertEquals(CrashPolicy.Action.RESTART_PROCESS, CrashPolicy.decide(listOf(now - 5_000), now))
        assertEquals(CrashPolicy.Action.SAFE_MODE, CrashPolicy.decide(listOf(now - 20_000, now - 5_000), now))
        assertEquals(CrashPolicy.Action.SAFE_MODE, CrashPolicy.decide(listOf(now - 30_000, now - 20_000, now - 5_000), now))
    }

    @Test fun oldFailuresAreForgottenSoAnOccasionalProblemNeverLeadsToSafeMode() {
        val now = 10_000_000L
        val old = listOf(now - CrashPolicy.WINDOW_MS - 1, now - 5 * CrashPolicy.WINDOW_MS)
        assertEquals(CrashPolicy.Action.RECOVER, CrashPolicy.decide(old, now))
        assertEquals(emptyList<Long>(), CrashPolicy.prune(old, now))
        assertEquals(listOf(now - 1_000), CrashPolicy.prune(old + (now - 1_000), now))
    }

    @Test fun aClockSetBackwardsDoesNotCountFutureTimestamps() {
        val now = 1_000_000L
        assertEquals(CrashPolicy.Action.RECOVER, CrashPolicy.decide(listOf(now + 50_000, now + 90_000), now))
    }

    // ───────── the local problem journal ─────────

    private fun tempLog() = CrashLog(File.createTempFile("journal", ".json").apply { delete(); deleteOnExit() })

    @Test fun journalKeepsNewestFirstAndIsCapped() {
        val log = tempLog()
        repeat(CrashLog.MAX_ENTRIES + 15) { i -> log.add(CrashLog.describe(IllegalStateException("n$i"), "finance", "screen", "Recovered", now = i.toLong())) }
        val all = log.read()
        assertEquals(CrashLog.MAX_ENTRIES, all.size)
        assertEquals((CrashLog.MAX_ENTRIES + 14).toLong(), all.first().at)
        assertEquals("java.lang.IllegalStateException", all.first().error)
        assertTrue(all.first().frames.isNotEmpty())
    }

    @Test fun journalRecordsTheRootCauseAndSurvivesCauseCycles() {
        val root = java.io.IOException("disk  full\n now")
        val e = CrashLog.describe(RuntimeException("outer", IllegalArgumentException("mid", root)), "pdf_tools", "action", "Contained")
        assertEquals("java.io.IOException", e.error)
        assertEquals("disk full now", e.message)
        val a = RuntimeException("a"); val b = RuntimeException("b", a); a.initCause(b)
        CrashLog.describe(a, "x", "y", "z") // must terminate
    }

    @Test fun aDamagedJournalIsReplacedNotFatal() {
        val f = File.createTempFile("journal", ".json").apply { deleteOnExit() }
        f.writeText("{ this is not json ]]")
        val log = CrashLog(f)
        assertEquals(0, log.read().size)
        log.add(CrashLog.describe(OutOfMemoryError("big"), "image_tools", "background", "Contained"))
        assertEquals(1, log.read().size)
        f.writeBytes(ByteArray(300) { 0 })
        assertEquals(0, CrashLog(f).read().size)
    }

    @Test fun diagnosticsTextNamesErrorTypesOnly() {
        val log = tempLog()
        assertTrue(log.asText("1.3.0").contains("No problems recorded"))
        log.add(CrashLog.describe(StackOverflowError(), "vault", "action", "Contained"))
        val text = log.asText("1.3.0")
        assertTrue(text.contains("StackOverflowError")); assertTrue(text.contains("vault")); assertTrue(text.contains("1.3.0"))
        log.clear()
        assertEquals(0, log.read().size)
    }

    // ───────── safety copies ─────────

    @Test fun safetyCopyIsDueDailyAndWhenTheClockWentBackwards() {
        val now = 100L * 24 * 60 * 60 * 1000
        assertTrue(SafetyCopyPolicy.isDue(null, now))
        assertFalse(SafetyCopyPolicy.isDue(now - 60_000, now))
        assertFalse(SafetyCopyPolicy.isDue(now - 19 * 60 * 60 * 1000L, now))
        assertTrue(SafetyCopyPolicy.isDue(now - 20 * 60 * 60 * 1000L, now))
        assertTrue(SafetyCopyPolicy.isDue(now + 5_000, now))
    }

    @Test fun onlyTheNewestThreeCopiesAreKept() {
        assertEquals(emptyList<Long>(), SafetyCopyPolicy.toDelete(listOf(3, 1, 2)))
        assertEquals(listOf(2L, 1L), SafetyCopyPolicy.toDelete(listOf(3, 1, 5, 2, 4)))
    }

    @Test fun copyFileNamesRoundTripAndForeignFilesAreIgnored() {
        val at = 1_795_000_000_000L
        assertEquals(at, SafetyCopyPolicy.timestampOf(SafetyCopyPolicy.fileName(at)))
        for (name in listOf("damaged-1795000000000.db", "snapshot.tmp", "adone-.db", "adone-12.db", "adone-1795000000000.db-wal", "../adone-1795000000000.db")) {
            assertNull(name, SafetyCopyPolicy.timestampOf(name))
        }
    }

    // ───────── self-check report ─────────

    @Test fun healReportRoundTripsThroughItsStoredForm() {
        val r = HealReport(42, listOf(HealStep("Database file", true, "Passed"), HealStep("Records", true, "Removed 2 entries\tleft\nbehind", repaired = true), HealStep("Safety copy", false, "Could not be made")))
        val back = HealReport.decode(42, r.encode())
        assertEquals(3, back.steps.size)
        assertEquals("Removed 2 entries left behind", back.steps[1].detail)
        assertTrue(back.steps[1].repaired); assertFalse(back.allOk); assertEquals(1, back.repairs.size)
        assertEquals(0, HealReport.decode(1, "").steps.size)
        assertEquals(0, HealReport.decode(1, "garbage without tabs").steps.size)
    }

    @Test fun recordRepairsOnlyEverTombstoneAndCoverEachChildTableOnce() {
        assertEquals(RecordRepairs.CHILDREN.size, RecordRepairs.CHILDREN.map { it.first }.toSet().size)
        for ((child, column, parent) in RecordRepairs.CHILDREN) {
            val sql = RecordRepairs.orphanSql(child, column, parent)
            assertTrue(sql.startsWith("UPDATE")); assertFalse(sql.contains("DELETE", ignoreCase = false))
            assertTrue(sql.contains("deleted = 0")); assertTrue(sql.contains("updatedAt = ?"))
        }
        assertTrue(RecordRepairs.UPI_SQL.contains("'UNCONFIRMED'")); assertFalse(RecordRepairs.UPI_SQL.contains("SUCCESS"))
    }
}
