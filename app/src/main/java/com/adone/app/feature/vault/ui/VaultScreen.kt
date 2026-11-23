package com.adone.app.feature.vault.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.StickyNote2
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.adone.app.core.database.entity.VaultCategory
import com.adone.app.core.security.BiometricAuth
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.SecureScreen
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.selectedChipColors
import com.adone.app.core.ui.tagsAsIds
import com.adone.app.core.util.Dates
import com.adone.app.feature.vault.autofill.VaultAutofillCard
import com.adone.app.feature.vault.passkey.VaultPasskeysCard
import com.adone.app.feature.vault.data.VaultRepository
import com.adone.app.feature.vault.domain.CustomField
import com.adone.app.feature.vault.domain.PasswordGenerator
import com.adone.app.feature.vault.domain.PasswordOptions
import com.adone.app.feature.vault.domain.VaultFilter
import com.adone.app.feature.vault.domain.VaultKinds
import com.adone.app.feature.vault.domain.VaultPayload
import com.adone.app.feature.vault.domain.VaultTotp
import com.adone.app.feature.vault.domain.VaultValidation
import kotlinx.coroutines.delay
import java.time.LocalDate

private const val FILTER_ALL = "All"
private const val FOLDER_ALL = "All folders"
private const val FOLDER_NONE = "No folder"
internal const val MASK = "••••••••"

