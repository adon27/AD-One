package com.adone.app.feature.ittools.domain

import java.util.regex.Matcher
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

/** The pattern did not finish within its time allowance (catastrophic backtracking). */
class RegexTimeout : RuntimeException("Timed out")

/** Earlier patterns that timed out are still unwinding and hold all the worker slots. */
class RegexBusy : RuntimeException("Busy")

/**
 * Text that refuses to be read after a deadline. A backtracking matcher that reads its input through
 * [get] is stopped from inside its own loop, however deep in backtracking it is.
 * The clock is checked every 512 reads: often enough to stop within a millisecond, rarely enough not to slow matching.
 */
class DeadlineText(private val inner: CharSequence, private val deadlineNanos: Long) : CharSequence {
    private var reads = 0
    override val length: Int get() = inner.length
    override fun get(index: Int): Char {
        if (++reads and 511 == 0 && (System.nanoTime() > deadlineNanos || Thread.currentThread().isInterrupted)) throw RegexTimeout()
        return inner[index]
    }
    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = DeadlineText(inner.subSequence(startIndex, endIndex), deadlineNanos)
    override fun toString(): String = inner.toString()
}

data class RegexFlags(val ignoreCase: Boolean = false, val multiline: Boolean = false, val dotAll: Boolean = false, val comments: Boolean = false, val unicode: Boolean = false) {
    val bits: Int get() = (if (ignoreCase) Pattern.CASE_INSENSITIVE else 0) or (if (multiline) Pattern.MULTILINE else 0) or
        (if (dotAll) Pattern.DOTALL else 0) or (if (comments) Pattern.COMMENTS else 0) or (if (unicode) Pattern.UNICODE_CASE else 0)

    /** "ims" style letters, as written after a /pattern/. */
    val letters: String get() = buildString { if (ignoreCase) append('i'); if (multiline) append('m'); if (dotAll) append('s'); if (comments) append('x'); if (unicode) append('u') }

    companion object {
        fun of(letters: String) = RegexFlags('i' in letters, 'm' in letters, 's' in letters, 'x' in letters, 'u' in letters)
    }
}

data class GroupHit(val index: Int, val name: String?, val start: Int, val end: Int, val value: String?)
data class MatchHit(val start: Int, val end: Int, val value: String, val groups: List<GroupHit>)

sealed class RegexOutcome<out T> {
    class Ok<T>(val value: T) : RegexOutcome<T>()
    /** [index] is the position in the pattern the engine complained about, or -1. */
    class BadPattern(val message: String, val index: Int) : RegexOutcome<Nothing>()
    class Failed(val message: String) : RegexOutcome<Nothing>()
    object Timeout : RegexOutcome<Nothing>()
    object Busy : RegexOutcome<Nothing>()
}

class FindResult(val matches: List<MatchHit>, val groupNames: List<String>, val groupCount: Int, /** More matches exist than were collected. */ val truncated: Boolean)

/** A saved pattern. [flags] uses the letters i, m, s, x, u. */
data class RegexSnippet(val name: String, val pattern: String, val flags: String = "", val sample: String = "")

object RegexTool {
    const val MAX_TEXT = 1_000_000
    const val MAX_PATTERN = 5_000
    const val MAX_MATCHES = 2_000
    const val DEFAULT_TIMEOUT_MS = 2_000L
    const val MAX_SNIPPETS = 200

    /** Workers that timed out and have not come back. Android's matcher runs in native code that cannot be interrupted. */
    private val stuck = ArrayList<Thread>()
    private const val MAX_STUCK = 2

    /**
     * Runs [block] on its own thread and waits at most [timeoutMs].
     *
     * Two defences, because the two runtimes differ. On a desktop JVM the matcher reads the text through
     * [DeadlineText], which throws once the deadline passes, so the worker stops by itself. Android hands a copy of
     * the text to native code that offers no way to stop it: there the wait simply ends, the caller gets
     * [RegexTimeout] and the worker (lowest priority, daemon) is left to finish alone. At most [MAX_STUCK] such
     * workers may exist; after that [RegexBusy] is thrown instead of starting another.
     */
    fun <T> guarded(timeoutMs: Long, block: (deadlineNanos: Long) -> T): T {
        synchronized(stuck) {
            stuck.removeAll { !it.isAlive }
            if (stuck.size >= MAX_STUCK) throw RegexBusy()
        }
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        val box = arrayOfNulls<Any>(2) // [0] result, [1] error
        // A roomy stack: java.util.regex recurses per repetition and overflows a default one on long inputs.
        val worker = Thread(null, {
            try { box[0] = block(deadline) } catch (t: Throwable) { box[1] = t }
        }, "it-regex", 4L * 1024 * 1024)
        worker.isDaemon = true
        worker.priority = Thread.MIN_PRIORITY
        worker.start()
        try {
            worker.join(timeoutMs + 250)
        } catch (e: InterruptedException) {
            worker.interrupt()
            synchronized(stuck) { if (worker.isAlive) stuck.add(worker) }
            throw e
        }
        if (worker.isAlive) {
            worker.interrupt()
            worker.join(100)
            synchronized(stuck) { if (worker.isAlive) stuck.add(worker) }
            throw RegexTimeout()
        }
        box[1]?.let { throw it as Throwable }
        @Suppress("UNCHECKED_CAST")
        return box[0] as T
    }

