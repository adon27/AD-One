package com.adone.app.feature.authenticator.ui

import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.TotpAccount
import com.adone.app.core.security.AuthRequiredException
import com.adone.app.core.security.KeyInvalidatedException
import com.adone.app.core.util.userMessage
import com.adone.app.feature.authenticator.data.AuthenticatorRepository
import com.adone.app.feature.authenticator.domain.Base32
import com.adone.app.feature.authenticator.domain.ImportCandidate
import com.adone.app.feature.authenticator.domain.MigrationBatch
import com.adone.app.feature.authenticator.domain.OtpAccount
import com.adone.app.feature.authenticator.domain.OtpFileParse
import com.adone.app.feature.authenticator.domain.OtpFormErrors
import com.adone.app.feature.authenticator.domain.OtpImport
import com.adone.app.feature.authenticator.domain.OtpValidation
import com.adone.app.feature.authenticator.domain.QrParse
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

/** One decrypted account with its decoded key. Lives only in memory, only while the vault is unlocked. */
class OtpEntry(val id: String, val account: OtpAccount, val key: ByteArray)

data class AuthenticatorUiState(
    val deviceSecure: Boolean = true,
    val unlocked: Boolean = false,
    val loading: Boolean = false,
    val keyInvalidated: Boolean = false,
    val entries: List<OtpEntry> = emptyList(),
    /** Ids of rows that exist but cannot be decrypted with the current key. */
    val unreadableIds: List<String> = emptyList(),
)

/** The add / edit form. Kept in the ViewModel (memory only) — never in saved instance state. */
class OtpDraft(val editingId: String?, val account: OtpAccount, val periodText: String)

/** Accounts read from a QR code or a file, waiting for the user to confirm. Memory only; dropped on lock. */
class ImportPreview(
    val source: String,
    val candidates: List<ImportCandidate>,
    val skipped: List<String>,
    val note: String?,
    internal val migration: MigrationBatch?,
) {
    val newCount: Int get() = candidates.count { !it.duplicate }
    val duplicateCount: Int get() = candidates.count { it.duplicate }
}

/**
 * Work that started in a system picker. Opening a picker sends the app to the background, which locks the
 * vault, so only the document address is kept here (never file contents) and the work runs after the next unlock.
 */
sealed class PendingWork {
    class ImportFile(val uri: Uri) : PendingWork()
    class ImportImage(val uri: Uri) : PendingWork()
    class Export(val uri: Uri) : PendingWork()
}

class AuthenticatorViewModel(private val repo: AuthenticatorRepository) : ViewModel() {
    private class Inputs(val secure: Boolean, val unlocked: Boolean, val invalidated: Boolean, val rows: List<TotpAccount>)

    private companion object {
        /** An export must be written within this time of the authentication that approved it. */
        const val EXPORT_AUTH_WINDOW_MS = 60_000L
    }

    private val deviceSecure = MutableStateFlow(repo.isDeviceSecure())
    private val keyInvalidated = MutableStateFlow(false)

    /** Decrypted entries by row id, tagged with the row's updatedAt. Cleared on every lock. */
    private val cache = HashMap<String, Pair<Long, OtpEntry>>()

    /** True while the vault is locked only because the key's auth window ran out during a save. */
    private var retainWork = false
    private var exportAuthorisedAt = 0L

    // Google Authenticator splits a large export over several QR codes: remember which ones were imported.
    private var migrationId: Int? = null
    private val migrationDone = HashSet<Int>()

    var draft by mutableStateOf<OtpDraft?>(null)
        private set
    var errors by mutableStateOf(OtpFormErrors())
        private set
    var busy by mutableStateOf(false)
        private set
    var preview by mutableStateOf<ImportPreview?>(null)
        private set
    var pending by mutableStateOf<PendingWork?>(null)
        private set

    /** Id of the account whose secret may be shown; set only after a fresh authentication, cleared on lock. */
    var revealedId by mutableStateOf<String?>(null)
        private set

