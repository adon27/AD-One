package com.adone.app.feature.ittools

import com.adone.app.feature.ittools.domain.Cron
import com.adone.app.feature.ittools.domain.DeadlineText
import com.adone.app.feature.ittools.domain.EpochUnit
import com.adone.app.feature.ittools.domain.FindResult
import com.adone.app.feature.ittools.domain.ForeignClock
import com.adone.app.feature.ittools.domain.LogFilter
import com.adone.app.feature.ittools.domain.LogFormat
import com.adone.app.feature.ittools.domain.LogLevel
import com.adone.app.feature.ittools.domain.LogParser
import com.adone.app.feature.ittools.domain.RegexFlags
import com.adone.app.feature.ittools.domain.RegexOutcome
import com.adone.app.feature.ittools.domain.RegexSnippet
import com.adone.app.feature.ittools.domain.RegexTimeout
import com.adone.app.feature.ittools.domain.RegexTool
import com.adone.app.feature.ittools.domain.TimeTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.math.BigInteger
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

class ItTextDomainTest {
    // ── regex ──

    private fun find(pattern: String, text: String, flags: String = ""): FindResult = (RegexTool.find(pattern, RegexFlags.of(flags), text) as RegexOutcome.Ok).value

    @Test fun findsMatchesWithNumberedAndNamedGroups() {
        val r = find("(?<year>\\d{4})-(\\d{2})", "2024-01 and 2025-12")
        assertEquals(2, r.matches.size)
        assertEquals(listOf("year"), r.groupNames)
        assertEquals(2, r.groupCount)
        assertFalse(r.truncated)
        val m = r.matches[0]
        assertEquals(0, m.start); assertEquals(7, m.end); assertEquals("2024-01", m.value)
        assertEquals(listOf(1, 2), m.groups.map { it.index })
        assertEquals(listOf("year", null), m.groups.map { it.name })
        assertEquals(listOf("2024", "01"), m.groups.map { it.value })
        assertEquals(0, m.groups[0].start); assertEquals(4, m.groups[0].end)
        assertEquals(12, r.matches[1].start); assertEquals("2025-12", r.matches[1].value)
    }

    @Test fun groupThatDidNotTakePartIsNull() {
        val m = find("(a)|(b)", "b").matches.single()
        assertEquals(listOf(null, "b"), m.groups.map { it.value })
        assertEquals(-1, m.groups[0].start)
    }

    @Test fun flagsChangeMatching() {
        assertEquals(0, find("abc", "ABC").matches.size)
        assertEquals(1, find("abc", "ABC", "i").matches.size)
        assertEquals(0, find("^b$", "a\nb\nc").matches.size)
        assertEquals(1, find("^b$", "a\nb\nc", "m").matches.size)
        assertEquals(0, find("a.c", "a\nc").matches.size)
        assertEquals(1, find("a.c", "a\nc", "s").matches.size)
        assertEquals(1, find("a b c  # spaces and comments are ignored", "abc", "x").matches.size)
        assertEquals(1, find("straße", "STRASSE straße STRAßE", "").matches.size)
        assertEquals(2, find("é", "É é", "iu").matches.size)
        assertEquals("imsxu", RegexFlags.of("uxsmi").letters)
        assertEquals(RegexFlags(ignoreCase = true, dotAll = true), RegexFlags.of("is"))
    }

    @Test fun findsNamedGroupsByReadingThePattern() {
        assertEquals(listOf("a", "b2"), RegexTool.groupNames("(?<a>x)(?:y)(?<b2>z)"))
        assertEquals(listOf("x"), RegexTool.groupNames("(?<=a)(?<!b)(?<x>b)"))
        assertEquals(emptyList<String>(), RegexTool.groupNames("\\(?<n>a\\)"))
        assertEquals(emptyList<String>(), RegexTool.groupNames("[(?<n>]"))
    }

    @Test fun reportsABrokenPattern() {
        val bad = RegexTool.find("(unclosed", RegexFlags(), "x") as RegexOutcome.BadPattern
        assertTrue(bad.message, bad.message.isNotBlank())
        assertTrue(RegexTool.find("[a-", RegexFlags(), "x") is RegexOutcome.BadPattern)
        assertTrue(RegexTool.find("*a", RegexFlags(), "x") is RegexOutcome.BadPattern)
        assertNull(RegexTool.matcherFor("(", RegexFlags()))
        assertNotNull(RegexTool.matcherFor("a+", RegexFlags()))
    }

