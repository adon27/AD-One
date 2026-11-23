package com.adone.app.feature.runbooks.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.feature.runbooks.data.RunbooksStore
import com.adone.app.feature.runbooks.domain.Run
import com.adone.app.feature.runbooks.domain.Runbook
import com.adone.app.feature.runbooks.domain.RunbookRules
import com.adone.app.feature.runbooks.domain.RunbookTemplate
import com.adone.app.feature.runbooks.domain.RunbooksData
import com.adone.app.feature.runbooks.domain.Step
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.UUID

/** Used by the list, one runbook's screen and one run's screen; all look at the same store. */
class RunbooksViewModel(private val store: RunbooksStore) : ViewModel() {
    /** Null while the file is being read. */
    val data: StateFlow<RunbooksData?> = store.state

    /** A message to show once; the screen sets it back to null. */
    var notice by mutableStateOf<String?>(null)

    init {
        // Loads at start, and again whenever the file was erased or restored from outside.
        viewModelScope.launch { store.state.collect { if (it == null) store.load() } }
    }

    private fun newId() = UUID.randomUUID().toString()

    /** Saves; [then] runs on the main thread once the change is on disk. */
    private fun change(then: () -> Unit = {}, block: (RunbooksData) -> RunbooksData) = viewModelScope.launch {
        if (store.update(block)) then() else notice = SAVE_FAILED
    }

    private fun changeBook(id: String, block: (Runbook) -> Runbook) = change { d ->
        d.copy(runbooks = d.runbooks.map { if (it.id == id) block(it).copy(updatedAt = System.currentTimeMillis()) else it })
    }

    private fun changeRun(id: String, block: (Run) -> Run) = change { d -> d.copy(runs = d.runs.map { if (it.id == id) block(it) else it }) }

    private fun booksFull(): Boolean {
        if ((data.value?.runbooks?.size ?: 0) < RunbookRules.MAX_RUNBOOKS) return false
        notice = "You have ${RunbookRules.MAX_RUNBOOKS} runbooks, which is the most AD ONE keeps. Delete one you no longer use."
        return true
    }

    private fun add(book: Runbook, then: () -> Unit) = change(then) { d ->
        if (d.runbooks.size >= RunbookRules.MAX_RUNBOOKS) d else d.copy(runbooks = d.runbooks + book)
    }

    /** Returns the title's error, or null when it was saved. [onSaved] gets the runbook's id. */
    fun saveBook(existing: Runbook?, title: String, description: String, tag: String, onSaved: (String) -> Unit = {}): String? {
        RunbookRules.titleError(title)?.let { return it }
        val t = RunbookRules.clean(title, RunbookRules.MAX_TITLE)
        val desc = RunbookRules.clean(description, RunbookRules.MAX_DESCRIPTION, multiline = true)
        val tg = RunbookRules.clean(tag, RunbookRules.MAX_TAG)
        if (existing != null) {
            changeBook(existing.id) { it.copy(title = t, description = desc, tag = tg) }
            onSaved(existing.id)
        } else if (!booksFull()) {
            val now = System.currentTimeMillis()
            val book = Runbook(id = newId(), title = t, description = desc, tag = tg, createdAt = now, updatedAt = now)
            add(book) { onSaved(book.id) }
        }
        return null
    }

    fun deleteBook(id: String) = change { d -> d.copy(runbooks = d.runbooks.filter { it.id != id }) }

    fun addTemplate(t: RunbookTemplate) {
        if (booksFull()) return
        val book = RunbookRules.fromTemplate(t, data.value?.runbooks.orEmpty().map { it.title }, System.currentTimeMillis(), ::newId)
        add(book) { notice = "Added \"${book.title}\"" }
    }

    fun duplicate(source: Runbook, onDone: (String) -> Unit = {}) {
        if (booksFull()) return
        val copy = RunbookRules.duplicate(source, data.value?.runbooks.orEmpty().map { it.title }, System.currentTimeMillis(), ::newId)
        add(copy) { notice = "Copied as \"${copy.title}\""; onDone(copy.id) }
    }

    /** Returns the step's error, or null when it was saved. */
    fun saveStep(book: Runbook, existing: Step?, text: String, note: String, command: String): String? {
        RunbookRules.stepError(text)?.let { return it }
        if (existing == null && book.steps.size >= RunbookRules.MAX_STEPS) { notice = "A runbook can have at most ${RunbookRules.MAX_STEPS} steps."; return null }
        val step = RunbookRules.step(existing?.id ?: newId(), text, note, command)
        changeBook(book.id) { b ->
            when {
                b.steps.any { it.id == step.id } -> b.copy(steps = b.steps.map { if (it.id == step.id) step else it })
                b.steps.size >= RunbookRules.MAX_STEPS -> b
                else -> b.copy(steps = b.steps + step)
            }
        }
        return null
    }

    fun deleteStep(bookId: String, stepId: String) = changeBook(bookId) { b -> b.copy(steps = b.steps.filter { it.id != stepId }) }

    /** Moves the step one place up (-1) or down (+1). */
    fun moveStep(bookId: String, stepId: String, by: Int) = changeBook(bookId) { b ->
        val from = b.steps.indexOfFirst { it.id == stepId }
        b.copy(steps = RunbookRules.move(b.steps, from, from + by))
    }

    fun startRun(book: Runbook, onStarted: (String) -> Unit) {
        if (book.steps.isEmpty()) { notice = "Add at least one step before running it."; return }
        val run = RunbookRules.startRun(book, System.currentTimeMillis(), newId())
        change({ onStarted(run.id) }) { d -> d.copy(runs = RunbookRules.withRun(d.runs, run)) }
    }

    fun toggleStep(runId: String, index: Int) = changeRun(runId) { RunbookRules.toggle(it, index, System.currentTimeMillis()) }

    fun setRunNote(runId: String, note: String) = changeRun(runId) { it.copy(note = RunbookRules.clean(note, RunbookRules.MAX_NOTE, multiline = true)) }

    fun finishRun(runId: String) = changeRun(runId) { RunbookRules.finish(it, System.currentTimeMillis()) }

    fun reopenRun(runId: String) = changeRun(runId) { RunbookRules.reopen(it) }

    fun deleteRun(runId: String) = change { d -> d.copy(runs = d.runs.filter { it.id != runId }) }

    companion object {
        const val SAVE_FAILED = "Could not save. Check the free storage on this phone and try again."
    }
}
