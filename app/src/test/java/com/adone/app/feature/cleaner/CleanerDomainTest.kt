package com.adone.app.feature.cleaner

import com.adone.app.feature.cleaner.domain.ByteSizes
import com.adone.app.feature.cleaner.domain.DeleteRequest
import com.adone.app.feature.cleaner.domain.DuplicateGroup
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
import com.adone.app.feature.cleaner.domain.ScanResult
import com.adone.app.feature.cleaner.domain.StorageTree
import com.adone.app.feature.cleaner.domain.TopN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanerDomainTest {
    private val day = 24L * 60 * 60 * 1000
    private val now = 400 * day
    private val settled = now - 2 * day

    private fun level(path: String, dir: Boolean = false) = ProtectedPaths.check(path, dir).level
    private fun junk(path: String, size: Long = 10, modified: Long = settled) = JunkRules.classifyFile(path, size, modified, now)

    // ── sizes ──

    @Test fun formatsSizes() {
        assertEquals("0 B", ByteSizes.format(0))
        assertEquals("0 B", ByteSizes.format(-5))
        assertEquals("1023 B", ByteSizes.format(1023))
        assertEquals("1 KB", ByteSizes.format(1024))
        assertEquals("2 KB", ByteSizes.format(1536))
        assertEquals("1 MB", ByteSizes.format(1024L * 1024))
        assertEquals("1 MB", ByteSizes.format(1024L * 1024 - 1))
        assertEquals("5 MB", ByteSizes.format(5L * 1024 * 1024))
        assertEquals("1.5 MB", ByteSizes.format(1024L * 1024 * 3 / 2))
        assertEquals("150 MB", ByteSizes.format(150L * 1024 * 1024))
        assertEquals("1.2 GB", ByteSizes.format(1_288_490_189L))
        assertEquals("1.5 TB", ByteSizes.format(1024L * 1024 * 1024 * 1024 * 3 / 2))
    }

    @Test fun labelsCountsAndTheDeleteButton() {
        assertEquals("1 file", ByteSizes.count(1))
        assertEquals("0 files", ByteSizes.count(0))
        assertEquals("3 items", ByteSizes.count(3, "item"))
        assertEquals("Delete 23 files, 1.2 GB", ByteSizes.deleteLabel(23, 1_288_490_189L))
        assertEquals("Delete 1 file, 1 KB", ByteSizes.deleteLabel(1, 1024))
    }

    @Test fun sortsFilesIntoKinds() {
        assertEquals(FileKind.IMAGES, FileKind.of("IMG_1.JPG"))
        assertEquals(FileKind.VIDEO, FileKind.of("clip.mp4"))
        assertEquals(FileKind.AUDIO, FileKind.of("song.flac"))
        assertEquals(FileKind.DOCUMENTS, FileKind.of("bill.pdf"))
        assertEquals(FileKind.ARCHIVES, FileKind.of("a.tar.gz"))
        assertEquals(FileKind.APKS, FileKind.of("app.apk"))
        assertEquals(FileKind.OTHER, FileKind.of("noextension"))
        assertEquals(FileKind.OTHER, FileKind.of(".hidden"))
        assertEquals("", FileKind.extension("trailing."))
    }

    // ── protected paths ──

    @Test fun androidFolderIsProtectedInAnyCase() {
        for (p in listOf("Android/data/com.x/cache/a.tmp", "Android/obb/x.obb", "Android/media/com.x/a.jpg", "android/a.log", "ANDROID/Media/b.tmp")) {
            assertEquals(p, PathLevel.PROTECTED, level(p))
        }
        assertEquals(PathLevel.PROTECTED, level("Android", dir = true))
        assertEquals(PathLevel.PROTECTED, level("Android/media", dir = true))
        // A folder that merely starts with the same letters is not the Android folder.
        assertEquals(PathLevel.OPEN, level("AndroidStudio/a.log"))
    }

    @Test fun traversalIsJudgedByWhereItReallyLeads() {
        assertEquals(PathLevel.PROTECTED, level("Download/../Android/data/x.tmp"))
        assertEquals(PathLevel.PROTECTED, level("Download\\..\\Android\\data\\x.tmp"))
        assertEquals(PathLevel.PROTECTED, level("Download/sub/../../android/x.tmp"))
        assertEquals(PathLevel.PROTECTED, level("../outside.tmp"))
        assertEquals(PathLevel.PROTECTED, level("Download/../../outside.tmp"))
        assertEquals(PathLevel.CAUTION, level("Download/../DCIM/a.tmp"))
        assertNull(ProtectedPaths.segments("a/../../b"))
        assertNull(ProtectedPaths.segments("a/b\u0000/c"))
        assertEquals(listOf("a", "c"), ProtectedPaths.segments("a/./b/../c"))
        assertTrue(ProtectedPaths.hasDotSegments("Download/../x"))
        assertTrue(ProtectedPaths.hasDotSegments("Download/./x"))
        assertFalse(ProtectedPaths.hasDotSegments("Download/..x/y.z"))
    }

    @Test fun hiddenFoldersAndFilesAreProtectedExceptTheJunkPatterns() {
        assertEquals(PathLevel.PROTECTED, level(".config/settings.json"))
        assertEquals(PathLevel.PROTECTED, level("Music/.cache/a.tmp"))
        assertEquals(PathLevel.PROTECTED, level("Music/.cache", dir = true))
        assertEquals(PathLevel.PROTECTED, level("Music/.secret.txt"))
        assertEquals(PathLevel.PROTECTED, level("Music/.nomedia"))
        assertEquals(PathLevel.PROTECTED, level("Movies/.thumbnails/.nomedia"))
        assertEquals(PathLevel.PROTECTED, level("Movies/.thumbnails/.inner/a.jpg"))
        assertEquals(PathLevel.OPEN, level("Movies/.thumbnails/12.jpg"))
        assertEquals(PathLevel.OPEN, level("Movies/.THUMBNAILS/.thumbdata3"))
        assertEquals(PathLevel.OPEN, level("Download/.trashed-1700000000-a.jpg"))
        assertEquals(PathLevel.OPEN, level("Download/.DS_Store"))
    }

    @Test fun keyWalletAndBackupFilesAreProtected() {
        for (ext in listOf("kdbx", "key", "pem", "p12", "jks", "keystore", "gpg", "asc", "adone")) {
            assertEquals(ext, PathLevel.PROTECTED, level("Download/secret.$ext"))
            assertEquals(ext, PathLevel.PROTECTED, level("Download/SECRET.${ext.uppercase()}"))
        }
        assertEquals(PathLevel.PROTECTED, level("Download/wallet.dat"))
        assertEquals(PathLevel.PROTECTED, level("Backups/Wallet.DAT"))
        assertEquals(PathLevel.OPEN, level("Download/keyboard.txt"))
        assertEquals(PathLevel.OPEN, level("Download/wallet.dat.txt"))
        // A folder is not a key file because of its name.
        assertEquals(PathLevel.OPEN, level("Download/old.key", dir = true))
    }

    @Test fun photosAndDocumentsAreCautionNeverOpen() {
        assertEquals(PathLevel.CAUTION, level("DCIM/Camera/a.jpg"))
        assertEquals(PathLevel.CAUTION, level("dcim/a.tmp"))
        assertEquals(PathLevel.CAUTION, level("Pictures/Screenshots/s.png"))
        assertEquals(PathLevel.CAUTION, level("Documents/tax.pdf"))
        assertEquals(PathLevel.CAUTION, level("DOCUMENTS/empty", dir = true))
        assertEquals(PathLevel.OPEN, level("Documents2/a.txt"))
        assertEquals(PathLevel.OPEN, level("Download/Pictures/a.png"))
    }

    @Test fun theRootAndTopLevelFoldersAreNeverDeleted() {
        assertEquals(PathLevel.PROTECTED, level("", dir = true))
        assertEquals(PathLevel.PROTECTED, level("/"))
        assertEquals(PathLevel.PROTECTED, level("Music", dir = true))
        assertEquals(PathLevel.PROTECTED, level("Download", dir = true))
        assertEquals(PathLevel.OPEN, level("Music/empty", dir = true))
        assertEquals(PathLevel.OPEN, level("loose.txt"))
    }

    @Test fun relativePathsAreOnlyGivenInsideTheRoot() {
        assertEquals("Download/a.zip", ProtectedPaths.relative("/storage/emulated/0", "/storage/emulated/0/Download/a.zip"))
        assertEquals("Download/a.zip", ProtectedPaths.relative("/storage/emulated/0/", "/storage/emulated/0/Download/a.zip"))
        assertEquals("", ProtectedPaths.relative("/storage/emulated/0", "/storage/emulated/0"))
        assertNull(ProtectedPaths.relative("/storage/emulated/0", "/storage/emulated/01/a.zip"))
        assertNull(ProtectedPaths.relative("/storage/emulated/0", "/storage/emulated"))
        assertNull(ProtectedPaths.relative("/storage/emulated/0", "/data/data/x"))
        assertEquals("Download/a.zip", ProtectedPaths.relative("C:\\tmp\\root", "C:\\tmp\\root\\Download\\a.zip"))
    }

    // ── junk ──

    @Test fun classifiesEveryJunkPattern() {
        assertEquals(JunkKind.TEMP_FILE, junk("Download/a.tmp"))
        assertEquals(JunkKind.TEMP_FILE, junk("Download/a.TEMP"))
        assertEquals(JunkKind.LOG_FILE, junk("Game/logs/app.log"))
        assertEquals(JunkKind.BACKUP_FILE, junk("Notes/data.bak"))
        assertEquals(JunkKind.PARTIAL_DOWNLOAD, junk("Download/movie.mp4.crdownload"))
        assertEquals(JunkKind.PARTIAL_DOWNLOAD, junk("Download/file.part"))
        assertEquals(JunkKind.THUMBNAIL, junk("Movies/.thumbnails/12.jpg"))
        assertEquals(JunkKind.SYSTEM_LEFTOVER, junk("Download/Thumbs.db"))
        assertEquals(JunkKind.SYSTEM_LEFTOVER, junk("Music/album/.DS_Store"))
        assertEquals(JunkKind.LOST_DIR, junk("LOST.DIR/1234"))
        assertEquals(JunkKind.EMPTY_FILE, junk("Download/empty.txt", size = 0))
        assertEquals(JunkKind.EXPIRED_TRASH, junk("Download/.trashed-${now / 1000 - 10}-a.jpg"))
    }

    @Test fun ordinaryAndProtectedFilesAreNotJunk() {
        assertNull(junk("Download/photo.jpg"))
        assertNull(junk("Download/report.pdf"))
        assertNull(junk("DCIM/Camera/a.tmp"))
        assertNull(junk("Pictures/.thumbnails/1.jpg"))
        assertNull(junk("Documents/old.bak"))
        assertNull(junk("Documents/empty.txt", size = 0))
        assertNull(junk("Android/data/com.x/cache/a.tmp"))
        assertNull(junk("Download/../Android/data/a.tmp"))
        assertNull(junk("Music/.cache/a.log"))
        assertNull(junk("Music/.nomedia", size = 0))
        assertNull(junk("Download/key.pem", size = 0))
        assertNull(junk("Download/backup.adone", size = 0))
        assertNull(junk("LOST.DIR"))
    }

    @Test fun filesStillBeingWrittenAreLeftAlone() {
        val fresh = now - 60_000
        assertNull(junk("Download/a.tmp", modified = fresh))
        assertNull(junk("Download/movie.crdownload", modified = fresh))
        assertNull(junk("Download/empty.txt", size = 0, modified = fresh))
        // Logs and thumbnails do not depend on age.
        assertEquals(JunkKind.LOG_FILE, junk("x/app.log", modified = fresh))
    }

    @Test fun trashIsJunkOnlyAfterItsExpiry() {
        assertNull(junk("Download/.trashed-${now / 1000 + 3600}-a.jpg"))
        assertNull(junk("Download/.trashed-abc-a.jpg"))
        assertNull(junk("Download/.trashed-a.jpg"))
        assertEquals(1_700_000_000_000L, JunkRules.trashedExpiry(".trashed-1700000000-IMG_1.jpg"))
        assertNull(JunkRules.trashedExpiry("trashed-1700000000-IMG_1.jpg"))
        assertNull(JunkRules.trashedExpiry(".trashed--5-x"))
    }

    @Test fun emptyFoldersAreJunkOnlyBelowTheTopLevelAndOutsideProtectedPlaces() {
        assertEquals(JunkKind.EMPTY_FOLDER, JunkRules.classifyEmptyFolder("Music/empty"))
        assertNull(JunkRules.classifyEmptyFolder("Music"))
        assertNull(JunkRules.classifyEmptyFolder(""))
        assertNull(JunkRules.classifyEmptyFolder("DCIM/empty"))
        assertNull(JunkRules.classifyEmptyFolder("Android/media/empty"))
        assertNull(JunkRules.classifyEmptyFolder("Music/.hidden"))
        assertNull(JunkRules.classifyEmptyFolder("Music/../../x/y"))
    }

    @Test fun installerIsRedundantOnlyWhenTheSameOrNewerIsInstalled() {
        assertTrue(JunkRules.apkRedundant(10, 10))
        assertTrue(JunkRules.apkRedundant(10, 11))
        assertFalse(JunkRules.apkRedundant(10, 9))
        assertFalse(JunkRules.apkRedundant(10, null))
    }

    @Test fun backupCopiesAreListedButNotTicked() {
        val items = listOf(
            JunkItem(FileEntry("/r/a.tmp", 1, 0), JunkKind.TEMP_FILE),
            JunkItem(FileEntry("/r/b.bak", 1, 0), JunkKind.BACKUP_FILE),
        )
        assertEquals(setOf("/r/a.tmp"), JunkRules.defaultSelection(items))
    }

    // ── large and old ──

    @Test fun filtersLargeFilesByThreshold() {
        val files = listOf(FileEntry("/r/a", 9 * LargeOld.MB, 0), FileEntry("/r/b", 50 * LargeOld.MB, 0), FileEntry("/r/c", 600 * LargeOld.MB, 0))
        assertEquals(listOf("/r/c", "/r/b", "/r/a"), LargeOld.large(files, 0).map { it.path })
        assertEquals(listOf("/r/c", "/r/b"), LargeOld.large(files, 50).map { it.path })
        assertEquals(listOf("/r/c"), LargeOld.large(files, 500).map { it.path })
        assertEquals(emptyList<String>(), LargeOld.large(emptyList(), 50).map { it.path })
        assertEquals(650 * LargeOld.MB, LargeOld.totalSize(files, setOf("/r/b", "/r/c", "/r/missing")))
        assertTrue(LargeOld.DEFAULT_THRESHOLD_MB in LargeOld.THRESHOLDS_MB)
    }

    @Test fun oldDownloadsAreOlderThanSixMonthsAndInDownloadOnly() {
        assertTrue(LargeOld.isOldDownload("Download/a.zip", now - 200 * day, now))
        assertTrue(LargeOld.isOldDownload("downloads/sub/a.zip", now - 200 * day, now))
        assertFalse(LargeOld.isOldDownload("Download/a.zip", now - 100 * day, now))
        assertFalse(LargeOld.isOldDownload("Download/a.zip", now - LargeOld.OLD_MILLIS, now))
        assertFalse(LargeOld.isOldDownload("Music/a.zip", now - 200 * day, now))
        assertFalse(LargeOld.isOldDownload("Music/Download/a.zip", now - 200 * day, now))
        assertFalse(LargeOld.isOldDownload("Download/a.zip", 0, now))
    }

    @Test fun topNKeepsTheLargestAndCountsTheRest() {
        val top = TopN<Long>(3) { it }
        listOf(5L, 1L, 9L, 7L, 3L).forEach { top.offer(it) }
        assertEquals(listOf(9L, 7L, 5L), top.toSortedList())
        assertEquals(2L, top.dropped)
        assertEquals(4L, top.droppedWeight)
        val none = TopN<Long>(0) { it }
        none.offer(4L)
        assertEquals(emptyList<Long>(), none.toSortedList())
        assertEquals(1L, none.dropped)
    }

    // ── duplicate selection ──

    private val root = "/r"
    private fun group(id: String, vararg files: Pair<String, Long>) = DuplicateGroup(id, 5000, files.map { FileEntry(it.first, 5000, it.second) })

    @Test fun onlyFilesOfTheSameSizeAndAtLeastOneKilobyteAreCandidates() {
        val files = listOf(FileEntry("/r/a", 2000, 0), FileEntry("/r/b", 2000, 0), FileEntry("/r/c", 3000, 0), FileEntry("/r/t1", 500, 0), FileEntry("/r/t2", 500, 0))
        val groups = DuplicateRules.sizeCandidates(files)
        assertEquals(1, groups.size)
        assertEquals(setOf("/r/a", "/r/b"), groups[0].map { it.path }.toSet())
    }

    @Test fun keepsTheOldestCopyOutsideDownloadAndSentFolders() {
        val g = group("g", "/r/Download/a.jpg" to 100L, "/r/Music/a.jpg" to 300L, "/r/Music/copy/a.jpg" to 200L)
        assertEquals("/r/Music/copy/a.jpg", DuplicateRules.keeper(g, root)?.path)
        assertEquals(setOf("/r/Download/a.jpg", "/r/Music/a.jpg"), DuplicateRules.defaultSelection(listOf(g), root))

        val sent = group("s", "/r/WhatsApp/Media/Sent/v.mp4" to 100L, "/r/Movies/v.mp4" to 900L)
        assertEquals("/r/Movies/v.mp4", DuplicateRules.keeper(sent, root)?.path)
        assertTrue(DuplicateRules.isLowValueLocation("WhatsApp/Media/SENT/v.mp4"))
        assertFalse(DuplicateRules.isLowValueLocation("Movies/sent.mp4"))
    }

    @Test fun threeCopiesInDownloadNeverAllSelected() {
        val g = group("g", "/r/Download/a (2).zip" to 300L, "/r/Download/a.zip" to 100L, "/r/Download/a (1).zip" to 200L)
        val selected = DuplicateRules.defaultSelection(listOf(g), root)
        assertEquals(setOf("/r/Download/a (2).zip", "/r/Download/a (1).zip"), selected)
        assertTrue(DuplicateRules.leavesSurvivors(listOf(g), selected))
        assertEquals(10_000L, DuplicateRules.reclaimable(listOf(g), selected))
        assertEquals(10_000L, DuplicateRules.totalReclaimable(listOf(g)))
    }

    @Test fun copiesInPhotosAndDocumentsAreNeverTickedByDefault() {
        val g = group("g", "/r/Music/a.jpg" to 100L, "/r/Pictures/a.jpg" to 200L, "/r/DCIM/a.jpg" to 300L)
        assertEquals(emptySet<String>(), DuplicateRules.defaultSelection(listOf(g), root))
        val h = group("h", "/r/DCIM/b.jpg" to 100L, "/r/Download/b.jpg" to 200L)
        assertEquals(setOf("/r/Download/b.jpg"), DuplicateRules.defaultSelection(listOf(h), root))
    }

    @Test fun atLeastOneCopySurvivesWhateverIsSelected() {
        val g = group("g", "/r/Download/a.zip" to 100L, "/r/Music/a.zip" to 200L, "/r/x/a.zip" to 300L)
        val h = group("h", "/r/p/b.zip" to 100L, "/r/q/b.zip" to 200L)
        val groups = listOf(g, h)
        val all = groups.flatMap { it.files }.map { it.path }.toSet()
        assertFalse(DuplicateRules.leavesSurvivors(groups, all))
        val safe = DuplicateRules.enforceSurvivors(groups, all, root)
        assertTrue(DuplicateRules.leavesSurvivors(groups, safe))
        assertEquals(all - setOf("/r/Music/a.zip", "/r/p/b.zip"), safe)
        // A selection that already leaves a copy is returned untouched.
        val partial = setOf("/r/Download/a.zip", "/r/q/b.zip")
        assertEquals(partial, DuplicateRules.enforceSurvivors(groups, partial, root))
        assertEquals(emptySet<String>(), DuplicateRules.enforceSurvivors(groups, emptySet(), root))
    }

    @Test fun groupsShrinkAfterDeletion() {
        val g = group("g", "/r/a" to 1L, "/r/b" to 2L, "/r/c" to 3L)
        val h = group("h", "/r/d" to 1L, "/r/e" to 2L)
        val left = DuplicateRules.afterDeletion(listOf(g, h), setOf("/r/a", "/r/d"))
        assertEquals(1, left.size)
        assertEquals(listOf("/r/b", "/r/c"), left[0].files.map { it.path })
        assertEquals(5000L, left[0].reclaimable)
    }

    // ── tree corrections ──

    private fun tree(): FolderNode {
        val rootNode = FolderNode("/r", "r", 0)
        val download = FolderNode("/r/Download", "Download", 1)
        val sub = FolderNode("/r/Download/sub", "sub", 2)
        sub.files = mutableListOf(FileEntry("/r/Download/sub/big.bin", 700, 0))
        sub.size = 1000; sub.fileCount = 3; sub.otherFileCount = 2; sub.otherFileSize = 300
        download.folders = mutableListOf(sub)
        download.files = mutableListOf(FileEntry("/r/Download/a.zip", 500, 0))
        download.size = 2000; download.fileCount = 5; download.otherFolderCount = 1; download.otherFolderSize = 500
        rootNode.folders = mutableListOf(download)
        rootNode.size = 2000; rootNode.fileCount = 5
        return rootNode
    }

    @Test fun removingAFileCorrectsEveryFolderAboveIt() {
        val t = tree()
        StorageTree.removeFile(t, "/r", "/r/Download/sub/big.bin", 700)
        assertEquals(1300L, t.size)
        assertEquals(4L, t.fileCount)
        val sub = StorageTree.find(t, "/r", "/r/Download/sub")!!
        assertEquals(300L, sub.size)
        assertTrue(sub.files.isEmpty())
        assertEquals(2L, sub.otherFileCount)

        // A file that was only counted, not kept, comes out of the "other files" figures.
        StorageTree.removeFile(t, "/r", "/r/Download/sub/small.bin", 100)
        assertEquals(1L, sub.otherFileCount)
        assertEquals(200L, sub.otherFileSize)

        // A file inside a folder that was folded away comes out of the "other folders" figure of its nearest kept ancestor.
        StorageTree.removeFile(t, "/r", "/r/Download/folded/x.bin", 400)
        val download = StorageTree.find(t, "/r", "/r/Download")!!
        assertEquals(100L, download.otherFolderSize)
        assertEquals(800L, t.size)

        // Paths outside the root change nothing.
        StorageTree.removeFile(t, "/r", "/elsewhere/x", 100)
        assertEquals(800L, t.size)
        assertNull(StorageTree.find(t, "/r", "/r/Nope"))
    }

    @Test fun afterDeletionPrunesEveryList() {
        val big = FileEntry("/r/Download/sub/big.bin", 700, 0)
        val zip = FileEntry("/r/Download/a.zip", 500, 0)
        val scan = ScanResult(
            rootPath = "/r", tree = tree(), kinds = mapOf(FileKind.OTHER to 1500L, FileKind.ARCHIVES to 500L),
            totalFiles = 5, totalFolders = 2, totalBytes = 2000,
            large = listOf(big, zip), oldDownloads = listOf(zip),
            junk = listOf(JunkItem(big, JunkKind.TEMP_FILE), JunkItem(FileEntry("/r/Download/sub", 0, 0), JunkKind.EMPTY_FOLDER, isDirectory = true)),
            apks = emptyList(), duplicateCandidates = listOf(big, zip),
        )
        val after = scan.afterDeletion(listOf(DeleteRequest(big.path, 700, 0)))
        assertEquals(listOf(zip), after.large)
        assertEquals(listOf(zip), after.duplicateCandidates)
        assertEquals(1, after.junk.size)
        assertEquals(1300L, after.totalBytes)
        assertEquals(4L, after.totalFiles)
        assertEquals(800L, after.kinds[FileKind.OTHER])
        assertEquals(500L, after.kinds[FileKind.ARCHIVES])
        assertEquals(1300L, after.tree.size)

        val afterFolder = after.afterDeletion(listOf(DeleteRequest("/r/Download/sub", 0, 0, isDirectory = true)))
        assertTrue(afterFolder.junk.isEmpty())
        assertNull(StorageTree.find(afterFolder.tree, "/r", "/r/Download/sub"))
        assertNotNull(StorageTree.find(afterFolder.tree, "/r", "/r/Download"))
        assertEquals(1L, afterFolder.totalFolders)
        assertTrue(scan.afterDeletion(emptyList()) === scan)
    }
}
