package com.adone.app.feature.pdftools.domain

import java.util.Locale
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The tools on the PDF Tools grid. [multiInput]: the picker allows several files. */
enum class PdfTool(val label: String, val hint: String, val multiInput: Boolean = false, val imageInput: Boolean = false) {
    MERGE("Merge", "Join several PDFs into one", multiInput = true),
    SPLIT("Split", "By ranges, every N pages, or picked pages"),
    ROTATE("Rotate pages", "Turn some or all pages"),
    DELETE("Delete pages", "Remove pages you do not need"),
    REORDER("Reorder pages", "Change the page order"),
    COMPRESS("Compress", "Make the file smaller"),
    IMAGES_TO_PDF("Images to PDF", "Photos into one PDF", multiInput = true, imageInput = true),
    PDF_TO_IMAGES("PDF to images", "Each page as JPEG or PNG"),
    PROTECT("Protect", "Add a password (AES-256)"),
    UNLOCK("Remove password", "When you know the password"),
    PAGE_NUMBERS("Page numbers", "Print a number on every page"),
    WATERMARK("Watermark", "Text across every page"),
    EXTRACT_TEXT("Extract text", "Copy or share the text"),
}

// ───────────────────────── page ranges ─────────────────────────

sealed interface RangeResult {
    /** [ranges] are 1-based and inclusive, in the order typed. */
    data class Ok(val ranges: List<IntRange>) : RangeResult {
        /** Every page in order, repeats kept (a page may be extracted twice on purpose). */
        val pages: List<Int> get() = ranges.flatMap { it.toList() }
    }
    data class Error(val message: String) : RangeResult
}

object PageRanges {
    /**
     * Parses "1-3, 5, 8-10". Separators: comma, semicolon or spaces. "7-" means page 7 to the end and "-3"
     * means the first three pages. Pages are 1-based and must exist in a document of [pageCount] pages.
     */
    fun parse(text: String, pageCount: Int): RangeResult {
        if (pageCount <= 0) return RangeResult.Error("The document has no pages")
        // Spaces around a dash belong to the range ("1 - 3"), other spaces separate entries.
        val cleaned = text.trim().replace(Regex("""\s*[-–—]\s*"""), "-")
        if (cleaned.isEmpty()) return RangeResult.Error("Enter pages, for example 1-3,5")
        val parts = cleaned.split(Regex("""[,;\s]+""")).filter { it.isNotEmpty() }
        if (parts.isEmpty()) return RangeResult.Error("Enter pages, for example 1-3,5")
        val ranges = ArrayList<IntRange>()
        for (part in parts) {
            val m = Regex("""(\d{0,7})(-)?(\d{0,7})""").matchEntire(part)
                ?: return RangeResult.Error("\"$part\" is not a page or a range")
            val (a, dash, b) = m.destructured
            if ((a.isEmpty() && b.isEmpty()) || (dash.isEmpty() && b.isNotEmpty())) return RangeResult.Error("\"$part\" is not a page or a range")
            val start: Int
            val end: Int
            if (dash.isEmpty()) {
                // No dash: the regex put all digits in the first group.
                start = a.toInt(); end = start
            } else {
                start = if (a.isEmpty()) 1 else a.toInt()
                end = if (b.isEmpty()) pageCount else b.toInt()
            }
            if (start < 1 || end < 1) return RangeResult.Error("Pages start at 1")
            if (start > end) return RangeResult.Error("\"$part\": the first page is after the last")
            if (end > pageCount) return RangeResult.Error("\"$part\": the document has only $pageCount page" + (if (pageCount == 1) "" else "s"))
            ranges += start..end
        }
        return RangeResult.Ok(ranges)
    }

    /** Consecutive groups of [n] pages; the last group may be shorter. */
    fun everyN(pageCount: Int, n: Int): List<IntRange> {
        if (pageCount <= 0 || n <= 0) return emptyList()
        return (1..pageCount step n).map { it..min(pageCount, it + n - 1) }
    }

    fun everyNError(text: String, pageCount: Int): String? {
        val n = text.trim().toIntOrNull() ?: return "Enter a whole number"
        return when {
            n < 1 -> "Must be at least 1"
            n >= pageCount -> "Must be less than the number of pages ($pageCount)"
            else -> null
        }
    }

