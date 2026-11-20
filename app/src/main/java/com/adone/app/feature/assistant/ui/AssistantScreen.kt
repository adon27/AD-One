package com.adone.app.feature.assistant.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.adone.app.core.database.entity.InboxItem
import com.adone.app.core.database.entity.Reminder
import com.adone.app.core.database.entity.Repeat
import com.adone.app.core.reminders.Notifier
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DateInput
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.MODULES
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.TimeInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.util.Dates
import com.adone.app.feature.assistant.data.AssistantRepository
import com.adone.app.feature.assistant.domain.QuickAddParser
import com.adone.app.feature.assistant.domain.QuickAddResult
import com.adone.app.feature.assistant.domain.ReminderFormErrors
import com.adone.app.feature.assistant.domain.ReminderRules
import kotlinx.coroutines.launch
import java.time.LocalDateTime

private const val TAB_TODAY = 0
private const val TAB_REMINDERS = 1
private const val TAB_INBOX = 2

// Reminder form modes kept in saved state: "new", "quick", "edit:<id>", "reopen:<id>", "inbox:<id>".
private const val MODE_NEW = "new"
private const val MODE_QUICK = "quick"
private const val MODE_EDIT = "edit:"
private const val MODE_REOPEN = "reopen:"
private const val MODE_INBOX = "inbox:"

private fun repeatLabel(repeat: String): String = when (repeat) {
    Repeat.DAILY -> "Every day"
    Repeat.WEEKLY -> "Every week"
    Repeat.MONTHLY -> "Every month"
    Repeat.YEARLY -> "Every year"
    else -> "Does not repeat"
}

