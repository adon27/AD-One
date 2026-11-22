package com.adone.app.feature.receipts.ui

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.adone.app.core.camera.CameraCaptureView
import com.adone.app.core.camera.CameraPermissionGate
import com.adone.app.core.camera.Images
import com.adone.app.core.files.FileStore
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.LocalAppContainer
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.StatTile
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.money
import com.adone.app.core.ui.tagsAsIds
import com.adone.app.core.util.Dates
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.receipts.data.ReceiptsRepository
import com.adone.app.feature.receipts.domain.ReceiptForm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun ReceiptsScreen(onBack: () -> Unit, onCapture: () -> Unit, onReview: (tempName: String) -> Unit, onOpen: (String) -> Unit, onEdit: (String) -> Unit) {
    val vm = adViewModel { ReceiptsViewModel(ReceiptsRepository(it)) }
    val state by vm.state.collectState()
    val context = LocalContext.current
    val fileStore = LocalAppContainer.current.fileStore
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var monthKey by rememberSaveable { mutableIntStateOf(Dates.monthKey(Dates.today())) }
    var query by rememberSaveable { mutableStateOf("") }
    var showAdd by rememberSaveable { mutableStateOf(false) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    var copying by rememberSaveable { mutableStateOf(false) }

    val pickLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            copying = true
            scope.launch {
                // "copying" is cleared whatever happens, so the screen can never stay stuck on the progress state.
                val name = try {
                    withContext(Dispatchers.IO) {
                        safelyOrNull {
                            val target = fileStore.newFile(FileStore.Area.TEMP, "jpg")
                            if (Images.copyUriTo(context, uri, target)) target.name else null
                        }
                    }
                } finally {
                    copying = false
                }
                if (name != null) onReview(name) else snackbar.showSnackbar("That picture could not be opened.")
            }
        }
    }

    ScreenScaffold(title = "Receipts", onBack = onBack, snackbar = snackbar, fab = { AddFab("Add receipt") { showAdd = true } }) { padding ->
        if (state.loading) { CenterMessage("Loading…"); return@ScreenScaffold }
        val ym = Dates.yearMonth(monthKey)
        val currentKey = Dates.monthKey(Dates.today())
        val inMonth = state.receipts.filter { Dates.monthKey(it.date) == monthKey }
        val searching = query.isNotBlank()
        val shown = if (searching) state.receipts.filter {
            ReceiptForm.matches(query, it.merchant, it.gstin, it.receiptNumber, state.itemNames[it.id].orEmpty())
        } else inMonth
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 96.dp),
        ) {
            item {
                if (copying) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("Copying the picture…", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { monthKey = Dates.monthKey(ym.minusMonths(1)) }) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous month")
                    }
                    Text(Dates.formatMonth(ym), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    IconButton(onClick = { monthKey = Dates.monthKey(ym.plusMonths(1)) }, enabled = monthKey < currentKey) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next month")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile("Total this month", money(inMonth.sumOf { it.totalMinor }), Modifier.weight(1f))
                    StatTile("Receipts", inMonth.size.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                TextInput(query, { query = it }, "Search merchant, item or GSTIN", maxLength = 60)
                if (searching) Text("${shown.size} found in all months", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
            }
            if (shown.isEmpty()) item {
                when {
                    state.receipts.isEmpty() -> EmptyState(Icons.Filled.ReceiptLong, "No receipts yet", "Photograph a paper bill and keep a digital copy, or type one in.")
                    searching -> EmptyState(Icons.Filled.ReceiptLong, "Nothing found", "No receipt matches \"${query.trim()}\".")
                    else -> EmptyState(Icons.Filled.ReceiptLong, "No receipts in ${Dates.formatMonth(ym)}", "Use the arrows to look at other months.")
                }
            }
            items(shown, key = { it.id }) { r ->
                val count = state.itemNames[r.id]?.size ?: 0
                ListRow(
                    title = r.merchant,
                    subtitle = listOfNotNull(
                        Dates.formatDate(r.date), if (count == 1) "1 item" else "$count items",
                        if (r.id in state.loggedIds) "in Finance" else null, if (r.imageFile.isNotBlank()) "photo" else null,
                    ).joinToString(" · "),
                    trailing = { Text(money(r.totalMinor), style = MaterialTheme.typography.titleMedium) },
                    onClick = { onOpen(r.id) }, onEdit = { onEdit(r.id) }, onDelete = { deletingId = r.id },
                )
            }
        }
    }

    if (showAdd) AlertDialog(
        onDismissRequest = { showAdd = false }, containerColor = AdColors.Surface2, modifier = Modifier.tagsAsIds(),
        title = { Text("Add a receipt") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("The photo is read on this phone. It is not sent anywhere.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { showAdd = false; onCapture() }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("receipt_add_camera")) { Text("Take a photo") }
                OutlinedButton(
                    onClick = { showAdd = false; pickLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("receipt_add_pick"),
                ) { Text("Pick a photo") }
                OutlinedButton(onClick = { showAdd = false; onReview("") }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("receipt_add_manual")) { Text("Enter manually") }
            }
        },
        confirmButton = { TextButton(onClick = { showAdd = false }, modifier = Modifier.testTag("dialog_cancel")) { Text("Cancel") } },
    )

    state.receipts.firstOrNull { it.id == deletingId }?.let { r ->
        ConfirmDialog(
            title = "Delete receipt?",
            text = deleteText(r.merchant, r.imageFile.isNotBlank(), r.id in state.loggedIds),
            onConfirm = { vm.delete(r.id); deletingId = null },
            onDismiss = { deletingId = null },
        )
    }
}

internal fun deleteText(merchant: String, hasPhoto: Boolean, logged: Boolean): String =
    "The receipt from \"$merchant\" and its items will be deleted." +
        (if (hasPhoto) " Its photo will be deleted from this phone." else "") +
        (if (logged) " The expense logged for it in Finance will be deleted too." else "")

/** Camera screen for photographing a receipt. */
@Composable
fun ReceiptCaptureScreen(onBack: () -> Unit, onCaptured: (tempName: String) -> Unit, onManual: () -> Unit) {
    val fileStore = LocalAppContainer.current.fileStore
    val outputDir = remember { fileStore.dir(FileStore.Area.TEMP) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    ScreenScaffold(title = "Photograph receipt", onBack = onBack) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                CameraPermissionGate("The camera is used to photograph the receipt. The photo stays on this phone.") {
                    CameraCaptureView(outputDir, Modifier.fillMaxSize(), onCaptured = { file -> onCaptured(file.name) }, onError = { error = it })
                }
            }
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(error ?: "Lay the receipt flat, fill the frame and avoid shadows.", color = if (error != null) AdColors.Bad else AdColors.TextDim)
                OutlinedButton(onClick = onManual, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Enter manually instead") }
            }
        }
    }
}

