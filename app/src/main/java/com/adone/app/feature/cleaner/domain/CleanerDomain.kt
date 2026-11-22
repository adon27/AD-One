package com.adone.app.feature.cleaner.domain

import java.util.Locale

/**
 * Pure rules of the Storage Cleaner: what may never be touched, what counts as junk, what is large or old.
 * No Android classes here, so every rule is unit tested on the JVM. Written from scratch from how Android's
 * shared storage is laid out; no third-party cleaner lists or databases are used.
 *
 * Paths handed to these rules are RELATIVE to the scanned root ("Download/a.zip"), with either separator.
 */

/** A regular file seen by the scan. [modified] is epoch milliseconds. */
data class FileEntry(val path: String, val size: Long, val modified: Long) {
    val name: String get() = path.substring(maxOf(path.lastIndexOf('/'), path.lastIndexOf('\\')) + 1)
}

object ByteSizes {
    private val UNITS = arrayOf("KB", "MB", "GB", "TB")

    /** "0 B", "812 B", "14 KB", "1.2 GB". Binary units (1 KB = 1024 B), which is what Android's own storage screens count in. */
    fun format(bytes: Long): String {
        val b = bytes.coerceAtLeast(0L)
        if (b < 1024L) return "$b B"
        var v = b / 1024.0
        var i = 0
        while (v >= 1024.0 && i < UNITS.lastIndex) { v /= 1024.0; i++ }
        var shown = round(v, i)
        // 1023.99 KB would print as "1024 KB": move it to the next unit instead.
        if (shown >= 1024.0 && i < UNITS.lastIndex) { v /= 1024.0; i++; shown = round(v, i) }
        val text = if (shown == Math.floor(shown)) String.format(Locale.US, "%.0f", shown) else String.format(Locale.US, "%.1f", shown)
        return "$text ${UNITS[i]}"
    }

    /** Whole kilobytes; one decimal from megabytes up while the number is below 100. */
    private fun round(v: Double, unit: Int): Double = if (unit == 0 || v >= 100.0) Math.round(v).toDouble() else Math.round(v * 10.0) / 10.0

    /** "1 file", "23 files". */
    fun count(n: Int, noun: String = "file"): String = if (n == 1) "1 $noun" else "$n ${noun}s"

    /** The label of the final delete button: "Delete 23 files, 1.2 GB". */
    fun deleteLabel(n: Int, bytes: Long, noun: String = "file"): String = "Delete ${count(n, noun)}, ${format(bytes)}"
}

enum class FileKind(val label: String) {
    IMAGES("Images"), VIDEO("Video"), AUDIO("Audio"), DOCUMENTS("Documents"), ARCHIVES("Archives"), APKS("APKs"), OTHER("Other");

    companion object {
        private val IMAGE = setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "dng", "raw", "svg", "tif", "tiff", "avif")
        private val VIDEO_EXT = setOf("mp4", "mkv", "mov", "avi", "webm", "3gp", "m4v", "ts", "flv", "wmv", "mpg", "mpeg")
        private val AUDIO_EXT = setOf("mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "amr", "wma", "mid", "midi")
        private val DOC = setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "rtf", "odt", "ods", "odp", "csv", "epub", "md", "html", "htm", "json", "xml")
        private val ARCHIVE = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "tgz", "iso", "zst")
        private val APK = setOf("apk", "apks", "xapk", "apkm")

        fun of(name: String): FileKind = when (extension(name)) {
            in IMAGE -> IMAGES
            in VIDEO_EXT -> VIDEO
            in AUDIO_EXT -> AUDIO
            in DOC -> DOCUMENTS
            in ARCHIVE -> ARCHIVES
            in APK -> APKS
            else -> OTHER
        }

        /** Lower-case extension without the dot; "" when there is none (a leading dot is a hidden name, not an extension). */
        fun extension(name: String): String {
            val dot = name.lastIndexOf('.')
            return if (dot <= 0 || dot == name.length - 1) "" else name.substring(dot + 1).lowercase(Locale.ROOT)
        }
    }
}