    @Test fun replacesAndSplits() {
        assertEquals("home at bob", (RegexTool.replace("(\\w+)@(\\w+)", RegexFlags(), "bob@home", "$2 at $1") as RegexOutcome.Ok).value)
        assertEquals("[2024]", (RegexTool.replace("(?<y>\\d+)", RegexFlags(), "2024", "[\${y}]") as RegexOutcome.Ok).value)
        assertEquals("a-b-c", (RegexTool.replace("\\s+", RegexFlags(), "a b  c", "-") as RegexOutcome.Ok).value)
        assertTrue(RegexTool.replace("(a)", RegexFlags(), "a", "$9") is RegexOutcome.Failed)
        assertTrue(RegexTool.replace("(a)", RegexFlags(), "a", "\${nope}") is RegexOutcome.Failed)
        assertEquals(listOf("a", "b", "c"), (RegexTool.split("\\s*,\\s*", RegexFlags(), "a , b,c") as RegexOutcome.Ok).value)
        assertEquals(listOf("no separator"), (RegexTool.split(",", RegexFlags(), "no separator") as RegexOutcome.Ok).value)
    }

    @Test fun capsMatchesAndInputSize() {
        val r = (RegexTool.find("a", RegexFlags(), "a".repeat(50), maxMatches = 10) as RegexOutcome.Ok).value
        assertEquals(10, r.matches.size)
        assertTrue(r.truncated)
        assertTrue(RegexTool.find("a", RegexFlags(), "a".repeat(RegexTool.MAX_TEXT + 1)) is RegexOutcome.Failed)
        assertTrue(RegexTool.find("a".repeat(RegexTool.MAX_PATTERN + 1), RegexFlags(), "a") is RegexOutcome.Failed)
    }

    @Test fun catastrophicPatternTimesOutInsteadOfHanging() {
        // Nested quantifiers over alternatives that can each match the same text: the number of ways to split the
        // run of 'a' doubles with every character, and the final '!' makes every one of them fail.
        val text = "a".repeat(5000) + "!"
        val started = System.nanoTime()
        val outcome = RegexTool.find("^(a|aa|a+)+$", RegexFlags(), text, timeoutMs = 300)
        val tookMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("outcome: $outcome", outcome is RegexOutcome.Timeout)
        assertTrue("took $tookMs ms", tookMs < 5_000)
        // The engine is usable again straight away: the runaway worker stopped itself.
        assertEquals(1, find("b+", "abba").matches.size)
        assertTrue(RegexTool.replace("^(a|aa|a+)+$", RegexFlags(), text, "x", timeoutMs = 300) is RegexOutcome.Timeout)
        assertEquals(1, find("b+", "abba").matches.size)
    }

    @Test fun deadlineTextStopsBeingReadable() {
        val late = DeadlineText("x".repeat(2000), System.nanoTime() - 1)
        try {
            for (i in 0 until 2000) late[i]
            fail("reading past the deadline must throw")
        } catch (e: RegexTimeout) { /* expected */ }
        val fine = DeadlineText("hello", System.nanoTime() + 60_000_000_000L)
        assertEquals(5, fine.length)
        assertEquals('e', fine[1])
        assertEquals("ell", fine.subSequence(1, 4).toString())
    }

    @Test fun snippetsRoundTrip() {
        val list = listOf(RegexSnippet("IP \"v4\"", "\\b\\d{1,3}(\\.\\d{1,3}){3}\\b", "im", "10.0.0.1\nline 2"), RegexSnippet("plain", "a+"))
        assertEquals(list, RegexTool.decodeSnippets(RegexTool.encodeSnippets(list)))
        assertEquals(emptyList<RegexSnippet>(), RegexTool.decodeSnippets("not json"))
        assertEquals(emptyList<RegexSnippet>(), RegexTool.decodeSnippets("{\"a\":1}"))
        assertEquals(listOf(RegexSnippet("ok", "x", "i")), RegexTool.decodeSnippets("""[{"name":"ok","pattern":"x","flags":"izq"},{"name":"no pattern"},{"pattern":"no name"},42]"""))
        for (s in RegexTool.EXAMPLES) assertNotNull(s.name, RegexTool.matcherFor(s.pattern, RegexFlags.of(s.flags)))
        assertEquals("192.168.1.10", find(RegexTool.EXAMPLES[0].pattern, "host 192.168.1.10 up, 999.1.1.1 not").matches.single().value)
    }

    // ── timestamps ──

    private val noon: Instant = Instant.parse("2024-01-01T12:00:00Z")
    private val utc: ZoneId = ZoneOffset.UTC
    private val kolkata: ZoneId = ZoneId.of("Asia/Kolkata")

