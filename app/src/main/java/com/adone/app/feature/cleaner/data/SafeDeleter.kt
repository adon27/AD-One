package com.adone.app.feature.cleaner.data

import com.adone.app.feature.cleaner.domain.DeleteIssue
import com.adone.app.feature.cleaner.domain.DeleteReport
import com.adone.app.feature.cleaner.domain.DeleteRequest
import com.adone.app.feature.cleaner.domain.FileEntry
import com.adone.app.feature.cleaner.domain.PathLevel
import com.adone.app.feature.cleaner.domain.ProtectedPaths
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import kotlin.coroutines.cancellation.CancellationException

/**
 * The only code in the cleaner that deletes user files. It trusts nothing it is handed: every item is
 * checked again against the file system immediately before it is removed.
 *
 * It deletes regular files and EMPTY folders only. There is no recursive delete here at all.
 * No Android classes, so every refusal is unit tested with temporary folders.
 *
 * @param root the folder that was scanned; nothing outside it (after resolving links) is ever deleted
 * @param forbidden folders that are off limits even inside [root] (the app's own data)
 */
class SafeDeleter(root: File, forbidden: List<File> = emptyList()) {
    private val rootCanonical: File? = FileProbe.real(root)
    private val forbiddenCanonical: List<String> = forbidden.mapNotNull { FileProbe.realOrCanonical(it)?.path }

    /** The real location with links resolved; null (and therefore a refusal) when it cannot be worked out. */
    private fun canonical(f: File): File? = FileProbe.real(f)

    private sealed class Verdict {
        object Go : Verdict()
        class Skip(val reason: String) : Verdict()
    }

    /**
     * Why [req] must not be deleted right now, or null when every check passes. [pending] holds the paths
     * of this run that are still going to be deleted (a duplicate needs a copy that is NOT among them).
     */
    fun refusal(req: DeleteRequest, groups: Map<String, List<FileEntry>> = emptyMap(), pending: Set<String> = emptySet()): String? =
        (verdict(req, groups, pending) as? Verdict.Skip)?.reason

    private fun verdict(req: DeleteRequest, groups: Map<String, List<FileEntry>>, pending: Set<String>): Verdict {
        val rootDir = rootCanonical ?: return Verdict.Skip("The storage could not be checked")
        val file = File(req.path)
        if (!file.isAbsolute) return Verdict.Skip("Its location is not a full path")

        // 1. The path as written: inside the root, no "." or ".." tricks, not on the protected list.
        val rel = ProtectedPaths.relative(rootDir.path, req.path) ?: return Verdict.Skip("It is outside the scanned storage")
        if (ProtectedPaths.hasDotSegments(rel)) return Verdict.Skip("Its location is not a plain path")
        val rule = ProtectedPaths.check(rel, req.isDirectory)
        if (rule.level == PathLevel.PROTECTED) return Verdict.Skip("Protected: ${rule.reason}")

        // 2. What is really there. Never follow a link.
        val stat = FileProbe.stat(req.path) ?: return Verdict.Skip(if (Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS)) "It could not be read" else "It is already gone")
        if (stat.isLink) return Verdict.Skip("It is a link, not a real file")

        // 3. The real location: a link anywhere along the way must not lead outside the root or into something protected.
        val real = canonical(file) ?: return Verdict.Skip("Its real location could not be worked out")
        val realRel = ProtectedPaths.relative(rootDir.path, real.path) ?: return Verdict.Skip("Its real location is outside the scanned storage")
        if (!real.path.equals(file.absolutePath, ignoreCase = true)) return Verdict.Skip("It is reached through a link")
        val realRule = ProtectedPaths.check(realRel, req.isDirectory)
        if (realRule.level == PathLevel.PROTECTED) return Verdict.Skip("Protected: ${realRule.reason}")
        for (f in forbiddenCanonical) {
            if (real.path == f || ProtectedPaths.relative(f, real.path) != null) return Verdict.Skip("Protected: it belongs to AD ONE's own data")
        }

        // 4. Still exactly what the scan saw.
        if (req.isDirectory) {
            if (!stat.isDirectory) return Verdict.Skip("It is no longer a folder")
            val inside = (try { file.list() } catch (e: Throwable) { null }) ?: return Verdict.Skip("The folder could not be read")
            if (inside.isNotEmpty()) return Verdict.Skip("The folder is no longer empty")
        } else {
            if (stat.isDirectory) return Verdict.Skip("It is a folder; folders with content are never deleted")
            if (!stat.isFile) return Verdict.Skip("It is not a regular file")
            if (stat.size != req.size || stat.modified != req.modified) return Verdict.Skip("It changed after the scan")
        }

