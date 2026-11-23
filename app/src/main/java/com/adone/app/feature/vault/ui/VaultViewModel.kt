package com.adone.app.feature.vault.ui

import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.VaultItem
import com.adone.app.core.security.AuthRequiredException
import com.adone.app.core.security.KeyInvalidatedException
import com.adone.app.core.util.userMessage
import com.adone.app.feature.vault.data.VaultRepository
import com.adone.app.feature.vault.domain.CsvMapping
import com.adone.app.feature.vault.domain.HealthInput
import com.adone.app.feature.vault.domain.HealthReport
import com.adone.app.feature.vault.domain.ImportBatch
import com.adone.app.feature.vault.domain.ImportCandidate
import com.adone.app.feature.vault.domain.ImportItem
import com.adone.app.feature.vault.domain.ImportParse
import com.adone.app.feature.vault.domain.PasswordHealth
import com.adone.app.feature.vault.domain.VaultExport
import com.adone.app.feature.vault.domain.VaultFormErrors
import com.adone.app.feature.vault.domain.VaultHistory
import com.adone.app.feature.vault.domain.VaultImport
import com.adone.app.feature.vault.domain.VaultKinds
import com.adone.app.feature.vault.domain.VaultPayload
import com.adone.app.feature.vault.domain.VaultValidation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One decrypted item. Lives only in memory, only while the vault is unlocked. */
class VaultEntry(val id: String, val category: String, val payload: VaultPayload)

data class VaultUiState(
    val deviceSecure: Boolean = true,
    val unlocked: Boolean = false,
    val loading: Boolean = false,
    val keyInvalidated: Boolean = false,
    val entries: List<VaultEntry> = emptyList(),
    /** Ids of rows that exist but cannot be decrypted with the current key. */
    val unreadableIds: List<String> = emptyList(),
)

/** The form being filled in. Kept in the ViewModel (memory only) — never in saved instance state. */
class VaultDraft(val editingId: String?, val category: String, val payload: VaultPayload)

/** Items read from a file, waiting for the user to confirm. Memory only; dropped on lock and after the import. */
class VaultImportPreview(val source: String, val candidates: List<ImportCandidate>, val notes: List<String>) {
    val newItems: List<ImportItem> get() = candidates.filter { !it.duplicate }.map { it.item }
    val duplicateCount: Int get() = candidates.count { it.duplicate }
    fun count(category: String): Int = candidates.count { !it.duplicate && it.item.category == category }
}

/** A CSV file of unknown layout whose columns the user has to assign. Memory only. */
class VaultCsvMappingRequest(val rows: List<List<String>>, val mapping: CsvMapping)

enum class VaultExportFormat(val label: String, val mime: String, val extension: String) {
    BITWARDEN_JSON("Bitwarden-compatible JSON", "application/json", "json"),
    CSV("CSV (generic)", "text/csv", "csv"),
}

/**
 * Work that started in a system file picker. Opening a picker sends the app to the background, which locks the
 * vault, so only the document address is kept here (never file contents) and the work runs after the next unlock.
 */
sealed class VaultPendingWork {
    class ImportFile(val uri: Uri) : VaultPendingWork()
    class Export(val uri: Uri, val format: VaultExportFormat) : VaultPendingWork()
}

class VaultViewModel(private val repo: VaultRepository) : ViewModel() {
    private class Inputs(val secure: Boolean, val unlocked: Boolean, val invalidated: Boolean, val items: List<VaultItem>)

    private companion object {
        /** An export must be written within this time of the authentication that approved it. */
        const val EXPORT_AUTH_WINDOW_MS = 60_000L
    }

    private val deviceSecure = MutableStateFlow(repo.isDeviceSecure())
    private val keyInvalidated = MutableStateFlow(false)

    /** Decrypted payloads by item id, tagged with the row's updatedAt. Cleared on every lock. */
    private val cache = HashMap<String, Pair<Long, VaultPayload>>()

    /** True while the vault is locked only because the key's auth window ran out during a save. */
    private var retainDraft = false
    private var exportAuthorisedAt = 0L

    var draft by mutableStateOf<VaultDraft?>(null)
        private set
    var errors by mutableStateOf(VaultFormErrors())
        private set
    var saving by mutableStateOf(false)
        private set

