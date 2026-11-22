package com.adone.app.feature.ittools.domain

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale
import java.util.regex.Pattern

enum class LogFormat(val label: String) {
    SYSLOG("Syslog"), ACCESS("Web access log (Apache / nginx)"), APACHE_ERROR("Apache error log"), NGINX_ERROR("nginx error log"),
    LOGCAT("Android logcat"), JSON_LINES("JSON lines"), GENERIC("Timestamp + level"), PLAIN("Plain text"),
}

enum class LogLevel(val label: String) { ERROR("Error"), WARN("Warning"), INFO("Info"), DEBUG("Debug"), OTHER("Other") }

/**
 * One line of the log. [text] is the line as read (already cut to [LogParser.MAX_LINE]); the message is the part
 * of it from [messageStart], kept as an offset so the text is not stored twice.
 */
class LogLine(val number: Int, val text: String, val level: LogLevel, val timeMs: Long?, val messageStart: Int, val ip: String? = null, val status: Int? = null, val path: String? = null) {
    val message: String get() = if (messageStart <= 0) text else text.substring(messageStart.coerceAtMost(text.length))
}

class LogFilter(val levels: Set<LogLevel> = LogLevel.entries.toSet(), val text: String = "", val regex: Pattern? = null, val fromMs: Long? = null, val toMs: Long? = null) {
    val active: Boolean get() = levels.size < LogLevel.entries.size || text.isNotEmpty() || regex != null || fromMs != null || toMs != null
}

class Histogram(val startMs: Long, val bucketMs: Long, val counts: IntArray, val errors: IntArray)

class LogSummary(
    val total: Int,
    val levels: Map<LogLevel, Int>,
    val firstMs: Long?, val lastMs: Long?,
    /** Message pattern (numbers, ids and addresses replaced), how often it occurs, and one real example. */
    val topMessages: List<Triple<String, Int, String>>,
    val topIps: List<Pair<String, Int>>,
    val topStatus: List<Pair<String, Int>>,
    val topPaths: List<Pair<String, Int>>,
    val histogram: Histogram?,
)

object LogParser {
    /** Longer lines are cut: one line without a line break must not become one enormous string per pass. */
    const val MAX_LINE = 4_000

    /** Only this much of a message is used for grouping; similar lines differ at the start, not after 240 characters. */
    private const val GROUP_CHARS = 240

    private val SYSLOG = Regex("^([A-Z][a-z]{2})\\s+(\\d{1,2})\\s(\\d{2}):(\\d{2}):(\\d{2})\\s(\\S+)\\s([^\\s:\\[]{1,64})(?:\\[\\d+\\])?:\\s?")
    private val SYSLOG_5424 = Regex("^<\\d{1,3}>\\d{1,2}\\s(\\S+)\\s\\S+\\s\\S+\\s\\S+\\s\\S+\\s")
    private val ACCESS = Regex("^(\\S+)\\s\\S+\\s\\S+\\s\\[([^\\]]{10,40})\\]\\s\"([A-Z]{3,10})\\s(\\S{1,2000})[^\"]{0,40}\"\\s(\\d{3})\\s")
    private val APACHE_ERROR = Regex("^\\[([A-Z][a-z]{2}\\s[A-Z][a-z]{2}\\s+\\d{1,2}\\s[\\d:.]{8,15}\\s\\d{4})\\]\\s\\[([^\\]]{1,40})\\]\\s")
    private val NGINX_ERROR = Regex("^(\\d{4})/(\\d{2})/(\\d{2})\\s(\\d{2}):(\\d{2}):(\\d{2})\\s\\[([a-z]{3,8})\\]\\s")
    private val LOGCAT = Regex("^(\\d{2})-(\\d{2})\\s(\\d{2}):(\\d{2}):(\\d{2})\\.(\\d{3})\\s+\\d+\\s+\\d+\\s([VDIWEFA])\\s")
    private val LOGCAT_BRIEF = Regex("^([VDIWEFA])/[^(]{1,80}\\(\\s*\\d+\\):\\s")
    private val GENERIC = Regex("^\\[?(\\d{4}-\\d{2}-\\d{2})[T ](\\d{2}:\\d{2}:\\d{2})(?:[.,](\\d{1,9}))?\\s?(Z|[+-]\\d{2}:?\\d{2})?\\]?\\s*")
    private val LEVEL_WORD = Regex("\\b(FATAL|CRITICAL|CRIT|EMERG|ALERT|PANIC|ERROR|ERR|SEVERE|FAIL(?:ED|URE)?|EXCEPTION|WARNING|WARN|NOTICE|INFO|DEBUG|TRACE|VERBOSE|FINE)\\b", RegexOption.IGNORE_CASE)

    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    private val ACCESS_TIME = DateTimeFormatter.ofPattern("dd/MMM/yyyy:HH:mm:ss Z", Locale.ENGLISH)
    private val APACHE_TIME = Regex("^[A-Z][a-z]{2}\\s([A-Z][a-z]{2})\\s+(\\d{1,2})\\s(\\d{2}):(\\d{2}):(\\d{2})(?:\\.\\d+)?\\s(\\d{4})$")

