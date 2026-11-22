package com.adone.app.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Standard screen frame: black top bar, optional back button, actions, FAB and snackbar host. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenScaffold(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    fab: (@Composable () -> Unit)? = null,
    snackbar: SnackbarHostState? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        containerColor = AdColors.Black,
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() }) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack, modifier = Modifier.testTag("nav_back")) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
                actions = actions,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = AdColors.Black, scrolledContainerColor = AdColors.Black,
                    titleContentColor = AdColors.Text, navigationIconContentColor = AdColors.Text,
                    actionIconContentColor = AdColors.Blue,
                ),
            )
        },
        floatingActionButton = { fab?.invoke() },
        snackbarHost = { if (snackbar != null) SnackbarHost(snackbar) },
        content = content,
    )
}

@Composable
fun AddFab(text: String, onClick: () -> Unit) {
    ExtendedFloatingActionButton(
        onClick = onClick,
        icon = { Icon(Icons.Filled.Add, contentDescription = null) },
        text = { Text(text) },
        containerColor = AdColors.Blue,
        contentColor = AdColors.Black,
        modifier = Modifier.testTag("fab_add"),
    )
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    Row(
        modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text, style = MaterialTheme.typography.titleSmall, color = AdColors.BlueSoft,
            fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).semantics { heading() },
        )
        if (actionLabel != null && onAction != null) TextButton(onClick = onAction) { Text(actionLabel) }
    }
}

@Composable
fun AdCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = CardDefaults.cardColors(containerColor = AdColors.Surface1, contentColor = AdColors.Text)
    val border = BorderStroke(1.dp, AdColors.Hairline)
    if (onClick != null && onLongClick != null) {
        // Tap opens, long-press offers a second action (announced to screen readers through its label).
        Card(modifier = modifier.fillMaxWidth(), colors = colors, border = border) {
            Column(
                Modifier.fillMaxWidth()
                    .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = onLongClickLabel, role = androidx.compose.ui.semantics.Role.Button)
                    .padding(16.dp),
                content = content,
            )
        }
    } else if (onClick != null) {
        // Cards give a little under the finger so a tap feels acknowledged before the next screen appears.
        val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        val pressed by source.collectIsPressedAsState()
        val scale by androidx.compose.animation.core.animateFloatAsState(if (pressed) 0.98f else 1f, label = "cardPress")
        Card(onClick = onClick, modifier = modifier.fillMaxWidth().graphicsLayer { scaleX = scale; scaleY = scale }, colors = colors, border = border, interactionSource = source) {
            Column(Modifier.padding(16.dp), content = content)
        }
    } else {
        Card(modifier = modifier.fillMaxWidth(), colors = colors, border = border) {
            Column(Modifier.padding(16.dp), content = content)
        }
    }
}

/** Compact number tile for summaries. Put several in a Row with Modifier.weight(1f). */
@Composable
fun StatTile(label: String, value: String, modifier: Modifier = Modifier, sub: String? = null, valueColor: Color = AdColors.Text) {
    Card(
        modifier = modifier.semantics(mergeDescendants = true) {},
        colors = CardDefaults.cardColors(containerColor = AdColors.Surface1, contentColor = AdColors.Text),
        border = BorderStroke(1.dp, AdColors.Hairline),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(value, style = MaterialTheme.typography.titleLarge, color = valueColor, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, hint: String, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = AdColors.BlueDim, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(4.dp))
        Text(hint, style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim, textAlign = TextAlign.Center)
    }
}

/**
 * Standard list row. Tapping the row calls [onClick]; the overflow menu offers Edit / Delete when the
 * corresponding callbacks are supplied (delete should open a [ConfirmDialog]).
 */
@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    onEdit: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    extraMenu: List<Pair<String, () -> Unit>> = emptyList(),
) {
    var menu by remember { mutableStateOf(false) }
    Card(
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        colors = CardDefaults.cardColors(containerColor = AdColors.Surface1, contentColor = AdColors.Text),
        border = BorderStroke(1.dp, AdColors.Hairline),
    ) {
        Row(Modifier.heightIn(min = 56.dp).padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (leading != null) { leading(); Spacer(Modifier.width(12.dp)) }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!subtitle.isNullOrBlank()) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (trailing != null) { Spacer(Modifier.width(8.dp)); trailing() }
            if (onEdit != null || onDelete != null || extraMenu.isNotEmpty()) {
                Box {
                    IconButton(onClick = { menu = true }, modifier = Modifier.semantics { contentDescription = "More options for $title" }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = null, tint = AdColors.TextDim)
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = AdColors.Surface2, modifier = Modifier.tagsAsIds()) {
                        if (onEdit != null) DropdownMenuItem(text = { Text("Edit") }, onClick = { menu = false; onEdit() })
                        extraMenu.forEach { (label, action) ->
                            DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; action() })
                        }
                        if (onDelete != null) DropdownMenuItem(text = { Text("Delete", color = AdColors.Bad) }, onClick = { menu = false; onDelete() })
                    }
                }
            } else {
                Spacer(Modifier.width(8.dp))
            }
        }
    }
}

