package com.adone.app.feature.cleaner.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.ShimmerBlock
import com.adone.app.core.ui.animatedFraction
import com.adone.app.core.ui.tagsAsIds
import com.adone.app.core.util.Dates
import com.adone.app.feature.cleaner.domain.ByteSizes
import com.adone.app.feature.cleaner.domain.DeleteIssue
import com.adone.app.feature.cleaner.domain.DuplicateGroup
import com.adone.app.feature.cleaner.domain.DuplicateRules
import com.adone.app.feature.cleaner.domain.FileEntry
import com.adone.app.feature.cleaner.domain.FileKind
import com.adone.app.feature.cleaner.domain.JunkItem
import com.adone.app.feature.cleaner.domain.JunkKind
import com.adone.app.feature.cleaner.domain.LargeOld
import com.adone.app.feature.cleaner.domain.PathLevel
import com.adone.app.feature.cleaner.domain.ProtectedPaths

// ───────────────────────── shared pieces ─────────────────────────

private const val ROOT_LABEL = "Internal storage"

/** "Download/trip/video.mp4" instead of the full device path. */
internal fun shortPath(root: String, path: String): String =
    ProtectedPaths.relative(root, path)?.ifEmpty { ROOT_LABEL } ?: path

/** The folder a file is in, relative to the storage root. */
internal fun folderOf(root: String, path: String): String {
    val rel = ProtectedPaths.relative(root, path) ?: return path
    val cut = rel.lastIndexOf('/')
    return if (cut <= 0) ROOT_LABEL else rel.substring(0, cut)
}

private fun dateOf(millis: Long): String = if (millis <= 0L) "date unknown" else Dates.formatDate(Dates.epochDayOf(millis))

/** Sticky bar under a selection list: what is ticked, and the only way forward is the review page. */
@Composable
private fun SelectionBar(count: Int, bytes: Long, noun: String, onClear: () -> Unit, onReview: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(AdColors.Surface1)) {
        HorizontalDivider(color = AdColors.Hairline)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (count == 0) "Nothing selected" else "${ByteSizes.count(count, noun)} selected", style = MaterialTheme.typography.titleSmall)
                Text(ByteSizes.format(bytes), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            }
            if (count > 0) TextButton(onClick = onClear, modifier = Modifier.testTag("cleaner_clear_selection")) { Text("Clear") }
            Spacer(Modifier.width(8.dp))
            Button(onClick = onReview, enabled = count > 0, modifier = Modifier.testTag("cleaner_review")) { Text("Review") }
        }
    }
}

@Composable
private fun CheckRow(index: Int, title: String, subtitle: String, trailing: String, checked: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() })
            .testTag("cleaner_row_$index")
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The row is the control (one large target); the box only shows the state.
        Checkbox(checked = checked, onCheckedChange = null)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Text(trailing, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
    }
}

@Composable
private fun GroupHeader(title: String, trailing: String) {
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 14.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = AdColors.BlueSoft, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Text(trailing, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
    }
}

@Composable
private fun Intro(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
}

/** Thin bar showing a share of the parent; the same figure is always written next to it. */
@Composable
private fun ShareBar(fraction: Float) {
    val share by animatedFraction(fraction)
    Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(AdColors.Surface2)) {
        Box(Modifier.fillMaxWidth(share.coerceIn(0f, 1f)).fillMaxHeight().background(AdColors.Blue))
    }
}

// ───────────────────────── Junk ─────────────────────────

private sealed interface JunkRow {
    class Header(val kind: JunkKind, val count: Int, val bytes: Long) : JunkRow
    class Item(val index: Int, val item: JunkItem) : JunkRow
}

