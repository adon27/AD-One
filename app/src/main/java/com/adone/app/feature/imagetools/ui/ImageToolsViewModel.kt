package com.adone.app.feature.imagetools.ui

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
import com.adone.app.feature.imagetools.data.ImageOp
import com.adone.app.feature.imagetools.data.ImageOutput
import com.adone.app.feature.imagetools.data.ImageSource
import com.adone.app.feature.imagetools.data.ImageToolException
import com.adone.app.feature.imagetools.data.ImageToolsRepository
import com.adone.app.feature.imagetools.domain.Anchor
import com.adone.app.feature.imagetools.domain.BatchPlan
import com.adone.app.feature.imagetools.domain.BatchResize
import com.adone.app.feature.imagetools.domain.CropMath
import com.adone.app.feature.imagetools.domain.CropRatio
import com.adone.app.feature.imagetools.domain.CropRect
import com.adone.app.feature.imagetools.domain.Dimensions
import com.adone.app.feature.imagetools.domain.ImageNaming
import com.adone.app.feature.imagetools.domain.ImageTool
import com.adone.app.feature.imagetools.domain.MetaReport
import com.adone.app.feature.imagetools.domain.OutFormat
import com.adone.app.feature.imagetools.domain.TargetSize
import com.adone.app.feature.imagetools.domain.WatermarkLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Every setting of the single-image tools. Only the fields of the open tool are used. */
data class ImageParams(
    val byPercent: Boolean = false,
    val widthText: String = "",
    val heightText: String = "",
    val percentText: String = "50",
    val keepAspect: Boolean = true,
    val quality: Int = 80,
    val useTarget: Boolean = false,
    val targetKbText: String = "200",
    val format: OutFormat = OutFormat.JPEG,
    val crop: CropRect = CropRect(0.05f, 0.05f, 0.95f, 0.95f),
    val ratio: CropRatio = CropRatio.FREE,
    val turns: Int = 0,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val markText: String = "",
    val anchor: Anchor = Anchor.BOTTOM_RIGHT,
    val markSize: Int = 5,
    val markOpacity: Int = 70,
    val markLight: Boolean = true,
    val brightness: Int = 0,
    val contrast: Int = 0,
    val saturation: Int = 0,
)

/** Field-level validation errors of the tool settings; all null means valid. */
data class ImageFormErrors(val width: String? = null, val height: String? = null, val percent: String? = null, val size: String? = null, val target: String? = null, val text: String? = null) {
    val ok get() = listOf(width, height, percent, size, target, text).all { it == null }
}

data class EditSession(
    val tool: ImageTool,
    val source: ImageSource,
    val params: ImageParams,
    val errors: ImageFormErrors = ImageFormErrors(),
    val before: Bitmap? = null,
    val output: ImageOutput? = null,
    val after: Bitmap? = null,
    val working: Boolean = false,
    val error: String? = null,
    /** Plain-language remark about the result, e.g. that a target size could not be reached. */
    val remark: String? = null,
    val meta: MetaReport? = null,
    val metaAfter: MetaReport? = null,
    val savedId: String? = null,
)

data class BatchSession(
    val sources: List<ImageSource> = emptyList(),
    val results: List<DocumentFile> = emptyList(),
    val error: String? = null,
)

data class ImageBusy(val text: String, val done: Int = 0, val total: Int = 0)

class ImageToolsViewModel(private val repo: ImageToolsRepository) : ViewModel() {
    /** Saved pictures, newest first; null while loading. */
    val saved: StateFlow<List<DocumentFile>?> = repo.observeSaved().map<List<DocumentFile>, List<DocumentFile>?> { it }.stateInVm(viewModelScope, null)

    var edit by mutableStateOf<EditSession?>(null)
        private set
    var batch by mutableStateOf<BatchSession?>(null)
        private set
    var busy by mutableStateOf<ImageBusy?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
        private set

    private var processJob: Job? = null
    private var batchJob: Job? = null

    init {
        viewModelScope.launch { repo.cleanStaleTemp() }
    }

    fun showNotice(message: String) { notice = message }
    fun noticeShown() { notice = null }

    // ── single image ──

