package com.adone.app.feature.imagetools.domain

import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class ImageTool(val label: String, val hint: String) {
    RESIZE("Resize", "By pixels or percent"),
    COMPRESS("Compress", "By quality or to a target size"),
    CONVERT("Convert", "JPEG, PNG or WebP"),
    CROP("Crop", "Free or fixed shape"),
    ROTATE("Rotate / Flip", "Turn or mirror"),
    METADATA("Remove metadata", "Strip location and camera details"),
    WATERMARK("Watermark", "Put text on the picture"),
    ADJUST("Adjust", "Brightness, contrast, saturation"),
    BATCH("Batch", "Resize, compress or convert many"),
}

enum class OutFormat(val label: String, val extension: String, val mime: String, val lossy: Boolean) {
    JPEG("JPEG", "jpg", "image/jpeg", true),
    PNG("PNG", "png", "image/png", false),
    WEBP("WebP", "webp", "image/webp", true);

    companion object {
        /** Format to keep when the user did not ask for a conversion. Unknown types become JPEG. */
        fun fromMime(mime: String?): OutFormat = when (mime?.lowercase()) {
            "image/png" -> PNG
            "image/webp" -> WEBP
            else -> JPEG
        }
    }
}

// ───────────────────────── dimensions ─────────────────────────

object Dimensions {
    /** Largest side an image is decoded at; bigger pictures are reduced on load to protect memory. */
    const val LOAD_MAX_SIDE = 4096
    const val MAX_SIDE = 8000
    const val MAX_PIXELS = 16_000_000L

    /** Height that keeps the aspect ratio of [srcW]×[srcH] at the given [width]; at least 1. */
    fun heightFor(width: Int, srcW: Int, srcH: Int): Int =
        if (srcW <= 0) 1 else max(1, (width.toLong() * srcH / srcW.toDouble()).roundToInt())

    fun widthFor(height: Int, srcW: Int, srcH: Int): Int =
        if (srcH <= 0) 1 else max(1, (height.toLong() * srcW / srcH.toDouble()).roundToInt())

    fun byPercent(srcW: Int, srcH: Int, percent: Int): Pair<Int, Int> =
        max(1, (srcW * percent / 100.0).roundToInt()) to max(1, (srcH * percent / 100.0).roundToInt())

    /** Scales down so the longer side is at most [maxSide]; never enlarges. */
    fun fitWithin(srcW: Int, srcH: Int, maxSide: Int): Pair<Int, Int> {
        val long = max(srcW, srcH)
        if (long <= maxSide || long <= 0) return srcW to srcH
        val f = maxSide / long.toDouble()
        return max(1, (srcW * f).roundToInt()) to max(1, (srcH * f).roundToInt())
    }

    /** inSampleSize (power of two) so the decoded long side is close to, but not below, [maxSide]. */
    fun sampleSize(srcW: Int, srcH: Int, maxSide: Int): Int {
        var sample = 1
        while (max(srcW, srcH) / (sample * 2) >= maxSide) sample *= 2
        return sample
    }

    /** Smallest power-of-two sample size at which the decoded long side is at most [maxSide]. */
    fun sampleToFit(srcW: Int, srcH: Int, maxSide: Int): Int {
        var sample = 1
        while (max(srcW, srcH) / sample > maxSide && sample < 64) sample *= 2
        return sample
    }

    fun sideError(text: String, label: String): String? {
        if (text.isBlank()) return "$label is required"
        val n = text.trim().toIntOrNull() ?: return "$label must be a whole number"
        return when {
            n < 1 -> "$label must be at least 1"
            n > MAX_SIDE -> "$label must be at most $MAX_SIDE"
            else -> null
        }
    }

    fun sizeError(width: Int, height: Int): String? = when {
        width < 1 || height < 1 -> "The image would be empty"
        width > MAX_SIDE || height > MAX_SIDE -> "Each side must be at most $MAX_SIDE pixels"
        width.toLong() * height > MAX_PIXELS -> "That is too many pixels for this phone to process safely (limit ${MAX_PIXELS / 1_000_000} megapixels)"
        else -> null
    }

    fun percentError(text: String): String? {
        if (text.isBlank()) return "Percent is required"
        val n = text.trim().toIntOrNull() ?: return "Percent must be a whole number"
        return if (n !in 1..400) "Percent must be between 1 and 400" else null
    }
}

// ───────────────────────── target size ─────────────────────────

object TargetSize {
    const val MIN_QUALITY = 5
    const val MAX_QUALITY = 95

    /** [reached] is false when even the lowest quality is larger than the target. */
    data class Result(val quality: Int, val bytes: Long, val reached: Boolean, val attempts: Int)

