package com.adone.app.feature.scanner.ui

import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.adone.app.core.camera.CameraCaptureView
import com.adone.app.core.camera.CameraPermissionGate
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.tagsAsIds
import com.adone.app.feature.scanner.domain.PageSize
import com.adone.app.feature.scanner.domain.Pt
import com.adone.app.feature.scanner.domain.Quad
import com.adone.app.feature.scanner.domain.ScanDocs
import com.adone.app.feature.scanner.domain.ScanMode
import com.adone.app.feature.scanner.domain.ScanOutput
import java.time.LocalDateTime
import kotlin.math.hypot

private const val MAX_IMPORT = 20

// ───────────────────────── pages of the scan in progress ─────────────────────────

@Composable
internal fun SessionScreen(vm: ScannerViewModel, snackbar: SnackbarHostState) {
    val pages = vm.pages
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    var showSave by rememberSaveable { mutableStateOf(false) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }

    val leave = { if (pages.isEmpty()) vm.discardSession() else confirmDiscard = true }
    BackHandler(onBack = leave)

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_IMPORT)) { vm.importImages(it) }
    val import = {
        try {
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } catch (e: ActivityNotFoundException) {
            vm.showNotice("No photo picker is available on this phone")
        }
    }

    ScreenScaffold(
        title = if (pages.isEmpty()) "New scan" else "New scan · ${ScanDocs.pagesLabel(pages.size)}",
        onBack = leave,
        snackbar = snackbar,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (pages.isEmpty()) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    EmptyState(
                        Icons.Filled.DocumentScanner, "Add the first page",
                        "Lay the paper flat on a darker surface with even light. You can adjust the corners of every page afterwards.",
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(150.dp),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    itemsIndexed(pages, key = { _, p -> p.id }) { index, page ->
                        PageCard(
                            page = page, number = index + 1, count = pages.size,
                            onOpen = { vm.openEdit(page.id) },
                            onEarlier = { vm.movePage(index, index - 1) },
                            onLater = { vm.movePage(index, index + 1) },
                            onRetake = { vm.openCamera(page.id) },
                            onDelete = { deletingId = page.id },
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.openCamera() }, modifier = Modifier.weight(1f).testTag("scan_camera")) {
                    Icon(Icons.Filled.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Camera")
                }
                OutlinedButton(onClick = import, modifier = Modifier.weight(1f).testTag("scan_import")) {
                    Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Import")
                }
                Button(onClick = { showSave = true }, enabled = pages.isNotEmpty(), modifier = Modifier.weight(1f).testTag("scan_save")) { Text("Save") }
            }
        }
    }

    if (showSave && pages.isNotEmpty()) SaveDialog(vm, pageCount = pages.size, onClose = { showSave = false })
    if (confirmDiscard) {
        ConfirmDialog(
            title = "Discard this scan?",
            text = "${ScanDocs.pagesLabel(pages.size)} not saved yet will be thrown away.",
            confirmLabel = "Discard",
            onConfirm = { confirmDiscard = false; vm.discardSession() },
            onDismiss = { confirmDiscard = false },
        )
    }
    pages.indexOfFirst { it.id == deletingId }.takeIf { it >= 0 }?.let { index ->
        ConfirmDialog(
            title = "Delete page ${index + 1}?",
            text = "The photo of this page will be removed from the scan.",
            onConfirm = { vm.deletePage(pages[index].id); deletingId = null },
            onDismiss = { deletingId = null },
        )
    }
}

@Composable
private fun PageCard(
    page: ScanPage, number: Int, count: Int,
    onOpen: () -> Unit, onEarlier: () -> Unit, onLater: () -> Unit, onRetake: () -> Unit, onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    AdCard(onClick = onOpen, modifier = Modifier.testTag("scan_page_$number")) {
        Box(Modifier.fillMaxWidth().aspectRatio(0.75f).background(AdColors.Surface2), contentAlignment = Alignment.Center) {
            val thumb = page.thumb
            if (thumb != null) {
                Image(remember(thumb) { thumb.asImageBitmap() }, contentDescription = "Page $number preview", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            } else {
                CircularProgressIndicator(Modifier.size(28.dp), color = AdColors.Blue)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Page $number", style = MaterialTheme.typography.titleSmall)
                Text(page.mode.label, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            }
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.semantics { contentDescription = "More options for page $number" }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = null, tint = AdColors.TextDim)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = AdColors.Surface2, modifier = Modifier.tagsAsIds()) {
                    DropdownMenuItem(text = { Text("Crop and enhance") }, onClick = { menu = false; onOpen() })
                    if (number > 1) DropdownMenuItem(text = { Text("Move earlier") }, onClick = { menu = false; onEarlier() })
                    if (number < count) DropdownMenuItem(text = { Text("Move later") }, onClick = { menu = false; onLater() })
                    DropdownMenuItem(text = { Text("Retake photo") }, onClick = { menu = false; onRetake() })
                    DropdownMenuItem(text = { Text("Delete", color = AdColors.Bad) }, onClick = { menu = false; onDelete() })
                }
            }
        }
        if (!page.detected) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Warning, contentDescription = null, tint = AdColors.Warn, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Edges not found – check corners", style = MaterialTheme.typography.labelSmall, color = AdColors.Warn)
            }
        }
    }
}