@Composable
internal fun JunkPage(vm: CleanerViewModel) {
    val scan = vm.scan ?: return
    val root = scan.rootPath
    val rows = remember(scan.junk) {
        val out = ArrayList<JunkRow>()
        var index = 0
        scan.junk.groupBy { it.kind }.toSortedMap().forEach { (kind, items) ->
            out.add(JunkRow.Header(kind, items.size, items.sumOf { it.entry.size }))
            items.forEach { out.add(JunkRow.Item(index++, it)) }
        }
        out
    }
    val selected = vm.junkSelected
    val totals = remember(scan.junk, selected) {
        var count = 0
        var bytes = 0L
        for (j in scan.junk) if (j.entry.path in selected) { count++; bytes += j.entry.size }
        count to bytes
    }
    Column(Modifier.fillMaxSize()) {
        if (scan.junk.isEmpty()) {
            Box(Modifier.weight(1f)) { EmptyState(Icons.Filled.DeleteSweep, "No junk found", "Nothing clearly disposable was found in the folders AD ONE can read.") }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 16.dp)) {
                item(key = "intro") {
                    Intro(
                        "Only clearly disposable items are listed, each with its reason. Nothing in DCIM, Pictures, Documents or the Android folder is ever listed. " +
                            "Suggested items are ticked; untick anything you want to keep." +
                            if (scan.junkOverflow > 0) " ${scan.junkOverflow} more items were found but not listed; scan again after cleaning." else ""
                    )
                    TextButton(onClick = { vm.selectSuggestedJunk() }, modifier = Modifier.testTag("cleaner_select_suggested")) { Text("Tick suggested") }
                }
                items(
                    count = rows.size,
                    key = { i -> when (val r = rows[i]) { is JunkRow.Header -> "h:" + r.kind.name; is JunkRow.Item -> r.item.kind.name + ":" + r.item.entry.path } },
                    contentType = { i -> if (rows[i] is JunkRow.Header) 0 else 1 },
                ) { i ->
                    when (val r = rows[i]) {
                        is JunkRow.Header -> GroupHeader(r.kind.label, "${ByteSizes.count(r.count, "item")} · ${ByteSizes.format(r.bytes)}")
                        is JunkRow.Item -> {
                            val e = r.item.entry
                            CheckRow(
                                r.index, e.name.ifEmpty { shortPath(root, e.path) }, "${r.item.reason}\n${folderOf(root, e.path)}",
                                if (r.item.isDirectory) "folder" else ByteSizes.format(e.size), e.path in selected,
                            ) { vm.toggleJunk(e.path) }
                        }
                    }
                }
            }
        }
        SelectionBar(totals.first, totals.second, "item", vm::clearJunkSelection, vm::reviewJunk)
    }
}

// ───────────────────────── Duplicates ─────────────────────────

private sealed interface DupRow {
    class Header(val group: DuplicateGroup) : DupRow
    class Item(val index: Int, val group: DuplicateGroup, val file: FileEntry) : DupRow
}

