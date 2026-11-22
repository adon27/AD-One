package com.adone.app.feature.knowledge.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.Flashcard
import com.adone.app.core.database.entity.LearningItem
import com.adone.app.core.database.entity.Note
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Validate
import com.adone.app.core.util.safely
import com.adone.app.feature.knowledge.data.KnowledgeRepository
import com.adone.app.feature.knowledge.domain.DeckSummary
import com.adone.app.feature.knowledge.domain.Grade
import com.adone.app.feature.knowledge.domain.KnowledgeText
import com.adone.app.feature.knowledge.domain.LearningRules
import com.adone.app.feature.knowledge.domain.QueueCard
import com.adone.app.feature.knowledge.domain.Sm2
import com.adone.app.feature.knowledge.domain.Tags
import com.adone.app.feature.knowledge.domain.TagOps
import com.adone.app.feature.knowledge.domain.NoteFiles
import com.adone.app.feature.knowledge.data.NoteFileIo
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class KnowledgeUiState(
    val loading: Boolean = true,
    val today: Long = Dates.today(),
    val notes: List<Note> = emptyList(),
    val allTags: List<String> = emptyList(),
    /** Sorted: in progress, planned, done; then by title. */
    val learning: List<LearningItem> = emptyList(),
    val cards: List<Flashcard> = emptyList(),
    val decks: List<DeckSummary> = emptyList(),
) {
    /** Due cards of [deck] in review order. Derived from stored data only, so a review survives process death. */
    fun reviewQueue(deck: String): List<Flashcard> {
        val byId = cards.associateBy { it.id }
        return Sm2.reviewQueue(cards.map { QueueCard(it.id, it.deck, it.dueDate, it.updatedAt) }, deck, today).mapNotNull { byId[it.id] }
    }
}

data class LearningFormErrors(
    val title: String? = null, val author: String? = null, val total: String? = null,
    val done: String? = null, val url: String? = null,
) {
    val ok get() = title == null && author == null && total == null && done == null && url == null
}

data class CardFormErrors(val deck: String? = null, val front: String? = null, val back: String? = null) {
    val ok get() = deck == null && front == null && back == null
}

class KnowledgeViewModel(private val repo: KnowledgeRepository) : ViewModel() {

    val state: StateFlow<KnowledgeUiState> =
        combine(repo.observeNotes(), repo.observeLearning(), repo.observeCards()) { notes, learning, cards ->
            val today = Dates.today()
            KnowledgeUiState(
                loading = false,
                today = today,
                notes = notes,
                allTags = Tags.all(notes.map { it.tags }),
                learning = learning.sortedWith(
                    compareBy<LearningItem> { LearningRules.statusOrder.indexOf(it.status).let { i -> if (i < 0) 99 else i } }
                        .thenBy { it.title.lowercase() }
                ),
                cards = cards,
                decks = Sm2.decks(cards.map { QueueCard(it.id, it.deck, it.dueDate, it.updatedAt) }, today),
            )
        }.stateInVm(viewModelScope, KnowledgeUiState())

    // ── Notes ──

    // Notes are written in the full-screen editor (NoteEditorViewModel); the list only manages them.

    private val _message = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    /** One-line result of an import or tag operation, shown as a snackbar. */
    val message: StateFlow<String?> = _message
    fun messageShown() { _message.value = null }

    fun setPinned(id: String, pinned: Boolean) = viewModelScope.launch { repo.setPinned(id, pinned) }
    fun setArchived(id: String, archived: Boolean) = viewModelScope.launch { repo.setArchived(id, archived) }
    fun deleteNote(id: String) = viewModelScope.launch { repo.deleteNote(id) }

    /** Returns an error for the name field, or null when the rename was accepted. */
    fun renameTag(old: String, new: String): String? {
        TagOps.validate(new)?.let { return it }
        val target = Tags.parse(new).first()
        if (target != old) viewModelScope.launch {
            val n = repo.renameTag(old, target)
            _message.value = "Renamed #$old to #$target on $n ${if (n == 1) "note" else "notes"}."
        }
        return null
    }

