package com.adone.app.feature.cleaner.domain

/**
 * One folder of the scanned tree. Only the largest files and sub-folders are kept as objects; everything
 * else is folded into the "other" counters, so the sizes stay exact while memory stays bounded.
 *
 * Mutable on purpose: after a delete the sizes are corrected in place ([StorageTree]) instead of rescanning.
 * It is only ever changed on the main thread.
 */
class FolderNode(val path: String, val name: String, val depth: Int, val modified: Long = 0L) {
    /** Bytes of everything below this folder. */
    var size: Long = 0
    /** Regular files below this folder, at any depth. */
    var fileCount: Long = 0
    /** Sub-folders kept as nodes, largest first when the scan finished. */
    var folders: MutableList<FolderNode> = ArrayList(0)
    /** Largest files directly in this folder, largest first. */
    var files: MutableList<FileEntry> = ArrayList(0)
    /** Files directly in this folder that are not in [files]. */
    var otherFileCount: Long = 0
    var otherFileSize: Long = 0
    /** Sub-folders that were folded away (too many, or the tree grew past its node budget). */
    var otherFolderCount: Int = 0
    var otherFolderSize: Long = 0
    /** Android would not list this folder (or it is one of the folders no app can read). */
    var unreadable: Boolean = false
    /** The scan stopped going deeper here (depth cap). */
    var truncated: Boolean = false
    /** Nodes in this subtree including this one; used for the node budget. */
    var retained: Int = 1
}

/** Caps that keep a scan of any tree within a fixed amount of memory. */
data class ScanLimits(
    val maxDepth: Int = 40,
    val filesPerFolder: Int = 100,
    val foldersPerFolder: Int = 300,
    val maxNodes: Int = 50_000,
    val largeMinBytes: Long = 10L * LargeOld.MB,
    val maxLarge: Int = 3_000,
    val maxOldDownloads: Int = 5_000,
    val maxJunk: Int = 20_000,
    val maxApks: Int = 300,
    val maxDuplicateCandidates: Int = 60_000,
)

data class ScanProgress(val files: Long, val folders: Long, val bytes: Long, val current: String)

data class ScanResult(
    val rootPath: String,
    val tree: FolderNode,
    val kinds: Map<FileKind, Long>,
    val totalFiles: Long,
    val totalFolders: Long,
    val totalBytes: Long,
    /** Unprotected files of at least [ScanLimits.largeMinBytes], largest first. */
    val large: List<FileEntry>,
    /** Unprotected files in Download not modified for six months, largest first. */
    val oldDownloads: List<FileEntry>,
    val junk: List<JunkItem>,
    /** Installer files that still need to be compared with the installed apps (the scan itself has no package manager). */
    val apks: List<FileEntry>,
    /** Unprotected files of at least 1 KB, the input of the duplicate search. */
    val duplicateCandidates: List<FileEntry>,
    /** Junk items found beyond [ScanLimits.maxJunk]; they are not listed. */
    val junkOverflow: Long = 0,
    /** Files left out of the duplicate search because there were more than [ScanLimits.maxDuplicateCandidates]. */
    val duplicateOverflow: Long = 0,
    val unreadableFolders: Int = 0,
    val skippedLinks: Int = 0,
    val depthCapped: Int = 0,
    val finishedAt: Long = 0,
) {
    val junkBytes: Long get() = junk.sumOf { it.entry.size }

    /**
     * The result with deleted items taken out of every list. The tree is corrected in place and [kinds]
     * is reduced, so the screens show the new sizes without a rescan.
     */
    fun afterDeletion(deleted: List<DeleteRequest>): ScanResult {
        if (deleted.isEmpty()) return this
        val gone = deleted.mapTo(HashSet()) { it.path }
        val newKinds = HashMap(kinds)
        var bytes = 0L
        var files = 0L
        var folders = 0L
        for (d in deleted) {
            if (d.isDirectory) {
                StorageTree.removeEmptyFolder(tree, rootPath, d.path); folders++
            } else {
                StorageTree.removeFile(tree, rootPath, d.path, d.size)
                val kind = FileKind.of(FileEntry(d.path, d.size, d.modified).name)
                newKinds[kind] = ((newKinds[kind] ?: 0L) - d.size).coerceAtLeast(0L)
                bytes += d.size; files++
            }
        }
        return copy(
            kinds = newKinds,
            totalFiles = (totalFiles - files).coerceAtLeast(0L),
            totalFolders = (totalFolders - folders).coerceAtLeast(0L),
            totalBytes = (totalBytes - bytes).coerceAtLeast(0L),
            large = large.filter { it.path !in gone },
            oldDownloads = oldDownloads.filter { it.path !in gone },
            junk = junk.filter { it.entry.path !in gone },
            apks = apks.filter { it.path !in gone },
            duplicateCandidates = duplicateCandidates.filter { it.path !in gone },
        )
    }
}