    private fun <T> outcome(pattern: String, flags: RegexFlags, text: CharSequence, timeoutMs: Long, work: (Pattern, CharSequence) -> T): RegexOutcome<T> {
        if (pattern.length > MAX_PATTERN) return RegexOutcome.Failed("The pattern is longer than $MAX_PATTERN characters.")
        if (text.length > MAX_TEXT) return RegexOutcome.Failed("The text is longer than 1 MB. Shorten it to test here.")
        return try {
            RegexOutcome.Ok(guarded(timeoutMs) { deadline -> work(Pattern.compile(pattern, flags.bits), DeadlineText(text, deadline)) })
        } catch (e: PatternSyntaxException) {
            RegexOutcome.BadPattern(e.description ?: "The pattern is not valid", e.index)
        } catch (e: RegexTimeout) {
            RegexOutcome.Timeout
        } catch (e: RegexBusy) {
            RegexOutcome.Busy
        } catch (e: InterruptedException) {
            throw e
        } catch (e: StackOverflowError) {
            RegexOutcome.Failed("The pattern nests too deeply for this text.")
        } catch (e: OutOfMemoryError) {
            RegexOutcome.Failed("Not enough memory for this pattern and text.")
        } catch (e: IllegalArgumentException) {
            RegexOutcome.Failed(e.message?.take(160) ?: "The pattern or replacement is not valid.")
        } catch (e: IndexOutOfBoundsException) {
            RegexOutcome.Failed(e.message?.take(160) ?: "The replacement refers to a group that does not exist.")
        } catch (e: RuntimeException) {
            RegexOutcome.Failed("The pattern could not be run.")
        }
    }

    /** Names of the named groups, in the order they open. Found by reading the pattern: there is no portable API for it. */
    fun groupNames(pattern: String): List<String> {
        val names = ArrayList<String>()
        var i = 0
        var inClass = false
        while (i < pattern.length) {
            val c = pattern[i]
            when {
                c == '\\' -> i++
                inClass -> if (c == ']') inClass = false
                c == '[' -> inClass = true
                c == '(' && pattern.startsWith("(?<", i) && i + 3 < pattern.length && pattern[i + 3].isLetter() -> {
                    val end = pattern.indexOf('>', i + 3)
                    if (end > 0) names.add(pattern.substring(i + 3, end))
                }
            }
            i++
        }
        return names
    }

    private fun hit(m: Matcher, names: List<String>): MatchHit {
        val byIndex = HashMap<Int, String>()
        // A named group is also a numbered one; find its number by position so the table shows both.
        for (n in names) {
            val s = try { m.start(n) } catch (e: IllegalArgumentException) { continue }
            for (g in 1..m.groupCount()) if (g !in byIndex && m.start(g) == s && m.end(g) == m.end(n)) { byIndex[g] = n; break }
        }
        val groups = (1..m.groupCount()).map { g -> GroupHit(g, byIndex[g], m.start(g), m.end(g), m.group(g)?.let { if (it.length > 500) it.take(500) + "…" else it }) }
        val v = m.group()
        return MatchHit(m.start(), m.end(), if (v.length > 500) v.take(500) + "…" else v, groups)
    }

    fun find(pattern: String, flags: RegexFlags, text: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS, maxMatches: Int = MAX_MATCHES): RegexOutcome<FindResult> {
        val names = groupNames(pattern)
        return outcome(pattern, flags, text, timeoutMs) { p, input ->
            val m = p.matcher(input)
            val hits = ArrayList<MatchHit>()
            var more = false
            while (m.find()) {
                if (hits.size >= maxMatches) { more = true; break }
                hits.add(hit(m, names))
            }
            FindResult(hits, names, m.groupCount(), more)
        }
    }

