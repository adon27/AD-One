package com.adone.app.feature.authenticator.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.adone.app.core.camera.CameraPermissionGate
import com.adone.app.core.camera.QrScannerView
import com.adone.app.core.security.BiometricAuth
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.NumberInput
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SecureScreen
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.tagsAsIds
import com.adone.app.feature.authenticator.data.AuthIconStore
import com.adone.app.feature.authenticator.data.AuthenticatorRepository
import com.adone.app.feature.authenticator.domain.OtpAlgorithm
import com.adone.app.feature.authenticator.domain.OtpAuthUri
import com.adone.app.feature.authenticator.domain.OtpValidation
import com.adone.app.feature.authenticator.domain.Totp
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm:ss")

@Composable
fun AuthenticatorScreen(onBack: () -> Unit, onOpenVault: () -> Unit) {
    // FLAG_SECURE for as long as any authenticator UI is on screen — locked or not.
    SecureScreen()

    val vm = adViewModel { AuthenticatorViewModel(AuthenticatorRepository(it)) }
    val state by vm.state.collectState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }

    // Only ids and flags are saved; secrets never enter saved instance state.
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmRemoveUnreadable by rememberSaveable { mutableStateOf(false) }
    var confirmExport by rememberSaveable { mutableStateOf(false) }
    var addMenu by rememberSaveable { mutableStateOf(false) }
    var topMenu by remember { mutableStateOf(false) }
    var scanning by rememberSaveable { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }

    // Icons: only display choices are kept here (a switch and account ids), never anything decrypted.
    val icons = remember { AuthIconStore.get(context) }
    var iconsOnline by remember { mutableStateOf(icons.onlineEnabled) }
    var letterOnlyIds by remember { mutableStateOf(icons.letterOnlyIds()) }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> if (uri != null) vm.importImage(uri) }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.importFile(uri) }
    val createFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri -> if (uri != null) vm.exportTo(uri) }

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

    // The clock that drives every code and countdown: refreshed at each full second while visible.
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                nowMs = System.currentTimeMillis()
                delay(1000 - nowMs % 1000)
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

    // Anything open is closed when the authenticator locks, so nothing decrypted stays composed.
    LaunchedEffect(state.unlocked) {
        if (!state.unlocked) {
            deletingId = null
            scanning = false
            addMenu = false
            topMenu = false
            confirmExport = false
            query = ""
        }
    }
    LaunchedEffect(vm.scanNext) {
        if (vm.scanNext) {
            scanning = true
            vm.scanNextHandled()
        }
    }

    val unlock = {
        BiometricAuth.prompt(context, "Unlock authenticator", "Confirm it is you to see your codes") { ok, error ->
            if (ok) vm.onAuthenticated() else if (error != null) vm.showNotice(error)
        }
    }

    val showList = state.deviceSecure && !state.keyInvalidated && state.unlocked && !state.loading
    BackHandler(enabled = scanning) { scanning = false }

    ScreenScaffold(
        title = if (scanning && showList) "Scan QR code" else "Authenticator",
        onBack = { if (scanning) scanning = false else onBack() },
        snackbar = snackbar,
        actions = {
            if (state.unlocked && state.deviceSecure) {
                IconButton(onClick = { vm.lockNow() }, modifier = Modifier.testTag("auth_lock_now")) {
                    Icon(Icons.Filled.Lock, contentDescription = "Lock now")
                }
            }
            if (showList && !scanning) {
                Box {
                    IconButton(onClick = { topMenu = true; vm.touch() }, modifier = Modifier.testTag("auth_menu")) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "More options")
                    }
                    DropdownMenu(expanded = topMenu, onDismissRequest = { topMenu = false }, containerColor = AdColors.Surface2, modifier = Modifier.tagsAsIds()) {
                        DropdownMenuItem(
                            text = { Text("Import from a file") },
                            onClick = { topMenu = false; vm.touch(); launchPicker(vm) { pickFile.launch(arrayOf("*/*")) } },
                        )
                        DropdownMenuItem(
                            text = { Text("Export to a file") },
                            enabled = state.entries.isNotEmpty(),
                            onClick = { topMenu = false; vm.touch(); confirmExport = true },
                        )
                    }
                }
            }
        },
        fab = if (showList && !scanning) ({ AddFab("Add account") { addMenu = true; vm.touch() } }) else null,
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
                    "The authenticator encrypts your accounts with a key that only works after you unlock your phone. " +
                        "Set a PIN, pattern or password in Android settings (Security → Screen lock), then come back.\n\n" +
                        "Important: removing or resetting the screen lock destroys that key. Accounts saved before the screen " +
                        "lock was removed cannot be opened again, except from an encrypted backup made while unlocked. " +
                        "Keep the recovery codes of your online accounts somewhere safe.",
                )
                state.keyInvalidated -> MessagePanel(
                    padding, Icons.Filled.Warning, "Encryption key no longer valid",
                    "The screen lock of this phone was removed or changed, and Android destroyed the key that protects the vault " +
                        "and the authenticator. The saved accounts cannot be recovered on this device. Open the Vault and choose " +
                        "\"Reset vault\" to create a new key, then restore from an encrypted backup or set up your accounts again.",
                ) {
                    Button(onClick = onOpenVault, modifier = Modifier.testTag("auth_open_vault")) { Text("Open the Vault") }
                }
                !state.unlocked -> MessagePanel(
                    padding, Icons.Filled.Lock, "Authenticator is locked",
                    when {
                        vm.pending is PendingWork.ImportFile -> "Unlock to read the file you picked."
                        vm.pending is PendingWork.ImportImage -> "Unlock to read the QR code from the image you picked."
                        vm.pending is PendingWork.Export -> "Confirm it is you to write the export file."
                        vm.draft != null || vm.preview != null -> "Unlock to finish what you were doing. Nothing was lost."
                        else -> "Your accounts are encrypted on this device. Unlock with your fingerprint, face or screen lock."
                    },
                ) {
                    if (vm.pending !is PendingWork.Export) {
                        Button(onClick = unlock, modifier = Modifier.testTag("auth_unlock")) { Text("Unlock") }
                    }
                }
                state.loading -> CenterMessage("Decrypting…")
                scanning -> ScannerPanel(
                    padding = padding,
                    onText = { text -> vm.offerQrText(text).also { if (it) scanning = false } },
                    onCancel = { scanning = false },
                )
                else -> AccountList(
                    padding = padding, state = state, busy = vm.busy, nowMs = nowMs,
                    query = query, onQuery = { query = it },
                    onCopy = { entry, code ->
                        vm.showNotice(
                            if (AuthClipboard.copy(context, code)) "Code copied. The clipboard is cleared in 30 seconds." else "Could not copy"
                        )
                    },
                    onEdit = { vm.startEdit(it) },
                    onMove = { id, delta -> vm.move(id, delta) },
                    onReveal = { id ->
                        BiometricAuth.prompt(context, "Show secret key", "Confirm it is you to show the secret key and QR code") { ok, error ->
                            if (ok) vm.reveal(id) else if (error != null) vm.showNotice(error)
                        }
                    },
                    onDelete = { deletingId = it },
                    onRemoveUnreadable = { confirmRemoveUnreadable = true },
                    icons = icons, iconsOnline = iconsOnline, letterOnlyIds = letterOnlyIds,
                    onIconsOnline = { on -> icons.onlineEnabled = on; iconsOnline = on },
                    onLetterOnly = { id, on ->
                        icons.setLetterOnly(id, on)
                        letterOnlyIds = if (on) letterOnlyIds + id else letterOnlyIds - id
                    },
                )
            }
        }
    }

    if (state.unlocked && !state.keyInvalidated) {
        if (addMenu) {
            AddChooser(
                onScan = { addMenu = false; scanning = true },
                onImage = { addMenu = false; launchPicker(vm) { pickImage.launch("image/*") } },
                onManual = { addMenu = false; vm.startManual() },
                onFile = { addMenu = false; launchPicker(vm) { pickFile.launch(arrayOf("*/*")) } },
                onDismiss = { addMenu = false },
            )
        }
        if (vm.draft != null) AccountForm(vm)
        vm.preview?.let { ImportPreviewDialog(it, busy = vm.busy, onImport = { vm.confirmImport() }, onCancel = { vm.cancelPreview() }) }
        state.entries.firstOrNull { it.id == vm.revealedId }?.let { entry ->
            RevealDialog(entry, onTouch = vm::touch, onClose = { vm.hideRevealed() })
        }
        state.entries.firstOrNull { it.id == deletingId }?.let { entry ->
            ConfirmDialog(
                title = "Delete account?",
                text = "\"${entry.account.displayName}\" will be removed from the authenticator and its codes stop here.\n\n" +
                    "If two-factor sign-in is still switched on for it, you may lose access to this account. " +
                    "First switch two-factor off on the website, move it to another app, or make sure you have its recovery codes.",
                onConfirm = {
                    vm.delete(entry.id)
                    icons.forgetAccounts(listOf(entry.id))
                    letterOnlyIds = letterOnlyIds - entry.id
                    deletingId = null
                },
                onDismiss = { deletingId = null },
            )
        }
        if (confirmRemoveUnreadable) {
            ConfirmDialog(
                title = "Remove unreadable accounts?",
                text = "${state.unreadableIds.size} account(s) that can no longer be decrypted will be deleted.",
                confirmLabel = "Remove",
                onConfirm = {
                    icons.forgetAccounts(state.unreadableIds)
                    letterOnlyIds = letterOnlyIds - state.unreadableIds.toSet()
                    vm.removeUnreadable()
                    confirmRemoveUnreadable = false
                },
                onDismiss = { confirmRemoveUnreadable = false },
            )
        }
        if (confirmExport) {
            ConfirmDialog(
                title = "Export accounts?",
                text = "The file will NOT be encrypted. It contains the secret key of every account as otpauth:// links: " +
                    "anyone who gets the file can generate your codes.\n\n" +
                    "Use it only to move your accounts to another app, and delete the file afterwards. " +
                    "You will be asked to confirm it is you before anything is written.",
                confirmLabel = "Choose where to save",
                onConfirm = {
                    confirmExport = false
                    launchPicker(vm) { createFile.launch("adone-authenticator-${LocalDate.now()}.txt") }
                },
                onDismiss = { confirmExport = false },
            )
        }
    }
    // Shown after the save location was picked. The export is written only after this fresh authentication.
    if (vm.exportAwaitingAuth && state.deviceSecure && !state.keyInvalidated) {
        ConfirmDialog(
            title = "Write the export file?",
            text = "Confirm it is you to write your accounts to the file you chose. Reminder: the file is NOT encrypted.",
            confirmLabel = "Authenticate and export",
            destructive = false,
            onConfirm = {
                BiometricAuth.prompt(context, "Export accounts", "Confirm it is you to write the unencrypted export") { ok, error ->
                    if (ok) vm.exportAuthenticated() else if (error != null) vm.showNotice(error)
                }
            },
            onDismiss = { vm.cancelPending() },
        )
    }
}

