package com.adone.app.feature.reading.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.backup.ToolData
import com.adone.app.core.util.Dates
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.reading.data.InstallResult
import com.adone.app.feature.reading.data.LibraryStore
import com.adone.app.feature.reading.data.NoteRemoval
import com.adone.app.feature.reading.data.ReadingRepository
import com.adone.app.feature.reading.domain.Book
import com.adone.app.feature.reading.domain.BookSort
import com.adone.app.feature.reading.domain.DailyPicker
import com.adone.app.feature.reading.domain.Library
import com.adone.app.feature.reading.domain.LibraryMerge
import com.adone.app.feature.reading.domain.PackInfo
import com.adone.app.feature.reading.domain.PackPreview
import com.adone.app.feature.reading.domain.ReaderSets
import com.adone.app.feature.reading.domain.ReadingPack
import com.adone.app.feature.reading.domain.ReadingState
import com.adone.app.feature.reading.domain.ReadingText
import com.adone.app.feature.reading.domain.Streaks
import com.adone.app.feature.reading.domain.UpdateChoice
import com.adone.app.feature.reading.domain.UpdateResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A pack file that passed every check and waits for the reader to confirm. */
class PendingPack(val preview: PackPreview, val pack: ReadingPack, val text: String)

data class ReadingUi(
    val loading: Boolean = true,
    /** Set when the library could not be read at all; the screens then show this sentence and nothing else. */
    val error: String? = null,
    val library: Library = Library.EMPTY,
    val progress: ReadingState = ReadingState(),
    /** The local day the numbers below were worked out for. */
    val today: Long = 0,
    /** One-off note for a snackbar (saved, removed, could not save). */
    val message: String? = null,
    /** Where the books came from: the packs that ship with the app and those stored on the phone. */
    val packs: List<PackInfo> = emptyList(),
    /** Files that could not be used, in plain sentences. */
    val problems: List<String> = emptyList(),
    /** Names of pack files on the phone that could not be read, so they can be removed. */
    val damaged: List<String> = emptyList(),
    val updates: UpdateChoice = UpdateChoice.UNDECIDED,
    val realCovers: Boolean = false,
    /** Shelves preferred for today's five; empty means the whole library. */
    val preferred: Set<String> = emptySet(),
    val sort: BookSort = BookSort.SHELF,
    val lastChecked: Long = 0,
    val lastResult: UpdateResult = UpdateResult.NEVER,
    val checking: Boolean = false,
    /** A picked file is being read, or a pack is being stored or removed. */
    val busy: Boolean = false,
    val pending: PendingPack? = null,
    /** Why a picked file was refused, for the dialog that says so. */
    val refused: List<String>? = null,
) {
    val streak: Int get() = Streaks.current(progress, today)
    val readToday: Int get() = Streaks.readToday(progress, today)
    val todayIds: List<String> get() = progress.todayIds
    val todayDone: Int get() = progress.todayIds.count { it in progress.read }
    val continueBook: Book? get() = ReaderSets.continueBook(library, progress)
    fun isSaved(cardId: String): Boolean = cardId in progress.saved
}

/**
 * One instance serves every Reading Corner screen (it is scoped to the feature's first screen), so a card
 * marked read in the reader is already ticked when the reader closes.
 */
class ReadingViewModel(private val repo: ReadingRepository, private val day: () -> Long = { Dates.today() }) : ViewModel() {
    private val _state = MutableStateFlow(ReadingUi())
    val state: StateFlow<ReadingUi> = _state.asStateFlow()

    /** Saving and un-saving write to the notes table; one at a time, so a double tap cannot create two notes. */
    private val noteLock = Mutex()
    private val prefs get() = repo.choices