    fun openTool(tool: ImageTool, uri: Uri) {
        if (busy != null) return
        closeEdit()
        busy = ImageBusy("Opening picture")
        viewModelScope.launch {
            try {
                val source = repo.import(uri)
                if (source == null) { notice = "This picture could not be opened"; return@launch }
                // Sizes are planned from what will be decoded: very large pictures are reduced on load.
                val (lw, lh) = Dimensions.fitWithin(source.width, source.height, Dimensions.LOAD_MAX_SIDE)
                val params = ImageParams(
                    widthText = lw.toString(), heightText = lh.toString(),
                    format = if (tool == ImageTool.COMPRESS && !source.format.lossy) OutFormat.JPEG else source.format,
                    quality = if (tool == ImageTool.COMPRESS) 75 else 92,
                )
                edit = EditSession(tool, source, params, working = true)
                val before = repo.preview(source.file)
                val meta = if (tool == ImageTool.METADATA) repo.readMetadata(source.file) else null
                edit = edit?.takeIf { it.source === source }?.copy(before = before, meta = meta)
                recompute(delayMs = 0)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // A corrupt or enormous picture fails here, not in the app: drop the half-open tool and say so.
                closeEdit()
                notice = e.userMessage("This picture could not be opened")
            } finally {
                busy = null
            }
        }
    }

    fun closeEdit() {
        processJob?.cancel()
        val e = edit ?: return
        edit = null
        CoroutineScope(Dispatchers.IO).launch { e.source.file.delete(); e.output?.file?.delete() }
    }

    /** Dimensions the decoder will deliver for the open picture. */
    private fun loadedSize(source: ImageSource) = Dimensions.fitWithin(source.width, source.height, Dimensions.LOAD_MAX_SIDE)

    fun update(change: (ImageParams) -> ImageParams) {
        val e = edit ?: return
        edit = e.copy(params = change(e.params), savedId = null)
        recompute()
    }

    /** Typing a width fills in the matching height (and the reverse) while "keep shape" is on. */
    fun setWidth(text: String) = update { p ->
        val e = edit
        val w = text.toIntOrNull()
        if (e != null && p.keepAspect && w != null && w > 0) loadedSize(e.source).let { (sw, sh) -> p.copy(widthText = text, heightText = Dimensions.heightFor(w, sw, sh).toString()) }
        else p.copy(widthText = text)
    }

    fun setHeight(text: String) = update { p ->
        val e = edit
        val h = text.toIntOrNull()
        if (e != null && p.keepAspect && h != null && h > 0) loadedSize(e.source).let { (sw, sh) -> p.copy(heightText = text, widthText = Dimensions.widthFor(h, sw, sh).toString()) }
        else p.copy(heightText = text)
    }

    fun setRatio(ratio: CropRatio) = update { p ->
        val (w, h) = edit?.let { loadedSize(it.source) } ?: (1 to 1)
        p.copy(ratio = ratio, crop = CropMath.initial(w, h, ratio))
    }

    fun dragCropCorner(corner: Int, dx: Float, dy: Float) = update { p ->
        val (w, h) = edit?.let { loadedSize(it.source) } ?: (1 to 1)
        p.copy(crop = CropMath.dragCorner(p.crop, corner, dx, dy, w, h, p.ratio))
    }

    fun moveCrop(dx: Float, dy: Float) = update { it.copy(crop = CropMath.move(it.crop, dx, dy)) }

    private fun validate(e: EditSession): ImageFormErrors {
        val p = e.params
        return when (e.tool) {
            ImageTool.RESIZE -> if (p.byPercent) {
                val percent = Dimensions.percentError(p.percentText)
                val (lw, lh) = loadedSize(e.source)
                ImageFormErrors(percent = percent, size = if (percent == null) Dimensions.byPercent(lw, lh, p.percentText.trim().toInt()).let { (w, h) -> Dimensions.sizeError(w, h) } else null)
            } else {
                val we = Dimensions.sideError(p.widthText, "Width")
                val he = Dimensions.sideError(p.heightText, "Height")
                ImageFormErrors(width = we, height = he, size = if (we == null && he == null) Dimensions.sizeError(p.widthText.trim().toInt(), p.heightText.trim().toInt()) else null)
            }
            ImageTool.COMPRESS -> ImageFormErrors(target = if (p.useTarget) TargetSize.targetKbError(p.targetKbText) else null)
            ImageTool.WATERMARK -> ImageFormErrors(text = WatermarkLayout.textError(p.markText))
            else -> ImageFormErrors()
        }
    }

    private fun opFor(e: EditSession): ImageOp {
        val p = e.params
        return when (e.tool) {
            ImageTool.RESIZE -> {
                val (lw, lh) = loadedSize(e.source)
                if (p.byPercent) Dimensions.byPercent(lw, lh, p.percentText.trim().toInt()).let { (w, h) -> ImageOp.Resize(w, h) }
                else ImageOp.Resize(p.widthText.trim().toInt(), p.heightText.trim().toInt())
            }
            ImageTool.CROP -> ImageOp.Crop(p.crop)
            ImageTool.ROTATE -> ImageOp.Turn(p.turns, p.flipH, p.flipV)
            ImageTool.WATERMARK -> ImageOp.Watermark(p.markText, p.anchor, p.markSize, p.markOpacity, p.markLight)
            ImageTool.ADJUST -> ImageOp.Tone(p.brightness, p.contrast, p.saturation)
            else -> ImageOp.None
        }
    }

