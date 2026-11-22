package com.adone.app.feature.scanner.data

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.adone.app.core.camera.Images
import com.adone.app.core.database.dao.DocumentFileDao
import com.adone.app.core.database.entity.DocKind
import com.adone.app.core.database.entity.DocumentFile
import com.adone.app.core.di.AppContainer
import com.adone.app.core.files.FileStore
import com.adone.app.core.ocr.TextReader
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.scanner.domain.EdgeDetector
import com.adone.app.feature.scanner.domain.Enhance
import com.adone.app.feature.scanner.domain.PageSize
import com.adone.app.feature.scanner.domain.Pixels
import com.adone.app.feature.scanner.domain.Quad
import com.adone.app.feature.scanner.domain.ScanDocs
import com.adone.app.feature.scanner.domain.ScanMode
import com.adone.app.feature.scanner.domain.ScanOutput
import com.adone.app.feature.scanner.domain.Warp
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** What to do with one captured photo when the document is saved. [quad] is in fractions (0..1) of the photo. */
class PageSpec(val source: File, val quad: Quad, val mode: ScanMode, val turns: Int)

class SaveOptions(val title: String, val output: ScanOutput, val pageSize: PageSize, val quality: Int, val searchable: Boolean)

/** [textFound] is null when text recognition was not requested. */
class SaveResult(val documents: Int, val textFound: Boolean?)

/**
 * Scans live in the shared `documents` table (kind SCAN) with their files in the private documents folder.
 * All image and PDF work happens here, off the main thread, one full-size bitmap at a time.
 */
