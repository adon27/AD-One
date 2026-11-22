package com.adone.app.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

// A settings file that can no longer be read (power loss mid-write, storage fault) is replaced by defaults
// instead of failing every screen that reads a setting. Records are not in this file.
private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "adone_settings",
    corruptionHandler = androidx.datastore.core.handlers.ReplaceFileCorruptionHandler {
        com.adone.app.core.resilience.CrashGuard.post("AD ONE's settings file was unreadable and was reset to defaults. Your records are not affected; check Settings (app lock, sync, automatic backup).")
        androidx.datastore.preferences.core.emptyPreferences()
    },
)

/** Immutable snapshot of every user setting. Secrets here are Keystore-encrypted strings, never plaintext. */
data class Settings(
    val currencySymbol: String = "₹",
    val appLockEnabled: Boolean = false,
    val lockTimeoutSeconds: Int = 60,
    val journalLockEnabled: Boolean = false,
    val briefingEnabled: Boolean = true,
    val briefingMinute: Int = 7 * 60 + 30,
    val waterGoalMl: Int = 2500,
    val stepsGoal: Int = 8000,
    val sleepGoalHours: Int = 8,
    val screenTimeGoalMinutes: Int = 180,
    val deviceId: String = "",
    // Sync
    val syncEnabled: Boolean = false,
    /** "webdav" or "folder" */
    val syncType: String = "webdav",
    val syncUrl: String = "",
    val syncUser: String = "",
    val syncPasswordEnc: String = "",
    val syncFolderUri: String = "",
    val syncPassphraseEnc: String = "",
    val lastSyncAt: Long = 0,
    val lastSyncStatus: String = "",
    // Auto backup
    val autoBackupEnabled: Boolean = false,
    val backupFolderUri: String = "",
    val backupPassphraseEnc: String = "",
    val lastBackupAt: Long = 0,
    val lastBackupStatus: String = "",
    /** "system", "dark" or "light". Dark is the default look. */
    val themeMode: String = "dark",
    /** Key of the accent colour (see core.ui.Accent). */
    val accent: String = "blue",
)

class SettingsStore(private val context: Context) {
    private object K {
        val currency = stringPreferencesKey("currency_symbol")
        val appLock = booleanPreferencesKey("app_lock")
        val lockTimeout = intPreferencesKey("lock_timeout_s")
        val journalLock = booleanPreferencesKey("journal_lock")
        val briefing = booleanPreferencesKey("briefing")
        val briefingMinute = intPreferencesKey("briefing_minute")
        val waterGoal = intPreferencesKey("water_goal_ml")
        val stepsGoal = intPreferencesKey("steps_goal")
        val sleepGoal = intPreferencesKey("sleep_goal_h")
        val screenGoal = intPreferencesKey("screen_goal_min")
        val deviceId = stringPreferencesKey("device_id")
        val syncEnabled = booleanPreferencesKey("sync_enabled")
        val syncType = stringPreferencesKey("sync_type")
        val syncUrl = stringPreferencesKey("sync_url")
        val syncUser = stringPreferencesKey("sync_user")
        val syncPasswordEnc = stringPreferencesKey("sync_password_enc")
        val syncFolderUri = stringPreferencesKey("sync_folder_uri")
        val syncPassphraseEnc = stringPreferencesKey("sync_passphrase_enc")
        val lastSyncAt = longPreferencesKey("last_sync_at")
        val lastSyncStatus = stringPreferencesKey("last_sync_status")
        val autoBackup = booleanPreferencesKey("auto_backup")
        val backupFolderUri = stringPreferencesKey("backup_folder_uri")
        val backupPassphraseEnc = stringPreferencesKey("backup_passphrase_enc")
        val lastBackupAt = longPreferencesKey("last_backup_at")
        val lastBackupStatus = stringPreferencesKey("last_backup_status")
        val themeMode = stringPreferencesKey("theme_mode")
        val accent = stringPreferencesKey("accent")
    }