    /** Re-runs the tool shortly after the last change; an older run still in progress is cancelled. */
    private fun recompute(delayMs: Long = 350) {
        processJob?.cancel()
        val start = edit ?: return
        val errors = validate(start)
        if (!errors.ok) {
            edit = start.copy(errors = errors, working = false)
            return
        }
        edit = start.copy(errors = errors, working = true, error = null)
        processJob = viewModelScope.launch {
            delay(delayMs)
            val e = edit ?: return@launch
            val p = e.params
            var output: ImageOutput? = null
            try {
                var remark: String? = null
                if (e.tool == ImageTool.COMPRESS && p.useTarget) {
                    val (out, found) = repo.compressToTarget(e.source, p.format, p.targetKbText.trim().toLong() * 1024)
                    output = out
                    remark = if (found.reached) "Quality ${found.quality} is the best that fits."
                    else "Even the lowest quality is ${ImageNaming.formatSize(found.bytes)}, above your target. Resize the picture first to get there."
                } else {
                    // Tools that keep the picture as it is also keep its quality high; Compress and Convert use the slider.
                    val quality = if (e.tool == ImageTool.COMPRESS || e.tool == ImageTool.CONVERT) p.quality else 92
                    output = repo.process(e.source, opFor(e), p.format, quality)
                }
                val after = repo.preview(output.file)
                val metaAfter = if (e.tool == ImageTool.METADATA) repo.readMetadata(output.file) else null
                val current = edit
                if (current == null || current.source !== e.source) {
                    repo.discard(listOf(output.file))
                } else {
                    current.output?.let { repo.discard(listOf(it.file)) }
                    edit = current.copy(output = output, after = after, working = false, remark = remark, metaAfter = metaAfter, error = null)
                }
            } catch (ex: CancellationException) {
                output?.let { o -> CoroutineScope(Dispatchers.IO).launch { o.file.delete() } }
                throw ex
            } catch (ex: ImageToolException) {
                edit = edit?.takeIf { it.source === e.source }?.copy(working = false, error = ex.message) ?: edit
            } catch (ex: Throwable) {
                // Throwable: OutOfMemoryError from a huge picture must end "working", not the app.
                output?.let { o -> if (edit?.output !== o) CoroutineScope(Dispatchers.IO).launch { o.file.delete() } }
                edit = edit?.takeIf { it.source === e.source }?.copy(working = false, error = ex.userMessage("The picture could not be processed.")) ?: edit
            }
        }
    }

    fun defaultTitle(e: EditSession): String = ImageNaming.output(
        e.source.name,
        when (e.tool) {
            ImageTool.RESIZE -> "resized"
            ImageTool.COMPRESS -> "compressed"
            ImageTool.CONVERT -> e.params.format.label
            ImageTool.CROP -> "cropped"
            ImageTool.ROTATE -> "rotated"
            ImageTool.METADATA -> "no metadata"
            ImageTool.WATERMARK -> "watermarked"
            ImageTool.ADJUST -> "adjusted"
            ImageTool.BATCH -> "batch"
        },
    )

    /** The finished result, or null (with a message) while there is none to use. */
    private fun readyOutput(): Pair<EditSession, ImageOutput>? {
        val e = edit ?: return null
        val out = e.output
        if (e.working || out == null || !e.errors.ok || e.error != null) {
            notice = if (e.working) "Still working. Try again in a moment." else "Fix the settings first."
            return null
        }
        return e to out
    }

    fun save() {
        val (e, out) = readyOutput() ?: return
        if (e.savedId != null) { notice = "Already saved"; return }
        viewModelScope.launch {
            try {
                val row = repo.save(out, defaultTitle(e))
                edit = edit?.takeIf { it.output === out }?.copy(savedId = row.id) ?: edit
                notice = "Saved to Saved images"
            } catch (ex: ImageToolException) {
                notice = ex.message
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Throwable) {
                notice = ex.userMessage("The picture could not be saved.")
            }
        }
    }

    suspend fun shareResult(): Intent? {
        val (e, out) = readyOutput() ?: return null
        return repo.shareOutput(out, defaultTitle(e))
    }