@Composable
fun VaultScreen(onBack: () -> Unit) {
    // FLAG_SECURE for as long as any vault UI is on screen — locked or not.
    SecureScreen()

    val vm = adViewModel { VaultViewModel(VaultRepository(it)) }
    val state by vm.state.collectState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }

    // Only ids and flags are saved; secrets never enter saved instance state.
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmReset by rememberSaveable { mutableStateOf(false) }
    var confirmRemoveUnreadable by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf(FILTER_ALL) }
    var folderFilter by rememberSaveable { mutableStateOf(FOLDER_ALL) }
    var favoritesOnly by rememberSaveable { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var topMenu by remember { mutableStateOf(false) }
    var showHealth by rememberSaveable { mutableStateOf(false) }
    var showImportIntro by rememberSaveable { mutableStateOf(false) }
    var showExport by rememberSaveable { mutableStateOf(false) }
    var exportFormatName by rememberSaveable { mutableStateOf(VaultExportFormat.BITWARDEN_JSON.name) }
    val exportFormat = VaultExportFormat.valueOf(exportFormatName)

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.importFile(uri) }
    val createJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.exportTo(uri, VaultExportFormat.BITWARDEN_JSON)
    }
    val createCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) vm.exportTo(uri, VaultExportFormat.CSV)
    }
    fun launchPicker(launch: () -> Unit) {
        try {
            launch()
        } catch (e: android.content.ActivityNotFoundException) {
            vm.showNotice("No app on this phone can open the file picker.")
        }
    }

    // Idle lock: checked on resume and then every 15 s while the screen is visible.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, vm) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                vm.tick()
                delay(15_000)
            }
        }
    }

    val notice = vm.notice
    LaunchedEffect(notice) {
        if (notice != null) {
            snackbar.showSnackbar(notice)
            vm.noticeShown()
        }
    }

    // Anything open is closed when the vault locks, so nothing decrypted stays composed.
    LaunchedEffect(state.unlocked) {
        if (!state.unlocked) {
            detailId = null
            deletingId = null
            query = ""
            topMenu = false
            showHealth = false
            showImportIntro = false
            showExport = false
        }
    }

    val unlock = {
        BiometricAuth.prompt(context, "Unlock vault", "Confirm it is you to open your vault") { ok, error ->
            if (ok) vm.onAuthenticated() else if (error != null) vm.showNotice(error)
        }
    }

    val showList = state.deviceSecure && !state.keyInvalidated && state.unlocked && !state.loading
    ScreenScaffold(
        title = "Vault",
        onBack = onBack,
        snackbar = snackbar,
        actions = {
            if (state.unlocked && state.deviceSecure) {
                IconButton(onClick = { vm.lockNow() }, modifier = Modifier.testTag("vault_lock_now")) {
                    Icon(Icons.Filled.Lock, contentDescription = "Lock now")
                }
            }
            if (showList) {
                Box {
                    IconButton(onClick = { topMenu = true; vm.touch() }, modifier = Modifier.testTag("vault_menu")) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "More options")
                    }
                    DropdownMenu(expanded = topMenu, onDismissRequest = { topMenu = false }, containerColor = AdColors.Surface2, modifier = Modifier.tagsAsIds()) {
                        DropdownMenuItem(text = { Text("Password health") }, onClick = { topMenu = false; showHealth = true; vm.touch() })
                        DropdownMenuItem(text = { Text("Import") }, onClick = { topMenu = false; showImportIntro = true; vm.touch() })
                        DropdownMenuItem(
                            text = { Text("Export") }, enabled = state.entries.isNotEmpty(),
                            onClick = { topMenu = false; showExport = true; vm.touch() },
                        )
                        // Information only: passkeys are not supported yet, so this is not a control.
                        DropdownMenuItem(text = { Text("Passkeys: planned") }, enabled = false, onClick = {})
                    }
                }
            }
        },
        fab = if (showList) ({ AddFab("New item") { vm.startCreate(if (filter in VaultCategory.all) filter else VaultCategory.LOGIN) } }) else null,
    ) { padding ->
        // Any touch on the screen counts as activity for the idle timer.
        Box(
            Modifier.fillMaxSize().pointerInput(vm) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    vm.touch()
                }
            }
        ) {
            when {
                !state.deviceSecure -> MessagePanel(
                    padding, Icons.Filled.Warning, "Screen lock required",
                    "The vault encrypts your items with a key that only works after you unlock your phone. " +
                        "Set a PIN, pattern or password in Android settings (Security → Screen lock), then come back.\n\n" +
                        "Important: removing or resetting the screen lock destroys that key. Items saved in the vault " +
                        "before the screen lock was removed cannot be opened again, except from an encrypted backup " +
                        "made while the vault was unlocked.",
                )
                state.keyInvalidated -> MessagePanel(
                    padding, Icons.Filled.Warning, "Vault key no longer valid",
                    "The screen lock of this phone was removed or changed, and Android destroyed the encryption key of the vault. " +
                        "The existing items cannot be recovered on this device. Reset the vault to start again " +
                        "(you can restore items from an encrypted backup afterwards).",
                ) {
                    Button(onClick = { confirmReset = true }, modifier = Modifier.testTag("vault_reset")) { Text("Reset vault") }
                }
                !state.unlocked -> MessagePanel(
                    padding, Icons.Filled.Lock, "Vault is locked",
                    when {
                        vm.pending is VaultPendingWork.ImportFile -> "Unlock to read the file you picked."
                        vm.pending is VaultPendingWork.Export -> "Confirm it is you to write the export file."
                        vm.draft != null -> "Unlock to finish saving the item you were editing. What you typed has been kept."
                        vm.importPreview != null || vm.csvMapping != null -> "Unlock to finish the import. Nothing was lost."
                        else -> "Your items are encrypted on this device. Unlock with your fingerprint, face or screen lock."
                    },
                ) {
                    if (vm.pending !is VaultPendingWork.Export) {
                        Button(onClick = unlock, modifier = Modifier.testTag("vault_unlock")) { Text("Unlock") }
                    }
                }
                state.loading -> CenterMessage("Decrypting…")
                else -> VaultList(
                    padding = padding, state = state, busy = vm.busy,
                    filter = filter, onFilter = { filter = it; vm.touch() },
                    folderFilter = folderFilter, onFolderFilter = { folderFilter = it; vm.touch() },
                    favoritesOnly = favoritesOnly, onFavoritesOnly = { favoritesOnly = it; vm.touch() },
                    query = query, onQuery = { query = it; vm.touch() },
                    onOpen = { detailId = it; vm.touch() }, onEdit = { vm.startEdit(it) }, onDelete = { deletingId = it; vm.touch() },
                    onFavorite = { vm.toggleFavorite(it) },
                    onRemoveUnreadable = { confirmRemoveUnreadable = true },
                )
            }
        }
    }

    if (state.unlocked && !state.keyInvalidated) {
        state.entries.firstOrNull { it.id == detailId }?.let { entry ->
            VaultDetail(
                entry, onTouch = vm::touch, onEdit = { detailId = null; vm.startEdit(entry.id) },
                onFavorite = { vm.toggleFavorite(entry.id) }, onClose = { detailId = null },
            )
        }
        if (vm.draft != null) VaultForm(vm, folders = remember(state.entries) { VaultValidation.folders(state.entries.map { it.payload }) })
        state.entries.firstOrNull { it.id == deletingId }?.let { entry ->
            ConfirmDialog(
                title = "Delete item?",
                text = "\"${entry.payload.title}\" will be deleted from the vault.",
                onConfirm = { vm.delete(entry.id); deletingId = null },
                onDismiss = { deletingId = null },
            )
        }
        if (confirmRemoveUnreadable) {
            ConfirmDialog(
                title = "Remove unreadable items?",
                text = "${state.unreadableIds.size} item(s) that can no longer be decrypted will be deleted.",
                confirmLabel = "Remove",
                onConfirm = { vm.removeUnreadable(); confirmRemoveUnreadable = false },
                onDismiss = { confirmRemoveUnreadable = false },
            )
        }
        if (showHealth) {
            PasswordHealthDialog(
                report = remember(state.entries) { vm.health(state.entries) },
                entries = state.entries,
                onOpen = { showHealth = false; detailId = it; vm.touch() },
                onClose = { showHealth = false },
            )
        }
        if (showImportIntro) {
            ImportIntroDialog(
                onChoose = { showImportIntro = false; launchPicker { pickFile.launch(arrayOf("*/*")) } },
                onDismiss = { showImportIntro = false },
            )
        }
        vm.csvMapping?.let { CsvMappingDialog(it, onChange = vm::updateCsvMapping, onConfirm = vm::confirmCsvMapping, onCancel = vm::cancelImport) }
        vm.importPreview?.let { ImportPreviewDialog(it, busy = vm.busy, onImport = vm::confirmImport, onCancel = vm::cancelImport) }
        if (showExport) {
            ExportDialog(
                format = exportFormat,
                onFormat = { exportFormatName = it.name; vm.touch() },
                onContinue = {
                    showExport = false
                    val name = "adone-vault-${LocalDate.now()}.${exportFormat.extension}"
                    launchPicker { if (exportFormat == VaultExportFormat.CSV) createCsv.launch(name) else createJson.launch(name) }
                },
                onDismiss = { showExport = false },
            )
        }
    }
    // Shown after the save location was picked. The export is written only after this fresh authentication.
    if (vm.exportAwaitingAuth && state.deviceSecure && !state.keyInvalidated) {
        ConfirmDialog(
            title = "Write the export file?",
            text = "Confirm it is you to write your vault to the file you chose. Reminder: this file is NOT encrypted — " +
                "anyone who gets it can read every password in it.",
            confirmLabel = "Authenticate and export",
            destructive = false,
            onConfirm = {
                BiometricAuth.prompt(context, "Export vault", "Confirm it is you to write the unencrypted export") { ok, error ->
                    if (ok) vm.exportAuthenticated() else if (error != null) vm.showNotice(error)
                }
            },
            onDismiss = { vm.cancelPending() },
        )
    }
    if (confirmReset) {
        ConfirmDialog(
            title = "Reset vault?",
            text = "All existing vault items will be deleted and a new encryption key will be created. This cannot be undone.",
            confirmLabel = "Reset vault",
            onConfirm = { vm.resetVault(); confirmReset = false },
            onDismiss = { confirmReset = false },
        )
    }
}

