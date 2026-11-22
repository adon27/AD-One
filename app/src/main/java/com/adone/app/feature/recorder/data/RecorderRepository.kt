package com.adone.app.feature.recorder.data

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.adone.app.core.database.dao.RecordingDao
import com.adone.app.core.database.entity.Recording
import com.adone.app.core.di.AppContainer
import com.adone.app.core.files.FileStore
import com.adone.app.core.util.Dates
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.recorder.domain.RecFormat
import com.adone.app.feature.recorder.domain.RecMath
import com.adone.app.feature.recorder.domain.RecNames
import com.adone.app.feature.recorder.domain.WavHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile

class RecorderRepository(
    private val dao: RecordingDao,
    private val files: FileStore,
    private val context: Context,
) {
    constructor(c: AppContainer) : this(c.db.recordingDao(), c.fileStore, c.appContext)

    fun observeAll(): Flow<List<Recording>> = dao.observeAll()

    fun freeBytes(): Long = files.dir(FileStore.Area.RECORDINGS).usableSpace

    /** The audio file of [rec], or null when it is missing from storage. */
    fun fileOf(rec: Recording): File? =
        runCatching { files.file(FileStore.Area.RECORDINGS, rec.fileName) }.getOrNull()?.takeIf { it.isFile }

    suspend fun save(rec: Recording) = dao.save(rec)

    /** Deletes the row and its audio file. */
    suspend fun delete(rec: Recording) {
        dao.softDelete(rec.id)
        withContext(Dispatchers.IO) { files.delete(FileStore.Area.RECORDINGS, rec.fileName) }
    }

    /** Copies the recording into the short-lived share folder and returns the chooser intent. */
    suspend fun shareIntent(rec: Recording): Intent? = withContext(Dispatchers.IO) {
        val file = fileOf(rec) ?: return@withContext null
        runCatching { files.shareIntent(file, RecNames.exportName(rec.title, rec.format), RecFormat.mime(rec.format)) }.getOrNull()
    }

    /** Writes the recording to a document the user picked. Returns false when it could not be written. */
    suspend fun exportTo(rec: Recording, target: Uri): Boolean = withContext(Dispatchers.IO) {
        val file = fileOf(rec) ?: return@withContext false
        try {
            context.contentResolver.openOutputStream(target)?.use { out -> file.inputStream().use { it.copyTo(out) } } != null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            false
        }
    }

    /**
     * Files left behind when the app was killed in the middle of a recording have no database row.
     * A WAV file is repaired (its header sizes are rewritten from the file length) and added to the library;
     * an AAC file is added when the system can read it. Anything else is unplayable and is removed.
     * Call only while no recording is in progress.
     */
    suspend fun adoptOrphans(): Int = withContext(Dispatchers.IO) {
        val live = dao.liveFileNames().toSet()
        var adopted = 0
        files.dir(FileStore.Area.RECORDINGS).listFiles()?.filter { it.isFile && it.name !in live }?.forEach { f ->
            // Each file on its own: one that the media stack chokes on must not stop the others from being recovered.
            safelyOrNull {
                val row = when (f.extension.lowercase()) {
                    "wav" -> repairWav(f)
                    "m4a" -> readAac(f)
                    else -> null
                }
                if (row == null) f.delete() else { dao.save(row); adopted++ }
            }
        }
        adopted
    }

    private fun title(f: File) = RecNames.defaultTitle(Dates.formatDateTime(f.lastModified())) .let { "Recovered · $it".take(RecNames.MAX_TITLE) }

    private fun repairWav(f: File): Recording? = try {
        RandomAccessFile(f, "rw").use { raf ->
            val head = ByteArray(WavHeader.SIZE)
            if (raf.length() <= WavHeader.SIZE || raf.read(head) != WavHeader.SIZE) return null
            val info = WavHeader.parse(head) ?: return null
            val frame = info.channels * info.bitsPerSample / 8
            val data = (raf.length() - WavHeader.SIZE) / frame * frame
            if (data <= 0) return null
            raf.seek(0)
            raf.write(WavHeader.build(info.sampleRate, info.channels, info.bitsPerSample, data))
            Recording(
                title = title(f), fileName = f.name, format = RecFormat.WAV, sampleRate = info.sampleRate, channels = info.channels,
                durationMs = RecMath.pcmDurationMs(data, info.sampleRate, info.channels, info.bitsPerSample), sizeBytes = f.length(),
            )
        }
    } catch (e: Throwable) { // a header with zero channels or bits divides by zero; anything else is equally "not a WAV"
        null
    }

    private fun readAac(f: File): Recording? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(f.absolutePath)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return null
            if (duration <= 0) return null
            val extractor = android.media.MediaExtractor()
            val (rate, channels) = try {
                extractor.setDataSource(f.absolutePath)
                val format = extractor.getTrackFormat(0)
                format.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE) to format.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT)
            } finally {
                extractor.release()
            }
            Recording(title = title(f), fileName = f.name, format = RecFormat.AAC, sampleRate = rate, channels = channels, durationMs = duration, sizeBytes = f.length())
        } catch (e: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }
}