    fun label(range: IntRange): String = if (range.first == range.last) "${range.first}" else "${range.first}-${range.last}"

    /** Collapses a set of 1-based pages into the shortest range text, e.g. [1,2,3,5] → "1-3, 5". */
    fun compact(pages: Collection<Int>): String {
        val sorted = pages.distinct().sorted()
        if (sorted.isEmpty()) return ""
        val out = ArrayList<IntRange>()
        var start = sorted[0]
        var prev = start
        for (p in sorted.drop(1)) {
            if (p != prev + 1) { out += start..prev; start = p }
            prev = p
        }
        out += start..prev
        return out.joinToString(", ") { label(it) }
    }
}

// ───────────────────────── page plans (rotate / delete / reorder) ─────────────────────────

/** One page of the output: which source page (0-based) and how much extra clockwise rotation it gets. */
data class PageRef(val source: Int, val rotation: Int = 0)

object PagePlan {
    fun initial(pageCount: Int): List<PageRef> = List(max(0, pageCount)) { PageRef(it) }

    fun normalize(degrees: Int): Int = ((degrees % 360) + 360) % 360

    /** Adds [degrees] (a multiple of 90) to the pages at the given positions of the plan. */
    fun rotate(plan: List<PageRef>, positions: Set<Int>, degrees: Int): List<PageRef> {
        require(degrees % 90 == 0) { "Rotation must be a multiple of 90" }
        return plan.mapIndexed { i, p -> if (i in positions) p.copy(rotation = normalize(p.rotation + degrees)) else p }
    }

    fun delete(plan: List<PageRef>, positions: Set<Int>): List<PageRef> = plan.filterIndexed { i, _ -> i !in positions }

    fun move(plan: List<PageRef>, from: Int, to: Int): List<PageRef> {
        if (from !in plan.indices || to !in plan.indices || from == to) return plan
        val out = plan.toMutableList()
        out.add(to, out.removeAt(from))
        return out
    }

    fun isUnchanged(plan: List<PageRef>, pageCount: Int): Boolean = plan == initial(pageCount)

    /** Why the plan cannot be applied, or null. */
    fun error(plan: List<PageRef>, pageCount: Int): String? = when {
        plan.isEmpty() -> "At least one page must remain"
        plan.any { it.source !in 0 until pageCount } -> "The plan refers to a page that does not exist"
        isUnchanged(plan, pageCount) -> "Nothing has been changed yet"
        else -> null
    }
}

// ───────────────────────── names and sizes ─────────────────────────

object PdfNaming {
    const val MAX_TITLE = 80

    /** Display name of a picked file without its extension and without characters unsafe in file names. */
    fun baseName(fileName: String?): String {
        val raw = (fileName ?: "").substringAfterLast('/').substringAfterLast('\\').trim()
        val noExt = if (raw.contains('.') && raw.substringAfterLast('.').length in 1..5) raw.substringBeforeLast('.') else raw
        return noExt.replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), "_").trim('.', ' ').take(60).ifBlank { "Document" }
    }

    /** Title of an output: "<base> (<what was done>)", shortened so it never exceeds [MAX_TITLE]. */
    fun output(base: String, suffix: String): String {
        val s = " ($suffix)"
        return base.take(max(1, MAX_TITLE - s.length)).trimEnd() + s
    }

    fun part(base: String, index: Int, total: Int): String = output(base, "part $index of $total")
    fun pages(base: String, range: IntRange): String = output(base, (if (range.first == range.last) "page " else "pages ") + PageRanges.label(range))
    fun pageImage(base: String, page: Int): String = output(base, "page $page")

    fun exportName(title: String, extension: String): String =
        title.trim().replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), "_").trim('.', ' ').take(MAX_TITLE).ifBlank { "Document" } + "." + extension

    fun titleError(title: String): String? = when {
        title.isBlank() -> "Name is required"
        title.trim().length > MAX_TITLE -> "Name must be at most $MAX_TITLE characters"
        else -> null
    }
}

