package com.adone.app.feature.webadmin.domain

import java.security.MessageDigest

/** One line of a diff: '+' added, '-' removed, ' ' unchanged context. */
data class DiffLine(val op: Char, val text: String)

class DiffResult(val lines: List<DiffLine>, val added: Int, val removed: Int, val approximate: Boolean)

object ChangeDetect {
    const val VERSIONS_KEPT = 5
    /** Above this many differing lines on either side an exact comparison costs too much memory on a phone. */
    private const val EXACT_LIMIT = 1200
    private const val MAX_OUTPUT = 400

    fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { String.format("%02x", it.toInt() and 0xff) }

    /**
     * The part of [text] between the markers: after the first [startAfter] and before the next [stopBefore].
     * A marker that is blank or not found is ignored (the text is then not cut on that side), so a redesign
     * that removes the marker shows up as a change rather than as an empty page.
     */
    fun slice(text: String, startAfter: String, stopBefore: String): String {
        var from = 0
        val a = startAfter.trim()
        if (a.isNotEmpty()) {
            val at = text.indexOf(a, ignoreCase = true)
            if (at >= 0) from = at + a.length
        }
        var to = text.length
        val b = stopBefore.trim()
        if (b.isNotEmpty()) {
            val at = text.indexOf(b, from, ignoreCase = true)
            if (at >= 0) to = at
        }
        return text.substring(from, to).trim()
    }

    /** Text of a page as compared and stored: visible text only, cut to the markers. */
    fun snapshot(html: String, startAfter: String, stopBefore: String): String = slice(Html.visibleText(html), startAfter, stopBefore)

    /** Keeps the newest [VERSIONS_KEPT] versions, newest last. A version equal to the latest is not added. */
    fun addVersion(versions: List<PageVersion>, v: PageVersion): List<PageVersion> =
        if (versions.lastOrNull()?.hash == v.hash) versions else (versions + v).takeLast(VERSIONS_KEPT)

    /**
     * Line diff. Common lines at the start and end are set aside first; the middle is compared exactly
     * (longest common subsequence) when it is small enough, otherwise by which lines exist on each side
     * ([DiffResult.approximate]). Output is capped, with up to [context] unchanged lines around changes.
     */
    fun diff(old: String, new: String, context: Int = 1): DiffResult {
        val a = if (old.isEmpty()) emptyList() else old.split('\n')
        val b = if (new.isEmpty()) emptyList() else new.split('\n')
        var start = 0
        while (start < a.size && start < b.size && a[start] == b[start]) start++
        var endA = a.size; var endB = b.size
        while (endA > start && endB > start && a[endA - 1] == b[endB - 1]) { endA--; endB-- }
        val ma = a.subList(start, endA); val mb = b.subList(start, endB)

        val ops = ArrayList<DiffLine>()
        var approximate = false
        if (ma.size <= EXACT_LIMIT && mb.size <= EXACT_LIMIT) {
            val n = ma.size; val m = mb.size
            val w = m + 1
            val lcs = IntArray((n + 1) * w)
            for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) {
                lcs[i * w + j] = if (ma[i] == mb[j]) lcs[(i + 1) * w + j + 1] + 1 else maxOf(lcs[(i + 1) * w + j], lcs[i * w + j + 1])
            }
            var i = 0; var j = 0
            while (i < n && j < m) {
                when {
                    ma[i] == mb[j] -> { ops.add(DiffLine(' ', ma[i])); i++; j++ }
                    lcs[(i + 1) * w + j] >= lcs[i * w + j + 1] -> { ops.add(DiffLine('-', ma[i])); i++ }
                    else -> { ops.add(DiffLine('+', mb[j])); j++ }
                }
            }
            while (i < n) ops.add(DiffLine('-', ma[i++]))
            while (j < m) ops.add(DiffLine('+', mb[j++]))
        } else {
            approximate = true
            val inB = mb.toHashSet(); val inA = ma.toHashSet()
            ma.forEach { if (it !in inB) ops.add(DiffLine('-', it)) }
            mb.forEach { if (it !in inA) ops.add(DiffLine('+', it)) }
        }
        val added = ops.count { it.op == '+' }; val removed = ops.count { it.op == '-' }

        // Context: the last common lines before the changed block and the first after it, then drop far-away unchanged lines.
        val all = ArrayList<DiffLine>()
        a.subList(maxOf(0, start - context), start).forEach { all.add(DiffLine(' ', it)) }
        all.addAll(ops)
        a.subList(endA, minOf(a.size, endA + context)).forEach { all.add(DiffLine(' ', it)) }
        val keep = BooleanArray(all.size)
        all.forEachIndexed { i, l -> if (l.op != ' ') for (k in maxOf(0, i - context)..minOf(all.size - 1, i + context)) keep[k] = true }
        val out = ArrayList<DiffLine>()
        var gap = false
        for (i in all.indices) {
            if (keep[i]) {
                if (gap && out.isNotEmpty()) out.add(DiffLine(' ', "…"))
                gap = false
                out.add(DiffLine(all[i].op, all[i].text.take(300)))
                if (out.size >= MAX_OUTPUT) { out.add(DiffLine(' ', "… more changes not shown")); break }
            } else gap = true
        }
        return DiffResult(out, added, removed, approximate)
    }
}

class PixelDiffResult(val changedPixels: Int, val totalPixels: Int, val highlight: IntArray) {
    val percent: Double get() = if (totalPixels == 0) 0.0 else changedPixels * 100.0 / totalPixels
}

/** Screenshot comparison on plain ARGB arrays (so it can be tested without Android's Bitmap). */
object PixelDiff {
    /** A channel must differ by more than this to count: hides anti-aliasing and PNG-irrelevant rendering noise. */
    const val TOLERANCE = 24
    const val MARK = 0xFFFF2D55.toInt()

    /**
     * Compares two images of the same size. The highlight image is the new picture washed out to grey with every
     * changed pixel painted in [MARK]. Throws IllegalArgumentException when the sizes differ.
     */
    fun compare(before: IntArray, after: IntArray, tolerance: Int = TOLERANCE): PixelDiffResult {
        require(before.size == after.size) { "Images differ in size" }
        val out = IntArray(after.size)
        var changed = 0
        for (i in after.indices) {
            val p = before[i]; val q = after[i]
            val dr = Math.abs(((p shr 16) and 0xff) - ((q shr 16) and 0xff))
            val dg = Math.abs(((p shr 8) and 0xff) - ((q shr 8) and 0xff))
            val db = Math.abs((p and 0xff) - (q and 0xff))
            if (dr > tolerance || dg > tolerance || db > tolerance) { changed++; out[i] = MARK } else {
                val grey = (((q shr 16) and 0xff) * 3 + ((q shr 8) and 0xff) * 6 + (q and 0xff)) / 10
                val soft = 160 + grey * 95 / 255 // 160..255: a pale copy, so the marks stand out
                out[i] = (0xFF shl 24) or (soft shl 16) or (soft shl 8) or soft
            }
        }
        return PixelDiffResult(changed, after.size, out)
    }
}
