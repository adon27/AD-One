package com.adone.app.feature.knowledge.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.StickyNote2
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adone.app.core.database.entity.Note
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.tagsAsIds
import com.adone.app.core.util.Dates
import com.adone.app.feature.knowledge.domain.Markdown
import com.adone.app.feature.knowledge.domain.NoteQuery
import com.adone.app.feature.knowledge.domain.NoteSort
import com.adone.app.feature.knowledge.domain.TagOps
import com.adone.app.feature.knowledge.domain.Tags

private const val ALL_TAGS = ""

/** What the Notes tab is showing; kept by the screen so it survives tab switches and rotation. */
internal class NotesViewState(
    val query: String, val onQuery: (String) -> Unit,
    val tag: String, val onTag: (String) -> Unit,
    val archived: Boolean, val onArchived: (Boolean) -> Unit,
    val sort: NoteSort, val onSort: (NoteSort) -> Unit,
)

/** Text with every search match marked: bold on a blue background, so it does not rely on colour alone. */
private fun highlighted(text: String, query: String): AnnotatedString = buildAnnotatedString {
    append(text)
    NoteQuery.ranges(text, query).forEach { r ->
        addStyle(SpanStyle(background = AdColors.BlueDim, color = AdColors.Text, fontWeight = FontWeight.Bold), r.first, r.last + 1)
    }
}

@Composable
internal fun NotesTab(state: KnowledgeUiState, vm: KnowledgeViewModel, view: NotesViewState, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    var managingTags by rememberSaveable { mutableStateOf(false) }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importNote(context.contentResolver, uri)
    }
    fun pickFile() {
        try {
            importer.launch(arrayOf("text/plain", "text/markdown", "text/x-markdown", "application/octet-stream"))
        } catch (e: ActivityNotFoundException) {
            // No file picker on this device; nothing can be imported.
        }
    }

    val active = state.notes.filter { !it.archived }
    val archivedCount = state.notes.size - active.size
    // Tags offered as filters are the ones used in the view being shown.
    val tags = remember(state.notes, view.archived) { Tags.all(state.notes.filter { it.archived == view.archived }.map { it.tags }) }
    val activeTag = if (view.tag in tags) view.tag else ALL_TAGS
    val visible = remember(state.notes, view.query, activeTag, view.archived, view.sort) {
        NoteQuery.list(state.notes, view.archived, activeTag, view.query, view.sort)
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = knowledgeListPadding) {
        item(key = "views") {
            ChipRow(
                listOf(false, true), view.archived, view.onArchived,
                label = { if (it) "Archived ($archivedCount)" else "Notes (${active.size})" },
            )
        }
        item(key = "tools") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { pickFile() }, modifier = Modifier.testTag("notes_import")) { Text("Import .md / .txt") }
                if (state.allTags.isNotEmpty()) TextButton(onClick = { managingTags = true }, modifier = Modifier.testTag("notes_tags")) { Text("Manage tags") }
            }
        }
        if (state.notes.isEmpty()) {
            item(key = "empty") {
                EmptyState(Icons.Filled.StickyNote2, "No notes yet", "Tap New note to start writing. Notes save themselves as you type.")
            }
            return@LazyColumn
        }
        item(key = "search") { TextInput(view.query, view.onQuery, "Search notes", maxLength = 100, placeholder = "Title, text or tag") }
        item(key = "sort") { DropdownInput("Sort by", NoteSort.entries, view.sort, view.onSort, optionLabel = { it.label }) }
        if (tags.isNotEmpty()) {
            item(key = "tags") {
                ChipRow(listOf(ALL_TAGS) + tags, activeTag, view.onTag, label = { if (it == ALL_TAGS) "All tags" else "#$it" })
            }
        }
        if (visible.isEmpty()) {
            item(key = "no_match") {
                Text(
                    when {
                        view.archived && archivedCount == 0 -> "Nothing is archived. Archive a note to move it out of the way without deleting it."
                        !view.archived && active.isEmpty() -> "Every note is archived. Tap New note to write another."
                        else -> "No notes match your search or tag."
                    },
                    color = AdColors.TextDim, modifier = Modifier.padding(vertical = 24.dp),
                )
            }
        }
        items(visible, key = { it.id }) { n ->
            NoteRow(
                n, view.query, onOpen = { onOpen(n.id) }, onDelete = { deletingId = n.id },
                onPin = { vm.setPinned(n.id, !n.pinned) }, onArchive = { vm.setArchived(n.id, !n.archived) },
            )
        }
    }

    state.notes.firstOrNull { it.id == deletingId }?.let { n ->
        ConfirmDialog(
            title = "Delete note?", text = "\"${n.title}\" will be deleted. To keep it out of sight instead, archive it.",
            onConfirm = { vm.deleteNote(n.id); deletingId = null }, onDismiss = { deletingId = null },
        )
    }
    if (managingTags) TagManager(state.notes, vm, onClose = { managingTags = false })
}