    init {
        viewModelScope.launch {
            val today = day()
            val loaded = repo.library()
            readChoices()
            if (loaded == null || loaded.library.isEmpty) {
                _state.update { it.copy(loading = false, error = LOAD_FAILED, today = today) }
                return@launch
            }
            val stored = repo.loadState()
            // A note deleted in Knowledge must not leave its card looking saved here.
            val alive = safelyOrNull { stored.saved.filter { repo.noteExists(it.value.noteId) } } ?: stored.saved
            val progress = DailyPicker.forDay(stored.copy(saved = alive), loaded.library, today, prefs.preferred)
            if (progress != stored) repo.saveState(progress)
            _state.update {
                it.copy(
                    loading = false, error = null, library = loaded.library, progress = progress, today = today,
                    packs = loaded.packs, problems = loaded.problems,
                )
            }
            refreshDamaged()
        }
        // A pack added, updated (also by the weekly job) or removed: the library is built again. Progress is kept as it is.
        viewModelScope.launch { LibraryStore.revision.drop(1).collect { reload() } }
        // A restore replaced the tool folders (reading_packs among them): what is kept in memory is stale.
        viewModelScope.launch { ToolData.revision.drop(1).collect { LibraryStore.forget() } }
    }

    private fun readChoices() = _state.update {
        it.copy(
            updates = prefs.updates, realCovers = prefs.realCovers, preferred = prefs.preferred, sort = prefs.sort,
            lastChecked = prefs.lastChecked, lastResult = prefs.lastResult,
        )
    }

    private suspend fun reload() {
        val loaded = repo.library() ?: return
        readChoices()
        if (loaded.library.isEmpty) return
        val today = day()
        _state.update { it.copy(library = loaded.library, packs = loaded.packs, problems = loaded.problems, today = today, error = null, loading = false) }
        mutate { DailyPicker.forDay(it, loaded.library, today, prefs.preferred) }
        refreshDamaged()
    }

    private suspend fun refreshDamaged() {
        val damaged = safelyOrNull { repo.store.damagedFiles() }.orEmpty()
        _state.update { it.copy(damaged = damaged) }
    }

    private fun mutate(change: (ReadingState) -> ReadingState) {
        var written: ReadingState? = null
        _state.update { ui ->
            val next = change(ui.progress)
            written = if (next == ui.progress) null else next
            ui.copy(progress = next)
        }
        written?.let { repo.saveState(it) }
    }

    /** Call when a screen comes into view: after midnight the streak and today's cards belong to a new day. */
    fun refreshDay() {
        val ui = _state.value
        if (ui.loading || ui.error != null) return
        val today = day()
        if (today == ui.today && ui.progress.todayDay == today) return
        _state.update { it.copy(today = today) }
        mutate { DailyPicker.forDay(it, ui.library, today, ui.preferred) }
    }

    /** [inBook] is true when the card was read as part of a whole book, which is what "Continue" follows. */
    fun markRead(cardId: String, inBook: Boolean) {
        val ui = _state.value
        val card = ui.library.card(cardId) ?: return
        val today = day()
        if (today != ui.today) _state.update { it.copy(today = today) }
        mutate { s ->
            val next = Streaks.onRead(s, cardId, today)
            if (inBook) next.copy(lastBook = card.bookId) else next
        }
    }

    fun cycleTextSize() = mutate { it.copy(textSize = Streaks.nextTextSize(it.textSize)) }

    /** Heart button: saves the card as a Knowledge note, or takes it back. */
    fun toggleSaved(cardId: String) {
        val card = _state.value.library.card(cardId) ?: return
        viewModelScope.launch {
            noteLock.withLock {
                val link = _state.value.progress.saved[cardId]
                val message = safelyOrNull {
                    if (link == null) {
                        val created = repo.createNote(card, _state.value.library.bookOf(card))
                        mutate { it.copy(saved = it.saved + (cardId to created)) }
                        "Saved to your Knowledge notes"
                    } else {
                        val removal = repo.removeNote(link)
                        mutate { it.copy(saved = it.saved - cardId) }
                        when (removal) {
                            NoteRemoval.KEPT_EDITED -> "Removed from Saved. The note stays in Knowledge because you changed it."
                            NoteRemoval.REMOVED, NoteRemoval.ALREADY_GONE -> "Removed from Saved"
                        }
                    }
                } ?: "That did not work. Please try again."
                _state.update { it.copy(message = message) }
            }
        }
    }

    // ── Choices ──

    fun setSort(sort: BookSort) {
        prefs.sort = sort
        _state.update { it.copy(sort = sort) }
    }

