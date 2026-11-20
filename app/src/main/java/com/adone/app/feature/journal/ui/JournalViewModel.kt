package com.adone.app.feature.journal.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.JournalEntry
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.Dates
import com.adone.app.feature.journal.data.JournalRepository
import com.adone.app.feature.journal.domain.JournalStats
import com.adone.app.feature.journal.domain.MoodPoint
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class JournalUiState(
    /** True until both the entries and the lock setting have been read; nothing may be shown before that. */
    val loading: Boolean = true,
    val lockEnabled: Boolean = false,
    val today: Long = Dates.today(),
    val entries: List<JournalEntry> = emptyList(),
    val entriesThisMonth: Int = 0,
    val averageMood: Double? = null,
    val streak: Int = 0,
    /** Last 14 days as (day-of-month label, average mood or 0). */
    val moodChart: List<Pair<String, Float>> = emptyList(),
)

data class JournalFormErrors(val date: String? = null, val title: String? = null, val content: String? = null, val mood: String? = null) {
    val ok get() = date == null && title == null && content == null && mood == null
}

class JournalViewModel(private val repo: JournalRepository) : ViewModel() {
    /**
     * Set by a successful authentication, cleared whenever the app goes to the background.
     * Snapshot state (not a Flow) so that clearing it takes effect synchronously, before the next frame.
     * It lives in the ViewModel so a rotation does not ask again, while a new visit (new ViewModel) always does.
     */
    var unlocked by mutableStateOf(false)
        private set

    val state: StateFlow<JournalUiState> =
        combine(repo.observeEntries(), repo.observeLockEnabled()) { entries, lockEnabled ->
            val today = Dates.today()
            val points = entries.map { MoodPoint(it.date, it.mood) }
            val dates = entries.map { it.date }
            JournalUiState(
                loading = false,
                lockEnabled = lockEnabled,
                today = today,
                entries = entries,
                entriesThisMonth = JournalStats.entriesInMonth(dates, today),
                averageMood = JournalStats.averageMood(points, today),
                streak = JournalStats.currentStreak(dates, today),
                moodChart = JournalStats.dailyMood(points, today).map { (day, v) -> Dates.date(day).dayOfMonth.toString() to v },
            )
        }.stateInVm(viewModelScope, JournalUiState())

    fun onAuthenticated() { unlocked = true }
    fun lock() { unlocked = false }

    /** Turning the lock on keeps the current view open; the next visit will ask. */
    fun setLockEnabled(enabled: Boolean) {
        if (enabled) unlocked = true
        viewModelScope.launch { repo.setLock(enabled) }
    }

    fun validate(date: Long?, title: String, content: String, mood: Int) = JournalFormErrors(
        date = JournalStats.validateDate(date, Dates.today()),
        title = JournalStats.validateTitle(title),
        content = JournalStats.validateContent(content),
        mood = JournalStats.validateMood(mood),
    )

    /** Returns the validation result; saves only when valid. */
    fun save(existing: JournalEntry?, date: Long?, title: String, content: String, mood: Int, tags: String): JournalFormErrors {
        val errors = validate(date, title, content, mood)
        if (!errors.ok) return errors
        val entry = (existing ?: JournalEntry(date = date!!, content = content.trim())).copy(
            date = date!!, title = title.trim(), content = content.trim(), mood = mood, tags = JournalStats.normaliseTags(tags),
        )
        viewModelScope.launch { repo.save(entry) }
        return errors
    }

    fun delete(id: String) = viewModelScope.launch { repo.delete(id) }
}
