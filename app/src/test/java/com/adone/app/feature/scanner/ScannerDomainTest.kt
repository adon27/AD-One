package com.adone.app.feature.scanner

import com.adone.app.feature.scanner.domain.EdgeDetector
import com.adone.app.feature.scanner.domain.Enhance
import com.adone.app.feature.scanner.domain.Homography
import com.adone.app.feature.scanner.domain.PageSize
import com.adone.app.feature.scanner.domain.Pixels
import com.adone.app.feature.scanner.domain.Pt
import com.adone.app.feature.scanner.domain.Quad
import com.adone.app.feature.scanner.domain.ScanDocs
import com.adone.app.feature.scanner.domain.ScanMode
import com.adone.app.feature.scanner.domain.Warp
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import kotlin.math.abs

class ScannerDomainTest {
    private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    private fun gray(v: Int) = rgb(v, v, v)
    private fun r(p: Int) = p shr 16 and 255
    private fun g(p: Int) = p shr 8 and 255
    private fun b(p: Int) = p and 255

    /** Point-in-convex-quad test used to paint synthetic pages. */
    private fun inside(q: Quad, x: Double, y: Double): Boolean {
        val p = q.points
        var sign = 0
        for (i in 0 until 4) {
            val a = p[i]; val c = p[(i + 1) % 4]
            val cross = (c.x - a.x) * (y - a.y) - (c.y - a.y) * (x - a.x)
            val s = if (cross >= 0) 1 else -1
            if (sign == 0) sign = s else if (s != sign) return false
        }
        return true
    }

    private fun paint(w: Int, h: Int, q: Quad, page: Int, background: Int) =
        IntArray(w * h) { i -> if (inside(q, i % w + 0.5, i / w + 0.5)) page else background }

    private fun assertNear(expected: Pt, actual: Pt, tol: Double) {
        assertTrue("expected $expected but was $actual", abs(expected.x - actual.x) <= tol && abs(expected.y - actual.y) <= tol)
    }

    // ── geometry ──

    @Test fun quadAreaAndConvexity() {
        val q = Quad.rect(0.0, 0.0, 10.0, 5.0)
        assertEquals(50.0, q.area(), 1e-9)
        assertTrue(q.isConvex())
        // Swapping two corners makes a bow-tie.
        assertFalse(Quad(q.tl, q.br, q.tr, q.bl).isConvex())
        // Three corners on one line are degenerate.
        assertFalse(Quad(Pt(0.0, 0.0), Pt(5.0, 0.0), Pt(10.0, 0.0), Pt(0.0, 5.0)).isConvex())
    }

    @Test fun insetAndClamp() {
        val q = Quad.inset(100.0, 200.0, 0.1)
        assertEquals(Pt(10.0, 20.0), q.tl)
        assertEquals(Pt(90.0, 180.0), q.br)
        val c = Quad(Pt(-5.0, -5.0), Pt(120.0, 0.0), Pt(100.0, 250.0), Pt(0.0, 200.0)).clamped(100.0, 200.0)
        assertEquals(Pt(0.0, 0.0), c.tl)
        assertEquals(Pt(100.0, 0.0), c.tr)
        assertEquals(Pt(100.0, 200.0), c.br)
        assertEquals(Pt(3.0, 4.0), q.withCorner(2, Pt(3.0, 4.0)).br)
    }

    // ── homography ──

    @Test fun linearSolver() {
        val x = Homography.solve(arrayOf(doubleArrayOf(2.0, 1.0), doubleArrayOf(1.0, 3.0)), doubleArrayOf(5.0, 10.0))!!
        assertEquals(1.0, x[0], 1e-9)
        assertEquals(3.0, x[1], 1e-9)
        // Needs a row swap (zero pivot).
        val y = Homography.solve(arrayOf(doubleArrayOf(0.0, 1.0), doubleArrayOf(1.0, 0.0)), doubleArrayOf(4.0, 7.0))!!
        assertEquals(7.0, y[0], 1e-9)
        assertEquals(4.0, y[1], 1e-9)
        assertNull(Homography.solve(arrayOf(doubleArrayOf(1.0, 2.0), doubleArrayOf(2.0, 4.0)), doubleArrayOf(1.0, 2.0)))
    }