    @Test fun readsEpochNumbersInEveryUnit() {
        for ((text, unit) in listOf("1704110400" to "seconds", "1704110400000" to "milliseconds", "1704110400000000" to "microseconds", "1704110400000000000" to "nanoseconds")) {
            val p = TimeTool.parse(text, utc)!!
            assertEquals(text, noon, p.instant)
            assertEquals("Unix $unit", p.readAs)
        }
        assertEquals(Instant.EPOCH, TimeTool.parse("0", utc)!!.instant)
        assertEquals(Instant.parse("1969-12-31T23:59:59Z"), TimeTool.parse("-1", utc)!!.instant)
        assertEquals(Instant.parse("1969-12-31T23:59:59.999Z"), TimeTool.fromEpoch(BigInteger.valueOf(-1), EpochUnit.MILLIS))
        assertEquals(Instant.parse("2024-01-01T12:00:00.500Z"), TimeTool.parse("1704110400.5", utc)!!.instant)
        assertEquals(EpochUnit.SECONDS, TimeTool.guessUnit(BigInteger("1704110400")))
        assertEquals(EpochUnit.MILLIS, TimeTool.guessUnit(BigInteger("1704110400000")))
        assertEquals(EpochUnit.MICROS, TimeTool.guessUnit(BigInteger("1704110400000000")))
        assertEquals(EpochUnit.NANOS, TimeTool.guessUnit(BigInteger("1704110400000000000")))
        assertEquals("1704110400000", TimeTool.toEpoch(noon, EpochUnit.MILLIS).toString())
        assertEquals("1704110400000000000", TimeTool.toEpoch(noon, EpochUnit.NANOS).toString())
        assertNull(TimeTool.parse("999999999999999999999", utc))
        assertNull(TimeTool.fromEpoch(BigInteger("999999999999999999"), EpochUnit.SECONDS))
    }

    @Test fun readsWrittenDates() {
        for (text in listOf(
            "2024-01-01T12:00:00Z", "2024-01-01T17:30:00+05:30", "2024-01-01 12:00:00+00:00", "2024-01-01T12:00:00.000Z",
            "Mon, 1 Jan 2024 12:00:00 GMT", "Mon, 01 Jan 2024 17:30:00 +0530", "20240101120000.0Z", "20240101120000Z",
        )) assertEquals(text, noon, TimeTool.parse(text, utc)?.instant)
        assertEquals(noon, TimeTool.parse("2024-01-01 17:30", kolkata)!!.instant)
        assertEquals(noon, TimeTool.parse("2024-01-01T17:30:00", kolkata)!!.instant)
        assertEquals("Date and time in Asia/Kolkata", TimeTool.parse("2024-01-01 17:30", kolkata)!!.readAs)
        assertEquals(Instant.parse("2024-01-01T00:00:00Z"), TimeTool.parse("2024-1-1", utc)!!.instant)
        assertEquals(Instant.parse("2024-01-01T12:00:00.250Z"), TimeTool.parse("2024-01-01 12:00:00,25", utc)!!.instant)
        for (bad in listOf("", "yesterday", "2024-13-01", "2024-02-30 10:00", "12:00", "2024-01-01T25:00:00Z")) assertNull(bad, TimeTool.parse(bad, utc))
    }

    @Test fun convertsTheOtherClocks() {
        assertEquals(noon, TimeTool.fromForeign("133485840000000000", ForeignClock.FILETIME, utc))
        assertEquals(noon, TimeTool.fromForeign("133485840000000000", ForeignClock.LDAP, utc))
        assertEquals(Instant.EPOCH, TimeTool.fromForeign("116444736000000000", ForeignClock.FILETIME, utc))
        assertEquals(Instant.parse("1601-01-01T00:00:00Z"), TimeTool.fromForeign("0", ForeignClock.FILETIME, utc))
        assertEquals(noon, TimeTool.fromForeign("638397072000000000", ForeignClock.DOTNET, utc))
        assertEquals(Instant.EPOCH, TimeTool.fromForeign("621355968000000000", ForeignClock.DOTNET, utc))
        assertEquals(noon, TimeTool.fromForeign("725803200", ForeignClock.COCOA, utc))
        assertEquals(Instant.parse("2001-01-01T00:00:00Z"), TimeTool.fromForeign("0", ForeignClock.COCOA, utc))
        assertEquals(Instant.parse("2001-01-01T00:00:00.500Z"), TimeTool.fromForeign("0.5", ForeignClock.COCOA, utc))
        assertEquals(noon, TimeTool.fromForeign("45292.5", ForeignClock.EXCEL, utc))
        assertEquals(Instant.EPOCH, TimeTool.fromForeign("25569", ForeignClock.EXCEL, utc))
        // Excel has no zone: 45292.5 is noon on the wall clock of whichever zone is chosen.
        assertEquals(Instant.parse("2024-01-01T06:30:00Z"), TimeTool.fromForeign("45292.5", ForeignClock.EXCEL, kolkata))

        assertEquals("133485840000000000", TimeTool.toForeign(noon, ForeignClock.FILETIME, utc))
        assertEquals("133485840000000000", TimeTool.toForeign(noon, ForeignClock.LDAP, utc))
        assertEquals("638397072000000000", TimeTool.toForeign(noon, ForeignClock.DOTNET, utc))
        assertEquals("725803200", TimeTool.toForeign(noon, ForeignClock.COCOA, utc))
        assertEquals("45292.5", TimeTool.toForeign(noon, ForeignClock.EXCEL, utc))
        assertEquals("45292.72916667", TimeTool.toForeign(noon, ForeignClock.EXCEL, kolkata))
        assertEquals("25569", TimeTool.toForeign(Instant.EPOCH, ForeignClock.EXCEL, utc))
        assertEquals("116444736000000000", TimeTool.toForeign(Instant.EPOCH, ForeignClock.FILETIME, utc))
        for (bad in listOf("", "abc", "1e400", "-5")) assertNull(bad, TimeTool.fromForeign(bad, ForeignClock.EXCEL, utc))
        assertNull(TimeTool.fromForeign("12.5", ForeignClock.FILETIME, utc))
        assertNull(TimeTool.fromForeign("9223372036854775807000", ForeignClock.DOTNET, utc))
    }

