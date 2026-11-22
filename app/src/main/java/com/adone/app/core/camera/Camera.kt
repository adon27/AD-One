package com.adone.app.core.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.adone.app.core.ui.AdColors
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import java.io.File
import java.util.concurrent.Executors

fun hasCameraPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

/**
 * Shows [content] once the camera permission is granted. Asks for it when first shown and explains
 * what to do when it was denied. Never crashes on devices without a camera.
 */
@Composable
fun CameraPermissionGate(rationale: String, content: @Composable () -> Unit) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(hasCameraPermission(context)) }
    var asked by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it; asked = true }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }
    if (granted) {
        content()
    } else {
        Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center) {
            Icon(Icons.Filled.CameraAlt, contentDescription = null, tint = AdColors.BlueDim, modifier = Modifier.size(56.dp))
            Spacer(Modifier.height(12.dp))
            Text("Camera access needed", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(rationale, color = AdColors.TextDim, textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }, modifier = Modifier.testTag("camera_permission")) {
                Text(if (asked) "Try again" else "Allow camera")
            }
            if (asked) {
                Spacer(Modifier.height(8.dp))
                Text("If nothing happens, allow the camera for AD ONE in Android Settings → Apps.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
            }
        }
    }
}

/** QR / barcode decoding with ZXing (pure Java, on-device, no Google Play services). */
object QrDecoder {
    private fun reader(qrOnly: Boolean) = MultiFormatReader().apply {
        setHints(
            mapOf(
                DecodeHintType.POSSIBLE_FORMATS to (if (qrOnly) listOf(BarcodeFormat.QR_CODE) else listOf(
                    BarcodeFormat.QR_CODE, BarcodeFormat.AZTEC, BarcodeFormat.DATA_MATRIX, BarcodeFormat.PDF_417,
                    BarcodeFormat.EAN_13, BarcodeFormat.EAN_8, BarcodeFormat.CODE_128, BarcodeFormat.CODE_39, BarcodeFormat.UPC_A,
                )),
                DecodeHintType.TRY_HARDER to true,
                DecodeHintType.CHARACTER_SET to "UTF-8",
            )
        )
    }

    /** Decodes a camera frame (Y plane of YUV_420_888). Returns null when no code is visible. */
    fun decodeFrame(image: ImageProxy, qrOnly: Boolean = true): String? {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val width = image.width
        val height = image.height
        // Copy the luminance plane row by row (rowStride may be larger than width).
        val data = ByteArray(width * height)
        val row = ByteArray(rowStride)
        buffer.rewind()
        for (y in 0 until height) {
            val len = minOf(rowStride, buffer.remaining())
            buffer.get(row, 0, len)
            System.arraycopy(row, 0, data, y * width, width)
        }
        val source = PlanarYUVLuminanceSource(data, width, height, 0, 0, width, height, false)
        val r = reader(qrOnly)
        return try {
            r.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
        } catch (e: NotFoundException) {
            try { r.decodeWithState(BinaryBitmap(HybridBinarizer(source.invert()))).text } catch (e2: NotFoundException) { null }
        } catch (e: Exception) {
            null
        }
    }

    /** Decodes a still image (for "pick from gallery"). */
    /**
     * Decodes a still image (for "pick from gallery"): screenshots, saved QR images, photos of stickers.
     * Handles dark-mode (inverted) codes, coloured and stylised codes, transparent backgrounds, and a code that
     * is only a small part of the picture. See [QrImageDecoder]. Call off the main thread.
     */
    fun decodeBitmap(bitmap: Bitmap, qrOnly: Boolean = true): String? {
        val longSide = maxOf(bitmap.width, bitmap.height)
        val scaled = if (longSide > 2400) {
            val f = 2400f / longSide
            Bitmap.createScaledBitmap(bitmap, (bitmap.width * f).toInt().coerceAtLeast(1), (bitmap.height * f).toInt().coerceAtLeast(1), true)
        } else bitmap
        return try {
            val pixels = IntArray(scaled.width * scaled.height)
            scaled.getPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
            QrImageDecoder.decode(pixels, scaled.width, scaled.height, qrOnly)
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }
}

/**
 * Live camera preview that reports the first QR code it sees. [onResult] is called once; the caller
 * should then leave this composable (it keeps scanning otherwise only after [onResult] returns false).
 */
@Composable
fun QrScannerView(modifier: Modifier = Modifier, qrOnly: Boolean = true, onResult: (String) -> Boolean) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    var torch by remember { mutableStateOf(false) }
    var camera by remember { mutableStateOf<androidx.camera.core.Camera?>(null) }
    var handled by remember { mutableStateOf(false) }
    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }

    DisposableEffect(lifecycleOwner) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        val mainExecutor = ContextCompat.getMainExecutor(context)
        providerFuture.addListener({
            val provider = runCatching { providerFuture.get() }.getOrNull() ?: return@addListener
            val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            analysis.setAnalyzer(executor) { image ->
                try {
                    if (!handled) {
                        val text = QrDecoder.decodeFrame(image, qrOnly)
                        if (text != null) mainExecutor.execute { if (!handled) handled = onResult(text) }
                    }
                } finally {
                    image.close()
                }
            }
            runCatching {
                provider.unbindAll()
                camera = provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            }
        }, mainExecutor)
        onDispose {
            runCatching { providerFuture.get().unbindAll() }
            executor.shutdown()
        }
    }
    LaunchedEffect(torch, camera) { camera?.cameraControl?.enableTorch(torch) }

    Box(modifier.background(AdColors.Black)) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
        IconButton(onClick = { torch = !torch }, modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)) {
            Icon(if (torch) Icons.Filled.FlashOn else Icons.Filled.FlashOff, contentDescription = if (torch) "Turn torch off" else "Turn torch on", tint = AdColors.Text)
        }
    }
}

