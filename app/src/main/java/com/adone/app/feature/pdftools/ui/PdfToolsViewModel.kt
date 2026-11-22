package com.adone.app.feature.pdftools.ui

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.DocumentFile
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.userMessage
import com.adone.app.feature.pdftools.data.ImageInput
import com.adone.app.feature.pdftools.data.PdfInput
import com.adone.app.feature.pdftools.data.PdfPages
import com.adone.app.feature.pdftools.data.PdfToolException
import com.adone.app.feature.pdftools.data.PdfToolsRepository
import com.adone.app.feature.pdftools.data.Progress
import com.adone.app.feature.pdftools.domain.CompressMode
import com.adone.app.feature.pdftools.domain.Corner
import com.adone.app.feature.pdftools.domain.ImageFormat
import com.adone.app.feature.pdftools.domain.NumberStyle
import com.adone.app.feature.pdftools.domain.PagePlan
import com.adone.app.feature.pdftools.domain.PageRanges
import com.adone.app.feature.pdftools.domain.PageRef
import com.adone.app.feature.pdftools.domain.PdfNaming
import com.adone.app.feature.pdftools.domain.PdfOptions
import com.adone.app.feature.pdftools.domain.PdfTool
import com.adone.app.feature.pdftools.domain.RangeResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

data class PdfBusy(val text: String, val done: Int = 0, val total: Int = 0)

/** Everything about the tool that is open. Inputs are files in the temporary folder, removed when the tool closes. */
data class ToolSession(
    val tool: PdfTool,
    val inputs: List<PdfInput> = emptyList(),
    val images: List<ImageInput> = emptyList(),
    /** Page order / rotation being built for Rotate, Delete and Reorder. */
    val plan: List<PageRef> = emptyList(),
    /** Selected positions in [plan] (or selected pages when splitting by picking). */
    val selected: Set<Int> = emptySet(),
    val results: List<DocumentFile> = emptyList(),
    /** Result of "Extract text"; null until it has run. */
    val text: String? = null,
    val error: String? = null,
) {
    val input: PdfInput? get() = inputs.firstOrNull()
}

/** Field-level validation errors of the tool options; all null means valid. */
data class PdfFormErrors(val ranges: String? = null, val every: String? = null, val password: String? = null, val confirm: String? = null, val text: String? = null, val start: String? = null, val pages: String? = null) {
    val ok get() = listOf(ranges, every, password, confirm, text, start, pages).all { it == null }
}

class PdfToolsViewModel(private val repo: PdfToolsRepository) : ViewModel() {
    /** Outputs of earlier runs, newest first; null while loading. */
    val recent: StateFlow<List<DocumentFile>?> = repo.observeRecent().map<List<DocumentFile>, List<DocumentFile>?> { it }.stateInVm(viewModelScope, null)

    var session by mutableStateOf<ToolSession?>(null)
        private set
    var busy by mutableStateOf<PdfBusy?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
        private set

    private var job: Job? = null
    private var pages: PdfPages? = null
    private val thumbs = LinkedHashMap<Int, Bitmap>()

    init {
        viewModelScope.launch { repo.cleanStaleTemp() }
    }

    fun showNotice(message: String) { notice = message }
    fun noticeShown() { notice = null }

    // ── opening and closing a tool ──

    fun open(tool: PdfTool) {
        closeTool()
        session = ToolSession(tool)
    }

    fun closeTool() {
        job?.cancel()
        busy = null
        val s = session
        session = null
        closePages()
        if (s != null) {
            val temp = s.inputs.map { it.file } + s.images.map { it.file }
            if (temp.isNotEmpty()) CoroutineScope(Dispatchers.IO).launch { temp.forEach { it.delete() } }
        }
    }

    private fun closePages() {
        val p = pages
        pages = null
        thumbs.clear()
        if (p != null) CoroutineScope(Dispatchers.IO).launch { p.close() }
    }

    fun cancel() {
        if (job?.isActive == true) {
            job?.cancel()
            busy = null
            notice = "Cancelled. Nothing was saved."
        }
    }

    // ── inputs ──

