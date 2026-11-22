package com.adone.app.feature.cleaner.ui

import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.util.userMessage
import com.adone.app.feature.cleaner.data.AppSize
import com.adone.app.feature.cleaner.data.CleanerRepository
import com.adone.app.feature.cleaner.data.StorageOverview
import com.adone.app.feature.cleaner.domain.ByteSizes
import com.adone.app.feature.cleaner.domain.DeletePlan
import com.adone.app.feature.cleaner.domain.DeleteReport
import com.adone.app.feature.cleaner.domain.DeleteRequest
import com.adone.app.feature.cleaner.domain.DuplicateGroup
import com.adone.app.feature.cleaner.domain.DuplicateRules
import com.adone.app.feature.cleaner.domain.FileEntry
import com.adone.app.feature.cleaner.domain.FolderNode
import com.adone.app.feature.cleaner.domain.JunkRules
import com.adone.app.feature.cleaner.domain.LargeOld
import com.adone.app.feature.cleaner.domain.ScanResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

enum class CleanerPage { HOME, ANALYSER, DUPLICATES, LARGE, JUNK, APPS, REVIEW, RESULT }

enum class BusyKind { SCAN, DUPLICATES, DELETE, CACHE }

/** Long work in progress. [total] of 0 means the end is not known (shown as an endless bar). */
data class CleanerBusy(val kind: BusyKind, val title: String, val line: String = "", val detail: String = "", val done: Int = 0, val total: Int = 0)

/**
 * One ViewModel for every page of the tool, so a scan survives moving between them. Nothing here deletes
 * by itself: every delete goes selection -> [DeletePlan] (review page) -> [confirmDelete].
 */
class CleanerViewModel(private val repo: CleanerRepository) : ViewModel() {
    var page by mutableStateOf(CleanerPage.HOME)
        private set

    /** Null until the first check. */
    var hasAccess by mutableStateOf<Boolean?>(null)
        private set
    var usageAccess by mutableStateOf(false)
        private set
    var overview by mutableStateOf<StorageOverview?>(null)
        private set
    var ownCacheBytes by mutableStateOf<Long?>(null)
        private set

    var scan by mutableStateOf<ScanResult?>(null)
        private set

    /** Bumped whenever the folder tree was corrected in place, so screens that read it recompose. */
    var treeVersion by mutableIntStateOf(0)
        private set

    /** Null until the duplicate search has run for the current scan. */
    var duplicates by mutableStateOf<List<DuplicateGroup>?>(null)
        private set
    var apps by mutableStateOf<List<AppSize>?>(null)
        private set

    var thresholdMb by mutableIntStateOf(LargeOld.DEFAULT_THRESHOLD_MB)
        private set
    var junkSelected by mutableStateOf<Set<String>>(emptySet())
        private set
    var largeSelected by mutableStateOf<Set<String>>(emptySet())
        private set
    var duplicateSelected by mutableStateOf<Set<String>>(emptySet())
        private set

    /** Folders opened in the analyser below the root, outermost first. */
    var trail by mutableStateOf<List<FolderNode>>(emptyList())
        private set

    var plan by mutableStateOf<DeletePlan?>(null)
        private set
    var report by mutableStateOf<DeleteReport?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
        private set

    private val _busy = MutableStateFlow<CleanerBusy?>(null)
    val busy: StateFlow<CleanerBusy?> = _busy

    private var job: Job? = null
    private var appsJob: Job? = null
    private var planSource = CleanerPage.HOME
    private val stopDelete = AtomicBoolean(false)

    fun allFilesAccessIntents(): List<Intent> = repo.allFilesAccessIntents()
    fun usageAccessIntents(): List<Intent> = repo.usageAccessIntents()
    fun appStorageIntents(packageName: String): List<Intent> = repo.appStorageIntents(packageName)

    fun showNotice(message: String) { notice = message }
    fun noticeShown() { notice = null }

    // ── navigation inside the tool ──

    fun open(target: CleanerPage) {
        if (_busy.value?.kind == BusyKind.SCAN || _busy.value?.kind == BusyKind.DELETE) return
        if (target != CleanerPage.HOME && target != CleanerPage.APPS && scan == null) {
            notice = "Scan the storage first."
            return
        }
        if (target == CleanerPage.ANALYSER) trail = emptyList()
        page = target
        if (target == CleanerPage.APPS) loadApps()
    }

    /** True when the tool handled Back itself; false when the screen should close. */
    fun back(): Boolean {
        val b = _busy.value?.kind
        if (b == BusyKind.DELETE) return true // wait for the report; "Stop" is on the dialog
        when (page) {
            CleanerPage.HOME -> return false
            CleanerPage.REVIEW -> { plan = null; page = planSource }
            CleanerPage.RESULT -> { report = null; page = planSource }
            CleanerPage.ANALYSER -> if (trail.isNotEmpty()) trail = trail.dropLast(1) else page = CleanerPage.HOME
            CleanerPage.DUPLICATES -> { if (b == BusyKind.DUPLICATES) cancel(); page = CleanerPage.HOME }
            else -> page = CleanerPage.HOME
        }
        return true
    }

