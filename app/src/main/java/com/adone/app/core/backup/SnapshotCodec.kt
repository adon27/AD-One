package com.adone.app.core.backup

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import com.adone.app.core.database.AppDatabase
import org.json.JSONArray
import org.json.JSONObject

/** Pure last-writer-wins rule shared by sync and merge-restore (unit tested). */
object Lww {
    /**
     * Decides whether an incoming row replaces the local one.
     * Newer updatedAt wins. On an exact tie the lexicographically greater canonical content wins, so two
     * devices that edited the same row in the same millisecond still converge on the same value.
     */
    fun incomingWins(localUpdatedAt: Long?, incomingUpdatedAt: Long, localCanonical: String?, incomingCanonical: String): Boolean =
        when {
            localUpdatedAt == null -> true
            incomingUpdatedAt > localUpdatedAt -> true
            incomingUpdatedAt < localUpdatedAt -> false
            localCanonical == null -> true
            else -> incomingCanonical > localCanonical
        }

    /** Stable serialisation of a row: keys sorted, so equal rows give equal strings on every device. */
    fun canonical(row: JSONObject): String {
        val keys = row.keys().asSequence().toList().sorted()
        val sb = StringBuilder()
        for (k in keys) sb.append(k).append('=').append(if (row.isNull(k)) "\u0000" else row.get(k).toString()).append('\u0001')
        return sb.toString()
    }
}

/** Lets the codec move vault payloads between the device Keystore key and the snapshot. Requires an unlocked vault. */
class VaultBridge(val decrypt: (String) -> String, val encrypt: (String) -> String)

data class ImportResult(
    val rowsApplied: Int,
    val rowsSkipped: Int,
    /** Vault rows present in the snapshot that could not be imported because the vault was locked. */
    val vaultRowsSkipped: Int,
    /** Private files (documents, photos, recordings) put back by a restore; 0 for records-only backups. */
    val filesRestored: Int = 0,
    /** Whether the backup carried files at all. */
    val filesIncluded: Boolean = false,
    /** Whether the backup carried tool data (see [ToolData]); false for older backups, whose restore leaves tool data alone. */
    val toolDataIncluded: Boolean = false,
    /** Tool store files and preference files put in place by the restore. */
    val toolItemsRestored: Int = 0,
    /** Tool data entries not restored: unknown to this version, too large, or their folder could not be replaced. */
    val toolItemsSkipped: Int = 0,
)

class SnapshotFormatException(message: String) : Exception(message)

/**
 * Generic, table-driven snapshot of the whole database as JSON. Works for every table listed in
 * [AppDatabase.TABLES] because all of them share id / updatedAt / deleted columns.
 *
 * Vault rows are stored in the database encrypted with a device-bound Keystore key, which another
 * device cannot use. They are therefore only included when a [VaultBridge] is supplied (vault
 * unlocked); inside the snapshot their payload is plaintext, protected by the snapshot's own
 * passphrase encryption.
 */
class SnapshotCodec(private val db: AppDatabase) {
    companion object {
        const val FORMAT = 1
        const val VAULT_TABLE = "vault_items"

        /**
         * Tables whose `cipher` column is encrypted with the device-bound vault key (vault items,
         * authenticator accounts, ID wallet cards). They are exported only while the vault is unlocked.
         */
        val ENCRYPTED_TABLES: Set<String> = setOf(VAULT_TABLE, "totp_accounts", "wallet_cards")
        private const val VAULT_COLUMN = "cipher"
    }

    enum class Mode { REPLACE, MERGE }

    private fun rowToJson(c: Cursor): JSONObject {
        val o = JSONObject()
        for (i in 0 until c.columnCount) {
            val name = c.getColumnName(i)
            when (c.getType(i)) {
                Cursor.FIELD_TYPE_NULL -> o.put(name, JSONObject.NULL)
                Cursor.FIELD_TYPE_INTEGER -> o.put(name, c.getLong(i))
                Cursor.FIELD_TYPE_FLOAT -> o.put(name, c.getDouble(i))
                else -> o.put(name, c.getString(i))
            }
        }
        return o
    }

