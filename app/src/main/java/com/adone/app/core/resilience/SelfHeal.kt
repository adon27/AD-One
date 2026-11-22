package com.adone.app.core.resilience

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import com.adone.app.core.database.AppDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/** One line of the self-check: what was looked at, whether it is fine now, and what (if anything) was repaired. */
data class HealStep(val name: String, val ok: Boolean, val detail: String, val repaired: Boolean = false)

data class HealReport(val at: Long, val steps: List<HealStep>) {
    val allOk: Boolean get() = steps.all { it.ok }
    val repairs: List<HealStep> get() = steps.filter { it.repaired }

    fun encode(): String = steps.joinToString("\n") { s ->
        listOf(s.name, if (s.ok) "1" else "0", if (s.repaired) "1" else "0", s.detail).joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ') }
    }

    companion object {
        fun decode(at: Long, text: String): HealReport = HealReport(
            at,
            text.split('\n').mapNotNull { line ->
                val p = line.split('\t')
                if (p.size < 4) null else HealStep(p[0], p[1] == "1", p[3], p[2] == "1")
            },
        )
    }
}

/** The record repairs, as data so they can be unit tested against a real SQLite schema and listed in the docs. */
object RecordRepairs {
    /** child table, column that points at the parent, parent table. Only relations where a child cannot be seen without its parent. */
    val CHILDREN: List<Triple<String, String, String>> = listOf(
        Triple("habit_checkins", "habitId", "habits"),
        Triple("interactions", "personId", "people"),
        Triple("fuel_logs", "vehicleId", "vehicles"),
        Triple("service_records", "vehicleId", "vehicles"),
        Triple("vehicle_docs", "vehicleId", "vehicles"),
        Triple("shopping_items", "listId", "shopping_lists"),
        Triple("itinerary_items", "tripId", "trips"),
        Triple("packing_items", "tripId", "trips"),
        Triple("trip_expenses", "tripId", "trips"),
        Triple("receipt_items", "receiptId", "receipts"),
    )

    /**
     * A child that is still live although its parent was deleted can never be reached from any screen, yet it
     * still counts in totals and exports. It is tombstoned like its parent (the normal, syncable delete), never
     * removed outright. Children whose parent row is absent altogether are left alone.
     */
    fun orphanSql(child: String, column: String, parent: String): String =
        "UPDATE `$child` SET deleted = 1, updatedAt = ? WHERE deleted = 0 AND `$column` IN (SELECT id FROM `$parent` WHERE deleted = 1)"

    const val UPI_STALE_MS = 60 * 60 * 1000L

    /**
     * A payment handed to a UPI app whose answer never arrived (the app was closed or killed meanwhile) would
     * stay "in progress" for ever. After an hour it becomes "unconfirmed", which is what the pay screen itself
     * records when a UPI app returns nothing. It is never guessed to be a success or a failure.
     */
    /** Runs every repair in one transaction. Returns (orphaned entries tombstoned, UPI payments marked unconfirmed). */
    fun apply(db: AppDatabase, now: Long): Pair<Int, Int> {
        var orphans = 0; var upi = 0
        val w = db.openHelper.writableDatabase
        db.runInTransaction {
            for ((child, column, parent) in CHILDREN) {
                w.compileStatement(orphanSql(child, column, parent)).use { st -> st.bindLong(1, now); orphans += st.executeUpdateDelete() }
            }
            w.compileStatement(UPI_SQL).use { st -> st.bindLong(1, now); st.bindLong(2, now - UPI_STALE_MS); upi = st.executeUpdateDelete() }
        }
        return orphans to upi
    }

    const val UPI_SQL = "UPDATE upi_payments SET status = 'UNCONFIRMED', updatedAt = ? WHERE deleted = 0 AND status = 'INITIATED' AND createdAt < ?"
}

/**
 * Start-up self-check and repair. Every step is isolated: one step failing never stops the others, and the
 * check itself can never take the app down. The result is shown in Settings > Health and diagnostics.
 */
object SelfHeal {
    private const val PREFS = "resilience"
    private const val KEY_AT = "last_check_at"
    private const val KEY_REPORT = "last_check_report"
    private const val KEY_EXIT_SEEN = "last_exit_seen"

    private val _last = MutableStateFlow<HealReport?>(null)
    val last: StateFlow<HealReport?> = _last

    fun lastReport(context: Context): HealReport? = _last.value ?: runCatching {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val at = p.getLong(KEY_AT, 0)
        if (at == 0L) null else HealReport.decode(at, p.getString(KEY_REPORT, "") ?: "")
    }.getOrNull()

    private inline fun step(name: String, out: MutableList<HealStep>, block: () -> HealStep) {
        out += try { block() } catch (t: Throwable) { HealStep(name, false, "Could not be checked (${t.javaClass.simpleName})") }
    }

