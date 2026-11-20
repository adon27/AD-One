package com.adone.app.feature.assistant.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.InboxItem
import com.adone.app.core.database.entity.Reminder
import com.adone.app.core.database.entity.Repeat
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.Dates
import com.adone.app.feature.assistant.data.AssistantRepository
import com.adone.app.feature.assistant.domain.QuickAddParser
import com.adone.app.feature.assistant.domain.QuickAddResult
import com.adone.app.feature.assistant.domain.ReminderFormErrors
import com.adone.app.feature.assistant.domain.ReminderRules
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.time.LocalDateTime

data class AssistantUiState(
    val loading: Boolean = true,
    val today: Long = Dates.today(),
    /** User reminders that are still pending, soonest first. */
    val upcoming: List<Reminder> = emptyList(),
    /** User reminders that are done, most recent first. */
    val completed: List<Reminder> = emptyList(),
    /** Pending reminders of every module that are due today. */
    val dueToday: List<Reminder> = emptyList(),
    val inbox: List<InboxItem> = emptyList(),
    /** Deterministic briefing text; null while it is being composed. */
    val briefing: String? = null,
    val exactAlarmsAllowed: Boolean = true,
) {
    val openInbox get() = inbox.count { !it.processed }
    fun reminder(id: String?): Reminder? = (upcoming + completed).firstOrNull { it.id == id }
}

class AssistantViewModel(private val repo: AssistantRepository) : ViewModel() {
    private val briefing = MutableStateFlow<String?>(null)
    private val exactAlarms = MutableStateFlow(repo.canScheduleExact())

    val state: StateFlow<AssistantUiState> = combine(
        repo.observeUserReminders(), repo.observePending(), repo.observeInbox(), briefing, exactAlarms,
    ) { mine, pending, inbox, text, exact ->
        val today = Dates.today()
        AssistantUiState(
            loading = false,
            today = today,
            upcoming = mine.filter { !it.done }.sortedBy { it.triggerAt },
            completed = mine.filter { it.done }.sortedByDescending { it.lastFiredAt ?: it.triggerAt },
            dueToday = pending.filter { Dates.epochDayOf(it.triggerAt) <= today },
            inbox = inbox,
            briefing = text,
            exactAlarmsAllowed = exact,
        )
    }.stateInVm(viewModelScope, AssistantUiState())

    init { refresh() }

    /** Re-reads everything that can change outside the app's own database: system permissions and the briefing. */
    fun refresh() {
        exactAlarms.value = repo.canScheduleExact()
        viewModelScope.launch { briefing.value = repo.briefing() }
    }

    fun validateReminder(title: String, day: Long?, minute: Int?, repeat: String, active: Boolean): ReminderFormErrors {
        val now = System.currentTimeMillis()
        return ReminderRules.validate(title, day, minute, repeat, Dates.epochDayOf(now), Dates.minuteOfDayOf(now), active)
    }

    /**
     * Returns the validation result; saves only when valid. [reopen] switches a completed reminder back to
     * pending (it then has to be in the future); [inboxId] marks the captured item it came from as processed.
     */
    fun saveReminder(
        existing: Reminder?, title: String, note: String, day: Long?, minute: Int?, repeat: String,
        reopen: Boolean = false, inboxId: String? = null,
    ): ReminderFormErrors {
        val safeRepeat = if (repeat in Repeat.all) repeat else Repeat.NONE
        val done = existing?.done == true && !reopen
        val errors = validateReminder(title, day, minute, safeRepeat, active = !done)
        if (!errors.ok) return errors
        val triggerAt = Dates.toMillis(day!!, minute!!)
        val reminder = (existing ?: Reminder(title = title.trim(), triggerAt = triggerAt)).copy(
            title = title.trim(), note = note.trim().take(ReminderRules.MAX_NOTE), triggerAt = triggerAt,
            repeat = safeRepeat, done = done,
        )
        viewModelScope.launch {
            repo.saveReminder(reminder)
            if (inboxId != null) repo.setProcessed(inboxId, true)
            refresh()
        }
        return errors
    }

    /** Parses the quick-add text against the current time. Pure; nothing is saved. */
    fun parse(text: String): QuickAddResult = QuickAddParser.parse(text, LocalDateTime.now())

    /**
     * Saves the quick-add text as a reminder when it parses to a complete, future reminder.
     * Returns the parse result so the screen can show what was saved or why nothing was.
     */
    fun quickAdd(text: String): QuickAddResult {
        val result = parse(text)
        if (result is QuickAddResult.Parsed) {
            val triggerAt = result.dateTime.atZone(Dates.zone()).toInstant().toEpochMilli()
            viewModelScope.launch {
                repo.saveReminder(Reminder(title = result.title, triggerAt = triggerAt, repeat = result.repeat))
                refresh()
            }
        }
        return result
    }

    fun deleteReminder(id: String) = viewModelScope.launch { repo.deleteReminder(id) }
    fun setDone(reminder: Reminder, done: Boolean) = viewModelScope.launch { repo.setDone(reminder.id, done) }

    /** Returns an error message, or null when the item was saved. */
    fun saveInbox(existing: InboxItem?, text: String): String? {
        val error = ReminderRules.validateInboxText(text)
        if (error != null) return error
        val item = (existing ?: InboxItem(text = text.trim())).copy(text = text.trim())
        viewModelScope.launch { repo.saveInboxItem(item) }
        return null
    }

    fun deleteInbox(id: String) = viewModelScope.launch { repo.deleteInboxItem(id) }
    fun setProcessed(item: InboxItem, processed: Boolean) = viewModelScope.launch { repo.setProcessed(item.id, processed) }

    fun convertToTask(item: InboxItem, onDone: (Boolean) -> Unit) = viewModelScope.launch {
        val created = repo.convertToTask(item.id)
        refresh()
        onDone(created)
    }
}
