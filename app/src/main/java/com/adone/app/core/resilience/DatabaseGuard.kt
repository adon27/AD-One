package com.adone.app.core.resilience

import android.content.Context
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import com.adone.app.core.database.AppDatabase
import java.io.File

/** Which safety copies to keep (pure, unit tested). */
object SafetyCopyPolicy {
    const val KEEP = 3
    const val MIN_INTERVAL_MS = 20 * 60 * 60 * 1000L // roughly daily; 20 h so a fixed daily habit never just misses it

    fun isDue(newestAt: Long?, now: Long): Boolean = newestAt == null || now - newestAt >= MIN_INTERVAL_MS || newestAt > now

    /** Given the timestamps of all copies, the ones to delete: everything but the newest [KEEP]. */
    fun toDelete(timestamps: List<Long>): List<Long> = timestamps.sortedDescending().drop(KEEP)

    fun fileName(at: Long) = "adone-$at.db"
    fun timestampOf(name: String): Long? = Regex("^adone-(\\d{10,16})\\.db$").find(name)?.groupValues?.get(1)?.toLongOrNull()
}

data class SafetyCopy(val file: File, val at: Long, val bytes: Long)

/**
 * Protects the one file that holds every record.
 *
 *  - Before the database is opened on a cold start it is checked (`PRAGMA quick_check`). A damaged or missing
 *    file is replaced by the newest safety copy that itself passes the check; the damaged file is kept aside,
 *    never deleted, so nothing is lost that could still be salvaged.
 *  - About once a day, and before risky operations, a consistent copy is written with `VACUUM INTO` and
 *    verified. The newest three are kept. They live in the app's private storage and hold exactly what the
 *    database holds (vault, authenticator and wallet fields are already encrypted inside it).
 */
object DatabaseGuard {
    enum class Outcome { HEALTHY, NO_DATABASE_YET, RESTORED_FROM_COPY, DAMAGED_NO_COPY, CHECK_FAILED }
    data class Report(val outcome: Outcome, val detail: String = "", val restoredFrom: Long? = null)

    /** Android's default handler DELETES a database it finds corrupt. Ours never deletes anything. */
    private val keepFile = DatabaseErrorHandler { }

    fun dir(context: Context): File = File(context.filesDir, "safety").apply { mkdirs() }
    private fun dbFile(context: Context): File = context.getDatabasePath(AppDatabase.NAME)

    fun copies(context: Context): List<SafetyCopy> = copies(dir(context))

    fun copies(dir: File): List<SafetyCopy> =
        (dir.listFiles() ?: emptyArray()).mapNotNull { f -> SafetyCopyPolicy.timestampOf(f.name)?.let { SafetyCopy(f, it, f.length()) } }
            .sortedByDescending { it.at }

    /** True when the file opens and SQLite's own structural check passes. Never throws, never deletes. */
    fun isHealthy(file: File): Boolean {
        if (!file.isFile || file.length() < 100) return false
        return try {
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE, keepFile).use { db ->
                db.rawQuery("PRAGMA quick_check(1)", null).use { c -> c.moveToFirst() && c.getString(0).equals("ok", ignoreCase = true) }
            }
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * Run once per process BEFORE Room opens the database. Fast on a healthy file (reads every page once;
     * a few milliseconds per megabyte).
     */
    fun checkBeforeOpen(context: Context): Report = check(dbFile(context), dir(context))

    /** The same check on explicit files (used by tests). */
    fun check(db: File, dir: File): Report = try {
        // A zero-length file is a database that was created but never written: same as no database.
        if (db.isFile && db.length() == 0L) db.delete()
        val existed = db.isFile
        when {
            existed && isHealthy(db) -> Report(Outcome.HEALTHY)
            !existed && copies(dir).isEmpty() -> Report(Outcome.NO_DATABASE_YET)
            else -> {
                // Damaged, or gone although safety copies exist (erase-all removes the copies too, so a
                // missing file with copies present means it was lost, not erased).
                if (existed) setAside(dir, db)
                val good = copies(dir).firstOrNull { isHealthy(it.file) }
                if (good != null) {
                    putInPlace(db, good.file)
                    Report(Outcome.RESTORED_FROM_COPY, if (existed) "The database file was damaged." else "The database file was missing.", good.at)
                } else {
                    Report(Outcome.DAMAGED_NO_COPY, "The database file was damaged and no safety copy exists yet.")
                }
            }
        }
    } catch (t: Throwable) {
        Report(Outcome.CHECK_FAILED, t.javaClass.simpleName)
    }

    private fun sidecars(db: File) = listOf(File(db.path + "-wal"), File(db.path + "-shm"), File(db.path + "-journal"))

    /** Moves the current database out of the way, keeping only the most recent damaged file. */
    fun setAside(context: Context) = setAside(dir(context), dbFile(context))

    fun setAside(d: File, db: File) {
        d.listFiles { f -> f.name.startsWith("damaged-") }?.forEach { it.delete() }
        if (db.isFile) {
            val target = File(d, "damaged-${System.currentTimeMillis()}.db")
            if (!db.renameTo(target)) { db.copyTo(target, overwrite = true); db.delete() }
        }
        sidecars(db).forEach { it.delete() }
    }

    private fun putInPlace(db: File, copy: File) {
        db.parentFile?.mkdirs()
        sidecars(db).forEach { it.delete() }
        val tmp = File(db.path + ".restoring")
        copy.copyTo(tmp, overwrite = true)
        if (db.exists()) db.delete()
        if (!tmp.renameTo(db)) { tmp.copyTo(db, overwrite = true); tmp.delete() }
    }

    /**
     * Replaces the database with the given safety copy. Only call while the database is CLOSED (safe mode, or
     * right before restarting the process); the current file is kept aside.
     */
    fun restore(context: Context, copy: SafetyCopy): Boolean = try {
        if (!isHealthy(copy.file)) false else { setAside(context); putInPlace(dbFile(context), copy.file); true }
    } catch (t: Throwable) { false }

    /** Writes a verified safety copy now. Returns it, or null when it could not be made (never throws). */
    fun snapshot(context: Context, db: AppDatabase, now: Long = System.currentTimeMillis()): SafetyCopy? = snapshot(dir(context), db, now)

    fun snapshot(d: File, db: AppDatabase, now: Long = System.currentTimeMillis()): SafetyCopy? = try {
        val tmp = File(d, "snapshot.tmp").apply { delete() }
        // VACUUM INTO writes a compact, transactionally consistent copy while the app keeps working.
        db.openHelper.writableDatabase.execSQL("VACUUM INTO '" + tmp.path.replace("'", "''") + "'")
        if (!isHealthy(tmp)) { tmp.delete(); null } else {
            val target = File(d, SafetyCopyPolicy.fileName(now))
            if (!tmp.renameTo(target)) { tmp.copyTo(target, overwrite = true); tmp.delete() }
            val all = copies(d)
            val drop = SafetyCopyPolicy.toDelete(all.map { it.at }).toSet()
            all.filter { it.at in drop }.forEach { it.file.delete() }
            SafetyCopy(target, now, target.length())
        }
    } catch (t: Throwable) {
        runCatching { File(d, "snapshot.tmp").delete() }
        null
    }

    fun snapshotIfDue(context: Context, db: AppDatabase, now: Long = System.currentTimeMillis()): SafetyCopy? =
        if (SafetyCopyPolicy.isDue(copies(context).firstOrNull()?.at, now)) snapshot(context, db, now) else null

    /** Part of "Erase all data": the copies hold the same records as the database. */
    fun wipe(context: Context) { runCatching { dir(context).deleteRecursively() } }
}
