package com.adone.app.feature.cleaner.data

import com.adone.app.feature.cleaner.domain.DuplicateRules
import com.adone.app.feature.cleaner.domain.FileEntry
import com.adone.app.feature.cleaner.domain.FileKind
import com.adone.app.feature.cleaner.domain.FolderNode
import com.adone.app.feature.cleaner.domain.JunkItem
import com.adone.app.feature.cleaner.domain.JunkKind
import com.adone.app.feature.cleaner.domain.JunkRules
import com.adone.app.feature.cleaner.domain.LargeOld
import com.adone.app.feature.cleaner.domain.PathLevel
import com.adone.app.feature.cleaner.domain.ProtectedPaths
import com.adone.app.feature.cleaner.domain.ScanLimits
import com.adone.app.feature.cleaner.domain.ScanProgress
import com.adone.app.feature.cleaner.domain.ScanResult
import com.adone.app.feature.cleaner.domain.TopN
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException

/** What the file system says about one path right now, without following a link. Null when it cannot be read. */
class FileStat(val size: Long, val modified: Long, val isFile: Boolean, val isDirectory: Boolean, val isLink: Boolean)

object FileProbe {
    /**
     * The scan and the delete step must read size and time the same way, or every file would look "changed":
     * on Android `File.lastModified()` is rounded to whole seconds while the attribute view has milliseconds.
     * Both go through here.
     */
    fun stat(path: String): FileStat? = try {
        val a = Files.readAttributes(File(path).toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        FileStat(a.size(), a.lastModifiedTime().toMillis(), a.isRegularFile, a.isDirectory, a.isSymbolicLink)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        null
    }

    /**
     * Where [file] really is, with every link along the way resolved. `File.getCanonicalFile()` is not used
     * for this because it does not resolve links on every platform (older Windows JDKs leave them in),
     * and this answer decides whether something may be deleted. Null when it cannot be resolved.
     */
    fun real(file: File): File? = try {
        file.toPath().toRealPath().toFile()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        null
    }

    /** [real], or for something that does not exist (yet) the best textual normalisation. */
    fun realOrCanonical(file: File): File? = real(file) ?: try { file.canonicalFile } catch (e: Throwable) { null }

    /** The entry the scan would record for [file], or null when it is not a readable regular file. */
    fun entry(file: File): FileEntry? = stat(file.path)?.takeIf { it.isFile }?.let { FileEntry(file.path, it.size, it.modified) }
}

/**
 * Walks a folder tree once and collects everything the cleaner screens need. No Android classes, so it is
 * tested on the JVM with temporary folders.
 *
 * Safety and bounds:
 *  - links are never followed (so there are no loops and nothing outside the root is counted);
 *  - the walk is iterative (a deep tree cannot overflow the stack) and stops at [ScanLimits.maxDepth];
 *  - a folder that cannot be listed, or a file that vanishes mid-scan, is skipped, never an error;
 *  - every list it keeps has a cap; what does not fit is counted, not stored.
 */
class StorageScanner(private val limits: ScanLimits = ScanLimits(), private val now: () -> Long = { System.currentTimeMillis() }) {

    /**
     * @param checkActive throws CancellationException when the scan was cancelled; called at least every few hundred files
     * @param onProgress called a few times a second from the scanning thread
     */
    fun scan(root: File, checkActive: () -> Unit = {}, onProgress: (ScanProgress) -> Unit = {}): ScanResult =
        Run(root, checkActive, onProgress).go()

    private class SubDir(val name: String, val modified: Long)

    private class Frame(val node: FolderNode, val dir: File, val rel: String, val subdirs: List<SubDir>, val readable: Boolean, val entryCount: Int) {
        var next = 0
        val children = ArrayList<FolderNode>()
    }

