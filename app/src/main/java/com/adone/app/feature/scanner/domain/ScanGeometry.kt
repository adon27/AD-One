package com.adone.app.feature.scanner.domain

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

data class Pt(val x: Double, val y: Double)

/** Four corners in the order top-left, top-right, bottom-right, bottom-left. */
data class Quad(val tl: Pt, val tr: Pt, val br: Pt, val bl: Pt) {
    val points: List<Pt> get() = listOf(tl, tr, br, bl)

    fun scaled(sx: Double, sy: Double) = Quad(
        Pt(tl.x * sx, tl.y * sy), Pt(tr.x * sx, tr.y * sy), Pt(br.x * sx, br.y * sy), Pt(bl.x * sx, bl.y * sy),
    )

    /** Shoelace area (always positive). */
    fun area(): Double {
        val p = points
        var s = 0.0
        for (i in 0 until 4) {
            val a = p[i]
            val b = p[(i + 1) % 4]
            s += a.x * b.y - b.x * a.y
        }
        return abs(s) / 2.0
    }

    /** True when the corners form a convex, non-degenerate quadrilateral. */
    fun isConvex(): Boolean {
        val p = points
        var sign = 0
        for (i in 0 until 4) {
            val a = p[i]
            val b = p[(i + 1) % 4]
            val c = p[(i + 2) % 4]
            val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
            if (abs(cross) < 1e-9) return false
            val s = if (cross > 0) 1 else -1
            if (sign == 0) sign = s else if (s != sign) return false
        }
        return true
    }

    /** Replaces corner [index] (0 = TL, 1 = TR, 2 = BR, 3 = BL). */
    fun withCorner(index: Int, p: Pt): Quad = when (index) {
        0 -> copy(tl = p)
        1 -> copy(tr = p)
        2 -> copy(br = p)
        else -> copy(bl = p)
    }

    fun clamped(maxX: Double, maxY: Double): Quad {
        fun c(p: Pt) = Pt(p.x.coerceIn(0.0, maxX), p.y.coerceIn(0.0, maxY))
        return Quad(c(tl), c(tr), c(br), c(bl))
    }

    companion object {
        fun rect(left: Double, top: Double, right: Double, bottom: Double) =
            Quad(Pt(left, top), Pt(right, top), Pt(right, bottom), Pt(left, bottom))

        /** Rectangle inset by [fraction] of each side; the starting guess when detection fails. */
        fun inset(width: Double, height: Double, fraction: Double = 0.08) =
            rect(width * fraction, height * fraction, width * (1 - fraction), height * (1 - fraction))
    }
}

/** Projective mapping between two quadrilaterals. A homography is 9 numbers, row-major, with h[8] = 1. */
object Homography {
    /** Solves a·x = b by Gaussian elimination with partial pivoting. Returns null for a singular system. */
    fun solve(a: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
        val n = b.size
        val m = Array(n) { i -> DoubleArray(n + 1).also { row -> a[i].copyInto(row, 0, 0, n); row[n] = b[i] } }
        for (col in 0 until n) {
            var pivot = col
            for (r in col + 1 until n) if (abs(m[r][col]) > abs(m[pivot][col])) pivot = r
            if (abs(m[pivot][col]) < 1e-10) return null
            if (pivot != col) { val t = m[pivot]; m[pivot] = m[col]; m[col] = t }
            for (r in col + 1 until n) {
                val f = m[r][col] / m[col][col]
                if (f == 0.0) continue
                for (c in col..n) m[r][c] -= f * m[col][c]
            }
        }
        val x = DoubleArray(n)
        for (i in n - 1 downTo 0) {
            var s = m[i][n]
            for (c in i + 1 until n) s -= m[i][c] * x[c]
            x[i] = s / m[i][i]
        }
        return x
    }

    /** Homography that maps the corners of [src] onto the corners of [dst], or null when degenerate. */
    fun between(src: Quad, dst: Quad): DoubleArray? {
        val a = Array(8) { DoubleArray(8) }
        val b = DoubleArray(8)
        val s = src.points
        val d = dst.points
        for (i in 0 until 4) {
            val x = s[i].x; val y = s[i].y; val u = d[i].x; val v = d[i].y
            a[2 * i] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -x * u, -y * u)
            b[2 * i] = u
            a[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -x * v, -y * v)
            b[2 * i + 1] = v
        }
        val h = solve(a, b) ?: return null
        return DoubleArray(9).also { h.copyInto(it); it[8] = 1.0 }
    }

    fun map(h: DoubleArray, x: Double, y: Double): Pt {
        val w = h[6] * x + h[7] * y + h[8]
        return Pt((h[0] * x + h[1] * y + h[2]) / w, (h[3] * x + h[4] * y + h[5]) / w)
    }
}

