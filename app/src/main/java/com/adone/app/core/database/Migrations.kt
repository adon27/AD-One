package com.adone.app.core.database

import androidx.room.migration.Migration

/**
 * Every schema version bump adds a Migration here plus a case in MigrationTest.
 * Columns added by a migration MUST declare a SQL default so older backups/snapshots can still be imported.
 */
object Migrations {
    val ALL: Array<Migration> = arrayOf()
}
