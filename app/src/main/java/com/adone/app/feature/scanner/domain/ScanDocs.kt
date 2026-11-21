package com.adone.app.feature.scanner.domain

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class ScanOutput(val label: String) { PDF("PDF"), JPEG("JPEG images"), BOTH("PDF and JPEGs") }
enum class PageSize(val label: String) { A4("A4"), FIT("Fit to image") }

/** Placement of an image on a PDF page, in points with the origin at the bottom-left. */
data class Placement(val pageWidth: Float, val pageHeight: Float, val x: Float, val y: Float, val width: Float, val height: Float)

object ScanDocs {
    const val MAX_TITLE = 80
    const val A4_WIDTH = 595.28f
    const val A4_HEIGHT = 841.89f
    private const val MARGIN = 18f
    val QUALITIES = listOf(60, 75, 85, 95)

    fun defaultTitle(now: LocalDateTime): String = "Scan " + now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm", Locale.ROOT))

    fun titleError(title: String): String? = when {
        title.isBlank() -> "Title is required"
        title.trim().length > MAX_TITLE -> "Title must be at most $MAX_TITLE characters"
        else -> null
    }

    fun qualityLabel(q: Int): String = when {
        q <= 60 -> "Small file"
        q <= 75 -> "Balanced"
        q <= 85 -> "High"
        else -> "Best"
    }

    /** File name offered when exporting: the title without characters that file systems reject. */
    fun exportName(title: String, extension: String): String {
        val base = title.trim().replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), "_").trim('.', ' ').take(MAX_TITLE).ifBlank { "Scan" }
        return "$base.$extension"
    }

    /**
     * Where an [imgW]×[imgH] image goes on its page. A4 turns landscape for wide images and centres the image
     * inside a small margin; FIT makes the page exactly the image's shape (long side = A4's long side).
     */
    fun place(imgW: Int, imgH: Int, size: PageSize): Placement {
        require(imgW > 0 && imgH > 0)
        val landscape = imgW > imgH
        if (size == PageSize.FIT) {
            val scale = A4_HEIGHT / maxOf(imgW, imgH)
            return Placement(imgW * scale, imgH * scale, 0f, 0f, imgW * scale, imgH * scale)
        }
        val pw = if (landscape) A4_HEIGHT else A4_WIDTH
        val ph = if (landscape) A4_WIDTH else A4_HEIGHT
        val scale = minOf((pw - 2 * MARGIN) / imgW, (ph - 2 * MARGIN) / imgH)
        val w = imgW * scale
        val h = imgH * scale
        return Placement(pw, ph, (pw - w) / 2f, (ph - h) / 2f, w, h)
    }

    fun formatSize(bytes: Long): String = when {
        bytes < 0 -> "0 B"
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0)
        bytes < 1024L * 1024 * 1024 -> String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024))
        else -> String.format(Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024 * 1024))
    }

    fun pagesLabel(count: Int): String = if (count == 1) "1 page" else "$count pages"

    /** Case-insensitive search: every word of [query] must appear in the title or the recognised text. */
    fun <T> search(items: List<T>, query: String, titleOf: (T) -> String, textOf: (T) -> String): List<T> {
        val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return items
        return items.filter { item ->
            val hay = titleOf(item).lowercase() + "\n" + textOf(item).lowercase()
            words.all { hay.contains(it) }
        }
    }

    /** Moves the element at [from] to [to]; out-of-range requests return the list unchanged. */
    fun <T> move(list: List<T>, from: Int, to: Int): List<T> {
        if (from !in list.indices || to !in list.indices || from == to) return list
        val out = list.toMutableList()
        out.add(to, out.removeAt(from))
        return out
    }

    /** Joins per-page text for search and copy; blank pages are skipped. */
    fun joinPageText(pages: List<String>): String =
        pages.mapIndexedNotNull { i, t -> t.trim().takeIf { it.isNotEmpty() }?.let { if (pages.size > 1) "— Page ${i + 1} —\n$it" else it } }
            .joinToString("\n\n")
}