private fun launchSettings(context: Context, intent: Intent): Boolean = try {
    context.startActivity(intent)
    true
} catch (e: ActivityNotFoundException) {
    false
} catch (e: SecurityException) {
    false
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssistantScreen(onBack: () -> Unit) {
    val vm = adViewModel { AssistantViewModel(AssistantRepository(it)) }
    val state by vm.state.collectState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    fun say(message: String) { scope.launch { snackbar.showSnackbar(message) } }

    var tab by rememberSaveable { mutableStateOf(TAB_TODAY) }
    var quickText by rememberSaveable { mutableStateOf("") }
    var formMode by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteReminderId by rememberSaveable { mutableStateOf<String?>(null) }
    var newInbox by rememberSaveable { mutableStateOf(false) }
    var editInboxId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteInboxId by rememberSaveable { mutableStateOf<String?>(null) }

    // Permissions can change while the app is in the background, so they are re-read on every resume.
    var canNotify by remember { mutableStateOf(Notifier.canPost(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        canNotify = Notifier.canPost(context)
        vm.refresh()
    }

    fun toggleDone(r: Reminder) {
        when {
            !r.done -> vm.setDone(r, true)
            ReminderRules.canReopenDirectly(r.triggerAt, r.repeat, System.currentTimeMillis()) -> vm.setDone(r, false)
            else -> formMode = MODE_REOPEN + r.id
        }
    }

    ScreenScaffold(
        title = "Assistant",
        onBack = onBack,
        snackbar = snackbar,
        fab = {
            if (tab == TAB_INBOX) AddFab("Capture") { newInbox = true }
            else AddFab("New reminder") { formMode = MODE_NEW }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            PrimaryTabRow(selectedTabIndex = tab, containerColor = AdColors.Black, contentColor = AdColors.Blue) {
                val inboxLabel = if (state.openInbox > 0) "Inbox (${state.openInbox})" else "Inbox"
                listOf("Today", "Reminders", inboxLabel).forEachIndexed { i, label ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(label) }, modifier = Modifier.testTag("tab_$i"))
                }
            }
            if (state.loading) {
                CenterMessage("Loading…")
            } else when (tab) {
                TAB_TODAY -> TodayTab(
                    state, canNotify, quickText, { quickText = it }, vm,
                    onEditQuick = { formMode = MODE_QUICK },
                    onToggle = ::toggleDone,
                    onMessage = ::say,
                    onOpenExactAlarmSettings = {
                        val ok = launchSettings(context, Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")))
                        if (!ok) say("Could not open the alarm settings on this device.")
                    },
                    onOpenNotificationSettings = {
                        val ok = launchSettings(
                            context,
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                        )
                        if (!ok) say("Could not open the notification settings on this device.")
                    },
                )
                TAB_REMINDERS -> RemindersTab(
                    state,
                    onToggle = ::toggleDone,
                    onEdit = { formMode = MODE_EDIT + it.id },
                    onReopenWithNewTime = { formMode = MODE_REOPEN + it.id },
                    onDelete = { deleteReminderId = it.id },
                )
                else -> InboxTab(
                    state,
                    onSetProcessed = { item, processed -> vm.setProcessed(item, processed) },
                    onEdit = { editInboxId = it.id },
                    onDelete = { deleteInboxId = it.id },
                    onToReminder = { formMode = MODE_INBOX + it.id },
                    onToTask = { item ->
                        vm.convertToTask(item) { created -> say(if (created) "Task created in Calendar & Tasks." else "Could not create a task from this item.") }
                    },
                )
            }
        }
    }

    formMode?.let { mode ->
        ReminderFormHost(mode, state, quickText, vm, onClose = { formMode = null }, onSaved = {
            if (mode == MODE_QUICK) quickText = ""
            formMode = null
        })
    }
    state.reminder(deleteReminderId)?.let { r ->
        ConfirmDialog(
            title = "Delete reminder?",
            text = "\"${r.title}\" will be deleted and will not notify you.",
            onConfirm = { vm.deleteReminder(r.id); deleteReminderId = null },
            onDismiss = { deleteReminderId = null },
        )
    }
    if (newInbox) InboxForm(null, vm, onClose = { newInbox = false })
    state.inbox.firstOrNull { it.id == editInboxId }?.let { item -> InboxForm(item, vm, onClose = { editInboxId = null }) }
    state.inbox.firstOrNull { it.id == deleteInboxId }?.let { item ->
        ConfirmDialog(
            title = "Delete item?",
            text = "\"${item.text.take(80)}\" will be deleted.",
            onConfirm = { vm.deleteInbox(item.id); deleteInboxId = null },
            onDismiss = { deleteInboxId = null },
        )
    }
}

// ───────────────────────── Today ─────────────────────────

@Composable
private fun TodayTab(
    state: AssistantUiState, canNotify: Boolean, quickText: String, onQuickText: (String) -> Unit, vm: AssistantViewModel,
    onEditQuick: () -> Unit, onToggle: (Reminder) -> Unit, onMessage: (String) -> Unit,
    onOpenExactAlarmSettings: () -> Unit, onOpenNotificationSettings: () -> Unit,
) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (!canNotify) {
            item(key = "status_notifications") {
                StatusCard(
                    Icons.Filled.Notifications, "Notifications are off",
                    "Reminders cannot alert you until notifications are allowed for AD ONE.",
                    "Open notification settings", onOpenNotificationSettings, tag = "status_notifications",
                )
            }
        }
        if (!state.exactAlarmsAllowed) {
            item(key = "status_alarms") {
                StatusCard(
                    Icons.Filled.Warning, "Exact alarms are not allowed",
                    "Reminders may arrive several minutes late until \"Alarms & reminders\" is allowed for AD ONE.",
                    "Allow exact alarms", onOpenExactAlarmSettings, tag = "status_alarms",
                )
            }
        }
        item(key = "quick_add") { QuickAddCard(quickText, onQuickText, vm, onEditQuick, onMessage) }
        item(key = "h:briefing") { SectionHeader("Briefing · ${Dates.formatDay(state.today)}") }
        item(key = "briefing") {
            AdCard(Modifier.testTag("briefing")) {
                Text(state.briefing ?: "Preparing your briefing…", style = MaterialTheme.typography.bodyLarge)
            }
        }
        item(key = "h:due") { SectionHeader("Reminders due today (${state.dueToday.size})") }
        if (state.dueToday.isEmpty()) {
            item(key = "due_empty") {
                Text("No reminders are due today.", color = AdColors.TextDim, modifier = Modifier.padding(vertical = 8.dp))
            }
        }
        items(state.dueToday, key = { it.id }) { r ->
            val mine = r.sourceModule == AssistantRepository.SOURCE
            val module = MODULES.firstOrNull { it.route == r.sourceModule }?.title ?: "Assistant"
            val missed = r.triggerAt < System.currentTimeMillis()
            val day = Dates.epochDayOf(r.triggerAt)
            val time = if (day == state.today) Dates.formatTimeOf(r.triggerAt) else Dates.formatDateTime(r.triggerAt)
            ListRow(
                title = r.title,
                subtitle = listOfNotNull(if (missed) "Missed" else null, time, module, r.note.takeIf { it.isNotBlank() }).joinToString(" · "),
                leading = {
                    if (mine) DoneCheckbox(r, onToggle)
                    else Icon(Icons.Filled.Notifications, contentDescription = "Reminder from $module", tint = AdColors.Blue)
                },
            )
        }
    }
}

