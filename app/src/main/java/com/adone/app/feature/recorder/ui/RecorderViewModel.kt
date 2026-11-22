package com.adone.app.feature.recorder.ui

import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.Recording
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.Validate
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.recorder.RecorderService
import com.adone.app.feature.recorder.data.RecorderRepository
import com.adone.app.feature.recorder.domain.RecNames
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File

data class RecorderUiState(
    val loading: Boolean = true,
    val recordings: List<Recording> = emptyList(),
    /** Free space in the recordings folder, refreshed whenever the library changes. */
    val freeBytes: Long = 0,
)

data class RecordingFormErrors(val title: String? = null, val note: String? = null) {
    val ok get() = title == null && note == null
}

class RecorderViewModel(private val repo: RecorderRepository) : ViewModel() {

    val state: StateFlow<RecorderUiState> =
        repo.observeAll().map { RecorderUiState(loading = false, recordings = it, freeBytes = repo.freeBytes()) }
            .stateInVm(viewModelScope, RecorderUiState())

    private val _message = MutableStateFlow<String?>(null)
    /** One-line result of the last background action (export, share, recovery), shown as a snackbar. */
    val message: StateFlow<String?> = _message.asStateFlow()
    fun messageShown() { _message.value = null }

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    init {
        viewModelScope.launch {
            // Adopt files left behind by a crash, but never while a recording is being written.
            if (!RecorderService.state.value.isActive) {
                // Recovery is a convenience: if it fails the library still opens, and it is tried again next time.
                val n = safelyOrNull { repo.adoptOrphans() } ?: 0
                if (n > 0) _message.value = if (n == 1) "Recovered 1 unfinished recording." else "Recovered $n unfinished recordings."
            }
        }
    }

    fun freeBytes(): Long = repo.freeBytes()
    fun fileOf(rec: Recording): File? = repo.fileOf(rec)

    fun saveDetails(rec: Recording, title: String, note: String): RecordingFormErrors {
        val errors = RecordingFormErrors(
            title = Validate.name(title, "Name", max = RecNames.MAX_TITLE),
            note = Validate.maxLength(note.trim(), 1000, "Note"),
        )
        if (!errors.ok) return errors
        viewModelScope.launch { repo.save(rec.copy(title = RecNames.cleanTitle(title, rec.title), note = note.trim())) }
        return errors
    }

    fun delete(rec: Recording) = viewModelScope.launch { repo.delete(rec) }

    /** Prepares the share copy off the main thread, then hands the chooser intent to [launch]. */
    fun share(rec: Recording, launch: (Intent) -> Unit) = viewModelScope.launch {
        _busy.value = true
        // "busy" is cleared in a finally: a failed copy must not leave the progress state on the screen for ever.
        val intent = try { safelyOrNull { repo.shareIntent(rec) } } finally { _busy.value = false }
        if (intent == null) _message.value = "The audio file is missing and cannot be shared."
        else if (safelyOrNull { launch(intent) } == null) _message.value = "No app could be opened to share the recording."
    }

    fun export(rec: Recording, target: Uri) = viewModelScope.launch {
        _busy.value = true
        val ok = try { safelyOrNull { repo.exportTo(rec, target) } ?: false } finally { _busy.value = false }
        _message.value = if (ok) "Exported \"${rec.title}\"." else "Export failed. The file could not be written."
    }
}