    /** Preferred shelves for today's five. Today's cards change only while none of them has been read. */
    fun setPreferred(keys: Set<String>) {
        prefs.preferred = keys
        val stored = prefs.preferred
        val ui = _state.value
        _state.update { it.copy(preferred = stored) }
        if (!ui.loading && ui.error == null) mutate { DailyPicker.afterPreferenceChange(it, ui.library, day(), stored) }
    }

    fun setUpdates(on: Boolean) {
        val choice = if (on) UpdateChoice.ON else UpdateChoice.OFF
        prefs.updates = choice
        repo.scheduleUpdates()
        _state.update { it.copy(updates = choice) }
    }

    fun setRealCovers(on: Boolean) {
        prefs.realCovers = on
        _state.update { it.copy(realCovers = on) }
        // Switched off: what was fetched is deleted too, so nothing of it stays on the phone.
        if (!on) viewModelScope.launch { safelyOrNull { repo.covers.clear() } }
    }

    fun checkNow() {
        if (_state.value.checking) return
        _state.update { it.copy(checking = true) }
        viewModelScope.launch {
            val result = safelyOrNull { repo.checkForUpdates() } ?: UpdateResult.SERVICE
            readChoices()
            _state.update { it.copy(checking = false, message = result.text) }
        }
    }

    // ── Packs ──

    /** A file picked with "Add a pack from a file": read, checked, and either offered or refused with the reasons. */
    fun pickPack(uri: Uri) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            val checked = safelyOrNull { repo.readPack(uri) }
            val pack = checked?.pack
            val text = checked?.text
            _state.update { ui ->
                when {
                    checked == null -> ui.copy(busy = false, refused = listOf("This file could not be read."))
                    pack == null || text == null -> {
                        val reasons = checked.verdict.errors.ifEmpty { listOf("This file is not a book pack.") }
                        val more = checked.verdict.errorCount - reasons.size
                        ui.copy(busy = false, refused = if (more > 0) reasons + "…and $more more." else reasons)
                    }
                    else -> {
                        val current = LibraryMerge.versions(ui.packs)[pack.name] ?: 0
                        val preview = PackPreview.of(pack, ui.library, current)
                        when {
                            preview.isSame -> ui.copy(busy = false, message = "\"${pack.title}\" version ${pack.version} is already in your library.")
                            preview.isOlder -> ui.copy(busy = false, message = "Your library already has a newer version (${preview.currentVersion}) of \"${pack.title}\".")
                            else -> ui.copy(busy = false, pending = PendingPack(preview, pack, text))
                        }
                    }
                }
            }
        }
    }

    fun confirmPack() {
        val pending = _state.value.pending ?: return
        _state.update { it.copy(pending = null, busy = true) }
        viewModelScope.launch {
            val result = safelyOrNull { repo.store.install(pending.pack, pending.text) } ?: InstallResult.FAILED
            val text = when (result) {
                InstallResult.DONE -> "Added \"${pending.pack.title}\": ${ReadingText.books(pending.preview.books)}"
                InstallResult.NO_ROOM -> "There is no room for more packs. Remove one first."
                InstallResult.FAILED -> "The pack could not be stored. Nothing was changed."
            }
            _state.update { it.copy(busy = false, message = text) }
        }
    }

    fun cancelPack() = _state.update { it.copy(pending = null) }
    fun refusedShown() = _state.update { it.copy(refused = null) }

    /** Removes a pack stored on the phone. Read marks, streak and saved ideas are kept. */
    fun removePack(name: String) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            val ok = safelyOrNull { repo.store.remove(name) } ?: false
            _state.update {
                it.copy(busy = false, message = if (ok) "Pack removed. Your read marks and saved ideas are kept." else "The pack could not be removed.")
            }
        }
    }

    fun say(text: String) = _state.update { it.copy(message = text) }

    /** Clears [text] once it has been shown; a newer message that replaced it meanwhile is left alone. */
    fun messageShown(text: String) = _state.update { if (it.message == text) it.copy(message = null) else it }

    companion object {
        const val LOAD_FAILED = "The reading library could not be opened. Nothing else in AD ONE is affected. Updating or reinstalling the app should bring it back."
    }
}