@Composable
internal fun DuplicatesPage(vm: CleanerViewModel, busy: CleanerBusy?) {
    val scan = vm.scan ?: return
    val root = scan.rootPath
    val groups = vm.duplicates

    if (busy != null && busy.kind == BusyKind.DUPLICATES) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            AdCard {
                Text(busy.title, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                if (busy.total > 0) {
                    LinearProgressIndicator(
                        progress = { (busy.done.toFloat() / busy.total).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(), color = AdColors.Blue, trackColor = AdColors.Surface2,
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = AdColors.Blue, trackColor = AdColors.Surface2)
                }
                Spacer(Modifier.height(8.dp))
                Text(busy.line, style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { vm.cancel() }, modifier = Modifier.testTag("cleaner_cancel")) { Text("Cancel") }
            }
        }
        return
    }

    if (groups == null) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            AdCard {
                Text("Find identical files", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Files of the same size are compared by content (first a quick check of both ends, then the whole file), so only " +
                        "true copies are grouped. With many large videos this can take a few minutes; you can cancel at any time. " +
                        "Files smaller than 1 KB and everything in the Android folder are left out." +
                        if (scan.duplicateOverflow > 0) " Only the ${scan.duplicateCandidates.size} largest files are compared." else "",
                    style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim,
                )
                Spacer(Modifier.height(12.dp))
                Button(onClick = { vm.findDuplicates() }, enabled = busy == null, modifier = Modifier.testTag("cleaner_find_duplicates")) { Text("Find duplicates") }
            }
        }
        return
    }

    val rows = remember(groups) {
        val out = ArrayList<DupRow>()
        var index = 0
        for (g in groups) {
            out.add(DupRow.Header(g))
            for (f in g.files) out.add(DupRow.Item(index++, g, f))
        }
        out
    }
    val selected = vm.duplicateSelected
    val totals = remember(groups, selected) { groups.sumOf { g -> g.files.count { it.path in selected } } to DuplicateRules.reclaimable(groups, selected) }
    Column(Modifier.fillMaxSize()) {
        if (groups.isEmpty()) {
            Box(Modifier.weight(1f)) { EmptyState(Icons.Filled.ContentCopy, "No duplicates", "No two files with identical content were found.") }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 16.dp)) {
                item(key = "intro") {
                    Intro(
                        "${ByteSizes.count(groups.size, "group")} of identical files; up to ${ByteSizes.format(DuplicateRules.totalReclaimable(groups))} can be freed. " +
                            "By default the oldest copy outside Download and Sent folders is kept. Copies in DCIM, Pictures and Documents are never ticked for you. " +
                            "One copy of every file always stays."
                    )
                    TextButton(onClick = { vm.selectSuggestedDuplicates() }, modifier = Modifier.testTag("cleaner_select_suggested")) { Text("Tick suggested") }
                }
                items(
                    count = rows.size,
                    key = { i -> when (val r = rows[i]) { is DupRow.Header -> "g:" + r.group.id; is DupRow.Item -> r.group.id + ":" + r.file.path } },
                    contentType = { i -> if (rows[i] is DupRow.Header) 0 else 1 },
                ) { i ->
                    when (val r = rows[i]) {
                        is DupRow.Header -> GroupHeader(
                            "${r.group.files.size} copies · ${ByteSizes.format(r.group.size)} each",
                            "frees up to ${ByteSizes.format(r.group.reclaimable)}",
                        )
                        is DupRow.Item -> CheckRow(
                            r.index, r.file.name, "${folderOf(root, r.file.path)}\n${dateOf(r.file.modified)}",
                            ByteSizes.format(r.file.size), r.file.path in selected,
                        ) { vm.toggleDuplicate(r.group, r.file.path) }
                    }
                }
            }
        }
        SelectionBar(totals.first, totals.second, "file", vm::clearDuplicateSelection, vm::reviewDuplicates)
    }
}

// ───────────────────────── Large and old ─────────────────────────

@Composable
internal fun LargePage(vm: CleanerViewModel) {
    val scan = vm.scan ?: return
    val root = scan.rootPath
    val threshold = vm.thresholdMb
    val large = remember(scan, threshold) { vm.largeFiles() }
    val old = remember(scan, threshold) { vm.oldDownloads() }
    val selected = vm.largeSelected
    val totals = remember(large, old, selected) {
        var count = 0
        var bytes = 0L
        for (f in large) if (f.path in selected) { count++; bytes += f.size }
        for (f in old) if (f.path in selected) { count++; bytes += f.size }
        count to bytes
    }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 16.dp)) {
            item(key = "intro") {
                Intro("Nothing here is ticked for you: a large file is not an unwanted file. Tick what you no longer need, then review.")
                Box(Modifier.padding(horizontal = 8.dp)) {
                    ChipRow(LargeOld.THRESHOLDS_MB, threshold, { vm.changeThreshold(it) }, label = { "$it MB" })
                }
            }
            item(key = "h-large") { GroupHeader("$threshold MB or larger", "${ByteSizes.count(large.size)} · ${ByteSizes.format(large.sumOf { it.size })}") }
            if (large.isEmpty()) item(key = "none-large") { Intro("No files of this size outside the protected folders.") }
            items(count = large.size, key = { "l:" + large[it].path }, contentType = { 1 }) { i ->
                val f = large[i]
                CheckRow(i, f.name, "${folderOf(root, f.path)}\n${dateOf(f.modified)}", ByteSizes.format(f.size), f.path in selected) { vm.toggleLarge(f.path) }
            }
            item(key = "h-old") { GroupHeader("In Download, unchanged for 6 months", "${ByteSizes.count(old.size)} · ${ByteSizes.format(old.sumOf { it.size })}") }
            if (old.isEmpty()) item(key = "none-old") { Intro("No other old downloads.") }
            items(count = old.size, key = { "o:" + old[it].path }, contentType = { 1 }) { i ->
                val f = old[i]
                CheckRow(large.size + i, f.name, "${folderOf(root, f.path)}\nlast changed ${dateOf(f.modified)}", ByteSizes.format(f.size), f.path in selected) { vm.toggleLarge(f.path) }
            }
        }
        SelectionBar(totals.first, totals.second, "file", vm::clearLargeSelection, vm::reviewLarge)
    }
}

