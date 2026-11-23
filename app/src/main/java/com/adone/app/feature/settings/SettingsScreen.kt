package com.adone.app.feature.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.navigation.NavHostController
import com.adone.app.BuildConfig
import com.adone.app.core.backup.AutoBackupRules
import com.adone.app.core.backup.BackupManager
import com.adone.app.core.datastore.Settings
import com.adone.app.core.reminders.Notifier
import com.adone.app.core.security.BiometricAuth
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.LocalAppContainer
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.TimeInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.util.Dates

private enum class Pending { NONE, BACKUP, RESTORE, AUTO_BACKUP }

@Composable
fun SettingsScreen(nav: NavHostController) {
    val vm = adViewModel { SettingsViewModel(it) }
    val settings by vm.settings.collectState()
    val busy by vm.busy.collectState()
    val message by vm.message.collectState()
    val vaultUnlocked by vm.vaultUnlocked.collectState()
    val context = LocalContext.current
    val container = LocalAppContainer.current
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it); vm.consumeMessage() }
    }

    // Permission state is re-read every time the user comes back from system settings.
    var fileStats by remember { mutableStateOf(vm.backupFileStats()) }
    var autoFileStats by remember { mutableStateOf(vm.autoBackupFileStats()) }
    var toolStats by remember { mutableStateOf(vm.backupToolStats()) }
    var canNotify by remember { mutableStateOf(Notifier.canPost(context)) }
    var exactAlarms by remember { mutableStateOf(container.reminderCenter.canScheduleExact()) }
    LifecycleResumeEffect(Unit) {
        canNotify = Notifier.canPost(context)
        exactAlarms = container.reminderCenter.canScheduleExact()
        fileStats = vm.backupFileStats()
        autoFileStats = vm.autoBackupFileStats()
        toolStats = vm.backupToolStats()
        onPauseOrDispose { }
    }

    // Passphrases are kept only in memory, never in saved instance state.
    var pending by remember { mutableStateOf(Pending.NONE) }
    var passphrase by remember { mutableStateOf("") }
    var askPassphraseFor by remember { mutableStateOf(Pending.NONE) }
    var restoreUri by remember { mutableStateOf<Uri?>(null) }
    var confirmRestore by remember { mutableStateOf(false) }
    var confirmErase by rememberSaveable { mutableStateOf(false) }
    var confirmErase2 by rememberSaveable { mutableStateOf(false) }
    var editCurrency by rememberSaveable { mutableStateOf(false) }
    var editSync by rememberSaveable { mutableStateOf(false) }
    var includeFiles by rememberSaveable { mutableStateOf(true) }

    val createBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BackupManager.MIME)) { uri ->
        if (uri != null && pending == Pending.BACKUP) vm.backup(uri, passphrase, includeFiles)
        pending = Pending.NONE; passphrase = ""
    }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { restoreUri = uri; askPassphraseFor = Pending.RESTORE }
    }
    val createCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) vm.exportCsv(uri)
    }
    val pickBackupFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && pending == Pending.AUTO_BACKUP) vm.enableAutoBackup(uri, passphrase)
        pending = Pending.NONE; passphrase = ""
    }

    // Actions that expose, replace or destroy data ask for the device credential first (when one is set up).
    fun requireAuth(title: String, action: () -> Unit) {
        if (!BiometricAuth.canAuthenticate(context)) { action(); return }
        BiometricAuth.prompt(context, title, "Confirm it is you") { ok, err ->
            if (ok) action() else if (err != null) vm.notify(err)
        }
    }

    fun open(action: String, withPackage: Boolean = true) {
        try {
            context.startActivity(Intent(action).apply {
                if (withPackage) {
                    data = Uri.parse("package:${context.packageName}")
                    putExtra(AndroidSettings.EXTRA_APP_PACKAGE, context.packageName)
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        } catch (e: Exception) {
            context.startActivity(Intent(AndroidSettings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    ScreenScaffold(title = "Settings", snackbar = snackbar) { padding ->
        val s = settings
        if (s == null) { CenterMessage("Loading…"); return@ScreenScaffold }
        LazyColumn(
            Modifier.fillMaxSize().testTag("settings"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth(), color = AdColors.Blue, trackColor = AdColors.Surface2) }

            item { SectionHeader("Appearance") }
            item { AppearanceCard(s.themeMode, s.accent) { mode, accent -> vm.setTheme(mode, accent) } }

            item { SectionHeader("General") }
            item {
                AdCard(onClick = { editCurrency = true }, modifier = Modifier.testTag("setting_currency")) {
                    Text("Currency symbol")
                    Text(s.currencySymbol, color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
                }
            }

            item { SectionHeader("Security") }
            item {
                AdCard {
                    SwitchRow(
                        "App lock", s.appLockEnabled,
                        onChange = { want ->
                            // Turning the lock on or off always requires proving who you are.
                            BiometricAuth.prompt(context, if (want) "Turn on app lock" else "Turn off app lock", "Confirm it is you") { ok, err ->
                                if (ok) vm.setAppLock(want)
                                else if (err != null) vm.notify(err)
                            }
                        },
                        description = if (BiometricAuth.canAuthenticate(context)) "Ask for fingerprint, face or screen lock when opening AD ONE"
                        else "Set a screen lock in Android settings to use this",
                        enabled = BiometricAuth.canAuthenticate(context),
                    )
                    if (s.appLockEnabled) {
                        DropdownInput(
                            "Lock after", listOf(0, 30, 60, 300, 900), s.lockTimeoutSeconds, vm::setLockTimeout,
                            optionLabel = { when { it == 0 -> "Immediately"; it < 60 -> "$it seconds"; else -> "${it / 60} minute${if (it == 60) "" else "s"}" } },
                        )
                    }
                    Text(
                        "The vault has its own lock and always re-locks when you leave the app.",
                        color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            item { SectionHeader("Notifications") }
            item {
                AdCard {
                    if (!canNotify) {
                        Text("Notifications are off, so reminders cannot be shown.", color = AdColors.Warn)
                        OutlinedButton(onClick = { open(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS) }) { Text("Open notification settings") }
                    }
                    if (!exactAlarms) {
                        Text("Exact alarms are not allowed, so reminders may arrive late.", color = AdColors.Warn)
                        OutlinedButton(onClick = { open(AndroidSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM) }) { Text("Allow exact alarms") }
                    }
                    if (canNotify && exactAlarms) Text("Reminders are delivered at the exact time.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
                    SwitchRow("Daily briefing", s.briefingEnabled, { vm.setBriefing(it, s.briefingMinute) }, description = "A summary of what is due, once a day")
                    if (s.briefingEnabled) TimeInput("Briefing time", s.briefingMinute, { m -> if (m != null) vm.setBriefing(true, m) })
                }
            }

            item { SectionHeader("Backup and restore") }
            item {
                AdCard {
                    Text("Backups are encrypted with a passphrase you choose. Without it a backup cannot be opened by anyone, including you.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
                    Text(
                        if (vaultUnlocked) "Vault is unlocked: vault items will be included."
                        else "Vault is locked: open and unlock the Vault first if you want its items in the backup.",
                        color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp),
                    )
                    SwitchRow(
                        "Include documents, photos and recordings", includeFiles, { includeFiles = it },
                        description = if (fileStats.first == 0) "No files stored yet"
                        else "${fileStats.first} file${if (fileStats.first == 1) "" else "s"}, about ${"%.1f".format(fileStats.second / 1048576.0)} MB. Scans, PDFs, receipt photos, recordings and ID wallet pictures.",
                        modifier = Modifier.testTag("switch_backup_files"),
                    )
                    Text(
                        "Tool data is always included: saved sites, hosts, bills, snippets and the other lists that tools keep themselves, plus tool preferences" +
                            (if (toolStats.first > 0) " (${toolStats.first} file${if (toolStats.first == 1) "" else "s"}, about ${"%.1f".format(toolStats.second / 1048576.0)} MB)" else "") +
                            ". On restore each tool's data is replaced as a whole by the copy in the backup, never merged; backups made before this version hold no tool data and leave it alone. Restart AD ONE after a restore.",
                        color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("text_backup_tool_data"),
                    )
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { requireAuth("Back up data") { askPassphraseFor = Pending.BACKUP } }, enabled = !busy, modifier = Modifier.testTag("btn_backup")) { Text("Back up now") }
                        OutlinedButton(onClick = { requireAuth("Restore data") { openBackup.launch(arrayOf("*/*")) } }, enabled = !busy, modifier = Modifier.testTag("btn_restore")) { Text("Restore") }
                    }
                    OutlinedButton(
                        onClick = { requireAuth("Export data") { createCsv.launch("adone-export-${java.time.LocalDate.now()}.zip") } }, enabled = !busy,
                        modifier = Modifier.padding(top = 4.dp).testTag("btn_export"),
                    ) { Text("Export data as CSV (not encrypted)") }
                    SwitchRow(
                        "Automatic backup", s.autoBackupEnabled,
                        onChange = { on -> if (on) askPassphraseFor = Pending.AUTO_BACKUP else vm.disableAutoBackup() },
                        description = "Saves an encrypted backup into a folder you choose, checks that it can be read back, and only then removes older copies. " +
                            "The vault is locked when it runs, so vault, authenticator and ID wallet entries are never in automatic backups: use Back up now above with the vault unlocked for those.",
                        modifier = Modifier.testTag("switch_auto_backup"),
                    )
                    if (s.autoBackupEnabled) {
                        DropdownInput(
                            "How often", AutoBackupRules.FREQUENCIES, s.autoBackupFrequency,
                            { vm.saveAutoBackupOptions(s.copy(autoBackupFrequency = it)) },
                            optionLabel = { if (it == AutoBackupRules.WEEKLY) "Every week" else "Every day" },
                        )
                        DropdownInput(
                            "Copies to keep", AutoBackupRules.KEEP_OPTIONS, s.autoBackupKeep,
                            { vm.saveAutoBackupOptions(s.copy(autoBackupKeep = it)) },
                            optionLabel = { "$it most recent" },
                        )
                        SwitchRow(
                            "Include tool data", s.autoBackupToolData,
                            { vm.saveAutoBackupOptions(s.copy(autoBackupToolData = it)) },
                            description = "Saved sites, hosts, bills, snippets and other tool lists, plus tool preferences. Small" +
                                (if (toolStats.first > 0) ": about ${"%.1f".format(toolStats.second / 1048576.0)} MB." else "."),
                            modifier = Modifier.testTag("switch_auto_backup_tool_data"),
                        )
                        SwitchRow(
                            "Include files in automatic backups", s.autoBackupFiles,
                            { vm.saveAutoBackupOptions(s.copy(autoBackupFiles = it)) },
                            description = (if (autoFileStats.first == 0) "No files stored yet. "
                            else "${autoFileStats.first} file${if (autoFileStats.first == 1) "" else "s"}, about ${"%.1f".format(autoFileStats.second / 1048576.0)} MB in every copy. ") +
                                "Scans, PDFs, receipt photos and recordings; ID wallet pictures are never included.",
                            modifier = Modifier.testTag("switch_auto_backup_files"),
                        )
                        if (s.autoBackupFiles && autoFileStats.second > 0) {
                            Text(
                                "Warning: with ${s.autoBackupKeep} copies kept, the folder can grow to about ${"%.0f".format(autoFileStats.second * s.autoBackupKeep / 1048576.0)} MB, and each backup takes longer.",
                                color = AdColors.Warn, style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.testTag("text_auto_backup_files_warning"),
                            )
                        }
                        SwitchRow(
                            "Only on Wi-Fi", s.autoBackupUnmeteredOnly,
                            { vm.saveAutoBackupOptions(s.copy(autoBackupUnmeteredOnly = it)) },
                            description = "Wait for an unmetered connection. Useful when the folder belongs to a cloud storage app; a folder on the phone needs no network.",
                            modifier = Modifier.testTag("switch_auto_backup_wifi"),
                        )
                        SwitchRow(
                            "Only while charging", s.autoBackupChargingOnly,
                            { vm.saveAutoBackupOptions(s.copy(autoBackupChargingOnly = it)) },
                            modifier = Modifier.testTag("switch_auto_backup_charging"),
                        )
                        OutlinedButton(onClick = vm::autoBackupNow, enabled = !busy, modifier = Modifier.padding(top = 4.dp).testTag("btn_auto_backup_now")) {
                            Text("Run automatic backup now")
                        }
                    }
                    if (s.lastBackupAt > 0) {
                        Text(
                            "Last backup: ${Dates.formatDateTime(s.lastBackupAt)} · ${s.lastBackupStatus}",
                            color = if (s.lastBackupStatus == "OK") AdColors.TextDim else AdColors.Warn,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.testTag("text_last_backup"),
                        )
                    }
                    if (s.autoBackupEnabled) {
                        Text(
                            if (s.lastAutoBackupOkAt > 0) "Last automatic backup that succeeded: ${Dates.formatDateTime(s.lastAutoBackupOkAt)}"
                            else "No automatic backup has succeeded yet.",
                            color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.testTag("text_last_auto_backup"),
                        )
                        if (AutoBackupRules.isStale(true, s.autoBackupFrequency, s.lastAutoBackupOkAt, s.autoBackupEnabledAt, System.currentTimeMillis())) {
                            Text(
                                "No automatic backup has succeeded for more than a week. Check the folder and use Run automatic backup now.",
                                color = AdColors.Warn, style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.testTag("text_auto_backup_stale"),
                            )
                        }
                    }
                }
            }

            item { SectionHeader("Sync (optional)") }
            item {
                AdCard {
                    Text(
                        "AD ONE works fully offline. Sync is off unless you set it up; data is encrypted on this device before it leaves it.",
                        color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall,
                    )
                    if (s.syncEnabled) {
                        Text(
                            if (s.syncType == "folder") "Syncing with a folder" else "Syncing with ${s.syncUrl}",
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        if (s.lastSyncAt > 0) {
                            Text(
                                "Last sync: ${Dates.formatDateTime(s.lastSyncAt)} · ${s.lastSyncStatus}",
                                color = if (s.lastSyncStatus == "OK") AdColors.TextDim else AdColors.Warn,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (s.syncEnabled) Button(onClick = vm::syncNow, enabled = !busy, modifier = Modifier.testTag("btn_sync_now")) { Text("Sync now") }
                        OutlinedButton(onClick = { requireAuth("Change sync settings") { editSync = true } }, enabled = !busy, modifier = Modifier.testTag("btn_sync_setup")) {
                            Text(if (s.syncEnabled) "Change" else "Set up sync")
                        }
                        if (s.syncEnabled) OutlinedButton(onClick = { requireAuth("Turn off sync") { vm.disableSync() } }, enabled = !busy) { Text("Turn off") }
                    }
                }
            }

            item { SectionHeader("Data") }
            item {
                AdCard {
                    OutlinedButton(onClick = { requireAuth("Erase all data") { confirmErase = true } }, enabled = !busy, modifier = Modifier.testTag("btn_erase")) {
                        Text("Erase all data", color = AdColors.Bad)
                    }
                }
            }

            item { SectionHeader("Shortcuts") }
            item {
                AdCard(onClick = { nav.navigate(com.adone.app.core.shortcuts.SHORTCUTS_ROUTE) { launchSingleTop = true } }, modifier = Modifier.testTag("btn_shortcuts")) {
                    Text("Home screen shortcuts", color = AdColors.Text)
                    Text("Put any module or tool, or a widget with eight buttons, on your home screen.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
                }
            }
            item { SectionHeader("Health") }
            item {
                AdCard(onClick = { nav.navigate(com.adone.app.core.resilience.DIAGNOSTICS_ROUTE) { launchSingleTop = true } }, modifier = Modifier.testTag("btn_diagnostics")) {
                    Text("Health and diagnostics", color = AdColors.Text)
                    Text("Self-check results, safety copies of your records, and problems AD ONE handled by itself.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
                }
            }
            item { SectionHeader("About") }
            item {
                AdCard(onClick = { nav.navigate(ABOUT_ROUTE) { launchSingleTop = true } }, modifier = Modifier.testTag("btn_about")) {
                    Text("AD ONE ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                    Text("Developer: $DEVELOPER_NAME", color = AdColors.Text, style = MaterialTheme.typography.bodyMedium)
                    Text("Offline-first. No accounts, no ads, no analytics. Tap for more.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        // ── dialogs ──
        if (editCurrency) CurrencyDialog(s.currencySymbol, onSave = { vm.setCurrency(it); editCurrency = false }, onDismiss = { editCurrency = false })

        if (askPassphraseFor != Pending.NONE) {
            val purpose = askPassphraseFor
            PassphraseDialog(
                title = when (purpose) {
                    Pending.RESTORE -> "Backup passphrase"
                    Pending.AUTO_BACKUP -> "Passphrase for automatic backups"
                    else -> "Choose a backup passphrase"
                },
                confirm = purpose != Pending.RESTORE,
                onDismiss = { askPassphraseFor = Pending.NONE; restoreUri = null },
                onOk = { p ->
                    passphrase = p
                    askPassphraseFor = Pending.NONE
                    when (purpose) {
                        Pending.BACKUP -> { pending = Pending.BACKUP; createBackup.launch(BackupManager.suggestedName()) }
                        Pending.AUTO_BACKUP -> { pending = Pending.AUTO_BACKUP; pickBackupFolder.launch(null) }
                        Pending.RESTORE -> confirmRestore = true
                        Pending.NONE -> Unit
                    }
                },
            )
        }

        if (confirmRestore) {
            ConfirmDialog(
                title = "Replace all data?",
                text = "Everything currently in AD ONE on this device will be replaced by the contents of the backup. This cannot be undone.",
                confirmLabel = "Restore",
                onConfirm = {
                    restoreUri?.let { vm.restore(it, passphrase) }
                    confirmRestore = false; restoreUri = null; passphrase = ""
                },
                onDismiss = { confirmRestore = false; restoreUri = null; passphrase = "" },
            )
        }

        if (confirmErase) {
            ConfirmDialog(
                title = "Erase all data?",
                text = "This permanently deletes every record in every module on this device, including the vault. Make a backup first if you may need anything.",
                confirmLabel = "Continue",
                onConfirm = { confirmErase = false; confirmErase2 = true },
                onDismiss = { confirmErase = false },
            )
        }
        if (confirmErase2) {
            ConfirmDialog(
                title = "Are you sure?",
                text = "There is no undo. All AD ONE data on this device will be gone.",
                confirmLabel = "Erase everything",
                onConfirm = { confirmErase2 = false; vm.eraseAll() },
                onDismiss = { confirmErase2 = false },
            )
        }

        if (editSync) SyncDialog(s, vm, onDismiss = { editSync = false })
    }
}

@Composable
private fun CurrencyDialog(current: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var value by rememberSaveable { mutableStateOf(current) }
    var error by remember { mutableStateOf<String?>(null) }
    FormDialog("Currency symbol", onDismiss, onSave = {
        error = SettingsRules.currencyError(value)
        if (error == null) onSave(value.trim())
    }) {
        TextInput(value, { value = it }, "Symbol", error = error, maxLength = 4, placeholder = "₹, $, €, £")
    }
}

@Composable
private fun PassphraseDialog(title: String, confirm: Boolean, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    // Deliberately `remember`, not `rememberSaveable`: a passphrase must not be written to saved state.
    var p1 by remember { mutableStateOf("") }
    var p2 by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    FormDialog(title, onDismiss, saveLabel = "Continue", onSave = {
        error = SettingsRules.passphraseError(p1, if (confirm) p2 else null)
        if (error == null) onOk(p1)
    }) {
        TextInput(p1, { p1 = it }, "Passphrase", isPassword = true, error = if (confirm) null else error, maxLength = 128)
        if (confirm) {
            TextInput(p2, { p2 = it }, "Repeat passphrase", isPassword = true, error = error, maxLength = 128)
            Text("Write it down somewhere safe. It cannot be recovered.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SyncDialog(s: Settings, vm: SettingsViewModel, onDismiss: () -> Unit) {
    val types = listOf("webdav" to "WebDAV server (HTTPS)", "folder" to "Folder on this device")
    var type by rememberSaveable { mutableStateOf(s.syncType) }
    var url by rememberSaveable { mutableStateOf(s.syncUrl) }
    var user by rememberSaveable { mutableStateOf(s.syncUser) }
    var password by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    var folder by remember { mutableStateOf<Uri?>(null) }
    var urlError by remember { mutableStateOf<String?>(null) }
    var passError by remember { mutableStateOf<String?>(null) }
    var folderError by remember { mutableStateOf<String?>(null) }
    val hasStoredPassphrase = s.syncPassphraseEnc.isNotEmpty()
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) { folder = uri; folderError = null } }

    FormDialog("Set up sync", onDismiss, onSave = {
        urlError = if (type == "webdav") SettingsRules.syncUrlError(url, allowHttp = BuildConfig.DEBUG) else null
        folderError = if (type == "folder" && folder == null && s.syncFolderUri.isEmpty()) "Choose a folder" else null
        // An empty passphrase keeps the stored one when editing an existing configuration.
        passError = if (passphrase.isEmpty() && hasStoredPassphrase) null else SettingsRules.passphraseError(passphrase, null)
        if (urlError == null && folderError == null && passError == null) {
            vm.saveSync(
                type = type, url = url, user = user,
                password = password.ifEmpty { if (s.syncPasswordEnc.isNotEmpty()) null else "" },
                folder = folder,
                passphrase = passphrase.ifEmpty { null },
            )
            onDismiss()
        }
    }) {
        DropdownInput("Sync with", types, types.firstOrNull { it.first == type }, { type = it.first }, optionLabel = { it.second })
        if (type == "webdav") {
            TextInput(url, { url = it }, "Server address", error = urlError, placeholder = "https://example.com/dav/adone/", maxLength = 500,
                keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri)
            TextInput(user, { user = it }, "User name", maxLength = 120, keyboardType = androidx.compose.ui.text.input.KeyboardType.Email)
            TextInput(password, { password = it }, if (s.syncPasswordEnc.isNotEmpty()) "Password (leave empty to keep)" else "Password", isPassword = true, maxLength = 200)
        } else {
            Column {
                OutlinedButton(onClick = { pickFolder.launch(null) }) { Text(if (folder != null || s.syncFolderUri.isNotEmpty()) "Change folder" else "Choose folder") }
                Text(
                    folderError ?: if (folder != null || s.syncFolderUri.isNotEmpty()) "Folder selected" else "Pick a folder that your cloud-drive app keeps in sync.",
                    color = if (folderError != null) AdColors.Bad else AdColors.TextDim, style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        TextInput(
            passphrase, { passphrase = it },
            if (hasStoredPassphrase) "Encryption passphrase (leave empty to keep)" else "Encryption passphrase",
            isPassword = true, error = passError, maxLength = 128,
        )
        Text("Use the same passphrase on every device you sync. It never leaves your devices.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
    }
}