    @Test fun homographyIdentity() {
        val q = Quad.rect(0.0, 0.0, 100.0, 50.0)
        val h = Homography.between(q, q)!!
        assertArrayEquals(doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0), h, 1e-9)
        assertNear(Pt(37.0, 12.0), Homography.map(h, 37.0, 12.0), 1e-9)
    }

    @Test fun homographyPureScaleAndTranslation() {
        val h = Homography.between(Quad.rect(0.0, 0.0, 10.0, 10.0), Quad.rect(5.0, 7.0, 25.0, 37.0))!!
        assertEquals(2.0, h[0], 1e-9)
        assertEquals(3.0, h[4], 1e-9)
        assertEquals(5.0, h[2], 1e-9)
        assertEquals(7.0, h[5], 1e-9)
        assertEquals(0.0, h[6], 1e-9)
        assertEquals(0.0, h[7], 1e-9)
        assertNear(Pt(15.0, 22.0), Homography.map(h, 5.0, 5.0), 1e-9)
    }

    @Test fun homographyKnownSkew() {
        val src = Quad.rect(0.0, 0.0, 1.0, 1.0)
        val dst = Quad(Pt(10.0, 20.0), Pt(110.0, 5.0), Pt(130.0, 160.0), Pt(0.0, 140.0))
        val h = Homography.between(src, dst)!!
        src.points.zip(dst.points).forEach { (s, d) -> assertNear(d, Homography.map(h, s.x, s.y), 1e-7) }
        // A projective map keeps straight lines straight: the image of the centre lies on both diagonals.
        val c = Homography.map(h, 0.5, 0.5)
        fun cross(a: Pt, b: Pt, p: Pt) = (b.x - a.x) * (p.y - a.y) - (b.y - a.y) * (p.x - a.x)
        assertEquals(0.0, cross(dst.tl, dst.br, c), 1e-6)
        assertEquals(0.0, cross(dst.tr, dst.bl, c), 1e-6)
        // Inverse mapping round-trips.
        val inv = Homography.between(dst, src)!!
        assertNear(Pt(0.25, 0.75), Homography.map(inv, Homography.map(h, 0.25, 0.75).x, Homography.map(h, 0.25, 0.75).y), 1e-7)
    }

    @Test fun homographyDegenerateIsNull() {
        val line = Quad(Pt(0.0, 0.0), Pt(1.0, 0.0), Pt(2.0, 0.0), Pt(3.0, 0.0))
        assertNull(Homography.between(line, Quad.rect(0.0, 0.0, 1.0, 1.0)))
    }

    // ── warp ──

    @Test fun warpIdentityCopiesPixels() {
        val w = 6; val h = 4
        val src = IntArray(w * h) { gray(it * 10) }
        val out = Warp.warp(src, w, h, Quad.rect(0.0, 0.0, w.toDouble(), h.toDouble()), w, h)!!
        assertArrayEquals(src, out)
    }

    @Test fun warpExtractsSkewedPage() {
        val w = 120; val h = 90
        val q = Quad(Pt(20.0, 10.0), Pt(100.0, 18.0), Pt(108.0, 80.0), Pt(12.0, 70.0))
        val src = paint(w, h, q, gray(230), gray(20))
        val (dw, dh) = Warp.outputSize(q, 2000)
        val out = Warp.warp(src, w, h, q, dw, dh)!!
        // Away from the 2-pixel rim every output pixel is page, none is table.
        for (y in 2 until dh - 2) for (x in 2 until dw - 2) assertTrue("($x,$y)", r(out[y * dw + x]) > 200)
    }

    @Test fun warpOutputSizeLimitsAndCancel() {
        val q = Quad.rect(0.0, 0.0, 4000.0, 3000.0)
        assertEquals(2000 to 1500, Warp.outputSize(q, 2000))
        assertEquals(400 to 300, Warp.outputSize(Quad.rect(0.0, 0.0, 400.0, 300.0), 2000))
        assertEquals(8 to 8, Warp.outputSize(Quad.rect(0.0, 0.0, 1.0, 1.0), 2000))
        assertNull(Warp.warp(IntArray(16), 4, 4, Quad.rect(0.0, 0.0, 4.0, 4.0), 4, 4) { true })
    }

    @Test fun rotation() {
        // 3×2:  1 2 3 / 4 5 6  → clockwise →  4 1 / 5 2 / 6 3
        val src = intArrayOf(1, 2, 3, 4, 5, 6)
        assertArrayEquals(intArrayOf(4, 1, 5, 2, 6, 3), Pixels.rotate90(src, 3, 2))
        val (px, w, h) = Pixels.rotate(src, 3, 2, 2)
        assertArrayEquals(intArrayOf(6, 5, 4, 3, 2, 1), px)
        assertEquals(3 to 2, w to h)
        val (same, _, _) = Pixels.rotate(src, 3, 2, 4)
        assertArrayEquals(src, same)
        val (ccw, cw2, ch2) = Pixels.rotate(src, 3, 2, -1)
        assertArrayEquals(intArrayOf(3, 6, 2, 5, 1, 4), ccw)
        assertEquals(2 to 3, cw2 to ch2)
    }

    // ── edge detection ──

    @Test fun detectsLightPageOnDarkTable() {
        val w = 200; val h = 150
        val q = Quad(Pt(40.0, 20.0), Pt(165.0, 30.0), Pt(175.0, 130.0), Pt(30.0, 120.0))
        val found = EdgeDetector.detect(EdgeDetector.toGray(paint(w, h, q, gray(225), gray(35))), w, h)
        assertNotNull(found)
        q.points.zip(found!!.points).forEach { (e, a) -> assertNear(e, a, 4.0) }
    }

    @Test fun detectsDarkPageOnLightTable() {
        val w = 160; val h = 200
        val q = Quad(Pt(30.0, 40.0), Pt(125.0, 35.0), Pt(135.0, 170.0), Pt(25.0, 160.0))
        val found = EdgeDetector.detect(EdgeDetector.toGray(paint(w, h, q, gray(60), gray(215))), w, h)
        assertNotNull(found)
        q.points.zip(found!!.points).forEach { (e, a) -> assertNear(e, a, 4.0) }
    }

    @Test fun detectsPageWithPrintedText() {
        val w = 200; val h = 150
        val q = Quad.rect(30.0, 20.0, 170.0, 130.0)
        val px = paint(w, h, q, gray(230), gray(30))
        // Dark "text lines" inside the page must not split or shrink it.
        for (line in 0 until 8) for (x in 45 until 155) { val y = 32 + line * 11; px[y * w + x] = gray(40); px[(y + 1) * w + x] = gray(40) }
        val found = EdgeDetector.detect(EdgeDetector.toGray(px), w, h)
        assertNotNull(found)
        q.points.zip(found!!.points).forEach { (e, a) -> assertNear(e, a, 4.0) }
    }

    @Test fun noPageInUniformOrTinyImage() {
        assertNull(EdgeDetector.detect(IntArray(100 * 80) { 128 }, 100, 80))
        assertNull(EdgeDetector.detect(IntArray(16) { it * 10 }, 4, 4))
        // A small bright speck is not a page.
        val g = IntArray(100 * 80) { 30 }
        for (y in 10 until 16) for (x in 10 until 16) g[y * 100 + x] = 240
        assertNull(EdgeDetector.detect(g, 100, 80))
    }

    @Test fun otsuSeparatesTwoTones() {
        val t = EdgeDetector.otsu(IntArray(100) { if (it < 40) 30 else 200 })!!
        assertTrue(t in 30 until 200)
        assertNull(EdgeDetector.otsu(IntArray(50) { 100 }))
        assertNull(EdgeDetector.otsu(IntArray(0)))
    }

    @Test fun boxBlurKeepsFlatAreasAndSmoothsEdges() {
        val flat = IntArray(25) { 90 }
        assertArrayEquals(flat, EdgeDetector.boxBlur(flat, 5, 5, 2))
        val step = IntArray(10) { if (it < 5) 0 else 90 }
        val b = EdgeDetector.boxBlur(step, 10, 1, 1)
        assertEquals(0, b[0]); assertEquals(30, b[4]); assertEquals(60, b[5]); assertEquals(90, b[9])
    }

    // ── enhancement ──

    /** Paper lit unevenly from left (dim) to right (bright), with dark strokes. */
    private fun shadedPage(w: Int, h: Int): Pair<IntArray, BooleanArray> {
        val ink = BooleanArray(w * h)
        val px = IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            val paper = 110 + 120 * x / (w - 1)
            val isInk = y % 12 in 5..6 && x in 6 until w - 6 && x % 9 < 6
            ink[i] = isInk
            gray(if (isInk) paper / 4 else paper)
        }
        return px to ink
    }

    private fun nearInk(ink: BooleanArray, w: Int, h: Int, i: Int): Boolean {
        val x = i % w; val y = i / w
        for (dy in -1..1) for (dx in -1..1) {
            val xx = x + dx; val yy = y + dy
            if (xx in 0 until w && yy in 0 until h && ink[yy * w + xx]) return true
        }
        return false
    }

    @Test fun documentModeWhitensPaperAndKeepsInkDark() {
        val w = 96; val h = 72
        val (px, ink) = shadedPage(w, h)
        Enhance.apply(px, w, h, ScanMode.DOCUMENT)
        for (i in px.indices) {
            if (ink[i]) assertTrue("ink at $i = ${r(px[i])}", r(px[i]) <= 110)
            else if (!nearInk(ink, w, h, i)) assertTrue("paper at $i = ${r(px[i])}", r(px[i]) >= 225)
        }
    }

    @Test fun blackAndWhiteIgnoresUnevenLight() {
        val w = 96; val h = 72
        val (px, ink) = shadedPage(w, h)
        Enhance.apply(px, w, h, ScanMode.BW)
        for (i in px.indices) assertEquals("pixel $i", if (ink[i]) gray(0) else gray(255), px[i])
    }

    @Test fun grayscaleHasEqualChannels() {
        val px = IntArray(64) { rgb(it * 4, 255 - it * 4, (it * 7) % 256) }
        Enhance.apply(px, 8, 8, ScanMode.GRAYSCALE)
        px.forEach { p -> assertEquals(r(p), g(p)); assertEquals(g(p), b(p)); assertEquals(255, p ushr 24) }
        // Pure white stays white, pure black stays black.
        val bw = intArrayOf(gray(255), gray(0), gray(255), gray(0))
        Enhance.apply(bw, 2, 2, ScanMode.GRAYSCALE)
        assertArrayEquals(intArrayOf(gray(255), gray(0), gray(255), gray(0)), bw)
    }

    @Test fun colourModeBalancesWhite() {
        // Bluish "white" paper with a few dark pixels.
        val px = IntArray(100) { if (it % 10 == 0) rgb(20, 22, 26) else rgb(200, 210, 240) }
        Enhance.apply(px, 10, 10, ScanMode.COLOUR)
        val paper = px[1]
        assertTrue(r(paper) >= 250 && g(paper) >= 250 && b(paper) >= 250)
        assertTrue(r(px[0]) <= 20 && g(px[0]) <= 20 && b(px[0]) <= 20)
    }

    @Test fun originalModeChangesNothing() {
        val px = IntArray(12) { rgb(it, it * 2, it * 3) }
        val copy = px.copyOf()
        Enhance.apply(px, 4, 3, ScanMode.ORIGINAL)
        assertArrayEquals(copy, px)
    }

    @Test fun sharpenKeepsFlatAreasAndRaisesEdgeContrast() {
        val flat = IntArray(25) { gray(100) }
        Enhance.sharpen(flat, 5, 5, 64)
        assertTrue(flat.all { it == gray(100) })
        val w = 6
        val px = IntArray(w * 3) { if (it % w < 3) gray(100) else gray(160) }
        Enhance.sharpen(px, w, 3, 64)
        assertTrue(r(px[w + 2]) < 100)   // dark side of the edge gets darker
        assertTrue(r(px[w + 3]) > 160)   // bright side gets brighter
        assertEquals(100, r(px[w + 1]))
        // Too small to have an interior: untouched.
        val tiny = intArrayOf(gray(1), gray(200), gray(3), gray(4))
        Enhance.sharpen(tiny, 2, 2, 64)
        assertEquals(gray(200), tiny[1])
    }

    @Test fun percentiles() {
        val hist = IntArray(256).also { it[10] = 50; it[200] = 50 }
        assertEquals(10, Enhance.percentile(hist, 0.01))
        assertEquals(200, Enhance.percentile(hist, 0.99))
        assertEquals(0, Enhance.percentile(IntArray(256), 0.5))
    }

    @Test fun emptyImageIsIgnored() {
        Enhance.apply(IntArray(0), 0, 0, ScanMode.DOCUMENT)
        Enhance.apply(IntArray(1) { gray(50) }, 1, 1, ScanMode.BW)
    }

    // ── documents ──

    @Test fun titlesAndNames() {
        assertEquals("Scan 2026-11-21 09.05", ScanDocs.defaultTitle(LocalDateTime.of(2026, 11, 21, 9, 5)))
        assertNotNull(ScanDocs.titleError("  "))
        assertNotNull(ScanDocs.titleError("x".repeat(81)))
        assertNull(ScanDocs.titleError(" Passport copy "))
        assertEquals("Bill_ Jan_Feb.pdf", ScanDocs.exportName(" Bill: Jan/Feb ", "pdf"))
        assertEquals("Scan.jpg", ScanDocs.exportName("...", "jpg"))
    }

    @Test fun placementOnA4AndFit() {
        val portrait = ScanDocs.place(1000, 1414, PageSize.A4)
        assertEquals(ScanDocs.A4_WIDTH, portrait.pageWidth, 0.01f)
        assertTrue(portrait.x >= 17.9f && portrait.y >= 17.9f)
        assertEquals(1000f / 1414f, portrait.width / portrait.height, 0.001f)
        assertEquals(portrait.pageWidth, portrait.x * 2 + portrait.width, 0.01f)
        val landscape = ScanDocs.place(2000, 1000, PageSize.A4)
        assertEquals(ScanDocs.A4_HEIGHT, landscape.pageWidth, 0.01f)
        assertEquals(landscape.pageHeight, landscape.y * 2 + landscape.height, 0.01f)
        val fit = ScanDocs.place(500, 1000, PageSize.FIT)
        assertEquals(ScanDocs.A4_HEIGHT, fit.pageHeight, 0.01f)
        assertEquals(fit.pageWidth, fit.width, 0.001f)
        assertEquals(0f, fit.x, 0f)
    }

    @Test fun sizesAndPages() {
        assertEquals("0 B", ScanDocs.formatSize(-1))
        assertEquals("1023 B", ScanDocs.formatSize(1023))
        assertEquals("1.0 KB", ScanDocs.formatSize(1024))
        assertEquals("1.5 MB", ScanDocs.formatSize(1024 * 1024 * 3 / 2))
        assertEquals("2.00 GB", ScanDocs.formatSize(2L * 1024 * 1024 * 1024))
        assertEquals("1 page", ScanDocs.pagesLabel(1))
        assertEquals("3 pages", ScanDocs.pagesLabel(3))
    }

    @Test fun searchByTitleAndText() {
        val docs = listOf("Rent agreement" to "landlord tenant deposit", "Bill" to "electricity november", "Empty" to "")
        fun find(q: String) = ScanDocs.search(docs, q, { it.first }, { it.second }).map { it.first }
        assertEquals(listOf("Rent agreement", "Bill", "Empty"), find("  "))
        assertEquals(listOf("Rent agreement"), find("RENT"))
        assertEquals(listOf("Bill"), find("november bill"))
        assertEquals(emptyList<String>(), find("bill deposit"))
    }

    @Test fun moveAndJoin() {
        assertEquals(listOf(2, 1, 3), ScanDocs.move(listOf(1, 2, 3), 0, 1))
        assertEquals(listOf(3, 1, 2), ScanDocs.move(listOf(1, 2, 3), 2, 0))
        assertEquals(listOf(1, 2, 3), ScanDocs.move(listOf(1, 2, 3), 1, 5))
        assertEquals("only", ScanDocs.joinPageText(listOf(" only ")))
        assertEquals("— Page 1 —\na\n\n— Page 3 —\nc", ScanDocs.joinPageText(listOf("a", "  ", "c")))
        assertEquals("", ScanDocs.joinPageText(emptyList()))
    }
}