    fun levelOfWord(word: String): LogLevel = when (word.uppercase()) {
        "FATAL", "CRITICAL", "CRIT", "EMERG", "ALERT", "PANIC", "ERROR", "ERR", "SEVERE", "FAIL", "FAILED", "FAILURE", "EXCEPTION", "E", "F", "A" -> LogLevel.ERROR
        "WARNING", "WARN", "W" -> LogLevel.WARN
        "NOTICE", "INFO", "INFORMATION", "I" -> LogLevel.INFO
        "DEBUG", "TRACE", "VERBOSE", "FINE", "D", "V" -> LogLevel.DEBUG
        else -> LogLevel.OTHER
    }

    /** The first level word within the first 300 characters, else OTHER. */
    fun levelIn(text: String, from: Int = 0): LogLevel {
        val end = minOf(text.length, from + 300)
        if (from >= end) return LogLevel.OTHER
        return LEVEL_WORD.find(text.substring(from, end))?.let { levelOfWord(it.value) } ?: LogLevel.OTHER
    }

    private fun looksLike(line: String): LogFormat? = when {
        line.length > 1 && line[0] == '{' && line.trimEnd().endsWith('}') -> LogFormat.JSON_LINES
        ACCESS.containsMatchIn(line) -> LogFormat.ACCESS
        LOGCAT.containsMatchIn(line) || LOGCAT_BRIEF.containsMatchIn(line) -> LogFormat.LOGCAT
        NGINX_ERROR.containsMatchIn(line) -> LogFormat.NGINX_ERROR
        APACHE_ERROR.containsMatchIn(line) -> LogFormat.APACHE_ERROR
        SYSLOG.containsMatchIn(line) || SYSLOG_5424.containsMatchIn(line) -> LogFormat.SYSLOG
        GENERIC.containsMatchIn(line) -> LogFormat.GENERIC
        else -> null
    }

    /** The format most of the first 200 non-empty lines follow; PLAIN when fewer than a third follow any. */
    fun detect(lines: List<String>): LogFormat {
        val votes = HashMap<LogFormat, Int>()
        var seen = 0
        for (l in lines) {
            if (l.isBlank()) continue
            if (seen++ >= 200) break
            looksLike(if (l.length > MAX_LINE) l.substring(0, MAX_LINE) else l)?.let { votes[it] = (votes[it] ?: 0) + 1 }
        }
        val best = votes.maxByOrNull { it.value } ?: return LogFormat.PLAIN
        return if (best.value * 3 >= seen) best.key else LogFormat.PLAIN
    }

    private fun millis(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int, nanos: Int, zone: ZoneId): Long? =
        try { LocalDateTime.of(y, mo, d, h, mi, s, nanos).atZone(zone).toInstant().toEpochMilli() } catch (e: DateTimeException) { null }

    private fun jsonString(o: JNode.Obj, vararg keys: String): String? {
        for (k in keys) when (val v = o.get(k)) {
            is JNode.Str -> return v.value
            is JNode.Num -> return v.text
            else -> Unit
        }
        return null
    }

    private fun jsonTime(text: String, zone: ZoneId): Long? {
        TimeTool.parse(text, zone)?.let { return it.instant.toEpochMilli() }
        return try { OffsetDateTime.parse(text).toInstant().toEpochMilli() } catch (e: DateTimeParseException) { null }
    }

