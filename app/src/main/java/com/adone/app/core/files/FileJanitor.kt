package com.adone.app.core.files

import com.adone.app.core.database.AppDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Removes private files whose database row no longer exists.
 *
 * A delete that arrives through sync or a restore only tombstones the row; without this the scan, receipt
 * photo or recording itself would stay on the phone forever. Run after every restore and every sync.
 *
 * Files changed in the last [GRACE_MS] are never touched: a recording or scan in progress has a file
 * before it has a row. Wallet pictures are handled by the wallet itself (their names live inside
 * encrypted payloads that only it can read).
 */
class FileJanitor(private val db: AppDatabase, private val files: FileStore) {
    companion object { const val GRACE_MS = 15 * 60 * 1000L }

    private fun names(sql: String): Set<String> {
        val out = HashSet<String>()
        db.openHelper.readableDatabase.query(sql).use { c -> while (c.moveToNext()) c.getString(0)?.let { if (it.isNotEmpty()) out += it } }
        return out
    }

    /** Returns how many orphaned files were deleted. */
    suspend fun clean(now: Long = System.currentTimeMillis()): Int = withContext(Dispatchers.IO) {
        val live = mapOf(
            FileStore.Area.DOCUMENTS to names("SELECT fileName FROM documents WHERE deleted = 0"),
            FileStore.Area.RECEIPTS to names("SELECT imageFile FROM receipts WHERE deleted = 0"),
            FileStore.Area.RECORDINGS to names("SELECT fileName FROM recordings WHERE deleted = 0"),
        )
        var removed = 0
        for ((area, keep) in live) {
            files.dir(area).listFiles()?.forEach { f ->
                if (f.isFile && f.name !in keep && now - f.lastModified() > GRACE_MS && f.delete()) removed++
            }
        }
        removed
    }
}