    /** Adds picked PDFs. Single-input tools replace the current file. */
    fun addPdfs(uris: List<Uri>) {
        val s = session ?: return
        if (uris.isEmpty() || busy != null) return
        job = viewModelScope.launch {
            val added = ArrayList<PdfInput>()
            var problem: String? = null
            try {
                uris.forEachIndexed { i, uri ->
                    busy = PdfBusy("Reading file", i, uris.size)
                    try {
                        val input = repo.importPdf(uri)
                        when {
                            input.locked && s.tool != PdfTool.UNLOCK -> {
                                repo.discard(listOf(input.file))
                                problem = "\"${input.name}\" is password-protected. Use \"Remove password\" first."
                            }
                            !input.locked && s.tool == PdfTool.UNLOCK -> {
                                repo.discard(listOf(input.file))
                                problem = "\"${input.name}\" has no password, so there is nothing to remove."
                            }
                            else -> added += input
                        }
                    } catch (e: PdfToolException) {
                        problem = e.message
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        problem = e.userMessage("That file could not be opened.")
                    }
                }
            } catch (e: CancellationException) {
                repo.discard(added.map { it.file })
                throw e
            } finally {
                busy = null
            }
            val current = session?.takeIf { it.tool == s.tool }
            if (current == null) { repo.discard(added.map { it.file }); return@launch }
            if (added.isNotEmpty()) {
                if (s.tool.multiInput) {
                    session = current.copy(inputs = current.inputs + added, results = emptyList(), error = problem)
                } else {
                    repo.discard(current.inputs.map { it.file })
                    closePages()
                    val input = added.first()
                    repo.discard(added.drop(1).map { it.file })
                    session = current.copy(inputs = listOf(input), plan = PagePlan.initial(input.pages), selected = emptySet(), results = emptyList(), text = null, error = problem)
                    if (!input.locked) pages = repo.openPages(input.file)
                }
            } else {
                session = current.copy(error = problem)
            }
        }
    }

    fun addImages(uris: List<Uri>) {
        val s = session ?: return
        if (uris.isEmpty() || busy != null) return
        job = viewModelScope.launch {
            val added = ArrayList<ImageInput>()
            var failed = 0
            try {
                uris.forEachIndexed { i, uri ->
                    busy = PdfBusy("Reading picture", i, uris.size)
                    val image = repo.importImage(uri)
                    if (image == null) failed++ else added += image
                }
            } catch (e: CancellationException) {
                repo.discard(added.map { it.file })
                throw e
            } finally {
                busy = null
            }
            val current = session?.takeIf { it.tool == s.tool }
            if (current == null) { repo.discard(added.map { it.file }); return@launch }
            session = current.copy(
                images = current.images + added, results = emptyList(),
                error = if (failed > 0) "$failed picture(s) could not be read and were skipped." else null,
            )
        }
    }

    fun moveInput(from: Int, to: Int) {
        val s = session ?: return
        if (s.tool.imageInput) {
            if (from !in s.images.indices || to !in s.images.indices) return
            session = s.copy(images = s.images.toMutableList().also { it.add(to, it.removeAt(from)) })
        } else {
            if (from !in s.inputs.indices || to !in s.inputs.indices) return
            session = s.copy(inputs = s.inputs.toMutableList().also { it.add(to, it.removeAt(from)) })
        }
    }

    fun removeInput(index: Int) {
        val s = session ?: return
        if (s.tool.imageInput) {
            val image = s.images.getOrNull(index) ?: return
            session = s.copy(images = s.images - image)
            viewModelScope.launch { repo.discard(listOf(image.file)) }
        } else {
            val input = s.inputs.getOrNull(index) ?: return
            session = s.copy(inputs = s.inputs - input)
            viewModelScope.launch { repo.discard(listOf(input.file)) }
        }
    }

    // ── page selection ──

    fun toggle(position: Int) {
        val s = session ?: return
        session = s.copy(selected = if (position in s.selected) s.selected - position else s.selected + position)
    }

    fun selectAll(all: Boolean) {
        val s = session ?: return
        session = s.copy(selected = if (all) s.plan.indices.toSet() else emptySet())
    }

    /** Rotates the selected pages, or every page when none is selected. */
    fun rotateSelected(degrees: Int) {
        val s = session ?: return
        session = s.copy(plan = PagePlan.rotate(s.plan, s.selected.ifEmpty { s.plan.indices.toSet() }, degrees))
    }

    fun movePage(from: Int, to: Int) {
        val s = session ?: return
        session = s.copy(plan = PagePlan.move(s.plan, from, to))
    }

    fun resetPlan() {
        val s = session ?: return
        session = s.copy(plan = PagePlan.initial(s.input?.pages ?: 0), selected = emptySet())
    }

