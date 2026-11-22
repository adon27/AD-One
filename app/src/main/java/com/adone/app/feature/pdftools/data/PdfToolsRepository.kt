package com.adone.app.feature.pdftools.data

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.adone.app.core.camera.Images
import com.adone.app.core.database.dao.DocumentFileDao
import com.adone.app.core.database.entity.DocKind
import com.adone.app.core.database.entity.DocumentFile
import com.adone.app.core.di.AppContainer
import com.adone.app.core.files.FileStore
import com.adone.app.core.util.safelyOrNull
import com.adone.app.core.util.userMessage
import com.adone.app.feature.pdftools.domain.CompressMode
import com.adone.app.feature.pdftools.domain.Corner
import com.adone.app.feature.pdftools.domain.ImageFormat
import com.adone.app.feature.pdftools.domain.NumberStyle
import com.adone.app.feature.pdftools.domain.PagePlan
import com.adone.app.feature.pdftools.domain.PageRanges
import com.adone.app.feature.pdftools.domain.PageRef
import com.adone.app.feature.pdftools.domain.PdfLayout
import com.adone.app.feature.pdftools.domain.PdfNaming
import com.adone.app.feature.pdftools.domain.PdfOptions
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.util.Matrix
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID

/** A picked PDF copied into the temporary folder. [pages] is 0 while [locked] (it cannot be read yet). */
class PdfInput(val file: File, val name: String, val pages: Int, val sizeBytes: Long, val locked: Boolean)

/** A picked picture copied into the temporary folder. */
class ImageInput(val file: File, val name: String)

/** A failure with a message that is safe and useful to show to the user. */
class PdfToolException(message: String) : Exception(message)

typealias Progress = (done: Int, total: Int) -> Unit

/**
 * PDF tools over PDFBox and the platform renderer. Outputs go to the shared `documents` table (kind PDF, or
 * IMAGE for page pictures) with their files in the private documents folder. Everything runs off the main
 * thread, page by page, and removes its partial output when it fails or is cancelled.
 */