    @Test fun describesAnInstantInEveryForm() {
        val rows = TimeTool.describe(noon, kolkata).toMap()
        assertEquals("Monday, 1 January 2024, 17:30:00 (UTC+05:30)", rows["In Asia/Kolkata"])
        assertEquals("Monday, 1 January 2024, 12:00:00", rows["In UTC"])
        assertEquals("2024-01-01T17:30:00+05:30", rows["ISO-8601 (zone)"])
        assertEquals("2024-01-01T12:00:00Z", rows["ISO-8601 (UTC)"])
        assertEquals("Mon, 1 Jan 2024 12:00:00 GMT", rows["RFC 1123"])
        assertEquals("Mon, 1 Jan 2024 17:30:00 +0530", rows["RFC 2822"])
        assertEquals("1704110400", rows["Unix seconds"])
        assertEquals("1704110400000", rows["Unix milliseconds"])
        assertEquals("1704110400000000", rows["Unix microseconds"])
        assertEquals("1704110400000000000", rows["Unix nanoseconds"])
        assertEquals("ISO week 1 of 2024", rows["Week"])
        assertEquals("1 of 366", rows["Day of year"])
        assertEquals("133485840000000000", rows["Windows FILETIME"])
        assertEquals("133485840000000000", rows["LDAP / AD timestamp"])
        assertEquals("638397072000000000", rows[".NET ticks"])
        assertEquals("725803200", rows["Apple / Cocoa"])
        assertEquals("20240101120000.0Z", rows["LDAP generalised time"])
        // 31 December 2024 belongs to ISO week 1 of 2025.
        assertEquals("ISO week 1 of 2025", TimeTool.describe(Instant.parse("2024-12-31T10:00:00Z"), utc).toMap()["Week"])
        assertEquals("366 of 366", TimeTool.describe(Instant.parse("2024-12-31T10:00:00Z"), utc).toMap()["Day of year"])
        assertEquals("UTC", TimeTool.offsetLabel(noon, utc))
    }

    @Test fun differencesAndDurations() {
        assertEquals("2 d 3 h 4 min 5 s", TimeTool.spell(Duration.ofSeconds(2 * 86_400 + 3 * 3600 + 4 * 60 + 5)))
        assertEquals("0 s", TimeTool.spell(Duration.ZERO))
        assertEquals("1 h", TimeTool.spell(Duration.ofSeconds(-3600)))
        val d = TimeTool.difference(noon, noon.plusSeconds(90_000)).toMap()
        assertEquals("1 d 1 h", d["Difference"])
        assertEquals("90000", d["Seconds"])
        assertEquals("1500", d["Minutes"])
        assertEquals("25", d["Hours"])
        assertEquals("1.042", d["Days"])
        assertEquals("1 d 1 h (the second is earlier)", TimeTool.difference(noon.plusSeconds(90_000), noon).toMap()["Difference"])
        assertEquals(Duration.ofSeconds(95_415), TimeTool.parseDuration("1d 2h 30m 15s"))
        assertEquals(Duration.ofSeconds(5400), TimeTool.parseDuration("90min"))
        assertEquals(Duration.ofSeconds(604_800 + 60), TimeTool.parseDuration("1 W, 1 M"))
        for (bad in listOf("", "abc", "5x", "1d and a bit", "h")) assertNull(bad, TimeTool.parseDuration(bad))
        assertTrue(TimeTool.zoneIds().take(2) == listOf("UTC", "Asia/Kolkata"))
        assertNull(TimeTool.zoneOrNull("Mars/Olympus"))
    }

    // ── cron ──

    private fun spec(e: String) = (Cron.parse(e) as Cron.Parsed.Ok).spec
    private fun err(e: String) = (Cron.parse(e) as Cron.Parsed.Error).message
    private fun next(e: String, from: String, zone: ZoneId = utc, count: Int = 5) =
        Cron.next(spec(e), ZonedDateTime.parse(from + "Z").withZoneSameLocal(zone), count).map { it.toLocalDateTime().toString() }