// ───────────────────────── Analyser ─────────────────────────

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TreeRow(
    index: Int, icon: ImageVector, title: String, subtitle: String, trailing: String, fraction: Float,
    onClick: (() -> Unit)?, onLongClick: (() -> Unit)? = null,
) {
    val base = Modifier.fillMaxWidth().heightIn(min = 56.dp)
    val click = when {
        onClick != null && onLongClick != null -> base.combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = "Show details")
        onClick != null -> base.clickable(onClick = onClick)
        else -> base
    }
    Row(click.testTag("cleaner_row_$index").padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = if (onClick != null) AdColors.Blue else AdColors.TextDim, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Text(trailing, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            }
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            ShareBar(fraction)
        }
    }
}

@Composable
internal fun AnalyserPage(vm: CleanerViewModel) {
    val scan = vm.scan ?: return
    val root = scan.rootPath
    val version = vm.treeVersion
    val trail = vm.trail
    val node = trail.lastOrNull() ?: scan.tree
    // The tree is corrected in place after a delete; the version makes these lists refresh.
    val folders = remember(node, version) { node.folders.sortedByDescending { it.size } }
    val files = remember(node, version) { node.files.sortedByDescending { it.size } }
    val whole = node.size.coerceAtLeast(1L)
    var detailPath by rememberSaveable { mutableStateOf<String?>(null) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 32.dp)) {
        item(key = "where") {
            Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                Text(shortPath(root, node.path), style = MaterialTheme.typography.titleSmall, color = AdColors.BlueSoft, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("${ByteSizes.format(node.size)} · ${node.fileCount} files", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                if (trail.isNotEmpty()) {
                    TextButton(onClick = { vm.leaveToDepth(trail.size - 1) }, modifier = Modifier.testTag("cleaner_up")) { Text("Up one folder") }
                }
            }
        }
        if (node.unreadable) item(key = "unreadable") { Intro("Android does not let apps read this folder. Its real size is not included.") }
        if (node.truncated) item(key = "truncated") { Intro("This folder is nested too deeply and was not opened.") }

        items(count = folders.size, key = { "d:" + folders[it].path }, contentType = { 0 }) { i ->
            val f = folders[i]
            val closed = f.unreadable && f.folders.isEmpty() && f.files.isEmpty()
            TreeRow(
                i, Icons.Filled.Folder, f.name,
                if (closed) "Cannot be read by apps without root" else "${f.fileCount} files",
                if (closed) "?" else ByteSizes.format(f.size), (f.size.toDouble() / whole).toFloat(),
                onClick = if (closed) null else ({ vm.enterFolder(f) }),
            )
        }
        if (node.otherFolderCount > 0) {
            item(key = "more-folders") { Intro("${ByteSizes.count(node.otherFolderCount, "more folder")} · ${ByteSizes.format(node.otherFolderSize)} in total") }
        }
        items(count = files.size, key = { "f:" + files[it].path }, contentType = { 1 }) { i ->
            val f = files[i]
            val locked = ProtectedPaths.isProtected(ProtectedPaths.relative(root, f.path) ?: "")
            TreeRow(
                folders.size + i, if (locked) Icons.Filled.Lock else Icons.AutoMirrored.Filled.InsertDriveFile, f.name,
                (if (locked) "Protected · " else "") + dateOf(f.modified), ByteSizes.format(f.size), (f.size.toDouble() / whole).toFloat(),
                onClick = { detailPath = f.path }, onLongClick = { detailPath = f.path },
            )
        }
        if (node.otherFileCount > 0) {
            item(key = "more-files") { Intro("${node.otherFileCount} smaller files · ${ByteSizes.format(node.otherFileSize)} in total") }
        }
        if (folders.isEmpty() && files.isEmpty() && !node.unreadable && !node.truncated) {
            item(key = "empty") { Intro("This folder is empty.") }
        }
    }

    files.firstOrNull { it.path == detailPath }?.let { f ->
        val rule = ProtectedPaths.check(ProtectedPaths.relative(root, f.path) ?: "")
        val locked = rule.level == PathLevel.PROTECTED
        AlertDialog(
            onDismissRequest = { detailPath = null },
            modifier = Modifier.tagsAsIds(),
            containerColor = AdColors.Surface2,
            title = { Text(f.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Detail("Location", shortPath(root, f.path))
                    Detail("Size", "${ByteSizes.format(f.size)} (${f.size} bytes)")
                    Detail("Last changed", if (f.modified <= 0L) "unknown" else Dates.formatDateTime(f.modified))
                    Detail("Kind", FileKind.of(f.name).label)
                    if (locked) Detail("Protected", rule.reason + ". AD ONE will not delete it.")
                    else if (rule.level == PathLevel.CAUTION) Detail("Note", "${rule.reason}: one of your own photos or documents.")
                }
            },
            confirmButton = {
                if (locked) {
                    TextButton(onClick = { detailPath = null }, modifier = Modifier.testTag("dialog_cancel")) { Text("Close") }
                } else {
                    TextButton(onClick = { detailPath = null; vm.reviewFile(f) }, modifier = Modifier.testTag("cleaner_file_delete")) { Text("Delete…", color = AdColors.Bad) }
                }
            },
            dismissButton = if (locked) null else ({ TextButton(onClick = { detailPath = null }, modifier = Modifier.testTag("dialog_cancel")) { Text("Close") } }),
        )
    }
}