    /**
     * @param year logs without a year (syslog, logcat) are given this one.
     * @param zone used for timestamps that carry no offset.
     */
    fun parseLine(format: LogFormat, number: Int, raw: String, year: Int, zone: ZoneId): LogLine {
        val line = if (raw.length > MAX_LINE) raw.substring(0, MAX_LINE) else raw
        when (format) {
            LogFormat.ACCESS -> ACCESS.find(line)?.let { m ->
                val status = m.groupValues[5].toInt()
                val time = try { ZonedDateTime.parse(m.groupValues[2], ACCESS_TIME).toInstant().toEpochMilli() } catch (e: DateTimeParseException) { null }
                val level = when { status >= 500 -> LogLevel.ERROR; status >= 400 -> LogLevel.WARN; else -> LogLevel.INFO }
                return LogLine(number, line, level, time, m.groups[3]!!.range.first, m.groupValues[1], status, m.groupValues[4].substringBefore('?').take(200))
            }
            LogFormat.SYSLOG -> {
                SYSLOG.find(line)?.let { m ->
                    val g = m.groupValues
                    val month = MONTHS.indexOf(g[1]) + 1
                    val time = if (month > 0) millis(year, month, g[2].toInt(), g[3].toInt(), g[4].toInt(), g[5].toInt(), 0, zone) else null
                    return LogLine(number, line, levelIn(line, m.range.last + 1), time, m.groups[7]!!.range.first)
                }
                SYSLOG_5424.find(line)?.let { m ->
                    val time = try { OffsetDateTime.parse(m.groupValues[1]).toInstant().toEpochMilli() } catch (e: DateTimeParseException) { null }
                    return LogLine(number, line, levelIn(line, m.range.last + 1), time, m.range.last + 1)
                }
            }
            LogFormat.APACHE_ERROR -> APACHE_ERROR.find(line)?.let { m ->
                val time = APACHE_TIME.find(m.groupValues[1])?.let { t ->
                    val g = t.groupValues
                    val month = MONTHS.indexOf(g[1]) + 1
                    if (month > 0) millis(g[6].toInt(), month, g[2].toInt(), g[3].toInt(), g[4].toInt(), g[5].toInt(), 0, zone) else null
                }
                // "[core:error]" in 2.4, "[error]" in 2.2.
                return LogLine(number, line, levelOfWord(m.groupValues[2].substringAfterLast(':')), time, m.range.last + 1)
            }
            LogFormat.NGINX_ERROR -> NGINX_ERROR.find(line)?.let { m ->
                val g = m.groupValues
                return LogLine(number, line, levelOfWord(g[7]), millis(g[1].toInt(), g[2].toInt(), g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].toInt(), 0, zone), m.range.last + 1)
            }
            LogFormat.LOGCAT -> {
                LOGCAT.find(line)?.let { m ->
                    val g = m.groupValues
                    return LogLine(number, line, levelOfWord(g[7]), millis(year, g[1].toInt(), g[2].toInt(), g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].toInt() * 1_000_000, zone), m.range.last + 1)
                }
                LOGCAT_BRIEF.find(line)?.let { m -> return LogLine(number, line, levelOfWord(m.groupValues[1]), null, 2) }
            }
            LogFormat.JSON_LINES -> if (line.startsWith('{')) {
                val o = try { JsonTool.parse(line) as? JNode.Obj } catch (e: JsonError) { null }
                if (o != null) {
                    val level = jsonString(o, "level", "severity", "lvl", "loglevel", "log.level", "levelname")?.let(::levelOfWord) ?: LogLevel.OTHER
                    val time = jsonString(o, "time", "timestamp", "ts", "@timestamp", "date", "datetime")?.let { jsonTime(it, zone) }
                    val msg = jsonString(o, "msg", "message", "event", "text")
                    val at = if (msg != null && msg.length >= 4) line.indexOf(msg.take(24)).coerceAtLeast(0) else 0
                    return LogLine(number, line, if (level == LogLevel.OTHER && msg != null) levelIn(msg) else level, time, at)
                }
            }
            LogFormat.GENERIC, LogFormat.PLAIN -> Unit
        }
        // Generic: a leading ISO-like timestamp when there is one, then the first level word.
        GENERIC.find(line)?.let { m ->
            val g = m.groupValues
            val iso = g[1] + "T" + g[2] + (if (g[3].isEmpty()) "" else "." + g[3])
            val time = try {
                if (g[4].isEmpty()) LocalDateTime.parse(iso).atZone(zone).toInstant().toEpochMilli()
                else OffsetDateTime.parse(iso + (if (g[4] == "Z" || g[4].contains(':')) g[4] else g[4].substring(0, 3) + ":" + g[4].substring(3))).toInstant().toEpochMilli()
            } catch (e: DateTimeException) { null }
            return LogLine(number, line, levelIn(line, m.range.last + 1), time, m.range.last + 1)
        }
        return LogLine(number, line, levelIn(line), null, 0)
    }

    private val UUID = Regex("\\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\b")
    private val IPV4 = Regex("\\b\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\b")
    private val HEX = Regex("\\b(?:0x[0-9a-fA-F]+|(?=[0-9a-fA-F]*\\d)(?=[0-9a-fA-F]*[a-fA-F])[0-9a-fA-F]{8,})\\b")
    private val NUMBER = Regex("\\d+")

    /** The message with everything that varies between otherwise identical lines replaced, so they group together. */
    fun normalise(message: String): String {
        var s = if (message.length > GROUP_CHARS) message.substring(0, GROUP_CHARS) else message
        s = UUID.replace(s, "<id>")
        s = IPV4.replace(s, "<ip>")
        s = HEX.replace(s, "<hex>")
        s = NUMBER.replace(s, "<n>")
        return s.trim()
    }

    private fun <K> top(counts: Map<K, Int>, n: Int): List<Pair<K, Int>> = counts.entries.sortedByDescending { it.value }.take(n).map { it.key to it.value }

    fun histogram(lines: List<LogLine>, buckets: Int = 40): Histogram? {
        var min = Long.MAX_VALUE
        var max = Long.MIN_VALUE
        for (l in lines) { val t = l.timeMs ?: continue; if (t < min) min = t; if (t > max) max = t }
        if (min > max) return null
        val width = ((max - min) / buckets + 1).coerceAtLeast(1)
        val counts = IntArray(buckets)
        val errors = IntArray(buckets)
        for (l in lines) {
            val t = l.timeMs ?: continue
            val b = ((t - min) / width).toInt().coerceIn(0, buckets - 1)
            counts[b]++
            if (l.level == LogLevel.ERROR) errors[b]++
        }
        return Histogram(min, width, counts, errors)
    }

    fun summarise(lines: List<LogLine>, topN: Int = 10): LogSummary {
        val levels = LinkedHashMap<LogLevel, Int>().apply { LogLevel.entries.forEach { put(it, 0) } }
        val groups = HashMap<String, Int>()
        val examples = HashMap<String, String>()
        val ips = HashMap<String, Int>()
        val status = HashMap<String, Int>()
        val paths = HashMap<String, Int>()
        var first: Long? = null
        var last: Long? = null
        for (l in lines) {
            levels[l.level] = levels.getValue(l.level) + 1
            l.timeMs?.let { t -> if (first == null || t < first!!) first = t; if (last == null || t > last!!) last = t }
            l.ip?.let { ips[it] = (ips[it] ?: 0) + 1 }
            l.status?.let { val k = it.toString(); status[k] = (status[k] ?: 0) + 1 }
            l.path?.let { paths[it] = (paths[it] ?: 0) + 1 }
            if (l.path == null) {
                // Grouping is the costly part; a cap on distinct patterns keeps a log of unique lines from filling memory.
                val key = normalise(l.message)
                if (key.isNotEmpty() && (groups.size < 20_000 || key in groups)) {
                    groups[key] = (groups[key] ?: 0) + 1
                    if (key !in examples) examples[key] = l.message.take(300)
                }
            }
        }
        return LogSummary(
            lines.size, levels, first, last,
            top(groups, topN).filter { it.second > 1 }.map { Triple(it.first, it.second, examples[it.first] ?: it.first) },
            top(ips, topN), top(status, topN), top(paths, topN), histogram(lines),
        )
    }

    /** Lines passing every part of [filter]. The regular expression reads each line through a deadline, so a bad pattern stops early. */
    fun filter(lines: List<LogLine>, filter: LogFilter, timeoutMs: Long = 3_000): List<LogLine> {
        if (!filter.active) return lines
        val needle = filter.text.lowercase()
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        val out = ArrayList<LogLine>()
        for (l in lines) {
            if (l.level !in filter.levels) continue
            if (filter.fromMs != null && (l.timeMs == null || l.timeMs < filter.fromMs)) continue
            if (filter.toMs != null && (l.timeMs == null || l.timeMs > filter.toMs)) continue
            if (needle.isNotEmpty() && !l.text.contains(needle, ignoreCase = true)) continue
            if (filter.regex != null && !filter.regex.matcher(DeadlineText(l.text, deadline)).find()) continue
            out.add(l)
        }
        return out
    }

    private val SHORT_TIME = DateTimeFormatter.ofPattern("d MMM HH:mm:ss", Locale.ENGLISH)

    fun shortTime(ms: Long, zone: ZoneId): String = SHORT_TIME.format(Instant.ofEpochMilli(ms).atZone(zone))

    /**
     * Cuts decoded text into lines no longer than [MAX_LINE]. [carry] holds the unfinished last line of the
     * previous piece and receives the unfinished last line of this one.
     */
    fun splitLines(chunk: CharSequence, carry: StringBuilder, out: MutableList<String>) {
        for (c in chunk) {
            if (c == '\n') {
                if (carry.isNotEmpty() && carry[carry.length - 1] == '\r') carry.setLength(carry.length - 1)
                out.add(carry.toString())
                carry.setLength(0)
            } else if (carry.length < MAX_LINE) carry.append(c)
        }
    }
}
