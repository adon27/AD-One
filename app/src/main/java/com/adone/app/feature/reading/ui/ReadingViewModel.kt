package com.adone.app.feature.reading.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.util.Dates
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.reading.data.NoteRemoval
import com.adone.app.feature.reading.data.ReadingRepository
import com.adone.app.feature.reading.domain.Book
import com.adone.app.feature.reading.domain.DailyPicker
import com.adone.app.feature.reading.domain.Library
import com.adone.app.feature.reading.domain.ReaderSets
import com.adone.app.feature.reading.domain.ReadingState
import com.adone.app.feature.reading.domain.Streaks
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class ReadingUi(
    val loading: Boolean = true,
    /** Set when the library file could not be read; the screens then show this sentence and nothing else. */
    val error: String? = null,
    val library: Library = Library.EMPTY,
    val progress: ReadingState = ReadingState(),
    /** The local day the numbers below were worked out for. */
    val today: Long = 0,
    /** One-off note for a snackbar (saved, removed, could not save). */
    val message: String? = null,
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

    init {
        viewModelScope.launch {
            val today = day()
            val library = repo.library()
            if (library == null || library.isEmpty) {
                _state.update { it.copy(loading = false, error = LOAD_FAILED, today = today) }
                return@launch
            }
            val stored = repo.loadState()
            // A note deleted in Knowledge must not leave its card looking saved here.
            val alive = safelyOrNull { stored.saved.filter { repo.noteExists(it.value.noteId) } } ?: stored.saved
            val progress = DailyPicker.forDay(stored.copy(saved = alive), library, today)
            if (progress != stored) repo.saveState(progress)
            _state.update { it.copy(loading = false, error = null, library = library, progress = progress, today = today) }
        }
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
        mutate { DailyPicker.forDay(it, ui.library, today) }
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

    fun say(text: String) = _state.update { it.copy(message = text) }

    /** Clears [text] once it has been shown; a newer message that replaced it meanwhile is left alone. */
    fun messageShown(text: String) = _state.update { if (it.message == text) it.copy(message = null) else it }

    companion object {
        const val LOAD_FAILED = "The reading library could not be opened. Nothing else in AD ONE is affected. Updating or reinstalling the app should bring it back."
    }
}
