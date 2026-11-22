package com.adone.app.feature.cleaner

import com.adone.app.feature.cleaner.data.FileProbe
import com.adone.app.feature.cleaner.data.OwnCache
import com.adone.app.feature.cleaner.data.SafeDeleter
import com.adone.app.feature.cleaner.data.StorageScanner
import com.adone.app.feature.cleaner.domain.DeleteRequest
import com.adone.app.feature.cleaner.domain.DuplicateFinder
import com.adone.app.feature.cleaner.domain.DuplicateRules
import com.adone.app.feature.cleaner.domain.FileEntry
import com.adone.app.feature.cleaner.domain.FileHasher
import com.adone.app.feature.cleaner.domain.FileKind
import com.adone.app.feature.cleaner.domain.JunkKind
import com.adone.app.feature.cleaner.domain.ScanLimits
import com.adone.app.feature.cleaner.domain.StorageTree
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import kotlin.coroutines.cancellation.CancellationException

/** Scanning, duplicate search and deletion against real files in a temporary folder that stands in for the shared storage. */
class CleanerFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var root: File
    private val day = 24L * 60 * 60 * 1000

    @Before fun setUp() {
        // Resolved to its real location, as the repository does with the real storage root.
        root = FileProbe.real(tmp.newFolder("storage"))!!
    }

    private fun bytes(size: Int, seed: Int): ByteArray = ByteArray(size) { ((it * 31 + seed) % 251).toByte() }

    private fun file(rel: String, content: ByteArray = bytes(10, 1), ageDays: Int = 3): File {
        val f = File(root, rel)
        f.parentFile!!.mkdirs()
        f.writeBytes(content)
        assertTrue(f.setLastModified(System.currentTimeMillis() - ageDays * day))
        return f
    }

    private fun dir(rel: String): File = File(root, rel).also { assertTrue(it.mkdirs()) }
    private fun entry(f: File): FileEntry = FileProbe.entry(f)!!
    private fun request(f: File, group: String? = null): DeleteRequest = entry(f).let { DeleteRequest(it.path, it.size, it.modified, group = group) }
    private fun rel(path: String): String = path.removePrefix(root.path).replace('\\', '/').trimStart('/')

    // ── scan ──

    @Test fun scanAddsUpSizesKindsAndSkipsWhatAppsCannotRead() {
        file("Download/a.zip", bytes(3000, 1))
        file("Music/s.mp3", bytes(2000, 2))
        file("DCIM/Camera/p.jpg", bytes(1000, 3))
        file("Android/media/com.x/m.mp4", bytes(700, 4))
        file("Android/data/com.x/secret.bin", bytes(500, 5))
        file("Android/obb/com.x/main.obb", bytes(400, 6))

        val scan = StorageScanner().scan(root)
        assertEquals(6700L, scan.totalBytes)
        assertEquals(4L, scan.totalFiles)
        assertEquals(6700L, scan.tree.size)
        assertEquals(3000L, scan.kinds[FileKind.ARCHIVES])
        assertEquals(2000L, scan.kinds[FileKind.AUDIO])
        assertEquals(1000L, scan.kinds[FileKind.IMAGES])
        assertEquals(700L, scan.kinds[FileKind.VIDEO])
        assertEquals(3000L, StorageTree.find(scan.tree, scan.rootPath, File(root, "Download").path)!!.size)
        assertEquals(1000L, StorageTree.find(scan.tree, scan.rootPath, File(root, "DCIM").path)!!.size)
        val data = StorageTree.find(scan.tree, scan.rootPath, File(root, "Android/data").path)!!
        assertTrue(data.unreadable)
        assertEquals(0L, data.size)
        // Nothing under Android is ever a candidate for anything.
        assertTrue(scan.duplicateCandidates.none { rel(it.path).startsWith("Android/") })
        assertTrue(scan.junk.isEmpty())
    }

    @Test fun capsKeepTheTotalsExact() {
        for (i in 1..10) file("Big/f$i.bin", bytes(i * 100, i))
        for (i in 1..4) file("Many/d$i/x.bin", bytes(i * 10, i))
        val scan = StorageScanner(ScanLimits(filesPerFolder = 3, foldersPerFolder = 2)).scan(root)

        val big = StorageTree.find(scan.tree, scan.rootPath, File(root, "Big").path)!!
        assertEquals(listOf(1000L, 900L, 800L), big.files.map { it.size })
        assertEquals(7L, big.otherFileCount)
        assertEquals(2800L, big.otherFileSize)
        assertEquals(5500L, big.size)
        assertEquals(10L, big.fileCount)

        val many = StorageTree.find(scan.tree, scan.rootPath, File(root, "Many").path)!!
        assertEquals(listOf("d4", "d3"), many.folders.map { it.name })
        assertEquals(2, many.otherFolderCount)
        assertEquals(30L, many.otherFolderSize)
        assertEquals(100L, many.size)
        assertEquals(5600L, scan.totalBytes)
    }

    @Test fun nodeBudgetFoldsDeepFoldersButKeepsTheirSize() {
        file("A/B/C/deep.bin", bytes(1234, 1))
        val scan = StorageScanner(ScanLimits(maxNodes = 1)).scan(root)
        val a = StorageTree.find(scan.tree, scan.rootPath, File(root, "A").path)!!
        assertTrue(a.folders.isEmpty())
        assertEquals(1, a.otherFolderCount)
        assertEquals(1234L, a.otherFolderSize)
        assertEquals(1234L, a.size)
        assertEquals(1234L, scan.tree.size)
    }

    @Test fun depthCapStopsTheWalk() {
        file("a/b/c/f.txt", bytes(50, 1))
        val scan = StorageScanner(ScanLimits(maxDepth = 2)).scan(root)
        assertEquals(1, scan.depthCapped)
        assertEquals(0L, scan.totalFiles)
        assertTrue(StorageTree.find(scan.tree, scan.rootPath, File(root, "a/b").path)!!.truncated)
    }

    @Test fun scanFindsJunkButNeverInProtectedPlaces() {
        val oldTmp = file("Download/old.tmp")
        file("Download/fresh.tmp", ageDays = 0)
        val trashed = file("Download/.trashed-1-x.jpg")
        val empty = dir("Music/empty")
        file("Music/song.mp3")
        file("DCIM/x.tmp")
        file("Android/media/com.x/y.tmp")
        file("Music/.cache/z.tmp")
        dir("DCIM/emptyalbum")
        val thumb = file("Movies/.thumbnails/7.jpg")
        file("Pictures/.thumbnails/8.jpg")
        file("Download/keep.pdf")

        val scan = StorageScanner().scan(root)
        assertEquals(setOf(oldTmp.path, trashed.path, empty.path, thumb.path), scan.junk.map { it.entry.path }.toSet())
        val folder = scan.junk.single { it.kind == JunkKind.EMPTY_FOLDER }
        assertTrue(folder.isDirectory)
        assertEquals(empty.path, folder.entry.path)
        assertEquals(0L, scan.junkOverflow)
    }

    @Test fun junkBeyondTheCapIsCountedNotStored() {
        for (i in 1..5) file("Download/t$i.tmp")
        val scan = StorageScanner(ScanLimits(maxJunk = 2)).scan(root)
        assertEquals(2, scan.junk.size)
        assertEquals(3L, scan.junkOverflow)
    }

    @Test fun scanListsLargeFilesAndOldDownloads() {
        val big = file("Download/big.bin", bytes(5000, 1), ageDays = 300)
        val recentBig = file("Movies/film.mp4", bytes(4000, 2), ageDays = 1)
        val oldSmall = file("Download/old.txt", bytes(20, 3), ageDays = 200)
        file("Download/new.txt", bytes(20, 4), ageDays = 10)
        file("Music/old.txt", bytes(20, 5), ageDays = 400)
        file("Download/key.pem", bytes(6000, 6), ageDays = 400)
        val photo = file("DCIM/Camera/video.mp4", bytes(7000, 7), ageDays = 1)

        val scan = StorageScanner(ScanLimits(largeMinBytes = 1000)).scan(root)
        assertEquals(listOf(photo.path, big.path, recentBig.path), scan.large.map { it.path })
        assertEquals(listOf(big.path, oldSmall.path), scan.oldDownloads.map { it.path })
        assertTrue(scan.duplicateCandidates.none { it.path.endsWith("key.pem") })
    }

    @Test fun duplicateCandidatesAreCappedToTheLargest() {
        for (i in 1..6) file("Download/f$i.bin", bytes(1024 * i, i))
        val scan = StorageScanner(ScanLimits(maxDuplicateCandidates = 2)).scan(root)
        assertEquals(listOf(6144L, 5120L), scan.duplicateCandidates.map { it.size })
        assertEquals(4L, scan.duplicateOverflow)
    }

    @Test fun scanCanBeCancelledAndSurvivesAMissingRoot() {
        for (i in 1..5) file("d$i/f.txt")
        var calls = 0
        try {
            StorageScanner().scan(root, checkActive = { if (++calls > 3) throw CancellationException("stop") })
            throw AssertionError("the scan should have stopped")
        } catch (e: CancellationException) {
            // expected
        }
        val missing = StorageScanner().scan(File(root, "not-there"))
        assertEquals(0L, missing.totalFiles)
        assertTrue(missing.tree.unreadable)
        assertEquals(1, missing.unreadableFolders)
    }

    @Test fun scanReportsProgress() {
        for (i in 1..3) file("Download/f$i.bin", bytes(100, i))
        var last: Long = -1
        StorageScanner().scan(root, onProgress = { last = it.files })
        assertEquals(3L, last)
    }

    @Test fun linksAreNeverFollowedOrDeleted() {
        val outside = tmp.newFolder("outside")
        val secret = File(outside, "secret.txt").apply { writeBytes(bytes(2000, 9)) }
        File(root, "Download").mkdirs()
        val link = File(root, "Download/link.txt")
        val dirLink = File(root, "Download/linkdir")
        val made = try {
            Files.createSymbolicLink(link.toPath(), secret.toPath())
            Files.createSymbolicLink(dirLink.toPath(), outside.toPath())
            true
        } catch (e: Exception) {
            false
        }
        assumeTrue("this machine does not allow creating links", made)

        val scan = StorageScanner().scan(root)
        assertEquals(2, scan.skippedLinks)
        assertEquals(0L, scan.totalFiles)

        val deleter = SafeDeleter(root)
        val report = deleter.delete(
            listOf(
                DeleteRequest(link.path, secret.length(), FileProbe.stat(secret.path)!!.modified),
                DeleteRequest(File(dirLink, "secret.txt").path, secret.length(), FileProbe.stat(secret.path)!!.modified),
            )
        )
        assertTrue(report.deleted.isEmpty())
        assertEquals(2, report.skipped.size)
        assertTrue(secret.exists())
    }

    // ── duplicates on real files ──

    @Test fun groupsOnlyFilesWithIdenticalContent() {
        val a = file("Music/a.bin", bytes(2000, 1))
        val b = file("Download/b.bin", bytes(2000, 1))
        file("Download/c.bin", bytes(2000, 2)) // same size, different content
        file("Download/tiny1.bin", bytes(100, 3)) // identical but below 1 KB
        file("Download/tiny2.bin", bytes(100, 3))
        file("Download/alone.bin", bytes(3000, 4))

        val large = bytes(300_000, 5)
        val big1 = file("Movies/big1.bin", large)
        val big2 = file("Download/big2.bin", large)
        // Same first and last 64 KB, different in the middle: only the full hash can tell it apart.
        file("Download/big3.bin", large.copyOf().also { it[150_000] = (it[150_000] + 1).toByte() })

        val scan = StorageScanner().scan(root)
        val groups = DuplicateFinder().find(scan.duplicateCandidates)
        assertEquals(2, groups.size)
        assertEquals(setOf(big1.path, big2.path), groups[0].files.map { it.path }.toSet())
        assertEquals(300_000L, groups[0].reclaimable)
        assertEquals(setOf(a.path, b.path), groups[1].files.map { it.path }.toSet())
        assertEquals(302_000L, DuplicateRules.totalReclaimable(groups))

        // Default selection: the copies in Download go, the ones elsewhere stay.
        assertEquals(setOf(b.path, big2.path), DuplicateRules.defaultSelection(groups, scan.rootPath))
    }

    @Test fun threeIdenticalCopiesNeverAllSelected() {
        val content = bytes(4096, 7)
        val c1 = file("Download/x.bin", content, ageDays = 30)
        val c2 = file("Download/x (1).bin", content, ageDays = 20)
        val c3 = file("Download/x (2).bin", content, ageDays = 10)
        val scan = StorageScanner().scan(root)
        val groups = DuplicateFinder().find(scan.duplicateCandidates)
        assertEquals(1, groups.size)
        assertEquals(3, groups[0].files.size)

        val selected = DuplicateRules.defaultSelection(groups, scan.rootPath)
        assertEquals(setOf(c2.path, c3.path), selected) // the oldest stays
        val forced = DuplicateRules.enforceSurvivors(groups, setOf(c1.path, c2.path, c3.path), scan.rootPath)
        assertEquals(2, forced.size)
        assertTrue(DuplicateRules.leavesSurvivors(groups, forced))
    }

    @Test fun hashesNoticeAChangedOrMissingFile() {
        val f = file("Download/h.bin", bytes(200_000, 1))
        assertNotNull(FileHasher.partial(f, 200_000))
        assertNotNull(FileHasher.full(f, 200_000))
        assertNull(FileHasher.partial(f, 199_999))
        assertNull(FileHasher.full(f, 199_999))
        assertNull(FileHasher.partial(File(root, "missing.bin"), 10))
        assertNull(FileHasher.full(File(root, "missing.bin"), 10))
        assertTrue(FileHasher.partialIsComplete(131_072))
        assertFalse(FileHasher.partialIsComplete(131_073))
        val small = file("Download/s.bin", bytes(5000, 2))
        assertEquals(FileHasher.partial(small, 5000), FileHasher.full(small, 5000))
    }

    @Test fun duplicateSearchCanBeCancelled() {
        file("Download/a.bin", bytes(2000, 1))
        file("Download/b.bin", bytes(2000, 1))
        val scan = StorageScanner().scan(root)
        try {
            DuplicateFinder().find(scan.duplicateCandidates, checkActive = { throw CancellationException("stop") })
            throw AssertionError("the search should have stopped")
        } catch (e: CancellationException) {
            // expected
        }
    }

    // ── delete ──

    @Test fun deletesAPlainFileAndReportsIt() {
        val f = file("Download/old.zip", bytes(1500, 1))
        val report = SafeDeleter(root).delete(listOf(request(f)))
        assertEquals(1, report.deleted.size)
        assertEquals(1500L, report.deletedBytes)
        assertTrue(report.skipped.isEmpty() && report.failed.isEmpty())
        assertFalse(f.exists())
        assertFalse(report.cancelled)
    }

    @Test fun aFileChangedAfterTheScanIsSkipped() {
        val grown = file("Download/grown.txt", bytes(100, 1))
        val touched = file("Download/touched.txt", bytes(100, 2))
        val gone = file("Download/gone.txt", bytes(100, 3))
        val requests = listOf(request(grown), request(touched), request(gone))

        grown.writeBytes(bytes(150, 1))
        assertTrue(touched.setLastModified(System.currentTimeMillis() - 30 * day))
        assertTrue(gone.delete())

        val report = SafeDeleter(root).delete(requests)
        assertTrue(report.deleted.isEmpty())
        assertEquals(0L, report.deletedBytes)
        assertEquals(3, report.skipped.size)
        val reasons = report.skipped.associate { File(it.request.path).name to it.reason }
        assertEquals("It changed after the scan", reasons["grown.txt"])
        assertEquals("It changed after the scan", reasons["touched.txt"])
        assertEquals("It is already gone", reasons["gone.txt"])
        assertTrue(grown.exists() && touched.exists())
    }

    @Test fun protectedPathsAreRefusedEvenWhenAskedDirectly() {
        val protectedFiles = listOf(
            file("Android/media/com.x/a.jpg"),
            file("ANDROID/media/com.x/b.jpg"),
            file("Music/.app/state.db"),
            file("Music/.nomedia"),
            file("Download/passwords.kdbx"),
            file("Download/server.PEM"),
            file("Download/backup.adone"),
            file("Download/wallet.dat"),
        )
        val deleter = SafeDeleter(root)
        val report = deleter.delete(protectedFiles.map { request(it) })
        assertTrue(report.deleted.isEmpty())
        assertEquals(protectedFiles.size, report.skipped.size)
        assertTrue(report.skipped.all { it.reason.startsWith("Protected:") })
        assertTrue(protectedFiles.all { it.exists() })

        // The user's own photos are never suggested, but an explicit request for one is honoured.
        val photo = file("DCIM/Camera/blurry.jpg")
        assertNull(deleter.refusal(request(photo)))
        assertEquals(1, deleter.delete(listOf(request(photo))).deleted.size)
    }

    @Test fun traversalAndPathsOutsideTheRootAreRefused() {
        val target = file("Android/media/com.x/keep.bin", bytes(100, 1))
        val plain = file("Download/plain.bin", bytes(100, 2))
        val outside = tmp.newFile("outside.txt").apply { writeBytes(bytes(100, 3)) }
        val e = entry(target)
        val sep = File.separator
        val deleter = SafeDeleter(root)

        val sneaky = DeleteRequest(root.path + sep + "Download" + sep + ".." + sep + "Android" + sep + "media" + sep + "com.x" + sep + "keep.bin", e.size, e.modified)
        assertEquals("Its location is not a plain path", deleter.refusal(sneaky))

        val p = entry(plain)
        val dotted = DeleteRequest(root.path + sep + "Download" + sep + "." + sep + "plain.bin", p.size, p.modified)
        assertEquals("Its location is not a plain path", deleter.refusal(dotted))

        val o = FileProbe.entry(outside)!!
        assertEquals("It is outside the scanned storage", deleter.refusal(DeleteRequest(o.path, o.size, o.modified)))
        val climbing = DeleteRequest(root.path + sep + ".." + sep + "outside.txt", o.size, o.modified)
        assertNotNull(deleter.refusal(climbing))
        assertEquals("Its location is not a full path", deleter.refusal(DeleteRequest("Download/plain.bin", p.size, p.modified)))

        val report = deleter.delete(listOf(sneaky, dotted, climbing, DeleteRequest(o.path, o.size, o.modified)))
        assertTrue(report.deleted.isEmpty())
        assertEquals(4, report.skipped.size)
        assertTrue(target.exists() && plain.exists() && outside.exists())
    }

    @Test fun onlyEmptyFoldersAreDeletedAndNeverRecursively() {
        val empty = dir("Music/empty")
        val full = dir("Music/full")
        file("Music/full/song.mp3")
        val top = dir("Leftover")
        val deleter = SafeDeleter(root)
        fun folder(f: File) = DeleteRequest(f.path, 0, FileProbe.stat(f.path)!!.modified, isDirectory = true)

        val report = deleter.delete(listOf(folder(empty), folder(full), folder(top)))
        assertEquals(listOf(empty.path), report.deleted.map { it.path })
        assertFalse(empty.exists())
        assertTrue(full.exists() && File(full, "song.mp3").exists())
        assertTrue(top.exists())
        val reasons = report.skipped.associate { File(it.request.path).name to it.reason }
        assertEquals("The folder is no longer empty", reasons["full"])
        assertTrue(reasons["Leftover"]!!.startsWith("Protected:"))

        // A folder asked for as if it were a file is refused too.
        val asFile = DeleteRequest(full.path, 0, FileProbe.stat(full.path)!!.modified)
        assertEquals("It is a folder; folders with content are never deleted", deleter.refusal(asFile))
        // And a file asked for as a folder.
        val song = File(full, "song.mp3")
        assertEquals("It is no longer a folder", deleter.refusal(DeleteRequest(song.path, 0, 0, isDirectory = true)))
    }

    @Test fun theLastCopyOfADuplicateIsNeverDeleted() {
        val content = bytes(3000, 1)
        val a = file("Download/a.bin", content)
        val b = file("Music/b.bin", content)
        val groups = mapOf("g" to listOf(entry(a), entry(b)))
        val deleter = SafeDeleter(root)

        // Both requested: exactly one goes.
        val both = deleter.delete(listOf(request(a, "g"), request(b, "g")), groups)
        assertEquals(1, both.deleted.size)
        assertEquals(1, both.skipped.size)
        assertEquals("It is the last remaining copy", both.skipped[0].reason)
        assertEquals(1, listOf(a, b).count { it.exists() })
    }

    @Test fun aDuplicateStaysWhenItsOtherCopyChangedOrVanished() {
        val content = bytes(3000, 2)
        val a = file("Download/a.bin", content)
        val b = file("Music/b.bin", content)
        val c = file("Movies/c.bin", content)
        val groups = mapOf("g" to listOf(entry(a), entry(b), entry(c)))
        val requestA = request(a, "g")
        val deleter = SafeDeleter(root)

        // The copies that were meant to stay are edited and removed after the scan.
        b.writeBytes(bytes(3000, 9))
        assertTrue(c.delete())
        assertEquals("It is the last remaining copy", deleter.refusal(requestA, groups))
        assertTrue(deleter.delete(listOf(requestA), groups).deleted.isEmpty())
        assertTrue(a.exists())

        // An unknown group is refused as well.
        assertEquals("Its other copies could not be verified", deleter.refusal(request(a, "unknown"), groups))
        // With an intact other copy it goes.
        val d = file("Movies/d.bin", content)
        val fresh = mapOf("g" to listOf(entry(a), entry(d)))
        assertEquals(1, deleter.delete(listOf(request(a, "g")), fresh).deleted.size)
        assertTrue(d.exists())
    }

    @Test fun theAppsOwnDataIsOffLimits() {
        val own = file("AppData/records.db", bytes(100, 1))
        val other = file("Download/x.bin", bytes(100, 2))
        val deleter = SafeDeleter(root, forbidden = listOf(File(root, "AppData")))
        val report = deleter.delete(listOf(request(own), request(other)))
        assertEquals(listOf(other.path), report.deleted.map { it.path })
        assertEquals("Protected: it belongs to AD ONE's own data", report.skipped.single().reason)
        assertTrue(own.exists())
    }

    @Test fun stoppingADeleteReportsWhatWasDone() {
        val files = (1..4).map { file("Download/f$it.bin", bytes(100, it)) }
        var polls = 0
        val report = SafeDeleter(root).delete(files.map { request(it) }, shouldStop = { ++polls > 2 })
        assertTrue(report.cancelled)
        assertEquals(2, report.deleted.size)
        assertEquals(2, report.notAttempted)
        assertEquals(2, files.count { it.exists() })
        assertEquals(200L, report.deletedBytes)
    }

    @Test fun scanResultIsCorrectedAfterADelete() {
        val big = file("Download/big.bin", bytes(5000, 1))
        file("Download/other.bin", bytes(3000, 2))
        val scan = StorageScanner(ScanLimits(largeMinBytes = 1000)).scan(root)
        val report = SafeDeleter(root).delete(listOf(request(big)))
        val after = scan.afterDeletion(report.deleted)
        assertEquals(3000L, after.totalBytes)
        assertEquals(3000L, after.tree.size)
        assertEquals(3000L, StorageTree.find(after.tree, after.rootPath, File(root, "Download").path)!!.size)
        assertEquals(1, after.large.size)
        assertEquals(1L, after.totalFiles)
    }

    // ── AD ONE's own cache ──

    @Test fun clearsOnlyTheCacheFolders() {
        val data = tmp.newFolder("appdata").canonicalFile
        val cache = File(data, "cache").apply { mkdirs() }
        val files = File(data, "files").apply { mkdirs() }
        File(cache, "a.tmp").writeBytes(bytes(300, 1))
        File(cache, "share/sub").mkdirs()
        File(cache, "share/sub/b.pdf").writeBytes(bytes(700, 2))
        val record = File(files, "safety/copy.adone").apply { parentFile!!.mkdirs(); writeBytes(bytes(900, 3)) }

        val own = OwnCache(listOf(cache), never = listOf(files, File(files, "safety")))
        assertEquals(1000L, own.size())
        assertEquals(1000L, own.clear())
        assertEquals(0L, own.size())
        assertTrue(cache.exists())
        assertEquals(0, cache.list()!!.size)
        assertTrue(record.exists())
    }

    @Test fun aCachePathThatOverlapsUserDataIsIgnored() {
        val data = tmp.newFolder("appdata2").canonicalFile
        val files = File(data, "files").apply { mkdirs() }
        val record = File(files, "safety/copy.adone").apply { parentFile!!.mkdirs(); writeBytes(bytes(900, 3)) }

        // The "cache" is the data folder itself, the files folder, or a folder inside it: none may be cleared.
        for (wrong in listOf(data, files, File(files, "safety"))) {
            val own = OwnCache(listOf(wrong), never = listOf(files))
            assertTrue(own.roots().isEmpty())
            assertEquals(0L, own.clear())
        }
        assertTrue(record.exists())
    }
}