    fun export(deviceId: String, vault: VaultBridge?): JSONObject {
        val sdb = db.openHelper.readableDatabase
        val tables = JSONObject()
        for (table in AppDatabase.TABLES) {
            if (table in ENCRYPTED_TABLES && vault == null) continue
            val rows = JSONArray()
            sdb.query("SELECT * FROM `$table`").use { c ->
                while (c.moveToNext()) {
                    val row = rowToJson(c)
                    if (table in ENCRYPTED_TABLES) {
                        if (row.optInt("deleted") != 0 || row.optString(VAULT_COLUMN).isEmpty()) {
                            // Tombstones carry no secret: never decrypt or export deleted content.
                            row.put(VAULT_COLUMN, "")
                        } else {
                            // Re-wrap: Keystore ciphertext -> plaintext payload (the snapshot itself is encrypted).
                            try {
                                row.put(VAULT_COLUMN, vault!!.decrypt(row.getString(VAULT_COLUMN)))
                            } catch (e: java.security.GeneralSecurityException) {
                                // Unreadable item (written under a key that no longer exists): leave it out.
                                continue
                            } catch (e: IllegalArgumentException) {
                                continue
                            }
                        }
                    }
                    rows.put(row)
                }
            }
            tables.put(table, rows)
        }
        return JSONObject()
            .put("format", FORMAT)
            .put("schema", AppDatabase.VERSION)
            .put("exportedAt", System.currentTimeMillis())
            .put("deviceId", deviceId)
            .put("vaultIncluded", vault != null)
            .put("tables", tables)
    }

    private fun columnsOf(sdb: SupportSQLiteDatabase, table: String): List<String> {
        val cols = ArrayList<String>()
        sdb.query("PRAGMA table_info(`$table`)").use { c ->
            val nameIdx = c.getColumnIndexOrThrow("name")
            while (c.moveToNext()) cols += c.getString(nameIdx)
        }
        return cols
    }

    private fun validate(snapshot: JSONObject) {
        if (snapshot.optInt("format", -1) != FORMAT) throw SnapshotFormatException("Unsupported backup format")
        val schema = snapshot.optInt("schema", -1)
        if (schema < 1) throw SnapshotFormatException("Backup is missing its schema version")
        if (schema > AppDatabase.VERSION) {
            throw SnapshotFormatException("This backup was made by a newer version of AD ONE. Update the app first.")
        }
        if (snapshot.optJSONObject("tables") == null) throw SnapshotFormatException("Backup contains no data")
    }

    /**
     * Applies a snapshot inside a single transaction: either everything is applied or nothing is.
     * REPLACE: local rows of every table present in the snapshot are removed first (full restore).
     * MERGE:   per-row last-writer-wins (sync).
     */
    /**
     * @param restoreStamp only for a user-initiated full restore (REPLACE). When set, every restored row gets
     *   this updatedAt and every local row missing from the backup becomes a tombstone with the same stamp,
     *   instead of being hard-deleted. That way the restored state wins the next sync rather than being
     *   silently reverted by newer rows still sitting on the server.
     */
    fun import(snapshot: JSONObject, mode: Mode, vault: VaultBridge?, restoreStamp: Long? = null): ImportResult = try {
        importUnchecked(snapshot, mode, vault, restoreStamp)
    } catch (e: org.json.JSONException) {
        // Decryptable but malformed content: report it instead of crashing. The transaction has rolled back.
        throw SnapshotFormatException("Backup data is malformed")
    } catch (e: android.database.SQLException) {
        throw SnapshotFormatException("Backup data does not fit this version of AD ONE")
    }

