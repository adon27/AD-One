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
    // Automatic backup options. The defaults are what the app did before they existed (daily, 7 copies, no files,
    // no network or charging requirement), except that the small tool data now travels too.
    /** "daily" or "weekly" (see core.backup.AutoBackupRules). */
    val autoBackupFrequency: String = "daily",
    val autoBackupToolData: Boolean = true,
    val autoBackupFiles: Boolean = false,
    /** Copies to keep: 3, 7, 14 or 30. */
    val autoBackupKeep: Int = 7,
    val autoBackupUnmeteredOnly: Boolean = false,
    val autoBackupChargingOnly: Boolean = false,
    /** When an automatic backup last succeeded (written and verified); 0 = never recorded. */
    val lastAutoBackupOkAt: Long = 0,
    /** When automatic backup was switched on; the "no backup for a week" clock starts here. */
    val autoBackupEnabledAt: Long = 0,
    /** When the "no backup for a week" warning was last shown. */
    val backupStaleWarnedAt: Long = 0,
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
        val autoBackupFrequency = stringPreferencesKey("auto_backup_frequency")
        val autoBackupToolData = booleanPreferencesKey("auto_backup_tool_data")
        val autoBackupFiles = booleanPreferencesKey("auto_backup_files")
        val autoBackupKeep = intPreferencesKey("auto_backup_keep")
        val autoBackupUnmetered = booleanPreferencesKey("auto_backup_unmetered")
        val autoBackupCharging = booleanPreferencesKey("auto_backup_charging")
        val lastAutoBackupOkAt = longPreferencesKey("last_auto_backup_ok_at")
        val autoBackupEnabledAt = longPreferencesKey("auto_backup_enabled_at")
        val backupStaleWarnedAt = longPreferencesKey("backup_stale_warned_at")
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
            autoBackupFrequency = if (p[K.autoBackupFrequency] == "weekly") "weekly" else d.autoBackupFrequency,
            autoBackupToolData = p[K.autoBackupToolData] ?: d.autoBackupToolData,
            autoBackupFiles = p[K.autoBackupFiles] ?: d.autoBackupFiles,
            autoBackupKeep = (p[K.autoBackupKeep] ?: d.autoBackupKeep).let { if (it in AUTO_BACKUP_KEEP) it else d.autoBackupKeep },
            autoBackupUnmeteredOnly = p[K.autoBackupUnmetered] ?: d.autoBackupUnmeteredOnly,
            autoBackupChargingOnly = p[K.autoBackupCharging] ?: d.autoBackupChargingOnly,
            lastAutoBackupOkAt = p[K.lastAutoBackupOkAt] ?: 0,
            autoBackupEnabledAt = p[K.autoBackupEnabledAt] ?: 0,
            backupStaleWarnedAt = p[K.backupStaleWarnedAt] ?: 0,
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
        val wasEnabled = it[K.autoBackup] == true
        it[K.autoBackup] = enabled; it[K.backupFolderUri] = folderUri; it[K.backupPassphraseEnc] = passphraseEnc
        if (!enabled) {
            // Switched off (or erased): the "no backup for a week" clock and its history go too.
            it.remove(K.autoBackupEnabledAt); it.remove(K.lastAutoBackupOkAt); it.remove(K.backupStaleWarnedAt)
        } else if (!wasEnabled || (it[K.autoBackupEnabledAt] ?: 0L) == 0L) {
            it[K.autoBackupEnabledAt] = System.currentTimeMillis(); it.remove(K.backupStaleWarnedAt)
        }
    }
    suspend fun setBackupResult(at: Long, status: String) = context.dataStore.edit {
        it[K.lastBackupAt] = at; it[K.lastBackupStatus] = status
    }

    /** The options of the automatic backup. Values outside the offered choices fall back to the defaults. */
    suspend fun setAutoBackupOptions(
        frequency: String, includeToolData: Boolean, includeFiles: Boolean, keep: Int,
        unmeteredOnly: Boolean, chargingOnly: Boolean,
    ) = context.dataStore.edit {
        it[K.autoBackupFrequency] = if (frequency == "weekly") "weekly" else "daily"
        it[K.autoBackupToolData] = includeToolData
        it[K.autoBackupFiles] = includeFiles
        it[K.autoBackupKeep] = if (keep in AUTO_BACKUP_KEEP) keep else 7
        it[K.autoBackupUnmetered] = unmeteredOnly
        it[K.autoBackupCharging] = chargingOnly
    }

    /** An automatic backup was written and verified at [at]. */
    suspend fun setAutoBackupSucceeded(at: Long) = context.dataStore.edit {
        it[K.lastBackupAt] = at; it[K.lastBackupStatus] = "OK"; it[K.lastAutoBackupOkAt] = at; it.remove(K.backupStaleWarnedAt)
    }

    /** Starts the "no backup for a week" clock for an installation that had automatic backup on before the clock existed. */
    suspend fun startAutoBackupClock(at: Long) = context.dataStore.edit {
        if (it[K.autoBackup] == true && (it[K.autoBackupEnabledAt] ?: 0L) == 0L) it[K.autoBackupEnabledAt] = at
    }

    suspend fun setBackupStaleWarned(at: Long) = context.dataStore.edit { it[K.backupStaleWarnedAt] = at }

    private companion object {
        val AUTO_BACKUP_KEEP = setOf(3, 7, 14, 30)
    }
}
