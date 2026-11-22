package com.adone.app.feature.cleaner.data

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.os.Process
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.Settings
import com.adone.app.core.di.AppContainer
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.cleaner.domain.DeletePlan
import com.adone.app.feature.cleaner.domain.DeleteReport
import com.adone.app.feature.cleaner.domain.DeleteRequest
import com.adone.app.feature.cleaner.domain.DuplicateFinder
import com.adone.app.feature.cleaner.domain.DuplicateGroup
import com.adone.app.feature.cleaner.domain.FileEntry
import com.adone.app.feature.cleaner.domain.JunkItem
import com.adone.app.feature.cleaner.domain.JunkKind
import com.adone.app.feature.cleaner.domain.JunkRules
import com.adone.app.feature.cleaner.domain.ScanProgress
import com.adone.app.feature.cleaner.domain.ScanResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

/** Internal storage as Android reports it. [ownBytes] is AD ONE's app + data size, null when Android would not say. */
data class StorageOverview(val totalBytes: Long, val freeBytes: Long, val ownBytes: Long?) {
    val usedBytes: Long get() = (totalBytes - freeBytes).coerceAtLeast(0L)
    val usedFraction: Float get() = if (totalBytes <= 0L) 0f else (usedBytes.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f)
}

/** [dataBytes] already includes [cacheBytes], as Android counts it. */
data class AppSize(val packageName: String, val label: String, val appBytes: Long, val dataBytes: Long, val cacheBytes: Long) {
    val total: Long get() = appBytes + dataBytes
}

/**
 * Everything the Storage Cleaner does with the device: permissions, sizes, the scan, deleting.
 *
 * What an ordinary app can reach on Android 11 and later, even with "All files access": the shared storage
 * (Download, DCIM, Music, ...), but not Android/data, Android/obb or any other app's private data. This class
 * does not try to get around that.
 */
class CleanerRepository(private val context: Context) {
    constructor(c: AppContainer) : this(c.appContext)

    // ── permissions ──

    fun hasAllFilesAccess(): Boolean = try { Environment.isExternalStorageManager() } catch (e: Throwable) { false }

