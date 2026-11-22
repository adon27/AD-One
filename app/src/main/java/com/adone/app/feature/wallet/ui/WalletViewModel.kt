package com.adone.app.feature.wallet.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.WalletCard
import com.adone.app.core.security.AuthRequiredException
import com.adone.app.core.security.KeyInvalidatedException
import com.adone.app.core.util.userMessage
import com.adone.app.feature.wallet.data.WalletRepository
import com.adone.app.feature.wallet.domain.CardImage
import com.adone.app.feature.wallet.domain.CardKind
import com.adone.app.feature.wallet.domain.WalletFormErrors
import com.adone.app.feature.wallet.domain.WalletPayload
import com.adone.app.feature.wallet.domain.WalletValidation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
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
import java.io.File

/** One decrypted card. Lives only in memory, only while the wallet is unlocked. */
class WalletEntry(val id: String, val payload: WalletPayload)

data class WalletUiState(
    val deviceSecure: Boolean = true,
    val unlocked: Boolean = false,
    val loading: Boolean = false,
    val keyInvalidated: Boolean = false,
    val entries: List<WalletEntry> = emptyList(),
    /** Ids of rows that exist but cannot be decrypted with the current key. */
    val unreadableIds: List<String> = emptyList(),
)

/**
 * The form being filled in. Kept in the ViewModel (memory only), never in saved instance state.
 * [addedFiles] are encrypted pictures written while this form was open; they are deleted again unless saved.
 */
class WalletDraft(val editingId: String?, val payload: WalletPayload, val original: WalletPayload?, val addedFiles: Set<String> = emptySet())

class WalletViewModel(private val repo: WalletRepository) : ViewModel() {
    private class Inputs(val secure: Boolean, val unlocked: Boolean, val invalidated: Boolean, val cards: List<WalletCard>)

    private val deviceSecure = MutableStateFlow(repo.isDeviceSecure())
    private val keyInvalidated = MutableStateFlow(false)

    /** Decrypted payloads by card id, tagged with the row's updatedAt. Cleared on every lock. */
    private val cache = HashMap<String, Pair<Long, WalletPayload>>()

    /** True while the wallet is locked only because the key's auth window ran out during a save. */
    private var retainDraft = false
    private var orphansChecked = false

    var draft by mutableStateOf<WalletDraft?>(null)
        private set
    var errors by mutableStateOf(WalletFormErrors())
        private set
    var saving by mutableStateOf(false)
        private set
    /** True while a picture is being read and encrypted. */
    var imageBusy by mutableStateOf(false)
        private set

    /** One-shot user message (snackbar); never contains card content. */
    var notice by mutableStateOf<String?>(null)
        private set

    /** Collected eagerly on purpose: when the session locks in the background the decrypted list is dropped at once. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<WalletUiState> =
        combine(deviceSecure, repo.unlocked, keyInvalidated, repo.observeCards()) { secure, unlocked, invalidated, cards ->
            Inputs(secure, unlocked, invalidated, cards)
        }.transformLatest { input ->
            if (!input.secure || input.invalidated || !input.unlocked) {
                cache.clear()
                emit(WalletUiState(deviceSecure = input.secure, unlocked = input.secure && input.unlocked, keyInvalidated = input.invalidated))
                return@transformLatest
            }
            if (cache.isEmpty() && input.cards.isNotEmpty()) emit(WalletUiState(unlocked = true, loading = true))
            val entries = ArrayList<WalletEntry>(input.cards.size)
            val unreadable = ArrayList<String>()
            for (card in input.cards) {
                val cached = cache[card.id]?.takeIf { it.first == card.updatedAt }?.second
                val payload = cached ?: try {
                    repo.decrypt(card)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: AuthRequiredException) {
                    authExpired("The wallet locked itself for your security. Unlock to continue.")
                    return@transformLatest
                } catch (e: KeyInvalidatedException) {
                    keyInvalidated.value = true
                    return@transformLatest
                } catch (e: Throwable) {
                    null // wrong key (lock screen was removed and set again) or a corrupt row
                }
                if (payload == null) {
                    unreadable += card.id
                } else {
                    cache[card.id] = card.updatedAt to payload
                    entries += WalletEntry(card.id, payload)
                }
            }
            cache.keys.retainAll(input.cards.mapTo(HashSet()) { it.id })
            if (!repo.unlocked.value) return@transformLatest // locked while decrypting: the lock emission follows
            emit(WalletUiState(unlocked = true, entries = entries.sortedBy { it.payload.title.lowercase() }, unreadableIds = unreadable))
            cleanOrphansOnce(entries, unreadable)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, WalletUiState(deviceSecure = deviceSecure.value))

    init {
        viewModelScope.launch {
            repo.unlocked.collect { unlocked ->
                if (unlocked) {
                    retainDraft = false
                } else {
                    cache.clear()
                    if (!retainDraft) clearDraft(deleteAdded = true)
                }
            }
        }
    }

    /**
     * Once per session, and only when every card could be read (otherwise the pictures of an unreadable card
     * would look unused) and no form is open: remove encrypted pictures that no card refers to.
     */
    private suspend fun cleanOrphansOnce(entries: List<WalletEntry>, unreadable: List<String>) {
        if (orphansChecked || unreadable.isNotEmpty() || draft != null || imageBusy) return
        orphansChecked = true
        runCatching { repo.cleanOrphans(entries.flatMap { it.payload.imageFiles }) }
    }

