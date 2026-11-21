package com.adone.app.feature.scanner.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ScreenScaffold
import kotlinx.coroutines.launch

/** In-app viewer for a saved scan: one page at a time, pinch or buttons to zoom, drag to pan. */
@Composable
internal fun ViewerScreen(vm: ScannerViewModel, snackbar: SnackbarHostState) {
    val state = vm.viewer
    BackHandler { vm.closeViewer() }
    if (state == null) {
        CenterMessage("Loading…")
        return
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Zoom is reset whenever another page is shown.
    var scale by remember(state.pageIndex) { mutableFloatStateOf(1f) }
    var offset by remember(state.pageIndex) { mutableStateOf(Offset.Zero) }

    ScreenScaffold(
        title = state.doc.title,
        onBack = { vm.closeViewer() },
        snackbar = snackbar,
        actions = {
            if (state.doc.textContent.isNotBlank()) {
                IconButton(onClick = { vm.showNotice(if (context.copyPlainText("Scanned text", state.doc.textContent)) "Text copied" else "Could not copy") }) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = "Copy recognised text")
                }
            }
            IconButton(onClick = { scope.launch { context.launchSafely(vm.shareIntent(state.doc), vm::showNotice) } }) {
                Icon(Icons.Filled.Share, contentDescription = "Share")
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Box(
                Modifier.weight(1f).fillMaxWidth().clipToBounds().background(AdColors.Surface1)
                    .pointerInput(state.pageIndex) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val next = (scale * zoom).coerceIn(1f, 6f)
                            scale = next
                            offset = clampOffset(offset + pan, next, size.width.toFloat(), size.height.toFloat())
                        }
                    }
                    .pointerInput(state.pageIndex) {
                        detectTapGestures(onDoubleTap = {
                            if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f
                        })
                    },
                contentAlignment = Alignment.Center,
            ) {
                val bitmap: Bitmap? = state.bitmap
                when {
                    state.failed && bitmap == null -> Text(
                        "This file could not be opened. It may have been damaged.",
                        color = AdColors.TextDim, textAlign = TextAlign.Center, modifier = Modifier.padding(32.dp),
                    )
                    bitmap != null -> Image(
                        remember(bitmap) { bitmap.asImageBitmap() },
                        contentDescription = if (state.isPdf) "Page ${state.pageIndex + 1} of ${state.pageCount}" else "Scanned image",
                        modifier = Modifier.fillMaxSize().graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y),
                        contentScale = ContentScale.Fit,
                    )
                }
                if (state.loading) CircularProgressIndicator(color = AdColors.Blue)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { scale = (scale / 1.5f).coerceAtLeast(1f); offset = if (scale == 1f) Offset.Zero else offset }, enabled = scale > 1f) {
                    Icon(Icons.Filled.ZoomOut, contentDescription = "Zoom out")
                }
                IconButton(onClick = { scale = (scale * 1.5f).coerceAtMost(6f) }, enabled = scale < 6f) {
                    Icon(Icons.Filled.ZoomIn, contentDescription = "Zoom in")
                }
                Text(
                    if (state.isPdf) "Page ${state.pageIndex + 1} of ${state.pageCount}" else docSubtitle(state.doc),
                    style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim, textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
                )
                if (state.isPdf) {
                    IconButton(onClick = { vm.showViewerPage(state.pageIndex - 1) }, enabled = state.pageIndex > 0) {
                        Icon(Icons.Filled.ChevronLeft, contentDescription = "Previous page")
                    }
                    IconButton(onClick = { vm.showViewerPage(state.pageIndex + 1) }, enabled = state.pageIndex < state.pageCount - 1) {
                        Icon(Icons.Filled.ChevronRight, contentDescription = "Next page")
                    }
                }
            }
        }
    }
}

/** Keeps a zoomed page from being dragged completely out of view. */
private fun clampOffset(offset: Offset, scale: Float, width: Float, height: Float): Offset {
    val maxX = width * (scale - 1f) / 2f
    val maxY = height * (scale - 1f) / 2f
    return Offset(offset.x.coerceIn(-maxX, maxX), offset.y.coerceIn(-maxY, maxY))
}
