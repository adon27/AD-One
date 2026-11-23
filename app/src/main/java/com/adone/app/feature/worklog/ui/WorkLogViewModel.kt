package com.adone.app.feature.worklog.ui

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.util.Money
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.worklog.data.WorkStore
import com.adone.app.feature.worklog.domain.WorkData
import com.adone.app.feature.worklog.domain.WorkEntry
import com.adone.app.feature.worklog.domain.WorkExport
import com.adone.app.feature.worklog.domain.WorkFormErrors
import com.adone.app.feature.worklog.domain.WorkRules
import com.adone.app.feature.worklog.domain.WorkTimer
import com.adone.app.feature.worklog.domain.WorklogClientNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.util.UUID

class WorkLogViewModel(private val store: WorkStore, private val appContext: Context) : ViewModel() {
    /** Null while the file is being read. */
    val data: StateFlow<WorkData?> = store.state

    /** A message to show once; the screen sets it back to null. */
    var notice by mutableStateOf<String?>(null)

    /** Client names offered by the rest of the app (may be empty). */
    var clientNames by mutableStateOf<List<String>>(emptyList())
        private set

    init {
        // Loads at start, and again whenever the file was erased or restored from outside.
        viewModelScope.launch { store.state.collect { if (it == null) store.load() } }
        viewModelScope.launch {
            clientNames = safelyOrNull { WorklogClientNames.provider?.names(appContext) }.orEmpty().take(300)
        }
    }

    private fun change(block: (WorkData) -> WorkData) = viewModelScope.launch { if (!store.update(block)) notice = SAVE_FAILED }

    /** Returns the validation result; saves only when valid. */
    fun save(existing: WorkEntry?, day: Long?, client: String, task: String, duration: String, billable: Boolean, rate: String, tags: String, ticket: String): WorkFormErrors {
        val errors = WorkRules.validate(client, task, duration, rate, day)
        if (!errors.ok) return errors
        if (day == null) return errors.copy(day = "Pick a date")
        val minutes = WorkRules.parseDuration(duration) ?: return errors.copy(duration = "Enter how long it took, e.g. 1h 30m")
        if (existing == null && (data.value?.entries?.size ?: 0) >= WorkRules.MAX_ENTRIES) { notice = FULL; return errors }
        val now = System.currentTimeMillis()
        val entry = WorkEntry(
            id = existing?.id ?: UUID.randomUUID().toString(), day = day,
            client = WorkRules.clean(client, WorkRules.MAX_CLIENT), task = WorkRules.clean(task, WorkRules.MAX_TASK), minutes = minutes,
            billable = billable, rateMinor = if (rate.isBlank()) 0 else Money.parse(rate) ?: 0, tags = WorkRules.parseTags(tags),
            ticket = WorkRules.clean(ticket, WorkRules.MAX_TICKET), createdAt = existing?.createdAt ?: now, updatedAt = now,
        )
        change { d ->
            when {
                d.entries.any { it.id == entry.id } -> d.copy(entries = d.entries.map { if (it.id == entry.id) entry else it })
                d.entries.size >= WorkRules.MAX_ENTRIES -> d
                else -> d.copy(entries = d.entries + entry)
            }
        }
        return errors
    }

    fun delete(id: String) = change { d -> d.copy(entries = d.entries.filter { it.id != id }) }

    /** The same work again, dated [today]. */
    fun repeat(e: WorkEntry, today: Long) {
        if ((data.value?.entries?.size ?: 0) >= WorkRules.MAX_ENTRIES) { notice = FULL; return }
        val now = System.currentTimeMillis()
        val copy = e.copy(id = UUID.randomUUID().toString(), day = today.coerceIn(WorkRules.MIN_DAY, WorkRules.MAX_DAY), createdAt = now, updatedAt = now)
        change { d -> if (d.entries.size >= WorkRules.MAX_ENTRIES) d else d.copy(entries = d.entries + copy) }
        notice = "Logged again for today"
    }

    /** Starts the timer; returns the validation result. A timer that is already running is left alone. */
    fun startTimer(client: String, task: String, billable: Boolean, rate: String, tags: String, ticket: String): WorkFormErrors {
        val errors = WorkRules.validate(client, task, null, rate, null, taskRequired = false)
        if (!errors.ok) return errors
        val timer = WorkTimer(
            startedAt = System.currentTimeMillis(), client = WorkRules.clean(client, WorkRules.MAX_CLIENT), task = WorkRules.clean(task, WorkRules.MAX_TASK),
            billable = billable, rateMinor = if (rate.isBlank()) 0 else Money.parse(rate) ?: 0, tags = WorkRules.parseTags(tags), ticket = WorkRules.clean(ticket, WorkRules.MAX_TICKET),
        )
        change { d -> if (d.timer != null) d else d.copy(timer = timer) }
        return errors
    }

    /** Stops the timer and logs the time: one entry per calendar day it ran on. */
    fun stopTimer() = viewModelScope.launch {
        val now = System.currentTimeMillis()
        var saved = 0
        var full = false
        val ok = store.update { d ->
            val t = d.timer ?: return@update d
            val made = WorkRules.timerEntries(t, now, ZoneId.systemDefault()) { UUID.randomUUID().toString() }
            if (made.isEmpty() || d.entries.size + made.size > WorkRules.MAX_ENTRIES) { full = made.isNotEmpty(); d }
            else { saved = made.sumOf { it.minutes }; d.copy(entries = d.entries + made, timer = null) }
        }
        notice = when {
            !ok -> SAVE_FAILED
            full -> FULL
            saved > 0 -> "Logged ${WorkRules.durationText(saved)}"
            else -> null
        }
    }

    fun discardTimer() = change { d -> d.copy(timer = null) }

    /** Writes the entries of [from]..[to] to a file the user picked: a spreadsheet (CSV) or a text report. */
    fun export(uri: Uri, from: Long, to: Long, csv: Boolean, currency: String) = viewModelScope.launch {
        val list = WorkRules.inRange(store.load().entries, from, to)
        val text = safelyOrNull { withContext(Dispatchers.Default) { if (csv) WorkExport.csv(list) else WorkExport.report(list, from, to, currency) } }
        notice = if (text != null && store.writeTo(appContext, uri, text, bom = csv)) {
            if (list.size == 1) "Exported 1 entry" else "Exported ${list.size} entries"
        } else "The file could not be written"
    }

    companion object {
        const val SAVE_FAILED = "Could not save. Check the free storage on this phone and try again."
        const val FULL = "The work log is full. Export and delete old entries to make room."
    }
}