    private inner class Run(val root: File, val checkActive: () -> Unit, val onProgress: (ScanProgress) -> Unit) {
        val time = now()
        val kinds = LongArray(FileKind.entries.size)
        var totalFiles = 0L
        var totalFolders = 0L
        var totalBytes = 0L
        var unreadable = 0
        var links = 0
        var depthCapped = 0
        var liveNodes = 0
        var junkOverflow = 0L
        var lastTick = 0L
        val large = TopN<FileEntry>(limits.maxLarge) { it.size }
        val old = TopN<FileEntry>(limits.maxOldDownloads) { it.size }
        val dups = TopN<FileEntry>(limits.maxDuplicateCandidates) { it.size }
        val junk = ArrayList<JunkItem>()
        val apks = ArrayList<FileEntry>()

        fun go(): ScanResult {
            val rootNode = FolderNode(root.path, root.name, 0)
            val stack = ArrayList<Frame>()
            stack.add(open(root, "", rootNode))
            while (stack.isNotEmpty()) {
                val f = stack[stack.size - 1]
                if (f.next < f.subdirs.size) {
                    val sd = f.subdirs[f.next++]
                    val childRel = if (f.rel.isEmpty()) sd.name else f.rel + "/" + sd.name
                    val childDir = File(f.dir, sd.name)
                    val child = FolderNode(childDir.path, sd.name, f.node.depth + 1, sd.modified)
                    totalFolders++
                    checkActive()
                    when {
                        isUnreachable(childRel) -> { child.unreadable = true; liveNodes++; f.children.add(child) }
                        child.depth >= limits.maxDepth -> { child.truncated = true; depthCapped++; liveNodes++; f.children.add(child) }
                        else -> stack.add(open(childDir, childRel, child))
                    }
                } else {
                    stack.removeAt(stack.size - 1)
                    finish(f)
                    if (stack.isNotEmpty()) stack[stack.size - 1].children.add(f.node)
                }
            }
            tick("", force = true)
            val kindMap = HashMap<FileKind, Long>()
            for (k in FileKind.entries) kindMap[k] = kinds[k.ordinal]
            return ScanResult(
                rootPath = root.path, tree = rootNode, kinds = kindMap,
                totalFiles = totalFiles, totalFolders = totalFolders, totalBytes = totalBytes,
                large = large.toSortedList(), oldDownloads = old.toSortedList(),
                junk = junk.sortedWith(compareBy<JunkItem> { it.kind.ordinal }.thenByDescending { it.entry.size }.thenBy { it.entry.path }),
                apks = apks, duplicateCandidates = dups.toSortedList(),
                junkOverflow = junkOverflow, duplicateOverflow = dups.dropped,
                unreadableFolders = unreadable, skippedLinks = links, depthCapped = depthCapped, finishedAt = now(),
            )
        }

        /** Android/data and Android/obb cannot be listed by any app since Android 11: do not even try. */
        private fun isUnreachable(rel: String): Boolean {
            val l = rel.lowercase(Locale.ROOT)
            return l == "android/data" || l == "android/obb"
        }

        private fun tick(current: String, force: Boolean = false) {
            val t = System.nanoTime()
            if (!force && t - lastTick < 120_000_000L) return
            lastTick = t
            onProgress(ScanProgress(totalFiles, totalFolders, totalBytes, current))
        }

        private fun addJunk(item: JunkItem) {
            if (junk.size < limits.maxJunk) junk.add(item) else junkOverflow++
        }

        /** Reads one folder: its files are accounted for immediately, its sub-folders are queued in the frame. */
        private fun open(dir: File, rel: String, node: FolderNode): Frame {
            checkActive()
            tick(rel)
            val subdirs = ArrayList<SubDir>()
            val top = TopN<FileEntry>(limits.filesPerFolder) { it.size }
            var directSize = 0L
            var directCount = 0L
            var entries = 0
            var readable = true
            try {
                Files.newDirectoryStream(dir.toPath()).use { stream ->
                    for (p in stream) {
                        entries++
                        if ((entries and 0xFF) == 0) { checkActive(); tick(rel) }
                        val name = p.fileName?.toString() ?: continue
                        val a = try {
                            Files.readAttributes(p, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: OutOfMemoryError) {
                            throw e
                        } catch (e: Throwable) {
                            continue // vanished or unreadable between listing and reading: not our problem
                        }
                        when {
                            a.isSymbolicLink -> links++
                            a.isDirectory -> subdirs.add(SubDir(name, a.lastModifiedTime().toMillis()))
                            a.isRegularFile -> {
                                val size = a.size().coerceAtLeast(0L)
                                val entry = FileEntry(dir.path + File.separator + name, size, a.lastModifiedTime().toMillis())
                                directSize += size; directCount++
                                top.offer(entry)
                                file(entry, name, if (rel.isEmpty()) name else "$rel/$name")
                            }
                            else -> Unit // sockets, pipes, devices: nothing a cleaner should touch or count
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                throw e
            } catch (e: Throwable) {
                // Not allowed, vanished, or the listing broke part-way: keep what was read and mark the folder.
                readable = false
                unreadable++
            }
            node.unreadable = !readable
            node.size = directSize
            node.fileCount = directCount
            node.files = top.toSortedList().toMutableList()
            node.otherFileCount = top.dropped
            node.otherFileSize = top.droppedWeight
            return Frame(node, dir, rel, subdirs, readable, entries)
        }

        private fun file(entry: FileEntry, name: String, rel: String) {
            totalFiles++
            totalBytes += entry.size
            kinds[FileKind.of(name).ordinal] += entry.size
            val level = ProtectedPaths.check(rel).level
            if (level == PathLevel.PROTECTED) return
            if (entry.size >= limits.largeMinBytes) large.offer(entry)
            if (LargeOld.isOldDownload(rel, entry.modified, time)) old.offer(entry)
            if (entry.size >= DuplicateRules.MIN_SIZE) dups.offer(entry)
            if (level != PathLevel.OPEN) return
            JunkRules.classifyFile(rel, entry.size, entry.modified, time)?.let { addJunk(JunkItem(entry, it)) }
            if (FileKind.extension(name) == "apk" && apks.size < limits.maxApks) apks.add(entry)
        }

        /** All sub-folders of the frame are done: add them up and fold away what the caps do not allow to keep. */
        private fun finish(f: Frame) {
            val node = f.node
            val kids = f.children
            kids.sortByDescending { it.size }
            for (c in kids) { node.size += c.size; node.fileCount += c.fileCount }
            liveNodes++
            var keep = minOf(kids.size, limits.foldersPerFolder)
            // Past the node budget, folders below the top level keep their totals but not their children.
            if (liveNodes > limits.maxNodes && node.depth >= 1) keep = 0
            for (i in keep until kids.size) {
                node.otherFolderCount++
                node.otherFolderSize += kids[i].size
                liveNodes -= kids[i].retained
            }
            val kept: MutableList<FolderNode> = if (keep == kids.size) kids else ArrayList(kids.subList(0, keep))
            node.folders = kept
            node.retained = 1 + kept.sumOf { it.retained }
            if (f.readable && f.entryCount == 0 && JunkRules.classifyEmptyFolder(f.rel) != null) {
                addJunk(JunkItem(FileEntry(node.path, 0L, node.modified), JunkKind.EMPTY_FOLDER, isDirectory = true))
            }
        }
    }
}