@Composable
private fun MessagePanel(
    padding: PaddingValues,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    text: String,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = AdColors.Blue, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim, textAlign = TextAlign.Center)
        if (action != null) {
            Spacer(Modifier.height(24.dp))
            action()
        }
    }
}

@Composable
private fun VaultList(
    padding: PaddingValues,
    state: VaultUiState,
    busy: Boolean,
    filter: String,
    onFilter: (String) -> Unit,
    folderFilter: String,
    onFolderFilter: (String) -> Unit,
    favoritesOnly: Boolean,
    onFavoritesOnly: (Boolean) -> Unit,
    query: String,
    onQuery: (String) -> Unit,
    onOpen: (String) -> Unit,
    onEdit: (String) -> Unit,
    onDelete: (String) -> Unit,
    onFavorite: (String) -> Unit,
    onRemoveUnreadable: () -> Unit,
) {
    val folders = remember(state.entries) { VaultValidation.folders(state.entries.map { it.payload }) }
    // A folder that no longer exists (its last item was moved or deleted) falls back to "all".
    val activeFolder = if (folderFilter == FOLDER_ALL || folderFilter == FOLDER_NONE || folders.any { it.equals(folderFilter, true) }) folderFilter else FOLDER_ALL
    val visible = remember(state.entries, filter, query, activeFolder, favoritesOnly) {
        val f = VaultFilter(
            query = query,
            category = filter.takeIf { it in VaultCategory.all },
            folder = when (activeFolder) {
                FOLDER_ALL -> null
                FOLDER_NONE -> ""
                else -> activeFolder
            },
            favoritesOnly = favoritesOnly,
        )
        state.entries.filter { VaultValidation.matches(it.category, it.payload, f) }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 96.dp),
    ) {
        if (busy) item(key = "busy") { LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 8.dp), color = AdColors.Blue, trackColor = AdColors.Surface2) }
        if (state.unreadableIds.isNotEmpty()) {
            item(key = "unreadable") {
                AdCard(Modifier.padding(bottom = 8.dp)) {
                    Text("${state.unreadableIds.size} item(s) cannot be decrypted", style = MaterialTheme.typography.titleSmall, color = AdColors.Warn)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "This happens when the screen lock was removed and set up again: Android replaced the vault key, " +
                            "so items saved before that are unrecoverable on this device.",
                        style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                    )
                    TextButton(onClick = onRemoveUnreadable) { Text("Remove unreadable items", color = AdColors.Bad) }
                }
            }
        }
        // Autofill into other apps: status and the switch for it (the service itself lives in feature/vault/autofill).
        item(key = "autofill") { VaultAutofillCard(Modifier.padding(bottom = 8.dp)) }
        item(key = "passkeys") { VaultPasskeysCard(Modifier.padding(bottom = 8.dp)) }
        if (state.entries.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    Icons.Filled.Lock, "Vault is empty",
                    "Add logins, cards, identity documents or secure notes, or import them from another password manager (menu → Import). " +
                        "Everything is encrypted on this device.",
                )
            }
        } else {
            item(key = "search") {
                TextInput(query, onQuery, "Search title, username or website", maxLength = VaultValidation.MAX_TITLE)
                Spacer(Modifier.height(8.dp))
                ChipRow(listOf(FILTER_ALL) + VaultCategory.all, filter, onFilter, label = { if (it == FILTER_ALL) it else VaultKinds.label(it) })
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(
                        selected = favoritesOnly,
                        onClick = { onFavoritesOnly(!favoritesOnly) },
                        label = { Text("Favourites") },
                        leadingIcon = { Icon(if (favoritesOnly) Icons.Filled.Star else Icons.Filled.StarBorder, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        colors = selectedChipColors(),
                        modifier = Modifier.testTag("chip_favourites"),
                    )
                }
                if (folders.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    DropdownInput("Folder", listOf(FOLDER_ALL, FOLDER_NONE) + folders, activeFolder, onFolderFilter)
                }
                Spacer(Modifier.height(8.dp))
            }
            if (visible.isEmpty()) {
                item(key = "nomatch") {
                    Text("No items match.", color = AdColors.TextDim, modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp), textAlign = TextAlign.Center)
                }
            }
            items(visible, key = { it.id }) { entry ->
                val p = entry.payload
                ListRow(
                    title = p.title,
                    subtitle = listOf(VaultKinds.label(entry.category), p.username, p.folder).filter { it.isNotEmpty() }.joinToString(" · "),
                    leading = { Icon(categoryIcon(entry.category), contentDescription = null, tint = AdColors.Blue) },
                    trailing = {
                        IconButton(onClick = { onFavorite(entry.id) }) {
                            Icon(
                                if (p.favorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                                contentDescription = if (p.favorite) "Remove from favourites" else "Add to favourites",
                                tint = if (p.favorite) AdColors.Blue else AdColors.TextDim,
                            )
                        }
                    },
                    onClick = { onOpen(entry.id) },
                    onEdit = { onEdit(entry.id) },
                    onDelete = { onDelete(entry.id) },
                )
            }
        }
    }
}