    /** Set after one QR code of a multi-code export was imported and more are missing. */
    var scanNext by mutableStateOf(false)
        private set

    /** One-shot user message (snackbar); never contains a secret. */
    var notice by mutableStateOf<String?>(null)
        private set

    /** Collected eagerly on purpose: when the session locks in the background the decrypted list is dropped at once. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<AuthenticatorUiState> =
        combine(deviceSecure, repo.unlocked, keyInvalidated, repo.observeRows()) { secure, unlocked, invalidated, rows ->
            Inputs(secure, unlocked, invalidated, rows)
        }.transformLatest { input ->
            if (!input.secure || input.invalidated || !input.unlocked) {
                cache.clear()
                emit(AuthenticatorUiState(deviceSecure = input.secure, unlocked = input.secure && input.unlocked, keyInvalidated = input.invalidated))
                return@transformLatest
            }
            if (cache.isEmpty() && input.rows.isNotEmpty()) emit(AuthenticatorUiState(unlocked = true, loading = true))
            val entries = ArrayList<OtpEntry>(input.rows.size)
            val unreadable = ArrayList<String>()
            for (row in input.rows) {
                val cached = cache[row.id]?.takeIf { it.first == row.updatedAt }?.second
                val entry = cached ?: try {
                    repo.decrypt(row)?.let { account -> Base32.decodeOrNull(account.secret)?.let { OtpEntry(row.id, account, it) } }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: AuthRequiredException) {
                    authExpired("The authenticator locked itself for your security. Unlock to continue.")
                    return@transformLatest
                } catch (e: KeyInvalidatedException) {
                    keyInvalidated.value = true
                    return@transformLatest
                } catch (e: Throwable) {
                    null // wrong key (lock screen was removed and set again) or a corrupt row
                }
                if (entry == null) {
                    unreadable += row.id
                } else {
                    cache[row.id] = row.updatedAt to entry
                    entries += entry
                }
            }
            cache.keys.retainAll(input.rows.mapTo(HashSet()) { it.id })
            if (!repo.unlocked.value) return@transformLatest // locked while decrypting: the lock emission follows
            emit(AuthenticatorUiState(unlocked = true, entries = entries, unreadableIds = unreadable))
        }.stateIn(viewModelScope, SharingStarted.Eagerly, AuthenticatorUiState(deviceSecure = deviceSecure.value))

    init {
        viewModelScope.launch {
            repo.unlocked.collect { unlocked ->
                if (unlocked) {
                    retainWork = false
                } else {
                    cache.clear()
                    revealedId = null
                    scanNext = false
                    if (!retainWork) clearWork()
                }
            }
        }
        // Picker results wait here until the vault is unlocked and decrypted.
        viewModelScope.launch { state.collect { pump() } }
    }

    /** The Keystore refused the key (auth window over): lock, but keep what the user was doing. */
    private fun authExpired(message: String) {
        retainWork = true
        repo.lock()
        notice = message
    }

    private fun clearWork() {
        draft = null
        errors = OtpFormErrors()
        preview = null
    }

    // ── session ──

    fun onAuthenticated() {
        deviceSecure.value = repo.isDeviceSecure()
        repo.onAuthenticated()
    }