    /**
     * Binary search for the highest quality whose encoded size is at most [targetBytes].
     * [sizeAt] encodes at a quality and returns the size; it is called at most 8 times.
     */
    inline fun search(targetBytes: Long, min: Int = MIN_QUALITY, max: Int = MAX_QUALITY, sizeAt: (Int) -> Long): Result {
        var attempts = 1
        val top = sizeAt(max)
        if (top <= targetBytes) return Result(max, top, true, attempts)
        var lo = min
        var hi = max - 1
        var best = -1
        var bestBytes = 0L
        var lowestBytes = -1L
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            val size = sizeAt(mid)
            attempts++
            if (mid == min) lowestBytes = size
            if (size <= targetBytes) { best = mid; bestBytes = size; lo = mid + 1 } else hi = mid - 1
        }
        if (best >= 0) return Result(best, bestBytes, true, attempts)
        if (lowestBytes < 0) { lowestBytes = sizeAt(min); attempts++ }
        return Result(min, lowestBytes, false, attempts)
    }

    fun targetKbError(text: String): String? {
        if (text.isBlank()) return "Target size is required"
        val n = text.trim().toIntOrNull() ?: return "Enter a whole number of KB"
        return if (n !in 5..50_000) "Target must be between 5 and 50000 KB" else null
    }
}

// ───────────────────────── crop ─────────────────────────

/** Crop rectangle as fractions (0..1) of the image's width and height. */
data class CropRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
}

/** [w]:[h] in pixels; FREE has no constraint. */
enum class CropRatio(val label: String, val w: Int, val h: Int) {
    FREE("Free", 0, 0), SQUARE("1:1", 1, 1), R4_3("4:3", 4, 3), R3_4("3:4", 3, 4),
    R16_9("16:9", 16, 9), R9_16("9:16", 9, 16), R3_2("3:2", 3, 2), R2_3("2:3", 2, 3),
}

object CropMath {
    const val MIN_SIZE = 0.05f

    /** Width / height of the rectangle in fraction space that gives the pixel ratio of [ratio]. */
    private fun fractionRatio(ratio: CropRatio, imgW: Int, imgH: Int): Float = (ratio.w.toFloat() / ratio.h) * (imgH.toFloat() / imgW)

    /** Largest centred rectangle of the given shape; FREE starts slightly inset so the handles are visible. */
    fun initial(imgW: Int, imgH: Int, ratio: CropRatio): CropRect {
        if (ratio == CropRatio.FREE || imgW <= 0 || imgH <= 0) return CropRect(0.05f, 0.05f, 0.95f, 0.95f)
        val r = fractionRatio(ratio, imgW, imgH)
        val w: Float
        val h: Float
        if (r >= 1f) { w = 1f; h = 1f / r } else { h = 1f; w = r }
        return CropRect((1 - w) / 2, (1 - h) / 2, (1 + w) / 2, (1 + h) / 2)
    }

    /** Moves the rectangle without changing its size, stopping at the image border. */
    fun move(rect: CropRect, dx: Float, dy: Float): CropRect {
        val nx = (rect.left + dx).coerceIn(0f, max(0f, 1f - rect.width))
        val ny = (rect.top + dy).coerceIn(0f, max(0f, 1f - rect.height))
        return CropRect(nx, ny, nx + rect.width, ny + rect.height)
    }

    /**
     * Drags corner [corner] (0 = top-left, 1 = top-right, 2 = bottom-right, 3 = bottom-left) by the given
     * fraction deltas. The opposite corner stays where it is. A fixed [ratio] is kept exactly.
     */
    fun dragCorner(rect: CropRect, corner: Int, dx: Float, dy: Float, imgW: Int, imgH: Int, ratio: CropRatio): CropRect {
        val rightSide = corner == 1 || corner == 2
        val bottomSide = corner == 2 || corner == 3
        val ax = if (rightSide) rect.left else rect.right
        val ay = if (bottomSide) rect.top else rect.bottom
        val tx = ((if (rightSide) rect.right else rect.left) + dx).coerceIn(0f, 1f)
        val ty = ((if (bottomSide) rect.bottom else rect.top) + dy).coerceIn(0f, 1f)
        val maxW = if (rightSide) 1f - ax else ax
        val maxH = if (bottomSide) 1f - ay else ay
        var w = (if (rightSide) tx - ax else ax - tx).coerceIn(min(MIN_SIZE, maxW), maxW)
        var h = (if (bottomSide) ty - ay else ay - ty).coerceIn(min(MIN_SIZE, maxH), maxH)
        if (ratio != CropRatio.FREE && imgW > 0 && imgH > 0) {
            val r = fractionRatio(ratio, imgW, imgH)
            h = w / r
            if (h > maxH) { h = maxH; w = h * r }
            if (w > maxW) { w = maxW; h = w / r }
        }
        val left = if (rightSide) ax else ax - w
        val top = if (bottomSide) ay else ay - h
        return CropRect(left, top, left + w, top + h)
    }

