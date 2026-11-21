package com.adone.app

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.adone.app.core.backup.SnapshotCodec
import com.adone.app.core.database.AppDatabase
import com.adone.app.core.database.Migrations
import com.adone.app.core.database.entity.SafetyCheckin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Verifies every shipped schema migration against the exported schema files in app/schemas. */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val dbName = "migration-test.db"

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    @Test fun migrate1To2KeepsDataAndAddsAcknowledged() {
        helper.createDatabase(dbName, 1).apply {
            execSQL(
                "INSERT INTO safety_checkins (id,label,startedAt,deadlineAt,status,createdAt,updatedAt,deleted) " +
                    "VALUES ('c1','Walk home',1000,2000,'MISSED',1000,1500,0)"
            )
            execSQL("INSERT INTO notes (id,title,content,tags,pinned,createdAt,updatedAt,deleted) VALUES ('n1','Keep me','body','a,b',1,10,20,0)")
            execSQL("INSERT INTO transactions (id,accountId,type,amountMinor,note,date,createdAt,updatedAt,deleted) VALUES ('t1','a1','EXPENSE',125050,'rent',20000,1,2,0)")
            close()
        }

        // Validates the migrated schema against the exported v2 schema, column by column.
        val migrated = helper.runMigrationsAndValidate(dbName, 2, true, Migrations.MIGRATION_1_2)
        migrated.query("SELECT label, status, acknowledged FROM safety_checkins WHERE id = 'c1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Walk home", c.getString(0))
            assertEquals("MISSED", c.getString(1))
            assertEquals("existing rows get the default", 0, c.getInt(2))
        }
        migrated.query("SELECT amountMinor FROM transactions WHERE id = 't1'").use { c ->
            assertTrue(c.moveToFirst()); assertEquals(125050L, c.getLong(0))
        }
        migrated.close()
    }

    @Test fun migrate2To3KeepsDataAndAddsPhase2Tables() {
        helper.createDatabase(dbName, 2).apply {
            execSQL("INSERT INTO tasks (id,title,notes,priority,project,done,createdAt,updatedAt,deleted) VALUES ('t1','Keep task','',1,'Home',0,1,2,0)")
            execSQL("INSERT INTO notes (id,title,content,tags,pinned,createdAt,updatedAt,deleted) VALUES ('n1','Keep note','body','',0,1,2,0)")
            close()
        }
        val db = helper.runMigrationsAndValidate(dbName, 3, true, Migrations.MIGRATION_2_3)
        db.query("SELECT title, parentId, section, recurrence FROM tasks WHERE id = 't1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Keep task", c.getString(0)); assertTrue(c.isNull(1)); assertEquals("", c.getString(2)); assertEquals("NONE", c.getString(3))
        }
        db.query("SELECT archived FROM notes WHERE id = 'n1'").use { c -> assertTrue(c.moveToFirst()); assertEquals(0, c.getInt(0)) }
        for (table in listOf("upi_payments", "receipts", "receipt_items", "totp_accounts", "wallet_cards", "documents", "recordings", "saved_places", "weather_locations")) {
            db.query("SELECT COUNT(*) FROM `$table`").use { c -> assertTrue(c.moveToFirst()); assertEquals(0, c.getInt(0)) }
        }
        db.close()
    }

    @Test fun migrateAllTheWayFrom1To3() {
        helper.createDatabase(dbName, 1).apply {
            execSQL("INSERT INTO notes (id,title,content,tags,pinned,createdAt,updatedAt,deleted) VALUES ('n1','From v1','body','',0,1,2,0)")
            close()
        }
        val db = helper.runMigrationsAndValidate(dbName, 3, true, *Migrations.ALL)
        db.query("SELECT title, archived FROM notes WHERE id = 'n1'").use { c -> assertTrue(c.moveToFirst()); assertEquals("From v1", c.getString(0)) }
        db.close()
    }

    @Test fun appOpensAVersion1DatabaseThroughTheRealBuilder() = runBlocking {
        helper.createDatabase(dbName, 1).apply {
            execSQL(
                "INSERT INTO safety_checkins (id,label,startedAt,deadlineAt,status,createdAt,updatedAt,deleted) " +
                    "VALUES ('c1','Walk home',1000,2000,'MISSED',1000,1500,0)"
            )
            close()
        }
        val context: Context = ApplicationProvider.getApplicationContext()
        val db = Room.databaseBuilder(context, AppDatabase::class.java, dbName).addMigrations(*Migrations.ALL).build()
        try {
            val row = db.safetyCheckinDao().get("c1")!!
            assertEquals("Walk home", row.label)
            assertFalse(row.acknowledged)
            db.safetyCheckinDao().save(row.copy(acknowledged = true))
            assertTrue(db.safetyCheckinDao().get("c1")!!.acknowledged)
        } finally {
            db.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test fun aBackupMadeOnSchema1ImportsIntoSchema2() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val db = AppDatabase.inMemory(context)
        try {
            val codec = SnapshotCodec(db)
            val checkin = SafetyCheckin(label = "Old backup", startedAt = 1, deadlineAt = 2)
            db.safetyCheckinDao().upsert(checkin)
            val snapshot = codec.export("old-device", null).put("schema", 1)
            // A schema-1 export has no such column at all.
            snapshot.getJSONObject("tables").getJSONArray("safety_checkins").getJSONObject(0).remove("acknowledged")
            codec.wipeAll()
            codec.import(snapshot, SnapshotCodec.Mode.REPLACE, null)
            val restored = db.safetyCheckinDao().get(checkin.id)!!
            assertEquals("Old backup", restored.label)
            assertFalse("missing column falls back to its SQL default", restored.acknowledged)
        } finally {
            db.close()
        }
    }
}