    @Test fun nextRunsOfABusinessHoursJob() {
        // 5 January 2024 is a Friday; the 17:45 run has passed, so the next one is Monday morning.
        assertEquals(
            listOf("2024-01-08T09:00", "2024-01-08T09:15", "2024-01-08T09:30", "2024-01-08T09:45", "2024-01-08T10:00"),
            next("*/15 9-17 * * 1-5", "2024-01-05T17:50:00"),
        )
        assertEquals(listOf("2024-01-05T17:45", "2024-01-08T09:00"), next("*/15 9-17 * * MON-FRI", "2024-01-05T17:30:00", count = 2))
        // A run at exactly the starting minute is not "next".
        assertEquals(listOf("2024-01-05T17:45"), next("*/15 9-17 * * 1-5", "2024-01-05T17:30:00", count = 1))
    }

    @Test fun nextRunsOfMonthlyAndYearlyJobs() {
        assertEquals(listOf("2024-02-01T00:00", "2024-03-01T00:00", "2024-04-01T00:00", "2024-05-01T00:00", "2024-06-01T00:00"), next("0 0 1 * *", "2024-01-15T08:00:00"))
        assertEquals(listOf("2025-01-01T00:00", "2026-01-01T00:00"), next("@yearly", "2024-06-01T00:00:00", count = 2))
        assertEquals(listOf("2024-02-29T12:30", "2028-02-29T12:30"), next("30 12 29 FEB *", "2024-01-01T00:00:00", count = 2))
        assertEquals(listOf("2024-01-07T00:00", "2024-01-14T00:00"), next("0 0 * * 7", "2024-01-01T00:00:00", count = 2))
        assertEquals(listOf("2024-01-07T00:00", "2024-01-14T00:00"), next("@weekly", "2024-01-01T00:00:00", count = 2))
        assertEquals(emptyList<String>(), next("0 0 30 2 *", "2024-01-01T00:00:00"))
        assertEquals(listOf("2024-01-01T00:05", "2024-01-01T00:20", "2024-01-01T00:35", "2024-01-01T00:50", "2024-01-01T01:05"), next("5/15 * * * *", "2024-01-01T00:00:00"))
    }

    @Test fun dayOfMonthAndWeekdayAreCombinedWithOr() {
        // 1 September 2024 is a Sunday: every Friday plus the 13th (itself a Friday).
        assertEquals(listOf("2024-09-06T00:00", "2024-09-13T00:00", "2024-09-20T00:00", "2024-09-27T00:00", "2024-10-04T00:00"), next("0 0 13 * 5", "2024-09-01T00:00:00"))
        // Every Monday (2, 9, 16...) plus the 15th, a Sunday.
        assertEquals(listOf("2024-09-02T00:00", "2024-09-09T00:00", "2024-09-15T00:00", "2024-09-16T00:00"), next("0 0 15 * 1", "2024-09-01T00:00:00", count = 4))
    }

    @Test fun skipsTimesThatDoNotExistOnADaylightSavingDay() {
        // In New York 02:30 on 10 March 2024 does not exist (clocks jump from 02:00 to 03:00).
        assertEquals(listOf("2024-03-11T02:30"), next("30 2 * * *", "2024-03-09T03:00:00", ZoneId.of("America/New_York"), 1))
    }

    @Test fun explainsACronLine() {
        assertEquals("Every 15 minutes during hours 09 to 17, on Monday to Friday", Cron.explain(spec("*/15 9-17 * * 1-5")))
        assertEquals("At 00:00, on day 1 of the month", Cron.explain(spec("0 0 1 * *")))
        assertEquals("At 08:30, every day", Cron.explain(spec("30 8 * * *")))
        assertEquals("Every minute, every day", Cron.explain(spec("* * * * *")))
        assertEquals("Every hour, on the hour, every day", Cron.explain(spec("@hourly")))
        assertEquals("At 09:00 and 18:00, on Saturday and Sunday", Cron.explain(spec("0 9,18 * * 6,0")).replace("Sunday and Saturday", "Saturday and Sunday"))
        assertEquals("At 06:00, on day 13 of the month or on Friday", Cron.explain(spec("0 6 13 * 5")))
        assertEquals("At 00:00, on day 1 of the month, in January", Cron.explain(spec("@yearly")))
        assertEquals("At 12:00, in June to August", Cron.explain(spec("0 12 * 6-8 *")))
    }

