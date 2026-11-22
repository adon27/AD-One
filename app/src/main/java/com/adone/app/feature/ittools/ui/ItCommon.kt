package com.adone.app.feature.ittools.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PersistableBundle
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.LocalAppContainer
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.feature.ittools.data.ItRepository
import kotlinx.coroutines.launch

/** Clipboard entries travel through a binder transaction with a hard size limit; beyond this the copy would fail or crash. */
internal const val CLIP_MAX = 200_000

/** Longer text is shared as a file instead of inside the intent. */
private const val SHARE_INLINE_MAX = 60_000

/** Copies and says what happened. [sensitive] hides the value from the system's clipboard preview. */
internal fun Context.itCopy(text: String, sensitive: Boolean = false): String {
    if (text.isEmpty()) return "Nothing to copy"
    if (text.length > CLIP_MAX) return "Too large for the clipboard. Use Share or Save instead."
    val clipboard = getSystemService(ClipboardManager::class.java) ?: return "The clipboard is not available"
    val clip = ClipData.newPlainText("AD ONE", text)
    if (sensitive) clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    return try {
        clipboard.setPrimaryClip(clip)
        if (sensitive) "Copied. It is hidden from clipboard previews." else "Copied"
    } catch (e: RuntimeException) {
        "Could not copy"
    }
}

/** The clipboard's text, cut to [max] characters; null when it is empty or holds something that is not text. */
internal fun Context.itPaste(max: Int): String? = try {
    getSystemService(ClipboardManager::class.java)?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()?.take(max)?.takeIf { it.isNotEmpty() }
} catch (e: RuntimeException) {
    null
}

/** Hands an address to whichever app handles it. Returns false when none does. */
internal fun Context.itOpen(uri: String): Boolean = try {
    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (e: ActivityNotFoundException) {
    false
} catch (e: RuntimeException) {
    // SecurityException from a non-exported handler, or a malformed address rejected by the system.
    false
}

internal fun Context.itLaunch(intent: Intent?, onFail: (String) -> Unit) {
    if (intent == null) { onFail("That could not be prepared for sharing"); return }
    try { startActivity(intent) } catch (e: ActivityNotFoundException) { onFail("No app on this phone can take this") } catch (e: RuntimeException) { onFail("The other app refused it") }
}

/** Shows one message at a time; a newer one replaces the one on screen instead of queueing behind it. */
@Composable
internal fun rememberNotify(snackbar: SnackbarHostState): (String) -> Unit {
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

/** Share for text of any length: short text inside the intent, long text as a file. */
@Composable
internal fun rememberShare(notify: (String) -> Unit): (text: String, fileName: String) -> Unit {
    val context = LocalContext.current
    val container = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    return remember(notify) {
        { text: String, fileName: String ->
            when {
                text.isEmpty() -> notify("Nothing to share")
                text.length <= SHARE_INLINE_MAX -> context.itLaunch(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share"), notify)
                else -> { scope.launch { context.itLaunch(ItRepository(container).shareTextFile(text, fileName), notify) } }
            }
        }
    }
}

internal val Mono = FontFamily.Monospace

/** Frame of every tool: title bar with back, a scrolling column, room for the keyboard. */
@Composable
internal fun ItScreen(
    title: String,
    onBack: () -> Unit,
    snackbar: SnackbarHostState,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    ScreenScaffold(title = title, onBack = onBack, snackbar = snackbar, actions = actions) { padding ->
        Column(
            Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()).imePadding().verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

/**
 * Text field of the toolbox: monospace, no auto-correct (it would rewrite hashes and host names), with paste and
 * clear buttons. [lines] > 1 makes a multi-line editor.
 */
@Composable
internal fun ItInput(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    tag: String? = null,
    lines: Int = 1,
    maxLength: Int = 100_000,
    mono: Boolean = true,
    password: Boolean = false,
    error: String? = null,
    placeholder: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    paste: Boolean = true,
) {
    val context = LocalContext.current
    var reveal by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.length <= maxLength) onValueChange(it) else onValueChange(it.take(maxLength)) },
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        isError = error != null,
        supportingText = error?.let { { Text(it, color = AdColors.Bad, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) } },
        singleLine = lines <= 1,
        minLines = lines.coerceAtLeast(1),
        maxLines = if (lines <= 1) 1 else lines + 6,
        textStyle = if (mono) TextStyle(fontFamily = Mono, fontSize = 14.sp, color = AdColors.Text) else MaterialTheme.typography.bodyLarge.copy(color = AdColors.Text),
        visualTransformation = if (password && !reveal) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (password) KeyboardType.Password else keyboardType,
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
        ),
        trailingIcon = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (password) IconButton(onClick = { reveal = !reveal }) {
                    Icon(if (reveal) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = if (reveal) "Hide $label" else "Show $label", tint = AdColors.TextDim)
                }
                if (value.isNotEmpty()) IconButton(onClick = { onValueChange("") }) { Icon(Icons.Filled.Clear, contentDescription = "Clear $label", tint = AdColors.TextDim) }
                else if (paste) IconButton(onClick = { context.itPaste(maxLength)?.let(onValueChange) }, modifier = if (tag != null) Modifier.testTag("${tag}_paste") else Modifier) {
                    Icon(Icons.Filled.ContentPaste, contentDescription = "Paste into $label", tint = AdColors.Blue)
                }
            }
        },
        modifier = modifier.fillMaxWidth().then(if (tag != null) Modifier.testTag(tag) else Modifier),
    )
}