class ScannerRepository(
    private val dao: DocumentFileDao,
    private val files: FileStore,
    private val context: Context,
) {
    constructor(c: AppContainer) : this(c.db.documentFileDao(), c.fileStore, c.appContext)

    companion object {
        private const val TEMP_PREFIX = "scan-"
        /** Longest side of a saved page. */
        const val OUTPUT_SIDE = 2000
        private const val FULL_LOAD_SIDE = 2400
    }

    fun observeScans(): Flow<List<DocumentFile>> = dao.observeByKind(DocKind.SCAN)

    fun tempDir(): File = files.dir(FileStore.Area.TEMP)
    fun fileOf(doc: DocumentFile): File = files.file(FileStore.Area.DOCUMENTS, doc.fileName)
    private fun newTemp(): File = File(tempDir(), TEMP_PREFIX + UUID.randomUUID() + ".jpg")

    // ── session files ──

    /** Removes photos left behind by a scan that was never saved (app killed mid-session). */
    suspend fun cleanStaleTemp() = withContext(Dispatchers.IO) {
        tempDir().listFiles()?.forEach { f ->
            // Only this tool's own files: the temporary folder is shared with the other tools.
            if (f.isFile && f.name.startsWith(TEMP_PREFIX)) f.delete()
        }
        Unit
    }

    /** Takes over a photo written by the camera view. */
    suspend fun adoptCapture(captured: File): File? = withContext(Dispatchers.IO) {
        val target = newTemp()
        if (captured.renameTo(target)) target else if (captured.exists()) captured else null
    }

    /** Copies a picked image into the temporary folder. Null when it cannot be read as an image. */
    suspend fun importImage(uri: Uri): File? = withContext(Dispatchers.IO) {
        val target = newTemp()
        // Throwable: a crafted picture fails the probe with OutOfMemoryError, which no `catch (Exception)` sees (P2SEC-05).
        val probe = safelyOrNull { if (Images.copyUriTo(context, uri, target)) Images.loadUpright(target, 64) else null }
        if (probe == null) { target.delete(); null } else { probe.recycle(); target }
    }

    suspend fun discard(sources: Collection<File>) = withContext(Dispatchers.IO) { sources.forEach { it.delete() } }

    // ── processing ──

    /** Finds the page corners (fractions of the photo). Null when nothing page-like is visible. */
    suspend fun detectCorners(source: File): Quad? = withContext(Dispatchers.Default) {
        // Any failure (unreadable photo, no memory, a degenerate size) means "no page found": the user sets the corners by hand.
        safelyOrNull {
            val loaded = Images.loadUpright(source, 300) ?: return@safelyOrNull null
            try {
                val f = 200f / maxOf(loaded.width, loaded.height)
                val w = maxOf(8, (loaded.width * f).toInt())
                val h = maxOf(8, (loaded.height * f).toInt())
                val small = Bitmap.createScaledBitmap(loaded, w, h, true)
                val px = IntArray(w * h)
                small.getPixels(px, 0, w, 0, 0, w, h)
                if (small !== loaded) small.recycle()
                EdgeDetector.detect(EdgeDetector.toGray(px), w, h)?.scaled(1.0 / w, 1.0 / h)?.clamped(1.0, 1.0)?.takeIf { it.isConvex() }
            } finally {
                loaded.recycle()
            }
        }
    }

    /** The photo itself at reduced size, for the corner editor. */
    suspend fun loadPhoto(source: File, maxSide: Int = 700): Bitmap? = withContext(Dispatchers.IO) {
        safelyOrNull { Images.loadUpright(source, maxSide) }
    }

    /** Straightened and enhanced page at reduced size: the live preview and the page thumbnails. */
    suspend fun preview(page: PageSpec, maxSide: Int = 900): Bitmap? = withContext(Dispatchers.Default) {
        val job = currentCoroutineContext()[Job]
        try {
            render(page, loadSide = maxOf(300, maxSide * 2 / 3), outSide = maxSide) { job?.isActive == false }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            null // a preview that cannot be made is simply not shown
        }
    }

    /** Photo → corrected page. Holds one bitmap at a time: the photo is released before the result is built. */
    private fun render(page: PageSpec, loadSide: Int, outSide: Int, cancelled: () -> Boolean): Bitmap? {
        val photo = Images.loadUpright(page.source, loadSide) ?: return null
        val sw = photo.width
        val sh = photo.height
        val px = try {
            IntArray(sw * sh).also { photo.getPixels(it, 0, sw, 0, 0, sw, sh) }
        } finally {
            photo.recycle()
        }
        val quad = page.quad.scaled(sw.toDouble(), sh.toDouble())
        val (dw, dh) = Warp.outputSize(quad, outSide)
        val warped = Warp.warp(px, sw, sh, quad, dw, dh, cancelled) ?: return null
        if (cancelled()) return null
        Enhance.apply(warped, dw, dh, page.mode)
        val (out, ow, oh) = Pixels.rotate(warped, dw, dh, page.turns)
        return Bitmap.createBitmap(out, ow, oh, Bitmap.Config.ARGB_8888)
    }

    private fun renderFull(page: PageSpec, cancelled: () -> Boolean): Bitmap? = try {
        render(page, FULL_LOAD_SIDE, OUTPUT_SIDE, cancelled)
    } catch (e: OutOfMemoryError) {
        // A very large photo on a phone that is short of memory: fall back to a smaller working size.
        System.gc()
        render(page, FULL_LOAD_SIDE / 2, OUTPUT_SIDE * 3 / 4, cancelled)
    }

    // ── saving ──

    private class Rendered(val file: File, val width: Int, val height: Int, val text: String)

    /**
     * Processes every page at full size, one after the other, and writes the PDF and/or JPEGs.
     * @throws java.io.IOException or IllegalStateException with a readable message when a page cannot be processed.
     */
    suspend fun save(pages: List<PageSpec>, options: SaveOptions, onProgress: (done: Int, total: Int) -> Unit): SaveResult =
        withContext(Dispatchers.Default) {
            require(pages.isNotEmpty()) { "Nothing to save" }
            val job = currentCoroutineContext()[Job]
            val rendered = ArrayList<Rendered>()
            val created = ArrayList<File>()
            var committed = false
            try {
                pages.forEachIndexed { index, page ->
                    ensureActive()
                    onProgress(index, pages.size)
                    val bitmap = renderFull(page) { job?.isActive == false }
                    ensureActive()
                    if (bitmap == null) throw IllegalStateException("Page ${index + 1} could not be processed")
                    try {
                        val text = if (options.searchable) TextReader.read(bitmap).text else ""
                        val out = newTemp()
                        Images.saveJpeg(bitmap, out, options.quality)
                        rendered += Rendered(out, bitmap.width, bitmap.height, text)
                    } finally {
                        bitmap.recycle()
                    }
                }
                ensureActive()
                onProgress(pages.size, pages.size)
                val title = options.title.trim()
                val rows = ArrayList<DocumentFile>()
                val allText = ScanDocs.joinPageText(rendered.map { it.text })
                if (options.output != ScanOutput.JPEG) {
                    val pdf = files.newFile(FileStore.Area.DOCUMENTS, "pdf")
                    created += pdf
                    writePdf(rendered, pdf, options.pageSize)
                    rows += DocumentFile(
                        title = title, kind = DocKind.SCAN, fileName = pdf.name, mime = "application/pdf",
                        sizeBytes = pdf.length(), pageCount = rendered.size, textContent = allText,
                    )
                }
                if (options.output != ScanOutput.PDF) {
                    rendered.forEachIndexed { i, r ->
                        ensureActive()
                        val jpg = files.newFile(FileStore.Area.DOCUMENTS, "jpg")
                        created += jpg
                        r.file.copyTo(jpg, overwrite = true)
                        rows += DocumentFile(
                            title = if (rendered.size == 1) title else "$title – page ${i + 1}".take(ScanDocs.MAX_TITLE + 12),
                            kind = DocKind.SCAN, fileName = jpg.name, mime = "image/jpeg",
                            sizeBytes = jpg.length(), pageCount = 1, textContent = r.text.trim(),
                        )
                    }
                }
                ensureActive()
                dao.upsertAll(rows)
                committed = true
                SaveResult(rows.size, if (options.searchable) allText.isNotBlank() else null)
            } finally {
                rendered.forEach { it.file.delete() }
                if (!committed) created.forEach { it.delete() }
            }
        }

    /** One JPEG per page, embedded as-is (no second compression), buffered on disk rather than in memory. */
    private fun writePdf(pages: List<Rendered>, target: File, pageSize: PageSize) {
        PDFBoxResourceLoader.init(context)
        PDDocument(MemoryUsageSetting.setupTempFileOnly().setTempDir(context.cacheDir)).use { doc ->
            for (r in pages) {
                val place = ScanDocs.place(r.width, r.height, pageSize)
                val page = PDPage(PDRectangle(place.pageWidth, place.pageHeight))
                doc.addPage(page)
                val image = r.file.inputStream().use { PDImageXObject(doc, it, COSName.DCT_DECODE, r.width, r.height, 8, PDDeviceRGB.INSTANCE) }
                PDPageContentStream(doc, page).use { it.drawImage(image, place.x, place.y, place.width, place.height) }
            }
            doc.save(target)
        }
    }

    // ── library ──

    suspend fun rename(doc: DocumentFile, title: String) = dao.save(doc.copy(title = title.trim()))

    suspend fun delete(doc: DocumentFile) {
        dao.softDelete(doc.id)
        withContext(Dispatchers.IO) { files.delete(FileStore.Area.DOCUMENTS, doc.fileName) }
    }

    fun extensionOf(doc: DocumentFile): String = if (doc.mime == "application/pdf") "pdf" else "jpg"

    /** Explicit user actions only: both copy the file into the short-lived share folder. */
    suspend fun shareIntent(doc: DocumentFile): Intent? = withContext(Dispatchers.IO) {
        runCatching { files.shareIntent(fileOf(doc), ScanDocs.exportName(doc.title, extensionOf(doc)), doc.mime) }.getOrNull()
    }

    suspend fun viewIntent(doc: DocumentFile): Intent? = withContext(Dispatchers.IO) {
        runCatching { files.viewIntent(fileOf(doc), ScanDocs.exportName(doc.title, extensionOf(doc)), doc.mime) }.getOrNull()
    }

    suspend fun export(doc: DocumentFile, target: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.openOutputStream(target)?.use { out -> fileOf(doc).inputStream().use { it.copyTo(out) } } != null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            false
        }
    }

    // ── viewer ──

    /** Opens a saved PDF for page-by-page viewing. Null when the file is missing or unreadable. */
    suspend fun openPdf(doc: DocumentFile): PdfPages? = withContext(Dispatchers.IO) {
        safelyOrNull { PdfPages(fileOf(doc)) }
    }

    suspend fun loadImage(doc: DocumentFile, maxSide: Int = 1600): Bitmap? = withContext(Dispatchers.IO) {
        safelyOrNull { Images.loadUpright(fileOf(doc), maxSide) }
    }
}