object Sizes {
    fun format(bytes: Long): String = when {
        bytes < 0 -> "0 B"
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0)
        bytes < 1024L * 1024 * 1024 -> String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024))
        else -> String.format(Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024 * 1024))
    }

    /** "42% smaller", "3% larger" or "same size". */
    fun change(before: Long, after: Long): String {
        if (before <= 0) return ""
        val pct = ((before - after) * 100.0 / before).roundToInt()
        return when {
            pct > 0 -> "$pct% smaller"
            pct < 0 -> "${-pct}% larger"
            else -> "same size"
        }
    }

    fun pages(count: Int): String = if (count == 1) "1 page" else "$count pages"
}

// ───────────────────────── options ─────────────────────────

enum class NumberStyle(val label: String) {
    PLAIN("1"), PAGE("Page 1"), OF_TOTAL("1 / 12"), PAGE_OF_TOTAL("Page 1 of 12");

    fun format(number: Int, total: Int): String = when (this) {
        PLAIN -> "$number"
        PAGE -> "Page $number"
        OF_TOTAL -> "$number / $total"
        PAGE_OF_TOTAL -> "Page $number of $total"
    }
}

enum class Corner(val label: String) {
    BOTTOM_CENTER("Bottom centre"), BOTTOM_RIGHT("Bottom right"), BOTTOM_LEFT("Bottom left"),
    TOP_CENTER("Top centre"), TOP_RIGHT("Top right"), TOP_LEFT("Top left"),
}

enum class CompressMode(val label: String, val dpi: Int, val quality: Int, val rasterises: Boolean) {
    LIGHT("Light", 0, 70, false),
    MEDIUM("Medium", 150, 70, true),
    STRONG("Strong", 100, 50, true);

    val explanation: String
        get() = if (rasterises) "Every page becomes a picture at $dpi dpi. Text can no longer be selected or searched, and small print gets softer."
        else "Re-compresses the photos inside the PDF. Text stays sharp and selectable. Little effect on PDFs without photos."
}

enum class ImageFormat(val label: String, val extension: String, val mime: String) {
    JPEG("JPEG", "jpg", "image/jpeg"), PNG("PNG", "png", "image/png")
}

object PdfOptions {
    const val MAX_WATERMARK = 60
    const val MIN_PASSWORD = 4
    /** The PDF standard truncates AES-256 passwords at 127 bytes of UTF-8. */
    const val MAX_PASSWORD_BYTES = 127
    val DPI_CHOICES = listOf(100, 150, 200, 300)
    const val MAX_RENDER_SIDE = 4000

    fun passwordError(password: String): String? = when {
        password.isEmpty() -> "Password is required"
        password.length < MIN_PASSWORD -> "Use at least $MIN_PASSWORD characters"
        password.toByteArray(Charsets.UTF_8).size > MAX_PASSWORD_BYTES -> "Password is too long"
        else -> null
    }

    fun confirmError(password: String, confirm: String): String? = if (password != confirm) "The passwords do not match" else null

    /** The built-in PDF fonts only cover Latin text; anything else would be printed as garbage or fail. */
    fun isPrintable(c: Char): Boolean = c.code in 0x20..0x7E || c.code in 0xA1..0xFF

    fun watermarkError(text: String): String? {
        val t = text.trim()
        return when {
            t.isEmpty() -> "Text is required"
            t.length > MAX_WATERMARK -> "Text must be at most $MAX_WATERMARK characters"
            !t.all(::isPrintable) -> "Only Latin letters, digits and common symbols can be printed"
            else -> null
        }
    }

    fun startNumberError(text: String): String? {
        val n = text.trim().toIntOrNull() ?: return "Enter a whole number"
        return if (n !in 0..99_999) "Must be between 0 and 99999" else null
    }

    /** Pixel size of a page of [widthPt]×[heightPt] points at [dpi], capped at [maxSide] on the long side. */
    fun renderSize(widthPt: Float, heightPt: Float, dpi: Int, maxSide: Int = MAX_RENDER_SIDE): Pair<Int, Int> {
        val scale = dpi / 72f
        var w = widthPt * scale
        var h = heightPt * scale
        val long = max(w, h)
        if (long > maxSide) { val f = maxSide / long; w *= f; h *= f }
        return max(1, w.roundToInt()) to max(1, h.roundToInt())
    }
}

// ───────────────────────── page geometry ─────────────────────────