    /** Thumbnail of source page [index] (0-based). A small cache keeps scrolling smooth without holding many bitmaps. */
    suspend fun thumb(index: Int): Bitmap? {
        thumbs[index]?.let { return it }
        val bitmap = pages?.render(index, 220) ?: return null
        thumbs[index] = bitmap
        if (thumbs.size > 60) thumbs.remove(thumbs.keys.first())
        return bitmap
    }

    // ── running tools ──

    private fun run(text: String, action: suspend (PdfInput?, Progress) -> List<DocumentFile>) {
        val s = session ?: return
        if (busy != null) return
        busy = PdfBusy(text)
        job = viewModelScope.launch {
            try {
                val rows = action(s.input) { done, total -> busy = PdfBusy(text, done, total) }
                session = session?.takeIf { it.tool == s.tool }?.copy(results = rows, error = null)
                notice = if (rows.size == 1) "Saved to Recent" else "${rows.size} files saved"
            } catch (e: CancellationException) {
                throw e
            } catch (e: PdfToolException) {
                session = session?.takeIf { it.tool == s.tool }?.copy(error = e.message)
            } catch (e: Throwable) {
                session = session?.takeIf { it.tool == s.tool }?.copy(error = e.userMessage("Something went wrong. Nothing was saved."))
            } finally {
                busy = null
            }
        }
    }

    private fun needInput(): PdfInput? = session?.input.also { if (it == null) session = session?.copy(error = "Choose a PDF first.") }

    fun runMerge() {
        val s = session ?: return
        if (s.inputs.size < 2) { session = s.copy(error = "Choose at least two PDFs to merge."); return }
        run("Merging") { _, progress -> repo.merge(s.inputs, PdfNaming.output(s.inputs.first().name, "merged"), progress) }
    }

    fun runSplitRanges(text: String, combine: Boolean): PdfFormErrors {
        val input = needInput() ?: return PdfFormErrors()
        return when (val parsed = PageRanges.parse(text, input.pages)) {
            is RangeResult.Error -> PdfFormErrors(ranges = parsed.message)
            is RangeResult.Ok -> PdfFormErrors().also { run("Splitting") { _, progress -> repo.split(input, parsed.ranges, combine, progress) } }
        }
    }

    fun runSplitEvery(text: String): PdfFormErrors {
        val input = needInput() ?: return PdfFormErrors()
        val error = PageRanges.everyNError(text, input.pages)
        if (error != null) return PdfFormErrors(every = error)
        val ranges = PageRanges.everyN(input.pages, text.trim().toInt())
        run("Splitting") { _, progress -> repo.split(input, ranges, false, progress) }
        return PdfFormErrors()
    }

    fun runExtractSelected() {
        val s = session ?: return
        val input = needInput() ?: return
        if (s.selected.isEmpty()) { session = s.copy(error = "Tap the pages you want to take out."); return }
        val pages = s.selected.sorted().map { it + 1 }
        run("Extracting pages") { _, progress -> repo.split(input, pages.map { it..it }, true, progress) }
    }

    /** Applies the page plan (rotate / reorder). For Delete the selected pages are removed first. */
    fun runPlan() {
        val s = session ?: return
        val input = needInput() ?: return
        val plan = if (s.tool == PdfTool.DELETE) PagePlan.delete(s.plan, s.selected) else s.plan
        if (s.tool == PdfTool.DELETE && s.selected.isEmpty()) { session = s.copy(error = "Tap the pages you want to delete."); return }
        PagePlan.error(plan, input.pages)?.let { session = s.copy(error = it); return }
        val suffix = when (s.tool) {
            PdfTool.DELETE -> "pages removed"
            PdfTool.REORDER -> "reordered"
            else -> "rotated"
        }
        run("Writing pages") { _, _ -> repo.applyPlan(input, plan, PdfNaming.output(input.name, suffix)) }
    }

    fun runCompress(mode: CompressMode) {
        val input = needInput() ?: return
        run("Compressing") { _, progress -> repo.compress(input, mode, PdfNaming.output(input.name, "compressed"), progress) }
    }

    fun runImagesToPdf(fitToImage: Boolean, quality: Int) {
        val s = session ?: return
        if (s.images.isEmpty()) { session = s.copy(error = "Choose at least one picture."); return }
        run("Building PDF") { _, progress -> repo.imagesToPdf(s.images, fitToImage, quality, PdfNaming.output(s.images.first().name, "images"), progress) }
    }

