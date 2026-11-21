package com.adone.app.feature.knowledge.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.tagsAsIds
import com.adone.app.feature.knowledge.data.KnowledgeRepository
import com.adone.app.feature.knowledge.domain.EditorOps
import com.adone.app.feature.knowledge.domain.Markdown
import com.adone.app.feature.knowledge.domain.MdBlock
import com.adone.app.feature.knowledge.domain.MdSpan
import com.adone.app.feature.knowledge.domain.NoteFiles
import com.adone.app.feature.knowledge.domain.NoteStats
import com.adone.app.feature.knowledge.domain.Tags

/** Full-screen, distraction-free editor: no dialog, no Save button, autosave, undo / redo, edit and preview modes. */
@Composable
fun NoteEditorScreen(noteId: String?, onBack: () -> Unit) {
    val vm = adViewModel { NoteEditorViewModel(KnowledgeRepository(it), noteId) }
    val state by vm.state.collectState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }

    // A new note opens for writing; an existing one opens for reading.
    var preview by rememberSaveable { mutableStateOf(noteId != null) }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var field by remember { mutableStateOf(TextFieldValue("")) }

    // Keep the text field in step with content that changed underneath it (first load, undo, redo, ticked box).
    LaunchedEffect(state.loading, state.contentRevision) {
        if (!state.loading && field.text != state.content) {
            val cursor = field.selection.end.coerceIn(0, state.content.length)
            field = TextFieldValue(state.content, TextRange(if (field.text.isEmpty()) state.content.length else cursor))
        }
    }
    LaunchedEffect(state.message) {
        state.message?.let { snackbar.showSnackbar(it); vm.messageShown() }
    }

    val exportMd = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        if (uri != null) vm.export(context.contentResolver, uri, markdown = true)
    }
    val exportTxt = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) vm.export(context.contentResolver, uri, markdown = false)
    }

    fun leave() { vm.flush(); onBack() }
    BackHandler { leave() }
    // Leaving the app (home button, screen off) also writes what is pending.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.flush() }
    DisposableEffect(Unit) { onDispose { vm.flush() } }

    fun apply(edit: EditorOps.Edit) {
        if (vm.onContent(edit.text)) field = TextFieldValue(edit.text, TextRange(edit.selectionStart, edit.selectionEnd))
    }

    val resolvedTitle = NoteFiles.resolveTitle(state.title, state.content)

    ScreenScaffold(
        title = when {
            state.loading || state.missing -> "Note"
            !state.saved -> "Saving…"
            state.archived -> "Saved · Archived"
            else -> "Saved"
        },
        onBack = { leave() },
        snackbar = snackbar,
        actions = {
            if (!state.loading && !state.missing) {
                IconButton(onClick = { vm.undo() }, enabled = state.canUndo, modifier = Modifier.testTag("note_undo")) {
                    Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo")
                }
                IconButton(onClick = { vm.redo() }, enabled = state.canRedo, modifier = Modifier.testTag("note_redo")) {
                    Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Redo")
                }
                IconButton(onClick = { preview = !preview }, modifier = Modifier.testTag("note_mode")) {
                    Icon(
                        if (preview) Icons.Filled.Edit else Icons.Filled.Visibility,
                        contentDescription = if (preview) "Switch to editing" else "Switch to preview",
                    )
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More note actions") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = AdColors.Surface2, modifier = Modifier.tagsAsIds()) {
                        if (!state.archived) {
                            DropdownMenuItem(text = { Text(if (state.pinned) "Unpin" else "Pin") }, onClick = { menu = false; vm.setPinned(!state.pinned) })
                        }
                        DropdownMenuItem(
                            text = { Text(if (state.archived) "Restore from archive" else "Archive") },
                            onClick = { menu = false; vm.setArchived(!state.archived) },
                        )
                        DropdownMenuItem(text = { Text("Share as text") }, onClick = {
                            menu = false
                            shareText(context, resolvedTitle, state.content) { vm.flush() }
                        })
                        DropdownMenuItem(text = { Text("Export as .md") }, onClick = {
                            menu = false
                            try { exportMd.launch(NoteFiles.exportName(resolvedTitle, "md")) } catch (e: ActivityNotFoundException) { /* no file picker on this device */ }
                        })
                        DropdownMenuItem(text = { Text("Export as .txt") }, onClick = {
                            menu = false
                            try { exportTxt.launch(NoteFiles.exportName(resolvedTitle, "txt")) } catch (e: ActivityNotFoundException) { /* no file picker on this device */ }
                        })
                        DropdownMenuItem(text = { Text("Delete", color = AdColors.Bad) }, onClick = { menu = false; confirmDelete = true })
                    }
                }
            }
        },
    ) { padding ->
        when {
            state.loading -> CenterMessage("Loading…")
            state.missing -> CenterMessage("This note no longer exists.")
            else -> Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()).imePadding()) {
                if (preview) {
                    PreviewBody(
                        title = resolvedTitle, tags = state.tags, content = state.content, modifier = Modifier.weight(1f),
                        onToggle = { vm.toggleCheck(it) }, onLink = { openLink(context, it) },
                    )
                } else {
                    EditBody(
                        state = state, field = field, modifier = Modifier.weight(1f),
                        onTitle = { vm.onTitle(it) }, onTags = { vm.onTags(it) },
                        onField = { next ->
                            // Selection-only changes are always accepted; text changes go through the view model.
                            if (next.text == field.text || vm.onContent(next.text)) field = next
                        },
                    )
                    FormatBar(
                        onWrap = { marker -> apply(EditorOps.wrap(field.text, field.selection.start, field.selection.end, marker)) },
                        onPrefix = { prefix -> apply(EditorOps.toggleLinePrefix(field.text, field.selection.start, prefix)) },
                    )
                }
                HorizontalDivider(color = AdColors.Hairline)
                Text(
                    NoteStats.label(state.content),
                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp).testTag("note_counts"),
                )
            }
        }
    }

    if (confirmDelete) {
        ConfirmDialog(
            title = "Delete note?", text = "\"$resolvedTitle\" will be deleted.",
            onConfirm = { confirmDelete = false; vm.delete(onDone = onBack) }, onDismiss = { confirmDelete = false },
        )
    }
}