    private fun importUnchecked(snapshot: JSONObject, mode: Mode, vault: VaultBridge?, restoreStamp: Long?): ImportResult {
        validate(snapshot)
        val tables = snapshot.getJSONObject("tables")
        var applied = 0
        var skipped = 0
        var vaultSkipped = 0
        db.runInTransaction {
            val sdb = db.openHelper.writableDatabase
            for (table in AppDatabase.TABLES) {
                val rows = tables.optJSONArray(table) ?: continue
                val isVault = table in ENCRYPTED_TABLES
                if (isVault && vault == null) {
                    vaultSkipped += rows.length()
                    continue
                }
                val localCols = columnsOf(sdb, table)
                if (mode == Mode.REPLACE) {
                    if (restoreStamp == null) {
                        sdb.execSQL("DELETE FROM `$table`")
                    } else {
                        // Rows that the backup does not contain become tombstones (re-inserted rows overwrite this).
                        if (isVault) sdb.execSQL("UPDATE `$table` SET deleted = 1, cipher = '', updatedAt = ?", arrayOf<Any>(restoreStamp))
                        else sdb.execSQL("UPDATE `$table` SET deleted = 1, updatedAt = ?", arrayOf<Any>(restoreStamp))
                    }
                }
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    val id = row.optString("id", "")
                    if (id.isEmpty() || !row.has("updatedAt")) { skipped++; continue }
                    if (restoreStamp != null && mode == Mode.REPLACE) row.put("updatedAt", restoreStamp)
                    if (mode == Mode.MERGE) {
                        var localUpdated: Long? = null
                        var localCanonical: String? = null
                        sdb.query("SELECT * FROM `$table` WHERE id = ?", arrayOf(id)).use { c ->
                            if (c.moveToFirst()) {
                                val local = rowToJson(c)
                                localUpdated = local.getLong("updatedAt")
                                // Vault ciphertext differs per device, so content cannot break a tie there.
                                localCanonical = if (isVault) null else Lww.canonical(local)
                            }
                        }
                        val wins = if (isVault && localUpdated != null) row.getLong("updatedAt") > localUpdated!!
                        else Lww.incomingWins(localUpdated, row.getLong("updatedAt"), localCanonical, Lww.canonical(row))
                        if (!wins) { skipped++; continue }
                    }
                    if (isVault) {
                        val payload = row.optString(VAULT_COLUMN)
                        // A tombstone has an empty payload: store it as-is, there is nothing to protect.
                        row.put(VAULT_COLUMN, if (payload.isEmpty() || row.optInt("deleted") != 0) "" else vault!!.encrypt(payload))
                    }
                    // Only columns that exist locally are written; columns missing from an older
                    // snapshot fall back to their SQL defaults.
                    val cols = localCols.filter { row.has(it) }
                    val sql = "INSERT OR REPLACE INTO `$table` (" + cols.joinToString(",") { "`$it`" } + ") VALUES (" +
                        cols.joinToString(",") { "?" } + ")"
                    val args = Array<Any?>(cols.size) { idx ->
                        val v = row.get(cols[idx])
                        when {
                            v == JSONObject.NULL -> null
                            v is Int -> v.toLong()
                            v is Boolean -> if (v) 1L else 0L
                            else -> v
                        }
                    }
                    sdb.execSQL(sql, args)
                    applied++
                }
            }
        }
        db.invalidationTracker.refreshVersionsAsync()
        return ImportResult(applied, skipped, vaultSkipped)
    }

    /** Permanently removes tombstones older than [olderThanMillis]. Returns the number of rows removed. */
    fun purgeTombstones(olderThanMillis: Long): Int {
        var removed = 0
        db.runInTransaction {
            val sdb = db.openHelper.writableDatabase
            for (table in AppDatabase.TABLES) {
                sdb.query("SELECT COUNT(*) FROM `$table` WHERE deleted = 1 AND updatedAt < ?", arrayOf<Any>(olderThanMillis)).use { c ->
                    if (c.moveToFirst()) removed += c.getInt(0)
                }
                sdb.execSQL("DELETE FROM `$table` WHERE deleted = 1 AND updatedAt < ?", arrayOf<Any>(olderThanMillis))
            }
        }
        return removed
    }

    /** Irreversibly deletes all user data (Settings → Erase all data). */
    fun wipeAll() {
        db.runInTransaction {
            val sdb = db.openHelper.writableDatabase
            for (table in AppDatabase.TABLES) sdb.execSQL("DELETE FROM `$table`")
        }
        // Push the deletions out of the write-ahead log so erased rows do not linger on disk.
        db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
        db.invalidationTracker.refreshVersionsAsync()
    }

    /** Writes one table as RFC 4180 CSV. Used by the plain-data export. */
    fun tableToCsv(table: String, out: Appendable) {
        fun esc(v: String): String {
            // Neutralise spreadsheet formula injection, then quote.
            val safe = if (v.isNotEmpty() && v[0] in "=+-@\t\r") "'$v" else v
            return "\"" + safe.replace("\"", "\"\"") + "\""
        }
        db.openHelper.readableDatabase.query("SELECT * FROM `$table` WHERE deleted = 0").use { c ->
            out.append((0 until c.columnCount).joinToString(",") { esc(c.getColumnName(it)) }).append("\r\n")
            while (c.moveToNext()) {
                out.append((0 until c.columnCount).joinToString(",") { i ->
                    when (c.getType(i)) {
                        Cursor.FIELD_TYPE_NULL -> ""
                        Cursor.FIELD_TYPE_INTEGER -> c.getLong(i).toString()
                        Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i).toString()
                        else -> esc(c.getString(i))
                    }
                }).append("\r\n")
            }
        }
    }
}
