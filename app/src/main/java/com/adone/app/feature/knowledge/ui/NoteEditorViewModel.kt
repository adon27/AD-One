package com.adone.app.feature.knowledge.ui

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.Note
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.knowledge.data.KnowledgeRepository
import com.adone.app.feature.knowledge.data.NoteFileIo
import com.adone.app.feature.knowledge.domain.Markdown
import com.adone.app.feature.knowledge.domain.NoteFiles
import com.adone.app.feature.knowledge.domain.Tags
import com.adone.app.feature.knowledge.domain.TextHistory
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class NoteEditorState(
    val loading: Boolean = true,
    /** The note was deleted elsewhere (or the id is unknown). */
    val missing: Boolean = false,
    val title: String = "",
    val content: String = "",
    val tags: String = "",
    val pinned: Boolean = false,
    val archived: Boolean = false,
    /** False while there are changes that have not been written yet. */
    val saved: Boolean = true,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    /** Bumped whenever [content] is changed by something other than typing (undo, redo, ticking a box). */
    val contentRevision: Int = 0,
    val message: String? = null,
)

/**
 * Backs the full-screen note editor. Every change is saved automatically a moment after typing stops
 * (and immediately when the screen is left), so there is no Save button. A new note is created in the
 * database the first time it has any text.
 */
class NoteEditorViewModel(private val repo: KnowledgeRepository, noteId: String?) : ViewModel() {
    private val _state = MutableStateFlow(NoteEditorState(loading = noteId != null))
    val state: StateFlow<NoteEditorState> = _state.asStateFlow()

    private var base: Note? = null
    private var history = TextHistory("")
    private var saveJob: Job? = null
    private val writeLock = Mutex()
    private var deleted = false

    init {
        if (noteId != null) viewModelScope.launch {
            val note = repo.getNote(noteId)
            if (note == null) {
                _state.update { it.copy(loading = false, missing = true) }
            } else {
                base = note
                history = TextHistory(note.content)
                _state.update {
                    it.copy(loading = false, title = note.title, content = note.content, tags = note.tags, pinned = note.pinned, archived = note.archived)
                }
            }
        }
    }

    private fun changed() {
        _state.update { it.copy(saved = false, canUndo = history.canUndo, canRedo = history.canRedo) }
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(AUTOSAVE_DELAY_MS)
            persist()
        }
    }

    fun onTitle(value: String) {
        if (value.length > NoteFiles.MAX_TITLE || value.contains('\n')) return
        _state.update { it.copy(title = value) }
        changed()
    }

    fun onTags(value: String) {
        if (value.length > 300) return
        _state.update { it.copy(tags = value) }
        changed()
    }

    /** Returns false when the text was rejected because it is too long. */
    fun onContent(value: String): Boolean {
        if (value.length > NoteFiles.MAX_CONTENT) {
            _state.update { it.copy(message = "A note can hold up to ${NoteFiles.MAX_CONTENT} characters.") }
            return false
        }
        if (value == _state.value.content) return true
        history.edit(value, System.currentTimeMillis())
        _state.update { it.copy(content = value) }
        changed()
        return true
    }

    private fun replaceContent(value: String) {
        _state.update { it.copy(content = value, contentRevision = it.contentRevision + 1) }
        changed()
    }

    fun undo() { history.undo()?.let { replaceContent(it) } }
    fun redo() { history.redo()?.let { replaceContent(it) } }

    /** Ticks a checklist item from the preview. */
    fun toggleCheck(line: Int) {
        val next = Markdown.toggleCheck(_state.value.content, line)
        if (next == _state.value.content) return
        history.edit(next, System.currentTimeMillis())
        replaceContent(next)
    }

    fun setPinned(pinned: Boolean) { _state.update { it.copy(pinned = pinned) }; changed() }

    fun setArchived(archived: Boolean) {
        _state.update { it.copy(archived = archived, pinned = if (archived) false else it.pinned) }
        changed()
    }

    private suspend fun persist() = writeLock.withLock {
        if (deleted) return@withLock
        val s = _state.value
        if (s.loading || s.missing) return@withLock
        val existing = base
        // Nothing typed into a new note yet: do not create an empty row.
        if (existing == null && s.title.isBlank() && s.content.isBlank()) return@withLock
        val note = (existing ?: Note(title = "")).copy(
            title = NoteFiles.resolveTitle(s.title, s.content), content = s.content, tags = Tags.normalise(s.tags),
            pinned = s.pinned, archived = s.archived,
        )
        repo.saveNote(note)
        base = note
        // Only report "saved" when nothing changed while writing.
        _state.update { if (it.title == s.title && it.content == s.content && it.tags == s.tags && it.pinned == s.pinned && it.archived == s.archived) it.copy(saved = true) else it }
    }

    /** Writes pending changes now. Safe to call when leaving: it finishes even if the screen is gone. */
    fun flush() {
        if (_state.value.saved) return
        saveJob?.cancel()
        viewModelScope.launch(NonCancellable) { persist() }
    }

    fun delete(onDone: () -> Unit) {
        saveJob?.cancel()
        deleted = true
        viewModelScope.launch(NonCancellable) {
            writeLock.withLock { base?.let { repo.deleteNote(it.id) } }
            onDone()
        }
    }

    fun export(resolver: ContentResolver, uri: Uri, markdown: Boolean) = viewModelScope.launch {
        val s = _state.value
        val ok = safelyOrNull {
            val title = NoteFiles.resolveTitle(s.title, s.content)
            val text = if (markdown) NoteFiles.markdown(title, s.content) else NoteFiles.plainText(title, s.content)
            NoteFileIo.write(resolver, uri, text)
        } ?: false
        _state.update { it.copy(message = if (ok) "Note exported." else "Export failed. The file could not be written.") }
    }

    fun messageShown() = _state.update { it.copy(message = null) }

    companion object { const val AUTOSAVE_DELAY_MS = 700L }
}
