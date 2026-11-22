package com.adone.app

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.adone.app.core.backup.VaultBridge
import com.adone.app.core.database.AppDatabase
import com.adone.app.core.database.entity.DocumentFile
import com.adone.app.core.database.entity.Note
import com.adone.app.core.database.entity.Receipt
import com.adone.app.core.database.entity.Recording
import com.adone.app.core.database.entity.WalletCard
import com.adone.app.core.di.AppContainer
import com.adone.app.core.files.FileStore
import com.adone.app.core.security.WrongPassphraseException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** End-to-end backup and restore of records AND private files through the real BackupManager and FileStore. */
@RunWith(AndroidJUnit4::class)
class BackupWithFilesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: AppDatabase
    private lateinit var c: AppContainer
    private val pass = "files backup pass".toCharArray()
    private val vault = VaultBridge(decrypt = { it.removePrefix("ENC:") }, encrypt = { "ENC:$it" })
    private lateinit var backupFile: File

    private fun bytes(n: Int, seed: Int) = ByteArray(n) { ((it * 17 + seed) % 253).toByte() }
    private fun put(area: FileStore.Area, name: String, data: ByteArray): File = c.fileStore.file(area, name).apply { writeBytes(data) }
    private fun wipeFiles() { c.fileStore.wipeAll(); File(context.filesDir, "restore_staging").deleteRecursively() }

    @Before fun setUp() {
        db = AppDatabase.inMemory(context)
        c = AppContainer(context, db)
        wipeFiles()
        backupFile = File(context.cacheDir, "backup-test.adone").apply { delete() }
    }

    @After fun tearDown() { wipeFiles(); backupFile.delete(); db.close() }

    private suspend fun seed(): Map<String, ByteArray> {
        val pdf = bytes(200_000, 1); val photo = bytes(70_000, 2); val audio = bytes(64 * 1024 * 3, 3); val idPic = bytes(5_000, 4)
        put(FileStore.Area.DOCUMENTS, "doc-1.pdf", pdf); put(FileStore.Area.RECEIPTS, "rcpt-1.jpg", photo)
        put(FileStore.Area.RECORDINGS, "rec-1.m4a", audio); put(FileStore.Area.WALLET, "id-1.bin", idPic)
        db.documentFileDao().upsert(DocumentFile(id = "d1", title = "Scan", fileName = "doc-1.pdf", sizeBytes = pdf.size.toLong()))
        db.receiptDao().upsert(Receipt(id = "r1", merchant = "Shop", date = 20000, totalMinor = 12345, imageFile = "rcpt-1.jpg"))
        db.recordingDao().upsert(Recording(id = "a1", title = "Memo", fileName = "rec-1.m4a", durationMs = 9000))
        db.walletCardDao().upsert(WalletCard(id = "w1", cipher = "ENC:{\"title\":\"PAN\",\"front\":\"id-1.bin\"}"))
        db.noteDao().upsert(Note(id = "n1", title = "Keep me"))
        return mapOf("doc-1.pdf" to pdf, "rcpt-1.jpg" to photo, "rec-1.m4a" to audio, "id-1.bin" to idPic)
    }

    @Test fun recordsAndFilesSurviveAFullBackupAndRestore() = runBlocking {
        val original = seed()
        val written = c.backupManager.backupTo(Uri.fromFile(backupFile), pass, vault, includeFiles = true)
        assertEquals(4, written)
        assertFalse("file names must not be readable in the backup", backupFile.readBytes().toString(Charsets.ISO_8859_1).contains("doc-1.pdf"))

        // Lose everything, and leave a stray file that the backup does not contain.
        c.snapshotCodec.wipeAll(); wipeFiles()
        put(FileStore.Area.DOCUMENTS, "stray.pdf", bytes(10, 9))

        val result = c.backupManager.restoreFrom(Uri.fromFile(backupFile), pass, vault)
        assertTrue(result.filesIncluded)
        assertEquals(4, result.filesRestored)
        assertEquals("Keep me", db.noteDao().get("n1")!!.title)
        assertEquals("doc-1.pdf", db.documentFileDao().get("d1")!!.fileName)
        assertEquals("ENC:{\"title\":\"PAN\",\"front\":\"id-1.bin\"}", db.walletCardDao().get("w1")!!.cipher)
        assertArrayEquals(original["doc-1.pdf"], c.fileStore.file(FileStore.Area.DOCUMENTS, "doc-1.pdf").readBytes())
        assertArrayEquals(original["rcpt-1.jpg"], c.fileStore.file(FileStore.Area.RECEIPTS, "rcpt-1.jpg").readBytes())
        assertArrayEquals(original["rec-1.m4a"], c.fileStore.file(FileStore.Area.RECORDINGS, "rec-1.m4a").readBytes())
        assertArrayEquals(original["id-1.bin"], c.fileStore.file(FileStore.Area.WALLET, "id-1.bin").readBytes())
        assertFalse("files not in the backup are replaced away", c.fileStore.file(FileStore.Area.DOCUMENTS, "stray.pdf").exists())
        assertFalse("staging folder is cleaned up", File(context.filesDir, "restore_staging").exists())
    }

    @Test fun aTruncatedBackupChangesNothing() = runBlocking {
        seed()
        c.backupManager.backupTo(Uri.fromFile(backupFile), pass, vault, includeFiles = true)
        val cut = File(context.cacheDir, "cut.adone").apply { writeBytes(backupFile.readBytes().let { it.copyOf(it.size - 40_000) }) }
        // Change local state after the backup so we can see it is left alone.
        db.noteDao().upsert(Note(id = "n2", title = "Made after the backup"))
        val localDoc = bytes(123, 77); put(FileStore.Area.DOCUMENTS, "doc-1.pdf", localDoc)
        try {
            try { c.backupManager.restoreFrom(Uri.fromFile(cut), pass, vault); fail("a truncated backup must be rejected") } catch (e: java.io.IOException) { }
            assertNotNull("database untouched", db.noteDao().get("n2"))
            assertArrayEquals("files untouched", localDoc, c.fileStore.file(FileStore.Area.DOCUMENTS, "doc-1.pdf").readBytes())
            assertFalse(File(context.filesDir, "restore_staging").exists())
        } finally { cut.delete() }
    }

    @Test fun aWrongPassphraseChangesNothing() = runBlocking {
        seed()
        c.backupManager.backupTo(Uri.fromFile(backupFile), pass, vault, includeFiles = true)
        db.noteDao().upsert(Note(id = "n2", title = "Made after the backup"))
        try { c.backupManager.restoreFrom(Uri.fromFile(backupFile), "not the passphrase".toCharArray(), vault); fail("must be rejected") } catch (e: WrongPassphraseException) { }
        assertNotNull(db.noteDao().get("n2"))
        assertTrue(c.fileStore.file(FileStore.Area.RECORDINGS, "rec-1.m4a").exists())
    }

    @Test fun walletPicturesTravelOnlyTogetherWithTheUnlockedVault() = runBlocking {
        val original = seed()
        // Backup made while the vault is locked: neither wallet rows nor wallet pictures are in it.
        val written = c.backupManager.backupTo(Uri.fromFile(backupFile), pass, vault = null, includeFiles = true)
        assertEquals("wallet picture is left out", 3, written)

        // Restoring it (locked or unlocked) must not tear the local wallet pictures away from their rows.
        val localPic = c.fileStore.file(FileStore.Area.WALLET, "id-1.bin")
        c.backupManager.restoreFrom(Uri.fromFile(backupFile), pass, vault = null)
        assertTrue("local wallet picture kept", localPic.exists())
        assertArrayEquals(original["id-1.bin"], localPic.readBytes())
        assertNotNull("local wallet row kept", db.walletCardDao().get("w1"))

        // A full backup restored while the vault is LOCKED: wallet rows are skipped, so the pictures must be too.
        c.backupManager.backupTo(Uri.fromFile(backupFile), pass, vault, includeFiles = true)
        val changed = bytes(99, 55); localPic.writeBytes(changed)
        val result = c.backupManager.restoreFrom(Uri.fromFile(backupFile), pass, vault = null)
        assertTrue(result.vaultRowsSkipped > 0)
        assertArrayEquals("wallet pictures on this phone are not replaced when their rows were skipped", changed, localPic.readBytes())
    }

    @Test fun recordsOnlyBackupLeavesLocalFilesAlone() = runBlocking {
        val original = seed()
        assertEquals(0, c.backupManager.backupTo(Uri.fromFile(backupFile), pass, vault, includeFiles = false))
        val result = c.backupManager.restoreFrom(Uri.fromFile(backupFile), pass, vault)
        assertFalse(result.filesIncluded)
        assertArrayEquals(original["doc-1.pdf"], c.fileStore.file(FileStore.Area.DOCUMENTS, "doc-1.pdf").readBytes())
        assertEquals("Shop", db.receiptDao().get("r1")!!.merchant)
    }

    @Test fun olderSingleBlobBackupsStillRestore() = runBlocking {
        seed()
        backupFile.writeBytes(c.backupManager.snapshotBytes(pass, vault)) // the 1.1.0 / 1.2.0 format
        c.snapshotCodec.wipeAll()
        assertNull(db.noteDao().get("n1"))
        val result = c.backupManager.restoreFrom(Uri.fromFile(backupFile), pass, vault)
        assertFalse(result.filesIncluded)
        assertEquals("Keep me", db.noteDao().get("n1")!!.title)
    }

    @Test fun filesWhoseRecordsAreGoneAreCleanedUpButRecentOnesAreLeftAlone() = runBlocking {
        seed()
        val old = System.currentTimeMillis() - 60 * 60 * 1000
        val orphan = put(FileStore.Area.DOCUMENTS, "orphan.pdf", bytes(10, 1)).apply { setLastModified(old) }
        val inProgress = put(FileStore.Area.RECORDINGS, "being-recorded.m4a", bytes(10, 2)) // just written, no row yet
        c.fileStore.file(FileStore.Area.DOCUMENTS, "doc-1.pdf").setLastModified(old)
        c.fileStore.file(FileStore.Area.RECEIPTS, "rcpt-1.jpg").setLastModified(old)
        db.receiptDao().softDelete("r1") // the delete arrived by sync: the row is a tombstone, the photo is still on disk

        val removed = c.fileJanitor.clean()
        assertEquals(2, removed)
        assertFalse(orphan.exists())
        assertFalse("photo of a deleted receipt is removed", c.fileStore.file(FileStore.Area.RECEIPTS, "rcpt-1.jpg").exists())
        assertTrue("a file still referenced is kept", c.fileStore.file(FileStore.Area.DOCUMENTS, "doc-1.pdf").exists())
        assertTrue("a file being written right now is kept", inProgress.exists())
        assertTrue("wallet pictures are never touched by the janitor", c.fileStore.file(FileStore.Area.WALLET, "id-1.bin").exists())
    }
}