/** Loads [file] off the main thread, scaled down to [maxSide]. Null while loading or when it cannot be read. */
@Composable
internal fun rememberPhoto(file: File?, maxSide: Int): Bitmap? {
    val bitmap by produceState<Bitmap?>(null, file, maxSide) {
        value = if (file == null) null else withContext(Dispatchers.IO) { runCatching { Images.loadUpright(file, maxSide) }.getOrNull() }
    }
    return bitmap
}

/** Full-screen photo with pinch to zoom and drag to move. */
@Composable
internal fun PhotoViewer(file: File, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        var scale by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        val bitmap = rememberPhoto(file, 2000)
        Box(Modifier.fillMaxSize().background(AdColors.Black).systemBarsPadding().tagsAsIds()) {
            if (bitmap == null) {
                CenterMessage("Loading the photo…")
            } else {
                Image(
                    bitmap.asImageBitmap(), contentDescription = "Photo of the receipt", contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                scale = (scale * zoom).coerceIn(1f, 6f)
                                offset = if (scale == 1f) Offset.Zero else offset + pan
                            }
                        }
                        .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y },
                )
            }
            IconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).testTag("photo_close")) {
                Icon(Icons.Filled.Close, contentDescription = "Close photo", tint = AdColors.Text)
            }
        }
    }
}

/** Small tappable preview of the receipt photo. */
@Composable
internal fun PhotoThumbnail(file: File, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    val bitmap = rememberPhoto(file, 480)
    Box(modifier.background(AdColors.Surface2).clickable(onClickLabel = "Open photo full screen", onClick = onOpen), contentAlignment = Alignment.Center) {
        if (bitmap != null) Image(bitmap.asImageBitmap(), contentDescription = "Photo of the receipt. Tap to open full screen.", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Text("Photo", color = AdColors.TextDim)
    }
}