internal fun categoryIcon(category: String) = when (category) {
    VaultCategory.CARD -> Icons.Filled.CreditCard
    VaultCategory.IDENTITY -> Icons.Filled.Badge
    VaultCategory.NOTE -> Icons.Filled.StickyNote2
    else -> Icons.Filled.Key
}

// ───────────────────────── detail ─────────────────────────

@Composable
private fun VaultDetail(entry: VaultEntry, onTouch: () -> Unit, onEdit: () -> Unit, onFavorite: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val p = entry.payload
    var copied by remember { mutableStateOf<String?>(null) }
    var showHistory by remember { mutableStateOf(false) }
    val copy: (String, String) -> Unit = { label, value ->
        onTouch()
        copied = if (VaultClipboard.copy(context, value)) "$label copied. The clipboard is cleared in 30 seconds." else "Could not copy"
    }
    FormDialog(title = p.title, onDismiss = onClose, onSave = onClose, saveLabel = "Close") {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                listOf(VaultKinds.label(entry.category), p.folder).filter { it.isNotEmpty() }.joinToString(" · "),
                style = MaterialTheme.typography.labelLarge, color = AdColors.BlueSoft, modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { onTouch(); onFavorite() }) {
                Icon(
                    if (p.favorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                    contentDescription = if (p.favorite) "Remove from favourites" else "Add to favourites",
                    tint = if (p.favorite) AdColors.Blue else AdColors.TextDim,
                )
            }
        }
        when (entry.category) {
            VaultCategory.LOGIN -> {
                FieldRow("Username", p.username, secret = false, onCopy = copy, onTouch = onTouch)
                FieldRow("Password", p.password, secret = true, onCopy = copy, onTouch = onTouch)
                if (p.password.isNotEmpty()) {
                    Text(
                        "Strength: ${PasswordGenerator.strength(p.password).label} · " +
                            if (p.passwordChangedAt > 0) "last changed ${Dates.formatDate(Dates.epochDayOf(p.passwordChangedAt))}" else "last change not recorded",
                        style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                    )
                }
                val totp = remember(p.totp) { VaultTotp.parse(p.totp) }
                if (totp != null) {
                    TotpRow(totp, onCopy = copy)
                } else if (p.totp.isNotEmpty()) {
                    Text("The authenticator key of this item cannot be used. Edit the item to fix it.", style = MaterialTheme.typography.bodySmall, color = AdColors.Warn)
                }
                p.urls.forEachIndexed { i, url ->
                    FieldRow(if (p.urls.size == 1) "Website" else "Website ${i + 1}", url, secret = false, onCopy = copy, onTouch = onTouch)
                }
            }
            VaultCategory.CARD -> {
                FieldRow("Cardholder", p.holder, secret = false, onCopy = copy, onTouch = onTouch)
                FieldRow("Card number", p.number, secret = true, onCopy = { l, v -> copy(l, v.filter { it.isDigit() }) }, onTouch = onTouch)
                FieldRow("Expiry", p.expiry, secret = false, onCopy = copy, onTouch = onTouch)
                FieldRow("CVV", p.cvv, secret = true, onCopy = copy, onTouch = onTouch)
            }
            VaultCategory.IDENTITY -> {
                FieldRow("ID number", p.idNumber, secret = true, onCopy = copy, onTouch = onTouch)
                FieldRow("Issuer", p.issuer, secret = false, onCopy = copy, onTouch = onTouch)
                FieldRow("Expiry", p.expiry, secret = false, onCopy = copy, onTouch = onTouch)
            }
        }
        // Custom fields: the name is a label chosen by the user; only the value can be a secret.
        p.fields.forEach { f -> FieldRow(f.name.ifEmpty { "Field" }, f.value, secret = f.hidden, onCopy = copy, onTouch = onTouch, describeAs = "custom field") }
        // The body of a secure note is the secret itself, so it is masked like one.
        FieldRow("Notes", p.notes, secret = entry.category == VaultCategory.NOTE, onCopy = copy, onTouch = onTouch)
        if (entry.category == VaultCategory.LOGIN && p.history.isNotEmpty()) {
            TextButton(onClick = { showHistory = !showHistory; onTouch() }) {
                Text(if (showHistory) "Hide password history" else "Password history (${p.history.size})")
            }
            if (showHistory) {
                p.history.forEachIndexed { i, h ->
                    FieldRow(
                        if (h.replacedAt > 0) "Replaced ${Dates.formatDate(Dates.epochDayOf(h.replacedAt))}" else "Earlier password ${i + 1}",
                        h.password, secret = true, onCopy = { _, v -> copy("Old password", v) }, onTouch = onTouch, describeAs = "old password",
                    )
                }
            }
        }
        copied?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AdColors.Good) }
        OutlinedButton(onClick = onEdit, modifier = Modifier.fillMaxWidth()) { Text("Edit") }
    }
}