@Composable
private fun StatusCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, text: String,
    actionLabel: String, onAction: () -> Unit, tag: String,
) {
    AdCard(Modifier.padding(bottom = 8.dp).testTag(tag)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = "Warning", tint = AdColors.Warn)
            Spacer(Modifier.width(12.dp))
            Text(title, style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.height(6.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim)
        Spacer(Modifier.height(8.dp))
        Button(onClick = onAction) { Text(actionLabel) }
    }
}

@Composable
private fun QuickAddCard(text: String, onText: (String) -> Unit, vm: AssistantViewModel, onEdit: () -> Unit, onMessage: (String) -> Unit) {
    fun saveToInbox() {
        val error = vm.saveInbox(null, text)
        if (error == null) { onText(""); onMessage("Saved to Inbox.") } else onMessage(error)
    }
    AdCard(Modifier.testTag("quick_add")) {
        TextInput(text, onText, "Quick add", placeholder = "call mom tomorrow 6pm", maxLength = 200)
        if (text.isBlank()) {
            Text(
                "Type a reminder in plain words, e.g. \"in 45 min check oven\" or \"every monday 9am standup\".",
                style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
            )
            return@AdCard
        }
        val result = remember(text) { vm.parse(text) }
        Spacer(Modifier.height(4.dp))
        when (result) {
            is QuickAddResult.Parsed -> {
                Text("Remind me: ${result.title}", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag("quick_title"))
                Text(
                    QuickAddParser.describe(result, LocalDateTime.now()),
                    style = MaterialTheme.typography.bodyMedium, color = AdColors.BlueSoft, modifier = Modifier.testTag("quick_preview"),
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        // Parsed again at save time, so a preview that went stale can never save a past time.
                        when (val saved = vm.quickAdd(text)) {
                            is QuickAddResult.Parsed -> { onText(""); onMessage("Reminder set: ${QuickAddParser.describe(saved, LocalDateTime.now())}") }
                            is QuickAddResult.Invalid -> onMessage(saved.reason)
                            is QuickAddResult.NoTime -> onMessage("No time found — nothing was saved.")
                        }
                    }, modifier = Modifier.testTag("quick_save")) { Text("Save reminder") }
                    TextButton(onClick = onEdit, modifier = Modifier.testTag("quick_edit")) { Text("Edit") }
                }
            }
            is QuickAddResult.NoTime -> {
                Text(
                    "I could not find a time in that, so nothing is scheduled yet.",
                    style = MaterialTheme.typography.bodyMedium, color = AdColors.Warn, modifier = Modifier.testTag("quick_preview"),
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = ::saveToInbox, modifier = Modifier.testTag("quick_inbox")) { Text("Save to Inbox") }
                    TextButton(onClick = onEdit, modifier = Modifier.testTag("quick_edit")) { Text("Pick a time") }
                }
            }
            is QuickAddResult.Invalid -> {
                Text(result.reason, style = MaterialTheme.typography.bodyMedium, color = AdColors.Warn, modifier = Modifier.testTag("quick_preview"))
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = ::saveToInbox, modifier = Modifier.testTag("quick_inbox")) { Text("Save to Inbox") }
                    TextButton(onClick = onEdit, modifier = Modifier.testTag("quick_edit")) { Text("Pick a time") }
                }
            }
        }
    }
}

@Composable
private fun DoneCheckbox(r: Reminder, onToggle: (Reminder) -> Unit) {
    Checkbox(
        checked = r.done,
        onCheckedChange = { onToggle(r) },
        modifier = Modifier.testTag("reminder_check_${r.title}").semantics {
            contentDescription = if (r.done) "Mark ${r.title} as not done" else "Mark ${r.title} as done"
        },
    )
}

// ───────────────────────── Reminders ─────────────────────────

