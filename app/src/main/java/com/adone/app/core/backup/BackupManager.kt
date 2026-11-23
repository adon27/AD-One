package com.adone.app.core.backup

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.adone.app.core.database.AppDatabase
import com.adone.app.core.datastore.SettingsStore
import com.adone.app.core.files.FileStore
import com.adone.app.core.reminders.ReminderCenter
import com.adone.app.core.security.CryptoManager
import com.adone.app.core.security.PassphraseCrypto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
import java.time.LocalDateTime
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** What one backup run wrote. [entries] is the number of archive entries, used to verify the file afterwards. */
data class BackupReport(val files: Int, val toolItems: Int, val toolSkipped: Int, val entries: Int)

/** What an automatic backup contains and how many copies stay in the folder. */
data class AutoBackupOptions(val includeToolData: Boolean = true, val includeFiles: Boolean = false, val keep: Int = AutoBackupRules.DEFAULT_KEEP)

/**
 * Result of [BackupManager.runAutoBackup]. [attempted] is false when automatic backup is simply not set up
 * (nothing to report); otherwise [ok] and a [message] fit to show to the user.
 */
data class AutoBackupOutcome(val attempted: Boolean, val ok: Boolean, val message: String)

/**
 * Encrypted backup / restore and plain CSV export. All file access goes through the Storage Access Framework.
 *
 * Backups are written as a streaming ADONE3 archive ([BackupArchive]) holding the database snapshot,
 * optionally the app's private files, and the tools' own data ([ToolData]). Older single-blob backups
 * (ADONE1 / ADONE2, records only) and ADONE3 archives without tool data still restore.
 */