    /** Replacement syntax is Java's: $1, a named group in dollar-braces, and \$ for a literal dollar sign. */
    fun replace(pattern: String, flags: RegexFlags, text: String, replacement: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): RegexOutcome<String> =
        outcome(pattern, flags, text, timeoutMs) { p, input -> p.matcher(input).replaceAll(replacement) }

    fun split(pattern: String, flags: RegexFlags, text: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS, maxParts: Int = MAX_MATCHES): RegexOutcome<List<String>> =
        outcome(pattern, flags, text, timeoutMs) { p, input -> p.split(input, maxParts + 1).map { it.toString() } }

    /** The compiled pattern, or null when it is not valid. Other tools use it to filter lines with a pattern the user typed. */
    fun matcherFor(pattern: String, flags: RegexFlags): Pattern? = try { if (pattern.length > MAX_PATTERN) null else Pattern.compile(pattern, flags.bits) } catch (e: PatternSyntaxException) { null }

    val CHEAT_SHEET: List<Pair<String, String>> = listOf(
        "." to "any character except a line break (with s: any character)",
        "\\d  \\w  \\s" to "digit, word character, white space (capitals negate: \\D \\W \\S)",
        "[abc]  [^abc]  [a-z]" to "one of, none of, a range",
        "^  $" to "start, end of the text (with m: of each line)",
        "\\b" to "word boundary",
        "a*  a+  a?" to "zero or more, one or more, optional",
        "a{3}  a{2,5}  a{2,}" to "exactly 3, 2 to 5, 2 or more",
        "a*?  a+?" to "lazy: as few as possible",
        "a|b" to "a or b",
        "(abc)" to "capturing group, used as $1 in a replacement",
        "(?<name>abc)" to "named group, used as \${name}",
        "(?:abc)" to "group without capturing",
        "(?=abc)  (?!abc)" to "followed by, not followed by",
        "(?<=abc)  (?<!abc)" to "preceded by, not preceded by",
        "\\1  \\k<name>" to "the same text group 1 / the named group matched",
        "\\.  \\\\  \\(" to "a literal . \\ (",
        "\\t  \\n  \\r" to "tab, line feed, carriage return",
        "\\p{L}  \\p{Lu}  \\p{N}" to "any letter, upper-case letter, any number (Unicode)",
        "(?i)" to "switch a flag on inside the pattern",
    )

    val EXAMPLES: List<RegexSnippet> = listOf(
        RegexSnippet("IPv4 address", "\\b(?:(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)\\b"),
        RegexSnippet("MAC address", "\\b(?:[0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}\\b"),
        RegexSnippet("Email address", "[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"),
        RegexSnippet("URL", "https?://[^\\s\"'<>]+"),
        RegexSnippet("ISO date and time", "\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}:\\d{2}"),
        RegexSnippet("UUID", "[0-9a-fA-F]{8}-(?:[0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}"),
        RegexSnippet("Windows event id", "Event(?:\\s?ID)?[:=\\s]+(?<id>\\d{1,5})", "i"),
        RegexSnippet("Key = value", "^\\s*(?<key>[\\w.-]+)\\s*=\\s*(?<value>.*)$", "m"),
    )

    fun encodeSnippets(list: List<RegexSnippet>): String = JsonTool.pretty(
        JNode.Arr(list.take(MAX_SNIPPETS).map { s ->
            JNode.Obj(listOf("name" to JNode.Str(s.name), "pattern" to JNode.Str(s.pattern), "flags" to JNode.Str(s.flags), "sample" to JNode.Str(s.sample)))
        }),
    )

    /** Unreadable or foreign content gives an empty list; entries without a pattern are skipped. */
    fun decodeSnippets(json: String): List<RegexSnippet> {
        val root = try { JsonTool.parse(json) as? JNode.Arr } catch (e: JsonError) { null } ?: return emptyList()
        fun str(o: JNode.Obj, k: String, max: Int) = ((o.get(k) as? JNode.Str)?.value ?: "").take(max)
        return root.items.asSequence().mapNotNull { it as? JNode.Obj }.map { o ->
            RegexSnippet(str(o, "name", 80), str(o, "pattern", MAX_PATTERN), str(o, "flags", 5).filter { it in "imsxu" }, str(o, "sample", 2000))
        }.filter { it.pattern.isNotEmpty() && it.name.isNotBlank() }.take(MAX_SNIPPETS).toList()
    }
}