/**
 * One read-only field. Secrets are masked until the user asks to see them. Accessibility labels use [describeAs]
 * (a fixed word) when the visible label is user content, so they never carry item content.
 */
@Composable
private fun FieldRow(label: String, value: String, secret: Boolean, onCopy: (String, String) -> Unit, onTouch: () -> Unit, describeAs: String = label.lowercase()) {
    if (value.isEmpty()) return
    var shown by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
            Text(
                if (secret && !shown) MASK else value,
                style = MaterialTheme.typography.bodyLarge,
                fontFamily = if (secret) FontFamily.Monospace else null,
            )
        }
        if (secret) {
            IconButton(onClick = { shown = !shown; onTouch() }) {
                Icon(
                    if (shown) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = if (shown) "Hide $describeAs" else "Show $describeAs",
                    tint = AdColors.TextDim,
                )
            }
        }
        IconButton(onClick = { onCopy(label, value) }) {
            Icon(Icons.Filled.ContentCopy, contentDescription = "Copy $describeAs", tint = AdColors.Blue)
        }
    }
}

/** The live authenticator code of a login, with a countdown that ticks every second. */
@Composable
private fun TotpRow(params: com.adone.app.feature.vault.domain.TotpParams, onCopy: (String, String) -> Unit) {
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1000 - nowMs % 1000)
        }
    }
    val seconds = Math.floorDiv(nowMs, 1000L)
    val counter = Math.floorDiv(seconds, params.period.toLong())
    val code = remember(params, counter) {
        try {
            VaultTotp.code(params, seconds)
        } catch (e: Exception) {
            null
        }
    }
    val remaining = VaultTotp.secondsRemaining(params, seconds)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Authenticator code", style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
            Text(
                code?.let { VaultTotp.group(it) } ?: "Unavailable",
                style = MaterialTheme.typography.headlineSmall, fontFamily = FontFamily.Monospace,
                color = if (remaining <= 5) AdColors.Warn else AdColors.Blue,
            )
        }
        Box(Modifier.size(40.dp).semantics(mergeDescendants = true) { contentDescription = "Changes in $remaining seconds" }, contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                progress = { remaining.toFloat() / params.period },
                modifier = Modifier.fillMaxSize(), color = if (remaining <= 5) AdColors.Warn else AdColors.Blue,
                trackColor = AdColors.Surface2, strokeWidth = 3.dp,
            )
            Text(remaining.toString(), style = MaterialTheme.typography.labelMedium)
        }
        Spacer(Modifier.width(4.dp))
        IconButton(onClick = { if (code != null) onCopy("Code", code) }, enabled = code != null) {
            Icon(Icons.Filled.ContentCopy, contentDescription = "Copy authenticator code", tint = AdColors.Blue)
        }
    }
}