    fun enterFolder(node: FolderNode) { trail = trail + node }
    fun leaveToDepth(count: Int) { trail = trail.take(count.coerceAtLeast(0)) }

    // ── state that needs no scan ──

    /** Called on every resume: the permissions are changed in system settings, outside the app. */
    fun refresh() {
        viewModelScope.launch {
            try {
                hasAccess = repo.hasAllFilesAccess()
                usageAccess = repo.hasUsageAccess()
                repo.overview()?.let { overview = it }
                ownCacheBytes = repo.ownCacheBytes()
                if (usageAccess && page == CleanerPage.APPS && apps == null) loadApps()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (hasAccess == null) hasAccess = false
            }
        }
    }

    fun clearOwnCache() {
        if (_busy.value != null) return
        job = viewModelScope.launch {
            _busy.value = CleanerBusy(BusyKind.CACHE, "Clearing AD ONE's cache")
            try {
                val freed = repo.clearOwnCache()
                ownCacheBytes = repo.ownCacheBytes()
                repo.overview()?.let { overview = it }
                notice = if (freed > 0L) "Cleared ${ByteSizes.format(freed)} from AD ONE's cache." else "AD ONE's cache was already empty."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                notice = e.userMessage("The cache could not be cleared.")
            } finally {
                _busy.value = null
            }
        }
    }

    private fun loadApps() {
        if (!usageAccess || appsJob?.isActive == true) return
        appsJob = viewModelScope.launch {
            try {
                apps = repo.apps()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                apps = emptyList()
                notice = e.userMessage("The list of apps could not be read.")
            }
        }
    }

    // ── scan ──

