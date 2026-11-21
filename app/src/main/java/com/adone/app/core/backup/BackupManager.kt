package com.adone.app.core.backup

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.adone.app.core.database.AppDatabase
import com.adone.app.core.datastore.SettingsStore
import com.adone.app.core.reminders.ReminderCenter
import com.adone.app.core.security.PassphraseCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Encrypted backup / restore and plain CSV export. All file access goes through the Storage Access Framework. */
class BackupManager(
    private val context: Context,
    private val codec: SnapshotCodec,
    private val settings: SettingsStore,
    private val reminderCenter: ReminderCenter,
) {
    companion object {
        const val EXTENSION = "adone"
        const val MIME = "application/octet-stream"
        private const val MAX_BACKUP_BYTES = 200L * 1024 * 1024
        private const val KEEP_AUTO_BACKUPS = 7
        fun suggestedName(): String = "adone-backup-${LocalDate.now()}.$EXTENSION"
    }

    suspend fun snapshotBytes(passphrase: CharArray, vault: VaultBridge?): ByteArray = withContext(Dispatchers.IO) {
        val json = codec.export(settings.deviceId(), vault)
        PassphraseCrypto.encrypt(json.toString().toByteArray(Charsets.UTF_8), passphrase)
    }

    /** Writes an encrypted backup to [uri]. Throws IOException when the destination cannot be written. */
    suspend fun backupTo(uri: Uri, passphrase: CharArray, vault: VaultBridge?) = withContext(Dispatchers.IO) {
        val bytes = snapshotBytes(passphrase, vault)
        val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot open the backup destination")
        out.use { it.write(bytes) }
        settings.setBackupResult(System.currentTimeMillis(), "OK")
    }

    fun parseSnapshot(bytes: ByteArray, passphrase: CharArray): JSONObject {
        val plain = PassphraseCrypto.decrypt(bytes, passphrase)
        return try {
            JSONObject(String(plain, Charsets.UTF_8))
        } catch (e: JSONException) {
            throw SnapshotFormatException("Backup file is damaged")
        }
    }

    /**
     * Replaces all local data with the backup. The snapshot is fully decrypted and validated before
     * anything is deleted, and the import is one transaction, so a bad file cannot destroy local data.
     */
    suspend fun restoreFrom(uri: Uri, passphrase: CharArray, vault: VaultBridge?): ImportResult = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open the backup file")
        val bytes = input.use { stream ->
            val buf = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(64 * 1024)
            while (true) {
                val n = stream.read(chunk)
                if (n < 0) break
                buf.write(chunk, 0, n)
                if (buf.size() > MAX_BACKUP_BYTES) throw IOException("Backup file is too large")
            }
            buf.toByteArray()
        }
        val snapshot = parseSnapshot(bytes, passphrase)
        val result = codec.import(snapshot, SnapshotCodec.Mode.REPLACE, vault, restoreStamp = System.currentTimeMillis())
        reminderCenter.rescheduleAll(deliverOverdue = false)
        result
    }

    /** Daily unattended backup into a user-chosen folder. The vault is excluded (it cannot be read while locked). */
    suspend fun autoBackup(folderUri: Uri, passphrase: CharArray) = withContext(Dispatchers.IO) {
        val dir = DocumentFile.fromTreeUri(context, folderUri) ?: throw IOException("Backup folder is not accessible")
        if (!dir.canWrite()) throw IOException("Backup folder is not writable")
        val name = suggestedName()
        dir.findFile(name)?.delete()
        val file = dir.createFile(MIME, name) ?: throw IOException("Cannot create the backup file")
        val bytes = snapshotBytes(passphrase, vault = null)
        (context.contentResolver.openOutputStream(file.uri, "wt") ?: throw IOException("Cannot write the backup file"))
            .use { it.write(bytes) }
        // Retention: keep only the most recent automatic backups.
        dir.listFiles()
            .filter { it.name?.startsWith("adone-backup-") == true && it.name?.endsWith(".$EXTENSION") == true }
            .sortedByDescending { it.name }
            .drop(KEEP_AUTO_BACKUPS)
            .forEach { it.delete() }
    }

    /** Unencrypted, human-readable export: a ZIP with one CSV per table. The vault is never exported in plaintext. */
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
