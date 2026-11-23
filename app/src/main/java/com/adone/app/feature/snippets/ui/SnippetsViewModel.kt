package com.adone.app.feature.snippets.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.safely
import com.adone.app.feature.snippets.data.SnippetStore
import com.adone.app.feature.snippets.domain.Snippet
import com.adone.app.feature.snippets.domain.SnippetErrors
import com.adone.app.feature.snippets.domain.SnippetRules
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.UUID

data class SnippetsUiState(val loading: Boolean = true, val all: List<Snippet> = emptyList())

/**
 * The form being filled in. Kept here rather than in saved instance state: it survives rotation, and the
 * text of a sensitive snippet never leaves the app's own memory.
 */
data class SnippetDraft(
    val editingId: String? = null,
    val title: String = "",
    val text: String = "",
    val tag: String = "",
    val pinned: Boolean = false,
    val sensitive: Boolean = false,
    val errors: SnippetErrors = SnippetErrors(),
    /** Shown above the form, e.g. that pasted text was shortened. */
    val hint: String? = null,
)

class SnippetsViewModel(private val store: SnippetStore) : ViewModel() {
    val state: StateFlow<SnippetsUiState> =
        SnippetStore.revision.map { SnippetsUiState(loading = false, all = store.all()) }.stateInVm(viewModelScope, SnippetsUiState())

    var draft by mutableStateOf<SnippetDraft?>(null)
        private set

    /** One-line message for the snackbar; the screen clears it once shown. */
    var notice by mutableStateOf<String?>(null)

    fun startNew(text: String = "", hint: String? = null) {
        draft = SnippetDraft(text = text.take(SnippetRules.MAX_TEXT), hint = hint)
    }

    fun startEdit(s: Snippet) {
        draft = SnippetDraft(editingId = s.id, title = s.title, text = s.text, tag = s.tag, pinned = s.pinned, sensitive = s.sensitive)
    }

    fun edit(change: (SnippetDraft) -> SnippetDraft) {
        draft = draft?.let(change)
    }

    fun closeDraft() { draft = null }

    /** Validates the form; on success closes it and saves. */
    fun saveDraft() {
        val d = draft ?: return
        val errors = SnippetRules.validate(d.title, d.text, d.sensitive)
        if (!errors.ok) {
            draft = d.copy(errors = errors)
            return
        }
        val existing = state.value.all.firstOrNull { it.id == d.editingId }
        val snippet = SnippetRules.build(existing, UUID.randomUUID().toString(), d.title, d.text, d.tag, d.pinned, d.sensitive, System.currentTimeMillis())
        draft = null
        viewModelScope.launch {
            val saved = safely("The snippet could not be saved.") { store.save(snippet) }
            notice = when {
                saved.messageOrNull() != null -> saved.messageOrNull()
                saved.valueOrNull() == false -> "You have ${SnippetRules.MAX_SNIPPETS} snippets, which is the most AD ONE keeps. Delete one to add another."
                else -> null
            }
            // Nothing typed is lost when the save did not happen: the form comes back as it was.
            if (notice != null && draft == null) draft = d
        }
    }

    fun delete(id: String) {
        viewModelScope.launch { safely("The snippet could not be deleted.") { store.delete(id) }.messageOrNull()?.let { notice = it } }
    }

    fun setPinned(s: Snippet, pinned: Boolean) {
        viewModelScope.launch { safely("That did not work. Please try again.") { store.setPinned(s.id, pinned) }.messageOrNull()?.let { notice = it } }
    }
}
