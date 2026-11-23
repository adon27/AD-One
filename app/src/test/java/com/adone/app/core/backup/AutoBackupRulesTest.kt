package com.adone.app.core.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** Schedule, file names, retention and the "no backup for a week" rule of the automatic backup. */
class AutoBackupRulesTest {
    private val day = 24L * 60 * 60 * 1000

    // ───────────── schedule and constraints ─────────────

    @Test fun theDefaultPlanIsTheScheduleUsedBeforeTheOptionsExisted() {
        val plan = AutoBackupRules.plan("daily", unmeteredOnly = false, chargingOnly = false)
        assertEquals(AutoBackupRules.Plan(), plan)
        assertEquals(1L, plan.intervalDays)
        assertFalse("a local folder needs no network", plan.unmeteredOnly)
        assertFalse(plan.chargingOnly)
        assertTrue(plan.batteryNotLow)
    }

    @Test fun optionsSelectIntervalAndConstraints() {
        assertEquals(7L, AutoBackupRules.plan("weekly", false, false).intervalDays)
        assertTrue(AutoBackupRules.plan("daily", true, false).unmeteredOnly)
        assertFalse(AutoBackupRules.plan("daily", true, false).chargingOnly)
        assertTrue(AutoBackupRules.plan("weekly", false, true).chargingOnly)
        assertFalse(AutoBackupRules.plan("weekly", false, true).unmeteredOnly)
        val both = AutoBackupRules.plan("weekly", true, true)
        assertTrue(both.unmeteredOnly && both.chargingOnly && both.batteryNotLow)
    }

    @Test fun unknownValuesFallBackToTheDefaults() {
        assertEquals(1L, AutoBackupRules.plan("hourly", false, false).intervalDays)
        assertEquals(1L, AutoBackupRules.plan("", false, false).intervalDays)
        assertEquals("daily", AutoBackupRules.frequency("WEEKLY"))
        assertEquals("weekly", AutoBackupRules.frequency("weekly"))
        for (ok in listOf(3, 7, 14, 30)) assertEquals(ok, AutoBackupRules.keep(ok))
        for (bad in listOf(0, -1, 1, 5, 31, 1000)) assertEquals(7, AutoBackupRules.keep(bad))
    }

    // ───────────── names ─────────────

    @Test fun namesCarryDateAndTimeAndParseBack() {
        val name = AutoBackupRules.newName(LocalDateTime.of(2026, 11, 23, 4, 5, 9))
        assertEquals("adone-backup-2026-11-23-040509.adone", name)
        assertEquals("2026-11-23" to "040509", AutoBackupRules.parse(name))
        assertEquals("2026-11-23" to null, AutoBackupRules.parse("adone-backup-2026-11-23.adone"))
        for (foreign in listOf(
            "holiday.jpg", "adone-backup-2026-11-23.adone.bak", "adone-backup-2026-11-23 (1).adone", "adone-backup-.adone",
            "my-adone-backup-2026-11-23.adone", "adone-backup-2026-11-23-0405.adone", "adone-export-2026-11-23.zip", "",
        )) assertNull(foreign, AutoBackupRules.parse(foreign))
    }

    // ───────────── retention ─────────────

    private fun auto(date: String, time: String = "030000") = "adone-backup-$date-$time.adone"

    @Test fun theNewestCopiesStayAndForeignFilesAreNeverTouched() {
        val names = (10..20).map { auto("2026-11-$it") } + listOf("notes.txt", "adone-backup-old.adone", "photo.jpg")
        val doomed = AutoBackupRules.toDelete(names, keep = 7, justWritten = auto("2026-11-20"))
        assertEquals((10..13).map { auto("2026-11-$it") }, doomed)
        assertEquals(emptyList<String>(), AutoBackupRules.toDelete(names, keep = 14, justWritten = auto("2026-11-20")))
        assertEquals(8, AutoBackupRules.toDelete(names, keep = 3, justWritten = auto("2026-11-20")).size)
        assertEquals(emptyList<String>(), AutoBackupRules.toDelete(listOf("notes.txt"), 3, null))
        assertEquals(emptyList<String>(), AutoBackupRules.toDelete(emptyList(), 3, null))
    }

    @Test fun onlyTheNewestCopyOfADayIsKept() {
        val names = listOf(
            auto("2026-11-23", "090000"), auto("2026-11-23", "120000"), auto("2026-11-23", "153000"),
            auto("2026-11-22"), auto("2026-11-21"),
        )
        // Three runs today do not push the earlier days out, even with only 3 copies kept.
        assertEquals(
            listOf(auto("2026-11-23", "090000"), auto("2026-11-23", "120000")),
            AutoBackupRules.toDelete(names, keep = 3, justWritten = auto("2026-11-23", "153000")),
        )
    }

