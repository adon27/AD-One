package com.adone.app.feature.scanner.ui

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
import com.adone.app.feature.scanner.data.PageSpec
import com.adone.app.feature.scanner.data.PdfPages
import com.adone.app.feature.scanner.data.SaveOptions
import com.adone.app.feature.scanner.data.ScannerRepository
import com.adone.app.feature.scanner.domain.PageSize
import com.adone.app.feature.scanner.domain.Quad
import com.adone.app.feature.scanner.domain.ScanDocs
import com.adone.app.feature.scanner.domain.ScanMode
import com.adone.app.feature.scanner.domain.ScanOutput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

/** One captured page of the scan in progress. [quad] is in fractions of the photo. */
data class ScanPage(
    val id: String,
    val source: File,
    val quad: Quad,
    val mode: ScanMode,
    val turns: Int,
    /** False when the page edges were not found and the corners are only a starting guess. */
    val detected: Boolean,
    val thumb: Bitmap? = null,
) {
    fun spec() = PageSpec(source, quad, mode, turns)
}

sealed interface ScanScreen {
    data object Library : ScanScreen
    data object Session : ScanScreen
    /** [retakeId]: the page being replaced, or null when adding pages. */
    data class Camera(val retakeId: String?) : ScanScreen
    data object Edit : ScanScreen
    data object Viewer : ScanScreen
}

data class EditState(
    val pageId: String,
    val quad: Quad,
    val mode: ScanMode,
    val turns: Int,
    val enhanceTab: Boolean = false,
    val photo: Bitmap? = null,
    val preview: Bitmap? = null,
    val previewBusy: Boolean = false,
    val detecting: Boolean = false,
)

data class ViewerState(
    val doc: DocumentFile,
    val isPdf: Boolean,
    val pageCount: Int = 1,
    val pageIndex: Int = 0,
    val bitmap: Bitmap? = null,
    val loading: Boolean = true,
    val failed: Boolean = false,
)

data class Busy(val text: String, val done: Int = 0, val total: Int = 0, val cancellable: Boolean = false)

data class SaveFormErrors(val title: String? = null) {
    val ok get() = title == null
}

class ScannerViewModel(private val repo: ScannerRepository) : ViewModel() {
    /** Saved scans, newest first; null while loading. */
    val docs: StateFlow<List<DocumentFile>?> = repo.observeScans().map<List<DocumentFile>, List<DocumentFile>?> { it }.stateInVm(viewModelScope, null)

    var screen by mutableStateOf<ScanScreen>(ScanScreen.Library)
        private set
    var pages by mutableStateOf<List<ScanPage>>(emptyList())
        private set
    var edit by mutableStateOf<EditState?>(null)
        private set
    var viewer by mutableStateOf<ViewerState?>(null)
        private set
    var busy by mutableStateOf<Busy?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
        private set

    /** The look chosen last is the default for the next page. */
    private var defaultMode = ScanMode.DOCUMENT
    private var saveJob: Job? = null
    private var previewJob: Job? = null
    private var viewerJob: Job? = null
    private var pdf: PdfPages? = null
    private val thumbJobs = HashMap<String, Job>()

    val cameraDir: File get() = repo.tempDir()

    init {
        viewModelScope.launch { repo.cleanStaleTemp() }
    }

    fun showNotice(message: String) { notice = message }
    fun noticeShown() { notice = null }

    // ── session ──

    fun startSession() { screen = ScanScreen.Session }
    fun openCamera(retakeId: String? = null) { screen = ScanScreen.Camera(retakeId) }
    fun closeCamera() { screen = ScanScreen.Session }

    fun onCaptured(captured: File, retakeId: String?) {
        viewModelScope.launch {
            val source = repo.adoptCapture(captured)
            if (source == null) { notice = "The photo could not be saved"; return@launch }
            if (retakeId != null && pages.any { it.id == retakeId }) {
                replaceSource(retakeId, source)
                screen = ScanScreen.Session
            } else {
                addPage(source)
            }
        }
    }

    fun importImages(uris: List<Uri>) {
        if (uris.isEmpty() || busy != null) return
        viewModelScope.launch {
            var failed = 0
            try {
                uris.forEachIndexed { i, uri ->
                    busy = Busy("Importing images", i, uris.size)
                    val source = repo.importImage(uri)
                    if (source == null) failed++ else addPage(source)
                }
            } finally {
                busy = null
            }
            if (failed > 0) notice = if (failed == 1) "1 image could not be read" else "$failed images could not be read"
        }
    }

    private suspend fun addPage(source: File) {
        val found = repo.detectCorners(source)
        val page = ScanPage(UUID.randomUUID().toString(), source, found ?: Quad.inset(1.0, 1.0), defaultMode, 0, detected = found != null)
        pages = pages + page
        refreshThumb(page.id)
    }