    /** Pixel rectangle (left, top, width, height), always inside the image and at least 1×1. */
    fun toPixels(rect: CropRect, imgW: Int, imgH: Int): IntArray {
        val l = (rect.left * imgW).roundToInt().coerceIn(0, max(0, imgW - 1))
        val t = (rect.top * imgH).roundToInt().coerceIn(0, max(0, imgH - 1))
        val r = (rect.right * imgW).roundToInt().coerceIn(l + 1, max(l + 1, imgW))
        val b = (rect.bottom * imgH).roundToInt().coerceIn(t + 1, max(t + 1, imgH))
        return intArrayOf(l, t, r - l, b - t)
    }
}

// ───────────────────────── adjustments ─────────────────────────

object Adjust {
    /**
     * 4×5 colour matrix (row-major, the layout of android.graphics.ColorMatrix) for brightness, contrast
     * and saturation, each from −100 to +100 with 0 meaning "unchanged".
     */
    fun matrix(brightness: Int, contrast: Int, saturation: Int): FloatArray {
        val c = 1f + contrast.coerceIn(-100, 100) / 100f
        val s = 1f + saturation.coerceIn(-100, 100) / 100f
        val offset = 127.5f * (1f - c) + brightness.coerceIn(-100, 100) * 1.275f
        val lr = 0.213f; val lg = 0.715f; val lb = 0.072f
        return floatArrayOf(
            c * (lr * (1 - s) + s), c * (lg * (1 - s)), c * (lb * (1 - s)), 0f, offset,
            c * (lr * (1 - s)), c * (lg * (1 - s) + s), c * (lb * (1 - s)), 0f, offset,
            c * (lr * (1 - s)), c * (lg * (1 - s)), c * (lb * (1 - s) + s), 0f, offset,
            0f, 0f, 0f, 1f, 0f,
        )
    }

    /** Applies [m] to one colour; used by tests and for exactness checks. */
    fun apply(m: FloatArray, r: Int, g: Int, b: Int): Triple<Int, Int, Int> {
        fun row(i: Int) = (m[i] * r + m[i + 1] * g + m[i + 2] * b + m[i + 4]).roundToInt().coerceIn(0, 255)
        return Triple(row(0), row(5), row(10))
    }

    fun isIdentity(brightness: Int, contrast: Int, saturation: Int) = brightness == 0 && contrast == 0 && saturation == 0
}

// ───────────────────────── watermark ─────────────────────────

enum class Anchor(val label: String, val h: Int, val v: Int) {
    TOP_LEFT("Top left", 0, 0), TOP_RIGHT("Top right", 2, 0), CENTER("Centre", 1, 1),
    BOTTOM_LEFT("Bottom left", 0, 2), BOTTOM_RIGHT("Bottom right", 2, 2),
}

object WatermarkLayout {
    const val MAX_TEXT = 60

    fun textError(text: String): String? = when {
        text.isBlank() -> "Text is required"
        text.trim().length > MAX_TEXT -> "Text must be at most $MAX_TEXT characters"
        else -> null
    }

    /** Text height in pixels: [percent] (2..20) of the image's shorter side, at least 8 px. */
    fun textSize(imgW: Int, imgH: Int, percent: Int): Float = max(8f, min(imgW, imgH) * percent.coerceIn(2, 20) / 100f)

    /** Top-left corner of a text box of [textW]×[textH] pixels, kept inside the image with a margin. */
    fun position(anchor: Anchor, imgW: Int, imgH: Int, textW: Float, textH: Float): Pair<Float, Float> {
        val margin = min(imgW, imgH) * 0.03f
        fun along(size: Int, text: Float, slot: Int) = when (slot) {
            0 -> margin
            1 -> (size - text) / 2f
            else -> size - margin - text
        }.coerceIn(0f, max(0f, size - text))
        return along(imgW, textW, anchor.h) to along(imgH, textH, anchor.v)
    }
}

// ───────────────────────── metadata ─────────────────────────

data class MetaLine(val label: String, val value: String, val sensitive: Boolean)
data class MetaReport(val hasLocation: Boolean, val lines: List<MetaLine>) {
    val isEmpty get() = lines.isEmpty()
}

