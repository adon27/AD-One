package com.adone.app.feature.worklog

import com.adone.app.core.util.Money
import com.adone.app.feature.worklog.domain.DayMinutes
import com.adone.app.feature.worklog.domain.WorkEntry
import com.adone.app.feature.worklog.domain.WorkRules
import com.adone.app.feature.worklog.domain.WorkTimer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class WorkRulesTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).toEpochDay()
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int = 0, z: ZoneId = zone) = LocalDateTime.of(y, mo, d, h, mi, s).atZone(z).toInstant().toEpochMilli()
    private fun entry(id: String, day: Long, client: String, minutes: Int, billable: Boolean = true, rate: Long = 0, task: String = "Work", updated: Long = 0, tags: List<String> = emptyList(), ticket: String = "") =
        WorkEntry(id, day, client, task, minutes, billable, rate, tags, ticket, createdAt = updated, updatedAt = updated)

    // ---- Durations ----

    @Test fun duration_is_read_in_the_ways_people_type_it() {
        assertEquals(90, WorkRules.parseDuration("90"))
        assertEquals(90, WorkRules.parseDuration("1:30"))
        assertEquals(90, WorkRules.parseDuration("1.5"))
        assertEquals(90, WorkRules.parseDuration("1,5"))
        assertEquals(90, WorkRules.parseDuration("1h 30m"))
        assertEquals(90, WorkRules.parseDuration("1h30m"))
        assertEquals(90, WorkRules.parseDuration(" 1 H 30 Min "))
        assertEquals(120, WorkRules.parseDuration("2h"))
        assertEquals(120, WorkRules.parseDuration("2 hours"))
        assertEquals(45, WorkRules.parseDuration("45m"))
        assertEquals(45, WorkRules.parseDuration("45 minutes"))
        assertEquals(15, WorkRules.parseDuration("0.25h"))
        assertEquals(1440, WorkRules.parseDuration("24h"))
        assertEquals(1, WorkRules.parseDuration("1"))
    }

    @Test fun duration_rejects_nonsense_and_out_of_range() {
        for (bad in listOf("", " ", "0", "0m", "0:00", "1441", "25h", "24:01", "1:60", "-5", "abc", "h", "m", "1h 30", "1.5.2", "99999999999999999999", "1e3", "١٢")) {
            assertNull("\"$bad\" should not be a duration", WorkRules.parseDuration(bad))
        }
    }

    @Test fun duration_text_reads_back_to_the_same_value() {
        assertEquals("45m", WorkRules.durationText(45))
        assertEquals("2h", WorkRules.durationText(120))
        assertEquals("1h 30m", WorkRules.durationText(90))
        for (m in listOf(1, 59, 60, 61, 90, 600, 1439, 1440)) assertEquals(m, WorkRules.parseDuration(WorkRules.durationText(m)))
        assertEquals("1.50", WorkRules.decimalHours(90))
        assertEquals("0.33", WorkRules.decimalHours(20))
        assertEquals("0.02", WorkRules.decimalHours(1))
        assertEquals("0.00", WorkRules.decimalHours(-5))
    }

    // ---- Money ----

    @Test fun amount_is_minutes_at_the_hourly_rate_rounded_half_up() {
        assertEquals(150_000L, WorkRules.amountMinor(90, 100_000))
        assertEquals(33L, WorkRules.amountMinor(20, 100))   // 33.33
        assertEquals(2L, WorkRules.amountMinor(1, 100))     // 1.67
        assertEquals(1L, WorkRules.amountMinor(30, 1))      // 0.5 rounds up
        assertEquals(0L, WorkRules.amountMinor(29, 1))      // 0.48
        assertEquals(0L, WorkRules.amountMinor(0, 100_000))
        assertEquals(0L, WorkRules.amountMinor(60, 0))
        assertEquals(0L, WorkRules.amountMinor(-60, 100_000))
        assertEquals(0L, WorkRules.amountMinor(60, -5))
    }

    @Test fun amount_never_overflows_or_exceeds_the_money_limit() {
        assertEquals(Money.MAX_MINOR, WorkRules.amountMinor(1440, Money.MAX_MINOR))
        assertEquals(Money.MAX_MINOR, WorkRules.amountMinor(1440, Long.MAX_VALUE))
        val many = List(50) { entry("e$it", 10, "A", 1440, rate = Money.MAX_MINOR) }
        assertEquals(Money.MAX_MINOR, WorkRules.summarise(many).amountMinor)
    }

    @Test fun only_billable_entries_with_a_rate_are_worth_money() {
        assertEquals(50_000L, WorkRules.amountOf(entry("a", 1, "A", 30, billable = true, rate = 100_000)))
        assertEquals(0L, WorkRules.amountOf(entry("a", 1, "A", 30, billable = false, rate = 100_000)))
        assertEquals(0L, WorkRules.amountOf(entry("a", 1, "A", 30, billable = true, rate = 0)))
    }

    // ---- Timer ----

    @Test fun elapsed_time_is_never_negative_and_is_capped() {
        assertEquals(0L, WorkRules.elapsedMillis(1_000, 500))
        assertEquals(0L, WorkRules.elapsedMillis(1_000, 1_000))
        assertEquals(4_000L, WorkRules.elapsedMillis(1_000, 5_000))
        assertEquals(WorkRules.MAX_TIMER_MS, WorkRules.elapsedMillis(0, Long.MAX_VALUE))
        assertEquals("0:00:00", WorkRules.clockText(-5))
        assertEquals("0:05:09", WorkRules.clockText(309_000))
        assertEquals("26:10:00", WorkRules.clockText((26 * 3600 + 600) * 1000L))
    }

    @Test fun timer_within_one_day_is_one_part() {
        val parts = WorkRules.timerSegments(at(2026, 11, 23, 10, 0), at(2026, 11, 23, 11, 30), zone)
        assertEquals(listOf(DayMinutes(day(2026, 11, 23), 90)), parts)
    }

    @Test fun timer_across_midnight_is_split_by_day_and_adds_up() {
        val parts = WorkRules.timerSegments(at(2026, 11, 23, 23, 30), at(2026, 11, 24, 0, 45), zone)
        assertEquals(listOf(DayMinutes(day(2026, 11, 23), 30), DayMinutes(day(2026, 11, 24), 45)), parts)

        val long = WorkRules.timerSegments(at(2026, 12, 30, 22, 0), at(2027, 1, 1, 1, 15), zone)
        assertEquals(listOf(DayMinutes(day(2026, 12, 30), 120), DayMinutes(day(2026, 12, 31), 1440), DayMinutes(day(2027, 1, 1), 75)), long)
        assertEquals(27 * 60 + 15, long.sumOf { it.minutes })
    }

    @Test fun timer_that_stops_exactly_at_midnight_has_no_empty_part() {
        val parts = WorkRules.timerSegments(at(2026, 11, 23, 23, 0), at(2026, 11, 24, 0, 0), zone)
        assertEquals(listOf(DayMinutes(day(2026, 11, 23), 60)), parts)
    }

    @Test fun timer_rounds_to_the_minute_and_is_at_least_one_minute() {
        val start = at(2026, 11, 23, 10, 0)
        assertEquals(1, WorkRules.timerSegments(start, start + 5_000, zone).sumOf { it.minutes })
        assertEquals(1, WorkRules.timerSegments(start, start, zone).sumOf { it.minutes })
        assertEquals(1, WorkRules.timerSegments(start, start - 60 * 60_000, zone).sumOf { it.minutes })  // clock moved back
        assertEquals(1, WorkRules.timerSegments(start, start + 89_000, zone).sumOf { it.minutes })
        assertEquals(2, WorkRules.timerSegments(start, start + 90_000, zone).sumOf { it.minutes })
        assertEquals(10, WorkRules.timerSegments(start, start + 10 * 60_000 + 29_000, zone).sumOf { it.minutes })
    }

    @Test fun forgotten_timer_is_cut_at_seven_days() {
        val start = at(2026, 11, 1, 9, 0)
        val parts = WorkRules.timerSegments(start, start + 40L * 24 * 60 * 60 * 1000, zone)
        assertEquals(7 * 1440, parts.sumOf { it.minutes })
        assertEquals(8, parts.size)
        assertTrue(parts.all { it.minutes in 1..1440 })
    }

    @Test fun timer_split_follows_the_time_zone_including_a_clock_change() {
        val berlin = ZoneId.of("Europe/Berlin")
        // Clocks go back on 25 Oct 2026 in Berlin: that day has 25 hours.
        val parts = WorkRules.timerSegments(at(2026, 10, 24, 23, 0, z = berlin), at(2026, 10, 25, 5, 0, z = berlin), berlin)
        assertEquals(listOf(DayMinutes(day(2026, 10, 24), 60), DayMinutes(day(2026, 10, 25), 360)), parts)
        // The same instants seen from Kolkata fall on other days.
        val start = at(2026, 11, 23, 23, 30)
        assertEquals(1, WorkRules.timerSegments(start, start + 75 * 60_000, ZoneId.of("UTC")).size)
    }

    @Test fun stopped_timer_becomes_one_entry_per_day() {
        val timer = WorkTimer(at(2026, 11, 23, 23, 30), "Acme", "", billable = true, rateMinor = 60_000, tags = listOf("ssl"), ticket = "T-1")
        var n = 0
        val now = at(2026, 11, 24, 0, 45)
        val made = WorkRules.timerEntries(timer, now, zone) { "id${n++}" }
        assertEquals(2, made.size)
        assertEquals(listOf("id0", "id1"), made.map { it.id })
        assertEquals(listOf(30, 45), made.map { it.minutes })
        assertTrue(made.all { it.client == "Acme" && it.task == "Timed work" && it.rateMinor == 60_000L && it.tags == listOf("ssl") && it.ticket == "T-1" && it.updatedAt == now })
        assertEquals(75_000L, made.sumOf { WorkRules.amountOf(it) })
    }

    @Test fun timer_line_for_the_briefing() {
        val t = WorkTimer(1_000_000, "Acme")
        assertEquals("Timer running for Acme: just started", WorkRules.timerLine(t, 1_000_000 + 20_000))
        assertEquals("Timer running for Acme: 1h 5m so far", WorkRules.timerLine(t, 1_000_000 + 65 * 60_000))
        assertEquals("Timer running for work: just started", WorkRules.timerLine(t.copy(client = " "), 0))
    }

    // ---- Periods and summaries ----

    @Test fun week_runs_monday_to_sunday() {
        for (d in listOf(day(2026, 11, 23), day(2026, 11, 26), day(2026, 11, 29), day(2027, 1, 1), day(2024, 2, 29))) {
            val w = WorkRules.weekRange(d)
            assertEquals(DayOfWeek.MONDAY, LocalDate.ofEpochDay(w.first).dayOfWeek)
            assertEquals(DayOfWeek.SUNDAY, LocalDate.ofEpochDay(w.last).dayOfWeek)
            assertEquals(6, w.last - w.first)
            assertTrue(d in w)
        }
        assertEquals(WorkRules.weekRange(day(2026, 11, 23)), WorkRules.weekRange(day(2026, 11, 29)))
        assertFalse(WorkRules.weekRange(day(2026, 11, 23)) == WorkRules.weekRange(day(2026, 11, 30)))
        // A week that spans New Year.
        assertEquals(day(2026, 12, 28)..day(2027, 1, 3), WorkRules.weekRange(day(2027, 1, 1)))
    }

    @Test fun month_runs_first_to_last_day() {
        assertEquals(day(2026, 11, 1)..day(2026, 11, 30), WorkRules.monthRange(day(2026, 11, 23)))
        assertEquals(day(2028, 2, 1)..day(2028, 2, 29), WorkRules.monthRange(day(2028, 2, 10)))
        assertEquals(day(2027, 2, 1)..day(2027, 2, 28), WorkRules.monthRange(day(2027, 2, 28)))
        assertEquals(day(2026, 12, 1), WorkRules.shiftMonth(day(2026, 11, 30), 1))
        assertEquals(day(2026, 2, 1), WorkRules.shiftMonth(day(2026, 3, 31), -1))
        assertEquals(day(2025, 12, 1), WorkRules.shiftMonth(day(2026, 1, 15), -1))
    }

    @Test fun weekly_and_monthly_summaries() {
        val entries = listOf(
            entry("a", day(2026, 11, 23), "Acme", 90, rate = 100_000),                 // Mon, 1500.00
            entry("b", day(2026, 11, 24), "Acme", 30, billable = false, rate = 100_000),
            entry("c", day(2026, 11, 29), "Beta", 60, rate = 50_000),                  // Sun, 500.00
            entry("d", day(2026, 11, 30), "Beta", 120, rate = 50_000),                 // next week, same month
            entry("e", day(2026, 12, 1), "Beta", 15),                                  // next month
        )
        val week = WorkRules.weekRange(day(2026, 11, 25))
        val ofWeek = WorkRules.inRange(entries, week.first, week.last)
        assertEquals(listOf("c", "b", "a"), ofWeek.map { it.id })
        val w = WorkRules.summarise(ofWeek)
        assertEquals(180, w.minutes); assertEquals(150, w.billableMinutes); assertEquals(200_000L, w.amountMinor); assertEquals(3, w.count)

        val month = WorkRules.monthRange(day(2026, 11, 25))
        val m = WorkRules.summarise(WorkRules.inRange(entries, month.first, month.last))
        assertEquals(300, m.minutes); assertEquals(270, m.billableMinutes); assertEquals(300_000L, m.amountMinor); assertEquals(4, m.count)

        val empty = WorkRules.summarise(emptyList())
        assertEquals(0, empty.minutes); assertEquals(0L, empty.amountMinor); assertEquals(0, empty.count)
    }

    @Test fun totals_per_client_ignore_case_and_put_most_time_first() {
        val entries = listOf(
            entry("a", 10, "Acme", 30), entry("b", 10, "acme ", 45), entry("c", 10, "Beta", 200, billable = false), entry("d", 10, "", 5), entry("e", 10, "Zed", 75),
        )
        val by = WorkRules.byClient(entries)
        assertEquals(listOf("Beta", "Acme", "Zed", WorkRules.NO_CLIENT), by.map { it.first })
        assertEquals(75, by[1].second.minutes)
        assertEquals(0, by[0].second.billableMinutes)
    }

    @Test fun minutes_per_day_fill_empty_days_and_are_bounded() {
        val entries = listOf(entry("a", 100, "A", 30), entry("b", 100, "A", 40), entry("c", 102, "A", 10), entry("d", 500, "A", 10))
        assertEquals(listOf(DayMinutes(100, 70), DayMinutes(101, 0), DayMinutes(102, 10)), WorkRules.minutesPerDay(entries, 100, 102))
        assertEquals(62, WorkRules.minutesPerDay(entries, 0, 90_000).size)
        assertTrue(WorkRules.minutesPerDay(entries, 10, 5).isEmpty())
    }

    // ---- Text, suggestions, search ----

    @Test fun tags_are_trimmed_deduplicated_and_bounded() {
        assertEquals(listOf("wordpress", "urgent", "ssl"), WorkRules.parseTags("wordpress, #urgent ,, SSL; ssl").map { it.lowercase() })
        assertEquals(WorkRules.MAX_TAGS, WorkRules.parseTags((1..50).joinToString(",") { "t$it" }).size)
        assertEquals(WorkRules.MAX_TAG, WorkRules.parseTags("x".repeat(500)).single().length)
        assertTrue(WorkRules.parseTags("  ,#, ;").isEmpty())
    }

    @Test fun clean_removes_control_characters() {
        assertEquals("ab", WorkRules.clean(" a\u0000\u0007b\n ", 10))
        assertEquals("a\nb", WorkRules.clean("a\nb", 10, multiline = true))
        assertEquals("abc", WorkRules.clean("abcdef", 3))
    }

    @Test fun form_validation() {
        assertTrue(WorkRules.validate("Acme", "Fixed form", "1h", "", 20_000).ok)
        assertTrue(WorkRules.validate("Acme", "Fixed form", "1h", "1,500.50", 20_000).ok)
        val bad = WorkRules.validate(" ", "", "soon", "12.345", -1)
        assertNotNull(bad.client); assertNotNull(bad.task); assertNotNull(bad.duration); assertNotNull(bad.rate); assertNotNull(bad.day)
        assertFalse(bad.ok)
        assertNotNull(WorkRules.validate("x".repeat(81), "t", "1h", "", 1).client)
        assertNotNull(WorkRules.validate("c", "x".repeat(501), "1h", "", 1).task)
        assertNotNull(WorkRules.validate("c", "t", "", "", 1).duration)
        assertNotNull(WorkRules.validate("c", "t", "1h", "", WorkRules.MAX_DAY + 1).day)
        // Starting a timer: no duration, no date, and the task may wait.
        assertTrue(WorkRules.validate("Acme", "", null, "", null, taskRequired = false).ok)
        assertFalse(WorkRules.validate("", "", null, "", null, taskRequired = false).ok)
    }

    @Test fun client_suggestions_come_from_past_entries_first_then_other_names() {
        val entries = listOf(entry("a", 1, "Acme", 10, updated = 5), entry("b", 1, "Beta", 10, updated = 9), entry("c", 1, "ACME", 10, updated = 7), entry("d", 1, " ", 10, updated = 99))
        assertEquals(listOf("Beta", "ACME", "Corp", "Delta"), WorkRules.clientSuggestions(entries, listOf("Delta", "acme", "Corp"), ""))
        assertEquals(listOf("ACME"), WorkRules.clientSuggestions(entries, listOf("Delta"), "ac"))
        assertEquals(listOf("ACME"), WorkRules.clientSuggestions(entries, emptyList(), "beta").let { WorkRules.clientSuggestions(entries, emptyList(), "cm") })
        assertTrue(WorkRules.clientSuggestions(entries, emptyList(), "Beta").isEmpty())   // already typed exactly
        assertEquals(2, WorkRules.clientSuggestions(entries, (1..20).map { "N$it" }, "", limit = 2).size)
    }

    @Test fun last_rate_for_a_client() {
        val entries = listOf(entry("a", 1, "Acme", 10, rate = 100, updated = 1), entry("b", 1, "acme", 10, rate = 250, updated = 5), entry("c", 1, "Acme", 10, rate = 0, updated = 9))
        assertEquals(250L, WorkRules.lastRateFor(entries, " ACME "))
        assertEquals(0L, WorkRules.lastRateFor(entries, "Other"))
        assertEquals(0L, WorkRules.lastRateFor(entries, ""))
    }

    @Test fun search_looks_at_client_work_reference_and_tags() {
        val entries = listOf(
            entry("a", 5, "Acme", 10, task = "Renewed SSL"), entry("b", 9, "Beta", 10, task = "Plugin update", ticket = "SSL-77"),
            entry("c", 7, "Gamma", 10, task = "DNS", tags = listOf("ssl")), entry("d", 8, "Delta", 10, task = "Backup"),
        )
        assertEquals(listOf("b", "c", "a"), WorkRules.search(entries, "ssl", 10).map { it.id })
        assertEquals(listOf("b"), WorkRules.search(entries, "SSL", 1).map { it.id })
        assertEquals(listOf("d"), WorkRules.search(entries, " delta ", 10).map { it.id })
        assertTrue(WorkRules.search(entries, "", 10).isEmpty())
        assertTrue(WorkRules.search(entries, "ssl", 0).isEmpty())
    }
}
