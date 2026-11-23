package com.adone.app.feature.runbooks.data

import android.content.Context
import com.adone.app.feature.runbooks.domain.RunbookJson
import com.adone.app.feature.runbooks.domain.RunbooksData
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
 * Runbooks and their run history: one JSON file, `files/runbooks/runbooks.json` (no database table, so no
 * migration).
 *
 * Every write goes to a temporary file that is flushed to disk and then renamed over the old one. A file
 * that cannot be read is moved aside as `runbooks.json.damaged` and the list starts empty; nothing here
 * throws at a caller. "Erase all data" deletes the folder ([FOLDER]) and calls [forget]; a restore that
 * replaces the file calls [forget] too, and open screens load again.
 */
class RunbooksStore internal constructor(private val dir: File) {
    private val lock = Mutex()
    private val current = MutableStateFlow<RunbooksData?>(null)

    /** Null until the file has been read (see [load]) and again after [forget]. */
    val state: StateFlow<RunbooksData?> = current

    private fun read(): RunbooksData {
        val f = File(dir, FILE)
        val text = try {
            if (!f.isFile) return RunbooksData()
            if (f.length() > MAX_FILE_BYTES) null else f.readText(Charsets.UTF_8)
        } catch (e: Exception) { null } catch (e: OutOfMemoryError) { null }
        val data = text?.let { RunbookJson.fromText(it) }
        if (data != null) return data
        try { val aside = File(dir, "$FILE.damaged"); aside.delete(); f.renameTo(aside) } catch (e: Exception) { /* stays where it is */ }
        return RunbooksData()
    }

    private fun write(data: RunbooksData) {
        dir.mkdirs()
        val tmp = File(dir, "$FILE.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(RunbookJson.toText(data).toByteArray(Charsets.UTF_8))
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
    suspend fun load(): RunbooksData = withContext(Dispatchers.IO) {
        lock.withLock { current.value ?: read().also { current.value = it } }
    }

    /** Applies [change] and saves. False when the phone could not write the file (nothing changes then). */
    suspend fun update(change: (RunbooksData) -> RunbooksData): Boolean = withContext(Dispatchers.IO) {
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

    private fun drop() { current.value = null }

    companion object {
        /** Folder under the app's files directory that holds everything this feature stores. */
        const val FOLDER = "runbooks"
        private const val FILE = "runbooks.json"
        private const val MAX_FILE_BYTES = 16L * 1024 * 1024

        @Volatile private var instance: RunbooksStore? = null

        fun get(context: Context): RunbooksStore = instance ?: synchronized(this) {
            instance ?: RunbooksStore(File(context.applicationContext.filesDir, FOLDER)).also { instance = it }
        }

        /** Call after the folder was deleted or replaced from outside (erase, restore) so the file is read again. */
        fun forget(context: Context) { get(context).drop() }
    }
}
