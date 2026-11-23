package com.adone.app.feature.worklog.data

import android.content.Context
import android.net.Uri
import com.adone.app.feature.worklog.domain.WorkData
import com.adone.app.feature.worklog.domain.WorkJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * The work log's storage: one JSON file, `files/worklog/worklog.json` (no database table, so no migration).
 *
 * Every write goes to a temporary file that is flushed to disk and then renamed over the old one, so a crash
 * leaves either the old file or the new one. A file that cannot be read is moved aside as
 * `worklog.json.damaged` and the log starts empty; nothing here throws at a caller.
 * "Erase all data" deletes the folder ([FOLDER]) and calls [forget]; a restore that replaces the file calls
 * [forget] too, and open screens load again.
 */
class WorkStore internal constructor(private val dir: File) {
    private val lock = Mutex()
    private val current = MutableStateFlow<WorkData?>(null)

    /** Null until the file has been read (see [load]) and again after [forget]. */
    val state: StateFlow<WorkData?> = current

    private fun read(): WorkData {
        val f = File(dir, FILE)
        val text = try {
            if (!f.isFile) return WorkData()
            if (f.length() > MAX_FILE_BYTES) null else f.readText(Charsets.UTF_8)
        } catch (e: Exception) { null } catch (e: OutOfMemoryError) { null }
        val data = text?.let { WorkJson.fromText(it) }
        if (data != null) return data
        // Not ours any more, or damaged: keep it for a rescue by hand and start again empty.
        try { val aside = File(dir, "$FILE.damaged"); aside.delete(); f.renameTo(aside) } catch (e: Exception) { /* stays where it is */ }
        return WorkData()
    }

    private fun write(data: WorkData) {
        dir.mkdirs()
        val tmp = File(dir, "$FILE.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(WorkJson.toText(data).toByteArray(Charsets.UTF_8))
            out.flush()
            out.fd.sync()
        }
        try {
            // One atomic step that replaces the old file.
            java.nio.file.Files.move(tmp.toPath(), File(dir, FILE).toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        } catch (e: Exception) {
            tmp.delete()
            throw IOException("Could not save $FILE")
        }
    }

    /** Reads the file once; later calls return what is in memory. */
    suspend fun load(): WorkData = withContext(Dispatchers.IO) {
        lock.withLock { current.value ?: read().also { current.value = it } }
    }

    /** Applies [change] and saves. False when the phone could not write the file (nothing changes then). */
    suspend fun update(change: (WorkData) -> WorkData): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            val before = current.value ?: read()
            val after = change(before)
            if (after == before) { current.value = before; return@withLock true }
            try {
                write(after)
                current.value = after
                true
            } catch (e: Exception) {
                current.value = before
                false
            }
        }
    }

    /** Writes [text] to a place the user picked. False when it could not be written. */
    suspend fun writeTo(context: Context, uri: Uri, text: String, bom: Boolean): Boolean = withContext(Dispatchers.IO) {
        try {
            (context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("no stream")).use { out ->
                if (bom) out.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
                out.write(text.toByteArray(Charsets.UTF_8))
            }
            true
        } catch (e: Exception) {
            false
        } catch (e: OutOfMemoryError) {
            false
        }
    }

    private fun drop() { current.value = null }

    companion object {
        /** Folder under the app's files directory that holds everything this feature stores. */
        const val FOLDER = "worklog"
        private const val FILE = "worklog.json"
        private const val MAX_FILE_BYTES = 16L * 1024 * 1024

        @Volatile private var instance: WorkStore? = null

        fun get(context: Context): WorkStore = instance ?: synchronized(this) {
            instance ?: WorkStore(File(context.applicationContext.filesDir, FOLDER)).also { instance = it }
        }

        /** Call after the folder was deleted or replaced from outside (erase, restore) so the file is read again. */
        fun forget(context: Context) { get(context).drop() }
    }
}