    /** True while a file is being read, imported or written. */
    var busy by mutableStateOf(false)
        private set
    var importPreview by mutableStateOf<VaultImportPreview?>(null)
        private set
    var csvMapping by mutableStateOf<VaultCsvMappingRequest?>(null)
        private set
    var pending by mutableStateOf<VaultPendingWork?>(null)
        private set

    /** One-shot user message (snackbar); never contains item content. */
    var notice by mutableStateOf<String?>(null)
        private set

    /**
     * Collected eagerly (not WhileSubscribed) on purpose: when the session locks while the screen is in
     * the background the decrypted list must be dropped immediately, not when a subscriber returns.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<VaultUiState> =
        combine(deviceSecure, repo.unlocked, keyInvalidated, repo.observeItems()) { secure, unlocked, invalidated, items ->
            // Passkeys have their own content format and their own card: this list, the form, health and export never see them.
            Inputs(secure, unlocked, invalidated, items.filter { it.category != VaultKinds.PASSKEY })
        }.transformLatest { input ->
            if (!input.secure || input.invalidated || !input.unlocked) {
                cache.clear()
                emit(VaultUiState(deviceSecure = input.secure, unlocked = input.secure && input.unlocked, keyInvalidated = input.invalidated))
                return@transformLatest
            }
            if (cache.isEmpty() && input.items.isNotEmpty()) emit(VaultUiState(unlocked = true, loading = true))
            val entries = ArrayList<VaultEntry>(input.items.size)
            val unreadable = ArrayList<String>()
            for (item in input.items) {
                val cached = cache[item.id]?.takeIf { it.first == item.updatedAt }?.second
                val payload = cached ?: try {
                    repo.decrypt(item)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: AuthRequiredException) {
                    authExpired("The vault locked itself for your security. Unlock to continue.")
                    return@transformLatest
                } catch (e: KeyInvalidatedException) {
                    keyInvalidated.value = true
                    return@transformLatest
                } catch (e: Throwable) {
                    null // wrong key (lock screen was removed and set again) or a corrupt row
                }
                if (payload == null) {
                    unreadable += item.id
                } else {
                    cache[item.id] = item.updatedAt to payload
                    entries += VaultEntry(item.id, item.category, payload)
                }
            }
            cache.keys.retainAll(input.items.mapTo(HashSet()) { it.id })
            if (!repo.unlocked.value) return@transformLatest // locked while decrypting: the lock emission follows
            emit(
                VaultUiState(
                    unlocked = true,
                    // Favourites first, then by title.
                    entries = entries.sortedWith(compareBy<VaultEntry> { !it.payload.favorite }.thenBy { it.payload.title.lowercase() }),
                    unreadableIds = unreadable,
                )
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, VaultUiState(deviceSecure = deviceSecure.value))

    init {
        viewModelScope.launch {
            repo.unlocked.collect { unlocked ->
                if (unlocked) {
                    retainDraft = false
                } else {
                    cache.clear()
                    if (!retainDraft) clearWork()
                }
            }
        }
        // Picker results wait here until the vault is unlocked and decrypted.
        viewModelScope.launch { state.collect { pump() } }
    }

    /** The Keystore refused the key (auth window over): lock, but keep a form the user is filling in. */
    private fun authExpired(message: String) {
        retainDraft = true
        repo.lock()
        notice = message
    }

    private fun clearDraft() {
        draft = null
        errors = VaultFormErrors()
    }

    /** Drops everything decrypted or read from a file that is held outside the item cache. */
    private fun clearWork() {
        clearDraft()
        importPreview = null
        csvMapping = null
    }

    // ── session ──

    fun onAuthenticated() {
        deviceSecure.value = repo.isDeviceSecure()
        repo.onAuthenticated()
    }

    fun lockNow() {
        retainDraft = false
        repo.lock()
    }

    fun touch() = repo.touch()

    /** Called on resume and every ~15 s while the screen is visible. */
    fun tick() {
        deviceSecure.value = repo.isDeviceSecure()
        repo.checkIdle()
    }

    fun showNotice(message: String) { notice = message }
    fun noticeShown() { notice = null }

    // ── form ──

    fun startCreate(category: String) {
        repo.touch()
        errors = VaultFormErrors()
        draft = VaultDraft(null, category, VaultPayload())
    }