/**
 * Maps "what the reader sees" (origin bottom-left of the displayed page, [width]×[height] points) onto the
 * page's own coordinate system, taking the page's /Rotate value and crop box into account.
 * [matrix] is a PDF matrix a b c d e f:  x' = a·x + c·y + e,  y' = b·x + d·y + f.
 */
data class VisualFrame(val width: Float, val height: Float, val matrix: FloatArray) {
    fun map(x: Float, y: Float): Pair<Float, Float> =
        (matrix[0] * x + matrix[2] * y + matrix[4]) to (matrix[1] * x + matrix[3] * y + matrix[5])
    override fun equals(other: Any?) = other is VisualFrame && width == other.width && height == other.height && matrix.contentEquals(other.matrix)
    override fun hashCode() = matrix.contentHashCode()
}

/** Placement of an image on a page, in points with the origin at the bottom-left. */
data class Placement(val pageWidth: Float, val pageHeight: Float, val x: Float, val y: Float, val width: Float, val height: Float)

object PdfLayout {
    const val A4_WIDTH = 595.28f
    const val A4_HEIGHT = 841.89f
    private const val IMAGE_MARGIN = 18f
    const val NUMBER_MARGIN = 28f
    const val NUMBER_FONT = 10f

    fun visualFrame(rotation: Int, cropX: Float, cropY: Float, cropW: Float, cropH: Float): VisualFrame = when (PagePlan.normalize(rotation)) {
        90 -> VisualFrame(cropH, cropW, floatArrayOf(0f, 1f, -1f, 0f, cropX + cropW, cropY))
        180 -> VisualFrame(cropW, cropH, floatArrayOf(-1f, 0f, 0f, -1f, cropX + cropW, cropY + cropH))
        270 -> VisualFrame(cropH, cropW, floatArrayOf(0f, -1f, 1f, 0f, cropX, cropY + cropH))
        else -> VisualFrame(cropW, cropH, floatArrayOf(1f, 0f, 0f, 1f, cropX, cropY))
    }

    /** Baseline start of a page number of [textWidth] points inside a frame of the given visual size. */
    fun numberPosition(corner: Corner, frameW: Float, frameH: Float, textWidth: Float, fontSize: Float = NUMBER_FONT): Pair<Float, Float> {
        val x = when (corner) {
            Corner.BOTTOM_LEFT, Corner.TOP_LEFT -> NUMBER_MARGIN
            Corner.BOTTOM_RIGHT, Corner.TOP_RIGHT -> frameW - NUMBER_MARGIN - textWidth
            else -> (frameW - textWidth) / 2f
        }
        val y = when (corner) {
            Corner.TOP_LEFT, Corner.TOP_CENTER, Corner.TOP_RIGHT -> frameH - NUMBER_MARGIN - fontSize * 0.7f
            else -> NUMBER_MARGIN
        }
        return max(0f, x) to max(0f, y)
    }

    /** Font size that makes a diagonal watermark span about 70 % of the page diagonal. */
    fun watermarkFontSize(frameW: Float, frameH: Float, widthAtSize1: Float): Float {
        if (widthAtSize1 <= 0f) return 48f
        return (0.7f * hypot(frameW, frameH) / widthAtSize1).coerceIn(8f, 160f)
    }

    /** Angle of the bottom-left → top-right diagonal, in radians. */
    fun diagonalAngle(frameW: Float, frameH: Float): Double = atan2(frameH.toDouble(), frameW.toDouble())

    /** A4 (landscape for wide images) with a small margin, or a page exactly the shape of the image. */
    fun place(imgW: Int, imgH: Int, fitToImage: Boolean): Placement {
        require(imgW > 0 && imgH > 0)
        if (fitToImage) {
            val scale = A4_HEIGHT / max(imgW, imgH)
            return Placement(imgW * scale, imgH * scale, 0f, 0f, imgW * scale, imgH * scale)
        }
        val landscape = imgW > imgH
        val pw = if (landscape) A4_HEIGHT else A4_WIDTH
        val ph = if (landscape) A4_WIDTH else A4_HEIGHT
        val scale = min((pw - 2 * IMAGE_MARGIN) / imgW, (ph - 2 * IMAGE_MARGIN) / imgH)
        val w = imgW * scale
        val h = imgH * scale
        return Placement(pw, ph, (pw - w) / 2f, (ph - h) / 2f, w, h)
    }
}
