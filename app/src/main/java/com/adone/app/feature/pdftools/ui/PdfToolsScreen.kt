package com.adone.app.feature.pdftools.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.automirrored.filled.MergeType
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.adone.app.core.database.entity.DocumentFile
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.tagsAsIds
import com.adone.app.core.util.Dates
import com.adone.app.feature.pdftools.data.PdfToolsRepository
import com.adone.app.feature.pdftools.domain.PdfNaming
import com.adone.app.feature.pdftools.domain.PdfTool
import com.adone.app.feature.pdftools.domain.Sizes
import kotlinx.coroutines.launch

internal fun toolIcon(tool: PdfTool): ImageVector = when (tool) {
    PdfTool.MERGE -> Icons.AutoMirrored.Filled.MergeType
    PdfTool.SPLIT -> Icons.AutoMirrored.Filled.CallSplit
    PdfTool.ROTATE -> Icons.Filled.RotateRight
    PdfTool.DELETE -> Icons.Filled.Delete
    PdfTool.REORDER -> Icons.Filled.SwapVert
    PdfTool.COMPRESS -> Icons.Filled.Compress
    PdfTool.IMAGES_TO_PDF -> Icons.Filled.PhotoLibrary
    PdfTool.PDF_TO_IMAGES -> Icons.Filled.Image
    PdfTool.PROTECT -> Icons.Filled.Lock
    PdfTool.UNLOCK -> Icons.Filled.LockOpen
    PdfTool.PAGE_NUMBERS -> Icons.Filled.FormatListNumbered
    PdfTool.WATERMARK -> Icons.Filled.WaterDrop
    PdfTool.EXTRACT_TEXT -> Icons.Filled.TextFields
}

/** Share / open / export for a saved output; shared by the Recent list and the result list of a tool. */
internal class DocActions(val share: (DocumentFile) -> Unit, val open: (DocumentFile) -> Unit, val export: (DocumentFile) -> Unit)

@Composable
internal fun rememberDocActions(vm: PdfToolsViewModel, find: (String) -> DocumentFile?): DocActions {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exportingId by rememberSaveable { mutableStateOf<String?>(null) }
    val finish: (android.net.Uri?) -> Unit = { uri ->
        val doc = exportingId?.let(find)
        exportingId = null
        if (uri != null && doc != null) vm.export(doc, uri)
    }
    val pdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf"), finish)
    val jpeg = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg"), finish)
    val png = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png"), finish)
    return DocActions(
        share = { doc -> scope.launch { context.launchSafely(vm.shareIntent(doc), vm::showNotice) } },
        open = { doc -> scope.launch { context.launchSafely(vm.viewIntent(doc), vm::showNotice) } },
        export = { doc ->
            exportingId = doc.id
            try {
                when (doc.mime) {
                    "application/pdf" -> pdf
                    "image/png" -> png
                    else -> jpeg
                }.launch(vm.exportName(doc))
            } catch (e: ActivityNotFoundException) {
                exportingId = null
                vm.showNotice("No file picker is available on this phone")
            }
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
    append(if (doc.mime == "application/pdf") Sizes.pages(doc.pageCount) else "Image")
    append(" · ").append(Sizes.format(doc.sizeBytes))
    append(" · ").append(Dates.formatDate(Dates.epochDayOf(doc.createdAt)))
}

@Composable
fun PdfToolsScreen(onBack: () -> Unit) {
    val vm = adViewModel { PdfToolsViewModel(PdfToolsRepository(it)) }
    val snackbar = remember { SnackbarHostState() }

    val notice = vm.notice
    LaunchedEffect(notice) {
        if (notice != null) {
            snackbar.showSnackbar(notice)
            vm.noticeShown()
        }
    }

    val session = vm.session
    if (session == null) {
        HomeScreen(vm, snackbar, onBack)
    } else {
        BackHandler { vm.closeTool() }
        ToolScreen(vm, session, snackbar)
    }

    vm.busy?.let { busy ->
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
                        Spacer(Modifier.height(8.dp))
                        Text("${busy.done} of ${busy.total}", color = AdColors.TextDim)
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = AdColors.Blue, trackColor = AdColors.Surface1)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { vm.cancel() }, modifier = Modifier.testTag("busy_cancel")) { Text("Cancel") } },
        )
    }
}

@Composable
private fun HomeScreen(vm: PdfToolsViewModel, snackbar: SnackbarHostState, onBack: () -> Unit) {
    val recent by vm.recent.collectState()
    var renamingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    val actions = rememberDocActions(vm) { id -> recent?.firstOrNull { it.id == id } }

    ScreenScaffold(title = "PDF Tools", onBack = onBack, snackbar = snackbar) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 32.dp),
        ) {
            item(key = "intro") {
                Text(
                    "Everything happens on this phone. Your files are copied in, never changed, and results are saved here under Recent.",
                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            items(PdfTool.entries.chunked(2), key = { it.first().name }) { pair ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { tool ->
                        AdCard(Modifier.weight(1f).testTag("pdf_tool_${tool.name}"), onClick = { vm.open(tool) }) {
                            Icon(toolIcon(tool), contentDescription = null, tint = AdColors.Blue)
                            Spacer(Modifier.height(6.dp))
                            Text(tool.label, style = MaterialTheme.typography.titleSmall)
                            Text(tool.hint, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            item(key = "recent_header") { SectionHeader("Recent") }
            val list = recent
            when {
                list == null -> item(key = "loading") { Text("Loading…", color = AdColors.TextDim) }
                list.isEmpty() -> item(key = "none") {
                    Text("Nothing yet. PDFs you create with these tools appear here.", color = AdColors.TextDim, modifier = Modifier.padding(vertical = 12.dp))
                }
                else -> items(list, key = { it.id }) { doc ->
                    ListRow(
                        title = doc.title,
                        subtitle = docSubtitle(doc),
                        leading = { Icon(Icons.Filled.PictureAsPdf, contentDescription = null, tint = AdColors.Blue) },
                        onClick = { actions.open(doc) },
                        onEdit = { renamingId = doc.id },
                        onDelete = { deletingId = doc.id },
                        extraMenu = listOf("Share" to { actions.share(doc) }, "Export a copy" to { actions.export(doc) }),
                    )
                }
            }
        }
    }

    recent?.firstOrNull { it.id == renamingId }?.let { doc ->
        var title by rememberSaveable(doc.id) { mutableStateOf(doc.title) }
        var error by rememberSaveable(doc.id) { mutableStateOf<String?>(null) }
        FormDialog(
            title = "Rename",
            onDismiss = { renamingId = null },
            onSave = {
                error = vm.rename(doc, title)
                if (error == null) renamingId = null
            },
        ) {
            TextInput(title, { title = it; error = null }, "Name", error = error, maxLength = PdfNaming.MAX_TITLE)
        }
    }
    recent?.firstOrNull { it.id == deletingId }?.let { doc ->
        ConfirmDialog(
            title = "Delete file?",
            text = "\"${doc.title}\" will be deleted from this phone. Copies you exported or shared are not affected.",
            onConfirm = { vm.delete(doc); deletingId = null },
            onDismiss = { deletingId = null },
        )
    }
}
