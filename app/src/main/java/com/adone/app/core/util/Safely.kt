package com.adone.app.core.util

import kotlinx.coroutines.CancellationException
import java.io.FileNotFoundException
import java.io.IOException

/**
 * Shared guards for work on input the app does not control (picked files, pasted text, QR content, network
 * replies, media). The rule everywhere: a hostile or broken input may fail the one operation, never the app.
 *
 * `Throwable` is caught on purpose, not just `Exception`: the failures hostile input actually produces are
 * `StackOverflowError` (recursive parsers: org.json, PDFBox) and `OutOfMemoryError` (large decodes), and both
 * are `Error`s. Both unwind cleanly to the catch, so the operation can be reported as failed. The only thing
 * always passed on is `CancellationException`, because swallowing it would keep a cancelled coroutine running.
 */
sealed class Outcome<out T> {
    class Ok<T>(val value: T) : Outcome<T>()

    /** [message] is already fit to show; [error] is for diagnostics only and must not be shown. */
    class Failed(val error: Throwable, val message: String) : Outcome<Nothing>()

    fun valueOrNull(): T? = (this as? Ok<T>)?.value
    fun messageOrNull(): String? = (this as? Failed)?.message
}

/** Runs [block]; any failure except cancellation becomes [Outcome.Failed] with a plain-language message. */
inline fun <T> safely(default: String = Safely.GENERIC, block: () -> T): Outcome<T> = try {
    Outcome.Ok(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    Outcome.Failed(e, e.userMessage(default))
}

/** Runs [block]; null on any failure except cancellation. For best-effort work (previews, thumbnails, probes). */
inline fun <T> safelyOrNull(block: () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    null
}

/**
 * What to tell the user. Never the exception's own text or class name: those are for developers and can
 * carry file paths. [default] is the caller's sentence for "this particular thing did not work" and is used
 * whenever the cause says nothing more useful.
 */
fun Throwable.userMessage(default: String = Safely.GENERIC): String {
    // Look through wrappers (ExecutionException, RuntimeException(cause)) for a cause that says more; bounded against cycles.
    var t: Throwable = this
    var hops = 0
    while (hops++ < 8) {
        Safely.known(t)?.let { return it }
        t = t.cause?.takeIf { it !== t } ?: break
    }
    return default
}

object Safely {
    const val GENERIC = "That did not work. Please try again."
    const val TOO_LARGE = "This file is too large to open on this phone."
    const val TOO_COMPLEX = "This file is damaged or too complex to open."
    const val NOT_ALLOWED = "AD ONE is not allowed to open that file. Please pick it again."
    const val MISSING = "The file could not be found. It may have been moved or deleted."
    const val STORAGE_FULL = "There is not enough free storage on this phone."
    const val BAD_FORMAT = "This file is damaged or not in a format AD ONE can read."

    /** Text imports are held in memory several times over (bytes, string, parsed rows): refuse more than this before reading. */
    const val MAX_TEXT_IMPORT_BYTES = 20 * 1024 * 1024

    /** Message for a cause that is understood on its own, else null. */
    fun known(t: Throwable): String? = when (t) {
        is OutOfMemoryError -> TOO_LARGE
        is StackOverflowError -> TOO_COMPLEX
        is SecurityException -> NOT_ALLOWED
        is FileNotFoundException -> MISSING
        is IOException -> if (isStorageFull(t)) STORAGE_FULL else null
        is org.json.JSONException, is NumberFormatException, is java.time.DateTimeException,
        is java.nio.charset.CharacterCodingException, is IndexOutOfBoundsException, is NegativeArraySizeException -> BAD_FORMAT
        else -> null
    }

    private fun isStorageFull(t: Throwable): Boolean {
        val m = t.message ?: return false
        return m.contains("ENOSPC") || m.contains("No space left", ignoreCase = true)
    }
}

/**
 * Cheap pre-check for JSON that would overflow the stack of a recursive parser. Android's org.json recurses
 * once per `[` or `{`, so a file of a few hundred kilobytes of brackets ends the process (P2SEC-04).
 *
 * The scan follows the lexical rules of Android's lenient `JSONTokener`, not strict JSON, so that nothing
 * the parser would treat as structure can be hidden from it: strings may use `"` or `'`, a quote in the
 * middle of a bare word does not open a string, and `//`, `#` and block comments are skipped.
 * One linear pass, no allocation, stops as soon as the limit is passed.
 */
object JsonGuard {
    /** Real exports nest 5 to 8 levels; 200 is far above any of them and far below what a 512 KB thread stack takes. */
    const val MAX_DEPTH = 200

    /** The deepest nesting of arrays and objects in [text], or [limit] + 1 as soon as it goes beyond [limit]. */
    fun depth(text: CharSequence, limit: Int = MAX_DEPTH): Int {
        var depth = 0
        var max = 0
        var quote = 0.toChar()   // the quote character of the string being read, or 0 outside strings
        var inWord = false       // inside a bare (unquoted) word, where a quote is an ordinary character
        var i = 0
        val n = text.length
        while (i < n) {
            val c = text[i]
            if (quote != 0.toChar()) {
                if (c == '\\') i++ else if (c == quote) quote = 0.toChar()
                i++
                continue
            }
            when (c) {
                '{', '[' -> { inWord = false; if (++depth > max) { max = depth; if (max > limit) return limit + 1 } }
                '}', ']' -> { inWord = false; if (depth > 0) depth-- }
                '"', '\'' -> if (!inWord) quote = c
                '#' -> { inWord = false; while (i + 1 < n && text[i + 1] != '\n' && text[i + 1] != '\r') i++ }
                '/' -> {
                    inWord = false
                    val next = if (i + 1 < n) text[i + 1] else ' '
                    if (next == '/') {
                        while (i + 1 < n && text[i + 1] != '\n' && text[i + 1] != '\r') i++
                    } else if (next == '*') {
                        val end = indexOf(text, "*/", i + 2)
                        i = if (end < 0) n else end + 1
                    }
                }
                ':', ',', '=', ';', '\\', ' ', '\t', '\n', '\r', '\u000C' -> inWord = false
                else -> inWord = true
            }
            i++
        }
        return max
    }

    fun tooDeep(text: CharSequence, limit: Int = MAX_DEPTH): Boolean = depth(text, limit) > limit

    private fun indexOf(text: CharSequence, what: String, from: Int): Int {
        var i = from
        while (i + what.length <= text.length) {
            var j = 0
            while (j < what.length && text[i + j] == what[j]) j++
            if (j == what.length) return i
            i++
        }
        return -1
    }
}