/** Opens a system picker. A missing picker app must not crash the screen. */
private fun launchPicker(vm: AuthenticatorViewModel, launch: () -> Unit) {
    try {
        launch()
    } catch (e: android.content.ActivityNotFoundException) {
        vm.showNotice("No app on this phone can open the file picker.")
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

// ───────────────────────── scanner ─────────────────────────

@Composable
private fun ScannerPanel(padding: PaddingValues, onText: (String) -> Boolean, onCancel: () -> Unit) {
    // A code that was just rejected is not reported again on every camera frame. Memory only.
    var rejected by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
        Text(
            "Point the camera at the QR code shown by the website, or at a Google Authenticator \"Transfer accounts\" code.",
            style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim,
        )
        Spacer(Modifier.height(12.dp))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            CameraPermissionGate("The camera is used only to read the QR code. Nothing is recorded or saved.") {
                QrScannerView(Modifier.fillMaxSize()) { text ->
                    if (text == rejected) false
                    else onText(text).also { accepted -> if (!accepted) rejected = text }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth().testTag("auth_scan_cancel")) { Text("Cancel") }
    }
}

// ───────────────────────── list ─────────────────────────

@Composable
private fun AccountList(
    padding: PaddingValues,
    state: AuthenticatorUiState,
    busy: Boolean,
    nowMs: Long,
    query: String,
    onQuery: (String) -> Unit,
    onCopy: (OtpEntry, String) -> Unit,
    onEdit: (String) -> Unit,
    onMove: (String, Int) -> Unit,
    onReveal: (String) -> Unit,
    onDelete: (String) -> Unit,
    onRemoveUnreadable: () -> Unit,
    icons: AuthIconStore,
    iconsOnline: Boolean,
    letterOnlyIds: Set<String>,
    onIconsOnline: (Boolean) -> Unit,
    onLetterOnly: (String, Boolean) -> Unit,
) {
    val visible = remember(state.entries, query) { OtpValidation.filter(state.entries, query) { it.account } }
    val searching = query.isNotBlank()
    val nowSeconds = Math.floorDiv(nowMs, 1000L)
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 96.dp),
    ) {
        if (busy) item(key = "busy") { LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 8.dp), color = AdColors.Blue, trackColor = AdColors.Surface2) }
        item(key = "clock") {
            AdCard(Modifier.padding(bottom = 8.dp)) {
                Text("Device time", style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
                Text(
                    TIME_FORMAT.format(Instant.ofEpochMilli(nowMs).atZone(ZoneId.systemDefault())),
                    style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace,
                )
                Text(
                    "Codes depend on the correct time. If a website rejects them, set the date and time of this phone to automatic.",
                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                )
            }
        }
        if (state.unreadableIds.isNotEmpty()) {
            item(key = "unreadable") {
                AdCard(Modifier.padding(bottom = 8.dp)) {
                    Text("${state.unreadableIds.size} account(s) cannot be decrypted", style = MaterialTheme.typography.titleSmall, color = AdColors.Warn)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "This happens when the screen lock was removed and set up again: Android replaced the encryption key, " +
                            "so accounts saved before that are unrecoverable on this device.",
                        style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                    )
                    TextButton(onClick = onRemoveUnreadable) { Text("Remove unreadable accounts", color = AdColors.Bad) }
                }
            }
        }
        if (state.entries.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    Icons.Filled.Password, "No accounts yet",
                    "Add an account by scanning the QR code a website shows when you switch on two-factor sign-in, " +
                        "or import your accounts from another authenticator app.",
                )
            }
        } else {
            item(key = "search") {
                TextInput(query, onQuery, "Search accounts", maxLength = OtpValidation.MAX_NAME)
                Spacer(Modifier.height(4.dp))
                Text("Tap an account to copy its code.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                Spacer(Modifier.height(4.dp))
            }
            if (visible.isEmpty()) {
                item(key = "nomatch") {
                    Text("No accounts match.", color = AdColors.TextDim, modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp), textAlign = TextAlign.Center)
                }
            }
            items(visible, key = { it.id }) { entry ->
                val index = state.entries.indexOf(entry)
                AccountRow(
                    entry = entry, nowSeconds = nowSeconds,
                    onCopy = { code -> onCopy(entry, code) },
                    onEdit = { onEdit(entry.id) },
                    // Reordering a filtered list would be confusing, so it is offered only on the full list.
                    onMoveUp = if (!searching && index > 0) ({ onMove(entry.id, -1) }) else null,
                    onMoveDown = if (!searching && index < state.entries.size - 1) ({ onMove(entry.id, 1) }) else null,
                    onReveal = { onReveal(entry.id) },
                    onDelete = { onDelete(entry.id) },
                    icons = icons, iconsOnline = iconsOnline, letterOnly = entry.id in letterOnlyIds,
                    onLetterOnly = { on -> onLetterOnly(entry.id, on) },
                )
            }
            item(key = "icons") {
                AdCard(Modifier.padding(top = 8.dp)) {
                    SwitchRow(
                        "Fetch icons from websites", iconsOnline, onIconsOnline, // test tag: switch_fetch_icons_from_websites
                        description = "Off: icons come only from apps installed on this phone, or a letter is shown.",
                    )
                    Text(
                        "AD ONE will contact each service's own website to fetch its icon; this shows those sites that you use them. " +
                            "Only well-known services are contacted, and only while this screen is open. " +
                            "Your account names, secret keys and codes are never sent. Switching this off deletes the fetched icons.",
                        style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                    )
                }
            }
        }
    }
}

