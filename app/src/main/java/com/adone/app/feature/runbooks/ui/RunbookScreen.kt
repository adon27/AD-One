package com.adone.app.feature.runbooks.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.LabeledProgress
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.tagsAsIds
import com.adone.app.core.util.Dates
import com.adone.app.feature.runbooks.data.RunbooksStore
import com.adone.app.feature.runbooks.domain.RunbookRules
import com.adone.app.feature.runbooks.domain.Step
import kotlinx.coroutines.delay

/** A command to copy: monospace, tap to copy. */
@Composable
private fun CommandBlock(command: String, onCopy: (String) -> Unit) {
    Text(
        command, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = AdColors.BlueSoft,
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
            .clickable(role = Role.Button, onClickLabel = "Copy command") { onCopy(command) }
            .padding(vertical = 6.dp).testTag("runbooks_command"),
    )
}

/** One runbook: its steps (add, edit, reorder, delete), and Run, Duplicate and Share. */
@Composable
fun RunbookScreen(bookId: String, onBack: () -> Unit, onBook: (String) -> Unit, onRun: (String) -> Unit) {
    val vm = adViewModel { RunbooksViewModel(RunbooksStore.get(it.appContext)) }
    val data by vm.data.collectState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val notify = rememberRunbooksNotify(snackbar)
    val notice = vm.notice
    LaunchedEffect(notice) { if (notice != null) { notify(notice); vm.notice = null } }

    var menu by remember { mutableStateOf(false) }
    var editingBook by rememberSaveable { mutableStateOf(false) }
    var deletingBook by rememberSaveable { mutableStateOf(false) }
    var stepEdit by rememberSaveable { mutableStateOf<String?>(null) } // an id, or "" for a new one
    var deletingStep by rememberSaveable { mutableStateOf<String?>(null) }

    val loaded = data
    val book = loaded?.runbooks?.firstOrNull { it.id == bookId }
    val copy: (String) -> Unit = { notify(context.runbooksCopy(it)) }

    ScreenScaffold(
        title = book?.title ?: "Runbook", onBack = onBack, snackbar = snackbar,
        actions = {
            if (book != null) {
                Box {
                    IconButton(onClick = { menu = true }, modifier = Modifier.testTag("runbooks_menu")) { Icon(Icons.Filled.MoreVert, contentDescription = "More options") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = AdColors.Surface2, modifier = Modifier.tagsAsIds()) {
                        DropdownMenuItem(text = { Text("Edit title and description") }, onClick = { menu = false; editingBook = true })
                        DropdownMenuItem(text = { Text("Duplicate") }, onClick = { menu = false; vm.duplicate(book, onBook) }, modifier = Modifier.testTag("runbooks_duplicate"))
                        DropdownMenuItem(text = { Text("Share as text") }, onClick = { menu = false; context.runbooksShare(RunbookRules.shareText(book))?.let(notify) })
                        DropdownMenuItem(text = { Text("Delete", color = AdColors.Bad) }, onClick = { menu = false; deletingBook = true })
                    }
                }
            }
        },
        fab = { if (book != null) AddFab("Add step") { stepEdit = "" } },
    ) { padding ->
        when {
            loaded == null -> CenterMessage("Loading…")
            book == null -> EmptyState(Icons.Filled.Checklist, "Runbook not found", "It may have been deleted. Go back to the list.", Modifier.padding(padding))
            else -> LazyColumn(
                Modifier.fillMaxSize().testTag("runbooks_steps"),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 96.dp),
            ) {
                item(key = "head") {
                    AdCard(Modifier.padding(top = 8.dp)) {
                        if (book.tag.isNotBlank()) Text(book.tag, style = MaterialTheme.typography.labelMedium, color = AdColors.BlueSoft)
                        if (book.description.isNotBlank()) Text(book.description, color = AdColors.TextDim)
                        Text(if (book.steps.size == 1) "1 step" else "${book.steps.size} steps", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { vm.startRun(book, onRun) }, modifier = Modifier.testTag("runbooks_run")) { Text("Run") }
                    }
                    SectionHeader("Steps")
                    if (book.steps.isEmpty()) RunbooksHint("No steps yet. Tap Add step.")
                }
                itemsIndexed(book.steps, key = { _, s -> s.id }) { i, s ->
                    AdCard(Modifier.padding(vertical = 4.dp).testTag("runbooks_step")) {
                        Text("${i + 1}. ${s.text}", style = MaterialTheme.typography.bodyLarge)
                        if (s.note.isNotBlank()) Text(s.note, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                        if (s.command.isNotBlank()) CommandBlock(s.command, copy)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            IconButton(onClick = { vm.moveStep(book.id, s.id, -1) }, enabled = i > 0, modifier = Modifier.testTag("runbooks_step_up")) {
                                Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Move step ${i + 1} up")
                            }
                            IconButton(onClick = { vm.moveStep(book.id, s.id, 1) }, enabled = i < book.steps.lastIndex, modifier = Modifier.testTag("runbooks_step_down")) {
                                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Move step ${i + 1} down")
                            }
                            IconButton(onClick = { stepEdit = s.id }, modifier = Modifier.testTag("runbooks_step_edit")) {
                                Icon(Icons.Filled.Edit, contentDescription = "Edit step ${i + 1}", tint = AdColors.Blue)
                            }
                            IconButton(onClick = { deletingStep = s.id }, modifier = Modifier.testTag("runbooks_step_delete")) {
                                Icon(Icons.Filled.Delete, contentDescription = "Delete step ${i + 1}", tint = AdColors.Bad)
                            }
                        }
                    }
                }
            }
        }
    }

    if (book != null) {
        if (editingBook) BookForm(book, onClose = { editingBook = false }) { title, description, tag -> vm.saveBook(book, title, description, tag) }
        if (deletingBook) {
            ConfirmDialog(
                title = "Delete runbook?", text = "\"${book.title}\" and its steps will be deleted. Past runs stay in History.",
                onConfirm = { deletingBook = false; vm.deleteBook(book.id); onBack() }, onDismiss = { deletingBook = false },
            )
        }
        val step = book.steps.firstOrNull { it.id == stepEdit }
        if (stepEdit != null && (stepEdit == "" || step != null)) {
            StepForm(step, onClose = { stepEdit = null }) { text, note, command -> vm.saveStep(book, step, text, note, command) }
        }
        book.steps.firstOrNull { it.id == deletingStep }?.let { s ->
            ConfirmDialog(
                title = "Delete step?", text = "\"${s.text.take(80)}\" will be removed from this runbook.",
                onConfirm = { vm.deleteStep(book.id, s.id); deletingStep = null }, onDismiss = { deletingStep = null },
            )
        }
    }
}