        // 5. A duplicate goes only while another verified, unchanged copy stays behind.
        if (req.group != null) {
            val members = groups[req.group] ?: return Verdict.Skip("Its other copies could not be verified")
            val survivor = members.any { m ->
                m.path != req.path && m.path !in pending &&
                    FileProbe.stat(m.path)?.let { it.isFile && !it.isLink && it.size == m.size && it.modified == m.modified } == true
            }
            if (!survivor) return Verdict.Skip("It is the last remaining copy")
        }
        return Verdict.Go
    }

    /**
     * Deletes what passes every check and reports exactly what happened.
     *
     * @param shouldStop polled between items; when true the run ends and the report says so
     */
    fun delete(
        requests: List<DeleteRequest>,
        groups: Map<String, List<FileEntry>> = emptyMap(),
        shouldStop: () -> Boolean = { false },
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): DeleteReport {
        val deleted = ArrayList<DeleteRequest>()
        val skipped = ArrayList<DeleteIssue>()
        val failed = ArrayList<DeleteIssue>()
        // Files first, folders last and deepest first, so a folder emptied by this very run is judged after its content.
        val ordered = requests.distinctBy { it.path }.sortedWith(compareBy<DeleteRequest> { if (it.isDirectory) 1 else 0 }.thenByDescending { it.path.length })
        val pending = ordered.mapTo(HashSet()) { it.path }
        var done = 0
        var cancelled = false
        for (req in ordered) {
            if (shouldStop()) { cancelled = true; break }
            try {
                when (val v = verdict(req, groups, pending)) {
                    is Verdict.Skip -> { pending.remove(req.path); skipped.add(DeleteIssue(req, v.reason)) }
                    Verdict.Go -> {
                        val file = File(req.path)
                        val ok = try { file.delete() } catch (e: SecurityException) { false }
                        if (ok && !Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                            deleted.add(req)
                        } else {
                            pending.remove(req.path)
                            failed.add(DeleteIssue(req, "Android did not allow it to be deleted"))
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // One bad item must not stop the rest, and must never be reported as deleted.
                pending.remove(req.path)
                failed.add(DeleteIssue(req, "It could not be checked"))
            }
            done++
            onProgress(done, ordered.size)
        }
        return DeleteReport(deleted, skipped, failed, cancelled, notAttempted = ordered.size - done)
    }
}

/**
 * AD ONE's own cache folders: measure and empty them. Only what is inside the given cache roots is removed
 * (the roots themselves stay), and a root is ignored altogether when it overlaps anything in [never]
 * (files, databases, safety copies, diagnostics), so a wrong path can not turn this into a data wipe.
 */
class OwnCache(roots: List<File>, never: List<File>) {
    private val safeRoots: List<File>

    init {
        val keep = never.mapNotNull { FileProbe.realOrCanonical(it)?.path }
        // A cache folder that does not exist has nothing to clear; one that cannot be resolved is not trusted.
        safeRoots = roots.mapNotNull { FileProbe.real(it) }.distinctBy { it.path }.filter { root ->
            keep.none { k -> k == root.path || ProtectedPaths.relative(root.path, k) != null || ProtectedPaths.relative(k, root.path) != null }
        }
    }

    /** The cache folders that will really be measured and cleared. */
    fun roots(): List<File> = safeRoots

    fun size(): Long = safeRoots.sumOf { walk(it, 0, delete = false) }

    /** Empties the cache folders; returns the bytes of the files that were actually removed. */
    fun clear(): Long = safeRoots.sumOf { walk(it, 0, delete = true) }

    private fun walk(dir: File, depth: Int, delete: Boolean): Long {
        if (depth > MAX_DEPTH) return 0L
        var total = 0L
        val names = (try { dir.list() } catch (e: Throwable) { null }) ?: return 0L
        for (name in names) {
            val child = File(dir, name)
            val stat = FileProbe.stat(child.path) ?: continue
            when {
                // A link is removed as a link; whatever it points at is not touched or counted.
                stat.isLink -> if (delete) runCatching { child.delete() }
                stat.isDirectory -> {
                    total += walk(child, depth + 1, delete)
                    if (delete) runCatching { child.delete() } // succeeds only when it is empty now
                }
                else -> if (!delete) total += stat.size else if (runCatching { child.delete() }.getOrDefault(false)) total += stat.size
            }
        }
        return total
    }

    private companion object { const val MAX_DEPTH = 48 }
}
