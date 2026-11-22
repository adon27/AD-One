package com.adone.app.feature.imagetools.data

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import com.adone.app.core.camera.Images
import com.adone.app.core.database.dao.DocumentFileDao
import com.adone.app.core.database.entity.DocKind
import com.adone.app.core.database.entity.DocumentFile
import com.adone.app.core.di.AppContainer
import com.adone.app.core.files.FileStore
import com.adone.app.feature.imagetools.domain.Adjust
import com.adone.app.feature.imagetools.domain.Anchor
import com.adone.app.feature.imagetools.domain.BatchPlan
import com.adone.app.feature.imagetools.domain.CropMath
import com.adone.app.feature.imagetools.domain.CropRect
import com.adone.app.feature.imagetools.domain.Dimensions
import com.adone.app.feature.imagetools.domain.ImageNaming
import com.adone.app.feature.imagetools.domain.MetaReport
import com.adone.app.feature.imagetools.domain.Metadata
import com.adone.app.feature.imagetools.domain.OutFormat
import com.adone.app.feature.imagetools.domain.TargetSize
import com.adone.app.feature.imagetools.domain.WatermarkLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/** A picked picture copied into the temporary folder. Width and height are those of the upright image. */
class ImageSource(val file: File, val name: String, val format: OutFormat, val width: Int, val height: Int, val sizeBytes: Long)

/** What to do to the pixels. Compress, Convert and Remove metadata only re-encode, so they use [None]. */
sealed interface ImageOp {
    data object None : ImageOp
    data class Resize(val width: Int, val height: Int) : ImageOp
    data class Crop(val rect: CropRect) : ImageOp
    data class Turn(val quarterTurns: Int, val flipH: Boolean, val flipV: Boolean) : ImageOp
    data class Watermark(val text: String, val anchor: Anchor, val sizePercent: Int, val opacityPercent: Int, val light: Boolean) : ImageOp
    data class Tone(val brightness: Int, val contrast: Int, val saturation: Int) : ImageOp
}

/** A processed picture waiting in the temporary folder until it is saved, shared or exported. */
class ImageOutput(val file: File, val width: Int, val height: Int, val sizeBytes: Long, val format: OutFormat, val quality: Int)

class ImageToolException(message: String) : Exception(message)

/**
 * Image tools on android.graphics. Pictures are decoded at most [Dimensions.LOAD_MAX_SIDE] pixels on the long
 * side, processed off the main thread with the source bitmap released as soon as its replacement exists, and
 * re-encoded without any metadata. Saved results go to the shared `documents` table with kind IMAGE.
 */
