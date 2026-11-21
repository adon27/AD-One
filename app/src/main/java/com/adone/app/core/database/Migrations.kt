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

    /**
     * v3 (phase 2): task sub-tasks/sections/repeat, note archive, and the new tables for UPI payments,
     * receipts, authenticator, ID wallet, documents, recordings, places and weather.
     * Statements are generated from Room's exported schema by qa/tools/gen_migration.py.
     */
    val MIGRATION_2_3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `tasks` ADD COLUMN `parentId` TEXT")
            db.execSQL("ALTER TABLE `tasks` ADD COLUMN `section` TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE `tasks` ADD COLUMN `recurrence` TEXT NOT NULL DEFAULT 'NONE'")
            db.execSQL("ALTER TABLE `notes` ADD COLUMN `archived` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("CREATE TABLE IF NOT EXISTS `upi_payments` (`id` TEXT NOT NULL, `payeeVpa` TEXT NOT NULL, `payeeName` TEXT NOT NULL, `amountMinor` INTEGER NOT NULL, `note` TEXT NOT NULL, `date` INTEGER NOT NULL, `status` TEXT NOT NULL, `txnRef` TEXT NOT NULL, `upiTxnId` TEXT NOT NULL, `categoryId` TEXT, `accountId` TEXT, `transactionId` TEXT, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_upi_payments_date` ON `upi_payments` (`date`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `receipts` (`id` TEXT NOT NULL, `merchant` TEXT NOT NULL, `address` TEXT NOT NULL, `phone` TEXT NOT NULL, `gstin` TEXT NOT NULL, `receiptNumber` TEXT NOT NULL, `date` INTEGER NOT NULL, `minuteOfDay` INTEGER, `subtotalMinor` INTEGER NOT NULL, `taxMinor` INTEGER NOT NULL, `discountMinor` INTEGER NOT NULL, `totalMinor` INTEGER NOT NULL, `paymentMethod` TEXT NOT NULL, `note` TEXT NOT NULL, `rawText` TEXT NOT NULL, `imageFile` TEXT NOT NULL, `transactionId` TEXT, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_receipts_date` ON `receipts` (`date`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `receipt_items` (`id` TEXT NOT NULL, `receiptId` TEXT NOT NULL, `position` INTEGER NOT NULL, `name` TEXT NOT NULL, `quantity` REAL NOT NULL, `unitPriceMinor` INTEGER NOT NULL, `amountMinor` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_receipt_items_receiptId` ON `receipt_items` (`receiptId`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `totp_accounts` (`id` TEXT NOT NULL, `cipher` TEXT NOT NULL, `sortOrder` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `wallet_cards` (`id` TEXT NOT NULL, `cipher` TEXT NOT NULL, `sortOrder` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `documents` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `kind` TEXT NOT NULL, `fileName` TEXT NOT NULL, `mime` TEXT NOT NULL, `sizeBytes` INTEGER NOT NULL, `pageCount` INTEGER NOT NULL, `textContent` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_documents_kind` ON `documents` (`kind`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `recordings` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `fileName` TEXT NOT NULL, `durationMs` INTEGER NOT NULL, `format` TEXT NOT NULL, `sampleRate` INTEGER NOT NULL, `channels` INTEGER NOT NULL, `sizeBytes` INTEGER NOT NULL, `note` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_recordings_createdAt` ON `recordings` (`createdAt`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `saved_places` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `address` TEXT NOT NULL, `latitude` REAL, `longitude` REAL, `kind` TEXT NOT NULL, `note` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `weather_locations` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `region` TEXT NOT NULL, `latitude` REAL NOT NULL, `longitude` REAL NOT NULL, `isDefault` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        }
    }

    val ALL: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3)
}