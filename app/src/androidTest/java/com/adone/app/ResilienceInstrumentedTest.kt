package com.adone.app

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.adone.app.core.database.AppDatabase
import com.adone.app.core.database.Migrations
import com.adone.app.core.database.entity.Habit
import com.adone.app.core.database.entity.HabitCheckin
import com.adone.app.core.database.entity.PackingItem
import com.adone.app.core.database.entity.Trip
import com.adone.app.core.database.entity.UpiPayment
import com.adone.app.core.resilience.DatabaseGuard
import com.adone.app.core.resilience.RecordRepairs
import com.adone.app.core.resilience.SelfHeal
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile

/** Damaged-database recovery, safety copies and record repairs against real SQLite files on the device. */
@RunWith(AndroidJUnit4::class)
class ResilienceInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "guard-test.db"
    private lateinit var dbFile: File
    private lateinit var dir: File
    private var db: AppDatabase? = null

    private fun open(): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, name).addMigrations(*Migrations.ALL).build().also { db = it }

    private fun close() { db?.close(); db = null }

    private fun count(sql: String): Int = db!!.openHelper.readableDatabase.query(sql).use { it.moveToFirst(); it.getInt(0) }

    @Before fun setUp() {
        dbFile = context.getDatabasePath(name)
        dir = File(context.cacheDir, "guard-test-safety")
        clean()
        dir.mkdirs()
    }

    @After fun clean() {
        close()
        context.deleteDatabase(name)
        File(dbFile.path + ".restoring").delete()
        dir.deleteRecursively()
    }

    private fun seedHabits(n: Int) = runBlocking { repeat(n) { open0().habitDao().upsert(Habit(id = "h$it", name = "Habit $it")) } }
    private fun open0() = db ?: open()

    /** Overwrites pages in the middle of the file, as a storage fault would. */
    private fun damage(file: File) {
        RandomAccessFile(file, "rw").use { f ->
            val junk = ByteArray(8192) { (it * 31 + 7).toByte() }
            var pos = 4096L
            while (pos + junk.size < f.length()) { f.seek(pos); f.write(junk); pos += 12_288 }
            f.seek(0); f.write("not a database at all".toByteArray())
        }
    }

    @Test fun aHealthyDatabasePassesAndIsLeftAlone() {
        seedHabits(5); close()
        val before = dbFile.length()
        assertEquals(DatabaseGuard.Outcome.HEALTHY, DatabaseGuard.check(dbFile, dir).outcome)
        assertEquals(before, dbFile.length())
        open(); assertEquals(5, count("SELECT count(*) FROM habits"))
    }

    @Test fun noDatabaseAndNoCopiesIsANewInstallation() {
        assertFalse(dbFile.exists())
        assertEquals(DatabaseGuard.Outcome.NO_DATABASE_YET, DatabaseGuard.check(dbFile, dir).outcome)
        dbFile.parentFile?.mkdirs(); dbFile.writeBytes(ByteArray(0))
        assertEquals(DatabaseGuard.Outcome.NO_DATABASE_YET, DatabaseGuard.check(dbFile, dir).outcome)
    }

    @Test fun aSafetyCopyIsCompleteVerifiedAndOnlyThreeAreKept() {
        seedHabits(20)
        val made = (1..5).map { DatabaseGuard.snapshot(dir, db!!, now = 1_795_000_000_000L + it) }
        assertTrue(made.all { it != null })
        val copies = DatabaseGuard.copies(dir)
        assertEquals(3, copies.size)
        assertEquals(1_795_000_000_005L, copies.first().at)
        assertTrue(copies.all { DatabaseGuard.isHealthy(it.file) })
        assertFalse(File(dir, "snapshot.tmp").exists())
        // The app keeps working on the live database after a copy was made.
        runBlocking { db!!.habitDao().upsert(Habit(id = "later", name = "Later")) }
        assertEquals(21, count("SELECT count(*) FROM habits"))
    }

    @Test fun aDamagedDatabaseIsReplacedByTheNewestGoodCopyAndKeptAside() {
        seedHabits(12)
        assertNotNull(DatabaseGuard.snapshot(dir, db!!, now = 1_795_000_000_100L))
        runBlocking { db!!.habitDao().upsert(Habit(id = "after-copy", name = "Added after the copy")) }
        close()
        damage(dbFile)
        assertFalse(DatabaseGuard.isHealthy(dbFile))

        val report = DatabaseGuard.check(dbFile, dir)
        assertEquals(DatabaseGuard.Outcome.RESTORED_FROM_COPY, report.outcome)
        assertEquals(1_795_000_000_100L, report.restoredFrom)
        assertTrue(DatabaseGuard.isHealthy(dbFile))
        assertEquals(1, dir.listFiles { f -> f.name.startsWith("damaged-") }!!.size)

        open()
        assertEquals(12, count("SELECT count(*) FROM habits")) // everything up to the copy is back
        runBlocking { db!!.habitDao().upsert(Habit(id = "new", name = "Works again")) }
        assertEquals(13, count("SELECT count(*) FROM habits"))
    }

    @Test fun aDamagedNewestCopyIsSkippedForAnOlderGoodOne() {
        seedHabits(3)
        assertNotNull(DatabaseGuard.snapshot(dir, db!!, now = 1_795_000_000_001L))
        runBlocking { db!!.habitDao().upsert(Habit(id = "h-extra", name = "Extra")) }
        val newest = DatabaseGuard.snapshot(dir, db!!, now = 1_795_000_000_002L)!!
        close()
        damage(newest.file); damage(dbFile)
        val report = DatabaseGuard.check(dbFile, dir)
        assertEquals(DatabaseGuard.Outcome.RESTORED_FROM_COPY, report.outcome)
        assertEquals(1_795_000_000_001L, report.restoredFrom)
        open(); assertEquals(3, count("SELECT count(*) FROM habits"))
    }

    @Test fun aMissingDatabaseWithCopiesIsPutBack() {
        seedHabits(4)
        assertNotNull(DatabaseGuard.snapshot(dir, db!!, now = 1_795_000_000_050L))
        close(); context.deleteDatabase(name)
        assertEquals(DatabaseGuard.Outcome.RESTORED_FROM_COPY, DatabaseGuard.check(dbFile, dir).outcome)
        open(); assertEquals(4, count("SELECT count(*) FROM habits"))
    }

    @Test fun damageWithoutAnyCopyStartsEmptyButKeepsTheOldFile() {
        seedHabits(2); close()
        damage(dbFile)
        assertEquals(DatabaseGuard.Outcome.DAMAGED_NO_COPY, DatabaseGuard.check(dbFile, dir).outcome)
        assertFalse(dbFile.exists())
        assertEquals(1, dir.listFiles { f -> f.name.startsWith("damaged-") }!!.size)
        open(); assertEquals(0, count("SELECT count(*) FROM habits")) // opens cleanly, empty
    }

    @Test fun garbageAndTruncatedFilesAreNeverReportedHealthyAndNeverThrow() {
        val f = File(dir, "x.db")
        for (bytes in listOf(ByteArray(0), ByteArray(50) { 1 }, ByteArray(70_000) { (it % 251).toByte() }, "SQLite format 3\u0000".toByteArray() + ByteArray(5000))) {
            f.writeBytes(bytes)
            assertFalse(DatabaseGuard.isHealthy(f))
        }
        assertFalse(DatabaseGuard.isHealthy(File(dir, "does-not-exist.db")))
        assertNull(DatabaseGuard.copies(File(dir, "no-such-dir")).firstOrNull())
    }

    @Test fun recordRepairsTombstoneOnlyChildrenOfDeletedParentsAndStaleUpiPayments() = runBlocking {
        val d = open(); val now = System.currentTimeMillis()
        d.habitDao().upsert(Habit(id = "live", name = "Live")); d.habitDao().upsert(Habit(id = "gone", name = "Gone", deleted = true))
        d.habitCheckinDao().upsert(HabitCheckin(id = "live_1", habitId = "live", date = 20000))
        d.habitCheckinDao().upsert(HabitCheckin(id = "gone_1", habitId = "gone", date = 20000))
        d.habitCheckinDao().upsert(HabitCheckin(id = "gone_2", habitId = "gone", date = 20001))
        d.habitCheckinDao().upsert(HabitCheckin(id = "nowhere_1", habitId = "never-existed", date = 20000)) // parent row absent: left alone
        d.tripDao().upsert(Trip(id = "t-gone", name = "Old trip", startDate = 1, endDate = 2, deleted = true))
        d.packingItemDao().upsert(PackingItem(id = "p1", tripId = "t-gone", name = "Socks"))
        d.upiPaymentDao().upsert(UpiPayment(id = "u-old", payeeVpa = "a@b", amountMinor = 100, date = 20000, createdAt = now - 3 * 60 * 60 * 1000L))
        d.upiPaymentDao().upsert(UpiPayment(id = "u-new", payeeVpa = "a@b", amountMinor = 100, date = 20000, createdAt = now - 60_000))
        d.upiPaymentDao().upsert(UpiPayment(id = "u-done", payeeVpa = "a@b", amountMinor = 100, date = 20000, status = "SUCCESS", createdAt = now - 3 * 60 * 60 * 1000L))

        assertEquals(3 to 1, RecordRepairs.apply(d, now))
        assertEquals(2, count("SELECT count(*) FROM habit_checkins WHERE deleted = 0"))
        assertEquals(1, count("SELECT count(*) FROM habit_checkins WHERE id = 'nowhere_1' AND deleted = 0"))
        assertEquals(1, count("SELECT count(*) FROM habit_checkins WHERE id = 'gone_1' AND deleted = 1 AND updatedAt = $now"))
        assertEquals(4, count("SELECT count(*) FROM habit_checkins")) // nothing is removed outright
        assertEquals(1, count("SELECT count(*) FROM packing_items WHERE deleted = 1"))
        assertEquals(1, count("SELECT count(*) FROM upi_payments WHERE id = 'u-old' AND status = 'UNCONFIRMED'"))
        assertEquals(1, count("SELECT count(*) FROM upi_payments WHERE id = 'u-new' AND status = 'INITIATED'"))
        assertEquals(1, count("SELECT count(*) FROM upi_payments WHERE id = 'u-done' AND status = 'SUCCESS'"))
        // Running again changes nothing.
        assertEquals(0 to 0, RecordRepairs.apply(d, now + 1))
    }

    @Test fun selfCheckRunsEveryStepEvenWhenOneThrowsAndRemembersItsReport() = runBlocking {
        val d = open()
        val report = SelfHeal.run(
            context, d, DatabaseGuard.Report(DatabaseGuard.Outcome.HEALTHY),
            extra = listOf("Breaks" to { error("deliberate") }, "Works" to { "fine" }),
        )
        val byName = report.steps.associateBy { it.name }
        assertTrue(byName.getValue("Database file").ok); assertTrue(byName.getValue("Database opens").ok); assertTrue(byName.getValue("Records").ok)
        assertFalse(byName.getValue("Breaks").ok)
        assertEquals("fine", byName.getValue("Works").detail)
        assertTrue(byName.containsKey("Safety copy")); assertTrue(byName.containsKey("Previous run"))
        assertEquals(report.steps.map { it.name }, SelfHeal.lastReport(context)!!.steps.map { it.name })
    }
}
