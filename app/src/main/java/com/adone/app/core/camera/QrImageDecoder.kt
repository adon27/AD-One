package com.adone.app.core.camera

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer

/**
 * Finds a QR code (or other barcode) in a still picture: a screenshot, a saved "my QR" image, a photo of a
 * sticker. Unlike a live camera feed there is only one frame, so this tries hard:
 *
 *  - transparent backgrounds are flattened onto white (a transparent PNG otherwise reads as solid black);
 *  - several grey conversions, because many payment QRs are coloured (purple, blue, multi-colour) or drawn
 *    light-on-dark, where plain brightness loses the contrast;
 *  - several sizes, because averaging down turns rounded / dotted "designer" modules back into solid squares,
 *    and tiny codes need enlarging;
 *  - the whole picture first, then overlapping tiles, because the code is often a small part of a screenshot;
 *  - two thresholding methods, each also inverted.
 *
 * Pure JVM (no Android classes), unit tested with generated codes.
 */
object QrImageDecoder {
    private val QR_ONLY = listOf(BarcodeFormat.QR_CODE)
    private val ALL = listOf(
        BarcodeFormat.QR_CODE, BarcodeFormat.AZTEC, BarcodeFormat.DATA_MATRIX, BarcodeFormat.PDF_417,
        BarcodeFormat.EAN_13, BarcodeFormat.EAN_8, BarcodeFormat.CODE_128, BarcodeFormat.CODE_39, BarcodeFormat.UPC_A,
    )

    /** Upper bound on decode attempts so a picture without any code still answers in reasonable time. */
    private const val MAX_ATTEMPTS = 260

    /** A grey image: one byte per pixel, 0 = black … 255 = white. */
    class Grey(val data: ByteArray, val width: Int, val height: Int)

    /** @param argb pixels in Android ARGB_8888 order, row by row. Returns the decoded text, or null when no code is found. */
    fun decode(argb: IntArray, width: Int, height: Int, qrOnly: Boolean = true): String? {
        if (width <= 0 || height <= 0 || argb.size < width * height) return null
        val reader = MultiFormatReader().apply {
            setHints(
                mapOf(
                    DecodeHintType.POSSIBLE_FORMATS to (if (qrOnly) QR_ONLY else ALL),
                    DecodeHintType.TRY_HARDER to true,
                    DecodeHintType.CHARACTER_SET to "UTF-8",
                )
            )
        }
        var attempts = 0
        fun attempt(g: Grey, left: Int = 0, top: Int = 0, w: Int = g.width, h: Int = g.height): String? {
            if (w < 21 || h < 21) return null
            val source: LuminanceSource = PlanarYUVLuminanceSource(g.data, g.width, g.height, left, top, w, h, false)
            for (inverted in booleanArrayOf(false, true)) {
                val s = if (inverted) source.invert() else source
                for (hybrid in booleanArrayOf(true, false)) {
                    if (attempts++ >= MAX_ATTEMPTS) return null
                    try {
                        return reader.decodeWithState(BinaryBitmap(if (hybrid) HybridBinarizer(s) else GlobalHistogramBinarizer(s))).text
                    } catch (e: Exception) {
                        // NotFound / Checksum / Format: try the next variant.
                    } finally {
                        reader.reset()
                    }
                }
            }
            return null
        }

        // Most likely first: ordinary brightness, then the conversions that rescue coloured and dark-mode codes.
        val variants = listOf(::luma, ::darkestChannel, ::brightestChannel).map { convert -> lazy { greyOf(argb, width, height, convert) } }
        val longSide = maxOf(width, height)
        val sizes = listOf(1200, 800, 500, 320).filter { it < longSide }.ifEmpty { emptyList() }

        // Pass 1: the whole picture, at its own size and averaged down.
        for (v in variants) {
            val base = v.value
            attempt(if (longSide > 1600) scaleTo(base, 1600) else base)?.let { return it }
            for (s in sizes) attempt(scaleTo(base, s))?.let { return it }
            // Very small pictures: enlarge so each module covers enough pixels.
            if (longSide < 400) attempt(enlarge(base, if (longSide < 200) 4 else 2))?.let { return it }
        }

        // Pass 2: the code is a small part of the picture. Look at overlapping tiles, each also averaged down.
        for (v in variants.take(2)) {
            val base = v.value.let { if (longSide > 2400) scaleTo(it, 2400) else it }
            for (grid in intArrayOf(2, 3)) {
                val tw = base.width * 2 / (grid + 1)
                val th = base.height * 2 / (grid + 1)
                for (gy in 0 until grid) for (gx in 0 until grid) {
                    val left = (base.width - tw) * gx / (grid - 1).coerceAtLeast(1)
                    val top = (base.height - th) * gy / (grid - 1).coerceAtLeast(1)
                    attempt(base, left, top, tw, th)?.let { return it }
                    val tile = crop(base, left, top, tw, th)
                    val tileLong = maxOf(tw, th)
                    for (s in listOf(600, 320)) if (s < tileLong) attempt(scaleTo(tile, s))?.let { return it }
                    if (attempts >= MAX_ATTEMPTS) return null
                }
            }
        }
        return null
    }

