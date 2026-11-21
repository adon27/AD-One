package com.adone.app.feature.pdftools.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.adone.app.core.database.entity.DocumentFile
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.NumberInput
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.TextInput
import com.adone.app.feature.pdftools.domain.CompressMode
import com.adone.app.feature.pdftools.domain.Corner
import com.adone.app.feature.pdftools.domain.ImageFormat
import com.adone.app.feature.pdftools.domain.NumberStyle
import com.adone.app.feature.pdftools.domain.PageRef
import com.adone.app.feature.pdftools.domain.PdfOptions
import com.adone.app.feature.pdftools.domain.PdfTool
import com.adone.app.feature.pdftools.domain.Sizes

private enum class SplitMode(val label: String) { RANGES("Ranges"), EVERY("Every N pages"), PICK("Pick pages") }

private const val MAX_IMAGES = 30
private const val SHOWN_TEXT = 20_000
private const val SHARED_TEXT = 100_000

@Composable
internal fun ToolScreen(vm: PdfToolsViewModel, session: ToolSession, snackbar: SnackbarHostState) {
    val tool = session.tool
    val context = LocalContext.current
    val input = session.input
    val actions = rememberDocActions(vm) { id -> session.results.firstOrNull { it.id == id } }

    // Options. Text and choices survive rotation; passwords are deliberately kept out of saved state.
    var errors by remember(tool) { mutableStateOf(PdfFormErrors()) }
    var splitMode by rememberSaveable(tool) { mutableStateOf(SplitMode.RANGES) }
    var rangeText by rememberSaveable(tool) { mutableStateOf("") }
    var combine by rememberSaveable(tool) { mutableStateOf(false) }
    var everyText by rememberSaveable(tool) { mutableStateOf("1") }
    var compressMode by rememberSaveable(tool) { mutableStateOf(CompressMode.LIGHT) }
    var fitToImage by rememberSaveable(tool) { mutableStateOf(false) }
    var quality by rememberSaveable(tool) { mutableIntStateOf(80) }
    var format by rememberSaveable(tool) { mutableStateOf(ImageFormat.JPEG) }
    var dpi by rememberSaveable(tool) { mutableIntStateOf(150) }
    var password by remember(tool) { mutableStateOf("") }
    var confirm by remember(tool) { mutableStateOf("") }
    var style by rememberSaveable(tool) { mutableStateOf(NumberStyle.PLAIN) }
    var corner by rememberSaveable(tool) { mutableStateOf(Corner.BOTTOM_CENTER) }
    var start by rememberSaveable(tool) { mutableStateOf("1") }
    var markText by rememberSaveable(tool) { mutableStateOf("") }

    val pickOne = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.addPdfs(listOf(uri)) }
    val pickMany = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.addPdfs(it) }
    val pickImages = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_IMAGES)) { vm.addImages(it) }
    val choose = {
        try {
            when {
                tool.imageInput -> pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                tool.multiInput -> pickMany.launch(arrayOf("application/pdf"))
                else -> pickOne.launch(arrayOf("application/pdf"))
            }
        } catch (e: ActivityNotFoundException) {
            vm.showNotice("No file picker is available on this phone")
        }
    }

    val usesPageGrid = input != null && !input.locked &&
        (tool == PdfTool.ROTATE || tool == PdfTool.DELETE || tool == PdfTool.REORDER || (tool == PdfTool.SPLIT && splitMode == SplitMode.PICK))

    ScreenScaffold(title = tool.label, onBack = { vm.closeTool() }, snackbar = snackbar) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().imePadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // ── input ──
            item(key = "hint") { Text(tool.hint + ". The original file is never changed.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim) }
            if (tool.imageInput) {
                itemsIndexed(session.images, key = { _, i -> i.file.name }) { index, image ->
                    InputRow(image.name, "Picture ${index + 1}", isImage = true, index, session.images.size, vm)
                }
            } else {
                itemsIndexed(session.inputs, key = { _, i -> i.file.name }) { index, pdf ->
                    val sub = (if (pdf.locked) "Password-protected" else Sizes.pages(pdf.pages)) + " · " + Sizes.format(pdf.sizeBytes)
                    InputRow(pdf.name, sub, isImage = false, index, session.inputs.size, vm.takeIf { tool.multiInput })
                }
            }
            item(key = "choose") {
                val empty = if (tool.imageInput) session.images.isEmpty() else session.inputs.isEmpty()
                OutlinedButton(onClick = choose, modifier = Modifier.fillMaxWidth().testTag("pdf_choose")) {
                    Text(
                        when {
                            tool.imageInput -> if (empty) "Choose pictures" else "Add more pictures"
                            tool.multiInput -> if (empty) "Choose PDFs" else "Add more PDFs"
                            else -> if (empty) "Choose a PDF" else "Choose another PDF"
                        }
                    )
                }
            }

            // ── options ──
            when (tool) {
                PdfTool.MERGE -> item(key = "opt") { Note("The PDFs are joined in the order shown. Use the menu of each file to move it.") }
                PdfTool.SPLIT -> if (input != null) {
                    item(key = "opt") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ChipRow(SplitMode.entries, splitMode, { splitMode = it; errors = PdfFormErrors() }, label = { it.label })
                            when (splitMode) {
                                SplitMode.RANGES -> {
                                    TextInput(rangeText, { rangeText = it; errors = PdfFormErrors() }, "Pages", error = errors.ranges, placeholder = "1-3,5,8-10", maxLength = 200)
                                    SwitchRow("One file with all of them", combine, { combine = it }, description = "Off: each range becomes its own PDF.")
                                }
                                SplitMode.EVERY -> NumberInput(everyText, { everyText = it; errors = PdfFormErrors() }, "Pages per file", error = errors.every)
                                SplitMode.PICK -> Note("Tap the pages to take out. They are saved together as one new PDF, in page order.")
                            }
                        }
                    }
                }
                PdfTool.ROTATE -> if (input != null) item(key = "opt") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Note("Tap pages to select them, then turn them. With nothing selected, every page is turned.")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { vm.rotateSelected(-90) }, modifier = Modifier.weight(1f)) { Text("Left 90°") }
                            OutlinedButton(onClick = { vm.rotateSelected(90) }, modifier = Modifier.weight(1f)) { Text("Right 90°") }
                            OutlinedButton(onClick = { vm.rotateSelected(180) }, modifier = Modifier.weight(1f)) { Text("180°") }
                        }
                    }
                }
                PdfTool.DELETE -> if (input != null) item(key = "opt") { Note("Tap the pages to delete. ${session.selected.size} of ${input.pages} selected.") }
                PdfTool.REORDER -> if (input != null) item(key = "opt") { Note("Use the arrows under a page to move it earlier or later.") }
                PdfTool.COMPRESS -> item(key = "opt") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ChipRow(CompressMode.entries, compressMode, { compressMode = it }, label = { it.label })
                        Row(verticalAlignment = Alignment.Top) {
                            if (compressMode.rasterises) {
                                Icon(Icons.Filled.Warning, contentDescription = null, tint = AdColors.Warn, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(compressMode.explanation, style = MaterialTheme.typography.bodySmall, color = if (compressMode.rasterises) AdColors.Warn else AdColors.TextDim)
                        }
                    }
                }
                PdfTool.IMAGES_TO_PDF -> item(key = "opt") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SwitchRow("Fit page to picture", fitToImage, { fitToImage = it }, description = "Off: A4 pages with a small margin.")
                        Text("Picture quality", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
                        ChipRow(listOf(60, 80, 92), quality, { quality = it }, label = { if (it == 60) "Small file" else if (it == 80) "Balanced" else "High" })
                        Note("Pictures are reduced to at most about 3000 pixels on the long side.")
                    }
                }
                PdfTool.PDF_TO_IMAGES -> if (input != null) item(key = "opt") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextInput(rangeText, { rangeText = it; errors = PdfFormErrors() }, "Pages (empty = all)", error = errors.pages, placeholder = "1-3,5", maxLength = 200)
                        ChipRow(ImageFormat.entries, format, { format = it }, label = { it.label })
                        Text("Sharpness", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
                        ChipRow(PdfOptions.DPI_CHOICES, dpi, { dpi = it }, label = { "$it dpi" })
                        Note("Each page becomes one picture, saved in Image Tools → Saved images. Use Share or Export on the results below.")
                    }
                }
                PdfTool.PROTECT -> if (input != null) item(key = "opt") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextInput(password, { password = it; errors = PdfFormErrors() }, "Password", error = errors.password, isPassword = true, maxLength = 127)
                        TextInput(confirm, { confirm = it; errors = PdfFormErrors() }, "Repeat password", error = errors.confirm, isPassword = true, maxLength = 127)
                        Note("AES-256 encryption. Without the password the PDF cannot be opened by anyone, including you: AD ONE does not keep it.")
                    }
                }
                PdfTool.UNLOCK -> if (input != null) item(key = "opt") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextInput(password, { password = it; errors = PdfFormErrors() }, "Password of this PDF", error = errors.password, isPassword = true, maxLength = 127)
                        Note("This only works when you know the password. It saves an unprotected copy; it cannot break or guess a password.")
                    }
                }
                PdfTool.PAGE_NUMBERS -> if (input != null) item(key = "opt") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Style", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
                        ChipRow(NumberStyle.entries, style, { style = it }, label = { it.label })
                        Text("Position", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
                        ChipRow(Corner.entries, corner, { corner = it }, label = { it.label })
                        NumberInput(start, { start = it; errors = PdfFormErrors() }, "First number", error = errors.start)
                    }
                }
                PdfTool.WATERMARK -> if (input != null) item(key = "opt") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextInput(markText, { markText = it; errors = PdfFormErrors() }, "Watermark text", error = errors.text, placeholder = "CONFIDENTIAL", maxLength = PdfOptions.MAX_WATERMARK)
                        Note("Printed in light grey across every page. Latin letters, digits and common symbols only. A watermark discourages copying; it can be removed by someone determined.")
                    }
                }
                PdfTool.EXTRACT_TEXT -> item(key = "opt") { Note("Reads the text stored in the PDF. Scanned pages are pictures and contain no text: use Document Scanner → Make searchable for those.") }
            }

            // ── pages ──
            if (usesPageGrid && input != null) {
                item(key = "grid_bar") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(Sizes.pages(session.plan.size), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        if (tool != PdfTool.REORDER) {
                            TextButton(onClick = { vm.selectAll(session.selected.size < session.plan.size) }) {
                                Text(if (session.selected.size < session.plan.size) "Select all" else "Select none")
                            }
                        }
                        if (tool == PdfTool.ROTATE || tool == PdfTool.REORDER) TextButton(onClick = { vm.resetPlan() }) { Text("Reset") }
                    }
                }
                pageGrid(vm, session, selectable = tool != PdfTool.REORDER, movable = tool == PdfTool.REORDER)
            }

            // ── run ──
            session.error?.let { message ->
                item(key = "error") {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("pdf_error")) {
                        Icon(Icons.Filled.Warning, contentDescription = null, tint = AdColors.Bad, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(message, color = AdColors.Bad, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            item(key = "run") {
                val ready = if (tool.imageInput) session.images.isNotEmpty() else input != null
                Button(
                    enabled = ready,
                    modifier = Modifier.fillMaxWidth().testTag("pdf_run"),
                    onClick = {
                        errors = PdfFormErrors()
                        when (tool) {
                            PdfTool.MERGE -> vm.runMerge()
                            PdfTool.SPLIT -> when (splitMode) {
                                SplitMode.RANGES -> errors = vm.runSplitRanges(rangeText, combine)
                                SplitMode.EVERY -> errors = vm.runSplitEvery(everyText)
                                SplitMode.PICK -> vm.runExtractSelected()
                            }
                            PdfTool.ROTATE, PdfTool.DELETE, PdfTool.REORDER -> vm.runPlan()
                            PdfTool.COMPRESS -> vm.runCompress(compressMode)
                            PdfTool.IMAGES_TO_PDF -> vm.runImagesToPdf(fitToImage, quality)
                            PdfTool.PDF_TO_IMAGES -> errors = vm.runPdfToImages(rangeText, format, dpi)
                            PdfTool.PROTECT -> { errors = vm.runProtect(password, confirm); if (errors.ok) { password = ""; confirm = "" } }
                            PdfTool.UNLOCK -> errors = vm.runUnlock(password)
                            PdfTool.PAGE_NUMBERS -> errors = vm.runPageNumbers(style, corner, start)
                            PdfTool.WATERMARK -> errors = vm.runWatermark(markText)
                            PdfTool.EXTRACT_TEXT -> vm.runExtractText()
                        }
                    },
                ) { Text(if (tool == PdfTool.EXTRACT_TEXT) "Extract text" else "${tool.label} and save") }
            }

            // ── results ──
            if (session.results.isNotEmpty()) {
                item(key = "results_header") { SectionHeader(if (session.results.size == 1) "Result" else "Results (${session.results.size})") }
                items(session.results, key = { "r" + it.id }) { doc -> ResultRow(doc, input?.sizeBytes?.takeIf { session.results.size == 1 && tool != PdfTool.PDF_TO_IMAGES }, actions) }
            }
            session.text?.let { text ->
                item(key = "text") {
                    AdCard {
                        if (text.isEmpty()) {
                            Text("No text was found. This PDF probably contains scanned pictures of pages.", color = AdColors.TextDim)
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { vm.showNotice(if (context.copyPlainText("PDF text", text)) "Text copied" else "The text is too long to copy at once. Share it instead.") }) { Text("Copy") }
                                OutlinedButton(onClick = {
                                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text.take(SHARED_TEXT))
                                    context.launchSafely(Intent.createChooser(send, "Share text"), vm::showNotice)
                                }) { Text("Share") }
                            }
                            Text("${text.length} characters" + (if (text.length > SHARED_TEXT) " · sharing sends the first $SHARED_TEXT" else ""), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                            Spacer(Modifier.height(8.dp))
                            SelectionContainer { Text(text.take(SHOWN_TEXT), style = MaterialTheme.typography.bodyMedium) }
                            if (text.length > SHOWN_TEXT) Text("… the rest is included when you copy or share.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
}

/** A picked file. [vm] is null when the list has one fixed entry (no move / remove). */
@Composable
private fun InputRow(name: String, subtitle: String, isImage: Boolean, index: Int, count: Int, vm: PdfToolsViewModel?) {
    ListRow(
        title = name,
        subtitle = subtitle,
        leading = { Icon(if (isImage) Icons.Filled.Image else Icons.Filled.PictureAsPdf, contentDescription = null, tint = AdColors.Blue) },
        extraMenu = if (vm == null) emptyList() else buildList<Pair<String, () -> Unit>> {
            if (index > 0) add("Move up" to { vm.moveInput(index, index - 1) })
            if (index < count - 1) add("Move down" to { vm.moveInput(index, index + 1) })
            add("Remove from list" to { vm.removeInput(index) })
        },
    )
}

@Composable
private fun ResultRow(doc: DocumentFile, inputBytes: Long?, actions: DocActions) {
    ListRow(
        title = doc.title,
        subtitle = docSubtitle(doc) + (inputBytes?.let { " · " + Sizes.change(it, doc.sizeBytes) } ?: ""),
        leading = { Icon(Icons.Filled.CheckCircle, contentDescription = "Saved", tint = AdColors.Good) },
        onClick = { actions.open(doc) },
        extraMenu = listOf("Open" to { actions.open(doc) }, "Share" to { actions.share(doc) }, "Export a copy" to { actions.export(doc) }),
    )
}

/** Page thumbnails, three per row, as lazily composed rows of the surrounding list. */
private fun LazyListScope.pageGrid(vm: PdfToolsViewModel, session: ToolSession, selectable: Boolean, movable: Boolean) {
    val rows = session.plan.withIndex().chunked(3)
    items(rows, key = { row -> "p" + row.first().value.source }) { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { (position, ref) ->
                PageCell(
                    vm, ref, position, session.plan.size,
                    selected = position in session.selected, selectable = selectable, movable = movable,
                    modifier = Modifier.weight(1f),
                )
            }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun PageCell(vm: PdfToolsViewModel, ref: PageRef, position: Int, count: Int, selected: Boolean, selectable: Boolean, movable: Boolean, modifier: Modifier) {
    val thumb by produceState<Bitmap?>(null, ref.source) { value = vm.thumb(ref.source) }
    val shape = RoundedCornerShape(10.dp)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(0.72f).clip(shape).background(AdColors.Surface2)
                .border(BorderStroke(if (selected) 3.dp else 1.dp, if (selected) AdColors.Blue else AdColors.Hairline), shape)
                .then(
                    if (selectable) Modifier.toggleable(value = selected, role = Role.Checkbox, onValueChange = { vm.toggle(position) })
                        .semantics { contentDescription = "Page ${ref.source + 1}" }
                    else Modifier
                ),
            contentAlignment = Alignment.Center,
        ) {
            thumb?.let { bitmap ->
                Image(
                    remember(bitmap) { bitmap.asImageBitmap() }, contentDescription = if (selectable) null else "Page ${ref.source + 1}",
                    modifier = Modifier.fillMaxSize().padding(6.dp).rotate(ref.rotation.toFloat()), contentScale = ContentScale.Fit,
                )
            }
            if (selected) {
                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = AdColors.Blue, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(22.dp))
            }
        }
        Text(
            buildString {
                append(position + 1)
                if (ref.source != position) append(" (was ").append(ref.source + 1).append(")")
                if (ref.rotation != 0) append(" · ").append(ref.rotation).append("°")
            },
            style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim,
        )
        if (movable) {
            Row {
                IconButton(onClick = { vm.movePage(position, position - 1) }, enabled = position > 0) {
                    Icon(Icons.Filled.ChevronLeft, contentDescription = "Move page ${position + 1} earlier")
                }
                IconButton(onClick = { vm.movePage(position, position + 1) }, enabled = position < count - 1) {
                    Icon(Icons.Filled.ChevronRight, contentDescription = "Move page ${position + 1} later")
                }
            }
        }
    }
}
