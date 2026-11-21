package com.adone.app.feature.pdftools

import com.adone.app.feature.pdftools.domain.CompressMode
import com.adone.app.feature.pdftools.domain.Corner
import com.adone.app.feature.pdftools.domain.NumberStyle
import com.adone.app.feature.pdftools.domain.PagePlan
import com.adone.app.feature.pdftools.domain.PageRanges
import com.adone.app.feature.pdftools.domain.PageRef
import com.adone.app.feature.pdftools.domain.PdfLayout
import com.adone.app.feature.pdftools.domain.PdfNaming
import com.adone.app.feature.pdftools.domain.PdfOptions
import com.adone.app.feature.pdftools.domain.PdfTool
import com.adone.app.feature.pdftools.domain.RangeResult
import com.adone.app.feature.pdftools.domain.Sizes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfDomainTest {
    private fun ok(text: String, pages: Int = 10) = (PageRanges.parse(text, pages) as RangeResult.Ok).ranges
    private fun err(text: String, pages: Int = 10) = (PageRanges.parse(text, pages) as RangeResult.Error).message

    // ── ranges ──

    @Test fun parsesTheDocumentedExample() {
        assertEquals(listOf(1..3, 5..5, 8..10), ok("1-3,5,8-10"))
        assertEquals(listOf(1, 2, 3, 5, 8, 9, 10), (PageRanges.parse("1-3,5,8-10", 10) as RangeResult.Ok).pages)
    }

    @Test fun acceptsSpacesSemicolonsAndTypographicDashes() {
        assertEquals(listOf(1..3, 5..5), ok(" 1 - 3 ; 5 "))
        assertEquals(listOf(2..4), ok("2–4"))
        assertEquals(listOf(1..1, 2..2, 3..3), ok("1 2 3"))
        assertEquals(listOf(4..4), ok("4,,"))
    }

    @Test fun openEndedRanges() {
        assertEquals(listOf(7..10), ok("7-"))
        assertEquals(listOf(1..3), ok("-3"))
    }

    @Test fun keepsOrderAndRepeats() {
        assertEquals(listOf(5..6, 1..1, 5..5), ok("5-6,1,5"))
    }

    @Test fun singlePageDocument() {
        assertEquals(listOf(1..1), ok("1", pages = 1))
        assertTrue(err("2", pages = 1).contains("only 1 page"))
    }

    @Test fun rejectsBadInput() {
        assertNotNull(err(""))
        assertNotNull(err("   "))
        assertNotNull(err(","))
        assertNotNull(err("-"))
        assertNotNull(err("a-b"))
        assertNotNull(err("1-2-3"))
        assertNotNull(err("1.5"))
        assertTrue(err("0").contains("start at 1"))
        assertTrue(err("0-2").contains("start at 1"))
        assertTrue(err("5-3").contains("after"))
        assertTrue(err("8-11").contains("only 10 pages"))
        assertNotNull(err("99999999999"))
        assertTrue(PageRanges.parse("1", 0) is RangeResult.Error)
    }

    @Test fun everyNPages() {
        assertEquals(listOf(1..3, 4..6, 7..9, 10..10), PageRanges.everyN(10, 3))
        assertEquals(listOf(1..5, 6..10), PageRanges.everyN(10, 5))
        assertEquals(listOf(1..10), PageRanges.everyN(10, 20))
        assertEquals(emptyList<IntRange>(), PageRanges.everyN(10, 0))
        assertEquals(emptyList<IntRange>(), PageRanges.everyN(0, 2))
        assertNull(PageRanges.everyNError("3", 10))
        assertNotNull(PageRanges.everyNError("0", 10))
        assertNotNull(PageRanges.everyNError("10", 10))
        assertNotNull(PageRanges.everyNError("x", 10))
        assertNotNull(PageRanges.everyNError("", 10))
    }

    @Test fun compactAndLabel() {
        assertEquals("1-3, 5, 8-9", PageRanges.compact(listOf(5, 1, 2, 3, 9, 8, 2)))
        assertEquals("", PageRanges.compact(emptyList()))
        assertEquals("4", PageRanges.label(4..4))
        assertEquals("4-6", PageRanges.label(4..6))
    }

    // ── page plans ──

    @Test fun planRotateDeleteMove() {
        val plan = PagePlan.initial(4)
        assertEquals(listOf(PageRef(0), PageRef(1), PageRef(2), PageRef(3)), plan)
        val rotated = PagePlan.rotate(plan, setOf(1, 3), 90)
        assertEquals(listOf(0, 90, 0, 90), rotated.map { it.rotation })
        assertEquals(listOf(0, 0, 0, 0), PagePlan.rotate(PagePlan.rotate(rotated, setOf(1, 3), 180), setOf(1, 3), 90).map { it.rotation })
        assertEquals(270, PagePlan.rotate(plan, setOf(0), -90)[0].rotation)
        assertEquals(listOf(0, 2), PagePlan.delete(plan, setOf(1, 3)).map { it.source })
        assertEquals(listOf(1, 2, 0, 3), PagePlan.move(plan, 0, 2).map { it.source })
        assertEquals(plan, PagePlan.move(plan, 0, 9))
    }

    @Test(expected = IllegalArgumentException::class) fun planRejectsOddRotation() {
        PagePlan.rotate(PagePlan.initial(2), setOf(0), 45)
    }

    @Test fun planErrors() {
        assertNotNull(PagePlan.error(emptyList(), 3))
        assertNotNull(PagePlan.error(PagePlan.initial(3), 3))
        assertNotNull(PagePlan.error(listOf(PageRef(5)), 3))
        assertNull(PagePlan.error(PagePlan.delete(PagePlan.initial(3), setOf(0)), 3))
        assertNull(PagePlan.error(PagePlan.rotate(PagePlan.initial(3), setOf(0), 90), 3))
        assertEquals(0, PagePlan.normalize(360))
        assertEquals(270, PagePlan.normalize(-450))
        assertEquals(emptyList<PageRef>(), PagePlan.initial(-1))
    }

    // ── names and sizes ──

    @Test fun naming() {
        assertEquals("Report", PdfNaming.baseName("Report.pdf"))
        assertEquals("a_b", PdfNaming.baseName("folder/a:b.PDF"))
        assertEquals("Document", PdfNaming.baseName(null))
        assertEquals("Document", PdfNaming.baseName("  "))
        assertEquals("v1.2 final", PdfNaming.baseName("v1.2 final"))
        assertEquals("Report (merged)", PdfNaming.output("Report", "merged"))
        assertEquals("Report (part 2 of 5)", PdfNaming.part("Report", 2, 5))
        assertEquals("Report (pages 1-3)", PdfNaming.pages("Report", 1..3))
        assertEquals("Report (page 5)", PdfNaming.pages("Report", 5..5))
        assertEquals("Report (page 7)", PdfNaming.pageImage("Report", 7))
        val long = PdfNaming.output("x".repeat(200), "compressed")
        assertEquals(PdfNaming.MAX_TITLE, long.length)
        assertTrue(long.endsWith(" (compressed)"))
        assertEquals("A_B.pdf", PdfNaming.exportName("A/B", "pdf"))
        assertEquals("Document.png", PdfNaming.exportName(" ", "png"))
        assertNotNull(PdfNaming.titleError(""))
        assertNotNull(PdfNaming.titleError("y".repeat(81)))
        assertNull(PdfNaming.titleError("ok"))
    }

    @Test fun sizes() {
        assertEquals("512 B", Sizes.format(512))
        assertEquals("2.0 KB", Sizes.format(2048))
        assertEquals("5.0 MB", Sizes.format(5L * 1024 * 1024))
        assertEquals("0 B", Sizes.format(-3))
        assertEquals("40% smaller", Sizes.change(1000, 600))
        assertEquals("25% larger", Sizes.change(1000, 1250))
        assertEquals("same size", Sizes.change(1000, 1001))
        assertEquals("", Sizes.change(0, 10))
        assertEquals("1 page", Sizes.pages(1))
        assertEquals("0 pages", Sizes.pages(0))
    }

    // ── options ──

    @Test fun passwordRules() {
        assertNotNull(PdfOptions.passwordError(""))
        assertNotNull(PdfOptions.passwordError("abc"))
        assertNull(PdfOptions.passwordError("abcd"))
        assertNull(PdfOptions.passwordError("a".repeat(127)))
        assertNotNull(PdfOptions.passwordError("a".repeat(128)))
        // Multi-byte characters count by their UTF-8 length.
        assertNotNull(PdfOptions.passwordError("é".repeat(64)))
        assertNull(PdfOptions.confirmError("secret", "secret"))
        assertNotNull(PdfOptions.confirmError("secret", "Secret"))
    }

    @Test fun watermarkAndNumberOptions() {
        assertNull(PdfOptions.watermarkError("CONFIDENTIAL"))
        assertNull(PdfOptions.watermarkError("Café © 2026"))
        assertNotNull(PdfOptions.watermarkError("  "))
        assertNotNull(PdfOptions.watermarkError("x".repeat(61)))
        assertNotNull(PdfOptions.watermarkError("गोपनीय"))
        assertNotNull(PdfOptions.watermarkError("line\nbreak"))
        assertNull(PdfOptions.startNumberError("1"))
        assertNull(PdfOptions.startNumberError("0"))
        assertNotNull(PdfOptions.startNumberError("-1"))
        assertNotNull(PdfOptions.startNumberError("abc"))
        assertEquals("7", NumberStyle.PLAIN.format(7, 12))
        assertEquals("Page 7", NumberStyle.PAGE.format(7, 12))
        assertEquals("7 / 12", NumberStyle.OF_TOTAL.format(7, 12))
        assertEquals("Page 7 of 12", NumberStyle.PAGE_OF_TOTAL.format(7, 12))
    }

    @Test fun renderSizes() {
        assertEquals(595 to 842, PdfOptions.renderSize(595.28f, 841.89f, 72))
        assertEquals(1240 to 1754, PdfOptions.renderSize(595.28f, 841.89f, 150))
        val (w, h) = PdfOptions.renderSize(5000f, 2500f, 300)
        assertEquals(4000, w); assertEquals(2000, h)
        assertEquals(1 to 1, PdfOptions.renderSize(0.1f, 0.1f, 72))
    }

    @Test fun compressModesAreHonest() {
        assertFalse(CompressMode.LIGHT.rasterises)
        assertTrue(CompressMode.STRONG.rasterises)
        assertTrue(CompressMode.STRONG.explanation.contains("picture"))
        assertTrue(CompressMode.LIGHT.explanation.contains("selectable"))
        assertTrue(PdfTool.MERGE.multiInput && !PdfTool.SPLIT.multiInput && PdfTool.IMAGES_TO_PDF.imageInput)
    }

    // ── geometry ──

    private fun assertPoint(ex: Float, ey: Float, actual: Pair<Float, Float>) {
        assertEquals(ex, actual.first, 0.001f); assertEquals(ey, actual.second, 0.001f)
    }

    @Test fun visualFrameUnrotated() {
        val f = PdfLayout.visualFrame(0, 10f, 20f, 600f, 800f)
        assertEquals(600f, f.width, 0f); assertEquals(800f, f.height, 0f)
        assertPoint(10f, 20f, f.map(0f, 0f))
        assertPoint(610f, 820f, f.map(600f, 800f))
    }

    @Test fun visualFrameRotated90() {
        // Shown turned clockwise: the reader's bottom-left corner is the page's own bottom-right corner.
        val f = PdfLayout.visualFrame(90, 0f, 0f, 600f, 800f)
        assertEquals(800f, f.width, 0f); assertEquals(600f, f.height, 0f)
        assertPoint(600f, 0f, f.map(0f, 0f))
        assertPoint(600f, 800f, f.map(800f, 0f))
        assertPoint(0f, 0f, f.map(0f, 600f))
    }

    @Test fun visualFrameRotated180And270() {
        val f180 = PdfLayout.visualFrame(180, 5f, 5f, 600f, 800f)
        assertPoint(605f, 805f, f180.map(0f, 0f))
        assertPoint(5f, 5f, f180.map(600f, 800f))
        val f270 = PdfLayout.visualFrame(-90, 0f, 0f, 600f, 800f)
        assertEquals(800f, f270.width, 0f)
        assertPoint(0f, 800f, f270.map(0f, 0f))
        assertPoint(0f, 0f, f270.map(800f, 0f))
        assertPoint(600f, 800f, f270.map(0f, 600f))
        assertEquals(PdfLayout.visualFrame(450, 0f, 0f, 1f, 2f), PdfLayout.visualFrame(90, 0f, 0f, 1f, 2f))
    }

    @Test fun numberPositions() {
        val (cx, cy) = PdfLayout.numberPosition(Corner.BOTTOM_CENTER, 600f, 800f, 40f)
        assertEquals(280f, cx, 0.001f); assertEquals(PdfLayout.NUMBER_MARGIN, cy, 0.001f)
        val (rx, _) = PdfLayout.numberPosition(Corner.BOTTOM_RIGHT, 600f, 800f, 40f)
        assertEquals(600f - PdfLayout.NUMBER_MARGIN - 40f, rx, 0.001f)
        val (lx, ty) = PdfLayout.numberPosition(Corner.TOP_LEFT, 600f, 800f, 40f)
        assertEquals(PdfLayout.NUMBER_MARGIN, lx, 0.001f)
        assertTrue(ty > 750f && ty < 800f)
        // Never off the page, even on a tiny one.
        val (x, y) = PdfLayout.numberPosition(Corner.BOTTOM_RIGHT, 20f, 20f, 40f)
        assertTrue(x >= 0f && y >= 0f)
    }

    @Test fun watermarkGeometry() {
        // 3-4-5 triangle: diagonal 500, 70 % of it = 350 points of text.
        assertEquals(35f, PdfLayout.watermarkFontSize(300f, 400f, 10f), 0.001f)
        assertEquals(160f, PdfLayout.watermarkFontSize(300f, 400f, 0.1f), 0.001f)
        assertEquals(8f, PdfLayout.watermarkFontSize(300f, 400f, 1000f), 0.001f)
        assertEquals(48f, PdfLayout.watermarkFontSize(300f, 400f, 0f), 0.001f)
        assertEquals(Math.PI / 4, PdfLayout.diagonalAngle(100f, 100f), 1e-9)
    }

    @Test fun imagePlacement() {
        val p = PdfLayout.place(1000, 2000, fitToImage = false)
        assertEquals(PdfLayout.A4_WIDTH, p.pageWidth, 0.01f)
        assertEquals(0.5f, p.width / p.height, 0.001f)
        assertEquals(p.pageHeight, p.y * 2 + p.height, 0.01f)
        assertEquals(p.pageWidth, p.x * 2 + p.width, 0.01f)
        assertTrue(p.y >= 17.9f)
        val l = PdfLayout.place(3000, 1000, fitToImage = false)
        assertEquals(PdfLayout.A4_HEIGHT, l.pageWidth, 0.01f)
        val f = PdfLayout.place(3000, 1000, fitToImage = true)
        assertEquals(PdfLayout.A4_HEIGHT, f.pageWidth, 0.01f)
        assertEquals(f.pageHeight, f.height, 0.001f)
    }
}
