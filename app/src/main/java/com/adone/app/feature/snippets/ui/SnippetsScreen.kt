package com.adone.app.feature.snippets.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.TextSnippet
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.tagsAsIds
import com.adone.app.feature.snippets.data.SnippetStore
import com.adone.app.feature.snippets.domain.Snippet
import com.adone.app.feature.snippets.domain.SnippetRules

private const val ALL_TAGS = "All"

/** Clipboard and share helpers. Each returns false instead of throwing when Android refuses. */
private object SnippetActions {
    fun copy(context: Context, s: Snippet): Boolean = try {
        val clipboard = context.applicationContext.getSystemService(ClipboardManager::class.java)
        if (clipboard == null) false else {
            val clip = ClipData.newPlainText("AD ONE snippet", s.text)
            // Sensitive: keyboards and the clipboard preview are told not to show the content.
            if (s.sensitive) clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
            clipboard.setPrimaryClip(clip)
            true
        }
    } catch (e: RuntimeException) {
        false
    }

    /** The plain text on the clipboard right now, or null. Called only from the Paste button. */
    fun readClipboard(context: Context): String? = try {
        val clipboard = context.applicationContext.getSystemService(ClipboardManager::class.java)
        val clip = clipboard?.primaryClip
        // Only text that is already in the clip is taken: content URIs are not opened.
        if (clip == null || clip.itemCount == 0) null else clip.getItemAt(0)?.text?.toString()?.takeIf { it.isNotBlank() }
    } catch (e: RuntimeException) {
        null
    }

    fun share(context: Context, s: Snippet): Boolean = try {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, s.text)
        context.startActivity(Intent.createChooser(send, "Share snippet"))
        true
    } catch (e: RuntimeException) {
        false
    }
}

@Composable
fun SnippetsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val vm = adViewModel { SnippetsViewModel(SnippetStore.get(it.appContext)) }
    val state by vm.state.collectState()
    val snackbar = remember { SnackbarHostState() }

    var query by rememberSaveable { mutableStateOf("") }
    var tag by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    var sharingId by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(vm.notice) {
        val text = vm.notice ?: return@LaunchedEffect
        snackbar.showSnackbar(text)
        // Cleared only after it was shown: clearing first would restart this effect and dismiss the message.
        vm.notice = null
    }

    val tags = remember(state.all) { SnippetRules.tags(state.all) }
    // A tag whose last snippet was deleted no longer filters anything.
    val activeTag = tag?.takeIf { it in tags }
    val shown = remember(state.all, query, activeTag) { SnippetRules.visible(state.all, query, activeTag) }

    val paste: () -> Unit = {
        val text = SnippetActions.readClipboard(context)
        if (text == null) vm.notice = "There is no text on the clipboard."
        else vm.startNew(text, if (text.length > SnippetRules.MAX_TEXT) "The clipboard text was shortened to ${SnippetRules.MAX_TEXT} characters." else null)
    }

    ScreenScaffold(
        title = "Snippets",
        onBack = onBack,
        fab = { AddFab("New snippet") { vm.startNew() } },
        snackbar = snackbar,
    ) { padding ->
        if (state.loading) {
            CenterMessage("Loading…")
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 96.dp),
            ) {
                item(key = "info") {
                    Text(
                        "Tap a snippet to copy it. AD ONE keeps no clipboard history: Android does not let apps watch the clipboard, " +
                            "and a log of everything you copy would be a privacy risk. The clipboard is read only when you tap the button below.",
                        style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                        modifier = Modifier.padding(bottom = 8.dp).testTag("snippets_info"),
                    )
                }
                item(key = "paste") {
                    OutlinedButton(onClick = paste, modifier = Modifier.fillMaxWidth().testTag("snippets_paste")) {
                        Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Paste from clipboard into a new snippet")
                    }
                }
                if (state.all.isEmpty()) {
                    item(key = "empty") {
                        EmptyState(Icons.Filled.TextSnippet, "No snippets yet", "Save text you paste often: an address, bank details, a reply you send a lot.")
                    }
                } else {
                    item(key = "search") {
                        Spacer(Modifier.height(8.dp))
                        TextInput(query, { query = it }, "Search snippets", maxLength = 100)
                    }
                    if (tags.isNotEmpty()) {
                        item(key = "tags") {
                            ChipRow(listOf(ALL_TAGS) + tags, activeTag ?: ALL_TAGS, { tag = if (it == ALL_TAGS) null else it }, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                    if (shown.isEmpty()) {
                        item(key = "none") { Text("No snippets match.", color = AdColors.TextDim, modifier = Modifier.padding(vertical = 16.dp)) }
                    }
                    items(shown, key = { it.id }) { s ->
                        SnippetRow(
                            s,
                            onCopy = { if (!SnippetActions.copy(context, s)) vm.notice = "The text could not be copied." },
                            onEdit = { vm.startEdit(s) },
                            onPin = { vm.setPinned(s, !s.pinned) },
                            onShare = { if (s.sensitive) sharingId = s.id else if (!SnippetActions.share(context, s)) vm.notice = "No app could share this." },
                            onDelete = { deletingId = s.id },
                        )
                    }
                }
            }
        }
    }

    vm.draft?.let { SnippetForm(it, vm) }

    state.all.firstOrNull { it.id == deletingId }?.let { s ->
        ConfirmDialog(
            title = "Delete snippet?",
            text = "\"${s.title}\" will be deleted. This cannot be undone.",
            onConfirm = { vm.delete(s.id); deletingId = null },
            onDismiss = { deletingId = null },
        )
    }
    state.all.firstOrNull { it.id == sharingId }?.let { s ->
        ConfirmDialog(
            title = "Share sensitive snippet?",
            text = "The app you choose will receive the full text of \"${s.title}\".",
            confirmLabel = "Share", destructive = false,
            onConfirm = { sharingId = null; if (!SnippetActions.share(context, s)) vm.notice = "No app could share this." },
            onDismiss = { sharingId = null },
        )
    }
}