@Composable
private fun SaveDialog(vm: ScannerViewModel, pageCount: Int, onClose: () -> Unit) {
    var title by rememberSaveable { mutableStateOf(ScanDocs.defaultTitle(LocalDateTime.now())) }
    var output by rememberSaveable { mutableStateOf(ScanOutput.PDF) }
    var pageSize by rememberSaveable { mutableStateOf(PageSize.A4) }
    var quality by rememberSaveable { mutableIntStateOf(85) }
    var searchable by rememberSaveable { mutableStateOf(false) }
    var errors by remember { mutableStateOf(SaveFormErrors()) }

    FormDialog(
        title = "Save scan",
        onDismiss = onClose,
        onSave = {
            errors = vm.save(title, output, pageSize, quality, searchable)
            if (errors.ok) onClose()
        },
    ) {
        TextInput(title, { title = it; errors = SaveFormErrors() }, "Title", error = errors.title, maxLength = ScanDocs.MAX_TITLE)
        Text("Save as", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
        ChipRow(ScanOutput.entries, output, { output = it }, label = { it.label })
        if (output != ScanOutput.PDF && pageCount > 1) {
            Text("JPEG: one image file per page ($pageCount files).", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        }
        if (output != ScanOutput.JPEG) {
            Text("PDF page size", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
            ChipRow(PageSize.entries, pageSize, { pageSize = it }, label = { it.label })
        }
        Text("Image quality", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
        ChipRow(ScanDocs.QUALITIES, quality, { quality = it }, label = { ScanDocs.qualityLabel(it) })
        SwitchRow(
            "Make searchable", searchable, { searchable = it },
            description = "Reads the text of each page on this phone so you can search for it and copy it. " +
                "The text is kept beside the file; the PDF itself does not get a hidden text layer. Works for Latin scripts.",
        )
    }
}

// ───────────────────────── camera ─────────────────────────

@Composable
internal fun CameraScreen(vm: ScannerViewModel, retakeId: String?, snackbar: SnackbarHostState) {
    BackHandler { vm.closeCamera() }
    val count = vm.pages.size
    ScreenScaffold(
        title = if (retakeId != null) "Retake page" else "Page ${count + 1}",
        onBack = { vm.closeCamera() },
        snackbar = snackbar,
        actions = {
            TextButton(onClick = { vm.closeCamera() }, modifier = Modifier.testTag("scan_camera_done")) {
                Text(if (retakeId != null || count == 0) "Cancel" else "Done ($count)")
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            CameraPermissionGate("The camera is used only to photograph the pages you scan. Photos stay on this phone. You can also import pictures instead.") {
                CameraCaptureView(
                    outputDir = vm.cameraDir,
                    modifier = Modifier.fillMaxSize(),
                    onCaptured = { vm.onCaptured(it, retakeId) },
                    onError = vm::showNotice,
                )
            }
        }
    }
}

// ───────────────────────── crop and enhance one page ─────────────────────────

private enum class EditTab(val label: String) { CORNERS("Corners"), LOOK("Look") }

@Composable
internal fun EditScreen(vm: ScannerViewModel, snackbar: SnackbarHostState) {
    val state = vm.edit
    BackHandler { vm.cancelEdit() }
    if (state == null) {
        CenterMessage("Loading…")
        return
    }
    val number = vm.pages.indexOfFirst { it.id == state.pageId } + 1
    var applyToAll by rememberSaveable { mutableStateOf(false) }

    ScreenScaffold(
        title = "Page $number",
        onBack = { vm.cancelEdit() },
        snackbar = snackbar,
        actions = {
            IconButton(onClick = { vm.applyEdit(applyToAll) }, modifier = Modifier.testTag("scan_edit_done")) {
                Icon(Icons.Filled.Check, contentDescription = "Keep changes")
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            ChipRow(EditTab.entries, if (state.enhanceTab) EditTab.LOOK else EditTab.CORNERS, { vm.setEditTab(it == EditTab.LOOK) }, label = { it.label })
            Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                val photo = state.photo
                when {
                    !state.enhanceTab && photo != null -> CornerEditor(photo, state.quad, vm::setQuad, Modifier.fillMaxSize())
                    !state.enhanceTab -> CircularProgressIndicator(color = AdColors.Blue)
                    else -> {
                        val preview = state.preview
                        if (preview != null) {
                            Image(remember(preview) { preview.asImageBitmap() }, contentDescription = "Preview of the enhanced page", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        }
                        if (state.previewBusy || preview == null) CircularProgressIndicator(color = AdColors.Blue)
                    }
                }
            }
            if (!state.enhanceTab) {
                Text(
                    "Drag the four handles onto the corners of the page.",
                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.autoDetect() }, enabled = !state.detecting, modifier = Modifier.weight(1f).testTag("scan_autodetect")) {
                        Text(if (state.detecting) "Looking…" else "Find edges")
                    }
                    OutlinedButton(onClick = { vm.useWholePhoto() }, modifier = Modifier.weight(1f).testTag("scan_whole")) { Text("Whole photo") }
                }
            } else {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                    ChipRow(ScanMode.entries, state.mode, { vm.setMode(it) }, label = { it.label })
                    Text(state.mode.hint, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(onClick = { vm.rotateEdit() }, modifier = Modifier.testTag("scan_rotate")) { Text("Rotate 90°") }
                    if (vm.pages.size > 1) SwitchRow("Use this look for all pages", applyToAll, { applyToAll = it })
                }
            }
            Button(onClick = { vm.applyEdit(applyToAll) }, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) { Text("Done") }
        }
    }
}

/** The photo with a draggable four-corner outline. [quad] is in fractions of the photo. */
@Composable
private fun CornerEditor(photo: Bitmap, quad: Quad, onChange: (Quad) -> Unit, modifier: Modifier = Modifier) {
    val image = remember(photo) { photo.asImageBitmap() }
    val currentQuad by rememberUpdatedState(quad)
    val currentOnChange by rememberUpdatedState(onChange)
    val pad = 20.dp
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val availW = maxWidth - pad * 2
        val availH = maxHeight - pad * 2
        val ratio = photo.width.toFloat() / photo.height
        val w = if (ratio > availW / availH) availW else availH * ratio
        val h = w / ratio
        Box(Modifier.size(w + pad * 2, h + pad * 2)) {
            Image(image, contentDescription = "Photo of the page", modifier = Modifier.padding(pad).fillMaxSize(), contentScale = ContentScale.FillBounds)
            Canvas(
                Modifier.fillMaxSize()
                    .semantics { contentDescription = "Page outline. Drag the four corner handles onto the corners of the page, or use Find edges." }
                    .pointerInput(Unit) {
                        val padPx = pad.toPx()
                        var active = -1
                        detectDragGestures(
                            onDragStart = { pos ->
                                val iw = size.width - 2 * padPx
                                val ih = size.height - 2 * padPx
                                var best = -1
                                var bestDist = 56.dp.toPx()
                                currentQuad.points.forEachIndexed { i, p ->
                                    val d = hypot(pos.x - (padPx + p.x.toFloat() * iw), pos.y - (padPx + p.y.toFloat() * ih))
                                    if (d < bestDist) { bestDist = d; best = i }
                                }
                                active = best
                            },
                            onDragEnd = { active = -1 },
                            onDragCancel = { active = -1 },
                            onDrag = { change, drag ->
                                if (active >= 0) {
                                    change.consume()
                                    val iw = size.width - 2 * padPx
                                    val ih = size.height - 2 * padPx
                                    val p = currentQuad.points[active]
                                    val moved = Pt((p.x + drag.x / iw).coerceIn(0.0, 1.0), (p.y + drag.y / ih).coerceIn(0.0, 1.0))
                                    currentOnChange(currentQuad.withCorner(active, moved))
                                }
                            },
                        )
                    }
            ) {
                val padPx = pad.toPx()
                val iw = size.width - 2 * padPx
                val ih = size.height - 2 * padPx
                val pts = quad.points.map { Offset(padPx + it.x.toFloat() * iw, padPx + it.y.toFloat() * ih) }
                val outline = Path().apply {
                    moveTo(pts[0].x, pts[0].y)
                    for (i in 1..3) lineTo(pts[i].x, pts[i].y)
                    close()
                }
                drawPath(outline, AdColors.Blue.copy(alpha = 0.18f))
                drawPath(outline, AdColors.Blue, style = Stroke(width = 2.dp.toPx()))
                pts.forEach { c ->
                    drawCircle(AdColors.Text, radius = 12.dp.toPx(), center = c)
                    drawCircle(AdColors.Blue, radius = 9.dp.toPx(), center = c)
                }
            }
        }
    }
}