@Composable
private fun AccountRow(
    entry: OtpEntry,
    nowSeconds: Long,
    onCopy: (String) -> Unit,
    onEdit: () -> Unit,
    onMoveUp: (() -> Unit)?,
    onMoveDown: (() -> Unit)?,
    onReveal: () -> Unit,
    onDelete: () -> Unit,
    icons: AuthIconStore,
    iconsOnline: Boolean,
    letterOnly: Boolean,
    onLetterOnly: (Boolean) -> Unit,
) {
    val a = entry.account
    val counter = Totp.counter(nowSeconds, a.period)
    // Recomputed only when the period rolls over, not on every tick.
    val code = remember(entry, counter) {
        try {
            Totp.hotp(entry.key, counter, a.digits, a.algorithm)
        } catch (e: Exception) {
            null
        }
    }
    val remaining = Totp.secondsRemaining(nowSeconds, a.period)
    val ending = remaining <= 5
    var menu by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            .then(if (code != null) Modifier.clickable(onClickLabel = "Copy code") { onCopy(code) } else Modifier),
        colors = CardDefaults.cardColors(containerColor = AdColors.Surface1, contentColor = AdColors.Text),
        border = BorderStroke(1.dp, AdColors.Hairline),
    ) {
        Row(Modifier.heightIn(min = 72.dp).padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            AuthIcon(issuer = a.issuer, fallbackName = a.displayName, letterOnly = letterOnly, online = iconsOnline, store = icons)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(a.displayName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (a.issuer.isNotEmpty() && a.account.isNotEmpty()) {
                    Text(a.account, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    if (code != null) Totp.group(code) else "Unavailable",
                    fontFamily = FontFamily.Monospace, fontSize = 30.sp, fontWeight = FontWeight.SemiBold,
                    color = if (ending) AdColors.Warn else AdColors.Blue, maxLines = 1,
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.size(44.dp).semantics(mergeDescendants = true) { contentDescription = "Changes in $remaining seconds" },
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    progress = { remaining.toFloat() / a.period },
                    modifier = Modifier.fillMaxSize(),
                    color = if (ending) AdColors.Warn else AdColors.Blue,
                    trackColor = AdColors.Surface2,
                    strokeWidth = 3.dp,
                )
                Text(remaining.toString(), style = MaterialTheme.typography.labelLarge, color = if (ending) AdColors.Warn else AdColors.Text)
            }
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.semantics { contentDescription = "More options for ${a.displayName}" }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = null, tint = AdColors.TextDim)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = AdColors.Surface2, modifier = Modifier.tagsAsIds()) {
                    DropdownMenuItem(text = { Text("Edit") }, onClick = { menu = false; onEdit() })
                    if (onMoveUp != null) DropdownMenuItem(text = { Text("Move up") }, onClick = { menu = false; onMoveUp() })
                    if (onMoveDown != null) DropdownMenuItem(text = { Text("Move down") }, onClick = { menu = false; onMoveDown() })
                    DropdownMenuItem(text = { Text("Show secret / QR") }, onClick = { menu = false; onReveal() })
                    DropdownMenuItem(
                        text = { Text(if (letterOnly) "Use service icon" else "Use letter tile") },
                        onClick = { menu = false; onLetterOnly(!letterOnly) },
                    )
                    DropdownMenuItem(text = { Text("Delete", color = AdColors.Bad) }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}

// ───────────────────────── add / edit ─────────────────────────

@Composable
private fun AddChooser(onScan: () -> Unit, onImage: () -> Unit, onManual: () -> Unit, onFile: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.tagsAsIds(),
        containerColor = AdColors.Surface2,
        title = { Text("Add account") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onScan, modifier = Modifier.fillMaxWidth().testTag("auth_add_scan")) { Text("Scan a QR code") }
                OutlinedButton(onClick = onImage, modifier = Modifier.fillMaxWidth().testTag("auth_add_image")) { Text("Pick a QR image") }
                OutlinedButton(onClick = onManual, modifier = Modifier.fillMaxWidth().testTag("auth_add_manual")) { Text("Enter the key manually") }
                OutlinedButton(onClick = onFile, modifier = Modifier.fillMaxWidth().testTag("auth_add_file")) { Text("Import from a file") }
                Text(
                    "Files: one otpauth:// link per line (Ente Auth, Aegis and others), Aegis plain JSON or 2FAS JSON. " +
                        "Google Authenticator: use \"Transfer accounts\" there and scan each QR code here. " +
                        "Encrypted backups of other apps cannot be opened: export unencrypted, import here, then delete the file.",
                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                )
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun AccountForm(vm: AuthenticatorViewModel) {
    val draft = vm.draft ?: return
    val a = draft.account
    val e = vm.errors
    val editing = draft.editingId != null
    var advanced by rememberSaveable { mutableStateOf(false) }

    FormDialog(
        title = if (editing) "Edit account" else "Add account",
        onDismiss = { vm.cancelDraft() },
        onSave = { vm.saveDraft() },
        saveLabel = if (vm.busy) "Saving…" else "Save",
    ) {
        TextInput(a.issuer, { v -> vm.updateDraft { it.copy(issuer = v) } }, "Service (issuer)", error = e.issuer, placeholder = "For example: GitHub", maxLength = OtpValidation.MAX_NAME)
        TextInput(
            a.account, { v -> vm.updateDraft { it.copy(account = v) } }, "Account name", error = e.account,
            keyboardType = KeyboardType.Email, placeholder = "For example: you@example.com", maxLength = OtpValidation.MAX_NAME,
        )
        if (editing) {
            Text(
                "The secret key cannot be changed here. To see it or its QR code, close this form and choose \"Show secret / QR\" in the account's menu.",
                style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
            )
        } else {
            SecretInput(a.secret, { v -> vm.updateDraft { it.copy(secret = v) } }, "Secret key", error = e.secret ?: e.algorithm, maxLength = OtpValidation.MAX_SECRET)
            Text(
                "The key the website shows next to its QR code (letters A–Z and digits 2–7). Spaces are ignored.",
                style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
            )
            TextButton(onClick = { advanced = !advanced }, modifier = Modifier.testTag("auth_advanced")) {
                Text(if (advanced) "Hide advanced settings" else "Advanced settings")
            }
            if (advanced || e.digits != null || e.period != null) {
                Text(
                    "Leave these alone unless the website tells you otherwise. Wrong values produce wrong codes.",
                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                )
                DropdownInput("Algorithm", OtpAlgorithm.all, a.algorithm, { v -> vm.updateDraft { it.copy(algorithm = v) } })
                DropdownInput("Digits", Totp.digitOptions, a.digits, { v -> vm.updateDraft { it.copy(digits = v) } }, error = e.digits)
                NumberInput(draft.periodText, { v -> if (v.length <= 3) vm.updateDraft(periodText = v) }, "Period (seconds)", error = e.period)
            }
        }
    }
}

/** Masked text field with a show / hide toggle. The toggle state is deliberately not saved. */
@Composable
private fun SecretInput(value: String, onValueChange: (String) -> Unit, label: String, error: String? = null, maxLength: Int = 256) {
    var shown by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.length <= maxLength) onValueChange(it) },
        label = { Text(label) },
        isError = error != null,
        supportingText = error?.let { { Text(it, color = AdColors.Bad) } },
        singleLine = true,
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
        trailingIcon = {
            IconButton(onClick = { shown = !shown }) {
                Icon(
                    if (shown) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = if (shown) "Hide ${label.lowercase()}" else "Show ${label.lowercase()}",
                )
            }
        },
        modifier = Modifier.fillMaxWidth()
            .testTag("field_" + label.lowercase().replace(' ', '_'))
            .semantics { if (error != null) error(error) },
    )
}

