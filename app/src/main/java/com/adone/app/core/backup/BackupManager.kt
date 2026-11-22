package com.adone.app.core.backup

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.adone.app.core.database.AppDatabase
import com.adone.app.core.datastore.SettingsStore
import com.adone.app.core.files.FileStore
import com.adone.app.core.reminders.ReminderCenter
import com.adone.app.core.security.PassphraseCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.LocalDate
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Encrypted backup / restore and plain CSV export. All file access goes through the Storage Access Framework.
 *
 * Backups are written as a streaming ADONE3 archive ([BackupArchive]) holding the database snapshot and,
 * optionally, the app's private files. Older single-blob backups (ADONE1 / ADONE2, records only) still restore.
 */
class BackupManager(
    private val context: Context,
    private val codec: SnapshotCodec,
    private val settings: SettingsStore,
    private val reminderCenter: ReminderCenter,
    private val files: FileStore = FileStore(context),
    private val janitor: com.adone.app.core.files.FileJanitor? = null,
) {
    companion object {
        const val EXTENSION = "adone"
        const val MIME = "application/octet-stream"
        private const val MAX_LEGACY_BACKUP_BYTES = 200L * 1024 * 1024
        private const val MAX_SNAPSHOT_BYTES = 256L * 1024 * 1024
        private const val KEEP_AUTO_BACKUPS = 7
        private const val STAGING_DIR = "restore_staging"

        /** File areas that travel with a backup. TEMP never does. */
        val BACKUP_AREAS = listOf(FileStore.Area.DOCUMENTS, FileStore.Area.RECEIPTS, FileStore.Area.RECORDINGS, FileStore.Area.WALLET)

        fun suggestedName(): String = "adone-backup-${LocalDate.now()}.$EXTENSION"
    }

    /** Number and total size of the private files a backup "with files" would contain. */
    fun fileStats(): Pair<Int, Long> {
        var count = 0; var bytes = 0L
        for (area in BACKUP_AREAS) files.dir(area).listFiles()?.forEach { if (it.isFile) { count++; bytes += it.length() } }
        return count to bytes
    }

    private fun gzip(bytes: ByteArray): ByteArray =
        ByteArrayOutputStream().also { bos -> GZIPOutputStream(bos).use { it.write(bytes) } }.toByteArray()

    /** Single-blob snapshot (records only). Used by sync, which has its own transport format. */
    suspend fun snapshotBytes(passphrase: CharArray, vault: VaultBridge?): ByteArray = withContext(Dispatchers.IO) {
        val json = codec.export(settings.deviceId(), vault)
        PassphraseCrypto.encrypt(json.toString().toByteArray(Charsets.UTF_8), passphrase)
    }

    private suspend fun writeArchive(out: java.io.OutputStream, passphrase: CharArray, vault: VaultBridge?, includeFiles: Boolean): Int {
        val json = codec.export(settings.deviceId(), vault).put("filesIncluded", includeFiles)
        var count = 0
        BackupArchive.Writer(out.buffered(), passphrase).use { w ->
            w.snapshot(gzip(json.toString().toByteArray(Charsets.UTF_8)))
            if (includeFiles) {
                // Wallet pictures are only readable with the keys inside the wallet rows, and those rows are
                // exported only while the vault is unlocked: never write one without the other.
                for (area in if (vault != null) BACKUP_AREAS else BACKUP_AREAS - FileStore.Area.WALLET) {
                    files.dir(area).listFiles()?.filter { it.isFile }?.sortedBy { it.name }?.forEach { f ->
                        w.file(area.name, f); count++
                    }
                }
            }
        }
        return count
    }

    /**
     * Writes an encrypted backup to [uri]. With [includeFiles] the scans, PDFs, receipt photos, recordings and
     * (already encrypted) ID wallet pictures are streamed into the same file. Returns the number of files written.
     */
    suspend fun backupTo(uri: Uri, passphrase: CharArray, vault: VaultBridge?, includeFiles: Boolean = true): Int = withContext(Dispatchers.IO) {
        val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot open the backup destination")
        val count = writeArchive(out, passphrase, vault, includeFiles)
        settings.setBackupResult(System.currentTimeMillis(), "OK")
        count
    }

    fun parseSnapshot(bytes: ByteArray, passphrase: CharArray): JSONObject {
        val plain = PassphraseCrypto.decrypt(bytes, passphrase)
        return try {
            JSONObject(String(plain, Charsets.UTF_8))
        } catch (e: JSONException) {
            throw SnapshotFormatException("Backup file is damaged")
        }
    }

    private fun readBounded(input: InputStream, max: Long, what: String): ByteArray {
        val buf = ByteArrayOutputStream()
        val chunk = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(chunk)
            if (n < 0) break
            buf.write(chunk, 0, n)
            if (buf.size() > max) throw IOException("$what is too large")
        }
        return buf.toByteArray()
    }

    /**
     * Replaces all local data with the backup.
     *
     * Nothing local is touched until the whole file has been read and authenticated: files are first
     * extracted into a private staging folder, the database import is one transaction, and only then are
     * the file areas swapped. A wrong passphrase, a damaged or a truncated file therefore changes nothing.
     */
    suspend fun restoreFrom(uri: Uri, passphrase: CharArray, vault: VaultBridge?): ImportResult = withContext(Dispatchers.IO) {
        val raw = context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open the backup file")
        BufferedInputStream(raw).use { input ->
            input.mark(16)
            val head = ByteArray(6)
            var got = 0
            while (got < 6) { val n = input.read(head, got, 6 - got); if (n < 0) break; got += n }
            input.reset()
            val result = if (got == 6 && BackupArchive.isArchive(head)) restoreArchive(input, passphrase, vault)
            else {
                val snapshot = parseSnapshot(readBounded(input, MAX_LEGACY_BACKUP_BYTES, "Backup file"), passphrase)
                codec.import(snapshot, SnapshotCodec.Mode.REPLACE, vault, restoreStamp = System.currentTimeMillis())
            }
            reminderCenter.rescheduleAll(deliverOverdue = false)
            // Files whose records are gone after the restore are removed (P2SEC-09).
            janitor?.clean()
            result
        }
    }

    private fun restoreArchive(input: InputStream, passphrase: CharArray, vault: VaultBridge?): ImportResult {
        val staging = File(context.filesDir, STAGING_DIR)
        staging.deleteRecursively()
        try {
            var snapshot: JSONObject? = null
            var staged = 0
            val allowedAreas = BACKUP_AREAS.associateBy { it.name }
            BackupArchive.Reader(input, passphrase).use { reader ->
                while (true) {
                    val entry = reader.next() ?: break
                    when (entry.kind) {
                        BackupArchive.KIND_SNAPSHOT -> {
                            if (snapshot != null) throw SnapshotFormatException("Backup file is damaged (two snapshots)")
                            val gz = readBounded(entry.stream, MAX_SNAPSHOT_BYTES, "Backup data")
                            val plain = GZIPInputStream(ByteArrayInputStream(gz)).use { readBounded(it, PassphraseCrypto.MAX_PLAINTEXT_BYTES.toLong(), "Backup data") }
                            snapshot = try { JSONObject(String(plain, Charsets.UTF_8)) } catch (e: JSONException) { throw SnapshotFormatException("Backup file is damaged") }
                        }
                        BackupArchive.KIND_FILE -> {
                            // Area and name come from the file: accept only known areas and plain names (no paths).
                            val area = allowedAreas[entry.area] ?: throw SnapshotFormatException("Backup file is damaged (unknown file area)")
                            if (!BackupArchive.isSafeName(entry.name)) throw SnapshotFormatException("Backup file is damaged (bad file name)")
                            val dir = File(staging, area.dir).apply { mkdirs() }
                            val target = File(dir, entry.name)
                            if (target.parentFile?.canonicalPath != dir.canonicalPath) throw SnapshotFormatException("Backup file is damaged (bad file name)")
                            target.outputStream().use { out ->
                                val buf = ByteArray(64 * 1024)
                                var copied = 0L
                                while (true) {
                                    val n = entry.stream.read(buf)
                                    if (n < 0) break
                                    out.write(buf, 0, n); copied += n
                                }
                                if (copied != entry.size) throw IOException("Backup file is incomplete")
                            }
                            staged++
                        }
                    }
                }
            }
            // Reaching here means the archive's final frame was authenticated: the file is complete and untampered.
            val snap = snapshot ?: throw SnapshotFormatException("Backup contains no data")
            val filesIncluded = snap.optBoolean("filesIncluded", false)
            val result = codec.import(snap, SnapshotCodec.Mode.REPLACE, vault, restoreStamp = System.currentTimeMillis())
            if (filesIncluded) {
                for (area in BACKUP_AREAS) {
                    // Wallet pictures are replaced only together with the wallet rows (vault unlocked on both ends);
                    // otherwise the pictures on this phone and their keys would be torn apart.
                    if (area == FileStore.Area.WALLET && (vault == null || !snap.optBoolean("vaultIncluded", false))) continue
                    val live = files.dir(area)
                    live.listFiles()?.forEach { it.delete() }
                    File(staging, area.dir).listFiles()?.forEach { f ->
                        val dest = File(live, f.name)
                        if (!f.renameTo(dest)) { f.copyTo(dest, overwrite = true); f.delete() }
                    }
                }
            }
            return result.copy(filesRestored = if (filesIncluded) staged else 0, filesIncluded = filesIncluded)
        } finally {
            staging.deleteRecursively()
        }
    }

    /**
     * Daily unattended backup into a user-chosen folder: records only. The vault cannot be read while locked,
     * and files are left out so that seven rolling copies do not multiply their size.
     */
    suspend fun autoBackup(folderUri: Uri, passphrase: CharArray) = withContext(Dispatchers.IO) {
        val dir = DocumentFile.fromTreeUri(context, folderUri) ?: throw IOException("Backup folder is not accessible")
        if (!dir.canWrite()) throw IOException("Backup folder is not writable")
        val name = suggestedName()
        dir.findFile(name)?.delete()
        val file = dir.createFile(MIME, name) ?: throw IOException("Cannot create the backup file")
        val out = context.contentResolver.openOutputStream(file.uri, "wt") ?: throw IOException("Cannot write the backup file")
        writeArchive(out, passphrase, vault = null, includeFiles = false)
        // Retention: keep only the most recent automatic backups.
        dir.listFiles()
            .filter { it.name?.startsWith("adone-backup-") == true && it.name?.endsWith(".$EXTENSION") == true }
            .sortedByDescending { it.name }
            .drop(KEEP_AUTO_BACKUPS)
            .forEach { it.delete() }
    }

    /** Unencrypted, human-readable export: a ZIP with one CSV per table. Encrypted tables are never exported in plaintext. */
    suspend fun exportCsvZip(uri: Uri): Int = withContext(Dispatchers.IO) {
        val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot open the export destination")
        var count = 0
        ZipOutputStream(out.buffered()).use { zip ->
            for (table in AppDatabase.TABLES) {
                if (table in SnapshotCodec.ENCRYPTED_TABLES) continue
                zip.putNextEntry(ZipEntry("$table.csv"))
                val sb = StringBuilder()
                codec.tableToCsv(table, sb)
                zip.write(sb.toString().toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                count++
            }
        }
        count
    }
}