    /** Settings pages to try in order: this app's own switch, the list of all apps, then the app's details page. */
    fun allFilesAccessIntents(): List<Intent> {
        val pkg = Uri.parse("package:${context.packageName}")
        return listOf(
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg),
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg),
        )
    }

    /** Same check Digital Wellbeing uses (features do not import each other). */
    fun hasUsageAccess(): Boolean = try {
        val ops = context.getSystemService(AppOpsManager::class.java)
        when (ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)) {
            AppOpsManager.MODE_ALLOWED -> true
            AppOpsManager.MODE_DEFAULT ->
                context.checkCallingOrSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED
            else -> false
        }
    } catch (e: Throwable) {
        false
    }

    fun usageAccessIntents(): List<Intent> = listOf(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS), Intent(Settings.ACTION_SETTINGS))

    /** The system page of one app, where its own "Clear cache" button lives. */
    fun appStorageIntents(packageName: String): List<Intent> =
        listOf(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))

    // ── sizes that need no permission ──

    suspend fun overview(): StorageOverview? = withContext(Dispatchers.IO) {
        safelyOrNull {
            val (total, free) = volume()
            StorageOverview(total, free, ownDataBytes())
        }
    }

    private fun volume(): Pair<Long, Long> {
        try {
            val stats = context.getSystemService(StorageStatsManager::class.java)
            if (stats != null) {
                val total = stats.getTotalBytes(StorageManager.UUID_DEFAULT)
                val free = stats.getFreeBytes(StorageManager.UUID_DEFAULT)
                if (total > 0L) return total to free
            }
        } catch (e: Exception) {
            // Fall through to the file-system numbers.
        }
        val fs = StatFs(Environment.getDataDirectory().path)
        return fs.totalBytes to fs.availableBytes
    }

    /** An app may always ask for its own numbers; no usage access is needed for that. */
    private fun ownDataBytes(): Long? = try {
        val stats = context.getSystemService(StorageStatsManager::class.java)
        val own = stats?.queryStatsForPackage(StorageManager.UUID_DEFAULT, context.packageName, Process.myUserHandle())
        own?.let { it.appBytes + it.dataBytes }
    } catch (e: Exception) {
        null
    }

    // ── AD ONE's own cache ──

    /**
     * Cache folders only. Everything that holds the user's records is listed as "never" so that a cache
     * path overlapping any of it is refused outright.
     */
    private fun ownCache(): OwnCache {
        val roots = ArrayList<File>()
        safelyOrNull { context.cacheDir }?.let { roots.add(it) }
        safelyOrNull { context.externalCacheDirs }?.forEach { if (it != null) roots.add(it) }
        val never = ArrayList<File>()
        safelyOrNull { context.filesDir }?.let { never.add(it); never.add(File(it, "safety")); never.add(File(it, "diagnostics")) }
        safelyOrNull { context.noBackupFilesDir }?.let { never.add(it) }
        safelyOrNull { context.getDatabasePath("probe").parentFile }?.let { never.add(it) }
        safelyOrNull { File(context.dataDir, "shared_prefs") }?.let { never.add(it) }
        safelyOrNull { context.getExternalFilesDir(null) }?.let { never.add(it) }
        return OwnCache(roots, never)
    }

    suspend fun ownCacheBytes(): Long = withContext(Dispatchers.IO) { safelyOrNull { ownCache().size() } ?: 0L }

    /** Returns the bytes that were really removed. */
    suspend fun clearOwnCache(): Long = withContext(Dispatchers.IO) { ownCache().clear() }

    // ── scan ──

    private fun storageRoot(): File {
        val dir = Environment.getExternalStorageDirectory()
        // Resolved once, here: every path the scan produces then starts with the real location, and the
        // delete step can tell a link from a plain path by comparing the two.
        return FileProbe.realOrCanonical(dir) ?: dir
    }

    suspend fun scan(onProgress: (ScanProgress) -> Unit): ScanResult = withContext(Dispatchers.IO) {
        val scope = this
        val result = StorageScanner().scan(storageRoot(), checkActive = { scope.ensureActive() }, onProgress = onProgress)
        val installers = redundantInstallers(result.apks) { scope.ensureActive() }
        if (installers.isEmpty()) result else result.copy(junk = result.junk + installers)
    }

    /**
     * Installer files whose app is already installed at the same or a newer version. Apps that Android
     * hides from AD ONE (package visibility) count as not installed, so their installers are left alone.
     */
    private fun redundantInstallers(apks: List<FileEntry>, checkActive: () -> Unit): List<JunkItem> {
        val pm = context.packageManager
        val out = ArrayList<JunkItem>()
        for (apk in apks) {
            checkActive()
            // A damaged or hostile APK may make the parser throw anything: then it is simply not classified.
            val item = safelyOrNull {
                val archive = pm.getPackageArchiveInfo(apk.path, 0) ?: return@safelyOrNull null
                val pkg = archive.packageName
                val installed = try { pm.getPackageInfo(pkg, 0) } catch (e: PackageManager.NameNotFoundException) { null }
                if (!JunkRules.apkRedundant(archive.longVersionCode, installed?.longVersionCode)) return@safelyOrNull null
                val detail = "$pkg ${archive.versionName ?: archive.longVersionCode}, installed ${installed?.versionName ?: installed?.longVersionCode}"
                JunkItem(apk, JunkKind.INSTALLED_APK, detail = detail)
            }
            if (item != null) out.add(item)
        }
        return out
    }

    suspend fun findDuplicates(candidates: List<FileEntry>, onProgress: (done: Int, total: Int) -> Unit): List<DuplicateGroup> =
        withContext(Dispatchers.IO) {
            val scope = this
            DuplicateFinder().find(candidates, { scope.ensureActive() }, onProgress)
        }

    // ── delete ──

    /** AD ONE's own data, wherever it lives: never deleted by the cleaner, even if a path points there. */
    private fun ownDataRoots(): List<File> {
        val out = ArrayList<File>()
        safelyOrNull { context.dataDir }?.let { out.add(it) }
        safelyOrNull { context.getExternalFilesDir(null)?.parentFile }?.let { out.add(it) }
        safelyOrNull { context.obbDir }?.let { out.add(it) }
        return out
    }

    /**
     * Deletes the plan through [SafeDeleter], which re-checks every item. Not cancellable by coroutine
     * cancellation on purpose: a half-finished delete must still come back with a truthful report, so
     * stopping goes through [shouldStop] between items.
     */
    suspend fun delete(plan: DeletePlan, shouldStop: () -> Boolean, onProgress: (done: Int, total: Int) -> Unit): DeleteReport =
        withContext(Dispatchers.IO) {
            val report = SafeDeleter(storageRoot(), ownDataRoots()).delete(plan.requests, plan.groups, shouldStop, onProgress)
            forgetInMediaStore(report.deleted)
            report
        }

    /** Tells the media store the files are gone, so galleries and pickers stop showing them. Best effort. */
    private fun forgetInMediaStore(deleted: List<DeleteRequest>) {
        val paths = deleted.asSequence().filter { !it.isDirectory }.map { it.path }.take(2_000).toList()
        for (chunk in paths.chunked(200)) {
            safelyOrNull { MediaScannerConnection.scanFile(context, chunk.toTypedArray(), null, null) }
        }
    }

    // ── installed apps (needs usage access) ──

    suspend fun apps(): List<AppSize> = withContext(Dispatchers.IO) {
        val stats = context.getSystemService(StorageStatsManager::class.java) ?: return@withContext emptyList()
        val pm = context.packageManager
        val user = Process.myUserHandle()
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val packages = safelyOrNull { pm.queryIntentActivities(launcher, 0).mapNotNull { it.activityInfo?.packageName }.distinct() } ?: emptyList()
        val out = ArrayList<AppSize>()
        for (pkg in packages) {
            ensureActive()
            // Per app: one that was just uninstalled, or one Android will not report on, is left out.
            val size = safelyOrNull {
                val s = stats.queryStatsForPackage(StorageManager.UUID_DEFAULT, pkg, user)
                AppSize(pkg, labelOf(pm, pkg), s.appBytes, s.dataBytes, s.cacheBytes)
            }
            if (size != null) out.add(size)
        }
        out.sortedByDescending { it.total }
    }

    private fun labelOf(pm: PackageManager, packageName: String): String = try {
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString().ifBlank { packageName }
    } catch (e: Exception) {
        packageName
    }
}