    @Test fun rejectsBrokenCronLines() {
        assertTrue(err("* * * *").contains("5 fields"))
        assertTrue(err("* * * * * *").contains("this has 6"))
        assertTrue(err("60 * * * *").contains("between 0 and 59"))
        assertTrue(err("* 24 * * *").contains("hour"))
        assertTrue(err("* * 0 * *").contains("day of month"))
        assertTrue(err("* * * 13 *").contains("month"))
        assertTrue(err("* * * * 8").contains("weekday"))
        assertTrue(err("*/0 * * * *").contains("step"))
        assertTrue(err("5-1 * * * *").contains("backwards"))
        assertTrue(err("a * * * *").contains("not a valid minute"))
        assertTrue(err("1,,2 * * * *").contains("Empty item"))
        assertTrue(err("@reboot").contains("no fixed schedule"))
        assertEquals(setOf(0, 15, 30, 45), spec("*/15 * * * *").minute.values)
        assertEquals(setOf(1, 2, 3, 10), spec("1-3,10 * * * *").minute.values)
        assertEquals(setOf(0, 6), spec("* * * * sat,SUN").dayOfWeek.values)
        assertEquals(setOf(0, 1, 2, 3, 4, 5, 6), spec("* * * * *").dayOfWeek.values)
    }

    // ── logs ──

    private val access = "203.0.113.5 - - [10/Oct/2024:13:55:36 +0000] \"GET /index.html?x=1 HTTP/1.1\" 500 2326 \"-\" \"curl/8.0\""
    private val syslog = "Jan  5 14:03:22 host sshd[1234]: Failed password for root from 10.0.0.7 port 51234 ssh2"
    private val nginxError = "2024/03/01 10:00:00 [error] 123#0: *1 connect() failed (111: Connection refused)"
    private val apacheError = "[Fri Mar 01 10:00:00.123456 2024] [core:error] [pid 1] AH00124: Request exceeded the limit"
    private val logcat = "03-01 10:00:00.123  1234  5678 E AndroidRuntime: FATAL EXCEPTION: main"
    private val jsonLine = "{\"level\":\"warn\",\"ts\":\"2024-03-01T10:00:00Z\",\"msg\":\"disk almost full\"}"
    private val generic = "2024-03-01 10:00:00,123 WARN  [main] Something odd happened"

    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()
    private fun line(format: LogFormat, text: String) = LogParser.parseLine(format, 1, text, 2024, utc)

    @Test fun detectsCommonFormats() {
        assertEquals(LogFormat.ACCESS, LogParser.detect(listOf(access, access, "")))
        assertEquals(LogFormat.SYSLOG, LogParser.detect(listOf(syslog, "Jan 15 00:00:01 router kernel: link up")))
        assertEquals(LogFormat.SYSLOG, LogParser.detect(listOf("<34>1 2024-03-01T10:00:00Z host app 123 ID47 - An application event")))
        assertEquals(LogFormat.NGINX_ERROR, LogParser.detect(listOf(nginxError)))
        assertEquals(LogFormat.APACHE_ERROR, LogParser.detect(listOf(apacheError, "[Fri Mar 01 10:00:01 2024] [error] [client 1.2.3.4] File does not exist")))
        assertEquals(LogFormat.LOGCAT, LogParser.detect(listOf(logcat, "E/AndroidRuntime( 1234): java.lang.RuntimeException")))
        assertEquals(LogFormat.JSON_LINES, LogParser.detect(listOf(jsonLine, jsonLine)))
        assertEquals(LogFormat.GENERIC, LogParser.detect(listOf(generic, "2024-03-01T10:00:01Z INFO ok")))
        assertEquals(LogFormat.PLAIN, LogParser.detect(listOf("just some notes", "written by a person", "with no structure")))
        assertEquals(LogFormat.PLAIN, LogParser.detect(emptyList()))
        // One stray line in another format does not change the verdict; a mostly unstructured file stays plain.
        assertEquals(LogFormat.SYSLOG, LogParser.detect(listOf(syslog, syslog, syslog, generic)))
        assertEquals(LogFormat.PLAIN, LogParser.detect(listOf("a", "b", "c", "d", syslog)))
    }

    @Test fun parsesAnAccessLogLine() {
        val l = line(LogFormat.ACCESS, access)
        assertEquals("203.0.113.5", l.ip)
        assertEquals(500, l.status)
        assertEquals("/index.html", l.path)
        assertEquals(LogLevel.ERROR, l.level)
        assertEquals(ms("2024-10-10T13:55:36Z"), l.timeMs)
        assertTrue(l.message, l.message.startsWith("GET /index.html?x=1"))
        assertEquals(LogLevel.WARN, line(LogFormat.ACCESS, access.replace("\" 500 ", "\" 404 ")).level)
        assertEquals(LogLevel.INFO, line(LogFormat.ACCESS, access.replace("\" 500 ", "\" 200 ")).level)
        assertEquals(ms("2024-10-10T08:25:36Z"), line(LogFormat.ACCESS, access.replace("+0000", "+0530")).timeMs)
    }