    private suspend fun replaceSource(pageId: String, source: File) {
        val old = pages.firstOrNull { it.id == pageId } ?: return
        val found = repo.detectCorners(source)
        pages = pages.map { if (it.id == pageId) it.copy(source = source, quad = found ?: Quad.inset(1.0, 1.0), detected = found != null, turns = 0, thumb = null) else it }
        repo.discard(listOf(old.source))
        refreshThumb(pageId)
    }

    private fun refreshThumb(pageId: String) {
        thumbJobs.remove(pageId)?.cancel()
        val page = pages.firstOrNull { it.id == pageId } ?: return
        thumbJobs[pageId] = viewModelScope.launch {
            val bitmap = repo.preview(page.spec(), 480)
            pages = pages.map { if (it.id == pageId && it.spec().sameAs(page.spec())) it.copy(thumb = bitmap) else it }
        }
    }

    private fun PageSpec.sameAs(o: PageSpec) = source == o.source && quad == o.quad && mode == o.mode && turns == o.turns

    fun movePage(from: Int, to: Int) { pages = ScanDocs.move(pages, from, to) }

    fun deletePage(pageId: String) {
        val page = pages.firstOrNull { it.id == pageId } ?: return
        thumbJobs.remove(pageId)?.cancel()
        pages = pages.filterNot { it.id == pageId }
        viewModelScope.launch { repo.discard(listOf(page.source)) }
    }

    /** Throws the scan in progress away and returns to the library. */
    fun discardSession() {
        saveJob?.cancel()
        thumbJobs.values.forEach { it.cancel() }
        thumbJobs.clear()
        val sources = pages.map { it.source }
        pages = emptyList()
        edit = null
        screen = ScanScreen.Library
        viewModelScope.launch { repo.discard(sources) }
    }

    // ── page editor ──

    fun openEdit(pageId: String) {
        val page = pages.firstOrNull { it.id == pageId } ?: return
        edit = EditState(page.id, page.quad, page.mode, page.turns)
        screen = ScanScreen.Edit
        viewModelScope.launch {
            val photo = repo.loadPhoto(page.source)
            edit = edit?.takeIf { it.pageId == pageId }?.copy(photo = photo) ?: edit
            if (photo == null) notice = "The photo could not be opened"
        }
    }

    fun setEditTab(enhance: Boolean) {
        val e = edit ?: return
        edit = e.copy(enhanceTab = enhance)
        if (enhance) schedulePreview()
    }

    fun setQuad(quad: Quad) {
        val e = edit ?: return
        // A dragged corner may not cross the others: the outline must stay a proper four-sided shape.
        if (!quad.isConvex()) return
        edit = e.copy(quad = quad.clamped(1.0, 1.0))
    }

    fun setMode(mode: ScanMode) {
        val e = edit ?: return
        edit = e.copy(mode = mode)
        schedulePreview()
    }

    fun rotateEdit() {
        val e = edit ?: return
        edit = e.copy(turns = (e.turns + 1) % 4)
        schedulePreview()
    }

    fun useWholePhoto() {
        val e = edit ?: return
        edit = e.copy(quad = Quad.rect(0.0, 0.0, 1.0, 1.0))
    }

    fun autoDetect() {
        val e = edit ?: return
        val page = pages.firstOrNull { it.id == e.pageId } ?: return
        if (e.detecting) return
        edit = e.copy(detecting = true)
        viewModelScope.launch {
            val found = repo.detectCorners(page.source)
            val current = edit?.takeIf { it.pageId == page.id } ?: return@launch
            edit = current.copy(detecting = false, quad = found ?: current.quad)
            if (found == null) notice = "Page edges were not found. Drag the corners yourself."
        }
    }

    private fun schedulePreview() {
        previewJob?.cancel()
        val e = edit ?: return
        val page = pages.firstOrNull { it.id == e.pageId } ?: return
        edit = e.copy(previewBusy = true)
        previewJob = viewModelScope.launch {
            delay(120)
            val bitmap = repo.preview(PageSpec(page.source, e.quad, e.mode, e.turns), 900)
            val current = edit?.takeIf { it.pageId == e.pageId } ?: return@launch
            edit = current.copy(preview = bitmap ?: current.preview, previewBusy = false)
        }
    }

    /** Keeps the changes. With [allPages] the chosen look is also applied to every other page. */
    fun applyEdit(allPages: Boolean) {
        val e = edit ?: return
        previewJob?.cancel()
        defaultMode = e.mode
        val changed = ArrayList<String>()
        pages = pages.map { p ->
            when {
                p.id == e.pageId -> p.copy(quad = e.quad, mode = e.mode, turns = e.turns, detected = true).also { if (it.spec().let { s -> !s.sameAs(p.spec()) }) changed += p.id }
                allPages && p.mode != e.mode -> p.copy(mode = e.mode).also { changed += p.id }
                else -> p
            }
        }
        edit = null
        screen = ScanScreen.Session
        changed.forEach { refreshThumb(it) }
    }

    fun cancelEdit() {
        previewJob?.cancel()
        edit = null
        screen = ScanScreen.Session
    }