    fun runPdfToImages(rangeText: String, format: ImageFormat, dpi: Int): PdfFormErrors {
        val input = needInput() ?: return PdfFormErrors()
        val pages = if (rangeText.isBlank()) (1..input.pages).toList() else when (val parsed = PageRanges.parse(rangeText, input.pages)) {
            is RangeResult.Error -> return PdfFormErrors(pages = parsed.message)
            is RangeResult.Ok -> parsed.pages.distinct()
        }
        if (pages.size > 100) return PdfFormErrors(pages = "At most 100 pages at a time (you chose ${pages.size}). Enter a range.")
        run("Rendering pages") { _, progress -> repo.pdfToImages(input, pages, format, dpi, progress) }
        return PdfFormErrors()
    }

    fun runProtect(password: String, confirm: String): PdfFormErrors {
        val input = needInput() ?: return PdfFormErrors()
        val errors = PdfFormErrors(password = PdfOptions.passwordError(password), confirm = PdfOptions.confirmError(password, confirm))
        if (errors.ok) run("Encrypting") { _, _ -> repo.protect(input, password, PdfNaming.output(input.name, "protected")) }
        return errors
    }

    fun runUnlock(password: String): PdfFormErrors {
        val input = needInput() ?: return PdfFormErrors()
        if (password.isEmpty()) return PdfFormErrors(password = "Enter the password of this PDF")
        run("Removing password") { _, _ -> repo.unlock(input, password, PdfNaming.output(input.name, "unlocked")) }
        return PdfFormErrors()
    }

    fun runPageNumbers(style: NumberStyle, corner: Corner, start: String): PdfFormErrors {
        val input = needInput() ?: return PdfFormErrors()
        val error = PdfOptions.startNumberError(start)
        if (error != null) return PdfFormErrors(start = error)
        run("Numbering pages") { _, progress -> repo.pageNumbers(input, style, corner, start.trim().toInt(), PdfNaming.output(input.name, "numbered"), progress) }
        return PdfFormErrors()
    }

    fun runWatermark(text: String): PdfFormErrors {
        val input = needInput() ?: return PdfFormErrors()
        val error = PdfOptions.watermarkError(text)
        if (error != null) return PdfFormErrors(text = error)
        run("Adding watermark") { _, progress -> repo.watermark(input, text, PdfNaming.output(input.name, "watermarked"), progress) }
        return PdfFormErrors()
    }

    fun runExtractText() {
        val s = session ?: return
        val input = needInput() ?: return
        if (busy != null) return
        busy = PdfBusy("Reading text")
        job = viewModelScope.launch {
            try {
                val text = repo.extractText(input) { done, total -> busy = PdfBusy("Reading text", done, total) }
                session = session?.takeIf { it.tool == s.tool }?.copy(text = text, error = null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: PdfToolException) {
                session = session?.takeIf { it.tool == s.tool }?.copy(error = e.message)
            } catch (e: Throwable) {
                session = session?.takeIf { it.tool == s.tool }?.copy(error = e.userMessage("The text could not be read."))
            } finally {
                busy = null
            }
        }
    }

    // ── recent outputs ──

    fun renameError(title: String): String? = PdfNaming.titleError(title)

    fun rename(doc: DocumentFile, title: String): String? {
        val error = renameError(title)
        if (error != null) return error
        viewModelScope.launch { repo.rename(doc, title) }
        return null
    }

    fun delete(doc: DocumentFile) {
        session?.let { s -> if (s.results.any { it.id == doc.id }) session = s.copy(results = s.results.filterNot { it.id == doc.id }) }
        viewModelScope.launch { repo.delete(doc) }
    }

    suspend fun shareIntent(doc: DocumentFile): Intent? = repo.shareIntent(doc)
    suspend fun viewIntent(doc: DocumentFile): Intent? = repo.viewIntent(doc)
    fun exportName(doc: DocumentFile): String = PdfNaming.exportName(doc.title, repo.extensionOf(doc))
    fun export(doc: DocumentFile, target: Uri) {
        viewModelScope.launch { notice = if (repo.export(doc, target)) "Exported" else "The file could not be exported" }
    }

    override fun onCleared() {
        closeTool()
        super.onCleared()
    }
}
