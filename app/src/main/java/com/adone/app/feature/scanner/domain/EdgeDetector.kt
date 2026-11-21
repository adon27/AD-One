package com.adone.app.feature.scanner.domain

/**
 * Finds the page in a photo. Works on a small grayscale image (values 0..255, about 200 px on the long side).
 *
 * Strategy: blur, split bright from dark with Otsu's threshold, take the largest connected region, and use its
 * four extreme points as corners. Both polarities are tried (light page on a dark table and the reverse).
 * When neither gives a plausible page, brightness profiles along rows and columns give an upright rectangle.
 * The result only pre-positions the handles: the user always confirms or adjusts the corners.
 */
object EdgeDetector {
    private const val MIN_AREA = 0.10
    private const val MAX_AREA = 0.97
    private const val MIN_FILL = 0.80

    fun toGray(argb: IntArray): IntArray = IntArray(argb.size) { i ->
        val p = argb[i]
        ((p shr 16 and 255) * 77 + (p shr 8 and 255) * 150 + (p and 255) * 29) shr 8
    }

    /** Separable box blur with edge clamping. */
    fun boxBlur(gray: IntArray, w: Int, h: Int, radius: Int): IntArray {
        if (radius <= 0) return gray.copyOf()
        val tmp = IntArray(w * h)
        val out = IntArray(w * h)
        val n = 2 * radius + 1
        for (y in 0 until h) {
            var sum = 0
            for (k in -radius..radius) sum += gray[y * w + k.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                tmp[y * w + x] = sum / n
                sum += gray[y * w + (x + radius + 1).coerceIn(0, w - 1)] - gray[y * w + (x - radius).coerceIn(0, w - 1)]
            }
        }
        for (x in 0 until w) {
            var sum = 0
            for (k in -radius..radius) sum += tmp[k.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) {
                out[y * w + x] = sum / n
                sum += tmp[(y + radius + 1).coerceIn(0, h - 1) * w + x] - tmp[(y - radius).coerceIn(0, h - 1) * w + x]
            }
        }
        return out
    }

    /** Otsu's threshold: pixels above the result are "bright". Null when the image has (almost) one tone. */
    fun otsu(gray: IntArray): Int? {
        if (gray.isEmpty()) return null
        val hist = IntArray(256)
        for (v in gray) hist[v.coerceIn(0, 255)]++
        val lo = hist.indexOfFirst { it > 0 }
        val hi = hist.indexOfLast { it > 0 }
        if (hi - lo < 16) return null
        val total = gray.size.toDouble()
        var sumAll = 0.0
        for (i in 0..255) sumAll += i * hist[i].toDouble()
        var sumB = 0.0
        var wB = 0.0
        var best = -1.0
        var threshold = lo
        for (t in 0..255) {
            wB += hist[t]
            if (wB == 0.0) continue
            val wF = total - wB
            if (wF == 0.0) break
            sumB += t * hist[t].toDouble()
            val mB = sumB / wB
            val mF = (sumAll - sumB) / wF
            val between = wB * wF * (mB - mF) * (mB - mF)
            if (between > best) { best = between; threshold = t }
        }
        return threshold
    }

    fun detect(gray: IntArray, w: Int, h: Int): Quad? {
        if (w < 8 || h < 8 || gray.size < w * h) return null
        val blurred = boxBlur(gray, w, h, 1)
        val t = otsu(blurred) ?: return null
        return componentQuad(blurred, w, h, t, bright = true)
            ?: componentQuad(blurred, w, h, t, bright = false)
            ?: profileRect(blurred, w, h)
    }

    /** Largest 4-connected region of the chosen polarity, reduced to its four extreme points. */
    private fun componentQuad(gray: IntArray, w: Int, h: Int, threshold: Int, bright: Boolean): Quad? {
        val n = w * h
        val label = IntArray(n) // 0 = unvisited, -1 = other polarity, >0 = component id
        for (i in 0 until n) if ((gray[i] > threshold) != bright) label[i] = -1
        val queue = IntArray(n)
        var bestId = 0
        var bestSize = 0
        var next = 1
        for (start in 0 until n) {
            if (label[start] != 0) continue
            val id = next++
            var head = 0
            var tail = 0
            queue[tail++] = start
            label[start] = id
            while (head < tail) {
                val p = queue[head++]
                val x = p % w
                if (x > 0 && label[p - 1] == 0) { label[p - 1] = id; queue[tail++] = p - 1 }
                if (x < w - 1 && label[p + 1] == 0) { label[p + 1] = id; queue[tail++] = p + 1 }
                if (p >= w && label[p - w] == 0) { label[p - w] = id; queue[tail++] = p - w }
                if (p < n - w && label[p + w] == 0) { label[p + w] = id; queue[tail++] = p + w }
            }
            if (tail > bestSize) { bestSize = tail; bestId = id }
        }
        if (bestSize < n * MIN_AREA) return null

        var tl = Pt(0.0, 0.0); var tr = tl; var br = tl; var bl = tl
        var minSum = Int.MAX_VALUE; var maxSum = Int.MIN_VALUE; var minDiff = Int.MAX_VALUE; var maxDiff = Int.MIN_VALUE
        var spanArea = 0L
        for (y in 0 until h) {
            var first = -1
            var last = -1
            for (x in 0 until w) {
                if (label[y * w + x] != bestId) continue
                if (first < 0) first = x
                last = x
                val s = x + y
                val d = x - y
                if (s < minSum) { minSum = s; tl = Pt(x.toDouble(), y.toDouble()) }
                if (s > maxSum) { maxSum = s; br = Pt(x + 1.0, y + 1.0) }
                if (d > maxDiff) { maxDiff = d; tr = Pt(x + 1.0, y.toDouble()) }
                if (d < minDiff) { minDiff = d; bl = Pt(x.toDouble(), y + 1.0) }
            }
            // Row spans count printed text (holes in the region) as part of the page.
            if (first >= 0) spanArea += last - first + 1
        }
        val quad = Quad(tl, tr, br, bl)
        val area = quad.area()
        if (!quad.isConvex() || area < n * MIN_AREA || area > n * MAX_AREA) return null
        // The region must fill its quadrilateral: rejects L-shapes, blobs and regions that wrap around the page.
        if (spanArea < area * MIN_FILL || spanArea > area * 1.2) return null
        return quad
    }

    /** Upright rectangle from the row / column brightness profiles (bright page on a darker surround). */
    private fun profileRect(gray: IntArray, w: Int, h: Int): Quad? {
        val cols = IntArray(w)
        val rows = IntArray(h)
        for (y in 0 until h) for (x in 0 until w) { val v = gray[y * w + x]; cols[x] += v; rows[y] += v }
        for (x in 0 until w) cols[x] /= h
        for (y in 0 until h) rows[y] /= w
        val xs = span(cols) ?: return null
        val ys = span(rows) ?: return null
        val quad = Quad.rect(xs.first.toDouble(), ys.first.toDouble(), xs.second + 1.0, ys.second + 1.0)
        val frac = quad.area() / (w * h)
        return if (frac in MIN_AREA..MAX_AREA) quad else null
    }

    /** First and last index whose value lies above the midpoint of the profile, when the contrast is clear. */
    private fun span(profile: IntArray): Pair<Int, Int>? {
        val lo = profile.min()
        val hi = profile.max()
        if (hi - lo < 24) return null
        val mid = (lo + hi) / 2
        val first = profile.indexOfFirst { it > mid }
        val last = profile.indexOfLast { it > mid }
        return if (first < 0 || last <= first) null else first to last
    }
}