class PdfToolsRepository(
    private val dao: DocumentFileDao,
    private val files: FileStore,
    private val context: Context,
) {
    constructor(c: AppContainer) : this(c.db.documentFileDao(), c.fileStore, c.appContext)

    companion object {
        private const val TEMP_PREFIX = "pdf-"
        private const val MAX_INPUT_BYTES = 200L * 1024 * 1024
        /** Page plans, ranges and thumbnail grids are sized by the page count the file states. */
        const val MAX_PAGES = 5_000
        const val MAX_TEXT_CHARS = 500_000
    }

    init {
        PDFBoxResourceLoader.init(context)
    }

    fun observeRecent(): Flow<List<DocumentFile>> = dao.observeByKind(DocKind.PDF)

    private fun memory() = MemoryUsageSetting.setupTempFileOnly().setTempDir(context.cacheDir)
    private fun newTemp(ext: String) = File(files.dir(FileStore.Area.TEMP), TEMP_PREFIX + UUID.randomUUID() + "." + ext)
    private fun newOutput(ext: String = "pdf") = files.newFile(FileStore.Area.DOCUMENTS, ext)
    fun fileOf(doc: DocumentFile): File = files.file(FileStore.Area.DOCUMENTS, doc.fileName)

    // ── inputs ──

    suspend fun cleanStaleTemp() = withContext(Dispatchers.IO) {
        files.dir(FileStore.Area.TEMP).listFiles()?.forEach { if (it.isFile && it.name.startsWith(TEMP_PREFIX)) it.delete() }
        Unit
    }

    suspend fun discard(inputs: Collection<File>) = withContext(Dispatchers.IO) { inputs.forEach { it.delete() } }

    private fun displayName(uri: Uri): String? = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (e: Exception) {
        null
    }

    /**
     * Copies a picked PDF into the temporary folder and checks it.
     * @throws PdfToolException when it is not a PDF, is damaged or is too large.
     */
    suspend fun importPdf(uri: Uri): PdfInput = withContext(Dispatchers.IO) {
        val name = PdfNaming.baseName(displayName(uri))
        val target = newTemp("pdf")
        try {
            if (!Images.copyUriTo(context, uri, target, MAX_INPUT_BYTES)) throw PdfToolException("\"$name\" could not be read, or is larger than 200 MB.")
            val header = ByteArray(1024)
            val n = target.inputStream().use { it.read(header) }
            if (n < 5 || !String(header, 0, n, Charsets.ISO_8859_1).contains("%PDF-")) throw PdfToolException("\"$name\" is not a PDF file.")
            try {
                PDDocument.load(target, memory()).use { doc ->
                    // The count comes straight from the file and later sizes lists and grids: a made-up huge (or negative) one is refused here.
                    val pages = doc.numberOfPages
                    if (pages <= 0) throw PdfToolException("\"$name\" has no pages.")
                    if (pages > MAX_PAGES) throw PdfToolException("\"$name\" has more than $MAX_PAGES pages, which is more than these tools can handle.")
                    PdfInput(target, name, pages, target.length(), locked = false)
                }
            } catch (e: InvalidPasswordException) {
                PdfInput(target, name, 0, target.length(), locked = true)
            } catch (e: PdfToolException) {
                throw e
            } catch (e: OutOfMemoryError) {
                throw PdfToolException("\"$name\" is too large for this phone to open.")
            } catch (e: IOException) {
                throw PdfToolException("\"$name\" is damaged and cannot be opened.")
            } catch (e: RuntimeException) {
                throw PdfToolException("\"$name\" is damaged and cannot be opened.")
            } catch (e: StackOverflowError) {
                // PDFBox parses nested arrays and dictionaries recursively; a crafted file ends up here (P2SEC-05).
                throw PdfToolException("\"$name\" is damaged and cannot be opened.")
            }
        } catch (e: PdfToolException) {
            target.delete()
            throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
            target.delete()
            throw e
        } catch (e: Throwable) {
            // Whatever else a hostile file provokes: the copy is removed and the caller gets a sentence, not a crash.
            target.delete()
            throw PdfToolException(e.userMessage("\"$name\" could not be opened."))
        }
    }

    /** Copies a picked picture into the temporary folder. Null when it cannot be read as an image. */
    suspend fun importImage(uri: Uri): ImageInput? = withContext(Dispatchers.IO) {
        val target = newTemp("img")
        try {
            if (!Images.copyUriTo(context, uri, target)) return@withContext null
            val probe = Images.loadUpright(target, 64)
            if (probe == null) { target.delete(); null } else { probe.recycle(); ImageInput(target, PdfNaming.baseName(displayName(uri))) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            target.delete()
            throw e
        } catch (e: Throwable) {
            target.delete() // corrupt or too large to decode: counted as "could not be read" by the caller
            null
        }
    }

    suspend fun openPages(file: File): PdfPages? = withContext(Dispatchers.IO) {
        safelyOrNull { PdfPages(file) }
    }

    // ── shared plumbing ──

    private fun load(input: File, password: String = ""): PDDocument = try {
        PDDocument.load(input, password, memory())
    } catch (e: InvalidPasswordException) {
        throw PdfToolException(if (password.isEmpty()) "This PDF is password-protected. Use \"Remove password\" first." else "That password is not correct.")
    } catch (e: IOException) {
        throw PdfToolException("The PDF is damaged and cannot be opened.")
    }

    /** Runs [block], translating low-level failures; files registered in the list are deleted unless it completes. */
    private suspend fun <T> work(block: suspend CoroutineScope.(created: MutableList<File>) -> T): T = withContext(Dispatchers.IO) {
        val created = ArrayList<File>()
        var done = false
        try {
            val result = block(created)
            done = true
            result
        } catch (e: PdfToolException) {
            throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: OutOfMemoryError) {
            throw PdfToolException("Not enough memory for this file on this phone. Try a smaller file or a lower setting.")
        } catch (e: IOException) {
            throw PdfToolException("The PDF could not be processed. It may be damaged or use features this tool does not support.")
        } catch (e: RuntimeException) {
            throw PdfToolException("The PDF could not be processed. It may be damaged or use features this tool does not support.")
        } catch (e: StackOverflowError) {
            // PDFBox recurses through nested objects; a crafted or badly broken file overflows the stack (P2SEC-05).
            throw PdfToolException("This PDF is damaged or too complex to process.")
        } catch (e: Throwable) {
            // Any other Error (a class PDFBox expects but this build lacks, a linkage problem): still only this operation fails.
            throw PdfToolException("The PDF could not be processed. It may be damaged or use features this tool does not support.")
        } finally {
            if (!done) created.forEach { it.delete() }
        }
    }

    private fun row(file: File, title: String, pages: Int, mime: String = "application/pdf", kind: String = DocKind.PDF) = DocumentFile(
        title = title.take(PdfNaming.MAX_TITLE), kind = kind, fileName = file.name, mime = mime, sizeBytes = file.length(), pageCount = pages,
    )

    // ── merge / split / organise ──

    suspend fun merge(inputs: List<PdfInput>, title: String, progress: Progress): List<DocumentFile> = work { created ->
        require(inputs.size >= 2)
        val out = newOutput().also { created += it }
        val sources = ArrayList<PDDocument>()
        try {
            PDDocument(memory()).use { dest ->
                val merger = PDFMergerUtility()
                inputs.forEachIndexed { i, input ->
                    ensureActive()
                    progress(i, inputs.size)
                    // Sources stay open until the result is written: pages are shared, not copied, until then.
                    val src = load(input.file).also { sources += it }
                    merger.appendDocument(dest, src)
                }
                ensureActive()
                progress(inputs.size, inputs.size)
                dest.save(out)
            }
        } finally {
            sources.forEach { runCatching { it.close() } }
        }
        listOf(row(out, title, inputs.sumOf { it.pages })).also { dao.upsertAll(it) }
    }

    /** One output per range, or a single output with all ranges when [combine] is set. Ranges are 1-based. */
    suspend fun split(input: PdfInput, ranges: List<IntRange>, combine: Boolean, progress: Progress): List<DocumentFile> = work { created ->
        require(ranges.isNotEmpty())
        val groups: List<Pair<String, List<Int>>> =
            if (combine) listOf(PdfNaming.output(input.name, "pages " + ranges.joinToString(",") { PageRanges.label(it) }) to ranges.flatMap { it.toList() })
            else ranges.mapIndexed { i, r ->
                (if (ranges.size > 1 && ranges.all { it.count() > 0 } && isEveryN(ranges)) PdfNaming.part(input.name, i + 1, ranges.size) else PdfNaming.pages(input.name, r)) to r.toList()
            }
        val rows = ArrayList<DocumentFile>()
        load(input.file).use { src ->
            groups.forEachIndexed { g, (title, pages) ->
                ensureActive()
                progress(g, groups.size)
                val out = newOutput().also { created += it }
                PDDocument(memory()).use { dest ->
                    for (p in pages) {
                        ensureActive()
                        dest.importPage(src.getPage(p - 1))
                    }
                    dest.save(out)
                }
                rows += row(out, title, pages.size)
            }
        }
        progress(groups.size, groups.size)
        dao.upsertAll(rows)
        rows
    }

    /** True when the ranges are consecutive and start at page 1 ("every N pages"), so "part i of n" reads well. */
    private fun isEveryN(ranges: List<IntRange>): Boolean {
        var next = 1
        for (r in ranges) { if (r.first != next) return false; next = r.last + 1 }
        return true
    }

    /** Rotate, delete and reorder in one pass: the page tree is rebuilt in the order of [plan]. */
    suspend fun applyPlan(input: PdfInput, plan: List<PageRef>, title: String): List<DocumentFile> = work { created ->
        PagePlan.error(plan, input.pages)?.let { throw PdfToolException(it) }
        val out = newOutput().also { created += it }
        load(input.file).use { doc ->
            val original = (0 until doc.numberOfPages).map { doc.getPage(it) }
            val uses = plan.groupingBy { it.source }.eachCount()
            if (uses.values.any { it > 1 }) throw PdfToolException("A page cannot appear twice.")
            for (page in original) doc.pages.remove(page)
            for (ref in plan) {
                ensureActive()
                val page = original[ref.source]
                if (ref.rotation != 0) page.rotation = PagePlan.normalize(page.rotation + ref.rotation)
                doc.pages.add(page)
            }
            doc.save(out)
        }
        listOf(row(out, title, plan.size)).also { dao.upsertAll(it) }
    }

    // ── compress ──

    suspend fun compress(input: PdfInput, mode: CompressMode, title: String, progress: Progress): List<DocumentFile> = work { created ->
        val out = newOutput().also { created += it }
        if (mode.rasterises) rasterise(input, mode, out, progress) else recompressImages(input, mode.quality, out, progress)
        if (out.length() >= input.sizeBytes) {
            throw PdfToolException(
                if (mode.rasterises) "This PDF is already smaller than its pages would be as pictures. Nothing was saved."
                else "The pictures in this PDF are already well compressed, so it did not get smaller. Nothing was saved. A stronger setting may help."
            )
        }
        listOf(row(out, title, input.pages)).also { dao.upsertAll(it) }
    }

    /** Every page becomes one JPEG. Text is no longer selectable afterwards; the UI says so. */
    private suspend fun CoroutineScope.rasterise(input: PdfInput, mode: CompressMode, out: File, progress: Progress) {
        ParcelFileDescriptor.open(input.file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { renderer ->
                PDDocument(memory()).use { dest ->
                    for (i in 0 until renderer.pageCount) {
                        ensureActive()
                        progress(i, renderer.pageCount)
                        renderer.openPage(i).use { page ->
                            val pw = page.width.toFloat()
                            val ph = page.height.toFloat()
                            val (w, h) = PdfOptions.renderSize(pw, ph, mode.dpi, 3000)
                            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            try {
                                bitmap.eraseColor(Color.WHITE)
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                val jpeg = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, mode.quality, it) }.toByteArray()
                                val pdPage = PDPage(PDRectangle(pw, ph))
                                dest.addPage(pdPage)
                                val image = PDImageXObject(dest, ByteArrayInputStream(jpeg), COSName.DCT_DECODE, w, h, 8, PDDeviceRGB.INSTANCE)
                                PDPageContentStream(dest, pdPage).use { it.drawImage(image, 0f, 0f, pw, ph) }
                            } finally {
                                bitmap.recycle()
                            }
                        }
                    }
                    dest.save(out)
                }
            }
        }
    }

    /**
     * Re-encodes the photos placed directly on pages as JPEG when that makes them smaller. Images with
     * transparency, masks or 1-bit depth are left alone, and so is everything that is not a picture.
     */
    private suspend fun CoroutineScope.recompressImages(input: PdfInput, quality: Int, out: File, progress: Progress) {
        load(input.file).use { doc ->
            val seen = HashSet<Any>()
            val total = doc.numberOfPages
            for (i in 0 until total) {
                ensureActive()
                progress(i, total)
                val resources = doc.getPage(i).resources ?: continue
                for (name in resources.xObjectNames.toList()) {
                    if (!resources.isImageXObject(name)) continue
                    try {
                        val image = resources.getXObject(name) as? PDImageXObject ?: continue
                        if (!seen.add(image.cosObject)) continue
                        if (image.isStencil || image.bitsPerComponent < 8 || image.width.toLong() * image.height < 40_000) continue
                        if (image.softMask != null || image.mask != null || image.colorKeyMask != null) continue
                        if (image.width.toLong() * image.height > 24_000_000) continue
                        val bitmap = image.image ?: continue
                        try {
                            val replacement = JPEGFactory.createFromImage(doc, bitmap, quality / 100f)
                            if (replacement.cosObject.length < image.cosObject.length) resources.put(name, replacement)
                        } finally {
                            bitmap.recycle()
                        }
                    } catch (e: IOException) {
                        // An image this library cannot decode stays exactly as it was.
                    } catch (e: RuntimeException) {
                    } catch (e: OutOfMemoryError) {
                        // One picture too large to decode is skipped; the rest of the file is still compressed.
                    } catch (e: StackOverflowError) {
                    }
                }
            }
            doc.save(out)
        }
    }

    // ── images ↔ PDF ──

    suspend fun imagesToPdf(images: List<ImageInput>, fitToImage: Boolean, quality: Int, title: String, progress: Progress): List<DocumentFile> = work { created ->
        require(images.isNotEmpty())
        val out = newOutput().also { created += it }
        PDDocument(memory()).use { dest ->
            images.forEachIndexed { i, input ->
                ensureActive()
                progress(i, images.size)
                val bitmap = Images.loadUpright(input.file, 1500) ?: throw PdfToolException("\"${input.name}\" could not be read as a picture.")
                val w = bitmap.width
                val h = bitmap.height
                val jpeg = try {
                    ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(30, 100), it) }.toByteArray()
                } finally {
                    bitmap.recycle()
                }
                val place = PdfLayout.place(w, h, fitToImage)
                val page = PDPage(PDRectangle(place.pageWidth, place.pageHeight))
                dest.addPage(page)
                val image = PDImageXObject(dest, ByteArrayInputStream(jpeg), COSName.DCT_DECODE, w, h, 8, PDDeviceRGB.INSTANCE)
                PDPageContentStream(dest, page).use { it.drawImage(image, place.x, place.y, place.width, place.height) }
            }
            dest.save(out)
        }
        progress(images.size, images.size)
        listOf(row(out, title, images.size)).also { dao.upsertAll(it) }
    }

    /** One picture per page in [pages] (1-based). Saved as documents of kind IMAGE. */
    suspend fun pdfToImages(input: PdfInput, pages: List<Int>, format: ImageFormat, dpi: Int, progress: Progress): List<DocumentFile> = work { created ->
        val rows = ArrayList<DocumentFile>()
        ParcelFileDescriptor.open(input.file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { renderer ->
                pages.forEachIndexed { n, pageNumber ->
                    ensureActive()
                    progress(n, pages.size)
                    if (pageNumber !in 1..renderer.pageCount) return@forEachIndexed
                    renderer.openPage(pageNumber - 1).use { page ->
                        val (w, h) = PdfOptions.renderSize(page.width.toFloat(), page.height.toFloat(), dpi)
                        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        try {
                            bitmap.eraseColor(Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                            val out = newOutput(format.extension).also { created += it }
                            out.outputStream().use {
                                bitmap.compress(if (format == ImageFormat.PNG) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, it)
                            }
                            rows += row(out, PdfNaming.pageImage(input.name, pageNumber), 1, format.mime, DocKind.IMAGE)
                        } finally {
                            bitmap.recycle()
                        }
                    }
                }
            }
        }
        if (rows.isEmpty()) throw PdfToolException("No pages were converted.")
        progress(pages.size, pages.size)
        dao.upsertAll(rows)
        rows
    }

    // ── passwords ──

    suspend fun protect(input: PdfInput, password: String, title: String): List<DocumentFile> = work { created ->
        val out = newOutput().also { created += it }
        load(input.file).use { doc ->
            val policy = StandardProtectionPolicy(password, password, AccessPermission())
            policy.encryptionKeyLength = 256
            policy.isPreferAES = true
            doc.protect(policy)
            doc.save(out)
        }
        // Prove the result really is locked before telling the user it is.
        val opensWithoutPassword = try {
            PDDocument.load(out, memory()).use { true }
        } catch (e: InvalidPasswordException) {
            false
        }
        if (opensWithoutPassword) throw PdfToolException("The PDF could not be protected.")
        PDDocument.load(out, password, memory()).close()
        listOf(row(out, title, input.pages)).also { dao.upsertAll(it) }
    }

    suspend fun unlock(input: PdfInput, password: String, title: String): List<DocumentFile> = work { created ->
        val out = newOutput().also { created += it }
        val pages = load(input.file, password).use { doc ->
            doc.isAllSecurityToBeRemoved = true
            doc.save(out)
            doc.numberOfPages
        }
        listOf(row(out, title, pages)).also { dao.upsertAll(it) }
    }

    // ── stamping ──

    suspend fun pageNumbers(input: PdfInput, style: NumberStyle, corner: Corner, start: Int, title: String, progress: Progress): List<DocumentFile> = work { created ->
        val out = newOutput().also { created += it }
        load(input.file).use { doc ->
            val font = PDType1Font.HELVETICA
            val size = PdfLayout.NUMBER_FONT
            val total = doc.numberOfPages
            for (i in 0 until total) {
                ensureActive()
                progress(i, total)
                val page = doc.getPage(i)
                val box = page.cropBox
                val frame = PdfLayout.visualFrame(page.rotation, box.lowerLeftX, box.lowerLeftY, box.width, box.height)
                val text = style.format(start + i, start + total - 1)
                val (x, y) = PdfLayout.numberPosition(corner, frame.width, frame.height, font.getStringWidth(text) / 1000f * size, size)
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    val m = frame.matrix
                    cs.transform(Matrix(m[0], m[1], m[2], m[3], m[4], m[5]))
                    cs.beginText()
                    cs.setFont(font, size)
                    cs.setNonStrokingColor(0f, 0f, 0f)
                    cs.newLineAtOffset(x, y)
                    cs.showText(text)
                    cs.endText()
                }
            }
            doc.save(out)
        }
        listOf(row(out, title, input.pages)).also { dao.upsertAll(it) }
    }

    /** Light grey, 25 % opaque text along the diagonal of every page, drawn over the content. */
    suspend fun watermark(input: PdfInput, text: String, title: String, progress: Progress): List<DocumentFile> = work { created ->
        val out = newOutput().also { created += it }
        val mark = text.trim()
        load(input.file).use { doc ->
            val font = PDType1Font.HELVETICA_BOLD
            val unit = font.getStringWidth(mark) / 1000f
            val total = doc.numberOfPages
            for (i in 0 until total) {
                ensureActive()
                progress(i, total)
                val page = doc.getPage(i)
                val box = page.cropBox
                val frame = PdfLayout.visualFrame(page.rotation, box.lowerLeftX, box.lowerLeftY, box.width, box.height)
                val size = PdfLayout.watermarkFontSize(frame.width, frame.height, unit)
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    val state = PDExtendedGraphicsState()
                    state.nonStrokingAlphaConstant = 0.25f
                    cs.setGraphicsStateParameters(state)
                    val m = frame.matrix
                    cs.transform(Matrix(m[0], m[1], m[2], m[3], m[4], m[5]))
                    cs.beginText()
                    cs.setFont(font, size)
                    cs.setNonStrokingColor(0.45f, 0.45f, 0.45f)
                    val placement = Matrix.getRotateInstance(PdfLayout.diagonalAngle(frame.width, frame.height), frame.width / 2f, frame.height / 2f)
                    placement.translate(-unit * size / 2f, -size * 0.35f)
                    cs.setTextMatrix(placement)
                    cs.showText(mark)
                    cs.endText()
                }
            }
            doc.save(out)
        }
        listOf(row(out, title, input.pages)).also { dao.upsertAll(it) }
    }

    // ── text ──

    /** Text of the whole document, page by page. Empty when the PDF holds only pictures (a scan). */
    suspend fun extractText(input: PdfInput, progress: Progress): String = work {
        val sb = StringBuilder()
        load(input.file).use { doc ->
            val stripper = PDFTextStripper()
            val total = doc.numberOfPages
            for (i in 1..total) {
                ensureActive()
                progress(i - 1, total)
                stripper.startPage = i
                stripper.endPage = i
                // A page whose content stream is broken reads as empty instead of failing the whole document.
                val text = try { stripper.getText(doc).trim() } catch (e: IOException) { "" } catch (e: RuntimeException) { "" } catch (e: StackOverflowError) { "" }
                if (text.isNotEmpty()) {
                    if (total > 1) sb.append("— Page ").append(i).append(" —\n")
                    sb.append(text).append("\n\n")
                }
                if (sb.length > MAX_TEXT_CHARS) { sb.setLength(MAX_TEXT_CHARS); sb.append("\n… (cut here: the text is very long)"); break }
            }
        }
        sb.toString().trim()
    }

    // ── recent outputs ──

    suspend fun rename(doc: DocumentFile, title: String) = dao.save(doc.copy(title = title.trim()))

    suspend fun delete(doc: DocumentFile) {
        dao.softDelete(doc.id)
        withContext(Dispatchers.IO) { files.delete(FileStore.Area.DOCUMENTS, doc.fileName) }
    }

    fun extensionOf(doc: DocumentFile): String = when (doc.mime) {
        "application/pdf" -> "pdf"
        "image/png" -> "png"
        else -> "jpg"
    }

    suspend fun shareIntent(doc: DocumentFile): Intent? = withContext(Dispatchers.IO) {
        runCatching { files.shareIntent(fileOf(doc), PdfNaming.exportName(doc.title, extensionOf(doc)), doc.mime) }.getOrNull()
    }

    suspend fun viewIntent(doc: DocumentFile): Intent? = withContext(Dispatchers.IO) {
        runCatching { files.viewIntent(fileOf(doc), PdfNaming.exportName(doc.title, extensionOf(doc)), doc.mime) }.getOrNull()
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
}

/** Renders page thumbnails with the platform renderer. One page is open at a time; calls are serialised. */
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

    suspend fun render(index: Int, targetWidth: Int): Bitmap? = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (closed || index !in 0 until pageCount) return@withLock null
            try {
                renderer.openPage(index).use { page ->
                    val w = targetWidth.coerceIn(48, 1200)
                    val h = (w.toLong() * page.height / maxOf(1, page.width)).coerceIn(1L, 2400L).toInt()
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
                null // a page that cannot be drawn shows as an empty thumbnail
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