    /** The Keystore refused the key (auth window over): lock, but keep a form the user is filling in. */
    private fun authExpired(message: String) {
        retainDraft = true
        repo.lock()
        notice = message
    }

    private fun clearDraft(deleteAdded: Boolean) {
        val d = draft
        draft = null
        errors = WalletFormErrors()
        if (deleteAdded && d != null && d.addedFiles.isNotEmpty()) {
            // Must finish even if the screen is closed right now.
            CoroutineScope(Dispatchers.IO).launch { repo.deleteImages(d.addedFiles) }
        }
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

    fun startCreate(kind: CardKind) {
        repo.touch()
        errors = WalletFormErrors()
        draft = WalletDraft(null, WalletPayload(kind = kind.key), null)
    }

    fun startEdit(id: String) {
        repo.touch()
        val entry = state.value.entries.firstOrNull { it.id == id } ?: return
        errors = WalletFormErrors()
        draft = WalletDraft(entry.id, entry.payload, entry.payload)
    }

    fun updateDraft(change: (WalletPayload) -> WalletPayload) {
        val d = draft ?: return
        repo.touch()
        val updated = change(d.payload)
        if (updated.kind != d.payload.kind) errors = WalletFormErrors()
        draft = WalletDraft(d.editingId, updated, d.original, d.addedFiles)
    }

    fun cancelDraft() {
        repo.touch()
        clearDraft(deleteAdded = true)
    }

    val captureDir: File get() = repo.captureDir()

    fun attachCapture(front: Boolean, captured: File) {
        if (draft == null || imageBusy) { runCatching { captured.delete() }; return }
        attach(front) { repo.encodeCapture(captured) }
    }
    fun attachPicked(front: Boolean, uri: Uri) = attach(front) { repo.encodePicked(uri) }

    private fun attach(front: Boolean, read: suspend () -> ByteArray?) {
        if (draft == null || imageBusy) return
        repo.touch()
        imageBusy = true
        viewModelScope.launch {
            try {
                val jpeg = read()
                if (jpeg == null) { notice = "The picture could not be read"; return@launch }
                val image = repo.storeImage(jpeg)
                val d = draft
                if (d == null) {
                    repo.deleteImages(listOf(image.file))
                } else {
                    draft = WalletDraft(d.editingId, if (front) d.payload.copy(front = image) else d.payload.copy(back = image), d.original, d.addedFiles + image.file)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                notice = e.userMessage("The picture could not be stored")
            } finally {
                imageBusy = false
            }
        }
    }

    fun removeImage(front: Boolean) = updateDraft { if (front) it.copy(front = null) else it.copy(back = null) }

    /** Validates and saves the draft. The form stays open when invalid or when the wallet has to be unlocked again. */
    fun saveDraft() {
        val d = draft ?: return
        if (saving || imageBusy) return
        repo.touch()
        val payload = WalletValidation.normalize(d.payload)
        errors = WalletValidation.validate(payload)
        if (!errors.ok) return
        saving = true
        viewModelScope.launch {
            try {
                repo.save(d.editingId, payload)
                // Pictures that were replaced or removed, and ones added but not kept, are no longer needed.
                val keep = payload.imageFiles.toSet()
                val obsolete = (d.original?.imageFiles.orEmpty() + d.addedFiles).filter { it !in keep }
                clearDraft(deleteAdded = false)
                repo.deleteImages(obsolete)
                notice = "Saved"
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthRequiredException) {
                authExpired("Unlock again to finish saving. Your entry has been kept.")
            } catch (e: KeyInvalidatedException) {
                keyInvalidated.value = true
            } catch (e: Throwable) {
                notice = "Could not save the card"
            } finally {
                saving = false
            }
        }
    }

    // ── cards ──

    fun delete(id: String) {
        repo.touch()
        val payload = state.value.entries.firstOrNull { it.id == id }?.payload
        viewModelScope.launch { repo.delete(id, payload) }
    }

    fun removeUnreadable() {
        val ids = state.value.unreadableIds
        viewModelScope.launch { ids.forEach { repo.delete(it, null) } }
    }

    /** Decrypts a picture to memory for display. Null when the wallet is locked or the file is unreadable. */
    suspend fun loadImage(image: CardImage, maxSide: Int = 1600): Bitmap? {
        if (!repo.unlocked.value) return null
        val bytes = repo.readImage(image) ?: return null
        return withContext(Dispatchers.Default) {
            try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            } catch (e: Throwable) { // nothing in here suspends; a picture that cannot be decoded is shown as missing
                null
            }
        }
    }

    /** Only called after the user confirmed the warning and authenticated again. */
    suspend fun shareIntent(image: CardImage, kind: CardKind, front: Boolean): Intent? {
        if (!repo.unlocked.value) return null
        repo.touch()
        // The shared file name says what kind of card it is, never whose or which number.
        return repo.shareIntent(image, kind.label.replace('/', '-') + (if (front) " front" else " back") + ".jpg")
    }

    override fun onCleared() {
        cache.clear()
        clearDraft(deleteAdded = true)
        super.onCleared()
    }
}
