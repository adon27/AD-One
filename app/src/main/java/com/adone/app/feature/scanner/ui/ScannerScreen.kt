package com.adone.app.feature.scanner.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.adone.app.core.database.entity.DocumentFile
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.tagsAsIds
import com.adone.app.core.util.Dates
import com.adone.app.feature.scanner.data.ScannerRepository
import com.adone.app.feature.scanner.domain.ScanDocs
import kotlinx.coroutines.launch

@Composable
fun ScannerScreen(onBack: () -> Unit) {
    val vm = adViewModel { ScannerViewModel(ScannerRepository(it)) }
    val snackbar = remember { SnackbarHostState() }

    val notice = vm.notice
    LaunchedEffect(notice) {
        if (notice != null) {
            snackbar.showSnackbar(notice)
            vm.noticeShown()
        }
    }

    when (val screen = vm.screen) {
        ScanScreen.Library -> LibraryScreen(vm, snackbar, onBack)
        ScanScreen.Session -> SessionScreen(vm, snackbar)
        is ScanScreen.Camera -> CameraScreen(vm, screen.retakeId, snackbar)
        ScanScreen.Edit -> EditScreen(vm, snackbar)
        ScanScreen.Viewer -> ViewerScreen(vm, snackbar)
    }

    vm.busy?.let { BusyDialog(it, onCancel = vm::cancelSave) }
}

@Composable
internal fun BusyDialog(busy: Busy, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        modifier = Modifier.tagsAsIds(),
        containerColor = AdColors.Surface2,
        title = { Text(busy.text) },
        text = {
            Column {
                if (busy.total > 0) {
                    LinearProgressIndicator(
                        progress = { (busy.done.toFloat() / busy.total).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(), color = AdColors.Blue, trackColor = AdColors.Surface1,
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = AdColors.Blue, trackColor = AdColors.Surface1)
                }
                Spacer(Modifier.height(8.dp))
                Text("Everything is processed on this phone.", color = AdColors.TextDim)
            }
        },
        confirmButton = {
            if (busy.cancellable) TextButton(onClick = onCancel, modifier = Modifier.testTag("busy_cancel")) { Text("Cancel") }
        },
    )
}

internal fun Context.launchSafely(intent: Intent?, onFail: (String) -> Unit) {
    if (intent == null) {
        onFail("The file could not be prepared")
        return
    }
    try {
        startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        onFail("No app on this phone can open this file")
    } catch (e: SecurityException) {
        onFail("The other app refused the file")
    }
}

internal fun Context.copyPlainText(label: String, text: String): Boolean = try {
    getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, text)) != null
} catch (e: RuntimeException) {
    false
}

internal fun docSubtitle(doc: DocumentFile): String = buildString {
    append(if (doc.mime == "application/pdf") ScanDocs.pagesLabel(doc.pageCount) else "Image")
    append(" · ").append(ScanDocs.formatSize(doc.sizeBytes))
    append(" · ").append(Dates.formatDate(Dates.epochDayOf(doc.createdAt)))
    if (doc.textContent.isNotBlank()) append(" · searchable")
}

@Composable
private fun LibraryScreen(vm: ScannerViewModel, snackbar: SnackbarHostState, onBack: () -> Unit) {
    val docs by vm.docs.collectState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var query by rememberSaveable { mutableStateOf("") }
    var renamingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    var exportingId by rememberSaveable { mutableStateOf<String?>(null) }

    fun finishExport(uri: android.net.Uri?) {
        val doc = docs?.firstOrNull { it.id == exportingId }
        exportingId = null
        if (uri != null && doc != null) vm.export(doc, uri)
    }
    val exportPdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { finishExport(it) }
    val exportJpeg = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg")) { finishExport(it) }

    ScreenScaffold(
        title = "Document Scanner",
        onBack = onBack,
        snackbar = snackbar,
        fab = { AddFab("New scan") { vm.startSession() } },
    ) { padding ->
        val all = docs
        when {
            all == null -> CenterMessage("Loading…")
            all.isEmpty() -> Column(Modifier.fillMaxSize().padding(padding)) {
                EmptyState(
                    Icons.Filled.DocumentScanner, "No scans yet",
                    "Photograph a page and AD ONE straightens it, removes shadows and saves it as a clean PDF. Nothing leaves this phone.",
                )
            }
            else -> {
                val visible = remember(all, query) { ScanDocs.search(all, query, { it.title }, { it.textContent }) }
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 96.dp),
                ) {
                    item(key = "search") {
                        TextInput(query, { query = it }, "Search title or text", maxLength = 80)
                        Spacer(Modifier.height(8.dp))
                    }
                    if (visible.isEmpty()) {
                        item(key = "nomatch") {
                            Text("No scans match.", color = AdColors.TextDim, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp))
                        }
                    }
                    items(visible, key = { it.id }) { doc ->
                        val isPdf = doc.mime == "application/pdf"
                        ListRow(
                            title = doc.title,
                            subtitle = docSubtitle(doc),
                            leading = { Icon(if (isPdf) Icons.Filled.PictureAsPdf else Icons.Filled.Image, contentDescription = null, tint = AdColors.Blue) },
                            onClick = { vm.openViewer(doc) },
                            onEdit = { renamingId = doc.id },
                            onDelete = { deletingId = doc.id },
                            extraMenu = buildList<Pair<String, () -> Unit>> {
                                add("Share" to { scope.launch { context.launchSafely(vm.shareIntent(doc), vm::showNotice) }; Unit })
                                add("Open with another app" to { scope.launch { context.launchSafely(vm.viewIntent(doc), vm::showNotice) }; Unit })
                                add("Export a copy" to {
                                    exportingId = doc.id
                                    try {
                                        (if (isPdf) exportPdf else exportJpeg).launch(vm.exportName(doc))
                                    } catch (e: ActivityNotFoundException) {
                                        exportingId = null
                                        vm.showNotice("No file picker is available on this phone")
                                    }
                                })
                                if (doc.textContent.isNotBlank()) add("Copy text" to {
                                    vm.showNotice(if (context.copyPlainText("Scanned text", doc.textContent)) "Text copied" else "Could not copy")
                                })
                            },
                        )
                    }
                }
            }
        }
    }

    docs?.firstOrNull { it.id == renamingId }?.let { doc ->
        RenameDialog(doc.title, validate = vm::renameError, onRename = { vm.rename(doc, it); renamingId = null }, onDismiss = { renamingId = null })
    }
    docs?.firstOrNull { it.id == deletingId }?.let { doc ->
        ConfirmDialog(
            title = "Delete scan?",
            text = "\"${doc.title}\" and its file will be deleted from this phone. Copies you exported or shared are not affected.",
            onConfirm = { vm.delete(doc); deletingId = null },
            onDismiss = { deletingId = null },
        )
    }
}

@Composable
internal fun RenameDialog(current: String, validate: (String) -> String?, onRename: (String) -> Unit, onDismiss: () -> Unit) {
    var title by rememberSaveable { mutableStateOf(current) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    FormDialog(
        title = "Rename",
        onDismiss = onDismiss,
        onSave = {
            error = validate(title)
            if (error == null) onRename(title)
        },
    ) {
        TextInput(title, { title = it; error = null }, "Title", error = error, maxLength = ScanDocs.MAX_TITLE)
    }
}
