package com.adone.app.feature.vault.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.filled.StickyNote2
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.adone.app.core.ui.SecureScreen
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.feature.vault.data.VaultRepository
import com.adone.app.feature.vault.domain.PasswordGenerator
import com.adone.app.feature.vault.domain.PasswordOptions
import com.adone.app.feature.vault.domain.VaultKinds
import com.adone.app.feature.vault.domain.VaultPayload
import com.adone.app.feature.vault.domain.VaultValidation
import kotlinx.coroutines.delay

private const val FILTER_ALL = "All"
private const val MASK = "••••••••"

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
    var query by remember { mutableStateOf("") }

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
                    if (vm.draft != null) "Unlock to finish saving the item you were editing. What you typed has been kept."
                    else "Your items are encrypted on this device. Unlock with your fingerprint, face or screen lock.",
                ) {
                    Button(onClick = unlock, modifier = Modifier.testTag("vault_unlock")) { Text("Unlock") }
                }
                state.loading -> CenterMessage("Decrypting…")
                else -> VaultList(
                    padding = padding, state = state, filter = filter, onFilter = { filter = it; vm.touch() },
                    query = query, onQuery = { query = it; vm.touch() },
                    onOpen = { detailId = it; vm.touch() }, onEdit = { vm.startEdit(it) }, onDelete = { deletingId = it; vm.touch() },
                    onRemoveUnreadable = { confirmRemoveUnreadable = true },
                )
            }
        }
    }

    if (state.unlocked && !state.keyInvalidated) {
        state.entries.firstOrNull { it.id == detailId }?.let { entry ->
            VaultDetail(entry, onTouch = vm::touch, onEdit = { detailId = null; vm.startEdit(entry.id) }, onClose = { detailId = null })
        }
        if (vm.draft != null) VaultForm(vm)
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
    filter: String,
    onFilter: (String) -> Unit,
    query: String,
    onQuery: (String) -> Unit,
    onOpen: (String) -> Unit,
    onEdit: (String) -> Unit,
    onDelete: (String) -> Unit,
    onRemoveUnreadable: () -> Unit,
) {
    val visible = remember(state.entries, filter, query) {
        VaultValidation.filter(state.entries, query, filter.takeIf { it in VaultCategory.all }, { it.payload.title }, { it.category })
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 96.dp),
    ) {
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
        if (state.entries.isEmpty()) {
            item(key = "empty") {
                EmptyState(Icons.Filled.Lock, "Vault is empty", "Add logins, cards, identity documents or secure notes. Everything is encrypted on this device.")
            }
        } else {
            item(key = "search") {
                TextInput(query, onQuery, "Search by title", maxLength = VaultValidation.MAX_TITLE)
                Spacer(Modifier.height(8.dp))
                ChipRow(listOf(FILTER_ALL) + VaultCategory.all, filter, onFilter, label = { if (it == FILTER_ALL) it else VaultKinds.label(it) })
                Spacer(Modifier.height(8.dp))
            }
            if (visible.isEmpty()) {
                item(key = "nomatch") {
                    Text("No items match.", color = AdColors.TextDim, modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp), textAlign = TextAlign.Center)
                }
            }
            items(visible, key = { it.id }) { entry ->
                ListRow(
                    title = entry.payload.title,
                    subtitle = VaultKinds.label(entry.category),
                    leading = { Icon(categoryIcon(entry.category), contentDescription = null, tint = AdColors.Blue) },
                    onClick = { onOpen(entry.id) },
                    onEdit = { onEdit(entry.id) },
                    onDelete = { onDelete(entry.id) },
                )
            }
        }
    }
}

private fun categoryIcon(category: String) = when (category) {
    VaultCategory.CARD -> Icons.Filled.CreditCard
    VaultCategory.IDENTITY -> Icons.Filled.Badge
    VaultCategory.NOTE -> Icons.Filled.StickyNote2
    else -> Icons.Filled.Key
}

// ───────────────────────── detail ─────────────────────────

@Composable
private fun VaultDetail(entry: VaultEntry, onTouch: () -> Unit, onEdit: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val p = entry.payload
    var copied by remember { mutableStateOf<String?>(null) }
    val copy: (String, String) -> Unit = { label, value ->
        onTouch()
        copied = if (VaultClipboard.copy(context, value)) "$label copied. The clipboard is cleared in 30 seconds." else "Could not copy"
    }
    FormDialog(title = p.title, onDismiss = onClose, onSave = onClose, saveLabel = "Close") {
        Text(VaultKinds.label(entry.category), style = MaterialTheme.typography.labelLarge, color = AdColors.BlueSoft)
        when (entry.category) {
            VaultCategory.LOGIN -> {
                FieldRow("Username", p.username, secret = false, onCopy = copy, onTouch = onTouch)
                FieldRow("Password", p.password, secret = true, onCopy = copy, onTouch = onTouch)
                FieldRow("Website", p.url, secret = false, onCopy = copy, onTouch = onTouch)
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
        // The body of a secure note is the secret itself, so it is masked like one.
        FieldRow("Notes", p.notes, secret = entry.category == VaultCategory.NOTE, onCopy = copy, onTouch = onTouch)
        copied?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AdColors.Good) }
        OutlinedButton(onClick = onEdit, modifier = Modifier.fillMaxWidth()) { Text("Edit") }
    }
}

/** One read-only field. Secrets are masked until the user asks to see them; labels never contain the value. */
@Composable
private fun FieldRow(label: String, value: String, secret: Boolean, onCopy: (String, String) -> Unit, onTouch: () -> Unit) {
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
                    contentDescription = if (shown) "Hide ${label.lowercase()}" else "Show ${label.lowercase()}",
                    tint = AdColors.TextDim,
                )
            }
        }
        IconButton(onClick = { onCopy(label, value) }) {
            Icon(Icons.Filled.ContentCopy, contentDescription = "Copy ${label.lowercase()}", tint = AdColors.Blue)
        }
    }
}

// ───────────────────────── form ─────────────────────────

@Composable
private fun VaultForm(vm: VaultViewModel) {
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
                TextInput(
                    p.url, { v -> vm.updateDraft { it.copy(url = v) } }, "Website", error = e.url,
                    keyboardType = KeyboardType.Uri, maxLength = VaultValidation.MAX_URL,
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
            .testTag("field_" + label.lowercase().replace(' ', '_'))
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
