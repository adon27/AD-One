package com.adone.app.feature.scanner.domain

import kotlin.math.max
import kotlin.math.min

enum class ScanMode(val label: String, val hint: String) {
    DOCUMENT("Document", "Removes shadows, whitens paper, keeps colour"),
    BW("Black & white", "Pure black text on white, smallest files"),
    GRAYSCALE("Grayscale", "Shades of grey"),
    COLOUR("Colour", "Balances white and lifts contrast"),
    ORIGINAL("Original", "The photo as taken, only straightened"),
}

/** Enhancement filters. All work in place on opaque ARGB pixels (row-major). */
object Enhance {
    fun apply(px: IntArray, w: Int, h: Int, mode: ScanMode) {
        if (w <= 0 || h <= 0 || px.size < w * h) return
        when (mode) {
            ScanMode.ORIGINAL -> Unit
            ScanMode.GRAYSCALE -> grayscale(px, w, h)
            ScanMode.COLOUR -> colour(px, w, h)
            ScanMode.BW -> blackAndWhite(px, w, h)
            ScanMode.DOCUMENT -> document(px, w, h)
        }
    }

    private fun lum(p: Int) = ((p shr 16 and 255) * 77 + (p shr 8 and 255) * 150 + (p and 255) * 29) shr 8
    private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    /** Value below which [fraction] of the histogram's samples lie. */
    fun percentile(hist: IntArray, fraction: Double): Int {
        val total = hist.sumOf { it.toLong() }
        if (total == 0L) return 0
        val target = (total * fraction).toLong()
        var acc = 0L
        for (i in hist.indices) {
            acc += hist[i]
            if (acc > target) return i
        }
        return hist.size - 1
    }

    private fun levelsLut(lo: Int, hi: Int): IntArray {
        val range = max(1, hi - lo)
        return IntArray(256) { v -> ((v - lo) * 255 / range).coerceIn(0, 255) }
    }

    fun grayscale(px: IntArray, w: Int, h: Int) {
        val n = w * h
        val hist = IntArray(256)
        for (i in 0 until n) hist[lum(px[i])]++
        // Gentle stretch only: never clip more than the darkest / brightest 1 %.
        val lut = levelsLut(min(percentile(hist, 0.01), 60), max(percentile(hist, 0.99), 180))
        for (i in 0 until n) { val v = lut[lum(px[i])]; px[i] = rgb(v, v, v) }
    }

    /** White balance (the brightest tones of each channel become white) plus a contrast stretch. */
    fun colour(px: IntArray, w: Int, h: Int) {
        val n = w * h
        val hr = IntArray(256); val hg = IntArray(256); val hb = IntArray(256)
        for (i in 0 until n) { val p = px[i]; hr[p shr 16 and 255]++; hg[p shr 8 and 255]++; hb[p and 255]++ }
        val wr = max(percentile(hr, 0.97), 64); val wg = max(percentile(hg, 0.97), 64); val wb = max(percentile(hb, 0.97), 64)
        val lo = min(
            min(percentile(hr, 0.01) * 255 / wr, percentile(hg, 0.01) * 255 / wg),
            min(percentile(hb, 0.01) * 255 / wb, 80),
        )
        fun lut(white: Int) = IntArray(256) { v -> ((v * 255 / white - lo) * 255 / max(1, 255 - lo)).coerceIn(0, 255) }
        val lr = lut(wr); val lg = lut(wg); val lb = lut(wb)
        for (i in 0 until n) { val p = px[i]; px[i] = rgb(lr[p shr 16 and 255], lg[p shr 8 and 255], lb[p and 255]) }
    }

