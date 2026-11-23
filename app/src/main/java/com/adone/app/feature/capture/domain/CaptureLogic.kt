package com.adone.app.feature.capture.domain

import com.adone.app.core.ui.Routes
import com.adone.app.core.util.Money
import java.util.Locale

/** What another app handed over. */
enum class SharedKind { TEXT, LINK, IMAGE, PDF, UNSUPPORTED }

/** Where shared content can be saved. [place] is the name used in the confirmation line. */
enum class Destination(val label: String, val hint: String, val place: String) {
    NOTE("Note", "Keep it in Knowledge", "Notes"),
    TASK("Task", "Something to do", "Tasks"),
    INBOX("Inbox item", "Decide later in the Assistant", "the Assistant inbox"),
    SNIPPET("Snippet", "Text you paste often", "Snippets"),
    RECEIPT("Receipt", "A photo of a bill", "Receipts"),
    DOCUMENT("Document", "Keep the file in AD ONE", "Documents");

    val tag: String get() = "share_dest_" + name.lowercase(Locale.ROOT)
}

/** One shared file: its position in the list the other app sent and what it claims to be. */
data class SharedFile(val index: Int, val kind: SharedKind)

data class SharedContent(
    val kind: SharedKind,
    val text: String = "",
    val subject: String = "",
    val files: List<SharedFile> = emptyList(),
    /** Files that were left out: of a type AD ONE does not take, or beyond [ShareClassifier.MAX_FILES]. */
    val skipped: Int = 0,
    /** The text is inside the single shared file (a .txt) and still has to be read. */
    val textInFile: Boolean = false,
)

/** Limits for everything that comes in from outside. */
object CaptureLimits {
    const val MAX_FILE_BYTES = 50L * 1024 * 1024
    const val MAX_IMAGE_BYTES = 25L * 1024 * 1024
    const val MAX_TEXT_FILE_BYTES = 256 * 1024
    const val NOTE_TITLE = 100
    const val NOTE_CONTENT = 50_000
    const val TASK_TITLE = 120
    const val TASK_NOTES = 2_000
    const val INBOX_TEXT = 500
    const val SNIPPET_TITLE = 80
    const val SNIPPET_TEXT = 10_000
    const val EXPENSE_NOTE = 200
    const val DOC_TITLE = 80
}

/** Decides what a share is and where it may go (unit tested). */
object ShareClassifier {
    const val ACTION_SEND = "android.intent.action.SEND"
    const val ACTION_SEND_MULTIPLE = "android.intent.action.SEND_MULTIPLE"
    const val MAX_FILES = 10
    const val MAX_TEXT = CaptureLimits.NOTE_CONTENT

    private fun clean(mime: String?): String = mime.orEmpty().substringBefore(';').trim().lowercase(Locale.ROOT)

    /** IMAGE, PDF, TEXT (a text file) or UNSUPPORTED for a MIME type. */
    fun kindOfMime(mime: String?): SharedKind {
        val m = clean(mime)
        return when {
            // Vector pictures cannot be opened as a photo; everything else under image/ is checked when it is read.
            m == "image/svg+xml" -> SharedKind.UNSUPPORTED
            m.startsWith("image/") -> SharedKind.IMAGE
            m == "application/pdf" || m == "application/x-pdf" -> SharedKind.PDF
            m.startsWith("text/") -> SharedKind.TEXT
            else -> SharedKind.UNSUPPORTED
        }
    }

    private fun vague(mime: String): Boolean = mime.isEmpty() || mime == "*/*" || mime == "application/octet-stream" || mime == "application/*"

    /**
     * @param type the MIME type of the share as a whole
     * @param streamMimes one entry per shared file: the type its provider reports, or null when unknown
     */
    fun classify(action: String?, type: String?, text: String?, subject: String?, streamMimes: List<String?>): SharedContent {
        val none = SharedContent(SharedKind.UNSUPPORTED)
        if (action != ACTION_SEND && action != ACTION_SEND_MULTIPLE) return none
        val whole = clean(type)
        val body = text.orEmpty().take(MAX_TEXT).trim()
        val title = SharedText.oneLine(subject.orEmpty()).take(CaptureLimits.NOTE_TITLE)
        val asText = SharedContent(if (SharedText.isLink(body)) SharedKind.LINK else SharedKind.TEXT, text = body, subject = title)

        // A text share with its text in the intent is text, whatever else is attached (a preview picture, for example).
        if (body.isNotEmpty() && whole.startsWith("text/")) return asText

        val kinds = streamMimes.map { own -> kindOfMime(clean(own).takeIf { !vague(it) } ?: whole) }
        val files = kinds.mapIndexedNotNull { i, k -> if (k == SharedKind.IMAGE || k == SharedKind.PDF) SharedFile(i, k) else null }
        if (files.isNotEmpty()) {
            val kept = files.take(MAX_FILES)
            return SharedContent(kept.first().kind, text = body, subject = title, files = kept, skipped = streamMimes.size - kept.size)
        }
        if (body.isNotEmpty()) return asText
        // A single text file and nothing else: its content is the text.
        if (streamMimes.size == 1 && kinds[0] == SharedKind.TEXT) return SharedContent(SharedKind.TEXT, subject = title, files = listOf(SharedFile(0, SharedKind.TEXT)), textInFile = true)
        return none.copy(skipped = streamMimes.size)
    }