    val settings: Flow<Settings> = context.dataStore.data
        // A read error (storage briefly unavailable) falls back to defaults for that read instead of failing the screen.
        .catch { e -> if (e is java.io.IOException) emit(androidx.datastore.preferences.core.emptyPreferences()) else throw e }
        .map { p ->
        val d = Settings()
        Settings(
            currencySymbol = p[K.currency] ?: d.currencySymbol,
            appLockEnabled = p[K.appLock] ?: d.appLockEnabled,
            lockTimeoutSeconds = p[K.lockTimeout] ?: d.lockTimeoutSeconds,
            journalLockEnabled = p[K.journalLock] ?: d.journalLockEnabled,
            briefingEnabled = p[K.briefing] ?: d.briefingEnabled,
            briefingMinute = p[K.briefingMinute] ?: d.briefingMinute,
            waterGoalMl = p[K.waterGoal] ?: d.waterGoalMl,
            stepsGoal = p[K.stepsGoal] ?: d.stepsGoal,
            sleepGoalHours = p[K.sleepGoal] ?: d.sleepGoalHours,
            screenTimeGoalMinutes = p[K.screenGoal] ?: d.screenTimeGoalMinutes,
            deviceId = p[K.deviceId] ?: "",
            syncEnabled = p[K.syncEnabled] ?: false,
            syncType = p[K.syncType] ?: d.syncType,
            syncUrl = p[K.syncUrl] ?: "",
            syncUser = p[K.syncUser] ?: "",
            syncPasswordEnc = p[K.syncPasswordEnc] ?: "",
            syncFolderUri = p[K.syncFolderUri] ?: "",
            syncPassphraseEnc = p[K.syncPassphraseEnc] ?: "",
            lastSyncAt = p[K.lastSyncAt] ?: 0,
            lastSyncStatus = p[K.lastSyncStatus] ?: "",
            autoBackupEnabled = p[K.autoBackup] ?: false,
            backupFolderUri = p[K.backupFolderUri] ?: "",
            backupPassphraseEnc = p[K.backupPassphraseEnc] ?: "",
            lastBackupAt = p[K.lastBackupAt] ?: 0,
            lastBackupStatus = p[K.lastBackupStatus] ?: "",
            themeMode = p[K.themeMode] ?: d.themeMode,
            accent = p[K.accent] ?: d.accent,
        )
    }

    suspend fun current(): Settings = settings.first()

    /** Stable random id for this installation, used to break sync ties deterministically. */
    suspend fun deviceId(): String {
        current().deviceId.takeIf { it.isNotEmpty() }?.let { return it }
        val id = UUID.randomUUID().toString()
        context.dataStore.edit { if (it[K.deviceId].isNullOrEmpty()) it[K.deviceId] = id }
        return current().deviceId
    }

    suspend fun setTheme(mode: String, accent: String) = context.dataStore.edit { it[K.themeMode] = mode.take(12); it[K.accent] = accent.take(16) }
    suspend fun setCurrencySymbol(v: String) = context.dataStore.edit { it[K.currency] = v.trim().take(4) }
    suspend fun setAppLock(v: Boolean) = context.dataStore.edit { it[K.appLock] = v }
    suspend fun setLockTimeout(seconds: Int) = context.dataStore.edit { it[K.lockTimeout] = seconds.coerceIn(0, 3600) }
    suspend fun setJournalLock(v: Boolean) = context.dataStore.edit { it[K.journalLock] = v }
    suspend fun setBriefing(enabled: Boolean, minute: Int) = context.dataStore.edit {
        it[K.briefing] = enabled; it[K.briefingMinute] = minute.coerceIn(0, 1439)
    }
    suspend fun setWaterGoal(ml: Int) = context.dataStore.edit { it[K.waterGoal] = ml.coerceIn(250, 10000) }
    suspend fun setStepsGoal(steps: Int) = context.dataStore.edit { it[K.stepsGoal] = steps.coerceIn(500, 100000) }
    suspend fun setSleepGoal(hours: Int) = context.dataStore.edit { it[K.sleepGoal] = hours.coerceIn(3, 14) }
    suspend fun setScreenTimeGoal(minutes: Int) = context.dataStore.edit { it[K.screenGoal] = minutes.coerceIn(15, 1440) }

    suspend fun setSyncConfig(
        enabled: Boolean, type: String, url: String, user: String,
        passwordEnc: String, folderUri: String, passphraseEnc: String,
    ) = context.dataStore.edit {
        it[K.syncEnabled] = enabled; it[K.syncType] = type; it[K.syncUrl] = url.trim(); it[K.syncUser] = user.trim()
        it[K.syncPasswordEnc] = passwordEnc; it[K.syncFolderUri] = folderUri; it[K.syncPassphraseEnc] = passphraseEnc
    }
    suspend fun setSyncResult(at: Long, status: String) = context.dataStore.edit {
        it[K.lastSyncAt] = at; it[K.lastSyncStatus] = status
    }

    suspend fun setAutoBackup(enabled: Boolean, folderUri: String, passphraseEnc: String) = context.dataStore.edit {
        it[K.autoBackup] = enabled; it[K.backupFolderUri] = folderUri; it[K.backupPassphraseEnc] = passphraseEnc
    }
    suspend fun setBackupResult(at: Long, status: String) = context.dataStore.edit {
        it[K.lastBackupAt] = at; it[K.lastBackupStatus] = status
    }
}
