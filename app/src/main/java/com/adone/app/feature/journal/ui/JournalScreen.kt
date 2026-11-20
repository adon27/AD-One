package com.adone.app.feature.journal.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.adone.app.core.database.entity.JournalEntry
import com.adone.app.core.security.BiometricAuth
import com.adone.app.core.security.BiometricAuth.findFragmentActivity
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.BarChart
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DateInput
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.SecureScreen
import com.adone.app.core.ui.StatTile
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.util.Dates
import com.adone.app.feature.journal.data.JournalRepository
import com.adone.app.feature.journal.domain.JournalStats
import kotlinx.coroutines.launch

@Composable
fun JournalScreen(onBack: () -> Unit) {
    val vm = adViewModel { JournalViewModel(JournalRepository(it)) }
    val state by vm.state.collectState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    // Dialog / filter state: ids and flags only.
    var showCreate by rememberSaveable { mutableStateOf(false) }
    var viewingId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    var moodFilter by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var menuOpen by remember { mutableStateOf(false) }
    var showNeedsScreenLock by rememberSaveable { mutableStateOf(false) }

    // ── Privacy lock ─────────────────────────────────────────────────────────
    val mustUnlock = !state.loading && state.lockEnabled && !vm.unlocked
    val contentVisible = !state.loading && (!state.lockEnabled || vm.unlocked)
    var lockError by remember { mutableStateOf<String?>(null) }
    // One automatic prompt per visit / return from background; afterwards the user taps "Unlock".
    var autoPrompted by remember { mutableStateOf(false) }

    fun askUnlock() {
        lockError = null
        BiometricAuth.prompt(context, "Unlock journal", "Confirm it is you to read your journal") { ok, err ->
            if (ok) vm.onAuthenticated() else lockError = err
        }
    }

    // Going to the background locks again (a rotation is not "the background").
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (context.findFragmentActivity()?.isChangingConfigurations != true) {
            vm.lock()
            autoPrompted = false
        }
    }
    LifecycleResumeEffect(mustUnlock) {
        if (mustUnlock && !autoPrompted) {
            autoPrompted = true
            askUnlock()
        }
        onPauseOrDispose { }
    }

    if (contentVisible && state.lockEnabled) SecureScreen()

    ScreenScaffold(
        title = "Journal",
        onBack = onBack,
        snackbar = snackbar,
        actions = {
            if (contentVisible) {
                Box {
                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.testTag("journal_menu")) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Journal options")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, containerColor = AdColors.Surface2) {
                        DropdownMenuItem(
                            text = { Text(if (state.lockEnabled) "Turn off privacy lock" else "Turn on privacy lock") },
                            onClick = {
                                menuOpen = false
                                if (state.lockEnabled) {
                                    // Turning the lock off must be confirmed by whoever owns the device.
                                    BiometricAuth.prompt(context, "Turn off journal lock", "Confirm it is you") { ok, err ->
                                        if (ok) {
                                            vm.setLockEnabled(false)
                                            scope.launch { snackbar.showSnackbar("Privacy lock is off") }
                                        } else if (err != null) {
                                            scope.launch { snackbar.showSnackbar(err) }
                                        }
                                    }
                                } else if (!BiometricAuth.canAuthenticate(context)) {
                                    showNeedsScreenLock = true
                                } else {
                                    vm.setLockEnabled(true)
                                    scope.launch { snackbar.showSnackbar("Privacy lock is on. The journal will ask for you each time it is opened.") }
                                }
                            },
                        )
                    }
                }
            }
        },
        fab = if (contentVisible) ({ AddFab("New entry") { showCreate = true } }) else null,
    ) { padding ->
        when {
            state.loading -> CenterMessage("Loading…")
            mustUnlock -> LockedView(lockError, onUnlock = { askUnlock() }, modifier = Modifier.padding(padding))
            else -> JournalList(
                state, moodFilter, onMood = { moodFilter = it }, query = query, onQuery = { query = it },
                topPadding = padding.calculateTopPadding(),
                onOpen = { viewingId = it }, onEdit = { editingId = it }, onDelete = { deletingId = it },
            )
        }
    }

    if (showNeedsScreenLock) {
        ConfirmDialog(
            title = "Screen lock needed",
            text = "The privacy lock uses your device's fingerprint, face, PIN, pattern or password. " +
                "Set a screen lock in Android settings first, then turn the privacy lock on here.",
            confirmLabel = "OK", destructive = false,
            onConfirm = { showNeedsScreenLock = false }, onDismiss = { showNeedsScreenLock = false },
        )
    }

    // Dialogs show journal content, so they exist only while the journal is unlocked.
    if (contentVisible) {
        if (showCreate) EntryForm(null, vm, onClose = { showCreate = false })
        state.entries.firstOrNull { it.id == editingId }?.let { e -> EntryForm(e, vm, onClose = { editingId = null }) }
        state.entries.firstOrNull { it.id == viewingId }?.let { e ->
            EntryView(e, onClose = { viewingId = null }, onEdit = { viewingId = null; editingId = e.id })
        }
        state.entries.firstOrNull { it.id == deletingId }?.let { e ->
            ConfirmDialog(
                title = "Delete entry?",
                text = "Your entry from ${Dates.formatDate(e.date)} will be deleted.",
                onConfirm = { vm.delete(e.id); deletingId = null },
                onDismiss = { deletingId = null },
            )
        }
    }
}

@Composable
private fun LockedView(error: String?, onUnlock: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Filled.Lock, contentDescription = null, tint = AdColors.Blue, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(12.dp))
        Text("Journal is locked", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(4.dp))
        Text("Confirm it is you to read or write entries.", color = AdColors.TextDim, textAlign = TextAlign.Center)
        if (error != null) {
            Spacer(Modifier.height(8.dp))
            Text(error, color = AdColors.Bad, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(16.dp))
        Button(onClick = onUnlock, modifier = Modifier.testTag("journal_unlock")) { Text("Unlock") }
    }
}