private fun shareText(context: Context, title: String, content: String, beforeLeaving: () -> Unit) {
    beforeLeaving()
    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, title)
        .putExtra(Intent.EXTRA_TEXT, listOf(title, content.trim()).filter { it.isNotBlank() }.joinToString("\n\n"))
    try {
        context.startActivity(Intent.createChooser(send, "Share note").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        // No app can receive text; nothing to do.
    }
}

/** Opens a link from a note in the browser / mail app. Only http, https and mailto are ever linked. */
private fun openLink(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        // No app can open it; the address stays readable in the note.
    }
}

// ───────────────────────── Edit mode ─────────────────────────

@Composable
private fun Placeholder(show: Boolean, text: String, style: TextStyle, inner: @Composable () -> Unit) {
    Box {
        if (show) Text(text, style = style, color = AdColors.Outline)
        inner()
    }
}

@Composable
private fun EditBody(
    state: NoteEditorState, field: TextFieldValue, modifier: Modifier,
    onTitle: (String) -> Unit, onTags: (String) -> Unit, onField: (TextFieldValue) -> Unit,
) {
    val titleStyle = MaterialTheme.typography.headlineSmall.copy(color = AdColors.Text, fontWeight = FontWeight.SemiBold)
    val bodyStyle = MaterialTheme.typography.bodyLarge.copy(color = AdColors.Text)
    val tagStyle = MaterialTheme.typography.bodyMedium.copy(color = AdColors.BlueSoft)
    Column(modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        BasicTextField(
            value = state.title, onValueChange = onTitle, textStyle = titleStyle, singleLine = true,
            cursorBrush = SolidColor(AdColors.Blue),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("note_title").semantics { contentDescription = "Title" },
            decorationBox = { inner -> Placeholder(state.title.isEmpty(), "Title", titleStyle, inner) },
        )
        BasicTextField(
            value = state.tags, onValueChange = onTags, textStyle = tagStyle, singleLine = true,
            cursorBrush = SolidColor(AdColors.Blue),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 12.dp).testTag("note_tags").semantics { contentDescription = "Tags, comma separated" },
            decorationBox = { inner -> Placeholder(state.tags.isEmpty(), "Tags, comma separated", tagStyle, inner) },
        )
        BasicTextField(
            value = field, onValueChange = onField, textStyle = bodyStyle,
            cursorBrush = SolidColor(AdColors.Blue),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth().weight(1f).testTag("note_content").semantics { contentDescription = "Note text" },
            decorationBox = { inner ->
                Box(Modifier.fillMaxSize()) {
                    Placeholder(field.text.isEmpty(), "Start writing. Markdown works: # heading, **bold**, - list, - [ ] task", bodyStyle, inner)
                }
            },
        )
    }
}

/** One-tap Markdown helpers above the keyboard. */
@Composable
private fun FormatBar(onWrap: (String) -> Unit, onPrefix: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { onPrefix("# ") }, modifier = Modifier.semantics { contentDescription = "Heading" }) { Text("H", fontWeight = FontWeight.Bold) }
        TextButton(onClick = { onWrap("**") }, modifier = Modifier.semantics { contentDescription = "Bold" }) { Text("B", fontWeight = FontWeight.Bold) }
        TextButton(onClick = { onWrap("*") }, modifier = Modifier.semantics { contentDescription = "Italic" }) { Text("I", fontStyle = FontStyle.Italic) }
        TextButton(onClick = { onPrefix("- ") }) { Text("List") }
        TextButton(onClick = { onPrefix("1. ") }) { Text("1. List") }
        TextButton(onClick = { onPrefix("- [ ] ") }) { Text("Task") }
        TextButton(onClick = { onWrap("`") }) { Text("Code", fontFamily = FontFamily.Monospace) }
    }
}