enum class PathLevel {
    /** May be offered, pre-selected and deleted. */
    OPEN,

    /** The user's own photos and documents: may be shown and deleted on request, never pre-selected, never junk. */
    CAUTION,

    /** Never offered and never deleted, whatever asks for it. */
    PROTECTED,
}

data class PathRule(val level: PathLevel, val reason: String = "")

/**
 * The hard-coded list of what the cleaner refuses to delete. It is checked when the scan collects candidates
 * and again, on the canonical path, immediately before each delete.
 */
object ProtectedPaths {
    private val OPEN = PathRule(PathLevel.OPEN)
    private val KEEP_FOLDERS = setOf("dcim", "pictures", "documents")
    private val SECRET_EXTENSIONS = setOf("kdbx", "kdb", "key", "pem", "p12", "pfx", "jks", "keystore", "gpg", "asc", "ppk")
    private val SECRET_NAMES = setOf("wallet.dat", "id_rsa", "id_dsa", "id_ecdsa", "id_ed25519")

    /** Hidden names the junk rules are allowed to reach. Everything else that starts with a dot stays untouched. */
    const val THUMBNAILS = ".thumbnails"
    const val TRASHED_PREFIX = ".trashed-"
    const val DS_STORE = ".ds_store"

    /**
     * Splits a relative path into its segments with "." and ".." resolved. Null when it climbs above the root
     * ("../x", "a/../../x") or contains a NUL, so a traversal can never be judged by its harmless-looking prefix.
     */
    fun segments(relative: String): List<String>? {
        if (relative.indexOf('\u0000') >= 0) return null
        val out = ArrayList<String>()
        for (raw in relative.replace('\\', '/').split('/')) {
            when (raw) {
                "", "." -> Unit
                ".." -> if (out.isEmpty()) return null else out.removeAt(out.size - 1)
                else -> out.add(raw)
            }
        }
        return out
    }

    /** True when the text has "." or ".." segments: such a path is never deleted, even if it resolves somewhere allowed. */
    fun hasDotSegments(relative: String): Boolean = relative.replace('\\', '/').split('/').any { it == "." || it == ".." }

    /**
     * [path] relative to [root], or null when it is not inside it. Purely textual: both must already be
     * absolute and canonical (the caller canonicalises), and "/sdcardX" is not inside "/sdcard".
     */
    fun relative(root: String, path: String): String? {
        val r = root.replace('\\', '/').trimEnd('/')
        val p = path.replace('\\', '/')
        if (p.length == r.length) return if (p.equals(r, ignoreCase = false)) "" else null
        if (p.length < r.length + 1 || !p.startsWith(r) || p[r.length] != '/') return null
        return p.substring(r.length + 1)
    }

    fun check(relative: String, isDirectory: Boolean = false): PathRule {
        val segs = segments(relative) ?: return PathRule(PathLevel.PROTECTED, "It is outside the scanned storage")
        if (segs.isEmpty()) return PathRule(PathLevel.PROTECTED, "It is the storage itself")
        val lower = segs.map { it.lowercase(Locale.ROOT) }
        if (lower[0] == "android") return PathRule(PathLevel.PROTECTED, "The Android folder belongs to the system and to other apps")
        if (segs.size == 1 && isDirectory) return PathRule(PathLevel.PROTECTED, "Top-level folders are left in place")

        val inThumbnails = lower.dropLast(if (isDirectory) 0 else 1).contains(THUMBNAILS)
        for (i in lower.indices) {
            val s = lower[i]
            if (!s.startsWith(".")) continue
            val isFolder = i < lower.size - 1 || isDirectory
            if (isFolder) {
                if (s != THUMBNAILS) return PathRule(PathLevel.PROTECTED, "It is in a hidden folder that an app may depend on")
            } else {
                if (s == ".nomedia") return PathRule(PathLevel.PROTECTED, "It tells the gallery to skip this folder")
                if (!(inThumbnails || s.startsWith(TRASHED_PREFIX) || s == DS_STORE)) return PathRule(PathLevel.PROTECTED, "It is a hidden file that an app may depend on")
            }
        }

        if (!isDirectory) {
            val name = lower.last()
            val ext = FileKind.extension(name)
            if (ext == "adone") return PathRule(PathLevel.PROTECTED, "It is an AD ONE backup")
            if (ext in SECRET_EXTENSIONS || name in SECRET_NAMES) return PathRule(PathLevel.PROTECTED, "It looks like a key, password or wallet file")
        }
        if (lower[0] in KEEP_FOLDERS) return PathRule(PathLevel.CAUTION, "It is in ${segs[0]}")
        return OPEN
    }

