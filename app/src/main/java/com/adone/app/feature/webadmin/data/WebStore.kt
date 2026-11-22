package com.adone.app.feature.webadmin.data

import android.content.Context
import com.adone.app.feature.webadmin.domain.AlertEvent
import com.adone.app.feature.webadmin.domain.PageVersion
import com.adone.app.feature.webadmin.domain.Site
import com.adone.app.feature.webadmin.domain.SiteData
import com.adone.app.feature.webadmin.domain.WebJson
import com.adone.app.feature.webadmin.domain.WebSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * The feature's storage: small JSON files under `files/webadmin/` (no database table, so no migration).
 *
 *   sites.json            the list of sites
 *   settings.json         PageSpeed key, hosts the owner confirmed he may test
 *   alerts.json           the security alerts feed (newest 300)
 *   site_<id>.json        one site's state, last 500 checks and incidents
 *   pages_<key>.json      last 5 text versions of a page (change detection)
 *   shots/                screenshots (PNG), last 3 per site and width
 *
 * Every write goes to a temporary file that is flushed to disk and then renamed over the old one, so a
 * crash or power cut leaves either the old file or the new one, never half of each. One process-wide lock
 * serialises reads and writes: the screen and the background worker use the same instance.
 * "Erase all data" only has to delete the folder ([FOLDER]) and call [WebStore.forget].
 */
class WebStore private constructor(private val dir: File) {
    private val lock = Mutex()

    private fun file(name: String) = File(dir, name)

    private fun readText(name: String): String = try {
        val f = file(name)
        // A file far larger than anything this feature writes is not ours any more: treat it as empty.
        if (!f.isFile || f.length() > MAX_FILE_BYTES) "" else f.readText(Charsets.UTF_8)
    } catch (e: Exception) {
        ""
    } catch (e: OutOfMemoryError) {
        ""
    }

    private fun writeText(name: String, text: String) {
        dir.mkdirs()
        val target = file(name)
        val tmp = File(dir, "$name.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            out.flush()
            out.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            tmp.delete()
            throw java.io.IOException("Could not save $name")
        }
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { lock.withLock { block() } }

    private fun changed() { revision.value = revision.value + 1 }

    suspend fun sites(): List<Site> = io { WebJson.sitesFromText(readText(SITES)) }

    suspend fun saveSites(sites: List<Site>) = io { writeText(SITES, WebJson.sitesToText(sites.take(WebJson.MAX_SITES))); changed() }

    suspend fun data(siteId: String): SiteData = io { WebJson.dataFromText(readText(siteFile(siteId))) }

    suspend fun saveData(siteId: String, data: SiteData) = io { writeText(siteFile(siteId), WebJson.dataToText(data)); changed() }

    suspend fun deleteSite(siteId: String) = io {
        val remaining = WebJson.sitesFromText(readText(SITES)).filter { it.id != siteId }
        writeText(SITES, WebJson.sitesToText(remaining))
        file(siteFile(siteId)).delete()
        file(pagesFile(siteId)).delete()
        shotsDir().listFiles()?.filter { it.name.startsWith(siteId + "_") }?.forEach { it.delete() }
        writeText(ALERTS, WebJson.alertsToText(WebJson.alertsFromText(readText(ALERTS)).filter { it.siteId != siteId }))
        changed()
    }

    suspend fun alerts(): List<AlertEvent> = io { WebJson.alertsFromText(readText(ALERTS)) }

    suspend fun addAlerts(events: List<AlertEvent>) = io {
        if (events.isNotEmpty()) { writeText(ALERTS, WebJson.alertsToText(WebJson.alertsFromText(readText(ALERTS)) + events)); changed() }
    }

    /** Marks one alert read, or all of them when [id] is null. */
    suspend fun markRead(id: String?) = io {
        val all = WebJson.alertsFromText(readText(ALERTS))
        if (all.any { !it.read && (id == null || it.id == id) }) {
            writeText(ALERTS, WebJson.alertsToText(all.map { if (id == null || it.id == id) it.copy(read = true) else it }))
            changed()
        }
    }

    suspend fun clearAlerts() = io { writeText(ALERTS, "[]"); changed() }

    suspend fun settings(): WebSettings = io { WebJson.settingsFromText(readText(SETTINGS)) }

    suspend fun saveSettings(s: WebSettings) = io { writeText(SETTINGS, WebJson.settingsToText(s)); changed() }

    suspend fun versions(key: String): List<PageVersion> = io { WebJson.versionsFromText(readText(pagesFile(key))) }

    suspend fun saveVersions(key: String, versions: List<PageVersion>) = io { writeText(pagesFile(key), WebJson.versionsToText(versions)) }

    fun shotsDir(): File = File(dir, "shots").also { it.mkdirs() }

    companion object {
        /** Folder under the app's files directory that holds everything this feature stores. */
        const val FOLDER = "webadmin"
        private const val SITES = "sites.json"
        private const val SETTINGS = "settings.json"
        private const val ALERTS = "alerts.json"
        private const val MAX_FILE_BYTES = 8L * 1024 * 1024

        /** Bumped after every write, by the screen or by the worker, so open screens reload. */
        val revision = MutableStateFlow(0)

        @Volatile private var instance: WebStore? = null

        fun get(context: Context): WebStore = instance ?: synchronized(this) {
            instance ?: WebStore(File(context.applicationContext.filesDir, FOLDER)).also { instance = it }
        }

        /** Call after the folder was deleted from outside (Erase all data) so open screens show the empty state. */
        fun forget() { revision.value = revision.value + 1 }

        /** True when at least one site is stored. Cheap enough for app start: one small file. */
        fun hasSites(context: Context): Boolean = try {
            val f = File(File(context.applicationContext.filesDir, FOLDER), SITES)
            f.isFile && f.length() > 4
        } catch (e: Exception) {
            false
        }

        // Ids and keys are letters, digits and "-" only (checked where they are created), so they are safe as file names.
        private fun safe(key: String) = key.filter { it.isLetterOrDigit() || it == '-' }.take(64).ifEmpty { "x" }
        private fun siteFile(id: String) = "site_${safe(id)}.json"
        private fun pagesFile(key: String) = "pages_${safe(key)}.json"
    }
}
