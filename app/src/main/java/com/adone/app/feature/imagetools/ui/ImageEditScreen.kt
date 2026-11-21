package com.adone.app.feature.imagetools.ui

import android.content.ActivityNotFoundException
import android.graphics.Bitmap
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.NumberInput
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.TextInput
import com.adone.app.feature.imagetools.domain.Anchor
import com.adone.app.feature.imagetools.domain.BatchPlan
import com.adone.app.feature.imagetools.domain.BatchResize
import com.adone.app.feature.imagetools.domain.CropRatio
import com.adone.app.feature.imagetools.domain.CropRect
import com.adone.app.feature.imagetools.domain.Dimensions
import com.adone.app.feature.imagetools.domain.ImageNaming
import com.adone.app.feature.imagetools.domain.ImageTool
import com.adone.app.feature.imagetools.domain.MetaReport
import com.adone.app.feature.imagetools.domain.Metadata
import com.adone.app.feature.imagetools.domain.OutFormat
import com.adone.app.feature.imagetools.domain.WatermarkLayout
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class SizeMode(val label: String) { PIXELS("Pixels"), PERCENT("Percent") }

@Composable
internal fun ImageEditScreen(vm: ImageToolsViewModel, session: EditSession, snackbar: SnackbarHostState) {
    val tool = session.tool
    val p = session.params
    val e = session.errors
    val source = session.source
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val onExported: (android.net.Uri?) -> Unit = { uri -> if (uri != null) vm.exportResult(uri) }
    val exportJpeg = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg"), onExported)
    val exportPng = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png"), onExported)
    val exportWebp = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/webp"), onExported)

    ScreenScaffold(title = tool.label, onBack = { vm.closeEdit() }, snackbar = snackbar) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val (lw, lh) = Dimensions.fitWithin(source.width, source.height, Dimensions.LOAD_MAX_SIDE)
            if (lw != source.width) {
                Note("This picture is ${source.width} × ${source.height}. Pictures above ${Dimensions.LOAD_MAX_SIDE} pixels are worked on at $lw × $lh to protect the phone's memory.")
            }

            // ── before / after ──
            val before = session.before
            if (tool == ImageTool.CROP && before != null) {
                CropCanvas(before, p.crop, onCorner = vm::dragCropCorner, onMove = vm::moveCrop, modifier = Modifier.fillMaxWidth().height(320.dp))
                Note("Drag a corner to change the size, or drag inside the frame to move it.")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PreviewPane(
                    "Before", before, loading = before == null,
                    caption = "${source.width} × ${source.height}\n${ImageNaming.formatSize(source.sizeBytes)} · ${source.format.label}",
                    modifier = Modifier.weight(1f),
                )
                val out = session.output
                PreviewPane(
                    "After", session.after, loading = session.working,
                    caption = when {
                        out == null -> if (session.working) "Working…" else "—"
                        else -> "${out.width} × ${out.height}\n${ImageNaming.formatSize(out.sizeBytes)} · ${out.format.label}" +
                            (ImageNaming.change(source.sizeBytes, out.sizeBytes).takeIf { it.isNotEmpty() }?.let { "\n$it" } ?: "")
                    },
                    modifier = Modifier.weight(1f),
                )
            }
            session.remark?.let { Note(it) }
            (session.error ?: e.size)?.let { message ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("image_error")) {
                    Icon(Icons.Filled.Warning, contentDescription = null, tint = AdColors.Bad, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(message, color = AdColors.Bad, style = MaterialTheme.typography.bodyMedium)
                }
            }

            // ── settings ──
            when (tool) {
                ImageTool.RESIZE -> {
                    ChipRow(SizeMode.entries, if (p.byPercent) SizeMode.PERCENT else SizeMode.PIXELS, { m -> vm.update { it.copy(byPercent = m == SizeMode.PERCENT) } }, label = { it.label })
                    if (p.byPercent) {
                        NumberInput(p.percentText, { v -> vm.update { it.copy(percentText = v) } }, "Percent of the original", error = e.percent)
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            NumberInput(p.widthText, vm::setWidth, "Width", error = e.width, modifier = Modifier.weight(1f))
                            NumberInput(p.heightText, vm::setHeight, "Height", error = e.height, modifier = Modifier.weight(1f))
                        }
                        SwitchRow("Keep the shape", p.keepAspect, { on -> vm.update { it.copy(keepAspect = on) } }, description = "Off: the picture may look stretched.")
                    }
                    Note("Enlarging does not add detail; it only makes the file bigger.")
                }
                ImageTool.COMPRESS -> {
                    ChipRow(OutFormat.entries.filter { it.lossy }, p.format, { f -> vm.update { it.copy(format = f) } }, label = { it.label })
                    SwitchRow("Aim for a file size", p.useTarget, { on -> vm.update { it.copy(useTarget = on) } }, description = "AD ONE tries qualities until the file fits.")
                    if (p.useTarget) {
                        NumberInput(p.targetKbText, { v -> vm.update { it.copy(targetKbText = v) } }, "Target size (KB)", error = e.target)
                    } else {
                        val size = session.output?.takeIf { !session.working }?.let { ImageNaming.formatSize(it.sizeBytes) } ?: "calculating…"
                        IntSlider("Quality ${p.quality} · estimated size $size", p.quality, 5, 100) { q -> vm.update { it.copy(quality = q) } }
                    }
                    Note("The size shown is measured by really compressing the picture, so it is what you will get.")
                }
                ImageTool.CONVERT -> {
                    ChipRow(OutFormat.entries, p.format, { f -> vm.update { it.copy(format = f) } }, label = { it.label })
                    if (p.format.lossy) IntSlider("Quality ${p.quality}", p.quality, 5, 100) { q -> vm.update { it.copy(quality = q) } }
                    Note(
                        when (p.format) {
                            OutFormat.PNG -> "PNG keeps every pixel exactly and supports transparency. Photos become large files."
                            OutFormat.JPEG -> "JPEG is best for photos. Transparent areas become white."
                            OutFormat.WEBP -> "WebP gives smaller files than JPEG at similar quality and keeps transparency. Very old apps may not open it."
                        }
                    )
                }
                ImageTool.CROP -> {
                    ChipRow(CropRatio.entries, p.ratio, { vm.setRatio(it) }, label = { it.label })
                }
                ImageTool.ROTATE -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { vm.update { it.copy(turns = (it.turns + 3) % 4) } }, modifier = Modifier.weight(1f)) { Text("Turn left") }
                        OutlinedButton(onClick = { vm.update { it.copy(turns = (it.turns + 1) % 4) } }, modifier = Modifier.weight(1f)) { Text("Turn right") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { vm.update { it.copy(flipH = !it.flipH) } }, modifier = Modifier.weight(1f)) { Text("Mirror ↔") }
                        OutlinedButton(onClick = { vm.update { it.copy(flipV = !it.flipV) } }, modifier = Modifier.weight(1f)) { Text("Mirror ↕") }
                    }
                }
                ImageTool.METADATA -> {
                    MetaCard("In the original", session.meta)
                    if (session.output != null && !session.working) MetaCard("In the cleaned copy", session.metaAfter, cleaned = true)
                    Note("The cleaned copy is written from the pixels only, so nothing else from the original file is carried over. Your original picture is not changed.")
                }
                ImageTool.WATERMARK -> {
                    TextInput(p.markText, { v -> vm.update { it.copy(markText = v) } }, "Text", error = e.text, placeholder = "© Your name", maxLength = WatermarkLayout.MAX_TEXT)
                    Text("Position", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
                    ChipRow(Anchor.entries, p.anchor, { a -> vm.update { it.copy(anchor = a) } }, label = { it.label })
                    IntSlider("Size ${p.markSize}% of the shorter side", p.markSize, 2, 20) { v -> vm.update { it.copy(markSize = v) } }
                    IntSlider("Opacity ${p.markOpacity}%", p.markOpacity, 10, 100) { v -> vm.update { it.copy(markOpacity = v) } }
                    SwitchRow("Light text", p.markLight, { on -> vm.update { it.copy(markLight = on) } }, description = "Off: dark text, for bright pictures.")
                }
                ImageTool.ADJUST -> {
                    IntSlider("Brightness ${signed(p.brightness)}", p.brightness, -100, 100) { v -> vm.update { it.copy(brightness = v) } }
                    IntSlider("Contrast ${signed(p.contrast)}", p.contrast, -100, 100) { v -> vm.update { it.copy(contrast = v) } }
                    IntSlider("Saturation ${signed(p.saturation)}", p.saturation, -100, 100) { v -> vm.update { it.copy(saturation = v) } }
                    OutlinedButton(onClick = { vm.update { it.copy(brightness = 0, contrast = 0, saturation = 0) } }) { Text("Reset") }
                }
                ImageTool.BATCH -> Unit
            }

            // ── output ──
            val ready = session.output != null && !session.working && session.error == null && e.ok
            Button(onClick = { vm.save() }, enabled = ready && session.savedId == null, modifier = Modifier.fillMaxWidth().testTag("image_save")) {
                Text(if (session.savedId != null) "Saved" else "Save to AD ONE")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 16.dp)) {
                OutlinedButton(onClick = { scope.launch { vm.shareResult()?.let { context.launchSafely(it, vm::showNotice) } } }, enabled = ready, modifier = Modifier.weight(1f).testTag("image_share")) { Text("Share") }
                OutlinedButton(
                    enabled = ready,
                    modifier = Modifier.weight(1f).testTag("image_export"),
                    onClick = {
                        vm.exportTarget()?.let { (name, format) ->
                            try {
                                when (format) {
                                    OutFormat.PNG -> exportPng
                                    OutFormat.WEBP -> exportWebp
                                    OutFormat.JPEG -> exportJpeg
                                }.launch(name)
                            } catch (ex: ActivityNotFoundException) {
                                vm.showNotice("No file picker is available on this phone")
                            }
                        }
                    },
                ) { Text("Export") }
            }
        }
    }
}