    // ── saving ──

    fun validateSave(title: String) = SaveFormErrors(title = ScanDocs.titleError(title))

    /** Returns the validation result; starts saving only when valid. */
    fun save(title: String, output: ScanOutput, pageSize: PageSize, quality: Int, searchable: Boolean): SaveFormErrors {
        val errors = validateSave(title)
        if (!errors.ok || pages.isEmpty() || busy != null) return errors
        val specs = pages.map { it.spec() }
        val sources = pages.map { it.source }
        busy = Busy("Processing pages", 0, specs.size, cancellable = true)
        saveJob = viewModelScope.launch {
            try {
                val result = repo.save(specs, SaveOptions(title, output, pageSize, quality.coerceIn(40, 100), searchable)) { done, total ->
                    busy = Busy(if (done >= total) "Writing file" else "Processing page ${done + 1} of $total", done, total, cancellable = true)
                }
                thumbJobs.values.forEach { it.cancel() }
                thumbJobs.clear()
                pages = emptyList()
                screen = ScanScreen.Library
                repo.discard(sources)
                notice = when {
                    result.textFound == false -> "Saved. No text was recognised, so it cannot be searched by content."
                    result.documents == 1 -> "Saved"
                    else -> "Saved ${result.documents} files"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                notice = "Not enough memory to process this scan. Try fewer pages at a time."
            } catch (e: Throwable) {
                notice = e.message?.takeIf { it.startsWith("Page ") && e is IllegalStateException } ?: e.userMessage("The scan could not be saved")
            } finally {
                busy = null
            }
        }
        return errors
    }

    fun cancelSave() {
        if (saveJob?.isActive == true) {
            saveJob?.cancel()
            notice = "Saving cancelled. Your pages are still here."
        }
    }

    // ── library ──

    fun renameError(title: String): String? = ScanDocs.titleError(title)

    /** Returns an error message, or null after starting the rename. */
    fun rename(doc: DocumentFile, title: String): String? {
        val error = renameError(title)
        if (error != null) return error
        viewModelScope.launch { repo.rename(doc, title) }
        return null
    }

    fun delete(doc: DocumentFile) {
        if (viewer?.doc?.id == doc.id) closeViewer()
        viewModelScope.launch { repo.delete(doc) }
    }

    suspend fun shareIntent(doc: DocumentFile): Intent? = repo.shareIntent(doc)
    suspend fun viewIntent(doc: DocumentFile): Intent? = repo.viewIntent(doc)
    fun exportName(doc: DocumentFile): String = ScanDocs.exportName(doc.title, repo.extensionOf(doc))

    fun export(doc: DocumentFile, target: Uri) {
        viewModelScope.launch { notice = if (repo.export(doc, target)) "Exported" else "The file could not be exported" }
    }

    // ── viewer ──

    fun openViewer(doc: DocumentFile) {
        closePdf()
        val isPdf = doc.mime == "application/pdf"
        viewer = ViewerState(doc, isPdf)
        screen = ScanScreen.Viewer
        viewerJob?.cancel()
        viewerJob = viewModelScope.launch {
            if (isPdf) {
                val opened = repo.openPdf(doc)
                if (opened == null || opened.pageCount == 0) {
                    opened?.close()
                    viewer = viewer?.copy(loading = false, failed = true)
                    return@launch
                }
                pdf = opened
                viewer = viewer?.copy(pageCount = opened.pageCount)
                renderViewerPage(0)
            } else {
                val bitmap = repo.loadImage(doc)
                viewer = viewer?.copy(bitmap = bitmap, loading = false, failed = bitmap == null)
            }
        }
    }

    fun showViewerPage(index: Int) {
        val v = viewer ?: return
        if (!v.isPdf || index !in 0 until v.pageCount || index == v.pageIndex) return
        viewerJob?.cancel()
        viewerJob = viewModelScope.launch { renderViewerPage(index) }
    }

    private suspend fun renderViewerPage(index: Int) {
        viewer = viewer?.copy(pageIndex = index, loading = true)
        val bitmap = pdf?.render(index, 1600)
        viewer = viewer?.copy(bitmap = bitmap ?: viewer?.bitmap, loading = false, failed = bitmap == null)
    }

    fun closeViewer() {
        viewerJob?.cancel()
        closePdf()
        viewer = null
        screen = ScanScreen.Library
    }

    private fun closePdf() {
        val p = pdf ?: return
        pdf = null
        // Outlives the ViewModel on purpose: the file handle must be released even when the screen is gone.
        CoroutineScope(Dispatchers.IO).launch { p.close() }
    }

    override fun onCleared() {
        closePdf()
        // An unsaved scan does not survive leaving the tool; its photos are removed.
        val sources = pages.map { it.source }
        if (sources.isNotEmpty()) CoroutineScope(Dispatchers.IO).launch { sources.forEach { it.delete() } }
        super.onCleared()
    }
}
