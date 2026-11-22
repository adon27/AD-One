package com.adone.app.feature.cleaner.domain

import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException

/** Files with identical content. [id] is the content hash, so it is stable for as long as the files are. */
data class DuplicateGroup(val id: String, val size: Long, val files: List<FileEntry>) {
    /** What deleting every copy but one frees. */
    val reclaimable: Long get() = size * (files.size - 1).coerceAtLeast(0)
}

/**
 * Selection rules for duplicates. The one rule that must hold everywhere: a group never loses all its copies.
 * [enforceSurvivors] is applied to every selection before it reaches the delete step, which checks again on disk.
 */
object DuplicateRules {
    const val MIN_SIZE = 1024L

    /** Files of the same size (at least [MIN_SIZE]); only these can be duplicates of each other. */
    fun sizeCandidates(files: Collection<FileEntry>): List<List<FileEntry>> =
        files.asSequence().filter { it.size >= MIN_SIZE }.groupBy { it.size }.values.filter { it.size > 1 }

    /** Download folders and messaging "Sent" folders hold the copy a person is least likely to look for. */
    fun isLowValueLocation(relative: String): Boolean {
        val segs = ProtectedPaths.segments(relative) ?: return false
        return segs.dropLast(1).any { s ->
            val l = s.lowercase(Locale.ROOT)
            l == "download" || l == "downloads" || l == "sent" || l == "bluetooth"
        }
    }

    private fun rel(root: String, path: String): String = ProtectedPaths.relative(root, path) ?: path

    /** The copy that stays by default: outside Download/Sent if possible, then the oldest, then the shortest path. */
    fun keeper(group: DuplicateGroup, root: String): FileEntry? = group.files.minWithOrNull(
        compareBy<FileEntry> { if (isLowValueLocation(rel(root, it.path))) 1 else 0 }
            .thenBy { it.modified }.thenBy { it.path.length }.thenBy { it.path }
    )

    /**
     * Every copy except the keeper, minus copies in DCIM / Pictures / Documents (never ticked for the user)
     * and anything protected. By construction at least the keeper of each group is left unselected.
     */
    fun defaultSelection(groups: List<DuplicateGroup>, root: String): Set<String> {
        val out = HashSet<String>()
        for (g in groups) {
            val keep = keeper(g, root) ?: continue
            for (f in g.files) {
                if (f.path == keep.path) continue
                if (ProtectedPaths.check(rel(root, f.path)).level == PathLevel.OPEN) out.add(f.path)
            }
        }
        return enforceSurvivors(groups, out, root)
    }

    /** Removes one copy (the keeper) from the selection of any group that would otherwise be deleted completely. */
    fun enforceSurvivors(groups: List<DuplicateGroup>, selected: Set<String>, root: String): Set<String> {
        var out: HashSet<String>? = null
        for (g in groups) {
            if (g.files.isEmpty() || !g.files.all { it.path in selected }) continue
            val keep = keeper(g, root) ?: continue
            if (out == null) out = HashSet(selected)
            out.remove(keep.path)
        }
        return out ?: selected
    }

    /** True when [selected] leaves at least one copy of every group. */
    fun leavesSurvivors(groups: List<DuplicateGroup>, selected: Set<String>): Boolean =
        groups.none { g -> g.files.isNotEmpty() && g.files.all { it.path in selected } }

    fun reclaimable(groups: List<DuplicateGroup>, selected: Set<String>): Long =
        groups.sumOf { g -> g.size * g.files.count { it.path in selected } }

    fun totalReclaimable(groups: List<DuplicateGroup>): Long = groups.sumOf { it.reclaimable }

    /** Groups after some files were deleted: those files leave, and a group with a single copy left is no longer a group. */
    fun afterDeletion(groups: List<DuplicateGroup>, deleted: Set<String>): List<DuplicateGroup> =
        groups.mapNotNull { g ->
            val left = g.files.filter { it.path !in deleted }
            if (left.size < 2) null else if (left.size == g.files.size) g else g.copy(files = left)
        }
}

/** Content hashes. Any read problem gives null: an unreadable file is simply not a duplicate of anything. */
object FileHasher {
    const val PARTIAL_BYTES = 64 * 1024

    private fun hex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) { sb.append(Character.forDigit((b.toInt() shr 4) and 0xF, 16)); sb.append(Character.forDigit(b.toInt() and 0xF, 16)) }
        return sb.toString()
    }

    /** True when [partial] already covers every byte, so a full hash would only repeat the work. */
    fun partialIsComplete(size: Long): Boolean = size <= 2L * PARTIAL_BYTES

    /** SHA-256 of the first and last 64 KB (the whole file when it is no larger than that). */
    fun partial(file: File, expectedSize: Long): String? = try {
        RandomAccessFile(file, "r").use { raf ->
            val length = raf.length()
            if (length != expectedSize) return null
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(PARTIAL_BYTES)
            if (length <= 2L * PARTIAL_BYTES) {
                var left = length
                while (left > 0) {
                    val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n <= 0) return null
                    md.update(buf, 0, n); left -= n
                }
            } else {
                raf.readFully(buf); md.update(buf)
                raf.seek(length - PARTIAL_BYTES)
                raf.readFully(buf); md.update(buf)
            }
            hex(md.digest())
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        null
    }

    /** SHA-256 of the whole file; [checkActive] is called between blocks so a long hash can be cancelled. */
    fun full(file: File, expectedSize: Long, checkActive: () -> Unit = {}): String? = try {
        file.inputStream().use { input ->
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(256 * 1024)
            var total = 0L
            while (true) {
                checkActive()
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n); total += n
                if (total > expectedSize) return null // grew while being read: not the file that was scanned
            }
            if (total != expectedSize) null else hex(md.digest())
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        null
    }
}

/**
 * Finds identical files in three steps, cheapest first: same size, then the same first and last 64 KB,
 * then (only for what is still tied) the same SHA-256 of the whole content.
 */
class DuplicateFinder {
    /**
     * @param checkActive throws CancellationException when the search was cancelled
     * @param onProgress files examined so far out of the files that share a size with another file
     */
    fun find(files: Collection<FileEntry>, checkActive: () -> Unit = {}, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): List<DuplicateGroup> {
        val bySize = DuplicateRules.sizeCandidates(files).sortedByDescending { it[0].size }
        val total = bySize.sumOf { it.size }
        var done = 0
        val out = ArrayList<DuplicateGroup>()
        onProgress(0, total)
        for (sameSize in bySize) {
            checkActive()
            val size = sameSize[0].size
            val byPartial = HashMap<String, ArrayList<FileEntry>>()
            for (f in sameSize.distinctBy { it.path }) {
                checkActive()
                FileHasher.partial(File(f.path), size)?.let { byPartial.getOrPut(it) { ArrayList() }.add(f) }
            }
            for ((partial, candidates) in byPartial) {
                if (candidates.size < 2) continue
                if (FileHasher.partialIsComplete(size)) {
                    out.add(DuplicateGroup(partial, size, candidates.sortedBy { it.path }))
                    continue
                }
                val byFull = HashMap<String, ArrayList<FileEntry>>()
                for (f in candidates) {
                    checkActive()
                    FileHasher.full(File(f.path), size, checkActive)?.let { byFull.getOrPut(it) { ArrayList() }.add(f) }
                }
                for ((hash, same) in byFull) if (same.size > 1) out.add(DuplicateGroup(hash, size, same.sortedBy { it.path }))
            }
            done += sameSize.size
            onProgress(done, total)
        }
        return out.sortedWith(compareByDescending<DuplicateGroup> { it.reclaimable }.thenBy { it.id })
    }
}