    /** Destinations in the order they are offered. [snippets] is false when the Snippets tool is not installed in this build. */
    fun destinations(content: SharedContent, snippets: Boolean = true): List<Destination> = when (content.kind) {
        SharedKind.TEXT, SharedKind.LINK -> listOfNotNull(Destination.NOTE, Destination.TASK, Destination.INBOX, Destination.SNIPPET.takeIf { snippets })
        // A receipt is a photo: offered only when every file is a picture.
        SharedKind.IMAGE, SharedKind.PDF ->
            if (content.files.isNotEmpty() && content.files.all { it.kind == SharedKind.IMAGE }) listOf(Destination.RECEIPT, Destination.DOCUMENT) else listOf(Destination.DOCUMENT)
        SharedKind.UNSUPPORTED -> emptyList()
    }

    /** One line that tells the user what arrived. */
    fun describe(content: SharedContent): String {
        val images = content.files.count { it.kind == SharedKind.IMAGE }
        val pdfs = content.files.count { it.kind == SharedKind.PDF }
        val what = when (content.kind) {
            SharedKind.LINK -> "Link to ${SharedText.host(content.text) ?: "a web page"}"
            SharedKind.TEXT -> if (content.textInFile) "A text file" else "Text, ${count(content.text.length, "character")}"
            SharedKind.IMAGE, SharedKind.PDF -> listOfNotNull(
                count(images, "picture").takeIf { images > 0 },
                (if (pdfs == 1) "1 PDF" else "$pdfs PDFs").takeIf { pdfs > 0 },
            ).joinToString(" and ")
            SharedKind.UNSUPPORTED -> "Nothing AD ONE can save"
        }
        return if (content.skipped > 0 && content.kind != SharedKind.UNSUPPORTED) "$what (${count(content.skipped, "other file")} left out)" else what
    }

    fun count(n: Int, noun: String): String = if (n == 1) "1 $noun" else "$n ${noun}s"
}

/** Titles and links from shared text (unit tested). */
object SharedText {
    private val SPACES = Regex("\\s+")
    private val URL = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
    const val FALLBACK_TITLE = "Shared text"

    fun oneLine(s: String): String = s.replace(SPACES, " ").trim()

    /** The first web address in [text], without the punctuation that usually follows a link in a sentence. */
    fun firstUrl(text: String): String? =
        URL.find(text)?.value?.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}')?.takeIf { host(it) != null }

    /** True when the whole text is one web address. */
    fun isLink(text: String): Boolean {
        val t = text.trim()
        return t.isNotEmpty() && t.length <= 2_000 && t.none { it.isWhitespace() } && URL.matchEntire(t) != null && host(t) != null
    }

    /** "example.com" for "https://www.example.com:8080/a?b". Null when there is no host. */
    fun host(url: String): String? {
        val t = url.trim()
        if (!t.startsWith("http://", ignoreCase = true) && !t.startsWith("https://", ignoreCase = true)) return null
        val authority = t.substringAfter("://").takeWhile { it != '/' && it != '?' && it != '#' }.substringAfterLast('@')
        val host = (if (authority.startsWith("[")) authority.substringBefore(']') + "]" else authority.substringBefore(':')).lowercase(Locale.ROOT).removePrefix("www.")
        return host.takeIf { it.isNotEmpty() && it.length <= 253 && it.none { c -> c.isWhitespace() } }
    }

    /** At most [max] characters, cut at a word where possible, with "…" when something was cut. */
    fun shorten(s: String, max: Int): String {
        if (max <= 0) return ""
        if (s.length <= max) return s
        val cut = s.take(max - 1)
        // Already at the end of a word when the next character is a space.
        if (s[max - 1] == ' ') return cut.trimEnd() + "…"
        val space = cut.lastIndexOf(' ')
        return (if (space >= max / 2) cut.take(space) else cut).trimEnd() + "…"
    }

    /**
     * A title for shared text: the subject the other app gave (a page title, usually), else the site name for
     * a link, else the first line.
     */
    fun title(text: String, subject: String, max: Int): String {
        val given = oneLine(subject)
        if (given.isNotEmpty()) return shorten(given, max)
        if (isLink(text)) return shorten(host(text) ?: FALLBACK_TITLE, max)
        val first = text.lineSequence().map { oneLine(it) }.firstOrNull { it.isNotEmpty() } ?: return FALLBACK_TITLE
        return shorten(first, max).ifBlank { FALLBACK_TITLE }
    }

    /** What goes under a task's title: the text, unless the title already says all of it. */
    fun remainder(text: String, title: String, max: Int): String {
        val t = text.trim()
        return if (oneLine(t) == oneLine(title)) "" else t.take(max)
    }
}