    /**
     * @param fileReport what [DatabaseGuard.checkBeforeOpen] found before the database was opened (cold start only).
     * @param extra further repairs owned by other parts of the app (alarms, scheduled jobs, files); each returns a short description.
     */
    suspend fun run(
        context: Context,
        db: AppDatabase,
        fileReport: DatabaseGuard.Report?,
        extra: List<Pair<String, suspend () -> String>> = emptyList(),
        now: Long = System.currentTimeMillis(),
    ): HealReport {
        val steps = mutableListOf<HealStep>()

        if (fileReport != null) step("Database file", steps) {
            when (fileReport.outcome) {
                DatabaseGuard.Outcome.HEALTHY -> HealStep("Database file", true, "Passed the integrity check")
                DatabaseGuard.Outcome.NO_DATABASE_YET -> HealStep("Database file", true, "New installation")
                DatabaseGuard.Outcome.RESTORED_FROM_COPY -> HealStep(
                    "Database file", true,
                    "${fileReport.detail} Restored the safety copy from ${stamp(fileReport.restoredFrom ?: 0)}; the old file was kept aside.", repaired = true,
                )
                DatabaseGuard.Outcome.DAMAGED_NO_COPY -> HealStep("Database file", false, "${fileReport.detail} Started empty; the damaged file was kept aside. Restore your latest backup file in Settings.")
                DatabaseGuard.Outcome.CHECK_FAILED -> HealStep("Database file", false, "The integrity check could not run (${fileReport.detail})")
            }
        }

        var opened = false
        step("Database opens", steps) {
            db.openHelper.writableDatabase.query("SELECT count(*) FROM sqlite_master").use { it.moveToFirst() }
            opened = true
            HealStep("Database opens", true, "Version ${AppDatabase.VERSION}")
        }

        step("Previous run", steps) { previousRun(context) }

        step("Leftover files", steps) {
            var n = 0
            // An interrupted restore, snapshot or share leaves these behind; none is ever read again.
            listOf(File(context.filesDir, "restore_staging"), File(DatabaseGuard.dir(context), "snapshot.tmp"), File(context.getDatabasePath(AppDatabase.NAME).path + ".restoring"))
                .forEach { if (it.exists()) { it.deleteRecursively(); n++ } }
            HealStep("Leftover files", true, if (n == 0) "None" else "Removed $n leftover item${if (n == 1) "" else "s"} from an interrupted operation", repaired = n > 0)
        }

        if (opened) {
            step("Records", steps) {
                val (orphans, upi) = RecordRepairs.apply(db, now)
                val parts = buildList {
                    if (orphans > 0) add("removed $orphans entr${if (orphans == 1) "y" else "ies"} left behind by deleted items")
                    if (upi > 0) add("marked $upi unfinished UPI payment${if (upi == 1) "" else "s"} as unconfirmed")
                }
                HealStep("Records", true, if (parts.isEmpty()) "Consistent" else parts.joinToString("; ").replaceFirstChar { it.uppercase() }, repaired = parts.isNotEmpty())
            }
            for ((name, action) in extra) step(name, steps) { HealStep(name, true, action().ifBlank { "OK" }) }
            step("Safety copy", steps) {
                val made = DatabaseGuard.snapshotIfDue(context, db, now)
                val newest = DatabaseGuard.copies(context).firstOrNull()
                when {
                    made != null -> HealStep("Safety copy", true, "Made a new one (${made.bytes / 1024} KB)")
                    newest != null -> HealStep("Safety copy", true, "Latest is from ${stamp(newest.at)}")
                    else -> HealStep("Safety copy", false, "Could not be made")
                }
            }
        }

        val report = HealReport(now, steps)
        _last.value = report
        runCatching {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(KEY_AT, now).putString(KEY_REPORT, report.encode()).apply()
        }
        return report
    }

    /** Looks at how the previous process ended. This is where native faults and system kills, which cannot be caught, become visible. */
    private fun previousRun(context: Context): HealStep {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val seen = p.getLong(KEY_EXIT_SEEN, 0)
        val am = context.getSystemService(ActivityManager::class.java)
        val exits = am.getHistoricalProcessExitReasons(context.packageName, 0, 8).filter { it.timestamp > seen && it.processName == context.packageName }
        if (exits.isEmpty()) return HealStep("Previous run", true, "Ended normally")
        p.edit().putLong(KEY_EXIT_SEEN, exits.maxOf { it.timestamp }).apply()
        val bad = exits.firstOrNull {
            it.reason in setOf(ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR, ApplicationExitInfo.REASON_INITIALIZATION_FAILURE)
        } ?: return HealStep("Previous run", true, "Ended normally")
        val what = when (bad.reason) {
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "A built-in library stopped unexpectedly"
            ApplicationExitInfo.REASON_ANR -> "The app stopped responding and Android closed it"
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "The app could not start"
            else -> "The app stopped unexpectedly"
        }
        CrashGuard.log(context).add(
            CrashEntry(bad.timestamp, "previous run", "system", "ExitReason.${bad.reason}", (bad.description ?: "").take(200), emptyList(), "Noticed on the next start; data checked")
        )
        return HealStep("Previous run", true, "$what at ${stamp(bad.timestamp)}. Your data was checked afterwards.", repaired = true)
    }

    fun stamp(at: Long): String = runCatching {
        java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault())
            .format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm"))
    }.getOrDefault("?")
}
