package com.adone.app.feature.imagetools.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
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
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.BurstMode
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Tune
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
import com.adone.app.feature.imagetools.data.ImageToolsRepository
import com.adone.app.feature.imagetools.domain.ImageNaming
import com.adone.app.feature.imagetools.domain.ImageTool
import kotlinx.coroutines.launch

internal fun toolIcon(tool: ImageTool): ImageVector = when (tool) {
    ImageTool.RESIZE -> Icons.Filled.AspectRatio
    ImageTool.COMPRESS -> Icons.Filled.Compress
    ImageTool.CONVERT -> Icons.Filled.SwapHoriz
    ImageTool.CROP -> Icons.Filled.Crop
    ImageTool.ROTATE -> Icons.Filled.RotateRight
    ImageTool.METADATA -> Icons.Filled.LocationOff
    ImageTool.WATERMARK -> Icons.Filled.TextFields
    ImageTool.ADJUST -> Icons.Filled.Tune
    ImageTool.BATCH -> Icons.Filled.BurstMode
}

internal fun Context.launchSafely(intent: Intent?, onFail: (String) -> Unit) {
    if (intent == null) {
        onFail("The picture is not ready to hand over")
        return
    }
    try {
        startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        onFail("No app on this phone can open this picture")
    } catch (e: SecurityException) {
        onFail("The other app refused the picture")
    }
}

internal fun savedSubtitle(doc: DocumentFile): String =
    doc.mime.substringAfter('/').uppercase() + " · " + ImageNaming.formatSize(doc.sizeBytes) + " · " + Dates.formatDate(Dates.epochDayOf(doc.createdAt))

/** Share / open / export for saved pictures (the Saved images list and the batch results). */
internal class SavedActions(val share: (DocumentFile) -> Unit, val open: (DocumentFile) -> Unit, val export: (DocumentFile) -> Unit)

@Composable
internal fun rememberSavedActions(vm: ImageToolsViewModel, find: (String) -> DocumentFile?): SavedActions {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exportingId by rememberSaveable { mutableStateOf<String?>(null) }
    val finish: (android.net.Uri?) -> Unit = { uri ->
        val doc = exportingId?.let(find)
        exportingId = null
        if (uri != null && doc != null) vm.exportSaved(doc, uri)
    }
    val jpeg = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg"), finish)
    val png = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png"), finish)
    val webp = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/webp"), finish)
    return SavedActions(
        share = { doc -> scope.launch { context.launchSafely(vm.shareIntent(doc), vm::showNotice) } },
        open = { doc -> scope.launch { context.launchSafely(vm.viewIntent(doc), vm::showNotice) } },
        export = { doc ->
            exportingId = doc.id
            try {
                when (doc.mime) {
                    "image/png" -> png
                    "image/webp" -> webp
                    else -> jpeg
                }.launch(vm.exportName(doc))
            } catch (e: ActivityNotFoundException) {
                exportingId = null
                vm.showNotice("No file picker is available on this phone")
            }
        },
    )
}

@Composable
fun ImageToolsScreen(onBack: () -> Unit) {
    val vm = adViewModel { ImageToolsViewModel(ImageToolsRepository(it)) }
    val snackbar = remember { SnackbarHostState() }

    val notice = vm.notice
    LaunchedEffect(notice) {
        if (notice != null) {
            snackbar.showSnackbar(notice)
            vm.noticeShown()
        }
    }

    val edit = vm.edit
    val batch = vm.batch
    when {
        edit != null -> {
            BackHandler { vm.closeEdit() }
            ImageEditScreen(vm, edit, snackbar)
        }
        batch != null -> {
            BackHandler { vm.closeBatch() }
            BatchScreen(vm, batch, snackbar)
        }
        else -> HomeScreen(vm, snackbar, onBack)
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
            confirmButton = {
                if (busy.total > 0) TextButton(onClick = { vm.cancelBusy() }, modifier = Modifier.testTag("busy_cancel")) { Text("Stop") }
            },
        )
    }
}

@Composable
private fun HomeScreen(vm: ImageToolsViewModel, snackbar: SnackbarHostState, onBack: () -> Unit) {
    val saved by vm.saved.collectState()
    var pendingTool by rememberSaveable { mutableStateOf<String?>(null) }
    var renamingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    val actions = rememberSavedActions(vm) { id -> saved?.firstOrNull { it.id == id } }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val tool = ImageTool.entries.firstOrNull { it.name == pendingTool }
        pendingTool = null
        if (uri != null && tool != null) vm.openTool(tool, uri)
    }
    val start: (ImageTool) -> Unit = { tool ->
        if (tool == ImageTool.BATCH) {
            vm.openBatch()
        } else {
            pendingTool = tool.name
            try {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            } catch (e: ActivityNotFoundException) {
                pendingTool = null
                vm.showNotice("No photo picker is available on this phone")
            }
        }
    }

    ScreenScaffold(title = "Image Tools", onBack = onBack, snackbar = snackbar) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 32.dp),
        ) {
            item(key = "intro") {
                Text(
                    "Pick a tool, then a picture. Everything happens on this phone; your original is never changed, " +
                        "and results carry no hidden details such as location.",
                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            items(ImageTool.entries.chunked(2), key = { it.first().name }) { pair ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { tool ->
                        AdCard(Modifier.weight(1f).testTag("image_tool_${tool.name}"), onClick = { start(tool) }) {
                            Icon(toolIcon(tool), contentDescription = null, tint = AdColors.Blue)
                            Spacer(Modifier.height(6.dp))
                            Text(tool.label, style = MaterialTheme.typography.titleSmall)
                            Text(tool.hint, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            item(key = "saved_header") { SectionHeader("Saved images") }
            val list = saved
            when {
                list == null -> item(key = "loading") { Text("Loading…", color = AdColors.TextDim) }
                list.isEmpty() -> item(key = "none") {
                    Text("Nothing yet. Pictures you save from a tool appear here.", color = AdColors.TextDim, modifier = Modifier.padding(vertical = 12.dp))
                }
                else -> items(list, key = { it.id }) { doc ->
                    ListRow(
                        title = doc.title,
                        subtitle = savedSubtitle(doc),
                        leading = { Icon(Icons.Filled.Image, contentDescription = null, tint = AdColors.Blue) },
                        onClick = { actions.open(doc) },
                        onEdit = { renamingId = doc.id },
                        onDelete = { deletingId = doc.id },
                        extraMenu = listOf("Share" to { actions.share(doc) }, "Export a copy" to { actions.export(doc) }),
                    )
                }
            }
        }
    }

    saved?.firstOrNull { it.id == renamingId }?.let { doc ->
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
            TextInput(title, { title = it; error = null }, "Name", error = error, maxLength = ImageNaming.MAX_TITLE)
        }
    }
    saved?.firstOrNull { it.id == deletingId }?.let { doc ->
        ConfirmDialog(
            title = "Delete picture?",
            text = "\"${doc.title}\" will be deleted from this phone. Your original in the gallery and copies you exported are not affected.",
            onConfirm = { vm.delete(doc); deletingId = null },
            onDismiss = { deletingId = null },
        )
    }
}