// ───────────────────────── form ─────────────────────────

@Composable
private fun VaultForm(vm: VaultViewModel, folders: List<String>) {
    val draft = vm.draft ?: return
    val p = draft.payload
    val e = vm.errors
    var showGenerator by rememberSaveable { mutableStateOf(false) }

    FormDialog(
        title = if (draft.editingId == null) "New vault item" else "Edit vault item",
        onDismiss = { vm.cancelDraft() },
        onSave = { vm.saveDraft() },
        saveLabel = if (vm.saving) "Saving…" else "Save",
    ) {
        if (draft.editingId == null) {
            DropdownInput("Type", VaultCategory.all, draft.category, { vm.setDraftCategory(it) }, optionLabel = { VaultKinds.label(it) })
        } else {
            Text(VaultKinds.label(draft.category), style = MaterialTheme.typography.labelLarge, color = AdColors.BlueSoft)
        }
        TextInput(p.title, { v -> vm.updateDraft { it.copy(title = v) } }, "Title", error = e.title, maxLength = VaultValidation.MAX_TITLE)
        when (draft.category) {
            VaultCategory.LOGIN -> {
                TextInput(
                    p.username, { v -> vm.updateDraft { it.copy(username = v) } }, "Username", error = e.username,
                    keyboardType = KeyboardType.Email, maxLength = VaultValidation.MAX_FIELD,
                )
                SecretInput(p.password, { v -> vm.updateDraft { it.copy(password = v) } }, "Password", error = e.password, maxLength = VaultValidation.MAX_PASSWORD)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Strength: ${PasswordGenerator.strength(p.password).label}",
                        style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { showGenerator = true }, modifier = Modifier.testTag("vault_generate")) { Text("Generate") }
                }
                // Websites: one field each. An empty field is simply not saved.
                val urls = p.urls.ifEmpty { listOf("") }
                urls.forEachIndexed { i, url ->
                    TextInput(
                        url, { v -> vm.updateDraft { it.copy(urls = urls.toMutableList().also { l -> l[i] = v }) } },
                        if (i == 0) "Website" else "Website ${i + 1}", error = if (i == 0) e.url else null,
                        keyboardType = KeyboardType.Uri, maxLength = VaultValidation.MAX_URL,
                    )
                }
                if (urls.size < VaultValidation.MAX_URLS && urls.last().isNotBlank()) {
                    TextButton(onClick = { vm.updateDraft { it.copy(urls = urls + "") } }, modifier = Modifier.testTag("vault_add_url")) { Text("Add another website") }
                }
                SecretInput(p.totp, { v -> vm.updateDraft { it.copy(totp = v) } }, "Authenticator key (TOTP)", error = e.totp, maxLength = VaultValidation.MAX_TOTP)
                Text(
                    "Optional. The secret key (or otpauth:// link) the website gives you when you switch on two-factor sign-in. " +
                        "The item then shows the current code. Keeping it next to the password is convenient but less safe than a separate device.",
                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                )
            }
            VaultCategory.CARD -> {
                TextInput(p.holder, { v -> vm.updateDraft { it.copy(holder = v) } }, "Cardholder", error = e.holder, maxLength = VaultValidation.MAX_FIELD)
                SecretInput(
                    p.number, { v -> if (v.all { c -> c.isDigit() || c == ' ' }) vm.updateDraft { it.copy(number = v) } }, "Card number",
                    error = e.number, numeric = true, maxLength = VaultValidation.MAX_NUMBER,
                )
                TextInput(
                    p.expiry, { v -> if (v.all { c -> c.isDigit() || c == '/' }) vm.updateDraft { it.copy(expiry = v) } }, "Expiry (MM/YY)",
                    error = e.expiry, keyboardType = KeyboardType.Number, placeholder = "MM/YY", maxLength = 5,
                )
                SecretInput(
                    p.cvv, { v -> if (v.all { c -> c.isDigit() }) vm.updateDraft { it.copy(cvv = v) } }, "CVV",
                    error = e.cvv, numeric = true, maxLength = 4,
                )
            }
            VaultCategory.IDENTITY -> {
                SecretInput(p.idNumber, { v -> vm.updateDraft { it.copy(idNumber = v) } }, "ID number", error = e.idNumber, maxLength = VaultValidation.MAX_ID_NUMBER)
                TextInput(p.issuer, { v -> vm.updateDraft { it.copy(issuer = v) } }, "Issuer", error = e.issuer, maxLength = VaultValidation.MAX_FIELD)
                TextInput(p.expiry, { v -> vm.updateDraft { it.copy(expiry = v) } }, "Expiry", error = e.expiry, maxLength = VaultValidation.MAX_ID_EXPIRY)
            }
        }
        TextInput(
            p.notes, { v -> vm.updateDraft { it.copy(notes = v) } }, if (draft.category == VaultCategory.NOTE) "Note" else "Notes",
            error = e.notes, singleLine = false, minLines = if (draft.category == VaultCategory.NOTE) 4 else 2, maxLength = VaultValidation.MAX_NOTES,
        )

        SectionHeader("Organise")
        TextInput(p.folder, { v -> vm.updateDraft { it.copy(folder = v) } }, "Folder", error = e.folder, placeholder = "Optional, for example: Work", maxLength = VaultValidation.MAX_FOLDER)
        if (folders.isNotEmpty()) {
            ChipRow(folders, folders.firstOrNull { it.equals(p.folder.trim(), true) }, { v -> vm.updateDraft { it.copy(folder = v) } })
        }
        SwitchRow("Favourite", p.favorite, { v -> vm.updateDraft { it.copy(favorite = v) } }, description = "Favourites are listed first")

        SectionHeader("Custom fields")
        e.fields?.let { Text(it, color = AdColors.Bad, style = MaterialTheme.typography.bodySmall) }
        p.fields.forEachIndexed { i, f ->
            fun change(next: CustomField) = vm.updateDraft { it.copy(fields = p.fields.toMutableList().also { l -> l[i] = next }) }
            AdCard {
                TextInput(f.name, { v -> change(f.copy(name = v)) }, "Field ${i + 1} name", maxLength = VaultValidation.MAX_CUSTOM_NAME)
                Spacer(Modifier.height(8.dp))
                if (f.hidden) {
                    SecretInput(f.value, { v -> change(f.copy(value = v)) }, "Field ${i + 1} value", maxLength = VaultValidation.MAX_CUSTOM_VALUE)
                } else {
                    TextInput(f.value, { v -> change(f.copy(value = v)) }, "Field ${i + 1} value", maxLength = VaultValidation.MAX_CUSTOM_VALUE)
                }
                SwitchRow("Hidden (field ${i + 1})", f.hidden, { v -> change(f.copy(hidden = v)) }, description = "Mask the value like a password")
                TextButton(onClick = { vm.updateDraft { it.copy(fields = p.fields.filterIndexed { j, _ -> j != i }) } }) {
                    Text("Remove field ${i + 1}", color = AdColors.Bad)
                }
            }
        }
        if (p.fields.size < VaultValidation.MAX_CUSTOM_FIELDS) {
            OutlinedButton(
                onClick = { vm.updateDraft { it.copy(fields = p.fields + CustomField()) } },
                modifier = Modifier.fillMaxWidth().testTag("vault_add_field"),
            ) { Text("Add a custom field") }
        }
    }

    if (showGenerator && draft.category == VaultCategory.LOGIN) {
        PasswordGeneratorDialog(
            onTouch = vm::touch,
            onUse = { generated -> vm.updateDraft { it.copy(password = generated) }; showGenerator = false },
            onClose = { showGenerator = false },
        )
    }
}

