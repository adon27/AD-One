package com.adone.app.feature.nettools.data

import android.content.Context
import android.content.Intent
import com.adone.app.core.di.AppContainer
import com.adone.app.core.files.FileStore
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.nettools.domain.HostList
import com.adone.app.feature.nettools.domain.SpeedHistory
import com.adone.app.feature.nettools.domain.SpeedRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.ZoneId

/**
 * Everything the network tools keep on the phone: three small JSON files in `files/nettools/`.
 *  - favourites.json   hosts the user starred (shared by ping, multi-ping, traceroute and the port checker)
 *  - authorised.json   hosts the user confirmed they own or may test (port checker)
 *  - speed_history.json   the last 200 speed test results
 * Nothing here is a record in the database, so it is not part of backups; "Erase all data" should delete the folder.
 */
class NetStore(private val context: Context, private val fileStore: FileStore) {
    constructor(c: AppContainer) : this(c.appContext, c.fileStore)

    private val dir: File get() = File(context.filesDir, DIR).apply { mkdirs() }

    private suspend fun read(name: String): String? = withContext(Dispatchers.IO) {
        lock.withLock {
            safelyOrNull {
                val f = File(dir, name)
                // A file far larger than anything written here was not written here: ignore it rather than load it.
                if (!f.isFile || f.length() > MAX_FILE_BYTES) null else f.readText()
            }
        }
    }

    /** Written to a temporary file first, so a crash half-way never leaves a truncated list behind. */
    private suspend fun write(name: String, text: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            safelyOrNull {
                val tmp = File(dir, "$name.tmp")
                tmp.writeText(text)
                val target = File(dir, name)
                if (!tmp.renameTo(target)) { target.delete(); tmp.renameTo(target) }
            }
        }
        Unit
    }

    suspend fun favourites(): List<String> = read(FAVOURITES)?.let { HostList.decode(it, HostList.MAX_FAVOURITES) } ?: emptyList()
    suspend fun saveFavourites(hosts: List<String>) = write(FAVOURITES, HostList.encode(hosts.take(HostList.MAX_FAVOURITES)))

    suspend fun authorised(): List<String> = read(AUTHORISED)?.let { HostList.decode(it, HostList.MAX_AUTHORISED) } ?: emptyList()
    suspend fun saveAuthorised(hosts: List<String>) = write(AUTHORISED, HostList.encode(hosts.take(HostList.MAX_AUTHORISED)))

    suspend fun history(): List<SpeedRecord> = read(HISTORY)?.let { SpeedHistory.decode(it) } ?: emptyList()
    suspend fun saveHistory(list: List<SpeedRecord>) = write(HISTORY, SpeedHistory.encode(list))

    /** A chooser intent for the history as a CSV file; null when it could not be prepared. Only for an explicit Share tap. */
    suspend fun historyCsvIntent(list: List<SpeedRecord>): Intent? = withContext(Dispatchers.IO) {
        safelyOrNull {
            val file = File(dir, "export.csv")
            file.writeText(SpeedHistory.csv(list, ZoneId.systemDefault()))
            try { fileStore.shareIntent(file, "adone-speed-tests.csv", "text/csv") } finally { file.delete() }
        }
    }

    companion object {
        /** Folder under the app's private files directory. */
        const val DIR = "nettools"
        private const val FAVOURITES = "favourites.json"
        private const val AUTHORISED = "authorised.json"
        private const val HISTORY = "speed_history.json"
        private const val MAX_FILE_BYTES = 1_000_000L

        /** One lock for the process: two screens (or two view models) never interleave a read with a write. */
        private val lock = Mutex()
    }
}