@Composable
private fun RemindersTab(
    state: AssistantUiState, onToggle: (Reminder) -> Unit, onEdit: (Reminder) -> Unit,
    onReopenWithNewTime: (Reminder) -> Unit, onDelete: (Reminder) -> Unit,
) {
    if (state.upcoming.isEmpty() && state.completed.isEmpty()) {
        EmptyState(Icons.Filled.Notifications, "No reminders yet", "Add a reminder here, or type one into Quick add on the Today tab.")
        return
    }
    val now = System.currentTimeMillis()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp)) {
        item(key = "h:upcoming") { SectionHeader("Upcoming (${state.upcoming.size})") }
        if (state.upcoming.isEmpty()) {
            item(key = "upcoming_empty") { Text("Nothing upcoming.", color = AdColors.TextDim, modifier = Modifier.padding(vertical = 8.dp)) }
        }
        items(state.upcoming, key = { it.id }) { r ->
            ListRow(
                title = r.title,
                subtitle = reminderSubtitle(r, now),
                leading = { DoneCheckbox(r, onToggle) },
                onClick = { onEdit(r) }, onEdit = { onEdit(r) }, onDelete = { onDelete(r) },
                extraMenu = listOf("Mark done" to { onToggle(r) }),
            )
        }
        if (state.completed.isNotEmpty()) {
            item(key = "h:completed") { SectionHeader("Completed (${state.completed.size})") }
        }
        items(state.completed, key = { it.id }) { r ->
            val direct = ReminderRules.canReopenDirectly(r.triggerAt, r.repeat, now)
            ListRow(
                title = r.title,
                subtitle = "Done · " + reminderSubtitle(r, now),
                leading = { DoneCheckbox(r, onToggle) },
                onClick = { onEdit(r) }, onEdit = { onEdit(r) }, onDelete = { onDelete(r) },
                extraMenu = listOf(
                    if (direct) "Mark not done" to { onToggle(r) }
                    else "Mark not done with a new time" to { onReopenWithNewTime(r) },
                ),
            )
        }
    }
}

private fun reminderSubtitle(r: Reminder, now: Long): String = listOfNotNull(
    if (!r.done && r.triggerAt < now) "Missed" else null,
    Dates.formatDateTime(r.triggerAt),
    if (r.repeat != Repeat.NONE) repeatLabel(r.repeat) else null,
    r.note.takeIf { it.isNotBlank() },
).joinToString(" · ")

/** Resolves a saved form mode to the record it refers to and shows the form once that record is loaded. */
@Composable
private fun ReminderFormHost(mode: String, state: AssistantUiState, quickText: String, vm: AssistantViewModel, onClose: () -> Unit, onSaved: () -> Unit) {
    when {
        mode == MODE_NEW -> ReminderForm(null, null, false, null, vm, onClose, onSaved)
        mode == MODE_QUICK -> ReminderForm(null, quickText, false, null, vm, onClose, onSaved)
        mode.startsWith(MODE_EDIT) -> state.reminder(mode.removePrefix(MODE_EDIT))?.let { ReminderForm(it, null, false, null, vm, onClose, onSaved) }
        mode.startsWith(MODE_REOPEN) -> state.reminder(mode.removePrefix(MODE_REOPEN))?.let { ReminderForm(it, null, true, null, vm, onClose, onSaved) }
        mode.startsWith(MODE_INBOX) -> state.inbox.firstOrNull { it.id == mode.removePrefix(MODE_INBOX) }
            ?.let { ReminderForm(null, it.text, false, it.id, vm, onClose, onSaved) }
    }
}

/**
 * Create / edit form. [seedText] (quick-add text or a captured inbox item) is run through the same
 * deterministic parser to pre-fill the fields; the user always confirms before anything is saved.
 */