@Composable
internal fun ItChip(text: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    AssistChip(
        onClick = onClick,
        enabled = enabled,
        label = { Text(text) },
        leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp)) },
        colors = AssistChipDefaults.assistChipColors(labelColor = AdColors.Text, leadingIconContentColor = AdColors.Blue),
        modifier = modifier,
    )
}

/**
 * The Copy / Share / Paste / Clear row every tool has. [text] is read at the moment of the tap.
 * Test tags: it_<tool>_copy, it_<tool>_share, it_<tool>_paste, it_<tool>_clear.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ItActions(
    tool: String,
    text: () -> String,
    notify: (String) -> Unit,
    modifier: Modifier = Modifier,
    onPaste: ((String) -> Unit)? = null,
    onClear: (() -> Unit)? = null,
    sensitive: Boolean = false,
    pasteMax: Int = 100_000,
    extra: @Composable FlowRowScope.() -> Unit = {},
) {
    val context = LocalContext.current
    val share = rememberShare(notify)
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ItChip("Copy", Icons.Filled.ContentCopy, { notify(context.itCopy(text(), sensitive)) }, Modifier.testTag("it_${tool}_copy"))
        ItChip("Share", Icons.Filled.Share, { share(text(), "$tool.txt") }, Modifier.testTag("it_${tool}_share"))
        if (onPaste != null) ItChip("Paste", Icons.Filled.ContentPaste, { context.itPaste(pasteMax)?.let(onPaste) ?: notify("The clipboard has no text") }, Modifier.testTag("it_${tool}_paste"))
        if (onClear != null) ItChip("Clear", Icons.Filled.DeleteSweep, onClear, Modifier.testTag("it_${tool}_clear"))
        extra()
    }
}

/** The main action of a tool. Shows a spinner in place of the icon while [busy]. Test tag: it_<tool>_run. */
@Composable
internal fun ItRun(text: String, tool: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, busy: Boolean = false, tagSuffix: String = "run") {
    Button(onClick = onClick, enabled = enabled && !busy, modifier = modifier.heightIn(min = 48.dp).testTag("it_${tool}_$tagSuffix")) {
        if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = AdColors.Black, strokeWidth = 2.dp)
        else Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text)
    }
}

/** Label / value rows; tapping a row copies its value. */
@Composable
internal fun ItRows(rows: List<Pair<String, String>>, notify: (String) -> Unit, modifier: Modifier = Modifier, tag: String? = null) {
    val context = LocalContext.current
    AdCard(modifier.then(if (tag != null) Modifier.testTag(tag) else Modifier)) {
        rows.forEachIndexed { i, (label, value) ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Copy $label") { notify(context.itCopy(value)) }.heightIn(min = 44.dp).padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
                    Text(value, fontFamily = Mono, fontSize = 14.sp, color = AdColors.Text)
                }
                Icon(Icons.Filled.ContentCopy, contentDescription = null, tint = AdColors.TextDim, modifier = Modifier.size(16.dp))
            }
            if (i < rows.lastIndex) Box(Modifier.fillMaxWidth().heightIn(min = 1.dp).background(AdColors.Hairline))
        }
    }
}

/** Read-only monospace result that can be selected. Shows at most [maxChars]; Copy / Share still act on the full text. */
@Composable
internal fun ItOutput(text: String, modifier: Modifier = Modifier, tag: String? = null, maxChars: Int = 20_000) {
    val shown = if (text.length > maxChars) text.substring(0, maxChars) else text
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AdColors.Surface2).border(1.dp, AdColors.Hairline, RoundedCornerShape(12.dp)).padding(12.dp)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier),
    ) {
        SelectionContainer { Text(shown, fontFamily = Mono, fontSize = 13.sp, color = AdColors.Text) }
        if (text.length > maxChars) {
            Spacer(Modifier.heightIn(min = 6.dp))
            Text("Showing the first $maxChars of ${text.length} characters. Copy, Share and Save use all of it.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        }
    }
}

internal enum class Tone { GOOD, WARN, BAD, INFO }

/** One-line verdict with an icon as well as a colour, announced when it changes. */
@Composable
internal fun ItStatus(text: String, tone: Tone, modifier: Modifier = Modifier, tag: String? = null) {
    val (color, icon) = when (tone) {
        Tone.GOOD -> AdColors.Good to Icons.Filled.CheckCircle
        Tone.WARN -> AdColors.Warn to Icons.Filled.Warning
        Tone.BAD -> AdColors.Bad to Icons.Filled.Error
        Tone.INFO -> AdColors.BlueSoft to Icons.Filled.Info
    }
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(color.copy(alpha = 0.12f)).border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(12.dp)).padding(12.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }.then(if (tag != null) Modifier.testTag(tag) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = AdColors.Text)
    }
}

@Composable
internal fun ItNote(text: String, modifier: Modifier = Modifier, color: Color = AdColors.TextDim) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = color, modifier = modifier)
}

/** A small "ONLINE" marker for the few actions that leave the phone. */
@Composable
internal fun OnlineBadge(modifier: Modifier = Modifier) {
    Text(
        "ONLINE", style = MaterialTheme.typography.labelSmall, color = AdColors.Warn,
        modifier = modifier.clip(RoundedCornerShape(6.dp)).border(1.dp, AdColors.Warn, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp)
            .semantics { contentDescription = "Uses the internet" },
    )
}

/** Content that slides in when it becomes available, so a result appearing is noticed. */
@Composable
internal fun ColumnScope.ItReveal(visible: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(visible = visible) { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { content() } }
}
