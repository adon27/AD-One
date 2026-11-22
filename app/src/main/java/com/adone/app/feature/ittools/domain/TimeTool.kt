package com.adone.app.feature.ittools.domain

import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.time.temporal.IsoFields
import java.util.Locale

enum class EpochUnit(val label: String, val perSecond: Long) {
    SECONDS("seconds", 1), MILLIS("milliseconds", 1_000), MICROS("microseconds", 1_000_000), NANOS("nanoseconds", 1_000_000_000)
}

/** The other clocks an administrator meets. Each counts from its own starting point in its own unit. */
enum class ForeignClock(val label: String, val hint: String) {
    FILETIME("Windows FILETIME", "100 ns steps since 1601-01-01 UTC"),
    LDAP("LDAP / Active Directory", "same as FILETIME (lastLogon, pwdLastSet, accountExpires)"),
    DOTNET(".NET ticks", "100 ns steps since 0001-01-01"),
    EXCEL("Excel serial date", "days since 1899-12-30, time as the fraction; no time zone"),
    COCOA("Apple / Cocoa", "seconds since 2001-01-01 UTC"),
}

class TimeParse(val instant: Instant, /** How the input was understood, shown to the user so a wrong guess is visible. */ val readAs: String)

object TimeTool {
    /** 100 ns steps between 1601-01-01 and 1970-01-01. */
    const val FILETIME_UNIX = 116_444_736_000_000_000L

    /** 100 ns steps between 0001-01-01 and 1970-01-01. */
    const val DOTNET_UNIX = 621_355_968_000_000_000L

    /** Seconds between 1970-01-01 and 2001-01-01. */
    const val COCOA_UNIX = 978_307_200L

    /** Excel's day 0 in the 1900 system. Correct from 1 March 1900 on (Excel wrongly has a 29 February 1900 before that). */
    val EXCEL_ZERO: LocalDate = LocalDate.of(1899, 12, 30)

    private val MIN = Instant.parse("0001-01-01T00:00:00Z")
    private val MAX = Instant.parse("9999-12-31T23:59:59Z")

    private fun sane(i: Instant): Instant? = if (i.isBefore(MIN) || i.isAfter(MAX)) null else i

    /** Picks the unit from the size of the number: 10 digits are seconds today, 13 milliseconds, 16 microseconds, 19 nanoseconds. */
    fun guessUnit(value: BigInteger): EpochUnit {
        val digits = value.abs().toString().length
        return when {
            digits <= 11 -> EpochUnit.SECONDS
            digits <= 14 -> EpochUnit.MILLIS
            digits <= 17 -> EpochUnit.MICROS
            else -> EpochUnit.NANOS
        }
    }

    fun fromEpoch(value: BigInteger, unit: EpochUnit): Instant? {
        val per = BigInteger.valueOf(unit.perSecond)
        val qr = value.divideAndRemainder(per)
        var secs = qr[0]
        var rem = qr[1]
        if (rem.signum() < 0) { secs -= BigInteger.ONE; rem += per }
        if (secs.bitLength() > 62) return null
        return try { sane(Instant.ofEpochSecond(secs.toLong(), rem.toLong() * (1_000_000_000L / unit.perSecond))) } catch (e: DateTimeException) { null }
    }

    fun toEpoch(i: Instant, unit: EpochUnit): BigInteger =
        BigInteger.valueOf(i.epochSecond).multiply(BigInteger.valueOf(unit.perSecond)).add(BigInteger.valueOf(i.nano / (1_000_000_000L / unit.perSecond)))

    private fun ticksToInstant(ticks: BigInteger, unixOffset: Long): Instant? {
        val t = ticks.subtract(BigInteger.valueOf(unixOffset))
        val qr = t.divideAndRemainder(BigInteger.valueOf(10_000_000))
        var secs = qr[0]
        var rem = qr[1]
        if (rem.signum() < 0) { secs -= BigInteger.ONE; rem += BigInteger.valueOf(10_000_000) }
        if (secs.bitLength() > 62) return null
        return try { sane(Instant.ofEpochSecond(secs.toLong(), rem.toLong() * 100)) } catch (e: DateTimeException) { null }
    }