/** Renders pages of a PDF with the platform renderer. One page is open at a time; calls are serialised. */
class PdfPages(file: File) {
    private val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = try {
        PdfRenderer(descriptor)
    } catch (e: Throwable) {
        runCatching { descriptor.close() }
        throw e
    }
    private val mutex = Mutex()
    private var closed = false
    val pageCount: Int = renderer.pageCount

    /** Page [index] on a white background, [targetWidth] pixels wide (height capped at 4096). Null on failure. */
    suspend fun render(index: Int, targetWidth: Int): Bitmap? = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (closed || index !in 0 until pageCount) return@withLock null
            try {
                renderer.openPage(index).use { page ->
                    var w = targetWidth.coerceIn(64, 4096)
                    var h = (w.toLong() * page.height / maxOf(1, page.width)).toInt().coerceAtLeast(1)
                    if (h > 4096) { w = (w.toLong() * 4096 / h).toInt().coerceAtLeast(1); h = 4096 }
                    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    try {
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    } catch (e: Throwable) {
                        bitmap.recycle() // a page the renderer rejects must not leak its bitmap
                        throw e
                    }
                    bitmap
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                null
            }
        }
    }

    suspend fun close() = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!closed) {
                closed = true
                runCatching { renderer.close() }
                runCatching { descriptor.close() }
            }
        }
    }
}