    // ───────── grey conversions (alpha is flattened onto white first) ─────────

    private fun luma(r: Int, g: Int, b: Int): Int = (r * 77 + g * 150 + b * 29) shr 8
    /** Coloured modules on a light background: any saturated colour has at least one dark channel. */
    private fun darkestChannel(r: Int, g: Int, b: Int): Int = minOf(r, g, b)
    /** Light modules on a coloured or dark background. */
    private fun brightestChannel(r: Int, g: Int, b: Int): Int = maxOf(r, g, b)

    internal fun greyOf(argb: IntArray, width: Int, height: Int, convert: (Int, Int, Int) -> Int): Grey {
        val out = ByteArray(width * height)
        for (i in out.indices) {
            val p = argb[i]
            val a = p ushr 24
            var r = (p shr 16) and 0xFF; var g = (p shr 8) and 0xFF; var b = p and 0xFF
            if (a < 255) { // composite onto white
                r = (r * a + 255 * (255 - a)) / 255; g = (g * a + 255 * (255 - a)) / 255; b = (b * a + 255 * (255 - a)) / 255
            }
            out[i] = convert(r, g, b).toByte()
        }
        return Grey(out, width, height)
    }

    // ───────── resampling ─────────

    /** Area-average downscale so the long side becomes [longSide] (never enlarges). Averaging also smooths dotted modules. */
    internal fun scaleTo(src: Grey, longSide: Int): Grey {
        val srcLong = maxOf(src.width, src.height)
        if (longSide >= srcLong) return src
        val w = (src.width.toLong() * longSide / srcLong).toInt().coerceAtLeast(1)
        val h = (src.height.toLong() * longSide / srcLong).toInt().coerceAtLeast(1)
        val out = ByteArray(w * h)
        for (y in 0 until h) {
            val y0 = (y.toLong() * src.height / h).toInt()
            val y1 = (((y + 1).toLong() * src.height / h).toInt()).coerceAtLeast(y0 + 1).coerceAtMost(src.height)
            for (x in 0 until w) {
                val x0 = (x.toLong() * src.width / w).toInt()
                val x1 = (((x + 1).toLong() * src.width / w).toInt()).coerceAtLeast(x0 + 1).coerceAtMost(src.width)
                var sum = 0; var n = 0
                var yy = y0
                while (yy < y1) {
                    var xx = x0; val row = yy * src.width
                    while (xx < x1) { sum += src.data[row + xx].toInt() and 0xFF; n++; xx++ }
                    yy++
                }
                out[y * w + x] = (sum / n).toByte()
            }
        }
        return Grey(out, w, h)
    }

    internal fun enlarge(src: Grey, factor: Int): Grey {
        val w = src.width * factor; val h = src.height * factor
        val out = ByteArray(w * h)
        for (y in 0 until h) { val sy = y / factor; for (x in 0 until w) out[y * w + x] = src.data[sy * src.width + x / factor] }
        return Grey(out, w, h)
    }

    internal fun crop(src: Grey, left: Int, top: Int, w: Int, h: Int): Grey {
        val out = ByteArray(w * h)
        for (y in 0 until h) System.arraycopy(src.data, (top + y) * src.width + left, out, y * w, w)
        return Grey(out, w, h)
    }
}