// ───────────────────────── secret / QR ─────────────────────────

@Composable
private fun RevealDialog(entry: OtpEntry, onTouch: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val a = entry.account
    // Built in memory for this dialog only; never written to a file.
    val qr = remember(entry) { QrImage.render(OtpAuthUri.build(a)) }
    var copied by remember { mutableStateOf<String?>(null) }
    FormDialog(title = a.displayName, onDismiss = onClose, onSave = onClose, saveLabel = "Close") {
        Text(
            "Anyone who sees this QR code or key can generate your codes. Show it only to move this account to another app.",
            style = MaterialTheme.typography.bodySmall, color = AdColors.Warn,
        )
        if (qr != null) {
            Image(
                bitmap = qr.asImageBitmap(),
                contentDescription = "QR code for moving this account to another app",
                modifier = Modifier.fillMaxWidth().aspectRatio(1f),
            )
        } else {
            Text("The QR code could not be drawn.", color = AdColors.Bad)
        }
        if (a.account.isNotEmpty() && a.issuer.isNotEmpty()) Text(a.account, style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim)
        Text("Secret key", style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
        Text(a.secret.chunked(4).joinToString(" "), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyLarge)
        Text(
            "${a.algorithm} · ${a.digits} digits · ${a.period} seconds",
            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
        )
        OutlinedButton(
            onClick = {
                onTouch()
                copied = if (AuthClipboard.copy(context, a.secret)) "Secret key copied. The clipboard is cleared in 30 seconds." else "Could not copy"
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Copy secret key") }
        copied?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AdColors.Good) }
    }
}

// ───────────────────────── import preview ─────────────────────────

@Composable
private fun ImportPreviewDialog(preview: ImportPreview, busy: Boolean, onImport: () -> Unit, onCancel: () -> Unit) {
    val canImport = preview.newCount > 0
    FormDialog(
        title = "Import accounts",
        onDismiss = onCancel,
        onSave = { if (canImport) onImport() else onCancel() },
        saveLabel = when {
            busy -> "Importing…"
            canImport -> "Import ${preview.newCount}"
            else -> "Close"
        },
    ) {
        Text(preview.source, style = MaterialTheme.typography.labelLarge, color = AdColors.BlueSoft)
        preview.note?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        Text(
            "${preview.newCount} new" +
                (if (preview.duplicateCount > 0) " · ${preview.duplicateCount} already added (will be skipped)" else "") +
                (if (preview.skipped.isNotEmpty()) " · ${preview.skipped.size} cannot be imported" else ""),
            style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim,
        )
        // This column is not lazy: every row shown is composed at once, so a long import lists only its first rows (P2SEC-04).
        preview.candidates.take(PREVIEW_ROWS).forEach { c ->
            Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(c.account.displayName.ifEmpty { "Unnamed account" }, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (c.account.issuer.isNotEmpty() && c.account.account.isNotEmpty()) {
                        Text(c.account.account, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Text(
                    if (c.duplicate) "Already added" else "New",
                    style = MaterialTheme.typography.labelMedium, color = if (c.duplicate) AdColors.TextDim else AdColors.Good,
                )
            }
        }
        if (preview.candidates.size > PREVIEW_ROWS) {
            Text("…and ${preview.candidates.size - PREVIEW_ROWS} more", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        }
        if (preview.skipped.isNotEmpty()) {
            Text("Cannot be imported", style = MaterialTheme.typography.labelLarge, color = AdColors.Warn)
            preview.skipped.take(20).forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim) }
            if (preview.skipped.size > 20) Text("…and ${preview.skipped.size - 20} more", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        }
        if (preview.candidates.isEmpty() && preview.skipped.isEmpty()) Text("Nothing to import was found.", color = AdColors.TextDim)
    }
}

/** Rows listed in the import preview; the counts above it always cover the whole file. */
private const val PREVIEW_ROWS = 100