    fun lockNow() {
        retainWork = false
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
    fun scanNextHandled() { scanNext = false }

    // ── form ──

    fun startManual() {
        repo.touch()
        errors = OtpFormErrors()
        draft = OtpDraft(null, OtpAccount(), OtpAccount().period.toString())
    }

    fun startEdit(id: String) {
        repo.touch()
        val entry = state.value.entries.firstOrNull { it.id == id } ?: return
        errors = OtpFormErrors()
        // The secret is not put into the form: an edit changes the names only.
        draft = OtpDraft(entry.id, entry.account.copy(secret = ""), entry.account.period.toString())
    }

    fun updateDraft(periodText: String? = null, change: (OtpAccount) -> OtpAccount = { it }) {
        val d = draft ?: return
        repo.touch()
        draft = OtpDraft(d.editingId, change(d.account), periodText ?: d.periodText)
    }

    fun cancelDraft() {
        repo.touch()
        draft = null
        errors = OtpFormErrors()
    }

    /** Validates and saves the form. It stays open when invalid or when the vault has to be unlocked again. */
    fun saveDraft() {
        val d = draft ?: return
        if (busy) return
        repo.touch()
        val existing = d.editingId?.let { id -> state.value.entries.firstOrNull { it.id == id } }
        if (d.editingId != null && existing == null) { cancelDraft(); return }
        // Editing keeps the stored secret and parameters; only the names come from the form.
        val candidate = OtpValidation.normalize(
            if (existing != null) existing.account.copy(issuer = d.account.issuer, account = d.account.account) else d.account
        )
        errors = OtpValidation.validate(candidate, if (existing != null) candidate.period.toString() else d.periodText)
        if (!errors.ok) return
        val account = if (existing != null) candidate else candidate.copy(period = d.periodText.trim().toInt())
        if (existing == null && OtpImport.markDuplicates(state.value.entries.map { it.account }, listOf(account)).first().duplicate) {
            errors = errors.copy(secret = "This account is already in your authenticator")
            return
        }
        busy = true
        viewModelScope.launch {
            try {
                if (existing != null) repo.update(existing.id, account) else repo.add(listOf(account))
                draft = null
                notice = if (existing != null) "Saved" else "Account added"
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthRequiredException) {
                authExpired("Unlock again to finish saving. Your entry has been kept.")
            } catch (e: KeyInvalidatedException) {
                keyInvalidated.value = true
            } catch (e: Throwable) {
                notice = "Could not save the account"
            } finally {
                busy = false
            }
        }
    }

    // ── accounts ──

    fun delete(id: String) {
        repo.touch()
        viewModelScope.launch { repo.delete(id) }
    }

    fun removeUnreadable() {
        val ids = state.value.unreadableIds
        viewModelScope.launch { ids.forEach { repo.delete(it) } }
    }

    /** Moves an account up (-1) or down (+1) in the manual order. */
    fun move(id: String, delta: Int) {
        repo.touch()
        val ids = state.value.entries.map { it.id }
        val moved = OtpValidation.move(ids, ids.indexOf(id), delta)
        if (moved === ids) return
        // Unreadable rows keep their place at the end.
        viewModelScope.launch { repo.reorder(moved + state.value.unreadableIds) }
    }

    /** Call only from the success callback of a fresh authentication prompt. */
    fun reveal(id: String) {
        repo.touch()
        revealedId = id
    }

    fun hideRevealed() { revealedId = null }

    // ── import ──

    /** Text of a QR code from the camera or a picked image. Returns true when it was understood. */
    fun offerQrText(text: String): Boolean {
        repo.touch()
        if (!state.value.unlocked) return false
        return when (val parsed = OtpImport.parseQr(text)) {
            is QrParse.Problem -> { notice = parsed.message; false }
            is QrParse.Single -> { showPreview("QR code", listOf(parsed.account), emptyList(), null, null); true }
            is QrParse.Migration -> {
                val b = parsed.batch
                if (b.batchId != migrationId) { migrationId = b.batchId; migrationDone.clear() }
                val note = when {
                    b.batchSize <= 1 -> null
                    b.batchIndex in migrationDone -> "QR code ${b.batchIndex + 1} of ${b.batchSize} — you already imported this one."
                    else -> "QR code ${b.batchIndex + 1} of ${b.batchSize}. ${migrationDone.size} of ${b.batchSize} imported so far."
                }
                showPreview("Google Authenticator export", b.accounts, b.skipped, note, b)
                true
            }
        }
    }

    private fun showPreview(source: String, accounts: List<OtpAccount>, skipped: List<String>, note: String?, migration: MigrationBatch?) {
        preview = ImportPreview(source, OtpImport.markDuplicates(state.value.entries.map { it.account }, accounts), skipped, note, migration)
    }

    fun cancelPreview() {
        repo.touch()
        preview = null
    }

    fun confirmImport() {
        val p = preview ?: return
        if (busy) return
        repo.touch()
        val accounts = p.candidates.filter { !it.duplicate }.map { it.account }
        busy = true
        viewModelScope.launch {
            try {
                repo.add(accounts)
                preview = null
                val counts = "Imported ${accounts.size} account(s)" + if (p.duplicateCount > 0) ", skipped ${p.duplicateCount} already present" else ""
                val m = p.migration
                if (m != null && m.batchSize > 1) {
                    migrationDone += m.batchIndex
                    val more = migrationDone.size < m.batchSize
                    notice = "$counts. ${migrationDone.size} of ${m.batchSize} QR codes done" + if (more) " — scan the next one." else "."
                    scanNext = more
                } else {
                    notice = "$counts."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthRequiredException) {
                authExpired("Unlock again to finish the import. Nothing was lost.")
            } catch (e: KeyInvalidatedException) {
                keyInvalidated.value = true
            } catch (e: Throwable) {
                notice = "Could not import the accounts"
            } finally {
                busy = false
            }
        }
    }

    // ── picker results ──

    fun importFile(uri: Uri) { pending = PendingWork.ImportFile(uri); pump() }
    fun importImage(uri: Uri) { pending = PendingWork.ImportImage(uri); pump() }
    fun exportTo(uri: Uri) { exportAuthorisedAt = 0L; pending = PendingWork.Export(uri); pump() }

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
        if (p is PendingWork.Export) viewModelScope.launch { repo.discardDocument(p.uri) }
    }

    /** True while an export waits for the user to authenticate. */
    val exportAwaitingAuth: Boolean
        get() = pending is PendingWork.Export && !busy

    private fun pump() {
        val p = pending ?: return
        val s = state.value
        if (busy || !s.deviceSecure || !s.unlocked || s.loading || s.keyInvalidated) return
        when (p) {
            is PendingWork.ImportFile -> runPending {
                val text = repo.readText(p.uri)
                if (text == null) {
                    notice = "The file could not be read as text. If it is an encrypted backup, export it unencrypted from the other app first."
                } else {
                    when (val parsed = withContext(Dispatchers.Default) { OtpImport.parseFile(text) }) {
                        is OtpFileParse.Parsed -> showPreview(parsed.batch.source, parsed.batch.accounts, parsed.batch.skipped, null, null)
                        is OtpFileParse.Encrypted -> notice = OtpImport.ENCRYPTED_HELP
                        is OtpFileParse.Unrecognised -> notice = parsed.message
                    }
                }
            }
            is PendingWork.ImportImage -> runPending {
                val text = repo.decodeQrImage(p.uri)
                if (text == null) notice = "No QR code was found in that image." else offerQrText(text)
            }
            is PendingWork.Export -> {
                if (SystemClock.elapsedRealtime() - exportAuthorisedAt > EXPORT_AUTH_WINDOW_MS || exportAuthorisedAt == 0L) return
                exportAuthorisedAt = 0L
                runPending {
                    val accounts = state.value.entries.map { it.account }
                    val left = state.value.unreadableIds.size
                    if (accounts.isEmpty()) {
                        repo.discardDocument(p.uri)
                        notice = "There are no accounts to export."
                    } else if (repo.writeText(p.uri, OtpImport.exportLines(accounts))) {
                        notice = "Exported ${accounts.size} account(s). The file is NOT encrypted — delete it when you are done." +
                            if (left > 0) " $left unreadable account(s) were left out." else ""
                    } else {
                        notice = "The file could not be written."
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