    private fun instantToTicks(i: Instant, unixOffset: Long): BigInteger =
        BigInteger.valueOf(i.epochSecond).multiply(BigInteger.valueOf(10_000_000)).add(BigInteger.valueOf((i.nano / 100).toLong())).add(BigInteger.valueOf(unixOffset))

    /** Converts a value of another clock. Excel has no time zone: its wall-clock time is read in [zone]. Null when out of range or not a number. */
    fun fromForeign(text: String, clock: ForeignClock, zone: ZoneId): Instant? {
        val t = text.trim().replace(",", "").replace("_", "")
        if (t.isEmpty() || t.length > 40) return null
        return try {
            when (clock) {
                ForeignClock.FILETIME, ForeignClock.LDAP -> ticksToInstant(BigInteger(t), FILETIME_UNIX)
                ForeignClock.DOTNET -> ticksToInstant(BigInteger(t), DOTNET_UNIX)
                ForeignClock.COCOA -> {
                    val nanos = BigDecimal(t).movePointRight(9).setScale(0, RoundingMode.HALF_UP).toBigInteger().add(BigInteger.valueOf(COCOA_UNIX).multiply(BigInteger.valueOf(1_000_000_000)))
                    fromEpoch(nanos, EpochUnit.NANOS)
                }
                ForeignClock.EXCEL -> {
                    val serial = BigDecimal(t)
                    if (serial.signum() < 0 || serial > BigDecimal(2_958_465)) return null
                    val days = serial.setScale(0, RoundingMode.FLOOR)
                    val millis = serial.subtract(days).multiply(BigDecimal(86_400_000)).setScale(0, RoundingMode.HALF_UP).toLong()
                    sane(EXCEL_ZERO.plusDays(days.toLong()).atStartOfDay().plus(millis, ChronoUnit.MILLIS).atZone(zone).toInstant())
                }
            }
        } catch (e: NumberFormatException) {
            null
        } catch (e: ArithmeticException) {
            null
        } catch (e: DateTimeException) {
            null
        }
    }

    fun toForeign(i: Instant, clock: ForeignClock, zone: ZoneId): String = when (clock) {
        ForeignClock.FILETIME, ForeignClock.LDAP -> instantToTicks(i, FILETIME_UNIX).toString()
        ForeignClock.DOTNET -> instantToTicks(i, DOTNET_UNIX).toString()
        ForeignClock.COCOA -> BigDecimal(toEpoch(i, EpochUnit.NANOS)).movePointLeft(9).subtract(BigDecimal(COCOA_UNIX)).stripTrailingZeros().toPlainString()
        ForeignClock.EXCEL -> {
            val local = i.atZone(zone).toLocalDateTime()
            val days = ChronoUnit.DAYS.between(EXCEL_ZERO, local.toLocalDate())
            val frac = BigDecimal(local.toLocalTime().toNanoOfDay()).divide(BigDecimal(86_400_000_000_000L), 8, RoundingMode.HALF_UP)
            BigDecimal(days).add(frac).stripTrailingZeros().toPlainString()
        }
    }

