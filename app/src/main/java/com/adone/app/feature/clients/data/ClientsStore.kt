package com.adone.app.feature.clients.data

import android.content.Context
import com.adone.app.feature.clients.domain.ClientJson
import com.adone.app.feature.clients.domain.ClientRules
import com.adone.app.feature.clients.domain.ClientsData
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
 * Clients and their servers, websites and services: one JSON file, `files/clients/clients.json`
 * (no database table, so no migration). It holds no passwords or keys.
 *
 * Every write goes to a temporary file that is flushed to disk and then renamed over the old one. A file
 * that cannot be read is moved aside as `clients.json.damaged` and the list starts empty; nothing here
 * throws at a caller. "Erase all data" deletes the folder ([FOLDER]) and calls [forget]; a restore that
 * replaces the file calls [forget] too, and open screens load again.
 */
class ClientsStore internal constructor(private val dir: File) {
    private val lock = Mutex()
    private val current = MutableStateFlow<ClientsData?>(null)

    /** Null until the file has been read (see [load]) and again after [forget]. */
    val state: StateFlow<ClientsData?> = current

    private fun read(): ClientsData {
        val f = File(dir, FILE)
        val text = try {
            if (!f.isFile) return ClientsData()
            if (f.length() > MAX_FILE_BYTES) null else f.readText(Charsets.UTF_8)
        } catch (e: Exception) { null } catch (e: OutOfMemoryError) { null }
        val data = text?.let { ClientJson.fromText(it) }
        if (data != null) return data
        try { val aside = File(dir, "$FILE.damaged"); aside.delete(); f.renameTo(aside) } catch (e: Exception) { /* stays where it is */ }
        return ClientsData()
    }

    private fun write(data: ClientsData) {
        dir.mkdirs()
        val tmp = File(dir, "$FILE.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(ClientJson.toText(data).toByteArray(Charsets.UTF_8))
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
    suspend fun load(): ClientsData = withContext(Dispatchers.IO) {
        lock.withLock { current.value ?: read().also { current.value = it } }
    }

    /** Applies [change] and saves. False when the phone could not write the file (nothing changes then). */
    suspend fun update(change: (ClientsData) -> ClientsData): Boolean = withContext(Dispatchers.IO) {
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

    /** Client names, A to Z. Plain strings, so another part of the app can use them without knowing this feature's types. */
    suspend fun clientNames(): List<String> = ClientRules.names(load().clients)

    private fun drop() { current.value = null }

    companion object {
        /** Folder under the app's files directory that holds everything this feature stores. */
        const val FOLDER = "clients"
        private const val FILE = "clients.json"
        private const val MAX_FILE_BYTES = 16L * 1024 * 1024

        @Volatile private var instance: ClientsStore? = null

        fun get(context: Context): ClientsStore = instance ?: synchronized(this) {
            instance ?: ClientsStore(File(context.applicationContext.filesDir, FOLDER)).also { instance = it }
        }

        /** Call after the folder was deleted or replaced from outside (erase, restore) so the file is read again. */
        fun forget(context: Context) { get(context).drop() }
    }
}