@Composable
private fun NoteRow(n: Note, query: String, onOpen: () -> Unit, onDelete: () -> Unit, onPin: () -> Unit, onArchive: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val tags = Tags.parse(n.tags).joinToString(" ") { "#$it" }
    val snippet = remember(n.content, query) { NoteQuery.snippet(plainPreview(n.content), query) }
    val progress = remember(n.content) { Markdown.checkProgress(n.content) }
    val meta = listOfNotNull(
        if (n.pinned) "Pinned" else null,
        if (n.archived) "Archived" else null,
        progress?.let { "${it.first}/${it.second} done" },
        "Edited ${Dates.relative(Dates.epochDayOf(n.updatedAt)).lowercase()}",
    ).joinToString(" · ")
    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable(onClick = onOpen).testTag("note_${n.title}"),
        colors = CardDefaults.cardColors(containerColor = AdColors.Surface1, contentColor = AdColors.Text),
        border = BorderStroke(1.dp, AdColors.Hairline),
    ) {
        Row(Modifier.heightIn(min = 56.dp).padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (n.pinned || n.archived) {
                Icon(if (n.archived) Icons.Filled.Archive else Icons.Filled.PushPin, contentDescription = null, tint = AdColors.Blue)
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(highlighted(n.title, query), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (snippet.isNotBlank()) {
                    Text(highlighted(snippet, query), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (tags.isNotBlank()) {
                    Text(highlighted(tags, query), style = MaterialTheme.typography.bodySmall, color = AdColors.BlueSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(meta, style = MaterialTheme.typography.labelSmall, color = AdColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.semantics { contentDescription = "More options for ${n.title}" }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = null, tint = AdColors.TextDim)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = AdColors.Surface2, modifier = Modifier.tagsAsIds()) {
                    DropdownMenuItem(text = { Text("Edit") }, onClick = { menu = false; onOpen() })
                    if (!n.archived) DropdownMenuItem(text = { Text(if (n.pinned) "Unpin" else "Pin") }, onClick = { menu = false; onPin() })
                    DropdownMenuItem(text = { Text(if (n.archived) "Restore" else "Archive") }, onClick = { menu = false; onArchive() })
                    DropdownMenuItem(text = { Text("Delete", color = AdColors.Bad) }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}

/** Rename or remove a tag on every note that has it. */
@Composable
private fun TagManager(notes: List<Note>, vm: KnowledgeViewModel, onClose: () -> Unit) {
    val counts = remember(notes) { TagOps.counts(notes.map { it.tags }) }
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }

    FormDialog(title = "Manage tags", onDismiss = onClose, onSave = onClose, saveLabel = "Done") {
        if (counts.isEmpty()) Text("There are no tags. Add tags to a note in the editor.", color = AdColors.TextDim)
        counts.forEach { (tag, count) ->
            ListRow(
                title = "#$tag", subtitle = "$count ${if (count == 1) "note" else "notes"}",
                onEdit = { renaming = tag }, onDelete = { removing = tag },
            )
        }
        Text("Renaming or deleting a tag changes it on every note, archived ones included. Notes are never deleted here.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
    }

    renaming?.let { tag ->
        var name by rememberSaveable(tag) { mutableStateOf(tag) }
        var error by remember(tag) { mutableStateOf<String?>(null) }
        FormDialog(
            title = "Rename #$tag", onDismiss = { renaming = null },
            onSave = {
                error = vm.renameTag(tag, name)
                if (error == null) renaming = null
            },
        ) {
            TextInput(name, { name = it }, "Tag name", error = error, maxLength = Tags.MAX_TAG_LENGTH)
            Text("Renaming to a tag that already exists merges the two.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        }
    }
    removing?.let { tag ->
        val count = counts.firstOrNull { it.first == tag }?.second ?: 0
        ConfirmDialog(
            title = "Delete tag #$tag?", text = "The tag will be removed from $count ${if (count == 1) "note" else "notes"}. The notes themselves are kept.",
            onConfirm = { vm.deleteTag(tag); removing = null }, onDismiss = { removing = null },
        )
    }
}

/** Strips the most common Markdown markers so the list preview reads as plain text (the note itself is unchanged). */
private fun plainPreview(markdown: String): String = markdown.lineSequence().joinToString("\n") { line ->
    line.replace(Regex("""^\s{0,3}(#{1,6}\s+|>\s?|[-*+]\s+\[[ xX]\]\s+|[-*+]\s+|\d+[.)]\s+)"""), "")
        .replace(Regex("""(\*\*|__|~~|`)"""), "")
        .replace(Regex("""\[([^\]]+)\]\([^)]*\)"""), "$1")
}