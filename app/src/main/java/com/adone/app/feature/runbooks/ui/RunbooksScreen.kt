package com.adone.app.feature.runbooks.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.util.Dates
import com.adone.app.feature.runbooks.data.RunbooksStore
import com.adone.app.feature.runbooks.domain.Run
import com.adone.app.feature.runbooks.domain.Runbook
import com.adone.app.feature.runbooks.domain.RunbookRules
import com.adone.app.feature.runbooks.domain.RunbookTemplates
import kotlinx.coroutines.launch

private val TABS = listOf("Runbooks", "History")

/** Text longer than this is not put inside a share intent. */
private const val SHARE_MAX = 60_000

/** Copies and says what happened. */
internal fun Context.runbooksCopy(text: String): String {
    if (text.isEmpty()) return "Nothing to copy"
    val clipboard = getSystemService(ClipboardManager::class.java) ?: return "The clipboard is not available"
    return try {
        clipboard.setPrimaryClip(ClipData.newPlainText("AD ONE", text.take(20_000)))
        "Copied"
    } catch (e: RuntimeException) {
        "Could not copy"
    }
}

/** Opens the share sheet with [text]. Returns a message when that did not work, else null. */
internal fun Context.runbooksShare(text: String): String? {
    if (text.isBlank()) return "Nothing to share"
    val body = if (text.length > SHARE_MAX) text.take(SHARE_MAX) + "\n…" else text
    return try {
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, body), "Share"))
        null
    } catch (e: ActivityNotFoundException) {
        "No app on this phone can take this"
    } catch (e: RuntimeException) {
        "That could not be shared"
    }
}

/** Shows one message at a time; a newer one replaces the one on screen. */
@Composable
internal fun rememberRunbooksNotify(snackbar: SnackbarHostState): (String) -> Unit {
    val scope = rememberCoroutineScope()
    return remember(snackbar) {
        { message: String ->
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                snackbar.showSnackbar(message)
            }
            Unit
        }
    }
}

internal fun runSubtitle(run: Run): String =
    (if (run.finishedAt > 0) "Finished " + Dates.formatDateTime(run.finishedAt) else "Started " + Dates.formatDateTime(run.startedAt)) + " · " + RunbookRules.progressText(run)

@Composable
internal fun RunbooksHint(text: String, modifier: Modifier = Modifier) {
    Text(text, color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall, modifier = modifier.fillMaxWidth().padding(vertical = 8.dp))
}