    private val RFC_2822 = DateTimeFormatter.ofPattern("EEE, d MMM yyyy HH:mm:ss Z", Locale.ENGLISH)
    private val LDAP_TEXT = Regex("^(\\d{4})(\\d{2})(\\d{2})(\\d{2})(\\d{2})(\\d{2})(?:[.,]\\d+)?Z$")
    private val LOCAL_LOOSE = Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})(?:[T ](\\d{1,2}):(\\d{2})(?::(\\d{2})(?:[.,](\\d{1,9}))?)?)?$")

    /**
     * Understands an epoch number (unit guessed from its size), ISO-8601 with or without offset, RFC 1123 / 2822,
     * LDAP generalised time (20240101120000.0Z) and a plain "2024-01-31 14:05[:09]" which is read in [zone].
     */
    fun parse(input: String, zone: ZoneId): TimeParse? {
        val t = input.trim()
        if (t.isEmpty() || t.length > 80) return null
        if (Regex("^-?\\d{1,20}$").matches(t)) {
            val v = BigInteger(t)
            val unit = guessUnit(v)
            return fromEpoch(v, unit)?.let { TimeParse(it, "Unix ${unit.label}") }
        }
        if (Regex("^-?\\d{1,12}\\.\\d{1,9}$").matches(t)) {
            return fromEpoch(BigDecimal(t).movePointRight(9).toBigInteger(), EpochUnit.NANOS)?.let { TimeParse(it, "Unix seconds with a fraction") }
        }
        LDAP_TEXT.find(t)?.let { m ->
            val (y, mo, d, h, mi, s) = m.destructured
            return try { sane(LocalDateTime.of(y.toInt(), mo.toInt(), d.toInt(), h.toInt(), mi.toInt(), s.toInt()).toInstant(ZoneOffset.UTC))?.let { TimeParse(it, "LDAP generalised time (UTC)") } } catch (e: DateTimeException) { null }
        }
        try { return sane(OffsetDateTime.parse(t.replace(' ', 'T')).toInstant())?.let { TimeParse(it, "ISO-8601 with offset") } } catch (e: DateTimeParseException) { /* try the next form */ }
        try { return sane(ZonedDateTime.parse(t).toInstant())?.let { TimeParse(it, "ISO-8601 with zone") } } catch (e: DateTimeParseException) { /* next */ }
        try { return sane(ZonedDateTime.parse(t, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant())?.let { TimeParse(it, "RFC 1123 / 2822") } } catch (e: DateTimeParseException) { /* next */ }
        LOCAL_LOOSE.find(t)?.let { m ->
            val g = m.groupValues
            return try {
                val nanos = if (g[7].isEmpty()) 0 else g[7].padEnd(9, '0').toInt()
                val ldt = LocalDateTime.of(g[1].toInt(), g[2].toInt(), g[3].toInt(), g[4].ifEmpty { "0" }.toInt(), g[5].ifEmpty { "0" }.toInt(), g[6].ifEmpty { "0" }.toInt(), nanos)
                sane(ldt.atZone(zone).toInstant())?.let { TimeParse(it, "Date and time in ${zone.id}") }
            } catch (e: DateTimeException) { null }
        }
        return null
    }

    private val NICE = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy, HH:mm:ss", Locale.ENGLISH)

    fun offsetLabel(i: Instant, zone: ZoneId): String = "UTC" + zone.rules.getOffset(i).id.let { if (it == "Z") "" else it }

    /** Every representation of one instant, as label/value rows ready to show and copy. */
    fun describe(i: Instant, zone: ZoneId): List<Pair<String, String>> {
        val z = i.atZone(zone)
        val utc = i.atZone(ZoneOffset.UTC)
        val rows = ArrayList<Pair<String, String>>()
        rows += "In ${zone.id}" to NICE.format(z) + " (" + offsetLabel(i, zone) + ")"
        rows += "In UTC" to NICE.format(utc)
        rows += "ISO-8601 (zone)" to DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(z)
        rows += "ISO-8601 (UTC)" to DateTimeFormatter.ISO_INSTANT.format(i)
        rows += "RFC 1123" to DateTimeFormatter.RFC_1123_DATE_TIME.format(utc)
        rows += "RFC 2822" to RFC_2822.format(z)
        for (u in EpochUnit.entries) rows += "Unix ${u.label}" to toEpoch(i, u).toString()
        rows += "Week" to "ISO week ${z.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)} of ${z.get(IsoFields.WEEK_BASED_YEAR)}"
        rows += "Day of year" to "${z.dayOfYear} of ${if (z.toLocalDate().isLeapYear) 366 else 365}"
        for (c in ForeignClock.entries) if (c != ForeignClock.LDAP) rows += c.label to toForeign(i, c, zone)
        rows += "LDAP / AD timestamp" to toForeign(i, ForeignClock.LDAP, zone)
        rows += "LDAP generalised time" to DateTimeFormatter.ofPattern("yyyyMMddHHmmss'.0Z'").format(utc)
        return rows
    }

    /** "2 d 3 h 4 min 5 s"; zero units are left out; "0 s" for no difference. */
    fun spell(d: Duration): String {
        var s = d.abs().seconds
        val parts = ArrayList<String>()
        val days = s / 86_400; s %= 86_400
        val hours = s / 3600; s %= 3600
        val mins = s / 60; s %= 60
        if (days > 0) parts += "$days d"
        if (hours > 0) parts += "$hours h"
        if (mins > 0) parts += "$mins min"
        if (s > 0 || parts.isEmpty()) parts += "$s s"
        return parts.joinToString(" ")
    }

    fun difference(a: Instant, b: Instant): List<Pair<String, String>> {
        val d = Duration.between(a, b)
        val secs = d.abs().seconds
        return listOf(
            "Difference" to spell(d) + if (d.isNegative) " (the second is earlier)" else "",
            "Seconds" to secs.toString(),
            "Minutes" to BigDecimal(secs).divide(BigDecimal(60), 2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString(),
            "Hours" to BigDecimal(secs).divide(BigDecimal(3600), 2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString(),
            "Days" to BigDecimal(secs).divide(BigDecimal(86_400), 3, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString(),
        )
    }

    private val DURATION_PART = Regex("(\\d{1,9})\\s*(w|d|h|min|m|s)", RegexOption.IGNORE_CASE)

    /** "1w 2d 3h 30m 15s" (any subset, any order; "min" also works). Null when nothing is recognised or text is left over. */
    fun parseDuration(text: String): Duration? {
        val t = text.trim().lowercase()
        if (t.isEmpty() || t.length > 60) return null
        var total = 0L
        var covered = 0
        for (m in DURATION_PART.findAll(t)) {
            val n = m.groupValues[1].toLong()
            total += n * when (m.groupValues[2].lowercase()) { "w" -> 604_800L; "d" -> 86_400L; "h" -> 3600L; "min", "m" -> 60L; else -> 1L }
            covered += m.value.length
        }
        if (covered == 0 || DURATION_PART.replace(t, "").any { !it.isWhitespace() && it != ',' }) return null
        return Duration.ofSeconds(total)
    }

    /** Zone ids offered in the picker: the common ones first, then every other id the phone knows, sorted. */
    fun zoneIds(): List<String> {
        val first = listOf("UTC", "Asia/Kolkata", "Europe/London", "Europe/Berlin", "America/New_York", "America/Chicago", "America/Los_Angeles", "Asia/Dubai", "Asia/Singapore", "Asia/Tokyo", "Australia/Sydney")
        val all = try { ZoneId.getAvailableZoneIds().filter { it.contains('/') && !it.startsWith("Etc/") && !it.startsWith("SystemV/") }.sorted() } catch (e: Exception) { emptyList() }
        return (first + all).distinct()
    }

    fun zoneOrNull(id: String): ZoneId? = try { ZoneId.of(id) } catch (e: DateTimeException) { null }
}

/** One field of a cron line: the values it allows, and whether it was written as "*" (matters for day-of-month / day-of-week). */
class CronField(val values: Set<Int>, val any: Boolean, val source: String)

class CronSpec(val minute: CronField, val hour: CronField, val dayOfMonth: CronField, val month: CronField, val dayOfWeek: CronField)

/** Standard five-field cron (minute hour day-of-month month day-of-week), as crontab(5) defines it. */
object Cron {
    sealed class Parsed {
        class Ok(val spec: CronSpec) : Parsed()
        class Error(val message: String) : Parsed()
    }

    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val DAYS = listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat")
    private val MACROS = mapOf(
        "@yearly" to "0 0 1 1 *", "@annually" to "0 0 1 1 *", "@monthly" to "0 0 1 * *", "@weekly" to "0 0 * * 0",
        "@daily" to "0 0 * * *", "@midnight" to "0 0 * * *", "@hourly" to "0 * * * *",
    )

    private class FieldError(message: String) : Exception(message)

    private fun number(text: String, names: List<String>?, nameBase: Int, what: String): Int {
        text.toIntOrNull()?.let { return it }
        val at = names?.indexOf(text.lowercase()) ?: -1
        if (at < 0) throw FieldError("\"$text\" is not a valid $what")
        return at + nameBase
    }

    private fun field(src: String, min: Int, max: Int, what: String, names: List<String>? = null, nameBase: Int = 0): CronField {
        val out = sortedSetOf<Int>()
        for (part in src.split(',')) {
            if (part.isEmpty()) throw FieldError("Empty item in the $what field")
            val stepAt = part.indexOf('/')
            val range = if (stepAt >= 0) part.substring(0, stepAt) else part
            val step = if (stepAt >= 0) part.substring(stepAt + 1).toIntOrNull()?.takeIf { it in 1..max } ?: throw FieldError("\"${part.substring(stepAt + 1)}\" is not a valid step for $what") else 1
            val lo: Int
            val hi: Int
            if (range == "*") { lo = min; hi = max } else {
                val dash = range.indexOf('-', 1)
                if (dash > 0) { lo = number(range.substring(0, dash), names, nameBase, what); hi = number(range.substring(dash + 1), names, nameBase, what) }
                else { lo = number(range, names, nameBase, what); hi = if (stepAt >= 0) max else lo }
            }
            if (lo < min || hi > max) throw FieldError("$what must be between $min and $max")
            if (lo > hi) throw FieldError("In the $what field, $lo-$hi runs backwards")
            var v = lo
            while (v <= hi) { out.add(v); v += step }
        }
        return CronField(out, src == "*", src)
    }

    fun parse(expression: String): Parsed {
        var e = expression.trim()
        if (e.length > 200) return Parsed.Error("That is too long to be a cron line.")
        MACROS[e.lowercase()]?.let { e = it }
        if (e.startsWith("@")) return Parsed.Error("\"$e\" has no fixed schedule (or is not a known shortcut).")
        val f = e.split(Regex("\\s+"))
        if (f.size != 5) return Parsed.Error("A cron line has 5 fields (minute hour day month weekday); this has ${f.size}.")
        return try {
            // 7 is accepted as Sunday too, then folded onto 0.
            val dow = field(f[4], 0, 7, "weekday", DAYS)
            Parsed.Ok(CronSpec(
                field(f[0], 0, 59, "minute"), field(f[1], 0, 23, "hour"), field(f[2], 1, 31, "day of month"),
                field(f[3], 1, 12, "month", MONTHS, 1),
                CronField(dow.values.map { it % 7 }.toSortedSet(), dow.any, dow.source),
            ))
        } catch (err: FieldError) {
            Parsed.Error(err.message ?: "Not a valid cron line.")
        }
    }

    private fun matchesDay(spec: CronSpec, date: LocalDate): Boolean {
        if (date.monthValue !in spec.month.values) return false
        val dom = date.dayOfMonth in spec.dayOfMonth.values
        val dow = (date.dayOfWeek.value % 7) in spec.dayOfWeek.values // Sunday = 0
        // crontab(5): when both day fields are restricted, a day matching either one runs the job.
        return if (!spec.dayOfMonth.any && !spec.dayOfWeek.any) dom || dow else dom && dow
    }

    /** The next [count] run times strictly after [from], in [from]'s zone. Fewer when the line can never run (30 February). */
    fun next(spec: CronSpec, from: ZonedDateTime, count: Int = 5): List<ZonedDateTime> {
        val out = ArrayList<ZonedDateTime>()
        val zone = from.zone
        var date = from.toLocalDate()
        val limit = date.plusYears(8)
        val startTime = from.toLocalTime()
        var first = true
        while (out.size < count && !date.isAfter(limit)) {
            if (matchesDay(spec, date)) {
                for (h in spec.hour.values) {
                    for (m in spec.minute.values) {
                        val time = LocalTime.of(h, m)
                        if (first && !time.isAfter(startTime)) continue
                        val local = LocalDateTime.of(date, time)
                        val z = ZonedDateTime.of(local, zone)
                        // A time inside a daylight-saving gap does not exist that day: cron skips it.
                        if (z.toLocalDateTime() != local || !z.isAfter(from)) continue
                        out.add(z)
                        if (out.size >= count) return out
                    }
                }
            }
            first = false
            date = date.plusDays(1)
        }
        return out
    }

    private fun listOf2(values: List<String>): String = when (values.size) {
        0 -> ""
        1 -> values[0]
        else -> values.dropLast(1).joinToString(", ") + " and " + values.last()
    }

    private fun stepOf(f: CronField): Int? = Regex("^\\*/(\\d+)$").find(f.source)?.groupValues?.get(1)?.toIntOrNull()

    private fun two(n: Int) = n.toString().padStart(2, '0')

    /** A sentence a person would say, e.g. "At 09:00 and 17:30, Monday to Friday". */
    fun explain(spec: CronSpec): String {
        val mins = spec.minute.values.toList()
        val hours = spec.hour.values.toList()
        val time = when {
            spec.minute.any && spec.hour.any -> "Every minute"
            stepOf(spec.minute) != null && spec.hour.any -> "Every ${stepOf(spec.minute)} minutes"
            spec.minute.any -> "Every minute during " + hoursText(spec.hour)
            stepOf(spec.minute) != null -> "Every ${stepOf(spec.minute)} minutes during " + hoursText(spec.hour)
            spec.hour.any && mins.size == 1 -> if (mins[0] == 0) "Every hour, on the hour" else "Every hour at ${mins[0]} minutes past"
            spec.hour.any -> "Every hour at minutes " + listOf2(mins.map { it.toString() })
            stepOf(spec.hour) != null && mins.size == 1 -> "Every ${stepOf(spec.hour)} hours at minute ${mins[0]}"
            mins.size * hours.size <= 6 -> "At " + listOf2(hours.flatMap { h -> mins.map { m -> "${two(h)}:${two(m)}" } })
            else -> "At minutes " + listOf2(mins.map { it.toString() }) + " during " + hoursText(spec.hour)
        }
        val names = DayOfWeek.entries.associate { (it.value % 7) to it.getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH) }
        val dowText = if (spec.dayOfWeek.any) null else rangeText(spec.dayOfWeek.values.toList(), 7) { names.getValue(it) }?.let { "on $it" }
        val domText = if (spec.dayOfMonth.any) null else "on day " + listOf2(spec.dayOfMonth.values.map { it.toString() }) + " of the month"
        val day = when {
            dowText != null && domText != null -> "$domText or $dowText"
            else -> dowText ?: domText ?: if (spec.month.any) "every day" else null
        }
        val month = if (spec.month.any) null else rangeText(spec.month.values.toList(), 12) { java.time.Month.of(it).getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH) }?.let { "in $it" }
        return listOfNotNull(time, day, month).joinToString(", ")
    }

    private fun hoursText(f: CronField): String {
        val h = f.values.toList()
        return if (h.size > 2 && h.last() - h.first() == h.size - 1) "hours ${two(h.first())} to ${two(h.last())}" else "hour " + listOf2(h.map { two(it) })
    }

    /** "Monday to Friday" for a full run of three or more, otherwise a list. */
    private fun rangeText(values: List<Int>, total: Int, name: (Int) -> String): String? {
        if (values.isEmpty() || values.size == total) return null
        return if (values.size > 2 && values.last() - values.first() == values.size - 1) name(values.first()) + " to " + name(values.last()) else listOf2(values.map(name))
    }
}