    fun startScan() {
        if (_busy.value != null) return
        if (hasAccess != true) { notice = "Allow \"All files access\" first."; return }
        job = viewModelScope.launch {
            _busy.value = CleanerBusy(BusyKind.SCAN, "Scanning storage", "Starting")
            // Results of the previous scan describe files that may have changed: nothing may be deleted from them now.
            scan = null; duplicates = null; plan = null; report = null
            junkSelected = emptySet(); largeSelected = emptySet(); duplicateSelected = emptySet(); trail = emptyList()
            try {
                val result = repo.scan { p ->
                    _busy.value = CleanerBusy(
                        BusyKind.SCAN, "Scanning storage",
                        "${p.files} files · ${ByteSizes.format(p.bytes)}", p.current.ifBlank { "Internal storage" },
                    )
                }
                scan = result
                treeVersion++
                junkSelected = JunkRules.defaultSelection(result.junk)
                repo.overview()?.let { overview = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                notice = e.userMessage("The scan could not finish. Nothing was changed.")
            } finally {
                _busy.value = null
            }
        }
    }

    fun findDuplicates() {
        val s = scan ?: return
        if (_busy.value != null) return
        job = viewModelScope.launch {
            _busy.value = CleanerBusy(BusyKind.DUPLICATES, "Comparing files", "Starting")
            try {
                val groups = repo.findDuplicates(s.duplicateCandidates) { done, total ->
                    _busy.value = CleanerBusy(BusyKind.DUPLICATES, "Comparing files", "$done of $total files with a matching size", done = done, total = total)
                }
                duplicates = groups
                duplicateSelected = DuplicateRules.defaultSelection(groups, s.rootPath)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                notice = e.userMessage("The comparison could not finish. Nothing was changed.")
            } finally {
                _busy.value = null
            }
        }
    }

    /** Stops whatever is running. A delete stops between two files and still reports what it did. */
    fun cancel() {
        when (_busy.value?.kind) {
            null -> Unit
            BusyKind.DELETE -> stopDelete.set(true)
            BusyKind.CACHE -> Unit
            else -> {
                job?.cancel()
                notice = "Stopped. Nothing was deleted."
            }
        }
    }

    // ── selection ──

    fun changeThreshold(mb: Int) {
        thresholdMb = mb
        // A ticked file that is no longer listed must not stay selected out of sight.
        val visible = visibleLargeAndOld().mapTo(HashSet()) { it.path }
        largeSelected = largeSelected.filterTo(HashSet()) { it in visible }
    }

    fun largeFiles(): List<FileEntry> = scan?.let { LargeOld.large(it.large, thresholdMb) } ?: emptyList()

    /** Old downloads that are not already listed as large. */
    fun oldDownloads(): List<FileEntry> {
        val min = thresholdMb * LargeOld.MB
        return scan?.oldDownloads?.filter { it.size < min } ?: emptyList()
    }

    private fun visibleLargeAndOld(): List<FileEntry> = largeFiles() + oldDownloads()

    fun toggleJunk(path: String) { junkSelected = if (path in junkSelected) junkSelected - path else junkSelected + path }
    fun toggleLarge(path: String) { largeSelected = if (path in largeSelected) largeSelected - path else largeSelected + path }

    fun selectSuggestedJunk() { junkSelected = scan?.let { JunkRules.defaultSelection(it.junk) } ?: emptySet() }
    fun clearJunkSelection() { junkSelected = emptySet() }
    fun clearLargeSelection() { largeSelected = emptySet() }
    fun clearDuplicateSelection() { duplicateSelected = emptySet() }
    fun selectSuggestedDuplicates() {
        val s = scan ?: return
        duplicateSelected = duplicates?.let { DuplicateRules.defaultSelection(it, s.rootPath) } ?: emptySet()
    }

    /** Ticking the last unticked copy of a group is refused: one copy always stays. */
    fun toggleDuplicate(group: DuplicateGroup, path: String) {
        if (path in duplicateSelected) { duplicateSelected = duplicateSelected - path; return }
        val next = duplicateSelected + path
        if (group.files.all { it.path in next }) {
            notice = "One copy always stays. Untick another copy of this file first."
            return
        }
        duplicateSelected = next
    }

    // ── review and delete ──

    private fun review(newPlan: DeletePlan, source: CleanerPage) {
        if (_busy.value != null) return
        if (newPlan.requests.isEmpty()) { notice = "Nothing is selected."; return }
        plan = newPlan
        planSource = source
        page = CleanerPage.REVIEW
    }

    fun reviewJunk() {
        val s = scan ?: return
        val picked = s.junk.filter { it.entry.path in junkSelected }
        review(DeletePlan("Junk", picked.map { DeleteRequest(it.entry.path, it.entry.size, it.entry.modified, it.isDirectory) }), CleanerPage.JUNK)
    }

    fun reviewLarge() {
        val picked = visibleLargeAndOld().filter { it.path in largeSelected }.distinctBy { it.path }
        review(DeletePlan("Large and old files", picked.map { DeleteRequest(it.path, it.size, it.modified) }), CleanerPage.LARGE)
    }

    fun reviewDuplicates() {
        val s = scan ?: return
        val groups = duplicates ?: return
        // The rule is applied again here, whatever the selection went through before.
        val safe = DuplicateRules.enforceSurvivors(groups, duplicateSelected, s.rootPath)
        duplicateSelected = safe
        val touched = groups.filter { g -> g.files.any { it.path in safe } }
        val requests = touched.flatMap { g -> g.files.filter { it.path in safe }.map { DeleteRequest(it.path, it.size, it.modified, group = g.id) } }
        review(DeletePlan("Duplicates", requests, touched.associate { it.id to it.files }), CleanerPage.DUPLICATES)
    }

    /** A single file picked in the analyser goes through the same review and checks as everything else. */
    fun reviewFile(entry: FileEntry) {
        review(DeletePlan("One file", listOf(DeleteRequest(entry.path, entry.size, entry.modified))), CleanerPage.ANALYSER)
    }

    fun confirmDelete() {
        val p = plan ?: return
        if (_busy.value != null) return
        stopDelete.set(false)
        job = viewModelScope.launch {
            _busy.value = CleanerBusy(BusyKind.DELETE, "Deleting", "0 of ${p.count}", total = p.count)
            try {
                val r = repo.delete(p, { stopDelete.get() }) { done, total ->
                    _busy.value = CleanerBusy(BusyKind.DELETE, "Deleting", "$done of $total", done = done, total = total)
                }
                applyDeletion(r)
                report = r
                plan = null
                page = CleanerPage.RESULT
                repo.overview()?.let { overview = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                notice = e.userMessage("The delete did not finish. Scan again to see what is left.")
            } finally {
                _busy.value = null
            }
        }
    }

    /** Takes what was deleted out of every list, and everything that was attempted out of the selections. */
    private fun applyDeletion(r: DeleteReport) {
        val gone = r.deleted.mapTo(HashSet()) { it.path }
        val attempted = HashSet(gone)
        r.skipped.forEach { attempted.add(it.request.path) }
        r.failed.forEach { attempted.add(it.request.path) }
        val root = scan?.rootPath
        scan = scan?.afterDeletion(r.deleted)
        treeVersion++
        if (r.deleted.any { it.isDirectory }) trail = emptyList()
        junkSelected = junkSelected - attempted
        largeSelected = largeSelected - attempted
        val left = duplicates?.let { DuplicateRules.afterDeletion(it, gone) }
        duplicates = left
        if (left != null && root != null) {
            val present = left.flatMapTo(HashSet()) { g -> g.files.map { it.path } }
            duplicateSelected = DuplicateRules.enforceSurvivors(left, (duplicateSelected - attempted).filterTo(HashSet()) { it in present }, root)
        } else {
            duplicateSelected = emptySet()
        }
    }

    fun closeResult() {
        report = null
        page = planSource
    }
}
