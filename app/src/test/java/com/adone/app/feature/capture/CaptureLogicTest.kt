package com.adone.app.feature.capture

import com.adone.app.feature.capture.domain.CaptureAmounts
import com.adone.app.feature.capture.domain.CaptureLimits
import com.adone.app.feature.capture.domain.CaptureLines
import com.adone.app.feature.capture.domain.Destination
import com.adone.app.feature.capture.domain.DueChoice
import com.adone.app.feature.capture.domain.FileSniffer
import com.adone.app.feature.capture.domain.QuickKind
import com.adone.app.feature.capture.domain.ShareClassifier
import com.adone.app.feature.capture.domain.SharedKind
import com.adone.app.feature.capture.domain.SharedText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureLogicTest {
    private val send = ShareClassifier.ACTION_SEND
    private val multi = ShareClassifier.ACTION_SEND_MULTIPLE

    // ── Classifying a share ──

    @Test fun plainTextIsText() {
        val c = ShareClassifier.classify(send, "text/plain", "  Buy milk and eggs  ", null, emptyList())
        assertEquals(SharedKind.TEXT, c.kind)
        assertEquals("Buy milk and eggs", c.text)
        assertEquals(listOf(Destination.NOTE, Destination.TASK, Destination.INBOX, Destination.SNIPPET), ShareClassifier.destinations(c))
    }

    @Test fun aLoneAddressIsALink() {
        val c = ShareClassifier.classify(send, "text/plain", "https://www.example.com/a?b=1", "Example page", emptyList())
        assertEquals(SharedKind.LINK, c.kind)
        assertEquals("Example page", c.subject)
        assertEquals("Link to example.com", ShareClassifier.describe(c))
    }

    @Test fun textWithAnAddressInsideIsText() {
        assertEquals(SharedKind.TEXT, ShareClassifier.classify(send, "text/plain", "Look at https://example.com now", null, emptyList()).kind)
    }

    @Test fun snippetIsNotOfferedWhenTheToolIsMissing() {
        val c = ShareClassifier.classify(send, "text/plain", "hello", null, emptyList())
        assertFalse(Destination.SNIPPET in ShareClassifier.destinations(c, snippets = false))
    }

    @Test fun onePictureCanBeAReceiptOrADocument() {
        val c = ShareClassifier.classify(send, "image/jpeg", null, null, listOf("image/jpeg"))
        assertEquals(SharedKind.IMAGE, c.kind)
        assertEquals(1, c.files.size)
        assertEquals(listOf(Destination.RECEIPT, Destination.DOCUMENT), ShareClassifier.destinations(c))
        assertEquals("1 picture", ShareClassifier.describe(c))
    }

    @Test fun aPdfIsADocumentOnly() {
        val c = ShareClassifier.classify(send, "application/pdf", null, null, listOf("application/pdf"))
        assertEquals(SharedKind.PDF, c.kind)
        assertEquals(listOf(Destination.DOCUMENT), ShareClassifier.destinations(c))
        assertEquals("1 PDF", ShareClassifier.describe(c))
    }

    @Test fun theShareTypeIsUsedWhenTheProviderDoesNotSay() {
        assertEquals(SharedKind.IMAGE, ShareClassifier.classify(send, "image/*", null, null, listOf(null)).kind)
        assertEquals(SharedKind.PDF, ShareClassifier.classify(send, "application/pdf", null, null, listOf("application/octet-stream")).kind)
        assertEquals(SharedKind.IMAGE, ShareClassifier.classify(send, "IMAGE/PNG; charset=x", null, null, listOf("*/*")).kind)
    }

    @Test fun severalPicturesAndPdfsTogether() {
        val c = ShareClassifier.classify(multi, "*/*", null, null, listOf("image/png", "application/pdf", "video/mp4", "image/webp"))
        assertEquals(listOf(0, 1, 3), c.files.map { it.index })
        assertEquals(1, c.skipped)
        // A PDF among them: receipts are for pictures only.
        assertEquals(listOf(Destination.DOCUMENT), ShareClassifier.destinations(c))
        assertEquals("2 pictures and 1 PDF (1 other file left out)", ShareClassifier.describe(c))
    }

    @Test fun severalPicturesCanAllBeReceipts() {
        val c = ShareClassifier.classify(multi, "image/*", null, null, listOf("image/jpeg", "image/jpeg", "image/png"))
        assertEquals(3, c.files.size)
        assertTrue(Destination.RECEIPT in ShareClassifier.destinations(c))
    }

    @Test fun moreFilesThanTheLimitAreLeftOut() {
        val c = ShareClassifier.classify(multi, "image/*", null, null, List(25) { "image/jpeg" })
        assertEquals(ShareClassifier.MAX_FILES, c.files.size)
        assertEquals(25 - ShareClassifier.MAX_FILES, c.skipped)
    }

    @Test fun aPictureWithACaptionIsAPicture() {
        val c = ShareClassifier.classify(send, "image/jpeg", "Lunch bill", null, listOf("image/jpeg"))
        assertEquals(SharedKind.IMAGE, c.kind)
        assertEquals("Lunch bill", c.text)
    }

    @Test fun aTextShareWithAPreviewPictureIsText() {
        assertEquals(SharedKind.TEXT, ShareClassifier.classify(send, "text/plain", "An article", null, listOf("image/png")).kind)
    }

    @Test fun aSingleTextFileIsTextStillToBeRead() {
        val c = ShareClassifier.classify(send, "text/plain", null, null, listOf("text/plain"))
        assertEquals(SharedKind.TEXT, c.kind)
        assertTrue(c.textInFile)
        assertEquals("A text file", ShareClassifier.describe(c))
    }

    @Test fun unsupportedShares() {
        assertEquals(SharedKind.UNSUPPORTED, ShareClassifier.classify(send, "video/mp4", null, null, listOf("video/mp4")).kind)
        assertEquals(SharedKind.UNSUPPORTED, ShareClassifier.classify(send, "image/svg+xml", null, null, listOf("image/svg+xml")).kind)
        assertEquals(SharedKind.UNSUPPORTED, ShareClassifier.classify(send, "text/plain", "   ", null, emptyList()).kind)
        assertEquals(SharedKind.UNSUPPORTED, ShareClassifier.classify(send, null, null, null, emptyList()).kind)
        assertEquals(SharedKind.UNSUPPORTED, ShareClassifier.classify("android.intent.action.VIEW", "text/plain", "hello", null, emptyList()).kind)
        assertEquals(SharedKind.UNSUPPORTED, ShareClassifier.classify(null, "text/plain", "hello", null, emptyList()).kind)
        assertEquals(SharedKind.UNSUPPORTED, ShareClassifier.classify(multi, "text/plain", null, null, listOf("text/plain", "text/plain")).kind)
        assertTrue(ShareClassifier.destinations(ShareClassifier.classify(send, "video/mp4", null, null, listOf("video/mp4"))).isEmpty())
    }

    @Test fun veryLongTextIsCut() {
        val c = ShareClassifier.classify(send, "text/plain", "a".repeat(200_000), "s".repeat(5_000), emptyList())
        assertEquals(ShareClassifier.MAX_TEXT, c.text.length)
        assertEquals(CaptureLimits.NOTE_TITLE, c.subject.length)
    }

    // ── Titles and links ──

    @Test fun titleIsTheSubjectWhenThereIsOne() {
        assertEquals("Page title", SharedText.title("https://example.com/x", "  Page\n title ", 100))
    }

    @Test fun titleOfALinkIsItsSite() {
        assertEquals("example.com", SharedText.title("https://www.Example.com:8443/path?q=1", "", 100))
    }

    @Test fun titleIsTheFirstLine() {
        assertEquals("Shopping list", SharedText.title("\n\n  Shopping   list \nmilk\neggs", "", 100))
    }

    @Test fun longTitlesAreCutAtAWord() {
        val t = SharedText.title("The quick brown fox jumps over the lazy dog again and again", "", 20)
        assertEquals("The quick brown fox…", t)
        assertTrue(t.length <= 20)
        assertEquals("The quick…", SharedText.shorten("The quick brown fox", 12))
        assertEquals("aaaaaaaaa…", SharedText.title("a".repeat(50), "", 10))
        assertEquals("short", SharedText.shorten("short", 5))
    }

    @Test fun emptyTextStillGetsATitle() {
        assertEquals(SharedText.FALLBACK_TITLE, SharedText.title("   \n ", "", 100))
    }

    @Test fun links() {
        assertTrue(SharedText.isLink(" http://example.com "))
        assertFalse(SharedText.isLink("example.com"))
        assertFalse(SharedText.isLink("https://"))
        assertFalse(SharedText.isLink("https://a.com https://b.com"))
        assertFalse(SharedText.isLink("javascript:alert(1)"))
        assertEquals("https://example.com/a", SharedText.firstUrl("See (https://example.com/a)."))
        assertNull(SharedText.firstUrl("no address here"))
        assertEquals("example.com", SharedText.host("https://user:pw@example.com/x"))
        assertNull(SharedText.host("ftp://example.com"))
    }

    @Test fun taskNotesAreLeftEmptyWhenTheTitleSaysItAll() {
        assertEquals("", SharedText.remainder("Call  the bank", "Call the bank", 2000))
        assertEquals("Call the bank\nabout the card", SharedText.remainder("Call the bank\nabout the card", "Call the bank", 2000))
    }

    // ── Amounts ──

    @Test fun amounts() {
        assertEquals(25000L, CaptureAmounts.parse("250"))
        assertEquals(125050L, CaptureAmounts.parse("1,250.50"))
        assertEquals(9900L, CaptureAmounts.parse("₹ 99"))
        assertEquals(4000L, CaptureAmounts.parse("Rs. 40"))
        assertEquals(1250L, CaptureAmounts.parse("12,50"))
        assertNull(CaptureAmounts.parse("0"))
        assertNull(CaptureAmounts.parse(""))
        assertNull(CaptureAmounts.parse("-5"))
        assertNull(CaptureAmounts.parse("12.345"))
        assertNull(CaptureAmounts.parse("1e9"))
        assertNull(CaptureAmounts.parse("99999999999999999999"))
        assertNull(CaptureAmounts.parse("abc"))
    }

    @Test fun amountMessages() {
        assertEquals("Enter the amount", CaptureAmounts.error(" "))
        assertEquals("The amount must be greater than zero", CaptureAmounts.error("0.00"))
        assertEquals("Enter a valid amount, e.g. 1250.50", CaptureAmounts.error("1.2.3"))
        assertNull(CaptureAmounts.error("45.5"))
    }

    // ── Quick capture ──

    @Test fun kinds() {
        assertEquals(QuickKind.TASK, QuickKind.of("task"))
        assertEquals(QuickKind.EXPENSE, QuickKind.of(" Expense "))
        assertEquals(QuickKind.NOTE, QuickKind.of("NOTE"))
        assertEquals(QuickKind.VOICE, QuickKind.of("voice"))
        assertNull(QuickKind.of(null))
        assertNull(QuickKind.of(""))
        assertNull(QuickKind.of("journal"))
        assertEquals("com.adone.app.action.QUICK_CAPTURE", QuickKind.ACTION)
        assertEquals("kind", QuickKind.EXTRA_KIND)
    }

    @Test fun dueDates() {
        assertNull(DueChoice.NONE.day(20_000))
        assertEquals(20_000L, DueChoice.TODAY.day(20_000))
        assertEquals(20_001L, DueChoice.TOMORROW.day(20_000))
    }

    // ── Files ──

    @Test fun pdfIsRecognisedByItsContent() {
        assertTrue(FileSniffer.isPdf("%PDF-1.7\n".toByteArray()))
        assertTrue(FileSniffer.isPdf(("\n\n junk " + "%PDF-1.4").toByteArray()))
        assertFalse(FileSniffer.isPdf(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())))
        assertFalse(FileSniffer.isPdf(ByteArray(0)))
        assertFalse(FileSniffer.isPdf("%PDF".toByteArray()))
        // Only the bytes that were really read count.
        assertFalse(FileSniffer.isPdf("%PDF-1.7".toByteArray(), length = 3))
        // The marker beyond the first kilobyte does not make a file a PDF.
        assertFalse(FileSniffer.isPdf(ByteArray(2000) + "%PDF-1.7".toByteArray()))
    }

    @Test fun titlesFromFileNames() {
        assertEquals("Electricity bill March", FileSniffer.titleFromName("Electricity_bill  March.pdf"))
        assertEquals("passwd", FileSniffer.titleFromName("../../etc/passwd"))
        assertEquals("", FileSniffer.titleFromName(null))
        assertEquals("", FileSniffer.titleFromName(".jpg"))
        assertEquals(CaptureLimits.DOC_TITLE, FileSniffer.titleFromName("x".repeat(500) + ".png").length)
    }

    @Test fun confirmationLines() {
        assertEquals("Saved to Notes: Shopping list", CaptureLines.saved(Destination.NOTE, "Shopping\nlist"))
        assertEquals("Saved 1 file to Documents.", CaptureLines.files(Destination.DOCUMENT, 1, 0))
        assertEquals("Saved 2 receipts to Receipts. 1 file could not be saved.", CaptureLines.files(Destination.RECEIPT, 2, 1))
    }
}