class ImageToolsRepository(
    private val dao: DocumentFileDao,
    private val files: FileStore,
    private val context: Context,
) {
    constructor(c: AppContainer) : this(c.db.documentFileDao(), c.fileStore, c.appContext)

    companion object {
        private const val TEMP_PREFIX = "img-"
    }

    fun observeSaved(): Flow<List<DocumentFile>> = dao.observeByKind(DocKind.IMAGE)

    private fun newTemp(ext: String) = File(files.dir(FileStore.Area.TEMP), TEMP_PREFIX + UUID.randomUUID() + "." + ext)
    fun fileOf(doc: DocumentFile): File = files.file(FileStore.Area.DOCUMENTS, doc.fileName)

    suspend fun cleanStaleTemp() = withContext(Dispatchers.IO) {
        files.dir(FileStore.Area.TEMP).listFiles()?.forEach { if (it.isFile && it.name.startsWith(TEMP_PREFIX)) it.delete() }
        Unit
    }

    suspend fun discard(temp: Collection<File>) = withContext(Dispatchers.IO) { temp.forEach { it.delete() } }

    // ── loading ──

    private fun orientationOf(file: File): Int = try {
        ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    } catch (e: Throwable) {
        ExifInterface.ORIENTATION_NORMAL // crafted EXIF data: treat as "not rotated"
    }

    private fun swapsSides(orientation: Int) = orientation == ExifInterface.ORIENTATION_ROTATE_90 || orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
        orientation == ExifInterface.ORIENTATION_TRANSPOSE || orientation == ExifInterface.ORIENTATION_TRANSVERSE

    /** Copies a picked picture into the temporary folder. Null when it cannot be read as an image. */
    suspend fun import(uri: Uri): ImageSource? = withContext(Dispatchers.IO) {
        val target = newTemp("src")
        try {
            if (!Images.copyUriTo(context, uri, target)) return@withContext null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(target.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) { target.delete(); return@withContext null }
            val name = try {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            } catch (e: Exception) {
                null
            }
            val swap = swapsSides(orientationOf(target))
            ImageSource(
                target, ImageNaming.baseName(name), OutFormat.fromMime(bounds.outMimeType),
                if (swap) bounds.outHeight else bounds.outWidth, if (swap) bounds.outWidth else bounds.outHeight, target.length(),
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            target.delete()
            throw e
        } catch (e: Throwable) {
            target.delete() // whatever a broken file provokes, the copy does not stay behind
            null
        }
    }

    /** Decodes upright (EXIF rotation and mirroring applied) with the long side at most [maxSide]. */
    private fun decode(file: File, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply { inSampleSize = Dimensions.sampleToFit(bounds.outWidth, bounds.outHeight, maxSide) }
        val raw = BitmapFactory.decodeFile(file.path, options) ?: return null
        val m = Matrix()
        when (orientationOf(file)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            else -> return raw
        }
        return replace(raw, Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true))
    }

    /** Releases [old] unless the operation returned the very same bitmap. */
    private fun replace(old: Bitmap, new: Bitmap): Bitmap {
        if (new !== old) old.recycle()
        return new
    }

    suspend fun preview(file: File, maxSide: Int = 1200): Bitmap? = withContext(Dispatchers.IO) {
        try { decode(file, maxSide) } catch (e: Throwable) { null } // decode does not suspend, so there is no cancellation to pass on
    }

    // ── processing ──

    private fun transform(bitmap: Bitmap, op: ImageOp): Bitmap = when (op) {
        ImageOp.None -> bitmap
        is ImageOp.Resize -> {
            Dimensions.sizeError(op.width, op.height)?.let { throw ImageToolException(it) }
            if (op.width == bitmap.width && op.height == bitmap.height) bitmap else replace(bitmap, Bitmap.createScaledBitmap(bitmap, op.width, op.height, true))
        }
        is ImageOp.Crop -> {
            val (l, t, w, h) = CropMath.toPixels(op.rect, bitmap.width, bitmap.height).toList()
            replace(bitmap, Bitmap.createBitmap(bitmap, l, t, w, h))
        }
        is ImageOp.Turn -> {
            val m = Matrix()
            m.postRotate(90f * (((op.quarterTurns % 4) + 4) % 4))
            m.postScale(if (op.flipH) -1f else 1f, if (op.flipV) -1f else 1f)
            if (m.isIdentity) bitmap else replace(bitmap, Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true))
        }
        is ImageOp.Tone -> {
            if (Adjust.isIdentity(op.brightness, op.contrast, op.saturation)) bitmap
            else {
                val out = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
                val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                paint.colorFilter = ColorMatrixColorFilter(ColorMatrix(Adjust.matrix(op.brightness, op.contrast, op.saturation)))
                Canvas(out).drawBitmap(bitmap, 0f, 0f, paint)
                replace(bitmap, out)
            }
        }
        is ImageOp.Watermark -> {
            val out = if (bitmap.isMutable && bitmap.config == Bitmap.Config.ARGB_8888) bitmap
            else replace(bitmap, bitmap.copy(Bitmap.Config.ARGB_8888, true) ?: throw ImageToolException("The picture could not be edited."))
            val text = op.text.trim()
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.typeface = Typeface.DEFAULT_BOLD
            paint.textSize = WatermarkLayout.textSize(out.width, out.height, op.sizePercent)
            val alpha = (op.opacityPercent.coerceIn(10, 100) * 255 / 100)
            paint.color = if (op.light) Color.argb(alpha, 255, 255, 255) else Color.argb(alpha, 0, 0, 0)
            // A thin contrasting shadow keeps the text readable on both light and dark areas.
            paint.setShadowLayer(paint.textSize / 12f, 0f, 0f, if (op.light) Color.argb(alpha / 2, 0, 0, 0) else Color.argb(alpha / 2, 255, 255, 255))
            val metrics = paint.fontMetrics
            val (x, y) = WatermarkLayout.position(op.anchor, out.width, out.height, paint.measureText(text), metrics.descent - metrics.ascent)
            Canvas(out).drawText(text, x, y - metrics.ascent, paint)
            out
        }
    }

    private fun encodeTo(bitmap: Bitmap, format: OutFormat, quality: Int, out: java.io.OutputStream) {
        val q = quality.coerceIn(1, 100)
        val ok = when (format) {
            OutFormat.PNG -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            OutFormat.WEBP -> bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, q, out)
            OutFormat.JPEG -> bitmap.compress(Bitmap.CompressFormat.JPEG, q, out)
        }
        if (!ok) throw ImageToolException("The picture could not be written as ${format.label}.")
    }

    /** JPEG has no transparency: see-through areas are put on white instead of turning black. */
    private fun flattenForJpeg(bitmap: Bitmap, format: OutFormat): Bitmap {
        if (format != OutFormat.JPEG || !bitmap.hasAlpha()) return bitmap
        val out = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        Canvas(out).apply { drawColor(Color.WHITE); drawBitmap(bitmap, 0f, 0f, null) }
        return replace(bitmap, out)
    }

    private fun <T> guarded(block: () -> T): T = try {
        block()
    } catch (e: OutOfMemoryError) {
        System.gc()
        throw ImageToolException("Not enough memory for a picture this large. Try a smaller size.")
    } catch (e: ImageToolException) {
        throw e
    } catch (e: java.io.IOException) {
        throw ImageToolException("The picture could not be written. Storage may be full.")
    } catch (e: IllegalArgumentException) {
        throw ImageToolException("The picture could not be processed with these settings.")
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Throwable) {
        // Anything else a corrupt picture provokes in the decoder or encoder (including StackOverflowError).
        throw ImageToolException("The picture is damaged or could not be processed.")
    }

    private fun loadTransformed(source: ImageSource, op: ImageOp, format: OutFormat): Bitmap {
        val loaded = decode(source.file, Dimensions.LOAD_MAX_SIDE) ?: throw ImageToolException("The picture could not be opened.")
        return try {
            flattenForJpeg(transform(loaded, op), format)
        } catch (e: Throwable) {
            loaded.recycle()
            throw e
        }
    }

    /** Applies [op] and encodes the result into a new temporary file. */
    suspend fun process(source: ImageSource, op: ImageOp, format: OutFormat, quality: Int): ImageOutput = withContext(Dispatchers.Default) {
        guarded {
            val bitmap = loadTransformed(source, op, format)
            val target = newTemp(format.extension)
            try {
                ensureActive()
                target.outputStream().use { encodeTo(bitmap, format, quality, it) }
                ensureActive()
                ImageOutput(target, bitmap.width, bitmap.height, target.length(), format, quality)
            } catch (e: Throwable) {
                target.delete()
                throw e
            } finally {
                bitmap.recycle()
            }
        }
    }

    /**
     * Finds the best quality that keeps the file at or below [targetBytes] (binary search, at most 8 encodes
     * of the one decoded bitmap). The result reports whether the target was reached.
     */
    suspend fun compressToTarget(source: ImageSource, format: OutFormat, targetBytes: Long): Pair<ImageOutput, TargetSize.Result> = withContext(Dispatchers.Default) {
        guarded {
            require(format.lossy)
            val bitmap = loadTransformed(source, ImageOp.None, format)
            val target = newTemp(format.extension)
            try {
                val buffer = ByteArrayOutputStream()
                val found = TargetSize.search(targetBytes) { q ->
                    ensureActive()
                    buffer.reset()
                    encodeTo(bitmap, format, q, buffer)
                    buffer.size().toLong()
                }
                buffer.reset()
                encodeTo(bitmap, format, found.quality, buffer)
                target.outputStream().use { buffer.writeTo(it) }
                ImageOutput(target, bitmap.width, bitmap.height, target.length(), format, found.quality) to found
            } catch (e: Throwable) {
                target.delete()
                throw e
            } finally {
                bitmap.recycle()
            }
        }
    }

    // ── metadata ──

    /** The EXIF details present in a file. An unreadable file reports nothing. */
    suspend fun readMetadata(file: File): MetaReport = withContext(Dispatchers.IO) {
        val found = HashMap<String, String?>()
        try {
            val exif = ExifInterface(file.path)
            for ((tag, _) in Metadata.TAGS) {
                val value = exif.getAttribute(tag) ?: continue
                // "Normal orientation" is not information about the photographer.
                if (tag == "Orientation" && (value == "1" || value == "0")) continue
                found[tag] = value
            }
        } catch (e: Throwable) {
            // Unreadable or crafted EXIF: report what was read so far.
        }
        Metadata.report(found)
    }

    // ── saving, sharing, exporting ──

    /** Copies a processed picture into the documents folder and records it. */
    suspend fun save(output: ImageOutput, title: String): DocumentFile = withContext(Dispatchers.IO) {
        val target = files.newFile(FileStore.Area.DOCUMENTS, output.format.extension)
        try {
            output.file.copyTo(target, overwrite = true)
            val row = DocumentFile(title = title.trim().take(ImageNaming.MAX_TITLE), kind = DocKind.IMAGE, fileName = target.name, mime = output.format.mime, sizeBytes = target.length(), pageCount = 1)
            dao.upsert(row)
            row
        } catch (e: kotlinx.coroutines.CancellationException) {
            target.delete()
            throw e
        } catch (e: Throwable) {
            target.delete()
            throw ImageToolException("The picture could not be saved. Storage may be full.")
        }
    }

    suspend fun shareOutput(output: ImageOutput, title: String): Intent? = withContext(Dispatchers.IO) {
        runCatching { files.shareIntent(output.file, ImageNaming.exportName(title, output.format.extension), output.format.mime) }.getOrNull()
    }

    suspend fun exportFile(source: File, target: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.openOutputStream(target)?.use { out -> source.inputStream().use { it.copyTo(out) } } != null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            false
        }
    }

    /**
     * Resize / compress / convert several pictures, one after the other, each saved as its own document.
     * Returns the saved rows; pictures that failed are counted through [onFailed].
     */
    suspend fun batch(sources: List<ImageSource>, plan: BatchPlan, progress: (Int, Int) -> Unit, onFailed: (ImageSource) -> Unit): List<DocumentFile> = withContext(Dispatchers.Default) {
        val rows = ArrayList<DocumentFile>()
        sources.forEachIndexed { i, source ->
            ensureActive()
            progress(i, sources.size)
            var output: ImageOutput? = null
            try {
                // The size is planned from what will actually be decoded (very large pictures are reduced on load).
                val (lw, lh) = Dimensions.fitWithin(source.width, source.height, Dimensions.LOAD_MAX_SIDE)
                val (w, h) = plan.targetSize(lw, lh)
                val format = plan.format ?: source.format
                output = process(source, ImageOp.Resize(w, h), format, plan.quality)
                rows += save(output, ImageNaming.output(source.name, "batch"))
            } catch (e: ImageToolException) {
                onFailed(source)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                onFailed(source) // one bad picture is skipped; the others are still processed
            } finally {
                output?.file?.delete()
            }
        }
        progress(sources.size, sources.size)
        rows
    }

    // ── saved images ──

    suspend fun rename(doc: DocumentFile, title: String) = dao.save(doc.copy(title = title.trim()))

    suspend fun delete(doc: DocumentFile) {
        dao.softDelete(doc.id)
        withContext(Dispatchers.IO) { files.delete(FileStore.Area.DOCUMENTS, doc.fileName) }
    }

    fun extensionOf(doc: DocumentFile): String = when (doc.mime) {
        "image/png" -> "png"
        "image/webp" -> "webp"
        else -> "jpg"
    }

    suspend fun shareIntent(doc: DocumentFile): Intent? = withContext(Dispatchers.IO) {
        runCatching { files.shareIntent(fileOf(doc), ImageNaming.exportName(doc.title, extensionOf(doc)), doc.mime) }.getOrNull()
    }

    suspend fun viewIntent(doc: DocumentFile): Intent? = withContext(Dispatchers.IO) {
        runCatching { files.viewIntent(fileOf(doc), ImageNaming.exportName(doc.title, extensionOf(doc)), doc.mime) }.getOrNull()
    }
}