    fun deleteTag(tag: String) = viewModelScope.launch {
        val n = repo.deleteTag(tag)
        _message.value = "Removed #$tag from $n ${if (n == 1) "note" else "notes"}."
    }

    /** Imports a .md / .txt file picked by the user as a new note. */
    fun importNote(resolver: android.content.ContentResolver, uri: android.net.Uri) = viewModelScope.launch {
        // The file is whatever the user picked: reading, splitting and saving it may fail, but only with a message.
        safely("The file could not be imported.") {
            when (val result = NoteFileIo.read(resolver, uri)) {
                is NoteFileIo.ReadResult.Failed -> _message.value = result.reason
                is NoteFileIo.ReadResult.Ok -> {
                    if (!NoteFiles.isImportable(result.file.fileName)) {
                        _message.value = "Only .md and .txt files can be imported."
                        return@safely
                    }
                    val imported = NoteFiles.fromFile(result.file.fileName, result.file.text)
                    if (imported.content.isBlank() && imported.title.isBlank()) {
                        _message.value = "The file is empty."
                        return@safely
                    }
                    repo.saveNote(Note(title = imported.title, content = imported.content))
                    _message.value = "Imported \"${imported.title}\"" + if (imported.truncated) " (cut to ${NoteFiles.MAX_CONTENT} characters)." else "."
                }
            }
            Unit
        }.messageOrNull()?.let { _message.value = it }
    }

    // ── Learning ──

    fun saveLearning(
        existing: LearningItem?, title: String, kind: String, author: String, total: String, done: String,
        status: String, url: String, notes: String,
    ): LearningFormErrors {
        val units = LearningRules.validateUnits(total, done)
        val errors = LearningFormErrors(
            title = Validate.name(title, "Title", max = 120),
            author = Validate.maxLength(author.trim(), 80, "Author"),
            total = units.total,
            done = units.done,
            url = Validate.url(url) ?: Validate.maxLength(url.trim(), 500, "Link"),
        )
        if (!errors.ok) return errors
        val totalUnits = LearningRules.parseUnits(total)!!
        val doneUnits = LearningRules.parseUnits(done)!!
        val item = (existing ?: LearningItem(title = title.trim())).copy(
            title = title.trim(), kind = kind, author = author.trim(), totalUnits = totalUnits, doneUnits = doneUnits,
            status = LearningRules.resolveStatus(status, doneUnits, totalUnits), url = url.trim(), notes = notes.trim().take(5000),
        )
        viewModelScope.launch { repo.saveLearning(item) }
        return errors
    }

    fun incrementLearning(id: String) = viewModelScope.launch { repo.incrementLearning(id) }
    fun deleteLearning(id: String) = viewModelScope.launch { repo.deleteLearning(id) }

    // ── Flashcards ──

    fun saveCard(existing: Flashcard?, deck: String, front: String, back: String): CardFormErrors {
        val errors = CardFormErrors(
            deck = Validate.name(KnowledgeText.deckName(deck), "Deck name", max = 60),
            front = Validate.required(front, "Front") ?: Validate.maxLength(front.trim(), 1000, "Front"),
            back = Validate.required(back, "Back") ?: Validate.maxLength(back.trim(), 2000, "Back"),
        )
        if (!errors.ok) return errors
        // A new card is due straight away so it can be learned today.
        val card = (existing ?: Flashcard(deck = "", front = "", back = "", dueDate = Dates.today()))
            .copy(deck = KnowledgeText.deckName(deck), front = front.trim(), back = back.trim())
        viewModelScope.launch { repo.saveCard(card) }
        return errors
    }

    fun deleteCard(id: String) = viewModelScope.launch { repo.deleteCard(id) }
    fun grade(id: String, grade: Grade) = viewModelScope.launch { repo.grade(id, grade, Dates.today()) }

    /** Returns an error message, or null when the rename was accepted. */
    fun renameDeck(oldName: String, newName: String): String? {
        val name = KnowledgeText.deckName(newName)
        Validate.name(name, "Deck name", max = 60)?.let { return it }
        if (name != oldName) viewModelScope.launch { repo.renameDeck(oldName, name) }
        return null
    }

    fun deleteDeck(name: String) = viewModelScope.launch { repo.deleteDeck(name) }
}