/**
 * Live camera preview with a shutter button. Calls [onCaptured] with a JPEG file (already upright) in
 * [outputDir], or [onError] with a readable message.
 */
@Composable
fun CameraCaptureView(outputDir: File, modifier: Modifier = Modifier, onCaptured: (File) -> Unit, onError: (String) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val imageCapture = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build() }
    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FIT_CENTER } }
    var busy by remember { mutableStateOf(false) }
    var torch by remember { mutableStateOf(false) }
    var camera by remember { mutableStateOf<androidx.camera.core.Camera?>(null) }

    DisposableEffect(lifecycleOwner) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            val provider = runCatching { providerFuture.get() }.getOrNull() ?: return@addListener
            val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
            runCatching {
                provider.unbindAll()
                camera = provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture)
            }.onFailure { onError("The camera could not be started.") }
        }, ContextCompat.getMainExecutor(context))
        onDispose { runCatching { providerFuture.get().unbindAll() } }
    }
    LaunchedEffect(torch, camera) { camera?.cameraControl?.enableTorch(torch) }

    Box(modifier.background(AdColors.Black)) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
        IconButton(onClick = { torch = !torch }, modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)) {
            Icon(if (torch) Icons.Filled.FlashOn else Icons.Filled.FlashOff, contentDescription = if (torch) "Turn torch off" else "Turn torch on", tint = AdColors.Text)
        }
        FilledIconButton(
            onClick = {
                if (busy) return@FilledIconButton
                busy = true
                outputDir.mkdirs()
                val file = File(outputDir, "capture-${System.currentTimeMillis()}.jpg")
                imageCapture.takePicture(
                    ImageCapture.OutputFileOptions.Builder(file).build(),
                    ContextCompat.getMainExecutor(context),
                    object : ImageCapture.OnImageSavedCallback {
                        override fun onImageSaved(output: ImageCapture.OutputFileResults) { busy = false; onCaptured(file) }
                        override fun onError(e: ImageCaptureException) { busy = false; file.delete(); onError("The photo could not be taken.") }
                    },
                )
            },
            enabled = !busy,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = AdColors.Blue, contentColor = AdColors.Black),
            modifier = Modifier.align(Alignment.BottomCenter).padding(24.dp).size(72.dp).testTag("camera_shutter"),
        ) { Icon(Icons.Filled.CameraAlt, contentDescription = "Take photo", modifier = Modifier.size(32.dp)) }
    }
}

/** Image loading helpers shared by the scanner, receipts, wallet and image tools. */
object Images {
    /** Decodes [file] scaled down so its longest side is at most [maxSide], with EXIF rotation applied. */
    fun loadUpright(file: File, maxSide: Int = 2400): Bitmap? = try {
        loadUprightUnsafe(file, maxSide)
    } catch (t: Throwable) {
        // A corrupt or enormous picture (out of memory included) is "cannot be opened", never a crash.
        null
    }

    private fun loadUprightUnsafe(file: File, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val degrees = runCatching {
            when (ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)
        return if (degrees == 0f) bitmap
        else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees) }, true)
    }

    /** Copies a picked content URI into [target]. Returns false when it cannot be read. */
    fun copyUriTo(context: Context, uri: android.net.Uri, target: File, maxBytes: Long = 50L * 1024 * 1024): Boolean = try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) throw java.io.IOException("File is too large")
                    out.write(buf, 0, n)
                }
            }
            true
        } ?: false
    } catch (t: Throwable) {
        target.delete()
        false
    }

    fun saveJpeg(bitmap: Bitmap, target: File, quality: Int = 90) {
        target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(1, 100), it) }
    }
}