    @Test fun theCopyJustWrittenIsNeverDeleted() {
        // The clock went backwards: the new file sorts as the oldest, and an "older" run of the same day looks newer.
        val written = auto("2026-11-01", "010000")
        val names = listOf(written, auto("2026-11-01", "230000"), auto("2026-11-10"), auto("2026-11-11"), auto("2026-11-12"))
        val doomed = AutoBackupRules.toDelete(names, keep = 3, justWritten = written)
        assertFalse(written in doomed)
        assertTrue(auto("2026-11-01", "230000") in doomed)
        assertEquals(4, names.size - doomed.size) // the three newest plus the one just written
        // keep is never treated as less than one
        assertEquals(emptyList<String>(), AutoBackupRules.toDelete(listOf(written), keep = 0, justWritten = written))
    }

    @Test fun olderOnePerDayNamesCountButAreNotMergedWithTodaysRun() {
        // Before this version automatic backups (and manual ones saved with the suggested name) had no time in the name.
        val legacyToday = "adone-backup-2026-11-23.adone"
        val names = listOf(legacyToday, auto("2026-11-23", "030000"), "adone-backup-2026-11-22.adone", "adone-backup-2026-11-21.adone", "adone-backup-2026-11-20.adone")
        val doomed = AutoBackupRules.toDelete(names, keep = 3, justWritten = auto("2026-11-23", "030000"))
        assertEquals(listOf("adone-backup-2026-11-20.adone", "adone-backup-2026-11-21.adone"), doomed)
        assertFalse("a same-day file without a time is a different backup, not a duplicate run", legacyToday in doomed)
    }

    // ───────────── stale backup ─────────────

    @Test fun staleOnlyAfterMoreThanSevenDaysWithoutSuccess() {
        val now = 1_800_000_000_000L
        assertFalse(AutoBackupRules.isStale(true, "daily", lastSuccessAt = now - 7 * day, enabledAt = now - 100 * day, now = now))
        assertTrue(AutoBackupRules.isStale(true, "daily", lastSuccessAt = now - 7 * day - 1, enabledAt = now - 100 * day, now = now))
        assertFalse(AutoBackupRules.isStale(true, "daily", lastSuccessAt = now - day, enabledAt = now - 100 * day, now = now))
        assertEquals(8, AutoBackupRules.daysWithout(now - 8 * day - 5, now - 100 * day, now))
    }

    @Test fun neverStaleWhileSwitchedOff() {
        val now = 1_800_000_000_000L
        assertFalse(AutoBackupRules.isStale(false, "daily", lastSuccessAt = now - 400 * day, enabledAt = now - 500 * day, now = now))
        assertFalse(AutoBackupRules.isStale(false, "daily", 0, 0, now))
    }

    @Test fun theClockStartsWhenItWasSwitchedOn() {
        val now = 1_800_000_000_000L
        // Enabled two days ago, nothing has succeeded yet: too early to warn.
        assertFalse(AutoBackupRules.isStale(true, "daily", lastSuccessAt = 0, enabledAt = now - 2 * day, now = now))
        // Enabled eight days ago and still nothing: warn.
        assertTrue(AutoBackupRules.isStale(true, "daily", lastSuccessAt = 0, enabledAt = now - 8 * day, now = now))
        // Switched off and on again yesterday: the old success from a month ago does not count against it.
        assertFalse(AutoBackupRules.isStale(true, "daily", lastSuccessAt = now - 30 * day, enabledAt = now - day, now = now))
        // Set up before the clock existed and nothing recorded: unknown, so no warning (the caller starts the clock).
        assertFalse(AutoBackupRules.isStale(true, "daily", 0, 0, now))
        assertEquals(0, AutoBackupRules.daysWithout(0, 0, now))
    }

    @Test fun aWeeklyScheduleGetsAFewDaysOfSlack() {
        val now = 1_800_000_000_000L
        assertFalse(AutoBackupRules.isStale(true, "weekly", lastSuccessAt = now - 8 * day, enabledAt = 0, now = now))
        assertFalse(AutoBackupRules.isStale(true, "weekly", lastSuccessAt = now - 10 * day, enabledAt = 0, now = now))
        assertTrue(AutoBackupRules.isStale(true, "weekly", lastSuccessAt = now - 10 * day - 1, enabledAt = 0, now = now))
    }

    @Test fun theWarningIsRepeatedAtMostOnceADay() {
        val now = 1_800_000_000_000L
        assertTrue(AutoBackupRules.shouldRemind(0, now))
        assertFalse(AutoBackupRules.shouldRemind(now - 60_000, now))
        assertFalse(AutoBackupRules.shouldRemind(now - day + 1, now))
        assertTrue(AutoBackupRules.shouldRemind(now - day, now))
        assertTrue("a clock set back must not silence the warning for ever", AutoBackupRules.shouldRemind(now + 5 * day, now))
    }
}