/** Amounts typed into the quick expense sheet (unit tested). */
object CaptureAmounts {
    private val PREFIX = Regex("""^(₹|rs\.?|inr|\$|€|£)\s*""", RegexOption.IGNORE_CASE)

    /** Minor units for "250", "1,250.50", "₹ 99" or "Rs. 40"; null when it is not an amount above zero. */
    fun parse(input: String): Long? = Money.parse(input.trim().replace(PREFIX, ""))?.takeIf { it > 0 }

    fun error(input: String): String? = when {
        input.isBlank() -> "Enter the amount"
        Money.parse(input.trim().replace(PREFIX, "")) == null -> "Enter a valid amount, e.g. 1250.50"
        parse(input) == null -> "The amount must be greater than zero"
        else -> null
    }
}

/** The four things the quick capture sheet can do; [key] is the value of the "kind" extra. */
enum class QuickKind(val key: String, val title: String, val route: String) {
    TASK("task", "New task", Routes.CALENDAR),
    EXPENSE("expense", "New expense", Routes.FINANCE),
    NOTE("note", "New note", Routes.KNOWLEDGE),
    VOICE("voice", "Voice recording", Routes.RECORDER);

    companion object {
        const val ACTION = "com.adone.app.action.QUICK_CAPTURE"
        const val EXTRA_KIND = "kind"

        /** Null for a missing or unknown value: the sheet then closes without doing anything. */
        fun of(raw: String?): QuickKind? = raw?.trim()?.lowercase(Locale.ROOT)?.let { k -> entries.firstOrNull { it.key == k } }
    }
}

enum class DueChoice(val label: String) {
    NONE("No date"), TODAY("Today"), TOMORROW("Tomorrow");

    /** Epoch day, or null for no due date. */
    fun day(today: Long): Long? = when (this) {
        NONE -> null
        TODAY -> today
        TOMORROW -> today + 1
    }
}

/** Looks at the first bytes of a file instead of trusting the type its sender claimed (unit tested). */
object FileSniffer {
    const val HEAD_BYTES = 1024

    /** The PDF marker may be preceded by a little junk, so the first kilobyte is searched. */
    fun isPdf(head: ByteArray, length: Int = head.size): Boolean {
        val n = minOf(length, head.size, HEAD_BYTES)
        val marker = byteArrayOf('%'.code.toByte(), 'P'.code.toByte(), 'D'.code.toByte(), 'F'.code.toByte(), '-'.code.toByte())
        var i = 0
        while (i + marker.size <= n) {
            var j = 0
            while (j < marker.size && head[i + j] == marker[j]) j++
            if (j == marker.size) return true
            i++
        }
        return false
    }

    /** A title from a file name: no folder, no extension, no control characters. "" when nothing usable is left. */
    fun titleFromName(name: String?, max: Int = CaptureLimits.DOC_TITLE): String {
        val base = name.orEmpty().substringAfterLast('/').substringAfterLast('\\')
        val stem = if (base.contains('.') && base.substringAfterLast('.').length in 1..5) base.substringBeforeLast('.') else base
        return stem.filter { !it.isISOControl() }.replace(Regex("[_\\s]+"), " ").trim().take(max).trim()
    }
}

/** The line shown after saving (unit tested). */
object CaptureLines {
    fun saved(dest: Destination, title: String): String = "Saved to ${dest.place}: ${SharedText.shorten(SharedText.oneLine(title), 60)}"

    fun files(dest: Destination, saved: Int, failed: Int): String {
        val what = if (dest == Destination.RECEIPT) ShareClassifier.count(saved, "receipt") else ShareClassifier.count(saved, "file")
        return "Saved $what to ${dest.place}." + if (failed > 0) " ${ShareClassifier.count(failed, "file")} could not be saved." else ""
    }
}