    fun isProtected(relative: String, isDirectory: Boolean = false): Boolean = check(relative, isDirectory).level == PathLevel.PROTECTED
}

enum class JunkKind(val label: String, val reason: String, val preselect: Boolean = true) {
    EMPTY_FILE("Empty files", "Empty file (0 bytes)"),
    EMPTY_FOLDER("Empty folders", "Empty folder"),
    TEMP_FILE("Temporary files", "Temporary file left behind by an app"),
    LOG_FILE("Log files", "Log file"),
    // An app's ".bak" is disposable, but a person may also name their own safety copy that way: listed, not ticked.
    BACKUP_FILE("Old .bak copies", "Automatic backup copy (.bak)", preselect = false),
    PARTIAL_DOWNLOAD("Unfinished downloads", "Download that never finished"),
    THUMBNAIL("Thumbnail cache", "Thumbnail cache; rebuilt when needed"),
    EXPIRED_TRASH("Expired trash", "Trashed item past its expiry date"),
    SYSTEM_LEFTOVER("Computer leftovers", "Leftover from a computer (thumbs.db / .DS_Store)"),
    LOST_DIR("LOST.DIR", "Recovered fragment in LOST.DIR"),
    INSTALLED_APK("Installers already installed", "Installer of an app that is already installed"),
}

/** [entry] is the file or the empty folder; [detail] adds specifics (for example the installed version). */
data class JunkItem(val entry: FileEntry, val kind: JunkKind, val isDirectory: Boolean = false, val detail: String = "") {
    val reason: String get() = if (detail.isBlank()) kind.reason else "${kind.reason} · $detail"
}

object JunkRules {
    /** Temporary, unfinished and empty files younger than this may still be in use by whatever is writing them. */
    const val SETTLE_MILLIS = 24L * 60 * 60 * 1000

    private val TEMP = setOf("tmp", "temp")
    private val PARTIAL = setOf("crdownload", "part")

    /**
     * Why the file is junk, or null when it is not. Only files the protected list leaves fully open are
     * considered: nothing under DCIM, Pictures or Documents is ever junk.
     */
    fun classifyFile(relative: String, size: Long, modified: Long, now: Long): JunkKind? {
        if (ProtectedPaths.check(relative).level != PathLevel.OPEN) return null
        val segs = ProtectedPaths.segments(relative)?.map { it.lowercase(Locale.ROOT) } ?: return null
        val name = segs.lastOrNull() ?: return null
        val settled = now - modified >= SETTLE_MILLIS
        val ext = FileKind.extension(name)
        return when {
            name == "thumbs.db" || name == ProtectedPaths.DS_STORE -> JunkKind.SYSTEM_LEFTOVER
            name.startsWith(ProtectedPaths.TRASHED_PREFIX) -> {
                val expiry = trashedExpiry(name)
                if (expiry != null && expiry < now) JunkKind.EXPIRED_TRASH else null
            }
            segs.dropLast(1).contains(ProtectedPaths.THUMBNAILS) -> JunkKind.THUMBNAIL
            segs.size > 1 && segs[0] == "lost.dir" -> JunkKind.LOST_DIR
            ext in TEMP -> if (settled) JunkKind.TEMP_FILE else null
            ext in PARTIAL -> if (settled) JunkKind.PARTIAL_DOWNLOAD else null
            ext == "log" -> JunkKind.LOG_FILE
            ext == "bak" -> JunkKind.BACKUP_FILE
            size == 0L -> if (settled) JunkKind.EMPTY_FILE else null
            else -> null
        }
    }