    /** Name and MIME type for the export dialog, or null when there is nothing to export yet. */
    fun exportTarget(): Pair<String, OutFormat>? {
        val (e, out) = readyOutput() ?: return null
        return ImageNaming.exportName(defaultTitle(e), out.format.extension) to out.format
    }

    fun exportResult(target: Uri) {
        val out = edit?.output ?: return
        viewModelScope.launch { notice = if (repo.exportFile(out.file, target)) "Exported" else "The picture could not be exported" }
    }

    // ── batch ──

    fun openBatch() {
        closeEdit()
        batch = BatchSession()
    }

    fun closeBatch() {
        batchJob?.cancel()
        busy = null
        val b = batch ?: return
        batch = null
        CoroutineScope(Dispatchers.IO).launch { b.sources.forEach { it.file.delete() } }
    }

    fun addBatchImages(uris: List<Uri>) {
        val b = batch ?: return
        if (uris.isEmpty() || busy != null) return
        val room = ImageNaming.MAX_BATCH - b.sources.size
        val take = uris.take(maxOf(0, room))
        batchJob = viewModelScope.launch {
            val added = ArrayList<ImageSource>()
            var failed = 0
            try {
                take.forEachIndexed { i, uri ->
                    busy = ImageBusy("Reading pictures", i, take.size)
                    val source = repo.import(uri)
                    if (source == null) failed++ else added += source
                }
            } catch (e: CancellationException) {
                repo.discard(added.map { it.file })
                throw e
            } finally {
                busy = null
            }
            val current = batch
            if (current == null) { repo.discard(added.map { it.file }); return@launch }
            val notes = listOfNotNull(
                if (failed > 0) "$failed picture(s) could not be read." else null,
                if (uris.size > take.size) "Only ${ImageNaming.MAX_BATCH} pictures at a time: ${uris.size - take.size} were left out." else null,
            )
            batch = current.copy(sources = current.sources + added, results = emptyList(), error = notes.joinToString(" ").ifEmpty { null })
        }
    }

    fun removeBatchImage(index: Int) {
        val b = batch ?: return
        val source = b.sources.getOrNull(index) ?: return
        batch = b.copy(sources = b.sources - source)
        viewModelScope.launch { repo.discard(listOf(source.file)) }
    }

    /** Returns the error of the size field, or null after starting the run. */
    fun runBatch(plan: BatchPlan): String? {
        val b = batch ?: return null
        plan.valueError?.let { return it }
        if (b.sources.isEmpty()) { batch = b.copy(error = "Choose pictures first."); return null }
        if (plan.resize == BatchResize.NONE && plan.format == null && b.sources.none { it.format.lossy }) {
            batch = b.copy(error = "With these settings nothing would change: PNG pictures have no quality setting. Choose a size or another format.")
            return null
        }
        if (busy != null) return null
        busy = ImageBusy("Processing pictures", 0, b.sources.size)
        batchJob = viewModelScope.launch {
            var failed = 0
            try {
                val rows = repo.batch(b.sources, plan, { done, total -> busy = ImageBusy("Processing pictures", done, total) }) { failed++ }
                batch = batch?.copy(results = rows, error = if (failed > 0) "$failed picture(s) could not be processed and were skipped." else null)
                notice = if (rows.size == 1) "1 picture saved" else "${rows.size} pictures saved"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                batch = batch?.copy(error = e.userMessage("The pictures could not be processed. Storage may be full."))
            } finally {
                busy = null
            }
        }
        return null
    }

    fun cancelBusy() {
        if (batchJob?.isActive == true) {
            batchJob?.cancel()
            busy = null
            notice = "Stopped. Pictures finished so far are in Saved images."
        }
    }

    // ── saved images ──

    fun rename(doc: DocumentFile, title: String): String? {
        val error = ImageNaming.titleError(title)
        if (error != null) return error
        viewModelScope.launch { repo.rename(doc, title) }
        return null
    }

    fun delete(doc: DocumentFile) {
        viewModelScope.launch { repo.delete(doc) }
    }

    suspend fun shareIntent(doc: DocumentFile): Intent? = repo.shareIntent(doc)
    suspend fun viewIntent(doc: DocumentFile): Intent? = repo.viewIntent(doc)
    fun exportName(doc: DocumentFile): String = ImageNaming.exportName(doc.title, repo.extensionOf(doc))
    fun exportSaved(doc: DocumentFile, target: Uri) {
        viewModelScope.launch { notice = if (repo.exportFile(repo.fileOf(doc), target)) "Exported" else "The picture could not be exported" }
    }

    override fun onCleared() {
        closeEdit()
        closeBatch()
        super.onCleared()
    }
}