@Composable
private fun ReminderForm(
    existing: Reminder?, seedText: String?, reopen: Boolean, inboxId: String?,
    vm: AssistantViewModel, onClose: () -> Unit, onSaved: () -> Unit,
) {
    val seed = remember { seedText?.takeIf { it.isNotBlank() }?.let { vm.parse(it) } }
    val seedSplit = remember { seedText?.let { ReminderRules.titleAndNotes(it) } }
    var title by rememberSaveable {
        mutableStateOf(
            existing?.title ?: when (seed) {
                is QuickAddResult.Parsed -> seed.title
                is QuickAddResult.NoTime -> seed.title
                else -> seedSplit?.first ?: ""
            }
        )
    }
    var note by rememberSaveable { mutableStateOf(existing?.note ?: seedSplit?.second?.take(ReminderRules.MAX_NOTE) ?: "") }
    var day by rememberSaveable {
        mutableStateOf<Long?>(
            when {
                existing != null && !reopen -> Dates.epochDayOf(existing.triggerAt)
                seed is QuickAddResult.Parsed -> seed.dateTime.toLocalDate().toEpochDay()
                seed is QuickAddResult.NoTime && seed.date != null -> seed.date.toEpochDay()
                else -> Dates.today()
            }
        )
    }
    var minute by rememberSaveable {
        mutableStateOf<Int?>(
            when {
                // Re-opening a reminder whose time has passed: the user must choose a new time.
                existing != null && !reopen -> Dates.minuteOfDayOf(existing.triggerAt)
                seed is QuickAddResult.Parsed -> seed.dateTime.hour * 60 + seed.dateTime.minute
                else -> null
            }
        )
    }
    var repeat by rememberSaveable {
        mutableStateOf(
            existing?.repeat ?: when (seed) {
                is QuickAddResult.Parsed -> seed.repeat
                is QuickAddResult.NoTime -> seed.repeat
                else -> Repeat.NONE
            }
        )
    }
    var errors by remember { mutableStateOf(ReminderFormErrors()) }

    FormDialog(
        title = when {
            reopen -> "Choose a new time"
            existing != null -> "Edit reminder"
            else -> "New reminder"
        },
        onDismiss = onClose,
        onSave = {
            errors = vm.saveReminder(existing, title, note, day, minute, repeat, reopen = reopen, inboxId = inboxId)
            if (errors.ok) onSaved()
        },
    ) {
        if (reopen) {
            Text("This reminder's time has passed. Pick a new time to make it active again.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        }
        if (existing?.done == true && !reopen) {
            Text("This reminder is completed. Editing it does not schedule it again.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        }
        TextInput(title, { title = it }, "Title", error = errors.title, maxLength = ReminderRules.MAX_TITLE)
        TextInput(note, { note = it }, "Note", singleLine = false, maxLength = ReminderRules.MAX_NOTE)
        DateInput("Date", day, { day = it }, error = errors.date)
        TimeInput("Time", minute, { minute = it }, error = errors.time)
        DropdownInput("Repeat", Repeat.all, repeat, { repeat = it }, optionLabel = { repeatLabel(it) })
    }
}

// ───────────────────────── Inbox ─────────────────────────

@Composable
private fun InboxTab(
    state: AssistantUiState, onSetProcessed: (InboxItem, Boolean) -> Unit, onEdit: (InboxItem) -> Unit, onDelete: (InboxItem) -> Unit,
    onToReminder: (InboxItem) -> Unit, onToTask: (InboxItem) -> Unit,
) {
    if (state.inbox.isEmpty()) {
        EmptyState(Icons.Filled.Inbox, "Inbox is empty", "Capture a thought now and decide later whether it becomes a reminder or a task.")
        return
    }
    val open = state.inbox.filter { !it.processed }
    val processed = state.inbox.filter { it.processed }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp)) {
        item(key = "h:open") { SectionHeader("To process (${open.size})") }
        if (open.isEmpty()) {
            item(key = "open_empty") { Text("Everything is processed.", color = AdColors.TextDim, modifier = Modifier.padding(vertical = 8.dp)) }
        }
        items(open, key = { it.id }) { item -> InboxRow(item, state.today, onSetProcessed, onEdit, onDelete, onToReminder, onToTask) }
        if (processed.isNotEmpty()) item(key = "h:processed") { SectionHeader("Processed (${processed.size})") }
        items(processed, key = { it.id }) { item -> InboxRow(item, state.today, onSetProcessed, onEdit, onDelete, onToReminder, onToTask) }
    }
}

@Composable
private fun InboxRow(
    item: InboxItem, today: Long, onSetProcessed: (InboxItem, Boolean) -> Unit, onEdit: (InboxItem) -> Unit, onDelete: (InboxItem) -> Unit,
    onToReminder: (InboxItem) -> Unit, onToTask: (InboxItem) -> Unit,
) {
    ListRow(
        title = item.text,
        subtitle = (if (item.processed) "Processed · " else "") + "Captured ${Dates.relative(Dates.epochDayOf(item.createdAt), today).lowercase()}",
        leading = {
            Checkbox(
                checked = item.processed,
                onCheckedChange = { onSetProcessed(item, it) },
                modifier = Modifier.semantics {
                    contentDescription = if (item.processed) "Mark as not processed" else "Mark as processed"
                },
            )
        },
        onClick = { onEdit(item) }, onEdit = { onEdit(item) }, onDelete = { onDelete(item) },
        extraMenu = listOf(
            "Convert to reminder" to { onToReminder(item) },
            "Convert to task" to { onToTask(item) },
            (if (item.processed) "Mark unprocessed" else "Mark processed") to { onSetProcessed(item, !item.processed) },
        ),
    )
}

@Composable
private fun InboxForm(existing: InboxItem?, vm: AssistantViewModel, onClose: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(existing?.text ?: "") }
    var error by remember { mutableStateOf<String?>(null) }
    FormDialog(
        title = if (existing == null) "Capture" else "Edit item",
        onDismiss = onClose,
        onSave = {
            error = vm.saveInbox(existing, text)
            if (error == null) onClose()
        },
    ) {
        TextInput(text, { text = it }, "Text", error = error, singleLine = false, minLines = 3, maxLength = ReminderRules.MAX_INBOX)
    }
}