/** Tap copies. Long-press, or the three dots, opens Edit / Pin / Share / Delete. */
@Composable
private fun SnippetRow(s: Snippet, onCopy: () -> Unit, onEdit: () -> Unit, onPin: () -> Unit, onShare: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    AdCard(
        modifier = Modifier.padding(vertical = 4.dp).testTag("snippet_row"),
        onClick = onCopy, onLongClick = { menu = true }, onLongClickLabel = "More options",
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (s.pinned) {
                        Icon(Icons.Filled.PushPin, contentDescription = "Pinned", tint = AdColors.Blue, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    if (s.sensitive) {
                        Icon(Icons.Filled.Lock, contentDescription = "Sensitive", tint = AdColors.Warn, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(s.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    SnippetRules.preview(s), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = if (s.sensitive) Modifier.semantics { contentDescription = "Text hidden" } else Modifier,
                )
                if (s.tag.isNotEmpty()) Text("#${s.tag}", style = MaterialTheme.typography.labelSmall, color = AdColors.BlueSoft)
            }
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.semantics { contentDescription = "More options for ${s.title}" }.testTag("snippet_menu")) {
                    Icon(Icons.Filled.MoreVert, contentDescription = null, tint = AdColors.TextDim)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = AdColors.Surface2, modifier = Modifier.tagsAsIds()) {
                    DropdownMenuItem(text = { Text("Copy") }, onClick = { menu = false; onCopy() }, modifier = Modifier.testTag("snippet_copy"))
                    DropdownMenuItem(text = { Text("Edit") }, onClick = { menu = false; onEdit() }, modifier = Modifier.testTag("snippet_edit"))
                    DropdownMenuItem(text = { Text(if (s.pinned) "Unpin" else "Pin to top") }, onClick = { menu = false; onPin() }, modifier = Modifier.testTag("snippet_pin"))
                    DropdownMenuItem(text = { Text("Share") }, onClick = { menu = false; onShare() }, modifier = Modifier.testTag("snippet_share"))
                    DropdownMenuItem(text = { Text("Delete", color = AdColors.Bad) }, onClick = { menu = false; onDelete() }, modifier = Modifier.testTag("snippet_delete"))
                }
            }
        }
    }
}

@Composable
private fun SnippetForm(d: SnippetDraft, vm: SnippetsViewModel) {
    // The text of a sensitive snippet stays masked while editing until the user asks to see it.
    var reveal by remember(d.editingId) { mutableStateOf(false) }
    FormDialog(
        title = if (d.editingId == null) "New snippet" else "Edit snippet",
        onDismiss = { vm.closeDraft() },
        onSave = { vm.saveDraft() },
    ) {
        if (d.hint != null) Text(d.hint, style = MaterialTheme.typography.bodySmall, color = AdColors.Warn)
        TextInput(
            d.title, { v -> vm.edit { it.copy(title = v, errors = it.errors.copy(title = null)) } }, "Title",
            error = d.errors.title, maxLength = SnippetRules.MAX_TITLE,
            placeholder = if (d.sensitive) null else "Leave empty to use the first line",
        )
        TextInput(
            d.text, { v -> vm.edit { it.copy(text = v, errors = it.errors.copy(text = null)) } }, "Text",
            error = d.errors.text, singleLine = false, minLines = 3, maxLength = SnippetRules.MAX_TEXT,
            isPassword = d.sensitive && !reveal,
        )
        Text("${d.text.length} of ${SnippetRules.MAX_TEXT} characters", style = MaterialTheme.typography.labelSmall, color = AdColors.TextDim)
        TextInput(d.tag, { v -> vm.edit { it.copy(tag = v) } }, "Tag", maxLength = SnippetRules.MAX_TAG, placeholder = "Optional, e.g. work")
        SwitchRow("Pinned", d.pinned, { v -> vm.edit { it.copy(pinned = v) } }, description = "Shown at the top of the list.")
        SwitchRow(
            "Sensitive", d.sensitive, { v -> vm.edit { it.copy(sensitive = v) } },
            description = "Hides the text on screen and in search, and tells Android not to show it in the clipboard preview.",
        )
        if (d.sensitive) SwitchRow("Show text while editing", reveal, { reveal = it })
    }
}
