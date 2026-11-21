package com.adone.app.feature.knowledge.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.StickyNote2
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.adone.app.core.database.entity.LearningItem
import com.adone.app.core.database.entity.LearningStatus
import com.adone.app.core.database.entity.Note
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.LabeledProgress
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.NumberInput
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.feature.knowledge.data.KnowledgeRepository
import com.adone.app.feature.knowledge.domain.KnowledgeText
import com.adone.app.feature.knowledge.domain.LearningRules
import com.adone.app.feature.knowledge.domain.NoteSort
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.launch

private val TABS = listOf("Notes", "Learning", "Flashcards")
internal val knowledgeListPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KnowledgeScreen(onBack: () -> Unit, onOpenNote: (String?) -> Unit) {
    val vm = adViewModel { KnowledgeViewModel(KnowledgeRepository(it)) }
    val state by vm.state.collectState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var tab by rememberSaveable { mutableIntStateOf(0) }
    // Notes (the editor is a separate route; only the list's view settings live here)
    var noteQuery by rememberSaveable { mutableStateOf("") }
    var noteTag by rememberSaveable { mutableStateOf("") }
    var noteArchived by rememberSaveable { mutableStateOf(false) }
    var noteSort by rememberSaveable { mutableStateOf(NoteSort.UPDATED.name) }
    val notesMessage by vm.message.collectState()
    LaunchedEffect(notesMessage) {
        notesMessage?.let { snackbar.showSnackbar(it); vm.messageShown() }
    }
    // Learning
    var showLearningCreate by rememberSaveable { mutableStateOf(false) }
    var editingLearningId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingLearningId by rememberSaveable { mutableStateOf<String?>(null) }
    // Flashcards
    var showCardCreate by rememberSaveable { mutableStateOf(false) }
    var selectedDeck by rememberSaveable { mutableStateOf<String?>(null) }
    var reviewDeck by rememberSaveable { mutableStateOf<String?>(null) }

    // A review takes over the whole screen; which deck is under review is all that needs saving.
    val reviewing = reviewDeck
    if (reviewing != null) {
        ReviewScreen(reviewing, state, vm, onExit = { reviewDeck = null })
        return
    }

    ScreenScaffold(
        title = "Knowledge",
        onBack = onBack,
        snackbar = snackbar,
        fab = {
            when (tab) {
                0 -> AddFab("New note") { onOpenNote(null) }
                1 -> AddFab("New item") { showLearningCreate = true }
                else -> AddFab("New card") { showCardCreate = true }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            PrimaryTabRow(selectedTabIndex = tab, containerColor = AdColors.Black, contentColor = AdColors.Blue) {
                TABS.forEachIndexed { i, title ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title) }, modifier = Modifier.testTag("tab_$title"))
                }
            }
            when {
                state.loading -> CenterMessage("Loading…")
                tab == 0 -> NotesTab(
                    state, vm,
                    NotesViewState(
                        noteQuery, { noteQuery = it }, noteTag, { noteTag = it }, noteArchived, { noteArchived = it },
                        NoteSort.entries.firstOrNull { it.name == noteSort } ?: NoteSort.UPDATED, { noteSort = it.name },
                    ),
                    onOpen = { onOpenNote(it) },
                )
                tab == 1 -> LearningTab(
                    state, onEdit = { editingLearningId = it }, onDelete = { deletingLearningId = it },
                    onIncrement = { vm.incrementLearning(it) },
                    onOpenLink = { url ->
                        if (!openLink(context, url)) scope.launch { snackbar.showSnackbar("No app can open this link") }
                    },
                )
                else -> FlashcardsTab(
                    state, vm, selectedDeck, onSelectDeck = { selectedDeck = it }, onReview = { reviewDeck = it },
                )
            }
        }
    }

    if (showLearningCreate) LearningForm(null, vm, onClose = { showLearningCreate = false })
    state.learning.firstOrNull { it.id == editingLearningId }?.let { item -> LearningForm(item, vm, onClose = { editingLearningId = null }) }
    state.learning.firstOrNull { it.id == deletingLearningId }?.let { item ->
        ConfirmDialog(
            title = "Delete item?", text = "\"${item.title}\" and its progress will be deleted.",
            onConfirm = { vm.deleteLearning(item.id); deletingLearningId = null }, onDismiss = { deletingLearningId = null },
        )
    }

    if (showCardCreate) CardForm(null, selectedDeck ?: state.decks.firstOrNull()?.name ?: "", vm, onClose = { showCardCreate = false })
}

