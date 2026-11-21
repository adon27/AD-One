package com.adone.app.core.ocr

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** One recognised line of text with its position on the page (pixels of the source image). */
data class OcrLine(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val centerY: Int get() = (top + bottom) / 2
    val height: Int get() = bottom - top
}

data class OcrResult(val lines: List<OcrLine>) {
    val text: String get() = lines.joinToString("\n") { it.text }
}

/**
 * On-device text recognition (ML Kit, bundled Latin model). The image never leaves the phone and no
 * network or Google Play services call is made. This is the only machine-learning component in AD ONE;
 * everything built on top of it (receipt parsing etc.) is plain deterministic code.
 */
object TextReader {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    /** Returns recognised lines sorted top-to-bottom, or an empty result when nothing was read. */
    suspend fun read(bitmap: Bitmap): OcrResult = suspendCancellableCoroutine { cont ->
        try {
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { result ->
                    val lines = result.textBlocks.flatMap { it.lines }.mapNotNull { line ->
                        val box = line.boundingBox ?: return@mapNotNull null
                        OcrLine(line.text, box.left, box.top, box.right, box.bottom)
                    }.sortedWith(compareBy({ it.top }, { it.left }))
                    if (cont.isActive) cont.resume(OcrResult(lines))
                }
                .addOnFailureListener { if (cont.isActive) cont.resume(OcrResult(emptyList())) }
        } catch (e: Exception) {
            if (cont.isActive) cont.resume(OcrResult(emptyList()))
        }
    }

    /**
     * Groups lines that sit on the same printed row (similar vertical centre) and joins them left to right.
     * Receipts print "item ... price" on one row, which the recogniser often returns as two separate lines.
     */
    fun rows(result: OcrResult): List<String> = groupRows(result.lines).map { row -> row.joinToString("   ") { it.text } }

    /** Pure grouping logic, unit tested. */
    fun groupRows(lines: List<OcrLine>): List<List<OcrLine>> {
        val rows = ArrayList<MutableList<OcrLine>>()
        for (line in lines.sortedBy { it.centerY }) {
            val row = rows.lastOrNull()
            val ref = row?.first()
            if (ref != null && kotlin.math.abs(line.centerY - ref.centerY) <= maxOf(ref.height, line.height) * 0.6) row.add(line)
            else rows.add(mutableListOf(line))
        }
        rows.forEach { r -> r.sortBy { it.left } }
        return rows
    }
}