private fun entryTitle(e: JournalEntry): String =
    e.title.ifBlank { e.content.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(60) ?: "Untitled" }

private fun tagText(tags: String): String = JournalStats.parseTags(tags).joinToString(" ") { "#$it" }

@Composable
private fun JournalList(
    state: JournalUiState,
    moodFilter: Int, onMood: (Int) -> Unit,
    query: String, onQuery: (String) -> Unit,
    topPadding: androidx.compose.ui.unit.Dp,
    onOpen: (String) -> Unit, onEdit: (String) -> Unit, onDelete: (String) -> Unit,
) {
    if (state.entries.isEmpty()) {
        EmptyState(Icons.Filled.EditNote, "No journal entries yet", "Write your first entry to start tracking your days and mood.", Modifier.padding(top = topPadding))
        return
    }
    val filtered = remember(state.entries, moodFilter, query) {
        state.entries.filter { (moodFilter == 0 || it.mood == moodFilter) && JournalStats.matches(query, it.title, it.content, it.tags) }
    }
    val groups = remember(filtered) { filtered.groupBy { Dates.monthKey(it.date) }.toList() }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = topPadding, bottom = 96.dp),
    ) {
        item(key = "stats") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile("This month", "${state.entriesThisMonth}", Modifier.weight(1f), sub = if (state.entriesThisMonth == 1) "entry" else "entries")
                StatTile("Mood (30 days)", JournalStats.formatAverage(state.averageMood), Modifier.weight(1f), sub = "average")
                StatTile("Streak", "${state.streak}", Modifier.weight(1f), sub = if (state.streak == 1) "day" else "days")
            }
        }
        item(key = "chart") {
            Spacer(Modifier.height(8.dp))
            AdCard {
                Text("Mood, last 14 days (1 awful – 5 great)", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
                Spacer(Modifier.height(8.dp))
                BarChart(state.moodChart, description = "Average mood per day over the last 14 days, 0 means no entry")
            }
        }
        item(key = "search") {
            Spacer(Modifier.height(8.dp))
            TextInput(query, onQuery, "Search entries", maxLength = 100)
        }
        item(key = "moods") {
            Spacer(Modifier.height(4.dp))
            ChipRow(listOf(0) + JournalStats.moods, moodFilter, onMood, label = { if (it == 0) "All moods" else JournalStats.moodLabel(it) })
        }
        if (filtered.isEmpty()) {
            item(key = "no_match") {
                Text(
                    "No entries match your search or mood filter.", color = AdColors.TextDim,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            }
        }
        groups.forEach { (monthKey, entries) ->
            item(key = "month_$monthKey") { SectionHeader(Dates.formatMonth(Dates.yearMonth(monthKey))) }
            items(entries, key = { it.id }) { e ->
                val meta = listOf(Dates.formatDay(e.date), "Mood: ${JournalStats.moodLabel(e.mood)}", tagText(e.tags)).filter { it.isNotBlank() }
                ListRow(
                    title = entryTitle(e), subtitle = meta.joinToString(" · "),
                    onClick = { onOpen(e.id) }, onEdit = { onEdit(e.id) }, onDelete = { onDelete(e.id) },
                )
            }
        }
    }
}

@Composable
private fun EntryView(entry: JournalEntry, onClose: () -> Unit, onEdit: () -> Unit) {
    FormDialog(title = Dates.formatDay(entry.date), onDismiss = onClose, onSave = onEdit, saveLabel = "Edit") {
        if (entry.title.isNotBlank()) Text(entry.title, style = MaterialTheme.typography.titleMedium)
        Text("Mood: ${JournalStats.moodLabel(entry.mood)} (${entry.mood}/5)", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        val tags = tagText(entry.tags)
        if (tags.isNotBlank()) Text(tags, style = MaterialTheme.typography.bodySmall, color = AdColors.BlueSoft)
        Text(entry.content, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun EntryForm(existing: JournalEntry?, vm: JournalViewModel, onClose: () -> Unit) {
    var date by rememberSaveable { mutableStateOf<Long?>(existing?.date ?: Dates.today()) }
    var title by rememberSaveable { mutableStateOf(existing?.title ?: "") }
    var content by rememberSaveable { mutableStateOf(existing?.content ?: "") }
    var mood by rememberSaveable { mutableIntStateOf(existing?.mood ?: 3) }
    var tags by rememberSaveable { mutableStateOf(existing?.tags ?: "") }
    var errors by remember { mutableStateOf(JournalFormErrors()) }

    FormDialog(
        title = if (existing == null) "New entry" else "Edit entry",
        onDismiss = onClose,
        onSave = {
            errors = vm.save(existing, date, title, content, mood, tags)
            if (errors.ok) onClose()
        },
    ) {
        DateInput("Date", date, { date = it }, error = errors.date)
        TextInput(title, { title = it }, "Title (optional)", error = errors.title, maxLength = JournalStats.MAX_TITLE)
        Text("Mood: ${JournalStats.moodLabel(mood)}", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
        ChipRow(JournalStats.moods, mood, { mood = it }, label = { "$it ${JournalStats.moodLabel(it)}" })
        if (errors.mood != null) Text(errors.mood!!, color = AdColors.Bad, style = MaterialTheme.typography.bodySmall)
        TextInput(
            content, { content = it }, "What happened today?", error = errors.content,
            singleLine = false, minLines = 5, maxLength = JournalStats.MAX_CONTENT,
        )
        TextInput(tags, { tags = it }, "Tags (comma separated)", maxLength = 300, placeholder = "work, family")
    }
}
