package com.adone.app.core

import com.adone.app.core.camera.QrImageDecoder
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

/** Still-image QR decoding against the kinds of pictures people really pick from their gallery. */
class QrImageDecoderTest {
    private val upi = "upi://pay?pa=someone@okbank&pn=Some%20One&cu=INR"
    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()

    private fun matrix(text: String = upi, level: ErrorCorrectionLevel = ErrorCorrectionLevel.M): BitMatrix =
        QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to level))

    /** Simple ARGB canvas. */
    private class Canvas(val w: Int, val h: Int, fill: Int) {
        val px = IntArray(w * h) { fill }
        fun rect(x: Int, y: Int, rw: Int, rh: Int, c: Int) {
            for (yy in y.coerceAtLeast(0) until (y + rh).coerceAtMost(h)) for (xx in x.coerceAtLeast(0) until (x + rw).coerceAtMost(w)) px[yy * w + xx] = c
        }
        fun dot(cx: Int, cy: Int, r: Int, c: Int) {
            for (yy in cy - r..cy + r) for (xx in cx - r..cx + r) if (xx in 0 until w && yy in 0 until h && (xx - cx) * (xx - cx) + (yy - cy) * (yy - cy) <= r * r) px[yy * w + xx] = c
        }
    }

    /** Draws [m] at (x, y) with [module] pixels per module and a quiet zone of [quiet] modules painted in [light]. */
    private fun draw(c: Canvas, m: BitMatrix, x: Int, y: Int, module: Int, dark: Int, light: Int, quiet: Int = 4, dotted: Boolean = false) {
        c.rect(x - quiet * module, y - quiet * module, (m.width + 2 * quiet) * module, (m.height + 2 * quiet) * module, light)
        for (my in 0 until m.height) for (mx in 0 until m.width) if (m.get(mx, my)) {
            if (dotted) c.dot(x + mx * module + module / 2, y + my * module + module / 2, (module * 0.42).toInt(), dark)
            else c.rect(x + mx * module, y + my * module, module, module, dark)
        }
    }

    private fun decode(c: Canvas) = QrImageDecoder.decode(c.px, c.w, c.h)

    @Test fun plainBlackOnWhite() {
        val m = matrix(); val c = Canvas(600, 600, white)
        draw(c, m, 60, 60, 12, black, white)
        assertEquals(upi, decode(c))
    }

    @Test fun darkModeInvertedCodeInsideATallScreenshot() {
        // Mirrors a real report: a 921x2000 dark screenshot, faint grid lines, the code about half the width,
        // drawn light-on-dark with a thin light frame around it.
        val m = matrix(); val c = Canvas(921, 2000, black)
        for (i in 0 until 2000 step 55) c.rect(0, i, 921, 1, 0xFF1C1C1C.toInt())
        for (i in 0 until 921 step 55) c.rect(i, 0, 1, 2000, 0xFF1C1C1C.toInt())
        c.rect(200, 560, 520, 6, white)                      // some text-like bars above
        val module = 420 / m.width
        val x = (921 - m.width * module) / 2; val y = 830
        draw(c, m, x, y, module, dark = white, light = black, quiet = 2)
        val pad = 2 * module                                   // thin white frame outside the quiet zone
        c.rect(x - pad - 2, y - pad - 2, m.width * module + 2 * pad + 4, 2, white)
        c.rect(x - pad - 2, y + m.height * module + pad, m.width * module + 2 * pad + 4, 2, white)
        c.rect(x - pad - 2, y - pad - 2, 2, m.height * module + 2 * pad + 4, white)
        c.rect(x + m.width * module + pad, y - pad - 2, 2, m.height * module + 2 * pad + 4, white)
        assertEquals(upi, decode(c))
    }

    @Test fun smallCodeInALargeLightScreenshot() {
        val m = matrix(); val c = Canvas(1080, 2400, 0xFFF4F4F4.toInt())
        c.rect(0, 0, 1080, 180, 0xFF2B5CE6.toInt())            // app bar
        c.rect(80, 300, 700, 40, 0xFF222222.toInt())           // heading
        draw(c, m, 380, 1500, 6, black, white)                 // about a quarter of the width, low on the page
        assertEquals(upi, decode(c))
    }

    @Test fun colouredModules() {
        val m = matrix()
        for (colour in listOf(0xFF5F259F.toInt() /* purple */, 0xFF1A73E8.toInt() /* blue */, 0xFF00897B.toInt() /* teal */, 0xFFD93025.toInt() /* red */)) {
            val c = Canvas(600, 600, white); draw(c, m, 60, 60, 12, colour, white)
            assertEquals("colour ${Integer.toHexString(colour)}", upi, decode(c))
        }
    }

    @Test fun lightModulesOnAColouredBackground() {
        val m = matrix(); val c = Canvas(700, 700, 0xFF5F259F.toInt())
        draw(c, m, 100, 100, 12, dark = white, light = 0xFF5F259F.toInt())
        assertEquals(upi, decode(c))
    }

    @Test fun transparentBackground() {
        // A "download my QR" PNG: black modules, fully transparent everywhere else (ARGB 0).
        val m = matrix(); val c = Canvas(600, 600, 0x00000000)
        draw(c, m, 60, 60, 12, black, 0x00000000)
        assertEquals(upi, decode(c))
    }

    @Test fun dottedDesignerModules() {
        val m = matrix(level = ErrorCorrectionLevel.H); val c = Canvas(900, 900, white)
        draw(c, m, 80, 80, 18, black, white, dotted = true)
        // Finder patterns are normally kept solid in styled codes.
        for ((fx, fy) in listOf(0 to 0, m.width - 7 to 0, 0 to m.height - 7)) {
            c.rect(80 + fx * 18, 80 + fy * 18, 7 * 18, 7 * 18, black); c.rect(80 + (fx + 1) * 18, 80 + (fy + 1) * 18, 5 * 18, 5 * 18, white)
            c.rect(80 + (fx + 2) * 18, 80 + (fy + 2) * 18, 3 * 18, 3 * 18, black)
        }
        assertEquals(upi, decode(c))
    }

    @Test fun logoInTheCentre() {
        val m = matrix(level = ErrorCorrectionLevel.H); val c = Canvas(800, 800, white)
        draw(c, m, 80, 80, 14, black, white)
        val size = m.width * 14
        c.rect(80 + size * 2 / 5, 80 + size * 2 / 5, size / 5, size / 5, 0xFFFF6D00.toInt())
        assertEquals(upi, decode(c))
    }

    @Test fun tinyAndVeryLargeCodes() {
        val m = matrix()
        val tiny = Canvas(m.width * 2 + 16, m.height * 2 + 16, white); draw(tiny, m, 8, 8, 2, black, white)
        assertEquals(upi, decode(tiny))
        val huge = Canvas(2400, 2400, white); draw(huge, m, 200, 200, 2000 / m.width, black, white)
        assertEquals(upi, decode(huge))
    }

    @Test fun lowContrastGreyOnGrey() {
        val m = matrix(); val c = Canvas(600, 600, 0xFFBDBDBD.toInt())
        draw(c, m, 60, 60, 12, 0xFF616161.toInt(), 0xFFBDBDBD.toInt())
        assertEquals(upi, decode(c))
    }

    @Test fun picturesWithoutACodeGiveNullAndBadInputDoesNotThrow() {
        val c = Canvas(900, 1600, 0xFF101010.toInt())
        for (i in 0 until 1600 step 40) c.rect(0, i, 900, 3, 0xFF303030.toInt())
        c.rect(100, 300, 500, 60, white)
        assertNull(decode(c))
        assertNull(QrImageDecoder.decode(IntArray(0), 0, 0))
        assertNull(QrImageDecoder.decode(IntArray(10), 100, 100))
        assertNull(QrImageDecoder.decode(IntArray(9) { black }, 3, 3))
    }

    /**
     * Optional check against a real picture kept OUTSIDE the repository (it may contain personal details):
     * set ADONE_QR_SAMPLE to its path. Skipped when the variable is not set.
     */
    @Test fun aRealSamplePictureWhenProvided() {
        val path = System.getenv("ADONE_QR_SAMPLE")
        assumeTrue("no sample provided", !path.isNullOrBlank() && File(path!!).isFile)
        val img = ImageIO.read(File(path!!))
        val px = IntArray(img.width * img.height)
        img.getRGB(0, 0, img.width, img.height, px, 0, img.width)
        val text = QrImageDecoder.decode(px, img.width, img.height)
        assertEquals("a UPI link should be found in the sample", true, text?.startsWith("upi://", ignoreCase = true))
    }
}