/** Masked text field with a show / hide toggle. The toggle state is deliberately not saved. */
@Composable
private fun SecretInput(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    error: String? = null,
    numeric: Boolean = false,
    maxLength: Int = 256,
) {
    var shown by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.length <= maxLength) onValueChange(it) },
        label = { Text(label) },
        isError = error != null,
        supportingText = error?.let { { Text(it, color = AdColors.Bad) } },
        singleLine = true,
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(
            keyboardType = if (numeric) KeyboardType.NumberPassword else KeyboardType.Password,
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
        ),
        trailingIcon = {
            IconButton(onClick = { shown = !shown }) {
                Icon(
                    if (shown) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = if (shown) "Hide ${label.lowercase()}" else "Show ${label.lowercase()}",
                )
            }
        },
        modifier = Modifier.fillMaxWidth()
            .testTag("field_" + label.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_'))
            .semantics { if (error != null) error(error) },
    )
}

// ───────────────────────── password generator ─────────────────────────

@Composable
private fun PasswordGeneratorDialog(onTouch: () -> Unit, onUse: (String) -> Unit, onClose: () -> Unit) {
    // Settings are plain flags and may be saved; the generated password is held with remember only.
    var length by rememberSaveable { mutableIntStateOf(20) }
    var upper by rememberSaveable { mutableStateOf(true) }
    var lower by rememberSaveable { mutableStateOf(true) }
    var digits by rememberSaveable { mutableStateOf(true) }
    var symbols by rememberSaveable { mutableStateOf(true) }
    var round by remember { mutableIntStateOf(0) }

    val options = PasswordOptions(length, upper, lower, digits, symbols)
    val generated = remember(options, round) { if (options.anyClass) PasswordGenerator.generate(options) else "" }

    FormDialog(
        title = "Password generator",
        onDismiss = onClose,
        onSave = { if (generated.isNotEmpty()) onUse(generated) },
        saveLabel = "Use password",
    ) {
        AdCard {
            if (generated.isEmpty()) {
                Text("Select at least one character type", color = AdColors.Bad)
            } else {
                Text(generated, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Strength: ${PasswordGenerator.strength(generated).label}",
                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                )
            }
        }
        Text("Length: $length", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
        Slider(
            value = length.toFloat(),
            onValueChange = { length = it.toInt().coerceIn(PasswordGenerator.MIN_LENGTH, PasswordGenerator.MAX_LENGTH); onTouch() },
            valueRange = PasswordGenerator.MIN_LENGTH.toFloat()..PasswordGenerator.MAX_LENGTH.toFloat(),
            steps = PasswordGenerator.MAX_LENGTH - PasswordGenerator.MIN_LENGTH - 1,
            modifier = Modifier.testTag("generator_length"),
        )
        SwitchRow("Uppercase letters", upper, { upper = it; onTouch() })
        SwitchRow("Lowercase letters", lower, { lower = it; onTouch() })
        SwitchRow("Digits", digits, { digits = it; onTouch() })
        SwitchRow("Symbols", symbols, { symbols = it; onTouch() })
        OutlinedButton(onClick = { round++; onTouch() }, enabled = options.anyClass, modifier = Modifier.fillMaxWidth()) { Text("Generate another") }
    }
}