/** In-place corrections of the scanned tree after something was deleted. */
object StorageTree {
    private fun segments(rootPath: String, path: String): List<String>? =
        ProtectedPaths.relative(rootPath, path)?.let { ProtectedPaths.segments(it) }?.takeIf { it.isNotEmpty() }

    /** The node for [path], or null when it was folded into an aggregate (or is not in the tree). */
    fun find(root: FolderNode, rootPath: String, path: String): FolderNode? {
        val segs = ProtectedPaths.relative(rootPath, path)?.let { ProtectedPaths.segments(it) } ?: return null
        var node = root
        for (s in segs) node = node.folders.firstOrNull { it.name == s } ?: return null
        return node
    }

    /** Takes a deleted file of [size] bytes out of every folder above it. */
    fun removeFile(root: FolderNode, rootPath: String, path: String, size: Long) {
        val segs = segments(rootPath, path) ?: return
        var node = root
        for (i in 0 until segs.size - 1) {
            node.size = (node.size - size).coerceAtLeast(0L)
            node.fileCount = (node.fileCount - 1).coerceAtLeast(0L)
            val child = node.folders.firstOrNull { it.name == segs[i] }
            if (child == null) {
                // The file was inside a folder that is only counted, not kept.
                node.otherFolderSize = (node.otherFolderSize - size).coerceAtLeast(0L)
                return
            }
            node = child
        }
        node.size = (node.size - size).coerceAtLeast(0L)
        node.fileCount = (node.fileCount - 1).coerceAtLeast(0L)
        val index = node.files.indexOfFirst { it.path == path }
        if (index >= 0) {
            node.files.removeAt(index)
        } else {
            node.otherFileCount = (node.otherFileCount - 1).coerceAtLeast(0L)
            node.otherFileSize = (node.otherFileSize - size).coerceAtLeast(0L)
        }
    }

    /** Takes a deleted empty folder out of its parent. Sizes do not change: it held nothing. */
    fun removeEmptyFolder(root: FolderNode, rootPath: String, path: String) {
        val segs = segments(rootPath, path) ?: return
        var node = root
        for (i in 0 until segs.size - 1) node = node.folders.firstOrNull { it.name == segs[i] } ?: return
        val index = node.folders.indexOfFirst { it.name == segs.last() }
        if (index >= 0) {
            node.retained -= node.folders[index].retained
            node.folders.removeAt(index)
        } else if (node.otherFolderCount > 0) {
            node.otherFolderCount--
        }
    }
}

/**
 * One thing to delete, with what the scan saw. The delete step refuses the item when the file no longer
 * has this size and modification time. [group] names the duplicate group it belongs to, if any.
 */
data class DeleteRequest(val path: String, val size: Long, val modified: Long, val isDirectory: Boolean = false, val group: String? = null)

data class DeleteIssue(val request: DeleteRequest, val reason: String)

/** What actually happened. Only [deleted] counts as freed space. */
data class DeleteReport(
    val deleted: List<DeleteRequest> = emptyList(),
    val skipped: List<DeleteIssue> = emptyList(),
    val failed: List<DeleteIssue> = emptyList(),
    /** True when the user stopped the delete part-way; the lists hold what happened until then. */
    val cancelled: Boolean = false,
    val notAttempted: Int = 0,
) {
    val deletedBytes: Long get() = deleted.sumOf { it.size }
}

/** The exact list the review screen shows and the delete step receives. */
data class DeletePlan(
    val title: String,
    val requests: List<DeleteRequest>,
    /** Every copy of each duplicate group touched by [requests], for the "one copy survives" check on disk. */
    val groups: Map<String, List<FileEntry>> = emptyMap(),
) {
    val bytes: Long get() = requests.sumOf { it.size }
    val count: Int get() = requests.size
    val noun: String get() = if (requests.any { it.isDirectory }) "item" else "file"
}