@Composable
private fun StepForm(existing: Step?, onClose: () -> Unit, onSubmit: (text: String, note: String, command: String) -> String?) {
    val k = existing?.id ?: "new"
    var text by rememberSaveable(k) { mutableStateOf(existing?.text ?: "") }
    var note by rememberSaveable(k) { mutableStateOf(existing?.note ?: "") }
    var command by rememberSaveable(k) { mutableStateOf(existing?.command ?: "") }
    var error by remember { mutableStateOf<String?>(null) }
    FormDialog(
        title = if (existing == null) "Add step" else "Edit step",
        onDismiss = onClose,
        onSave = {
            error = onSubmit(text, note, command)
            if (error == null) onClose()
        },
    ) {
        TextInput(text, { text = it }, "What to do", error = error, singleLine = false, maxLength = RunbookRules.MAX_STEP)
        TextInput(note, { note = it }, "Note", singleLine = false, maxLength = RunbookRules.MAX_NOTE)
        TextInput(command, { command = it }, "Command to copy", singleLine = false, maxLength = RunbookRules.MAX_COMMAND)
        RunbooksHint("The command is only text to copy; AD ONE never runs it. Do not put passwords or keys in it.")
    }
}

/** One run: tick steps off (the time is noted), keep a note, finish, share. */
@Composable
fun RunScreen(runId: String, onBack: () -> Unit) {
    val vm = adViewModel { RunbooksViewModel(RunbooksStore.get(it.appContext)) }
    val data by vm.data.collectState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val notify = rememberRunbooksNotify(snackbar)
    val notice = vm.notice
    LaunchedEffect(notice) { if (notice != null) { notify(notice); vm.notice = null } }

    var deleting by rememberSaveable { mutableStateOf(false) }
    var finishing by rememberSaveable { mutableStateOf(false) }

    val loaded = data
    val run = loaded?.runs?.firstOrNull { it.id == runId }
    val copy: (String) -> Unit = { notify(context.runbooksCopy(it)) }

    ScreenScaffold(
        title = run?.title ?: "Run", onBack = onBack, snackbar = snackbar,
        actions = {
            if (run != null) IconButton(onClick = { deleting = true }, modifier = Modifier.testTag("runbooks_run_delete")) { Icon(Icons.Filled.Delete, contentDescription = "Delete run") }
        },
    ) { padding ->
        when {
            loaded == null -> CenterMessage("Loading…")
            run == null -> EmptyState(Icons.Filled.Checklist, "Run not found", "It may have been deleted. Go back to the list.", Modifier.padding(padding))
            else -> {
                val finished = run.finishedAt > 0
                // The note is typed here and saved a moment after the last key press, not on every letter.
                var note by rememberSaveable(run.id) { mutableStateOf(run.note) }
                LaunchedEffect(note) {
                    if (note.trim() != run.note) {
                        delay(700)
                        vm.setRunNote(run.id, note)
                    }
                }
                LazyColumn(
                    Modifier.fillMaxSize().testTag("runbooks_run_steps"),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 48.dp),
                ) {
                    item(key = "head") {
                        AdCard(Modifier.padding(top = 8.dp)) {
                            Text(runSubtitle(run), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                            LabeledProgress("Progress", RunbookRules.progress(run), RunbookRules.progressText(run))
                        }
                    }
                    itemsIndexed(run.steps, key = { i, _ -> "step_$i" }) { i, s ->
                        val done = s.doneAt > 0
                        AdCard(Modifier.padding(vertical = 4.dp).testTag("runbooks_run_step")) {
                            Row(verticalAlignment = Alignment.Top) {
                                Checkbox(
                                    checked = done, onCheckedChange = { vm.toggleStep(run.id, i) }, enabled = !finished,
                                    colors = CheckboxDefaults.colors(checkedColor = AdColors.Blue, checkmarkColor = AdColors.Black),
                                    modifier = Modifier.testTag("runbooks_run_check_$i"),
                                )
                                Column(Modifier.weight(1f).padding(top = 12.dp)) {
                                    Text(
                                        "${i + 1}. ${s.text}", style = MaterialTheme.typography.bodyLarge,
                                        color = if (done) AdColors.TextDim else AdColors.Text, textDecoration = if (done) TextDecoration.LineThrough else null,
                                    )
                                    if (done) Text("Done " + Dates.formatDateTime(s.doneAt), style = MaterialTheme.typography.bodySmall, color = AdColors.Good)
                                    if (s.note.isNotBlank()) Text(s.note, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                                    if (s.command.isNotBlank()) CommandBlock(s.command, copy)
                                }
                            }
                        }
                    }
                    item(key = "foot") {
                        Spacer(Modifier.height(8.dp))
                        if (finished) {
                            if (run.note.isNotBlank()) AdCard { Text("Notes", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim); Text(run.note) }
                        } else {
                            TextInput(note, { note = it }, "Notes for this run", singleLine = false, minLines = 2, maxLength = RunbookRules.MAX_NOTE)
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (finished) {
                                OutlinedButton(onClick = { vm.reopenRun(run.id) }, modifier = Modifier.testTag("runbooks_run_reopen")) { Text("Reopen") }
                            } else {
                                Button(
                                    onClick = { if (RunbookRules.isComplete(run)) { vm.setRunNote(run.id, note); vm.finishRun(run.id) } else { finishing = true } },
                                    modifier = Modifier.testTag("runbooks_run_finish"),
                                ) { Text("Finish") }
                            }
                            OutlinedButton(
                                onClick = { context.runbooksShare(RunbookRules.shareText(run.copy(note = if (finished) run.note else note.trim())) { Dates.formatDateTime(it) })?.let(notify) },
                                modifier = Modifier.testTag("runbooks_run_share"),
                            ) { Text("Share") }
                        }
                    }
                }
                if (finishing) {
                    ConfirmDialog(
                        title = "Finish with steps left?", text = RunbookRules.progressText(run) + ". The run will be closed as it is.",
                        confirmLabel = "Finish", destructive = false,
                        onConfirm = { finishing = false; vm.setRunNote(run.id, note); vm.finishRun(run.id) }, onDismiss = { finishing = false },
                    )
                }
            }
        }
    }

    if (run != null && deleting) {
        ConfirmDialog(
            title = "Delete run?", text = "This run of \"${run.title}\" and its notes will be deleted.",
            onConfirm = { deleting = false; vm.deleteRun(run.id); onBack() }, onDismiss = { deleting = false },
        )
    }
}