@Composable
private fun Detail(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

// ───────────────────────── Apps ─────────────────────────

@Composable
internal fun AppsPage(vm: CleanerViewModel) {
    val context = LocalContext.current
    val apps = vm.apps
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "intro") {
            Text(
                "AD ONE cannot clear another app's cache: Android only lets each app, or you in Settings, do that. " +
                    "Tap an app to open its system page, then Storage > Clear cache.",
                style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(vertical = 6.dp),
            )
        }
        when {
            !vm.usageAccess -> item(key = "access") {
                AdCard {
                    Text(
                        "To list apps by size, AD ONE needs Android's \"Usage access\" permission. This part is optional; the rest of the cleaner works without it.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Tap the button, choose AD ONE in the list and allow it, then come back. If Android says \"Restricted setting\", open AD ONE's " +
                            "App info, tap the menu at the top right and choose \"Allow restricted settings\" first.",
                        style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = { context.launchFirst(vm.usageAccessIntents()) { vm.showNotice("Open Settings > Apps > Special app access > Usage access.") } },
                        modifier = Modifier.testTag("cleaner_usage_access"),
                    ) { Text("Open usage access settings") }
                }
            }
            apps == null -> {
                item(key = "loading-1") { ShimmerBlock() }
                item(key = "loading-2") { ShimmerBlock() }
            }
            apps.isEmpty() -> item(key = "none") { EmptyState(Icons.Filled.Apps, "No app sizes", "Android did not report the size of any app.") }
            else -> items(count = apps.size, key = { apps[it].packageName }) { i ->
                val app = apps[i]
                AdCard(
                    modifier = Modifier.testTag("cleaner_row_$i"),
                    onClick = { context.launchFirst(vm.appStorageIntents(app.packageName)) { vm.showNotice("The settings page of ${app.label} could not be opened.") } },
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(app.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "App ${ByteSizes.format(app.appBytes)} · data ${ByteSizes.format(app.dataBytes)} · of which cache ${ByteSizes.format(app.cacheBytes)}",
                                style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(ByteSizes.format(app.total), style = MaterialTheme.typography.titleSmall, color = AdColors.Blue, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

// ───────────────────────── Review and result ─────────────────────────

@Composable
internal fun ReviewPage(vm: CleanerViewModel) {
    val plan = vm.plan ?: return
    val root = vm.scan?.rootPath ?: ""
    var confirm by rememberSaveable { mutableStateOf(false) }
    val headline = "${ByteSizes.count(plan.count, plan.noun)} · ${ByteSizes.format(plan.bytes)}"

    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 16.dp)) {
            item(key = "summary") {
                AdCard(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                    Text(plan.title, style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
                    Text(headline, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Deleting is permanent. There is no recycle bin here: once deleted, these cannot be brought back.",
                        style = MaterialTheme.typography.bodyMedium, color = AdColors.Bad,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "This is the complete list. Each item is checked again just before it is deleted; anything that changed since the scan, or is protected, is skipped and reported.",
                        style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                    )
                }
            }
            items(count = plan.requests.size, key = { plan.requests[it].path }) { i ->
                val r = plan.requests[i]
                Row(
                    Modifier.fillMaxWidth().testTag("cleaner_review_row_$i").padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(shortPath(root, r.path).substringAfterLast('/'), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(folderOf(root, r.path), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(if (r.isDirectory) "empty folder" else ByteSizes.format(r.size), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                }
            }
        }
        Column(Modifier.fillMaxWidth().background(AdColors.Surface1)) {
            HorizontalDivider(color = AdColors.Hairline)
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(headline, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = { vm.back() }, modifier = Modifier.testTag("cleaner_review_back")) { Text("Back") }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = { confirm = true },
                    colors = ButtonDefaults.buttonColors(containerColor = AdColors.Bad, contentColor = AdColors.Black),
                    modifier = Modifier.testTag("cleaner_delete"),
                ) { Text("Delete…") }
            }
        }
    }

    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            modifier = Modifier.tagsAsIds(),
            containerColor = AdColors.Surface2,
            title = { Text("Delete permanently?") },
            text = { Text("$headline will be deleted from this phone for good. This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = { confirm = false; vm.confirmDelete() }, modifier = Modifier.testTag("cleaner_confirm_delete")) {
                    Text(ByteSizes.deleteLabel(plan.count, plan.bytes, plan.noun), color = AdColors.Bad)
                }
            },
            dismissButton = { TextButton(onClick = { confirm = false }, modifier = Modifier.testTag("dialog_cancel")) { Text("Cancel") } },
        )
    }
}

@Composable
internal fun ResultPage(vm: CleanerViewModel) {
    val report = vm.report ?: return
    val root = vm.scan?.rootPath ?: ""
    val noun = if ((report.deleted + report.skipped.map { it.request } + report.failed.map { it.request }).any { it.isDirectory }) "item" else "file"
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 32.dp)) {
        item(key = "summary") {
            AdCard(Modifier.padding(horizontal = 8.dp, vertical = 6.dp).testTag("cleaner_result")) {
                if (report.deleted.isEmpty()) {
                    Text("Nothing was deleted", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                } else {
                    Text("Deleted ${ByteSizes.count(report.deleted.size, noun)}", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    Text("${ByteSizes.format(report.deletedBytes)} removed", style = MaterialTheme.typography.bodyMedium, color = AdColors.Good)
                }
                if (report.skipped.isNotEmpty()) Text("${ByteSizes.count(report.skipped.size, noun)} skipped and left untouched", style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim)
                if (report.failed.isNotEmpty()) Text("${ByteSizes.count(report.failed.size, noun)} could not be deleted", style = MaterialTheme.typography.bodyMedium, color = AdColors.Bad)
                if (report.cancelled) Text("Stopped before the end: ${ByteSizes.count(report.notAttempted, noun)} not attempted.", style = MaterialTheme.typography.bodyMedium, color = AdColors.Warn)
                vm.overview?.let { Text("Free space now: ${ByteSizes.format(it.freeBytes)}", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim) }
                if (report.skipped.isNotEmpty() || report.failed.isNotEmpty()) {
                    Text("Scan again to bring the lists up to date.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                }
                Spacer(Modifier.height(12.dp))
                Button(onClick = { vm.closeResult() }, modifier = Modifier.testTag("cleaner_done")) { Text("Done") }
            }
        }
        issues("failed", "Could not be deleted", report.failed, root)
        issues("skipped", "Skipped", report.skipped, root)
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.issues(tag: String, title: String, list: List<DeleteIssue>, root: String) {
    if (list.isEmpty()) return
    item(key = "h-$tag") { Box(Modifier.padding(horizontal = 8.dp)) { SectionHeader("$title (${list.size})") } }
    items(count = list.size, key = { tag + ":" + list[it].request.path }) { i ->
        val issue = list[i]
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
            Text(shortPath(root, issue.request.path), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(issue.reason, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        }
    }
}