@Composable
fun RunbooksScreen(onBack: () -> Unit, onBook: (String) -> Unit, onRun: (String) -> Unit) {
    val vm = adViewModel { RunbooksViewModel(RunbooksStore.get(it.appContext)) }
    val data by vm.data.collectState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val notify = rememberRunbooksNotify(snackbar)
    val notice = vm.notice
    LaunchedEffect(notice) { if (notice != null) { notify(notice); vm.notice = null } }

    var tab by rememberSaveable { mutableStateOf(TABS[0]) }
    var query by rememberSaveable { mutableStateOf("") }
    var creating by rememberSaveable { mutableStateOf(false) }
    var templates by rememberSaveable { mutableStateOf(false) }
    var deletingBook by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingRun by rememberSaveable { mutableStateOf<String?>(null) }

    val loaded = data
    val books = remember(loaded, query) { loaded?.runbooks.orEmpty().filter { RunbookRules.matches(it, query) }.sortedBy { it.title.lowercase() } }
    val open = remember(loaded) { loaded?.runs.orEmpty().filter { it.finishedAt == 0L } }

    ScreenScaffold(
        title = "Runbooks", onBack = onBack, snackbar = snackbar,
        actions = { TextButton(onClick = { templates = true }, modifier = Modifier.testTag("runbooks_templates")) { Text("Templates") } },
        fab = { if (loaded != null) AddFab("New runbook") { creating = true } },
    ) { padding ->
        if (loaded == null) {
            CenterMessage("Loading…")
        } else {
            LazyColumn(
                Modifier.fillMaxSize().testTag("runbooks_list"),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 96.dp),
            ) {
                item(key = "tabs") { ChipRow(TABS, tab, { tab = it }, Modifier.padding(top = 8.dp)) }
                if (tab == "History") {
                    if (loaded.runs.isEmpty()) item(key = "no_runs") { RunbooksHint("No runs yet. Open a runbook and tap Run to work through it step by step.") }
                    items(loaded.runs, key = { "run_" + it.id }) { r ->
                        ListRow(
                            title = r.title, modifier = Modifier.testTag("runbooks_run_row"), subtitle = runSubtitle(r),
                            onClick = { onRun(r.id) }, onDelete = { deletingRun = r.id },
                            extraMenu = listOf("Share" to { context.runbooksShare(RunbookRules.shareText(r) { Dates.formatDateTime(it) })?.let(notify); Unit }),
                        )
                    }
                } else {
                    if (open.isNotEmpty()) {
                        item(key = "h_open") { SectionHeader("In progress") }
                        items(open, key = { "open_" + it.id }) { r ->
                            ListRow(title = r.title, modifier = Modifier.testTag("runbooks_open_row"), subtitle = runSubtitle(r), onClick = { onRun(r.id) }, onDelete = { deletingRun = r.id })
                        }
                        item(key = "h_books") { SectionHeader("Runbooks") }
                    }
                    if (loaded.runbooks.isNotEmpty()) item(key = "search") { TextInput(query, { query = it }, "Search runbooks", maxLength = 60) }
                    when {
                        loaded.runbooks.isEmpty() -> item(key = "empty") {
                            EmptyState(Icons.Filled.Checklist, "No runbooks yet", "A runbook is a checklist you reuse: a site launch, a migration, a monthly round. Start from Templates at the top, or write your own.")
                        }
                        books.isEmpty() -> item(key = "none") { RunbooksHint("Nothing matches \"$query\".") }
                        else -> items(books, key = { "book_" + it.id }) { b ->
                            ListRow(
                                title = b.title,
                                modifier = Modifier.testTag("runbooks_row"),
                                subtitle = listOfNotNull(b.tag.takeIf { it.isNotBlank() }, if (b.steps.size == 1) "1 step" else "${b.steps.size} steps").joinToString(" · "),
                                leading = { Icon(Icons.Filled.Checklist, contentDescription = null, tint = AdColors.Blue) },
                                onClick = { onBook(b.id) },
                                onDelete = { deletingBook = b.id },
                                extraMenu = listOf(
                                    "Run" to { vm.startRun(b, onRun) },
                                    "Duplicate" to { vm.duplicate(b) },
                                    "Share" to { context.runbooksShare(RunbookRules.shareText(b))?.let(notify); Unit },
                                ),
                            )
                        }
                    }
                }
            }
        }
    }

    if (creating) BookForm(null, onClose = { creating = false }) { title, description, tag -> vm.saveBook(null, title, description, tag, onSaved = onBook) }
    if (templates) {
        FormDialog(title = "Templates", onDismiss = { templates = false }, onSave = { templates = false }, saveLabel = "Done") {
            RunbooksHint("Add one and change it to fit how you work. Commands use example.com as a placeholder.")
            RunbookTemplates.all.forEach { t ->
                AdCard(Modifier.testTag("runbooks_template")) {
                    Text(t.title, style = MaterialTheme.typography.titleSmall)
                    Text(t.description, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                    Text("${t.steps.size} steps · ${t.tag}", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                    OutlinedButton(onClick = { vm.addTemplate(t) }, modifier = Modifier.padding(top = 8.dp).testTag("runbooks_template_add_" + t.key)) { Text("Add") }
                }
            }
        }
    }
    loaded?.runbooks?.firstOrNull { it.id == deletingBook }?.let { b ->
        ConfirmDialog(
            title = "Delete runbook?", text = "\"${b.title}\" and its steps will be deleted. Past runs stay in History.",
            onConfirm = { vm.deleteBook(b.id); deletingBook = null }, onDismiss = { deletingBook = null },
        )
    }
    loaded?.runs?.firstOrNull { it.id == deletingRun }?.let { r ->
        ConfirmDialog(
            title = "Delete run?", text = "This run of \"${r.title}\" and its notes will be deleted.",
            onConfirm = { vm.deleteRun(r.id); deletingRun = null }, onDismiss = { deletingRun = null },
        )
    }
}

/** Title, description and tag of a runbook. [onSubmit] returns the title's error or null. */
@Composable
internal fun BookForm(existing: Runbook?, onClose: () -> Unit, onSubmit: (title: String, description: String, tag: String) -> String?) {
    val k = existing?.id ?: "new"
    var title by rememberSaveable(k) { mutableStateOf(existing?.title ?: "") }
    var description by rememberSaveable(k) { mutableStateOf(existing?.description ?: "") }
    var tag by rememberSaveable(k) { mutableStateOf(existing?.tag ?: "") }
    var error by remember { mutableStateOf<String?>(null) }
    FormDialog(
        title = if (existing == null) "New runbook" else "Edit runbook",
        onDismiss = onClose,
        onSave = {
            error = onSubmit(title, description, tag)
            if (error == null) onClose()
        },
    ) {
        TextInput(title, { title = it }, "Title", error = error, maxLength = RunbookRules.MAX_TITLE)
        TextInput(description, { description = it }, "Description", singleLine = false, maxLength = RunbookRules.MAX_DESCRIPTION)
        TextInput(tag, { tag = it }, "Tag", placeholder = "Launch, WordPress, Security", maxLength = RunbookRules.MAX_TAG)
    }
}