    /**
     * Bradley–Roth adaptive threshold: a pixel is black when it is clearly darker than the mean of its
     * neighbourhood (computed with an integral image), so uneven lighting does not turn half the page black.
     */
    fun blackAndWhite(px: IntArray, w: Int, h: Int, sensitivity: Double = 0.15) {
        val n = w * h
        val gray = IntArray(n) { lum(px[it]) }
        // Sums fit an Int: 255 × 2000 × 1500 < 2^31.
        val integral = IntArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var rowSum = 0
            for (x in 0 until w) {
                rowSum += gray[y * w + x]
                integral[(y + 1) * (w + 1) + x + 1] = integral[y * (w + 1) + x + 1] + rowSum
            }
        }
        val half = max(4, max(w, h) / 16)
        val keep = ((1.0 - sensitivity) * 1024).toLong()
        for (y in 0 until h) {
            val y0 = max(0, y - half); val y1 = min(h, y + half + 1)
            for (x in 0 until w) {
                val x0 = max(0, x - half); val x1 = min(w, x + half + 1)
                val sum = integral[y1 * (w + 1) + x1] - integral[y0 * (w + 1) + x1] - integral[y1 * (w + 1) + x0] + integral[y0 * (w + 1) + x0]
                val count = (x1 - x0) * (y1 - y0)
                val black = gray[y * w + x].toLong() * count * 1024 < sum.toLong() * keep
                px[y * w + x] = if (black) rgb(0, 0, 0) else rgb(255, 255, 255)
            }
        }
    }

    /**
     * Document mode: estimates the paper brightness around every pixel (the brightest value of each coarse
     * cell, smoothed), divides it out so shadows and uneven light disappear, stretches contrast so paper is
     * white and ink dark, then sharpens mildly. Colour is kept (stamps and signatures stay coloured).
     */
    fun document(px: IntArray, w: Int, h: Int) {
        val n = w * h
        val cell = max(4, max(w, h) / 40)
        val gw = (w + cell - 1) / cell
        val gh = (h + cell - 1) / cell
        var bg = IntArray(gw * gh)
        for (y in 0 until h) {
            val gy = y / cell
            for (x in 0 until w) {
                val v = lum(px[y * w + x])
                val gi = gy * gw + x / cell
                if (v > bg[gi]) bg[gi] = v
            }
        }
        // A cell fully covered by ink has no paper in it: borrow from brighter neighbours, then smooth.
        bg = gridFilter(bg, gw, gh, takeMax = true)
        bg = gridFilter(bg, gw, gh, takeMax = false)

        val hist = IntArray(256)
        for (y in 0 until h) {
            val fy = ((y + 0.5) / cell - 0.5).coerceIn(0.0, gh - 1.0)
            val y0 = fy.toInt(); val y1 = min(gh - 1, y0 + 1); val ay = fy - y0
            for (x in 0 until w) {
                val fx = ((x + 0.5) / cell - 0.5).coerceIn(0.0, gw - 1.0)
                val x0 = fx.toInt(); val x1 = min(gw - 1, x0 + 1); val ax = fx - x0
                val top = bg[y0 * gw + x0] * (1 - ax) + bg[y0 * gw + x1] * ax
                val bottom = bg[y1 * gw + x0] * (1 - ax) + bg[y1 * gw + x1] * ax
                val paper = max(32.0, top * (1 - ay) + bottom * ay)
                val gain = (255.0 / paper * 256).toInt()
                val p = px[y * w + x]
                val r = min(255, ((p shr 16 and 255) * gain) shr 8)
                val g = min(255, ((p shr 8 and 255) * gain) shr 8)
                val b = min(255, ((p and 255) * gain) shr 8)
                val out = rgb(r, g, b)
                px[y * w + x] = out
                hist[lum(out)]++
            }
        }
        val lut = levelsLut(min(percentile(hist, 0.01), 110), 225)
        for (i in 0 until n) { val p = px[i]; px[i] = rgb(lut[p shr 16 and 255], lut[p shr 8 and 255], lut[p and 255]) }
        sharpen(px, w, h, 64)
    }

    /** 3×3 maximum (dilation) or mean over a coarse grid, edges clamped. */
    private fun gridFilter(src: IntArray, gw: Int, gh: Int, takeMax: Boolean): IntArray {
        val out = IntArray(src.size)
        for (y in 0 until gh) for (x in 0 until gw) {
            var acc = 0
            var count = 0
            for (dy in -1..1) for (dx in -1..1) {
                val yy = y + dy; val xx = x + dx
                if (yy < 0 || yy >= gh || xx < 0 || xx >= gw) continue
                val v = src[yy * gw + xx]
                if (takeMax) acc = max(acc, v) else acc += v
                count++
            }
            out[y * gw + x] = if (takeMax) acc else acc / count
        }
        return out
    }

    /** Sharpens with the kernel [0 −a 0; −a 1+4a −a; 0 −a 0], a = [amount256] / 256. Border pixels are kept. */
    fun sharpen(px: IntArray, w: Int, h: Int, amount256: Int) {
        if (w < 3 || h < 3 || amount256 <= 0) return
        var prev = px.copyOfRange(0, w)
        var cur = IntArray(w)
        for (y in 1 until h - 1) {
            System.arraycopy(px, y * w, cur, 0, w)
            val nextRow = (y + 1) * w
            for (x in 1 until w - 1) {
                val c = cur[x]; val u = prev[x]; val d = px[nextRow + x]; val l = cur[x - 1]; val r = cur[x + 1]
                var out = 0xFF shl 24
                var shift = 16
                while (shift >= 0) {
                    val cv = c shr shift and 255
                    val lap = 4 * cv - (u shr shift and 255) - (d shr shift and 255) - (l shr shift and 255) - (r shr shift and 255)
                    out = out or ((cv + ((lap * amount256) shr 8)).coerceIn(0, 255) shl shift)
                    shift -= 8
                }
                px[y * w + x] = out
            }
            val t = prev; prev = cur; cur = t
        }
    }
}