    @Test fun parsesSyslogErrorLogsLogcatJsonAndGenericLines() {
        line(LogFormat.SYSLOG, syslog).let {
            assertEquals(ms("2024-01-05T14:03:22Z"), it.timeMs)
            assertEquals(LogLevel.ERROR, it.level)
            assertEquals("sshd[1234]: Failed password for root from 10.0.0.7 port 51234 ssh2", it.message)
        }
        line(LogFormat.NGINX_ERROR, nginxError).let {
            assertEquals(ms("2024-03-01T10:00:00Z"), it.timeMs); assertEquals(LogLevel.ERROR, it.level)
            assertEquals("123#0: *1 connect() failed (111: Connection refused)", it.message)
        }
        line(LogFormat.APACHE_ERROR, apacheError).let {
            assertEquals(ms("2024-03-01T10:00:00Z"), it.timeMs); assertEquals(LogLevel.ERROR, it.level)
            assertEquals("[pid 1] AH00124: Request exceeded the limit", it.message)
        }
        assertEquals(LogLevel.WARN, line(LogFormat.APACHE_ERROR, "[Fri Mar 01 10:00:01 2024] [warn] [client 1.2.3.4] slow").level)
        line(LogFormat.LOGCAT, logcat).let {
            assertEquals(ms("2024-03-01T10:00:00.123Z"), it.timeMs); assertEquals(LogLevel.ERROR, it.level)
            assertEquals("AndroidRuntime: FATAL EXCEPTION: main", it.message)
        }
        assertEquals(LogLevel.DEBUG, line(LogFormat.LOGCAT, "D/Tag( 42): hello").level)
        line(LogFormat.JSON_LINES, jsonLine).let {
            assertEquals(ms("2024-03-01T10:00:00Z"), it.timeMs); assertEquals(LogLevel.WARN, it.level)
            assertTrue(it.message, it.message.startsWith("disk almost full"))
        }
        assertEquals(ms("2024-03-01T10:00:00Z"), line(LogFormat.JSON_LINES, "{\"severity\":\"ERROR\",\"time\":1709287200,\"message\":\"boom\"}").timeMs)
        line(LogFormat.GENERIC, generic).let {
            assertEquals(ms("2024-03-01T10:00:00.123Z"), it.timeMs); assertEquals(LogLevel.WARN, it.level)
            assertEquals("WARN  [main] Something odd happened", it.message)
        }
        assertEquals(ms("2024-03-01T04:30:00Z"), line(LogFormat.GENERIC, "2024-03-01T10:00:00+0530 INFO started").timeMs)
        assertEquals(ms("2024-03-01T10:00:00Z"), line(LogFormat.GENERIC, "[2024-03-01 10:00:00] local.ERROR: boom").timeMs)
        // A line that does not fit its file's format is still kept, with what can be read from it.
        line(LogFormat.ACCESS, "garbage without structure, but an error").let { assertNull(it.timeMs); assertEquals(LogLevel.ERROR, it.level); assertNull(it.ip) }
        line(LogFormat.PLAIN, "nothing to see").let { assertNull(it.timeMs); assertEquals(LogLevel.OTHER, it.level) }
        assertEquals(LogParser.MAX_LINE, line(LogFormat.PLAIN, "x".repeat(50_000)).text.length)
    }

    @Test fun readsLevelWords() {
        assertEquals(LogLevel.ERROR, LogParser.levelIn("svc CRITICAL: out of memory"))
        assertEquals(LogLevel.ERROR, LogParser.levelIn("request failed with 502"))
        assertEquals(LogLevel.WARN, LogParser.levelIn("[warning] low disk"))
        assertEquals(LogLevel.INFO, LogParser.levelIn("notice: started"))
        assertEquals(LogLevel.DEBUG, LogParser.levelIn("TRACE entering"))
        assertEquals(LogLevel.OTHER, LogParser.levelIn("terror informal debugger"))
        assertEquals(LogLevel.OTHER, LogParser.levelIn(""))
    }