/** Perspective correction on ARGB pixel arrays (row-major, as returned by Bitmap.getPixels). */
object Warp {
    /**
     * Size of the upright output for a page whose corners are [quad] (source pixels): the longer of each pair
     * of opposite edges, scaled down so the long side is at most [maxLongSide]. Never smaller than 8 px.
     */
    fun outputSize(quad: Quad, maxLongSide: Int): Pair<Int, Int> {
        fun d(a: Pt, b: Pt) = hypot(a.x - b.x, a.y - b.y)
        val w = max(d(quad.tl, quad.tr), d(quad.bl, quad.br))
        val h = max(d(quad.tl, quad.bl), d(quad.tr, quad.br))
        val long = max(w, h)
        val scale = if (long > maxLongSide) maxLongSide / long else 1.0
        return max(8, (w * scale).roundToInt()) to max(8, (h * scale).roundToInt())
    }

    /**
     * Maps the area inside [quad] of the source image onto an upright [dw]×[dh] image with bilinear sampling.
     * Returns null when the corners are degenerate or [cancelled] became true.
     */
    fun warp(src: IntArray, sw: Int, sh: Int, quad: Quad, dw: Int, dh: Int, cancelled: () -> Boolean = { false }): IntArray? {
        require(src.size >= sw * sh && sw > 0 && sh > 0 && dw > 0 && dh > 0)
        val h = Homography.between(Quad.rect(0.0, 0.0, dw.toDouble(), dh.toDouble()), quad) ?: return null
        val out = IntArray(dw * dh)
        val maxX = (sw - 1).toDouble()
        val maxY = (sh - 1).toDouble()
        for (y in 0 until dh) {
            if (y and 63 == 0 && cancelled()) return null
            val py = y + 0.5
            var nx = h[0] * 0.5 + h[1] * py + h[2]
            var ny = h[3] * 0.5 + h[4] * py + h[5]
            var nw = h[6] * 0.5 + h[7] * py + h[8]
            val row = y * dw
            for (x in 0 until dw) {
                // Pixel centres sit at +0.5, so shift back by half a pixel for sampling.
                val fx = (nx / nw - 0.5).coerceIn(0.0, maxX)
                val fy = (ny / nw - 0.5).coerceIn(0.0, maxY)
                val x0 = fx.toInt()
                val y0 = fy.toInt()
                val x1 = if (x0 < sw - 1) x0 + 1 else x0
                val y1 = if (y0 < sh - 1) y0 + 1 else y0
                val ax = ((fx - x0) * 256).toInt()
                val ay = ((fy - y0) * 256).toInt()
                val p00 = src[y0 * sw + x0]; val p10 = src[y0 * sw + x1]
                val p01 = src[y1 * sw + x0]; val p11 = src[y1 * sw + x1]
                val w00 = (256 - ax) * (256 - ay); val w10 = ax * (256 - ay)
                val w01 = (256 - ax) * ay; val w11 = ax * ay
                val r = ((p00 shr 16 and 255) * w00 + (p10 shr 16 and 255) * w10 + (p01 shr 16 and 255) * w01 + (p11 shr 16 and 255) * w11 + 32768) shr 16
                val g = ((p00 shr 8 and 255) * w00 + (p10 shr 8 and 255) * w10 + (p01 shr 8 and 255) * w01 + (p11 shr 8 and 255) * w11 + 32768) shr 16
                val b = ((p00 and 255) * w00 + (p10 and 255) * w10 + (p01 and 255) * w01 + (p11 and 255) * w11 + 32768) shr 16
                out[row + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                nx += h[0]; ny += h[3]; nw += h[6]
            }
        }
        return out
    }
}

/** Whole-image pixel operations. */
object Pixels {
    /** Rotates 90° clockwise; the result is [h] wide and [w] tall. */
    fun rotate90(src: IntArray, w: Int, h: Int): IntArray {
        val out = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) out[x * h + (h - 1 - y)] = src[y * w + x]
        return out
    }

    /** Rotates by [quarterTurns] × 90° clockwise. Returns pixels, width, height. */
    fun rotate(src: IntArray, w: Int, h: Int, quarterTurns: Int): Triple<IntArray, Int, Int> {
        var px = src; var cw = w; var ch = h
        repeat(((quarterTurns % 4) + 4) % 4) {
            px = rotate90(px, cw, ch)
            val t = cw; cw = ch; ch = t
        }
        return Triple(px, cw, ch)
    }
}