/** Opens an http(s) link in the browser. Returns false when nothing on the device can handle it. */
private fun openLink(context: Context, url: String): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (e: Exception) {
    false
}

// The Notes tab lives in NotesUi.kt; the note editor is its own full-screen route (NoteEditorScreen.kt).

// ───────────────────────── Learning ─────────────────────────

@Composable
private fun LearningTab(
    state: KnowledgeUiState,
    onEdit: (String) -> Unit, onDelete: (String) -> Unit, onIncrement: (String) -> Unit, onOpenLink: (String) -> Unit,
) {
    if (state.learning.isEmpty()) {
        EmptyState(Icons.AutoMirrored.Filled.MenuBook,"Nothing to learn yet", "Add a book, course, article or video and track your progress.")
        return
    }
    val groups = remember(state.learning) { state.learning.groupBy { it.status } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = knowledgeListPadding) {
        groups.forEach { (status, items) ->
            item(key = "status_$status") { SectionHeader("${LearningRules.statusLabel(status)} (${items.size})") }
            items(items, key = { it.id }) { item ->
                Column {
                    ListRow(
                        title = item.title,
                        subtitle = listOf(item.kind, item.author, LearningRules.statusLabel(item.status)).filter { it.isNotBlank() }.joinToString(" · "),
                        onClick = { onEdit(item.id) }, onEdit = { onEdit(item.id) }, onDelete = { onDelete(item.id) },
                        extraMenu = if (item.url.isNotBlank()) listOf("Open link" to { onOpenLink(item.url) }) else emptyList(),
                        trailing = if (LearningRules.canIncrement(item.doneUnits, item.totalUnits)) ({
                            TextButton(
                                onClick = { onIncrement(item.id) },
                                modifier = Modifier.testTag("learning_plus_${item.title}").semantics { contentDescription = "Add one unit to ${item.title}" },
                            ) { Text("+1") }
                        }) else null,
                    )
                    if (item.totalUnits > 0) {
                        LabeledProgress(
                            "Progress", LearningRules.progress(item.doneUnits, item.totalUnits),
                            "${item.doneUnits} / ${item.totalUnits} · ${LearningRules.percent(item.doneUnits, item.totalUnits)}%",
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                        Spacer(Modifier.height(4.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun LearningForm(existing: LearningItem?, vm: KnowledgeViewModel, onClose: () -> Unit) {
    var title by rememberSaveable { mutableStateOf(existing?.title ?: "") }
    var kind by rememberSaveable { mutableStateOf(existing?.kind ?: LearningRules.kinds.first()) }
    var author by rememberSaveable { mutableStateOf(existing?.author ?: "") }
    var total by rememberSaveable { mutableStateOf(existing?.totalUnits?.takeIf { it > 0 }?.toString() ?: "") }
    var done by rememberSaveable { mutableStateOf(existing?.doneUnits?.takeIf { it > 0 }?.toString() ?: "") }
    var status by rememberSaveable { mutableStateOf(existing?.status ?: LearningStatus.PLANNED) }
    var url by rememberSaveable { mutableStateOf(existing?.url ?: "") }
    var notes by rememberSaveable { mutableStateOf(existing?.notes ?: "") }
    var errors by remember { mutableStateOf(LearningFormErrors()) }
    val kinds = remember(existing) { (LearningRules.kinds + listOfNotNull(existing?.kind)).distinct() }

    FormDialog(
        title = if (existing == null) "New learning item" else "Edit learning item",
        onDismiss = onClose,
        onSave = {
            errors = vm.saveLearning(existing, title, kind, author, total, done, status, url, notes)
            if (errors.ok) onClose()
        },
    ) {
        TextInput(title, { title = it }, "Title", error = errors.title, maxLength = 120)
        DropdownInput("Kind", kinds, kind, { kind = it })
        TextInput(author, { author = it }, "Author / source", error = errors.author, maxLength = 80)
        NumberInput(total, { total = it }, "Total units (pages, lessons…)", error = errors.total)
        NumberInput(done, { done = it }, "Units done", error = errors.done)
        DropdownInput("Status", LearningStatus.all, status, { status = it }, optionLabel = { LearningRules.statusLabel(it) })
        Text(
            "Status switches to Done when every unit is done, and to In progress when you start.",
            style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
        )
        TextInput(
            url, { url = it }, "Link (optional)", error = errors.url, maxLength = 500,
            keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri, placeholder = "https://",
        )
        TextInput(notes, { notes = it }, "Notes", singleLine = false, minLines = 3, maxLength = 5000)
    }
}