    @Test fun groupsSimilarMessages() {
        assertEquals(
            "Connection from <ip> port <n> failed (id <hex>, req <id>)",
            LogParser.normalise("Connection from 10.0.0.7 port 51234 failed (id 0x1f3a, req 550e8400-e29b-41d4-a716-446655440000)"),
        )
        assertEquals("session <hex> closed after <n> ms", LogParser.normalise("session 9f86d081884c7d65 closed after 1532 ms"))
        assertEquals("user deadbeef logged in", LogParser.normalise("user deadbeef logged in"))
        val lines = listOf(
            "Jan  5 14:03:22 host sshd[1]: Failed password for root from 10.0.0.7 port 51234 ssh2",
            "Jan  5 14:03:25 host sshd[22]: Failed password for root from 10.0.0.8 port 40022 ssh2",
            "Jan  5 14:03:29 host sshd[333]: Failed password for root from 192.168.1.9 port 9 ssh2",
            "Jan  5 14:04:00 host cron[5]: (root) CMD (run-parts /etc/cron.hourly)",
            "Jan  5 14:05:00 host kernel: warning: link is down",
        ).mapIndexed { i, t -> LogParser.parseLine(LogFormat.SYSLOG, i + 1, t, 2024, utc) }
        val s = LogParser.summarise(lines)
        assertEquals(5, s.total)
        assertEquals(3, s.levels[LogLevel.ERROR]); assertEquals(1, s.levels[LogLevel.WARN]); assertEquals(1, s.levels[LogLevel.OTHER]); assertEquals(0, s.levels[LogLevel.INFO])
        assertEquals(1, s.topMessages.size)
        assertEquals("sshd[<n>]: Failed password for root from <ip> port <n> ssh<n>", s.topMessages[0].first)
        assertEquals(3, s.topMessages[0].second)
        assertEquals("sshd[1]: Failed password for root from 10.0.0.7 port 51234 ssh2", s.topMessages[0].third)
        assertEquals(ms("2024-01-05T14:03:22Z"), s.firstMs); assertEquals(ms("2024-01-05T14:05:00Z"), s.lastMs)
        val h = s.histogram!!
        assertEquals(40, h.counts.size)
        assertEquals(5, h.counts.sum()); assertEquals(3, h.errors.sum())
        assertEquals(1, h.counts.last())
        assertEquals(ms("2024-01-05T14:03:22Z"), h.startMs)
    }

    @Test fun summarisesAnAccessLog() {
        val lines = listOf(
            access, access.replace("\" 500 ", "\" 200 "), access.replace("203.0.113.5", "198.51.100.1").replace("\" 500 ", "\" 404 ").replace("/index.html?x=1", "/missing"),
        ).mapIndexed { i, t -> LogParser.parseLine(LogFormat.ACCESS, i + 1, t, 2024, utc) }
        val s = LogParser.summarise(lines)
        assertEquals(listOf("203.0.113.5" to 2, "198.51.100.1" to 1), s.topIps)
        assertEquals(setOf("500" to 1, "200" to 1, "404" to 1), s.topStatus.toSet())
        assertEquals("/index.html" to 2, s.topPaths[0])
        assertTrue(s.topMessages.isEmpty())
        assertNull(LogParser.histogram(listOf(line(LogFormat.PLAIN, "no time"))))
        assertEquals(0, LogParser.summarise(emptyList()).total)
    }

    @Test fun filtersByLevelTextRegexAndTime() {
        val lines = listOf(
            "2024-03-01 10:00:00 INFO service started",
            "2024-03-01 10:05:00 ERROR database timeout after 30s",
            "2024-03-01 10:10:00 WARN retrying (attempt 2)",
            "2024-03-01 10:15:00 ERROR database unreachable",
            "continuation line without a time",
        ).mapIndexed { i, t -> LogParser.parseLine(LogFormat.GENERIC, i + 1, t, 2024, utc) }
        fun numbers(f: LogFilter) = LogParser.filter(lines, f).map { it.number }
        assertEquals(listOf(1, 2, 3, 4, 5), numbers(LogFilter()))
        assertFalse(LogFilter().active)
        assertEquals(listOf(2, 4), numbers(LogFilter(levels = setOf(LogLevel.ERROR))))
        assertEquals(listOf(2, 4), numbers(LogFilter(text = "DATABASE")))
        assertEquals(listOf(2, 3), numbers(LogFilter(regex = RegexTool.matcherFor("\\d+s\\b|attempt \\d", RegexFlags()))))
        assertEquals(listOf(2, 3), numbers(LogFilter(fromMs = ms("2024-03-01T10:05:00Z"), toMs = ms("2024-03-01T10:10:00Z"))))
        assertEquals(listOf(4), numbers(LogFilter(levels = setOf(LogLevel.ERROR, LogLevel.WARN), text = "database", fromMs = ms("2024-03-01T10:06:00Z"))))
        assertEquals("1 Mar 10:05:00", LogParser.shortTime(ms("2024-03-01T10:05:00Z"), utc))
    }

    @Test fun splitsStreamedTextIntoCappedLines() {
        val out = ArrayList<String>()
        val carry = StringBuilder()
        LogParser.splitLines("first\r\nsec", carry, out)
        assertEquals(listOf("first"), out)
        assertEquals("sec", carry.toString())
        LogParser.splitLines("ond\n\nlast", carry, out)
        assertEquals(listOf("first", "second", ""), out)
        assertEquals("last", carry.toString())
        // A "line" of megabytes (a binary file, a minified dump) is cut, not accumulated.
        val big = StringBuilder()
        val lines = ArrayList<String>()
        LogParser.splitLines("y".repeat(100_000) + "\nnext\n", big, lines)
        assertEquals(listOf(LogParser.MAX_LINE, 4), lines.map { it.length })
    }
}