// ───────────────────────── Preview mode ─────────────────────────

@Composable
private fun PreviewBody(title: String, tags: String, content: String, modifier: Modifier, onToggle: (Int) -> Unit, onLink: (String) -> Unit) {
    val blocks = remember(content) { Markdown.parse(content) }
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
        val tagList = Tags.parse(tags)
        if (tagList.isNotEmpty()) Text(tagList.joinToString(" ") { "#$it" }, style = MaterialTheme.typography.bodyMedium, color = AdColors.BlueSoft)
        Spacer(Modifier.height(12.dp))
        if (blocks.isEmpty()) Text("This note is empty. Switch to editing to write.", color = AdColors.TextDim)
        MarkdownBlocks(blocks, onToggle, onLink)
        Spacer(Modifier.height(24.dp))
    }
}

private fun spansToText(spans: List<MdSpan>, onLink: (String) -> Unit): AnnotatedString = buildAnnotatedString {
    spans.forEach { s ->
        val style = SpanStyle(
            fontWeight = if (s.bold) FontWeight.Bold else null,
            fontStyle = if (s.italic) FontStyle.Italic else null,
            fontFamily = if (s.code) FontFamily.Monospace else null,
            background = if (s.code) AdColors.Surface2 else androidx.compose.ui.graphics.Color.Unspecified,
        )
        val url = s.link
        if (url != null) {
            val link = LinkAnnotation.Clickable(
                tag = url, styles = TextLinkStyles(SpanStyle(color = AdColors.Blue, textDecoration = TextDecoration.Underline)),
            ) { onLink(url) }
            withLink(link) { withStyle(style) { append(s.text) } }
        } else {
            withStyle(style) { append(s.text) }
        }
    }
}

@Composable
internal fun MarkdownBlocks(blocks: List<MdBlock>, onToggle: (Int) -> Unit, onLink: (String) -> Unit) {
    val body = MaterialTheme.typography.bodyLarge
    blocks.forEach { block ->
        when (block) {
            is MdBlock.Heading -> Text(
                spansToText(block.spans, onLink),
                style = when (block.level) {
                    1 -> MaterialTheme.typography.headlineSmall
                    2 -> MaterialTheme.typography.titleLarge
                    3 -> MaterialTheme.typography.titleMedium
                    else -> MaterialTheme.typography.titleSmall
                },
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 12.dp, bottom = 4.dp).semantics { heading() },
            )
            is MdBlock.Paragraph -> Text(spansToText(block.spans, onLink), style = body, modifier = Modifier.padding(vertical = 4.dp))
            is MdBlock.Bullet -> Row(Modifier.padding(start = (block.depth * 16).dp, top = 2.dp, bottom = 2.dp)) {
                Text("•", style = body, color = AdColors.Blue, modifier = Modifier.width(20.dp))
                Text(spansToText(block.spans, onLink), style = body)
            }
            is MdBlock.Numbered -> Row(Modifier.padding(start = (block.depth * 16).dp, top = 2.dp, bottom = 2.dp)) {
                Text("${block.number}.", style = body, color = AdColors.Blue, modifier = Modifier.width(28.dp))
                Text(spansToText(block.spans, onLink), style = body)
            }
            is MdBlock.Check -> Row(Modifier.padding(start = (block.depth * 16).dp), verticalAlignment = Alignment.CenterVertically) {
                val label = block.spans.joinToString("") { it.text }
                Checkbox(
                    checked = block.checked, onCheckedChange = { onToggle(block.line) },
                    modifier = Modifier.semantics { contentDescription = if (block.checked) "Untick $label" else "Tick $label" },
                )
                Text(
                    spansToText(block.spans, onLink), style = body,
                    color = if (block.checked) AdColors.TextDim else AdColors.Text,
                    textDecoration = if (block.checked) TextDecoration.LineThrough else null,
                )
            }
            is MdBlock.Code -> Text(
                block.text, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace,
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(8.dp)).background(AdColors.Surface2)
                    .horizontalScroll(rememberScrollState()).padding(12.dp),
            )
            is MdBlock.Quote -> Row(Modifier.padding(vertical = 4.dp)) {
                Box(Modifier.width(3.dp).height(24.dp).background(AdColors.BlueDim))
                Text(spansToText(block.spans, onLink), style = body, color = AdColors.TextDim, modifier = Modifier.padding(start = 12.dp))
            }
            MdBlock.Rule -> HorizontalDivider(Modifier.padding(vertical = 12.dp), color = AdColors.Outline)
        }
    }
}
