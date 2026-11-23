package com.adone.app.feature.settings

import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.backup.SnapshotFormatException
import com.adone.app.core.datastore.Settings
import com.adone.app.core.di.AppContainer
import com.adone.app.core.security.AuthRequiredException
import com.adone.app.core.security.NotAnAdOneFileException
import com.adone.app.core.security.PassphraseCrypto
import com.adone.app.core.security.WrongPassphraseException
import com.adone.app.core.sync.SyncOutcome
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.Validate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Pure validation for the settings forms (unit tested). */
object SettingsRules {
    fun passphraseError(passphrase: String, confirm: String?): String? = when {
        passphrase.length < PassphraseCrypto.MIN_PASSPHRASE_LENGTH ->
            "Use at least ${PassphraseCrypto.MIN_PASSPHRASE_LENGTH} characters"
        passphrase.length > 128 -> "Use at most 128 characters"
        confirm != null && confirm != passphrase -> "The two passphrases do not match"
        else -> null
    }

    fun currencyError(symbol: String): String? = when {
        symbol.isBlank() -> "Enter a currency symbol"
        symbol.trim().length > 4 -> "Use at most 4 characters"
        else -> null
    }

    fun syncUrlError(url: String, allowHttp: Boolean): String? =
        if (url.isBlank()) "Enter the server address" else Validate.url(url, httpsOnly = !allowHttp)
}

/** Preference files and private folders, owned by individual features, that "Erase all data" must also remove. */
private val ERASE_PREFS = listOf("vault_autofill_links", "vault_passkey_index", "news_prefs", "smscapture_prefs", "reading_prefs", "auth_icons_prefs", "aichat_prefs")
private val ERASE_DIRS = listOf("news_cache", "nettools", "ittools", "webadmin", "bills", "lend", "expiry", "snippets", "worklog", "clients", "runbooks", "reading_packs", "faith", "aichat", "aichat_models")

class SettingsViewModel(private val c: AppContainer) : ViewModel() {
    val settings: StateFlow<Settings?> = c.settings.settings.let { flow ->
        MutableStateFlow<Settings?>(null).also { out -> viewModelScope.launch { flow.collect { out.value = it } } }
    }

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    /** One-shot user messages shown as snackbars. */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message
    fun consumeMessage() { _message.value = null }
    fun notify(text: String) { _message.value = text }

    val vaultUnlocked: StateFlow<Boolean> = c.vaultSession.unlocked.stateInVm(viewModelScope, false)

