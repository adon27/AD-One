package com.adone.app.feature.vault.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.VaultItem
import com.adone.app.core.security.AuthRequiredException
import com.adone.app.core.security.KeyInvalidatedException
import com.adone.app.feature.vault.data.VaultRepository
import com.adone.app.feature.vault.domain.VaultFormErrors
import com.adone.app.feature.vault.domain.VaultPayload
import com.adone.app.feature.vault.domain.VaultValidation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch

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

class VaultViewModel(private val repo: VaultRepository) : ViewModel() {
    private class Inputs(val secure: Boolean, val unlocked: Boolean, val invalidated: Boolean, val items: List<VaultItem>)

    private val deviceSecure = MutableStateFlow(repo.isDeviceSecure())
    private val keyInvalidated = MutableStateFlow(false)

    /** Decrypted payloads by item id, tagged with the row's updatedAt. Cleared on every lock. */
    private val cache = HashMap<String, Pair<Long, VaultPayload>>()

    /** True while the vault is locked only because the key's auth window ran out during a save. */
    private var retainDraft = false

    var draft by mutableStateOf<VaultDraft?>(null)
        private set
    var errors by mutableStateOf(VaultFormErrors())
        private set
    var saving by mutableStateOf(false)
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
            Inputs(secure, unlocked, invalidated, items)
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
                } catch (e: Exception) {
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
                    entries = entries.sortedBy { it.payload.title.lowercase() },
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
                    if (!retainDraft) clearDraft()
                }
            }
        }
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
        val payload = VaultValidation.normalize(d.category, d.payload)
        errors = VaultValidation.validate(d.category, payload)
        if (!errors.ok) return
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
            } catch (e: Exception) {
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

    fun removeUnreadable() {
        val ids = state.value.unreadableIds
        viewModelScope.launch { ids.forEach { repo.delete(it) } }
    }

    fun resetVault() {
        viewModelScope.launch {
            try {
                repo.reset()
                retainDraft = false
                clearDraft()
                keyInvalidated.value = false
                notice = "Vault reset"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notice = "Could not reset the vault"
            }
        }
    }

    override fun onCleared() {
        cache.clear()
        super.onCleared()
    }
}