    fun startEdit(id: String) {
        repo.touch()
        val entry = state.value.entries.firstOrNull { it.id == id } ?: return
        errors = VaultFormErrors()
        draft = VaultDraft(entry.id, entry.category, entry.payload)
    }

    fun setDraftCategory(category: String) {
        val d = draft ?: return
        if (d.editingId != null) return
        repo.touch()
        errors = VaultFormErrors()
        draft = VaultDraft(null, category, d.payload)
    }

    fun updateDraft(change: (VaultPayload) -> VaultPayload) {
        val d = draft ?: return
        repo.touch()
        draft = VaultDraft(d.editingId, d.category, change(d.payload))
    }

    fun cancelDraft() {
        repo.touch()
        clearDraft()
    }

    /** Validates and saves the draft. The form stays open when invalid or when the vault has to be unlocked again. */
    fun saveDraft() {
        val d = draft ?: return
        if (saving) return
        repo.touch()
        val normalized = VaultValidation.normalize(d.category, d.payload)
        errors = VaultValidation.validate(d.category, normalized)
        if (!errors.ok) return
        // Password history and "last changed" are derived from what is stored now, not from the form.
        val previous = d.editingId?.let { id -> state.value.entries.firstOrNull { it.id == id }?.payload }
        val payload = if (d.category == VaultKinds.LOGIN) VaultHistory.onSave(previous, normalized, System.currentTimeMillis()) else normalized
        saving = true
        viewModelScope.launch {
            try {
                repo.save(d.editingId, d.category, payload)
                clearDraft()
                notice = "Saved"
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthRequiredException) {
                // Keep what the user typed; the form reopens after the next unlock.
                authExpired("Unlock again to finish saving. Your entry has been kept.")
            } catch (e: KeyInvalidatedException) {
                keyInvalidated.value = true
            } catch (e: Throwable) {
                notice = "Could not save the item"
            } finally {
                saving = false
            }
        }
    }

    // ── items ──

    fun delete(id: String) {
        repo.touch()
        viewModelScope.launch { repo.delete(id) }
    }

    fun toggleFavorite(id: String) {
        repo.touch()
        val entry = state.value.entries.firstOrNull { it.id == id } ?: return
        viewModelScope.launch {
            try {
                repo.save(entry.id, entry.category, entry.payload.copy(favorite = !entry.payload.favorite))
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthRequiredException) {
                authExpired("The vault locked itself for your security. Unlock to continue.")
            } catch (e: KeyInvalidatedException) {
                keyInvalidated.value = true
            } catch (e: Throwable) {
                notice = "Could not save the item"
            }
        }
    }

    fun removeUnreadable() {
        val ids = state.value.unreadableIds
        viewModelScope.launch { ids.forEach { repo.delete(it) } }
    }

    fun resetVault() {
        viewModelScope.launch {
            try {
                repo.reset()
                retainDraft = false
                clearWork()
                keyInvalidated.value = false
                notice = "Vault reset"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                notice = "Could not reset the vault"
            }
        }
    }

    /** Password health of the logins currently decrypted in memory. */
    fun health(entries: List<VaultEntry>, now: Long = System.currentTimeMillis()): HealthReport = PasswordHealth.analyse(
        entries.filter { it.category == VaultKinds.LOGIN }.map { HealthInput(it.id, it.payload.password, it.payload.passwordChangedAt) }, now,
    )

    // ── import ──

    fun importFile(uri: Uri) { pending = VaultPendingWork.ImportFile(uri); pump() }

    private fun existingItems(): List<ImportItem> = state.value.entries.map { ImportItem(it.category, it.payload) }

    private fun showPreview(batch: ImportBatch) {
        importPreview = VaultImportPreview(batch.source, VaultImport.markDuplicates(existingItems(), batch.items), batch.notes)
    }

    fun updateCsvMapping(mapping: CsvMapping) {
        val m = csvMapping ?: return
        repo.touch()
        csvMapping = VaultCsvMappingRequest(m.rows, mapping)
    }

    /** Reads the CSV with the chosen columns and moves on to the preview. Returns the problem when the mapping is unusable. */
    fun confirmCsvMapping(): String? {
        val m = csvMapping ?: return null
        repo.touch()
        m.mapping.problem()?.let { return it }
        // Runs on the caller's thread over rows from a file: a failure here is reported, never thrown at the screen.
        return try {
            showPreview(VaultImport.genericCsv(m.rows, m.mapping))
            csvMapping = null
            null
        } catch (e: Throwable) {
            importPreview = null
            e.userMessage("These columns could not be read. Check the file and try again.")
        }
    }