class BackupManager(
    private val context: Context,
    private val codec: SnapshotCodec,
    private val settings: SettingsStore,
    private val reminderCenter: ReminderCenter,
    private val files: FileStore = FileStore(context),
    private val janitor: com.adone.app.core.files.FileJanitor? = null,
    /** Keystore key for settings: unwraps the stored automatic-backup passphrase and re-wraps [ToolData.Dir.keystoreFiles]. */
    private val prefsCrypto: CryptoManager? = null,
) {
    companion object {
        const val EXTENSION = "adone"
        const val MIME = "application/octet-stream"
        private const val MAX_LEGACY_BACKUP_BYTES = 200L * 1024 * 1024
        private const val MAX_SNAPSHOT_BYTES = 256L * 1024 * 1024
        private const val STAGING_DIR = "restore_staging"
        private const val TOOL_STAGING = "tooldata"

        /** File areas that travel with a backup. TEMP never does. */
        val BACKUP_AREAS = listOf(FileStore.Area.DOCUMENTS, FileStore.Area.RECEIPTS, FileStore.Area.RECORDINGS, FileStore.Area.WALLET)

        fun suggestedName(): String = "adone-backup-${LocalDate.now()}.$EXTENSION"

        /** One automatic backup at a time: the scheduled job and "Back up now" share the folder and its retention. */
        private val autoLock = Mutex()
    }

    /**
     * Number and total size of the private files a backup "with files" would contain. Automatic backups run
     * with the vault locked and therefore never carry the ID wallet pictures: pass [includeWallet] = false for them.
     */
    fun fileStats(includeWallet: Boolean = true): Pair<Int, Long> {
        var count = 0; var bytes = 0L
        for (area in if (includeWallet) BACKUP_AREAS else BACKUP_AREAS - FileStore.Area.WALLET) {
            files.dir(area).listFiles()?.forEach { if (it.isFile) { count++; bytes += it.length() } }
        }
        return count to bytes
    }

    /** Number and total size of the tool-data files ([ToolData.DIRS]) a backup would contain. */
    fun toolDataStats(): Pair<Int, Long> = try {
        ToolData.collect(context.filesDir).let { it.items.size to it.bytes }
    } catch (e: Exception) {
        0 to 0L
    }

    private fun gzip(bytes: ByteArray): ByteArray =
        ByteArrayOutputStream().also { bos -> GZIPOutputStream(bos).use { it.write(bytes) } }.toByteArray()

    /** Single-blob snapshot (records only). Used by sync, which has its own transport format. */
    suspend fun snapshotBytes(passphrase: CharArray, vault: VaultBridge?): ByteArray = withContext(Dispatchers.IO) {
        val json = codec.export(settings.deviceId(), vault)
        PassphraseCrypto.encrypt(json.toString().toByteArray(Charsets.UTF_8), passphrase)
    }

    /** Writes the tool-data section: the manifest first, then every store file and preference file. Returns written to skipped. */
    private fun writeToolData(w: BackupArchive.Writer): Pair<Int, Int> {
        var written = 0
        val collected = ToolData.collect(context.filesDir)
        var skipped = collected.skipped
        val prefs = LinkedHashMap<String, ByteArray>()
        for (p in ToolData.PREFS) {
            val bytes = try {
                ToolPrefsCodec.encode(context.getSharedPreferences(p.name, Context.MODE_PRIVATE).all)
            } catch (e: Exception) {
                null
            }
            // A preference file that cannot be read or is absurdly large is left out of the manifest too,
            // so a restore leaves the one on the phone alone instead of emptying it.
            if (bytes == null || bytes.size > p.maxBytes) skipped++ else prefs[p.name] = bytes
        }
        w.entry(BackupArchive.KIND_TOOL, ToolData.AREA_MANIFEST, "", ToolData.manifest(ToolData.DIRS.map { it.name }, prefs.keys))
        for (item in collected.items) {
            // Read whole (they are small and capped): the stores replace their files while the app runs, so a
            // size taken before streaming could be wrong a moment later.
            val bytes: ByteArray? = try {
                if (item.keystore) prefsCrypto?.decrypt(item.file.readText(Charsets.UTF_8)) else item.file.readBytes()
            } catch (e: Exception) {
                null // gone meanwhile, unreadable, or encrypted under a key that no longer exists
            }
            if (bytes == null || bytes.size > item.dir.maxFileBytes) { skipped++; continue }
            w.entry(BackupArchive.KIND_TOOL, item.area, item.path, bytes)
            written++
        }
        for ((name, bytes) in prefs) {
            w.entry(BackupArchive.KIND_TOOL, ToolData.PREFS_PREFIX + name, "", bytes)
            written++
        }
        return written to skipped
    }

    private suspend fun writeArchive(
        out: java.io.OutputStream, passphrase: CharArray, vault: VaultBridge?, includeFiles: Boolean, includeToolData: Boolean,
    ): BackupReport {
        val w = try {
            BackupArchive.Writer(out.buffered(), passphrase)
        } catch (e: Throwable) {
            try { out.close() } catch (ignored: IOException) { }
            throw e
        }
        try {
            val json = codec.export(settings.deviceId(), vault).put("filesIncluded", includeFiles).put("toolDataIncluded", includeToolData)
            var count = 0
            var tool = 0 to 0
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
            if (includeToolData) tool = writeToolData(w)
            val entries = w.entries
            w.close()
            return BackupReport(count, tool.first, tool.second, entries)
        } catch (e: Throwable) {
            // No end marker and no final frame: a half-written file can never be mistaken for a complete backup.
            w.abort()
            throw e
        }
    }

    /**
     * Writes an encrypted backup to [uri]. With [includeFiles] the scans, PDFs, receipt photos, recordings and
     * (already encrypted) ID wallet pictures are streamed into the same file; with [includeToolData] the tools'
     * own stores and preferences ([ToolData]) are added.
     */
    suspend fun backupWithReport(
        uri: Uri, passphrase: CharArray, vault: VaultBridge?, includeFiles: Boolean = true, includeToolData: Boolean = true,
    ): BackupReport = withContext(Dispatchers.IO) {
        val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot open the backup destination")
        val report = writeArchive(out, passphrase, vault, includeFiles, includeToolData)
        settings.setBackupResult(System.currentTimeMillis(), "OK")
        report
    }

    /** As [backupWithReport]; returns the number of files written. */
    suspend fun backupTo(uri: Uri, passphrase: CharArray, vault: VaultBridge?, includeFiles: Boolean = true): Int =
        backupWithReport(uri, passphrase, vault, includeFiles).files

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
     * Nothing local is touched until the whole file has been read and authenticated: files and tool data are
     * first extracted into a private staging folder, the database import is one transaction, and only then
     * are the file areas and the tool folders swapped. A wrong passphrase, a damaged or a truncated file
     * therefore changes nothing.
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

    private fun applyPrefs(name: String, values: Map<String, Any>): Boolean {
        val editor = context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear()
        for ((key, v) in values) {
            when (v) {
                is String -> editor.putString(key, v)
                is Boolean -> editor.putBoolean(key, v)
                is Int -> editor.putInt(key, v)
                is Long -> editor.putLong(key, v)
                is Float -> editor.putFloat(key, v)
                is Set<*> -> editor.putStringSet(key, v.filterIsInstance<String>().toSet())
            }
        }
        return editor.commit()
    }

    private fun restoreArchive(input: InputStream, passphrase: CharArray, vault: VaultBridge?): ImportResult {
        val staging = File(context.filesDir, STAGING_DIR)
        staging.deleteRecursively()
        try {
            var snapshot: JSONObject? = null
            var staged = 0
            var unknownEntries = 0
            val allowedAreas = BACKUP_AREAS.associateBy { it.name }
            val tools = ToolData.Stager(File(staging, TOOL_STAGING))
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
                        // Tool data: staged (or skipped) by the registry's rules, never written anywhere else.
                        BackupArchive.KIND_TOOL -> tools.accept(entry.area, entry.name, entry.size, entry.stream)
                        // An entry kind from a newer version of the app: stepped over, and said so afterwards.
                        else -> unknownEntries++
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
            // Tool data last: each folder the backup lists is replaced as a whole by its copy from the backup.
            var toolRestored = 0
            var toolSkipped = unknownEntries
            val toolsIncluded = tools.present
            if (toolsIncluded) {
                val crypto = prefsCrypto
                val seal: ((ByteArray) -> ByteArray?)? = crypto?.let { c ->
                    { plain: ByteArray -> try { c.encrypt(plain).toByteArray(Charsets.UTF_8) } catch (e: Exception) { null } }
                }
                val done = tools.commit(context.filesDir, seal, ::applyPrefs)
                toolRestored = done.items
                toolSkipped += done.skipped
                ToolData.revision.value = ToolData.revision.value + 1
            }
            return result.copy(
                filesRestored = if (filesIncluded) staged else 0, filesIncluded = filesIncluded,
                toolDataIncluded = toolsIncluded, toolItemsRestored = toolRestored, toolItemsSkipped = toolSkipped,
            )
        } finally {
            staging.deleteRecursively()
        }
    }

    /** Re-opens a backup that was just written and reads it to its authenticated end. */
    private fun verifyWritten(uri: Uri, passphrase: CharArray, expectedEntries: Int) {
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("it cannot be opened again")
            val found = input.buffered().use { BackupArchive.verify(it, passphrase) }
            if (found.entries != expectedEntries) throw IOException("it holds ${found.entries} parts instead of $expectedEntries")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw IOException("The new backup could not be read back (${e.message ?: e.javaClass.simpleName}). It was removed; the older backups were kept.")
        }
    }

    /**
     * Unattended backup into a user-chosen folder. The vault cannot be read while locked, so vault,
     * authenticator and ID wallet entries (and wallet pictures) are never in it.
     *
     * The backup goes into a new file, is then re-opened and read to its authenticated end, and only after
     * that are older copies removed ([AutoBackupRules.toDelete]). If writing or verifying fails, the new file is
     * deleted and every older copy stays.
     */
    suspend fun autoBackup(folderUri: Uri, passphrase: CharArray, options: AutoBackupOptions = AutoBackupOptions()): BackupReport = withContext(Dispatchers.IO) {
        autoLock.withLock {
            val dir = DocumentFile.fromTreeUri(context, folderUri) ?: throw IOException("Backup folder is not accessible")
            if (!dir.canWrite()) throw IOException("Backup folder is not writable")
            val name = AutoBackupRules.newName(LocalDateTime.now())
            val file = dir.createFile(MIME, name) ?: throw IOException("Cannot create the backup file")
            val report = try {
                val out = context.contentResolver.openOutputStream(file.uri, "wt") ?: throw IOException("Cannot write the backup file")
                val written = writeArchive(out, passphrase, vault = null, includeFiles = options.includeFiles, includeToolData = options.includeToolData)
                verifyWritten(file.uri, passphrase, written.entries)
                written
            } catch (e: Throwable) {
                try { file.delete() } catch (ignored: Exception) { }
                throw e
            }
            // Retention, only now that the new copy is known to be good. A failure here leaves extra copies, never fewer.
            try {
                val listed = dir.listFiles()
                val doomed = AutoBackupRules.toDelete(listed.mapNotNull { it.name }, AutoBackupRules.keep(options.keep), file.name ?: name).toSet()
                listed.filter { f -> f.name?.let { n -> n in doomed } == true }.forEach { it.delete() }
            } catch (e: Exception) {
                // The backup itself succeeded.
            }
            report
        }
    }

    /**
     * One complete automatic backup with the stored folder, passphrase and options: used by the scheduled job
     * and by "Back up now". Records the result in settings and never throws for an ordinary failure.
     */
    suspend fun runAutoBackup(): AutoBackupOutcome {
        val s = settings.current()
        if (!s.autoBackupEnabled || s.backupFolderUri.isEmpty()) return AutoBackupOutcome(false, false, "Automatic backup is not set up.")
        val passphrase = (prefsCrypto?.decryptStringOrEmpty(s.backupPassphraseEnc) ?: "").toCharArray()
        try {
            if (passphrase.size < PassphraseCrypto.MIN_PASSPHRASE_LENGTH) {
                // The key that protected it is gone (restore onto another phone, lock screen removed): ask again.
                val message = "Backup passphrase is missing: turn automatic backup off and on again to enter it."
                settings.setBackupResult(System.currentTimeMillis(), message)
                return AutoBackupOutcome(true, false, message)
            }
            val options = AutoBackupOptions(s.autoBackupToolData, s.autoBackupFiles, AutoBackupRules.keep(s.autoBackupKeep))
            val report = autoBackup(Uri.parse(s.backupFolderUri), passphrase, options)
            settings.setAutoBackupSucceeded(System.currentTimeMillis())
            return AutoBackupOutcome(
                true, true,
                buildString {
                    append("Backup saved and verified")
                    if (options.includeFiles) append(", with ${report.files} file${if (report.files == 1) "" else "s"}")
                    if (options.includeToolData) append(", with tool data")
                    append(". Vault, authenticator and ID wallet entries are not in automatic backups.")
                    if (report.toolSkipped > 0) append(" ${report.toolSkipped} tool data item${if (report.toolSkipped == 1) " was" else "s were"} too large or unreadable and left out.")
                },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return failed(if (e is SecurityException) "AD ONE no longer has access to the backup folder. Choose it again." else e.message ?: "Automatic backup failed")
        } catch (e: OutOfMemoryError) {
            return failed("Automatic backup needed more memory than this phone could give")
        } finally {
            passphrase.fill('\u0000')
        }
    }

    private suspend fun failed(message: String): AutoBackupOutcome {
        val text = message.take(300)
        try { settings.setBackupResult(System.currentTimeMillis(), text) } catch (e: IOException) { }
        return AutoBackupOutcome(true, false, text)
    }

    /**
     * The text of the "no automatic backup for a week" warning when it is due now, else null. Records that it
     * was given, so the caller only has to show it. Safe to call at every app start.
     */
    suspend fun staleWarningDue(now: Long = System.currentTimeMillis()): String? {
        val s = settings.current()
        if (!s.autoBackupEnabled) return null
        if (s.autoBackupEnabledAt == 0L && s.lastAutoBackupOkAt == 0L) {
            // Switched on before this was tracked: the week starts now.
            settings.startAutoBackupClock(now)
            return null
        }
        if (!AutoBackupRules.isStale(true, s.autoBackupFrequency, s.lastAutoBackupOkAt, s.autoBackupEnabledAt, now)) return null
        if (!AutoBackupRules.shouldRemind(s.backupStaleWarnedAt, now)) return null
        settings.setBackupStaleWarned(now)
        val days = AutoBackupRules.daysWithout(s.lastAutoBackupOkAt, s.autoBackupEnabledAt, now)
        return buildString {
            append("No automatic backup has succeeded for $days days.")
            if (s.lastBackupStatus.isNotEmpty() && s.lastBackupStatus != "OK") append(" Last result: ${s.lastBackupStatus}")
            append(" Open Settings and use Back up now to see what is wrong.")
        }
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
