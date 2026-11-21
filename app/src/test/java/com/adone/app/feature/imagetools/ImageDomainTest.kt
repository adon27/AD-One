package com.adone.app.feature.imagetools

import com.adone.app.feature.imagetools.domain.Adjust
import com.adone.app.feature.imagetools.domain.Anchor
import com.adone.app.feature.imagetools.domain.BatchPlan
import com.adone.app.feature.imagetools.domain.BatchResize
import com.adone.app.feature.imagetools.domain.CropMath
import com.adone.app.feature.imagetools.domain.CropRatio
import com.adone.app.feature.imagetools.domain.CropRect
import com.adone.app.feature.imagetools.domain.Dimensions
import com.adone.app.feature.imagetools.domain.ImageNaming
import com.adone.app.feature.imagetools.domain.Metadata
import com.adone.app.feature.imagetools.domain.OutFormat
import com.adone.app.feature.imagetools.domain.TargetSize
import com.adone.app.feature.imagetools.domain.WatermarkLayout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageDomainTest {
    // ── dimensions ──

    @Test fun aspectRatioMaths() {
        assertEquals(750, Dimensions.heightFor(1000, 4000, 3000))
        assertEquals(1000, Dimensions.widthFor(750, 4000, 3000))
        assertEquals(1, Dimensions.heightFor(1, 4000, 10))
        assertEquals(1, Dimensions.heightFor(100, 0, 10))
        assertEquals(1, Dimensions.widthFor(100, 10, 0))
        assertEquals(333, Dimensions.heightFor(500, 3, 2))
        assertEquals(2000 to 1500, Dimensions.byPercent(4000, 3000, 50))
        assertEquals(8000 to 6000, Dimensions.byPercent(4000, 3000, 200))
        assertEquals(1 to 1, Dimensions.byPercent(10, 10, 1))
    }

    @Test fun fitWithinNeverEnlarges() {
        assertEquals(1600 to 1200, Dimensions.fitWithin(4000, 3000, 1600))
        assertEquals(1200 to 1600, Dimensions.fitWithin(3000, 4000, 1600))
        assertEquals(800 to 600, Dimensions.fitWithin(800, 600, 1600))
        assertEquals(1600 to 1, Dimensions.fitWithin(16000, 2, 1600))
        assertEquals(0 to 0, Dimensions.fitWithin(0, 0, 100))
    }

    @Test fun sampleSizes() {
        assertEquals(1, Dimensions.sampleSize(4000, 3000, 4096))
        assertEquals(2, Dimensions.sampleSize(8192, 6000, 4096))
        assertEquals(1, Dimensions.sampleSize(8191, 6000, 4096))
        assertEquals(4, Dimensions.sampleSize(12000, 9000, 2400))
        // sampleToFit never leaves the long side above the limit.
        assertEquals(1, Dimensions.sampleToFit(4096, 3000, 4096))
        assertEquals(2, Dimensions.sampleToFit(4097, 3000, 4096))
        assertEquals(2, Dimensions.sampleToFit(8000, 6000, 4096))
        assertEquals(4, Dimensions.sampleToFit(3000, 12000, 4096))
        assertEquals(1, Dimensions.sampleToFit(0, 0, 4096))
    }

    @Test fun dimensionValidation() {
        assertNull(Dimensions.sideError("1920", "Width"))
        assertNotNull(Dimensions.sideError("", "Width"))
        assertNotNull(Dimensions.sideError("0", "Width"))
        assertNotNull(Dimensions.sideError("8001", "Width"))
        assertNotNull(Dimensions.sideError("12.5", "Width"))
        assertNull(Dimensions.sizeError(4000, 4000))
        assertNotNull(Dimensions.sizeError(8000, 8000))
        assertNotNull(Dimensions.sizeError(8001, 10))
        assertNotNull(Dimensions.sizeError(0, 10))
        assertNull(Dimensions.percentError("50"))
        assertNull(Dimensions.percentError("400"))
        assertNotNull(Dimensions.percentError("0"))
        assertNotNull(Dimensions.percentError("401"))
        assertNotNull(Dimensions.percentError("abc"))
    }

    // ── target size ──

    /** A fake encoder: size grows with quality. */
    private fun fakeSize(q: Int) = 1000L * q

    @Test fun targetSizeFindsHighestQualityThatFits() {
        val calls = ArrayList<Int>()
        val r = TargetSize.search(50_500) { q -> calls += q; fakeSize(q) }
        assertTrue(r.reached)
        assertEquals(50, r.quality)
        assertEquals(50_000, r.bytes)
        assertTrue("encoded ${calls.size} times", calls.size <= 8)
        assertEquals(calls.size, r.attempts)
    }

    @Test fun targetSizeBoundaries() {
        // Already small enough at the best quality: one encode only.
        val top = TargetSize.search(1_000_000) { fakeSize(it) }
        assertEquals(TargetSize.MAX_QUALITY, top.quality); assertEquals(1, top.attempts); assertTrue(top.reached)
        // Exactly the size of the lowest quality still counts.
        val low = TargetSize.search(5_000) { fakeSize(it) }
        assertEquals(5, low.quality); assertTrue(low.reached)
        // Impossible target: reports the smallest it could do.
        val no = TargetSize.search(100) { fakeSize(it) }
        assertFalse(no.reached); assertEquals(5, no.quality); assertEquals(5_000, no.bytes)
        // Every quality between the bounds is found exactly.
        for (q in 5..94) assertEquals(q, TargetSize.search(fakeSize(q) + 1) { fakeSize(it) }.quality)
    }

    @Test fun targetKbValidation() {
        assertNull(TargetSize.targetKbError("200"))
        assertNotNull(TargetSize.targetKbError(""))
        assertNotNull(TargetSize.targetKbError("4"))
        assertNotNull(TargetSize.targetKbError("1.5"))
        assertNotNull(TargetSize.targetKbError("50001"))
    }

    // ── crop ──

    private fun assertRect(l: Float, t: Float, r: Float, b: Float, rect: CropRect) {
        assertEquals(l, rect.left, 0.0005f); assertEquals(t, rect.top, 0.0005f)
        assertEquals(r, rect.right, 0.0005f); assertEquals(b, rect.bottom, 0.0005f)
    }

    private fun pixelRatio(rect: CropRect, w: Int, h: Int) = (rect.width * w) / (rect.height * h)

    @Test fun initialCropRectangles() {
        assertRect(0.05f, 0.05f, 0.95f, 0.95f, CropMath.initial(4000, 3000, CropRatio.FREE))
        // Square on a 4:3 picture: full height, centred.
        assertRect(0.125f, 0f, 0.875f, 1f, CropMath.initial(4000, 3000, CropRatio.SQUARE))
        // 16:9 on a 4:3 picture: full width.
        val wide = CropMath.initial(4000, 3000, CropRatio.R16_9)
        assertEquals(0f, wide.left, 0f); assertEquals(1f, wide.right, 0f)
        assertEquals(16f / 9f, pixelRatio(wide, 4000, 3000), 0.001f)
        for (ratio in CropRatio.entries.filter { it != CropRatio.FREE }) {
            val r = CropMath.initial(1234, 987, ratio)
            assertEquals(ratio.w.toFloat() / ratio.h, pixelRatio(r, 1234, 987), 0.001f)
            assertTrue(r.left >= 0f && r.top >= 0f && r.right <= 1.0001f && r.bottom <= 1.0001f)
        }
    }

    @Test fun moveStaysInside() {
        val r = CropRect(0.2f, 0.2f, 0.6f, 0.5f)
        assertRect(0.3f, 0.1f, 0.7f, 0.4f, CropMath.move(r, 0.1f, -0.1f))
        assertRect(0.6f, 0.7f, 1f, 1f, CropMath.move(r, 5f, 5f))
        assertRect(0f, 0f, 0.4f, 0.3f, CropMath.move(r, -5f, -5f))
    }

    @Test fun freeCornerDrag() {
        val r = CropRect(0.2f, 0.2f, 0.8f, 0.8f)
        assertRect(0.2f, 0.2f, 0.9f, 0.7f, CropMath.dragCorner(r, 2, 0.1f, -0.1f, 100, 100, CropRatio.FREE))
        assertRect(0.1f, 0.3f, 0.8f, 0.8f, CropMath.dragCorner(r, 0, -0.1f, 0.1f, 100, 100, CropRatio.FREE))
        // Cannot leave the image.
        assertRect(0.2f, 0f, 1f, 0.8f, CropMath.dragCorner(r, 1, 9f, -9f, 100, 100, CropRatio.FREE))
        // Cannot collapse below the minimum size or flip over the anchor.
        val tiny = CropMath.dragCorner(r, 2, -9f, -9f, 100, 100, CropRatio.FREE)
        assertRect(0.2f, 0.2f, 0.2f + CropMath.MIN_SIZE, 0.2f + CropMath.MIN_SIZE, tiny)
        val flipped = CropMath.dragCorner(r, 3, 9f, 0f, 100, 100, CropRatio.FREE)
        assertEquals(0.8f, flipped.right, 0.0005f); assertEquals(0.8f - CropMath.MIN_SIZE, flipped.left, 0.0005f)
    }

    @Test fun fixedRatioCornerDragKeepsShape() {
        val start = CropMath.initial(4000, 3000, CropRatio.SQUARE)
        for (corner in 0..3) for ((dx, dy) in listOf(0.1f to 0.3f, -0.2f to 0.05f, 0.9f to 0.9f, -0.9f to -0.9f)) {
            val r = CropMath.dragCorner(start, corner, dx, dy, 4000, 3000, CropRatio.SQUARE)
            assertEquals("corner $corner", 1f, pixelRatio(r, 4000, 3000), 0.002f)
            assertTrue(r.left >= -0.0001f && r.top >= -0.0001f && r.right <= 1.0001f && r.bottom <= 1.0001f)
            assertTrue(r.width > 0f && r.height > 0f)
        }
        // The opposite corner is the anchor.
        val moved = CropMath.dragCorner(start, 2, -0.2f, -0.2f, 4000, 3000, CropRatio.SQUARE)
        assertEquals(start.left, moved.left, 0.0005f); assertEquals(start.top, moved.top, 0.0005f)
    }

    @Test fun cropToPixels() {
        assertArrayEquals(intArrayOf(100, 50, 200, 100), CropMath.toPixels(CropRect(0.25f, 0.25f, 0.75f, 0.75f), 400, 200))
        assertArrayEquals(intArrayOf(0, 0, 400, 200), CropMath.toPixels(CropRect(0f, 0f, 1f, 1f), 400, 200))
        // Degenerate input still yields a 1×1 crop inside the image.
        assertArrayEquals(intArrayOf(399, 199, 1, 1), CropMath.toPixels(CropRect(1f, 1f, 1f, 1f), 400, 200))
        assertArrayEquals(intArrayOf(0, 0, 1, 1), CropMath.toPixels(CropRect(0f, 0f, 0f, 0f), 1, 1))
    }

    // ── adjustments ──

    @Test fun adjustIdentity() {
        val m = Adjust.matrix(0, 0, 0)
        assertEquals(20, m.size)
        assertEquals(Triple(12, 200, 99), Adjust.apply(m, 12, 200, 99))
        assertTrue(Adjust.isIdentity(0, 0, 0)); assertFalse(Adjust.isIdentity(0, 1, 0))
    }

    @Test fun adjustBrightnessContrastSaturation() {
        assertEquals(Triple(164, 164, 164), Adjust.apply(Adjust.matrix(50, 0, 0), 100, 100, 100))
        assertEquals(Triple(0, 0, 0), Adjust.apply(Adjust.matrix(-100, 0, 0), 100, 100, 100))
        // Contrast pivots around mid-grey.
        val c = Adjust.matrix(0, 50, 0)
        assertEquals(Triple(128, 128, 128), Adjust.apply(c, 128, 128, 128))
        assertEquals(Triple(191, 191, 191), Adjust.apply(c, 170, 170, 170))
        assertEquals(Triple(64, 64, 64), Adjust.apply(c, 85, 85, 85))
        assertEquals(Triple(128, 128, 128), Adjust.apply(Adjust.matrix(0, -100, 0), 10, 240, 77))
        // No saturation: all channels equal the luminance; grey is untouched by any saturation.
        val (r, g, b) = Adjust.apply(Adjust.matrix(0, 0, -100), 255, 0, 0)
        assertEquals(r, g); assertEquals(g, b); assertEquals(54, r)
        assertEquals(Triple(90, 90, 90), Adjust.apply(Adjust.matrix(0, 0, 100), 90, 90, 90))
        // Out-of-range input is clamped rather than exaggerated.
        assertArrayEquals(Adjust.matrix(100, 100, 100), Adjust.matrix(500, 500, 500), 0f)
    }

    // ── watermark ──

    @Test fun watermarkLayout() {
        assertNotNull(WatermarkLayout.textError(" "))
        assertNotNull(WatermarkLayout.textError("x".repeat(61)))
        assertNull(WatermarkLayout.textError("© Me"))
        assertEquals(50f, WatermarkLayout.textSize(2000, 1000, 5), 0.001f)
        assertEquals(8f, WatermarkLayout.textSize(100, 100, 2), 0.001f)
        assertEquals(200f, WatermarkLayout.textSize(1000, 1000, 99), 0.001f)
        val (x, y) = WatermarkLayout.position(Anchor.BOTTOM_RIGHT, 1000, 500, 200f, 40f)
        assertEquals(1000 - 15f - 200f, x, 0.001f); assertEquals(500 - 15f - 40f, y, 0.001f)
        val (cx, cy) = WatermarkLayout.position(Anchor.CENTER, 1000, 500, 200f, 40f)
        assertEquals(400f, cx, 0.001f); assertEquals(230f, cy, 0.001f)
        val (tx, ty) = WatermarkLayout.position(Anchor.TOP_LEFT, 1000, 500, 200f, 40f)
        assertEquals(15f, tx, 0.001f); assertEquals(15f, ty, 0.001f)
        // Text wider than the picture is pinned to the left edge instead of going negative.
        val (wx, _) = WatermarkLayout.position(Anchor.BOTTOM_RIGHT, 100, 100, 500f, 10f)
        assertEquals(0f, wx, 0f)
    }

    // ── metadata ──

    @Test fun metadataReport() {
        val r = Metadata.report(mapOf("GPSLatitude" to "12/1,58/1,17/1", "Make" to "Acme", "Model" to " ", "Unknown" to "x", "Artist" to "Me", "FNumber" to null))
        assertTrue(r.hasLocation)
        assertEquals(listOf("Location: latitude", "Camera maker", "Author"), r.lines.map { it.label })
        assertEquals(listOf(true, false, true), r.lines.map { it.sensitive })
        assertTrue(Metadata.summary(r).contains("place"))
        val none = Metadata.report(emptyMap())
        assertTrue(none.isEmpty); assertFalse(none.hasLocation)
        assertTrue(Metadata.summary(none).startsWith("No metadata"))
        val noGps = Metadata.report(mapOf("Make" to "Acme"))
        assertTrue(Metadata.summary(noGps).contains("no location"))
        assertEquals(120, Metadata.report(mapOf("Software" to "s".repeat(500))).lines[0].value.length)
        assertEquals(Metadata.TAGS.size, Metadata.TAGS.map { it.first }.toSet().size)
    }

    // ── batch, formats, names ──

    @Test fun batchPlans() {
        assertNull(BatchPlan(BatchResize.NONE, "", null, 80).valueError)
        assertNotNull(BatchPlan(BatchResize.PERCENT, "", null, 80).valueError)
        assertNotNull(BatchPlan(BatchResize.MAX_SIDE, "0", null, 80).valueError)
        assertEquals(4000 to 3000, BatchPlan(BatchResize.NONE, "", null, 80).targetSize(4000, 3000))
        assertEquals(1000 to 750, BatchPlan(BatchResize.PERCENT, "25", null, 80).targetSize(4000, 3000))
        assertEquals(1600 to 1200, BatchPlan(BatchResize.MAX_SIDE, "1600", OutFormat.WEBP, 80).targetSize(4000, 3000))
        assertEquals(800 to 600, BatchPlan(BatchResize.MAX_SIDE, "1600", null, 80).targetSize(800, 600))
    }

    @Test fun formats() {
        assertEquals(OutFormat.PNG, OutFormat.fromMime("image/PNG"))
        assertEquals(OutFormat.WEBP, OutFormat.fromMime("image/webp"))
        assertEquals(OutFormat.JPEG, OutFormat.fromMime("image/heic"))
        assertEquals(OutFormat.JPEG, OutFormat.fromMime(null))
        assertFalse(OutFormat.PNG.lossy); assertTrue(OutFormat.JPEG.lossy)
    }

    @Test fun namesAndSizes() {
        assertEquals("IMG_0012", ImageNaming.baseName("IMG_0012.JPG"))
        assertEquals("Image", ImageNaming.baseName(null))
        assertEquals("Holiday (resized)", ImageNaming.output("Holiday", "resized"))
        assertEquals(ImageNaming.MAX_TITLE, ImageNaming.output("h".repeat(300), "cropped").length)
        assertEquals("a_b.webp", ImageNaming.exportName("a?b", "webp"))
        assertNotNull(ImageNaming.titleError(" "))
        assertNull(ImageNaming.titleError("ok"))
        assertEquals("900 B", ImageNaming.formatSize(900))
        assertEquals("1.5 KB", ImageNaming.formatSize(1536))
        assertEquals("2.00 MB", ImageNaming.formatSize(2L * 1024 * 1024))
        assertEquals("60% smaller", ImageNaming.change(1000, 400))
        assertEquals("", ImageNaming.change(0, 400))
        assertEquals("12.0 MP", ImageNaming.megapixels(4000, 3000))
    }
}