object Metadata {
    /** EXIF tag name → what it means in plain words. GPS tags are listed first and flagged. */
    val TAGS: List<Pair<String, String>> = listOf(
        "GPSLatitude" to "Location: latitude", "GPSLongitude" to "Location: longitude", "GPSAltitude" to "Location: altitude",
        "GPSDateStamp" to "Location: date", "GPSTimeStamp" to "Location: time", "GPSProcessingMethod" to "Location: source",
        "GPSAreaInformation" to "Location: area name", "GPSImgDirection" to "Location: direction faced",
        "DateTimeOriginal" to "Taken on", "DateTime" to "Changed on", "DateTimeDigitized" to "Digitised on", "OffsetTimeOriginal" to "Time zone",
        "Make" to "Camera maker", "Model" to "Camera model", "LensMake" to "Lens maker", "LensModel" to "Lens model",
        "Software" to "Software", "Artist" to "Author", "Copyright" to "Copyright", "ImageDescription" to "Description",
        "UserComment" to "Comment", "ImageUniqueID" to "Image id", "BodySerialNumber" to "Camera serial number",
        "CameraOwnerName" to "Camera owner", "LensSerialNumber" to "Lens serial number",
        "FNumber" to "Aperture", "ExposureTime" to "Exposure time", "PhotographicSensitivity" to "ISO",
        "FocalLength" to "Focal length", "Flash" to "Flash", "Orientation" to "Orientation",
    )

    private val PERSONAL = setOf("Artist", "Copyright", "BodySerialNumber", "CameraOwnerName", "LensSerialNumber", "ImageUniqueID", "UserComment")

    /** Builds the list shown to the user from the tags found in a file (blank values are ignored). */
    fun report(found: Map<String, String?>): MetaReport {
        val lines = TAGS.mapNotNull { (tag, label) ->
            val value = found[tag]?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            MetaLine(label, value.take(120), sensitive = tag.startsWith("GPS") || tag in PERSONAL)
        }
        val hasLocation = !found["GPSLatitude"].isNullOrBlank() || !found["GPSLongitude"].isNullOrBlank()
        return MetaReport(hasLocation, lines)
    }

    fun summary(report: MetaReport): String = when {
        report.isEmpty -> "No metadata found in this image."
        report.hasLocation -> "This image contains the place where it was taken, plus ${report.lines.size} details in total."
        else -> "This image contains ${report.lines.size} details, but no location."
    }
}

// ───────────────────────── batch ─────────────────────────

enum class BatchResize(val label: String) { NONE("Keep size"), PERCENT("Percent"), MAX_SIDE("Longest side") }

data class BatchPlan(val resize: BatchResize, val value: String, val format: OutFormat?, val quality: Int) {
    val valueError: String?
        get() = when (resize) {
            BatchResize.NONE -> null
            BatchResize.PERCENT -> Dimensions.percentError(value)
            BatchResize.MAX_SIDE -> Dimensions.sideError(value, "Longest side")
        }

    fun targetSize(srcW: Int, srcH: Int): Pair<Int, Int> = when (resize) {
        BatchResize.NONE -> srcW to srcH
        BatchResize.PERCENT -> Dimensions.byPercent(srcW, srcH, value.trim().toIntOrNull() ?: 100)
        BatchResize.MAX_SIDE -> Dimensions.fitWithin(srcW, srcH, value.trim().toIntOrNull() ?: max(srcW, srcH))
    }
}

// ───────────────────────── names and sizes ─────────────────────────

object ImageNaming {
    const val MAX_TITLE = 80
    const val MAX_BATCH = 30

    fun baseName(fileName: String?): String {
        val raw = (fileName ?: "").substringAfterLast('/').substringAfterLast('\\').trim()
        val noExt = if (raw.contains('.') && raw.substringAfterLast('.').length in 1..5) raw.substringBeforeLast('.') else raw
        return noExt.replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), "_").trim('.', ' ').take(60).ifBlank { "Image" }
    }

    fun output(base: String, suffix: String): String {
        val s = " ($suffix)"
        return base.take(max(1, MAX_TITLE - s.length)).trimEnd() + s
    }

    fun exportName(title: String, extension: String): String =
        title.trim().replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), "_").trim('.', ' ').take(MAX_TITLE).ifBlank { "Image" } + "." + extension

    fun titleError(title: String): String? = when {
        title.isBlank() -> "Name is required"
        title.trim().length > MAX_TITLE -> "Name must be at most $MAX_TITLE characters"
        else -> null
    }

    fun formatSize(bytes: Long): String = when {
        bytes < 0 -> "0 B"
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.ROOT, "%.2f MB", bytes / (1024.0 * 1024))
    }

    fun change(before: Long, after: Long): String {
        if (before <= 0) return ""
        val pct = ((before - after) * 100.0 / before).roundToInt()
        return when {
            pct > 0 -> "$pct% smaller"
            pct < 0 -> "${-pct}% larger"
            else -> "same size"
        }
    }

    fun megapixels(w: Int, h: Int): String = String.format(Locale.ROOT, "%.1f MP", w.toLong() * h / 1_000_000.0)
}
