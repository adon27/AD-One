package com.adone.app.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Every schema version bump adds a Migration here plus a case in MigrationTest.
 * Columns added by a migration MUST declare a SQL default so older backups/snapshots can still be imported.
 */
object Migrations {
    /** v2: safety_checkins.acknowledged - remembers that a missed check-in alert was dismissed. */
    val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE safety_checkins ADD COLUMN acknowledged INTEGER NOT NULL DEFAULT 0")
            // reminders.anchorAt: series anchor so monthly/yearly repeats do not drift (NULL = use triggerAt).
            db.execSQL("ALTER TABLE reminders ADD COLUMN anchorAt INTEGER")
        }
    }

    val ALL: Array<Migration> = arrayOf(MIGRATION_1_2)
}