    private fun task(block: suspend () -> String) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            _message.value = try {
                block()
            } catch (e: WrongPassphraseException) {
                "Wrong passphrase, or the file is damaged."
            } catch (e: NotAnAdOneFileException) {
                "That file is not an AD ONE backup."
            } catch (e: SnapshotFormatException) {
                e.message ?: "The backup cannot be read."
            } catch (e: AuthRequiredException) {
                "Unlock the vault again and retry."
            } catch (e: SecurityException) {
                "AD ONE no longer has access to that location."
            } catch (e: java.io.IOException) {
                "File error: ${e.message ?: "could not read or write"}"
            } catch (e: IllegalArgumentException) {
                e.message ?: "Invalid input."
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                "That needed more memory than this phone could give. Nothing was changed."
            } catch (e: Throwable) {
                // Never let a backup/restore/sync failure take the app down.
                com.adone.app.core.resilience.CrashGuard.record(c.appContext, e, "settings", "Shown as a message")
                "That did not work (${e.javaClass.simpleName}). Nothing was changed."
            } finally {
                _busy.value = false
            }
        }
    }

    fun setTheme(mode: String, accent: String) = viewModelScope.launch { c.settings.setTheme(mode, accent) }
    fun setCurrency(symbol: String) = viewModelScope.launch { c.settings.setCurrencySymbol(symbol) }
    fun setAppLock(enabled: Boolean) = viewModelScope.launch { c.settings.setAppLock(enabled) }
    fun setLockTimeout(seconds: Int) = viewModelScope.launch { c.settings.setLockTimeout(seconds) }
    fun setBriefing(enabled: Boolean, minute: Int) = viewModelScope.launch {
        c.settings.setBriefing(enabled, minute)
        c.workScheduler.scheduleBriefing(enabled, minute)
    }

    /** Count and total bytes of the private files (documents, photos, recordings) a backup can include. */
    fun backupFileStats(): Pair<Int, Long> = c.backupManager.fileStats()

    /** The same for automatic backups, which never carry ID wallet pictures (the vault is locked when they run). */
    fun autoBackupFileStats(): Pair<Int, Long> = c.backupManager.fileStats(includeWallet = false)

    /** Count and total bytes of the tools' own stores (saved sites, hosts, lists) that travel with every backup. */
    fun backupToolStats(): Pair<Int, Long> = c.backupManager.toolDataStats()

    /** Saves the automatic backup options held in [s] and, when it is on, updates the running schedule. */
    fun saveAutoBackupOptions(s: Settings) = viewModelScope.launch {
        c.settings.setAutoBackupOptions(
            s.autoBackupFrequency, s.autoBackupToolData, s.autoBackupFiles, s.autoBackupKeep,
            s.autoBackupUnmeteredOnly, s.autoBackupChargingOnly,
        )
        if (s.autoBackupEnabled) {
            c.workScheduler.scheduleAutoBackup(
                true,
                com.adone.app.core.backup.AutoBackupRules.plan(s.autoBackupFrequency, s.autoBackupUnmeteredOnly, s.autoBackupChargingOnly),
                replace = true,
            )
        }
    }

    /** Runs the automatic backup right now, with the stored folder, passphrase and options. */
    fun autoBackupNow() = task { c.backupManager.runAutoBackup().message }

    fun backup(uri: Uri, passphrase: String, includeFiles: Boolean) = task {
        val vault = c.vaultSession.bridgeOrNull()
        val report = c.backupManager.backupWithReport(uri, passphrase.toCharArray(), vault, includeFiles)
        val files = report.files
        buildString {
            append("Backup saved")
            append(if (includeFiles) " with $files file${if (files == 1) "" else "s"}" else " (records, no files)")
            append(if (report.toolSkipped > 0) " and tool data (${report.toolSkipped} item${if (report.toolSkipped == 1) "" else "s"} too large or unreadable left out)." else " and tool data.")
            append(if (vault != null) " The vault, authenticator and ID wallet are included." else " The vault was locked, so vault, authenticator and ID wallet entries are not in this backup.")
        }
    }

    fun restore(uri: Uri, passphrase: String) = task {
        val result = c.backupManager.restoreFrom(uri, passphrase.toCharArray(), c.vaultSession.bridgeOrNull())
        buildString {
            append("Restored ${result.rowsApplied} records")
            append(
                when {
                    result.filesIncluded -> " and ${result.filesRestored} file${if (result.filesRestored == 1) "" else "s"}."
                    else -> ". This backup held records only, so documents, photos and recordings on this phone were left as they are."
                }
            )
            if (result.vaultRowsSkipped > 0) {
                append(" ${result.vaultRowsSkipped} vault items were skipped because the vault is locked: unlock it and restore again to bring them in.")
            }
            if (result.toolDataIncluded) {
                append(" Tool data (saved sites, hosts, lists and tool preferences) was replaced by the backup's copy")
                if (result.toolItemsSkipped > 0) append("; ${result.toolItemsSkipped} item${if (result.toolItemsSkipped == 1) " was" else "s were"} skipped (unknown to this version, or too large)")
                append(". Close AD ONE and open it again so every tool shows it.")
            } else {
                append(" This backup holds no tool data, so saved sites, hosts and other tool lists were left as they are.")
            }
        }
    }

    fun exportCsv(uri: Uri) = task {
        val n = c.backupManager.exportCsvZip(uri)
        "Exported $n tables as CSV. This file is not encrypted."
    }

    /**
     * Full local reset. Sync and automatic backup are switched off FIRST, otherwise the next sync would
     * simply download everything again. Stored secrets, encryption keys, folder permissions and posted
     * notifications are removed too. Copies on a sync server or in backup files are outside our reach.
     */
    fun eraseAll() = task {
        c.workScheduler.scheduleSync(false)
        c.workScheduler.scheduleAutoBackup(false)
        c.settings.setSyncConfig(false, "webdav", "", "", "", "", "")
        c.settings.setSyncResult(0, "")
        c.settings.setAutoBackup(false, "", "")
        c.settings.setBackupResult(0, "")
        // A recording in progress would otherwise write a new file and row right after the wipe.
        runCatching { c.appContext.stopService(Intent().setClassName(c.appContext, "com.adone.app.feature.recorder.RecorderService")) }
        kotlinx.coroutines.delay(500)
        withContext(Dispatchers.IO) {
            c.snapshotCodec.wipeAll(); c.fileStore.wipeAll()
            // The safety copies and the problem journal hold or describe the same records: they go too.
            com.adone.app.core.resilience.DatabaseGuard.wipe(c.appContext)
            com.adone.app.core.resilience.CrashGuard.log(c.appContext).clear()
            java.io.File(c.appContext.filesDir, "restore_staging").deleteRecursively()
            c.appContext.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
            runCatching { c.appContext.getSystemService(android.content.ClipboardManager::class.java)?.clearPrimaryClip() }
            // Per-feature private caches and preferences that live outside the database and FileStore.
            java.io.File(c.appContext.filesDir, "weather_cache").deleteRecursively()
            c.appContext.getSharedPreferences("weather_prefs", android.content.Context.MODE_PRIVATE).edit().clear().commit()
            // Every other feature's private preferences and caches (links, mappings, history, saved hosts).
            // Stops model downloads and frees the loaded model before its files are deleted below.
            runCatching { com.adone.app.feature.aichat.AiChat.eraseAll(c.appContext) }
            for (name in ERASE_PREFS) runCatching { c.appContext.getSharedPreferences(name, android.content.Context.MODE_PRIVATE).edit().clear().commit() }
            for (dir in ERASE_DIRS) runCatching { java.io.File(c.appContext.filesDir, dir).deleteRecursively() }
            // The website monitor keeps its sites in memory and has a background job: forget both.
            runCatching { com.adone.app.feature.webadmin.data.WebStore.forget(); com.adone.app.feature.webadmin.work.WebAdminMonitor.ensureScheduled(c.appContext) }
            // The newer tools cache their lists in memory too.
            runCatching { com.adone.app.feature.bills.data.BillsStore.forget(c.appContext) }
            runCatching { com.adone.app.feature.lend.data.LendStore.forget(c.appContext) }
            runCatching { com.adone.app.feature.expiry.data.ExpiryStore.forget(c.appContext) }
            runCatching { com.adone.app.feature.snippets.data.SnippetStore.forget(c.appContext) }
            runCatching { com.adone.app.feature.worklog.data.WorkStore.forget(c.appContext) }
            runCatching { com.adone.app.feature.clients.data.ClientsStore.forget(c.appContext) }
            runCatching { com.adone.app.feature.runbooks.data.RunbooksStore.forget(c.appContext) }
            runCatching { com.adone.app.feature.reading.data.LibraryStore.forget() }
            runCatching { com.adone.app.feature.faith.data.FaithStore.forget(c.appContext) }
            runCatching { com.adone.app.feature.reading.data.ReadingUpdates.ensureScheduled(c.appContext) }
            com.adone.app.core.widgets.WidgetUpdater.refreshAll(c.appContext)
        }
        c.vaultSession.lock()
        runCatching { c.vaultCrypto.deleteKey() }
        runCatching { c.prefsCrypto.deleteKey() }
        val resolver = c.appContext.contentResolver
        resolver.persistedUriPermissions.forEach { p ->
            runCatching {
                resolver.releasePersistableUriPermission(
                    p.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
        }
        androidx.core.app.NotificationManagerCompat.from(c.appContext).cancelAll()
        "All data on this device was erased and sync was turned off. Copies on a sync server or in backup files are not affected."
    }

    /** True when both URLs point at the same scheme, host and port. */
    private fun sameOrigin(a: String, b: String): Boolean = runCatching {
        val x = java.net.URL(a.trim()); val y = java.net.URL(b.trim())
        x.protocol == y.protocol && x.host.equals(y.host, ignoreCase = true) &&
            (if (x.port == -1) x.defaultPort else x.port) == (if (y.port == -1) y.defaultPort else y.port)
    }.getOrDefault(false)

    /** Keeps read/write access to a folder across restarts. */
    private fun persistFolder(uri: Uri) {
        c.appContext.contentResolver.takePersistableUriPermission(
            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
    }

    fun enableAutoBackup(folder: Uri, passphrase: String) = task {
        persistFolder(folder)
        c.settings.setAutoBackup(true, folder.toString(), c.prefsCrypto.encryptString(passphrase))
        val s = c.settings.current()
        c.workScheduler.scheduleAutoBackup(
            true,
            com.adone.app.core.backup.AutoBackupRules.plan(s.autoBackupFrequency, s.autoBackupUnmeteredOnly, s.autoBackupChargingOnly),
            replace = true,
        )
        "Automatic backup is on. The vault is locked when it runs, so vault, authenticator and ID wallet entries are not in automatic backups."
    }

    fun disableAutoBackup() = viewModelScope.launch {
        c.settings.setAutoBackup(false, "", "")
        c.workScheduler.scheduleAutoBackup(false)
    }

    fun saveSync(type: String, url: String, user: String, password: String?, folder: Uri?, passphrase: String?) = task {
        val current = c.settings.current()
        // A stored password is only ever reused for the server it was entered for.
        require(type != "webdav" || password != null || sameOrigin(url, current.syncUrl)) {
            "Enter the password again for the new server."
        }
        if (folder != null) persistFolder(folder)
        c.settings.setSyncConfig(
            enabled = true, type = type, url = url, user = user,
            // null means "keep the stored secret" so the user does not have to retype it on every edit.
            passwordEnc = if (password == null) current.syncPasswordEnc else c.prefsCrypto.encryptString(password),
            folderUri = folder?.toString() ?: current.syncFolderUri,
            passphraseEnc = if (passphrase == null) current.syncPassphraseEnc else c.prefsCrypto.encryptString(passphrase),
        )
        c.workScheduler.scheduleSync(true)
        "Sync settings saved."
    }

    fun disableSync() = viewModelScope.launch {
        val s = c.settings.current()
        c.settings.setSyncConfig(false, s.syncType, s.syncUrl, s.syncUser, "", s.syncFolderUri, "")
        c.workScheduler.scheduleSync(false)
        _message.value = "Sync is off. Stored sync secrets were removed from this device."
    }

    fun syncNow() = task {
        when (val outcome = c.syncEngine.sync(c.vaultSession.bridgeOrNull())) {
            is SyncOutcome.Success -> "Sync complete. ${outcome.rowsPulled} changes received.".also { runCatching { c.fileJanitor.clean() } } +
                if (outcome.vaultRowsSkipped > 0) " Vault items were not merged because the vault is locked." else ""
            is SyncOutcome.Failure -> outcome.message
            SyncOutcome.NotConfigured -> "Set up sync first."
        }
    }
}
