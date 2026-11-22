package com.adone.app.feature.cleaner.ui

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.LabeledProgress
import com.adone.app.core.ui.ProgressRings
import com.adone.app.core.ui.RingArc
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.ShimmerBlock
import com.adone.app.core.ui.animatedInt
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.enterStagger
import com.adone.app.core.ui.tagsAsIds
import com.adone.app.core.util.Dates
import com.adone.app.feature.cleaner.data.CleanerRepository
import com.adone.app.feature.cleaner.data.StorageOverview
import com.adone.app.feature.cleaner.domain.ByteSizes
import com.adone.app.feature.cleaner.domain.DuplicateRules
import com.adone.app.feature.cleaner.domain.FileKind
import com.adone.app.feature.cleaner.domain.ScanResult

/** Colours of the file kinds: all taken from the current theme, and every use is labelled in text as well. */
internal fun kindColor(kind: FileKind): Color = when (kind) {
    FileKind.IMAGES -> AdColors.Blue
    FileKind.VIDEO -> AdColors.BlueSoft
    FileKind.AUDIO -> AdColors.Good
    FileKind.DOCUMENTS -> AdColors.Warn
    FileKind.ARCHIVES -> AdColors.BlueDim
    FileKind.APKS -> AdColors.Bad
    FileKind.OTHER -> AdColors.TextDim
}

/** Opens the first settings page of [intents] that exists on this phone. */
internal fun Context.launchFirst(intents: List<Intent>, onFail: () -> Unit) {
    for (intent in intents) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (e: Exception) {
            // Not available on this device (or not allowed): try the next, more general page.
        }
    }
    onFail()
}

@Composable
fun CleanerScreen(onBack: () -> Unit) {
    val vm = adViewModel { CleanerViewModel(CleanerRepository(it)) }
    val snackbar = remember { SnackbarHostState() }
    val busy by vm.busy.collectState()

    val notice = vm.notice
    LaunchedEffect(notice) {
        if (notice != null) {
            snackbar.showSnackbar(notice)
            vm.noticeShown()
        }
    }

    // "All files access" and "Usage access" are switched in system settings, so re-check on every return.
    LifecycleResumeEffect(Unit) {
        vm.refresh()
        onPauseOrDispose { }
    }

    val page = vm.page
    BackHandler(enabled = page != CleanerPage.HOME || busy?.kind == BusyKind.DELETE) { vm.back() }

    val title = when (page) {
        CleanerPage.HOME -> "Storage Cleaner"
        CleanerPage.ANALYSER -> "Storage analyser"
        CleanerPage.DUPLICATES -> "Duplicates"
        CleanerPage.LARGE -> "Large and old files"
        CleanerPage.JUNK -> "Junk"
        CleanerPage.APPS -> "Apps"
        CleanerPage.REVIEW -> "Review before deleting"
        CleanerPage.RESULT -> "Result"
    }
    ScreenScaffold(title = title, onBack = { if (!vm.back()) onBack() }, snackbar = snackbar) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (page) {
                CleanerPage.HOME -> HomePage(vm, busy)
                CleanerPage.ANALYSER -> AnalyserPage(vm)
                CleanerPage.DUPLICATES -> DuplicatesPage(vm, busy)
                CleanerPage.LARGE -> LargePage(vm)
                CleanerPage.JUNK -> JunkPage(vm)
                CleanerPage.APPS -> AppsPage(vm)
                CleanerPage.REVIEW -> ReviewPage(vm)
                CleanerPage.RESULT -> ResultPage(vm)
            }
        }
    }

    // A delete cannot be left half-watched: it holds the screen until it reports, with a way to stop it.
    busy?.takeIf { it.kind == BusyKind.DELETE }?.let { b ->
        AlertDialog(
            onDismissRequest = {},
            modifier = Modifier.tagsAsIds(),
            containerColor = AdColors.Surface2,
            title = { Text(b.title) },
            text = {
                Column {
                    LinearProgressIndicator(
                        progress = { if (b.total > 0) (b.done.toFloat() / b.total).coerceIn(0f, 1f) else 0f },
                        modifier = Modifier.fillMaxWidth(), color = AdColors.Blue, trackColor = AdColors.Surface1,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(b.line, color = AdColors.TextDim)
                }
            },
            confirmButton = { TextButton(onClick = { vm.cancel() }, modifier = Modifier.testTag("cleaner_cancel")) { Text("Stop") } },
        )
    }
}

// ───────────────────────── Home ─────────────────────────