    /** An empty folder is junk only below the top level and outside everything protected or cautious. */
    fun classifyEmptyFolder(relative: String): JunkKind? {
        val segs = ProtectedPaths.segments(relative) ?: return null
        if (segs.size < 2) return null
        return if (ProtectedPaths.check(relative, isDirectory = true).level == PathLevel.OPEN) JunkKind.EMPTY_FOLDER else null
    }

    /**
     * Android's media store renames a trashed file to ".trashed-<expiry in epoch seconds>-<original name>".
     * Returns the expiry in milliseconds, or null when the name does not follow that form.
     */
    fun trashedExpiry(name: String): Long? {
        val lower = name.lowercase(Locale.ROOT)
        if (!lower.startsWith(ProtectedPaths.TRASHED_PREFIX)) return null
        val rest = lower.substring(ProtectedPaths.TRASHED_PREFIX.length)
        val dash = rest.indexOf('-')
        if (dash <= 0 || dash > 12) return null
        val seconds = rest.substring(0, dash).toLongOrNull() ?: return null
        return if (seconds <= 0) null else seconds * 1000L
    }

    /** An installer is redundant only when that app is installed at the same or a newer version. */
    fun apkRedundant(archiveVersion: Long, installedVersion: Long?): Boolean = installedVersion != null && installedVersion >= archiveVersion

    fun defaultSelection(items: List<JunkItem>): Set<String> = items.filter { it.kind.preselect }.mapTo(HashSet()) { it.entry.path }
}

object LargeOld {
    val THRESHOLDS_MB = listOf(10, 50, 100, 500)
    const val DEFAULT_THRESHOLD_MB = 50
    const val MB = 1024L * 1024L

    /** "Not modified for more than 6 months". */
    const val OLD_DAYS = 183
    const val OLD_MILLIS = OLD_DAYS * 24L * 60 * 60 * 1000

    fun isDownloadPath(relative: String): Boolean {
        val first = ProtectedPaths.segments(relative)?.firstOrNull()?.lowercase(Locale.ROOT) ?: return false
        return first == "download" || first == "downloads"
    }

    fun isOldDownload(relative: String, modified: Long, now: Long): Boolean =
        isDownloadPath(relative) && modified > 0 && now - modified > OLD_MILLIS

    /** Files of at least [thresholdMb] megabytes, largest first. */
    fun large(files: List<FileEntry>, thresholdMb: Int): List<FileEntry> {
        val min = thresholdMb.coerceAtLeast(0) * MB
        return files.filter { it.size >= min }.sortedWith(compareByDescending<FileEntry> { it.size }.thenBy { it.path })
    }

    fun totalSize(files: Collection<FileEntry>, selected: Set<String>): Long = files.sumOf { if (it.path in selected) it.size else 0L }
}

/** Keeps the [capacity] largest items offered to it (by [weight]); memory stays bounded however many are offered. */
class TopN<T : Any>(private val capacity: Int, private val weight: (T) -> Long) {
    private val heap = java.util.PriorityQueue<T>(11) { a, b -> weight(a).compareTo(weight(b)) }

    /** Number of items that were offered and then dropped because larger ones took their place. */
    var dropped: Long = 0
        private set
    var droppedWeight: Long = 0
        private set

    fun offer(item: T) {
        if (capacity <= 0) { dropped++; droppedWeight += weight(item); return }
        val smallest = heap.peek()
        if (heap.size < capacity || smallest == null) { heap.add(item); return }
        if (weight(item) > weight(smallest)) {
            heap.poll(); heap.add(item)
            dropped++; droppedWeight += weight(smallest)
        } else {
            dropped++; droppedWeight += weight(item)
        }
    }

    /** Largest first. */
    fun toSortedList(): List<T> = heap.sortedByDescending(weight)
}