@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String = "Delete",
    destructive: Boolean = true,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.tagsAsIds(),
        containerColor = AdColors.Surface2,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag("dialog_confirm")) {
                Text(confirmLabel, color = if (destructive) AdColors.Bad else AdColors.Blue)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("dialog_cancel")) { Text("Cancel") } },
    )
}

/** Labelled progress bar; [progress] is clamped to 0..1. Turns amber/red when [over] is set. */
@Composable
fun LabeledProgress(label: String, progress: Float, trailing: String, modifier: Modifier = Modifier, over: Boolean = false) {
    Column(modifier.fillMaxWidth().padding(vertical = 6.dp).semantics(mergeDescendants = true) {}) {
        Row {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(trailing, style = MaterialTheme.typography.bodySmall, color = if (over) AdColors.Bad else AdColors.TextDim)
        }
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(
            progress = { progress.coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(6.dp),
            color = if (over) AdColors.Bad else AdColors.Blue,
            trackColor = AdColors.Surface2,
        )
    }
}

/** Single-select chips that wrap onto as many lines as needed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChipRow(options: List<T>, selected: T?, onSelect: (T) -> Unit, modifier: Modifier = Modifier, label: (T) -> String = { it.toString() }) {
    // FlowRow: every option stays visible (wraps to the next line) - nothing is hidden off-screen.
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { opt ->
            FilterChip(
                selected = opt == selected,
                onClick = { onSelect(opt) },
                label = { Text(label(opt)) },
                // A check mark as well as the fill, so selection never depends on colour alone.
                leadingIcon = if (opt == selected) ({ Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }) else null,
                colors = selectedChipColors(),
                modifier = Modifier.testTag("chip_${label(opt)}"),
            )
        }
    }
}

/** Minimal bar chart for trends. [bars] = label to value; values below zero are drawn as zero. */
@Composable
fun BarChart(bars: List<Pair<String, Float>>, modifier: Modifier = Modifier, barColor: Color = AdColors.Blue, description: String = "Chart") {
    val max = (bars.maxOfOrNull { it.second } ?: 0f).coerceAtLeast(0.0001f)
    Column(modifier.fillMaxWidth().semantics { contentDescription = description + ": " + bars.joinToString { "${it.first} ${it.second}" } }) {
        Canvas(Modifier.fillMaxWidth().height(120.dp)) {
            if (bars.isEmpty()) return@Canvas
            val slot = size.width / bars.size
            val barWidth = slot * 0.6f
            bars.forEachIndexed { i, (_, v) ->
                val h = (v.coerceAtLeast(0f) / max) * size.height
                drawRoundRect(
                    color = if (v > 0f) barColor else AdColors.Surface2,
                    topLeft = Offset(i * slot + (slot - barWidth) / 2f, size.height - h.coerceAtLeast(4f)),
                    size = Size(barWidth, h.coerceAtLeast(4f)),
                    cornerRadius = CornerRadius(6f, 6f),
                )
            }
        }
        Row(Modifier.fillMaxWidth()) {
            bars.forEach { (label, _) ->
                Text(label, style = MaterialTheme.typography.labelSmall, color = AdColors.TextDim, textAlign = TextAlign.Center, maxLines = 1, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** Full-screen centered loading / message placeholder. */
@Composable
fun CenterMessage(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, color = AdColors.TextDim, textAlign = TextAlign.Center, modifier = Modifier.padding(32.dp))
    }
}

/**
 * Dialogs and popup menus live in their own window, so the "test tags as resource ids" switch set on
 * the activity root does not reach them. Apply this to the root of anything shown in a separate window.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
fun Modifier.tagsAsIds(): Modifier = this.semantics { testTagsAsResourceId = true }