@Composable
private fun HomePage(vm: CleanerViewModel, busy: CleanerBusy?) {
    val context = LocalContext.current
    val scan = vm.scan
    val access = vm.hasAccess
    // Reading the version makes this page redraw when the tree was corrected after a delete.
    val version = vm.treeVersion

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "overview") { OverviewCard(vm.overview, Modifier.enterStagger(0)) }

        if (access == false) {
            item(key = "grant") {
                AdCard(Modifier.enterStagger(1)) {
                    Text("Allow access to your files", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "To measure folders and find duplicates, large files and junk, AD ONE has to read the shared storage of " +
                            "this phone (Download, Music, Movies and so on). Android calls this \"All files access\". " +
                            "Tap the button, switch it on for AD ONE, then come back. Files are only read on this phone; " +
                            "nothing is deleted until you have reviewed a list and confirmed it.",
                        style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = { context.launchFirst(vm.allFilesAccessIntents()) { vm.showNotice("Open Settings > Apps > Special app access > All files access and allow AD ONE.") } },
                        modifier = Modifier.testTag("cleaner_grant"),
                    ) { Text("Allow all files access") }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Without it you can still see the storage overview and clear AD ONE's own cache below.",
                        style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                    )
                }
            }
        }

        item(key = "scan") {
            AdCard(Modifier.enterStagger(2)) {
                if (busy != null && busy.kind == BusyKind.SCAN) {
                    Text(busy.title, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = AdColors.Blue, trackColor = AdColors.Surface2)
                    Spacer(Modifier.height(8.dp))
                    Text(busy.line, style = MaterialTheme.typography.bodyMedium)
                    Text(busy.detail, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { vm.cancel() }, modifier = Modifier.testTag("cleaner_cancel")) { Text("Cancel") }
                } else {
                    Text(if (scan == null) "Scan the storage" else "Last scan", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (scan == null) "Reads folder and file sizes only. Nothing is changed or deleted by a scan."
                        else "${scan.totalFiles} files in ${scan.totalFolders} folders · ${ByteSizes.format(scan.totalBytes)} · ${Dates.formatDateTime(scan.finishedAt)}",
                        style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { vm.startScan() }, enabled = access == true && busy == null, modifier = Modifier.testTag("cleaner_scan")) {
                        Text(if (scan == null) "Scan storage" else "Scan again")
                    }
                }
            }
        }

        if (scan != null) {
            item(key = "kinds") { KindsCard(scan, Modifier.enterStagger(3)) }
            item(key = "folders-$version") { TopFoldersCard(scan) }
        }

        item(key = "tools") { SectionHeader("Clean up") }
        item(key = "junk") {
            ToolCard(
                Icons.Filled.DeleteSweep, "Junk",
                if (scan == null) "Temporary files, logs, empty folders, old installers" else "${ByteSizes.count(scan.junk.size, "item")} found",
                scan?.let { ByteSizes.format(it.junkBytes) }, "cleaner_open_junk", scan != null, Modifier.enterStagger(4),
            ) { vm.open(CleanerPage.JUNK) }
        }
        item(key = "duplicates") {
            val groups = vm.duplicates
            ToolCard(
                Icons.Filled.ContentCopy, "Duplicates",
                when {
                    scan == null -> "Identical files stored more than once"
                    groups == null -> "Tap to compare file contents"
                    else -> "${ByteSizes.count(groups.size, "group")} of identical files"
                },
                groups?.let { ByteSizes.format(DuplicateRules.totalReclaimable(it)) }, "cleaner_open_duplicates", scan != null, Modifier.enterStagger(5),
            ) { vm.open(CleanerPage.DUPLICATES) }
        }
        item(key = "large") {
            val large = if (scan == null) emptyList() else vm.largeFiles()
            ToolCard(
                Icons.Filled.SdStorage, "Large and old files",
                if (scan == null) "Big files and forgotten downloads" else "${ByteSizes.count(large.size)} over ${vm.thresholdMb} MB · ${ByteSizes.count(scan.oldDownloads.size, "old download")}",
                if (scan == null) null else ByteSizes.format(large.sumOf { it.size }), "cleaner_open_large", scan != null, Modifier.enterStagger(6),
            ) { vm.open(CleanerPage.LARGE) }
        }
        item(key = "analyser") {
            ToolCard(
                Icons.Filled.FolderOpen, "Storage analyser", "Browse folders by size", null,
                "cleaner_open_analyser", scan != null, Modifier.enterStagger(7),
            ) { vm.open(CleanerPage.ANALYSER) }
        }
        item(key = "apps") {
            ToolCard(
                Icons.Filled.Apps, "Apps", "Installed apps by size, with a shortcut to clear each one's cache", null,
                "cleaner_open_apps", true, Modifier.enterStagger(8),
            ) { vm.open(CleanerPage.APPS) }
        }

        item(key = "own") {
            AdCard(Modifier.enterStagger(9)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("AD ONE's own cache", style = MaterialTheme.typography.titleMedium)
                        Text(
                            vm.ownCacheBytes?.let { "${ByteSizes.format(it)} of temporary files. Your records, files and backups are not touched." } ?: "Measuring…",
                            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    OutlinedButton(
                        onClick = { vm.clearOwnCache() },
                        enabled = busy == null && (vm.ownCacheBytes ?: 0L) > 0L,
                        modifier = Modifier.testTag("cleaner_clear_own_cache"),
                    ) { Text("Clear") }
                }
            }
        }

        item(key = "limits") {
            Text(
                "Other apps' caches and leftovers cannot be reached without root: Android keeps Android/data, Android/obb and every " +
                    "app's private storage closed to other apps. Use Apps above to open an app's own storage page and clear its cache there. " +
                    "Deleting here is permanent; there is no recycle bin.",
                style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun OverviewCard(overview: StorageOverview?, modifier: Modifier = Modifier) {
    if (overview == null) {
        ShimmerBlock(modifier, height = 152.dp)
        return
    }
    val percent by animatedInt((overview.usedFraction * 100f).toInt())
    val description = "Internal storage: ${ByteSizes.format(overview.usedBytes)} used of ${ByteSizes.format(overview.totalBytes)}, ${ByteSizes.format(overview.freeBytes)} free"
    AdCard(modifier) {
        Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = description }, verticalAlignment = Alignment.CenterVertically) {
            ProgressRings(
                listOf(RingArc(overview.usedFraction, if (overview.usedFraction >= 0.9f) AdColors.Warn else AdColors.Blue)),
                diameter = 120.dp, stroke = 12.dp,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("$percent%", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    Text("used", style = MaterialTheme.typography.labelSmall, color = AdColors.TextDim)
                }
            }
            Spacer(Modifier.width(20.dp))
            Column(Modifier.weight(1f)) {
                Text("Internal storage", style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
                Text("${ByteSizes.format(overview.freeBytes)} free", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text("${ByteSizes.format(overview.usedBytes)} used of ${ByteSizes.format(overview.totalBytes)}", style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim)
                if (overview.ownBytes != null) {
                    Spacer(Modifier.height(6.dp))
                    Text("AD ONE and its data: ${ByteSizes.format(overview.ownBytes)}", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                }
            }
        }
    }
}

/** What the scanned files are, as one stacked bar plus a legend that repeats every figure in text. */
@Composable
private fun KindsCard(scan: ScanResult, modifier: Modifier = Modifier) {
    val parts = FileKind.entries.map { it to (scan.kinds[it] ?: 0L) }.filter { it.second > 0L }
    val total = parts.sumOf { it.second }.coerceAtLeast(1L)
    val colors = parts.map { kindColor(it.first) }
    val track = AdColors.Surface2
    AdCard(modifier) {
        Text("What takes the space", style = MaterialTheme.typography.titleMedium)
        Text("Files AD ONE can read: ${ByteSizes.format(scan.totalBytes)}", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        Spacer(Modifier.height(10.dp))
        Canvas(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape)) {
            drawRoundRect(track, cornerRadius = CornerRadius(size.height / 2f))
            var x = 0f
            parts.forEachIndexed { i, (_, bytes) ->
                val w = size.width * (bytes.toDouble() / total).toFloat()
                drawRect(colors[i], topLeft = Offset(x, 0f), size = Size(w, size.height))
                x += w
            }
        }
        Spacer(Modifier.height(10.dp))
        if (parts.isEmpty()) Text("No files were found.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        parts.sortedByDescending { it.second }.forEach { (kind, bytes) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(kindColor(kind)))
                Spacer(Modifier.width(10.dp))
                Text(kind.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text("${ByteSizes.format(bytes)} · ${(bytes * 100 / total)}%", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            }
        }
        val notes = buildList {
            if (scan.unreadableFolders > 0) add("${ByteSizes.count(scan.unreadableFolders, "folder")} could not be read")
            if (scan.skippedLinks > 0) add("${ByteSizes.count(scan.skippedLinks, "link")} skipped")
            if (scan.depthCapped > 0) add("${ByteSizes.count(scan.depthCapped, "very deep folder")} not opened")
        }
        if (notes.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(notes.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        }
    }
}

@Composable
private fun TopFoldersCard(scan: ScanResult) {
    val top = scan.tree.folders.sortedByDescending { it.size }.take(6)
    if (top.isEmpty()) return
    val whole = scan.tree.size.coerceAtLeast(1L)
    AdCard {
        Text("Largest folders", style = MaterialTheme.typography.titleMedium)
        top.forEach { f ->
            LabeledProgress(f.name, (f.size.toDouble() / whole).toFloat(), if (f.unreadable && f.size == 0L) "not readable" else ByteSizes.format(f.size))
        }
    }
}

@Composable
private fun ToolCard(
    icon: ImageVector, title: String, line: String, value: String?, tag: String, enabled: Boolean,
    modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    AdCard(modifier = modifier.testTag(tag).alpha(if (enabled) 1f else 0.55f), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = AdColors.Blue, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(line, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (value != null) {
                Spacer(Modifier.width(8.dp))
                Text(value, style = MaterialTheme.typography.titleSmall, color = AdColors.Blue, fontWeight = FontWeight.SemiBold)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = AdColors.TextDim)
        }
    }
}