private fun signed(v: Int) = if (v > 0) "+$v" else "$v"

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
}

/** Integer slider with its current value in the label (the label doubles as the accessible description). */
@Composable
private fun IntSlider(label: String, value: Int, min: Int, max: Int, onChange: (Int) -> Unit) {
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.roundToInt().coerceIn(min, max)) },
            valueRange = min.toFloat()..max.toFloat(),
            modifier = Modifier.semantics { contentDescription = label },
        )
    }
}

@Composable
private fun PreviewPane(title: String, bitmap: Bitmap?, loading: Boolean, caption: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = AdColors.BlueSoft)
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)).background(AdColors.Surface2), contentAlignment = Alignment.Center) {
            if (bitmap != null) {
                Image(remember(bitmap) { bitmap.asImageBitmap() }, contentDescription = "$title picture", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            }
            if (loading) CircularProgressIndicator(Modifier.size(28.dp), color = AdColors.Blue)
        }
        Text(caption, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, textAlign = TextAlign.Center)
    }
}

@Composable
private fun MetaCard(title: String, report: MetaReport?, cleaned: Boolean = false) {
    AdCard {
        Text(title, style = MaterialTheme.typography.titleSmall)
        when {
            report == null -> Text("Reading…", color = AdColors.TextDim)
            report.isEmpty -> Row(verticalAlignment = Alignment.CenterVertically) {
                if (cleaned) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = AdColors.Good, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                }
                Text(if (cleaned) "Checked: no metadata is left." else Metadata.summary(report), color = AdColors.TextDim)
            }
            else -> {
                Text(Metadata.summary(report), style = MaterialTheme.typography.bodySmall, color = if (report.hasLocation) AdColors.Warn else AdColors.TextDim)
                report.lines.forEach { line ->
                    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (line.sensitive) {
                            Icon(Icons.Filled.Warning, contentDescription = "Personal detail", tint = AdColors.Warn, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(line.label + ": ", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                        Text(line.value, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                    }
                }
            }
        }
    }
}

/** The picture with a draggable crop frame. [rect] is in fractions of the picture. */
@Composable
private fun CropCanvas(photo: Bitmap, rect: CropRect, onCorner: (Int, Float, Float) -> Unit, onMove: (Float, Float) -> Unit, modifier: Modifier = Modifier) {
    val image = remember(photo) { photo.asImageBitmap() }
    val currentRect by rememberUpdatedState(rect)
    val currentOnCorner by rememberUpdatedState(onCorner)
    val currentOnMove by rememberUpdatedState(onMove)
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val ratio = photo.width.toFloat() / photo.height
        val w = if (ratio > maxWidth / maxHeight) maxWidth else maxHeight * ratio
        val h = w / ratio
        Box(Modifier.size(w, h)) {
            Image(image, contentDescription = "Picture being cropped", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            Canvas(
                Modifier.fillMaxSize()
                    .semantics { contentDescription = "Crop frame. Drag a corner to resize it or drag inside it to move it." }
                    .pointerInput(Unit) {
                        // -1 = nothing grabbed, 0..3 = a corner, 4 = the whole frame.
                        var grabbed = -1
                        detectDragGestures(
                            onDragStart = { pos ->
                                val r = currentRect
                                val corners = listOf(
                                    Offset(r.left * size.width, r.top * size.height), Offset(r.right * size.width, r.top * size.height),
                                    Offset(r.right * size.width, r.bottom * size.height), Offset(r.left * size.width, r.bottom * size.height),
                                )
                                val reach = 44.dp.toPx()
                                val nearest = corners.indices.minByOrNull { (corners[it] - pos).getDistance() } ?: -1
                                grabbed = when {
                                    nearest >= 0 && (corners[nearest] - pos).getDistance() <= reach -> nearest
                                    pos.x in corners[0].x..corners[2].x && pos.y in corners[0].y..corners[2].y -> 4
                                    else -> -1
                                }
                            },
                            onDragEnd = { grabbed = -1 },
                            onDragCancel = { grabbed = -1 },
                            onDrag = { change, drag ->
                                if (grabbed >= 0 && (abs(drag.x) > 0f || abs(drag.y) > 0f)) {
                                    change.consume()
                                    val dx = drag.x / size.width
                                    val dy = drag.y / size.height
                                    if (grabbed == 4) currentOnMove(dx, dy) else currentOnCorner(grabbed, dx, dy)
                                }
                            },
                        )
                    }
            ) {
                val l = rect.left * size.width; val t = rect.top * size.height
                val r = rect.right * size.width; val b = rect.bottom * size.height
                val shade = AdColors.Black.copy(alpha = 0.55f)
                drawRect(shade, Offset.Zero, Size(size.width, t))
                drawRect(shade, Offset(0f, b), Size(size.width, size.height - b))
                drawRect(shade, Offset(0f, t), Size(l, b - t))
                drawRect(shade, Offset(r, t), Size(size.width - r, b - t))
                drawRect(AdColors.Text, Offset(l, t), Size(r - l, b - t), style = Stroke(width = 2.dp.toPx()))
                listOf(Offset(l, t), Offset(r, t), Offset(r, b), Offset(l, b)).forEach { c ->
                    drawCircle(AdColors.Text, radius = 11.dp.toPx(), center = c)
                    drawCircle(AdColors.Blue, radius = 8.dp.toPx(), center = c)
                }
            }
        }
    }
}

// ───────────────────────── batch ─────────────────────────

@Composable
internal fun BatchScreen(vm: ImageToolsViewModel, session: BatchSession, snackbar: SnackbarHostState) {
    var resize by rememberSaveable { mutableStateOf(BatchResize.MAX_SIDE) }
    var value by rememberSaveable { mutableStateOf("1600") }
    var formatName by rememberSaveable { mutableStateOf<String?>(null) }
    var quality by rememberSaveable { mutableIntStateOf(80) }
    var valueError by remember { mutableStateOf<String?>(null) }
    val format = OutFormat.entries.firstOrNull { it.name == formatName }
    val actions = rememberSavedActions(vm) { id -> session.results.firstOrNull { it.id == id } }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(ImageNaming.MAX_BATCH)) { vm.addBatchImages(it) }
    val choose = {
        try {
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } catch (e: ActivityNotFoundException) {
            vm.showNotice("No photo picker is available on this phone")
        }
    }

    ScreenScaffold(title = "Batch", onBack = { vm.closeBatch() }, snackbar = snackbar) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().imePadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "hint") { Note("Apply the same resize, format and quality to up to ${ImageNaming.MAX_BATCH} pictures. Each result is saved to Saved images; originals are not changed.") }
            itemsIndexed(session.sources, key = { _, s -> s.file.name }) { index, s ->
                ListRow(
                    title = s.name,
                    subtitle = "${s.width} × ${s.height} · ${ImageNaming.formatSize(s.sizeBytes)} · ${s.format.label}",
                    leading = { Icon(Icons.Filled.Image, contentDescription = null, tint = AdColors.Blue) },
                    extraMenu = listOf("Remove from list" to { vm.removeBatchImage(index) }),
                )
            }
            item(key = "choose") {
                OutlinedButton(onClick = choose, modifier = Modifier.fillMaxWidth().testTag("batch_choose")) { Text(if (session.sources.isEmpty()) "Choose pictures" else "Add more pictures") }
            }
            item(key = "options") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Size", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
                    ChipRow(BatchResize.entries, resize, { resize = it; valueError = null; value = if (it == BatchResize.PERCENT) "50" else "1600" }, label = { it.label })
                    if (resize != BatchResize.NONE) {
                        NumberInput(value, { value = it; valueError = null }, if (resize == BatchResize.PERCENT) "Percent" else "Longest side (pixels)", error = valueError)
                    }
                    if (resize == BatchResize.MAX_SIDE) Note("Pictures already smaller than this keep their size.")
                    Text("Format", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
                    ChipRow(listOf<OutFormat?>(null) + OutFormat.entries, format, { formatName = it?.name }, label = { it?.label ?: "Keep format" })
                    IntSlider("Quality $quality (JPEG and WebP)", quality, 5, 100) { quality = it }
                }
            }
            session.error?.let { message ->
                item(key = "error") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Warning, contentDescription = null, tint = AdColors.Bad, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(message, color = AdColors.Bad, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            item(key = "run") {
                Button(
                    onClick = { valueError = vm.runBatch(BatchPlan(resize, value, format, quality)) },
                    enabled = session.sources.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().testTag("batch_run"),
                ) { Text(if (session.sources.size == 1) "Process 1 picture" else "Process ${session.sources.size} pictures") }
            }
            if (session.results.isNotEmpty()) {
                item(key = "results") { SectionHeader("Saved (${session.results.size})") }
                items(session.results, key = { "r" + it.id }) { doc ->
                    ListRow(
                        title = doc.title,
                        subtitle = savedSubtitle(doc),
                        leading = { Icon(Icons.Filled.CheckCircle, contentDescription = "Saved", tint = AdColors.Good) },
                        onClick = { actions.open(doc) },
                        extraMenu = listOf("Share" to { actions.share(doc) }, "Export a copy" to { actions.export(doc) }),
                    )
                }
            }
        }
    }
}
