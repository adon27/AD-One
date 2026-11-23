package com.adone.app.core.di

import android.content.Context
import com.adone.app.core.backup.BackupManager
import com.adone.app.core.backup.SnapshotCodec
import com.adone.app.core.database.AppDatabase
import com.adone.app.core.datastore.SettingsStore
import com.adone.app.core.reminders.ReminderCenter
import com.adone.app.core.security.CryptoManager
import com.adone.app.core.security.VaultSession
import com.adone.app.core.sync.SyncEngine
import com.adone.app.core.work.WorkScheduler

/**
 * Manual dependency injection: one instance per process, created in [com.adone.app.AdOneApp].
 * Feature repositories are constructed by their ViewModel factories from the members exposed here.
 */
class AppContainer(context: Context, database: AppDatabase? = null) {
    val appContext: Context = context.applicationContext
    val db: AppDatabase = database ?: AppDatabase.build(appContext)
    val settings = SettingsStore(appContext)
    val prefsCrypto = CryptoManager.prefs(appContext)
    val vaultCrypto = CryptoManager.vault(appContext)
    val vaultSession = VaultSession(vaultCrypto)
    val reminderCenter = ReminderCenter(appContext, db.reminderDao(), db.safetyCheckinDao())
    val snapshotCodec = SnapshotCodec(db)
    val fileStore = com.adone.app.core.files.FileStore(appContext)
    val fileJanitor = com.adone.app.core.files.FileJanitor(db, fileStore)
    val backupManager = BackupManager(appContext, snapshotCodec, settings, reminderCenter, fileStore, fileJanitor, prefsCrypto)
    val syncEngine = SyncEngine(appContext, snapshotCodec, settings, prefsCrypto, reminderCenter)
    val workScheduler = WorkScheduler(appContext)
}