    fun cancelImport() {
        repo.touch()
        importPreview = null
        csvMapping = null
    }

    fun confirmImport() {
        val p = importPreview ?: return
        if (busy) return
        repo.touch()
        // "Password last changed" is kept as the file states it; when the file has no date it stays unknown.
        val items = p.newItems
        busy = true
        viewModelScope.launch {
            try {
                repo.importAll(items)
                // The file contents are not needed any more.
                importPreview = null
                notice = "Imported ${items.size} item(s)" + (if (p.duplicateCount > 0) ", skipped ${p.duplicateCount} already in the vault" else "") +
                    ". Now delete the unencrypted file you imported from."
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthRequiredException) {
                authExpired("Unlock again to finish the import. Nothing was lost.")
            } catch (e: KeyInvalidatedException) {
                keyInvalidated.value = true
            } catch (e: Throwable) {
                notice = "Could not import the items"
            } finally {
                busy = false
            }
        }
    }

    // ── export ──

    fun exportTo(uri: Uri, format: VaultExportFormat) { exportAuthorisedAt = 0L; pending = VaultPendingWork.Export(uri, format); pump() }

    /** Call only from the success callback of the authentication prompt shown for this export. */
    fun exportAuthenticated() {
        exportAuthorisedAt = SystemClock.elapsedRealtime()
        onAuthenticated()
        pump()
    }

    fun cancelPending() {
        val p = pending
        pending = null
        exportAuthorisedAt = 0L
        if (p is VaultPendingWork.Export) viewModelScope.launch { repo.discardDocument(p.uri) }
    }

    /** True while an export waits for the user to authenticate. */
    val exportAwaitingAuth: Boolean
        get() = pending is VaultPendingWork.Export && !busy

    private fun pump() {
        val p = pending ?: return
        val s = state.value
        if (busy || !s.deviceSecure || !s.unlocked || s.loading || s.keyInvalidated) return
        when (p) {
            is VaultPendingWork.ImportFile -> runPending {
                val text = repo.readText(p.uri)
                if (text == null) {
                    notice = "The file could not be read as text (or is larger than 20 MB). If it is an encrypted export, export it unencrypted first."
                } else {
                    when (val parsed = withContext(Dispatchers.Default) { VaultImport.parse(text) }) {
                        is ImportParse.Parsed -> showPreview(parsed.batch)
                        is ImportParse.NeedsMapping -> csvMapping = VaultCsvMappingRequest(parsed.rows, parsed.guess)
                        is ImportParse.Encrypted -> notice = parsed.help
                        is ImportParse.Unrecognised -> notice = parsed.message
                    }
                }
            }
            is VaultPendingWork.Export -> {
                if (exportAuthorisedAt == 0L || SystemClock.elapsedRealtime() - exportAuthorisedAt > EXPORT_AUTH_WINDOW_MS) return
                exportAuthorisedAt = 0L
                runPending {
                    val items = existingItems()
                    val left = state.value.unreadableIds.size
                    if (items.isEmpty()) {
                        repo.discardDocument(p.uri)
                        notice = "There is nothing to export."
                    } else {
                        val text = withContext(Dispatchers.Default) {
                            when (p.format) {
                                VaultExportFormat.BITWARDEN_JSON -> VaultExport.bitwardenJson(items, System.currentTimeMillis())
                                VaultExportFormat.CSV -> VaultExport.genericCsv(items)
                            }
                        }
                        notice = if (repo.writeText(p.uri, text)) {
                            "Exported ${items.size} item(s). The file is NOT encrypted — delete it when you are done." +
                                if (left > 0) " $left unreadable item(s) were left out." else ""
                        } else {
                            "The file could not be written."
                        }
                    }
                }
            }
        }
    }

    private fun runPending(block: suspend () -> Unit) {
        busy = true
        pending = null
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Throwable, not Exception: a hostile file fails with StackOverflowError or OutOfMemoryError (P2SEC-04).
                notice = e.userMessage("That did not work. Please try again.")
            } finally {
                busy = false
            }
        }
    }

    override fun onCleared() {
        cache.clear()
        super.onCleared()
    }
}
