package com.adone.app.feature.wallet.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.adone.app.core.security.BiometricAuth
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SecureScreen
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.tagsAsIds
import com.adone.app.core.util.Dates
import com.adone.app.feature.wallet.data.WalletRepository
import com.adone.app.feature.wallet.domain.CardKind
import com.adone.app.feature.wallet.domain.CardNumbers
import com.adone.app.feature.wallet.domain.Expiry
import com.adone.app.feature.wallet.domain.ExpiryState
import com.adone.app.feature.wallet.domain.ExpiryStatus
import com.adone.app.feature.wallet.domain.WalletValidation
import kotlinx.coroutines.delay

internal const val WALLET_DISCLAIMER =
    "These are copies for your own reference. They are not official digital IDs and cannot be used for tap-to-pay or NFC."

@Composable
fun WalletScreen(onBack: () -> Unit) {
    // FLAG_SECURE for as long as any wallet UI is on screen, locked or not.
    SecureScreen()

    val vm = adViewModel { WalletViewModel(WalletRepository(it)) }
    val state by vm.state.collectState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }

    // Only ids and flags are saved; card content never enters saved instance state.
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    var counterId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmRemoveUnreadable by rememberSaveable { mutableStateOf(false) }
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

    // Anything open is closed when the wallet locks, so nothing decrypted stays composed.
    LaunchedEffect(state.unlocked) {
        if (!state.unlocked) {
            detailId = null
            counterId = null
            deletingId = null
            query = ""
        }
    }

    val unlock = {
        BiometricAuth.prompt(context, "Unlock ID Wallet", "Confirm it is you to see your cards") { ok, error ->
            if (ok) vm.onAuthenticated() else if (error != null) vm.showNotice(error)
        }
    }

    val ready = state.deviceSecure && !state.keyInvalidated && state.unlocked && !state.loading
    val detail = if (ready) state.entries.firstOrNull { it.id == detailId } else null
    val counter = if (ready) state.entries.firstOrNull { it.id == counterId } else null

    // The form, the counter view and the card view are full screens of their own.
    if (ready && vm.draft != null) {
        TouchArea(vm) { WalletFormScreen(vm, snackbar) }
        return
    }
    if (counter != null) {
        BackHandler { counterId = null }
        TouchArea(vm) { CounterScreen(vm, counter, snackbar, onClose = { counterId = null }) }
        return
    }
    if (detail != null) {
        BackHandler { detailId = null }
        TouchArea(vm) {
            CardDetailScreen(
                vm, detail, snackbar,
                onClose = { detailId = null },
                onCounter = { counterId = detail.id },
                onEdit = { vm.startEdit(detail.id) },
                onDelete = { deletingId = detail.id },
            )
        }
        DeleteDialog(state, deletingId, onConfirm = { vm.delete(it); deletingId = null; detailId = null }, onDismiss = { deletingId = null })
        return
    }

    ScreenScaffold(
        title = "ID Wallet",
        onBack = onBack,
        snackbar = snackbar,
        actions = {
            if (state.unlocked && state.deviceSecure) {
                IconButton(onClick = { vm.lockNow() }, modifier = Modifier.testTag("wallet_lock_now")) {
                    Icon(Icons.Filled.Lock, contentDescription = "Lock now")
                }
            }
        },
        fab = if (ready) ({ AddFab("New card") { vm.startCreate(CardKind.AADHAAR) } }) else null,
    ) { padding ->
        TouchArea(vm) {
            when {
                !state.deviceSecure -> MessagePanel(
                    padding, Icons.Filled.Warning, "Screen lock required",
                    "The ID Wallet encrypts your cards with a key that only works after you unlock your phone. " +
                        "Set a PIN, pattern or password in Android settings (Security → Screen lock), then come back.\n\n" +
                        "Important: removing or resetting the screen lock destroys that key. Cards saved before the screen lock " +
                        "was removed cannot be opened again.",
                )
                state.keyInvalidated -> MessagePanel(
                    padding, Icons.Filled.Warning, "Wallet key no longer valid",
                    "The screen lock of this phone was removed or changed, and Android destroyed the encryption key shared by the " +
                        "Vault and the ID Wallet. The existing cards cannot be recovered on this device. " +
                        "Open the Vault and choose \"Reset vault\" to create a new key, then add your cards again.",
                )
                !state.unlocked -> MessagePanel(
                    padding, Icons.Filled.Lock, "ID Wallet is locked",
                    if (vm.draft != null) "Unlock to finish saving the card you were editing. What you entered has been kept."
                    else "Your cards are encrypted on this device. Unlock with your fingerprint, face or screen lock.",
                ) {
                    Button(onClick = unlock, modifier = Modifier.testTag("wallet_unlock")) { Text("Unlock") }
                }
                state.loading -> CenterMessage("Decrypting…")
                else -> WalletList(
                    padding, state, query, onQuery = { query = it },
                    onOpen = { detailId = it }, onEdit = { vm.startEdit(it) }, onDelete = { deletingId = it },
                    onRemoveUnreadable = { confirmRemoveUnreadable = true },
                )
            }
        }
    }

    if (ready) {
        DeleteDialog(state, deletingId, onConfirm = { vm.delete(it); deletingId = null }, onDismiss = { deletingId = null })
        if (confirmRemoveUnreadable) {
            ConfirmDialog(
                title = "Remove unreadable cards?",
                text = "${state.unreadableIds.size} card(s) that can no longer be decrypted will be deleted.",
                confirmLabel = "Remove",
                onConfirm = { vm.removeUnreadable(); confirmRemoveUnreadable = false },
                onDismiss = { confirmRemoveUnreadable = false },
            )
        }
    }
}

/** Any touch counts as activity for the idle timer. */
@Composable
private fun TouchArea(vm: WalletViewModel, content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxSize().pointerInput(vm) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                vm.touch()
            }
        }
    ) { content() }
}

@Composable
private fun DeleteDialog(state: WalletUiState, deletingId: String?, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    val entry = state.entries.firstOrNull { it.id == deletingId } ?: return
    ConfirmDialog(
        title = "Delete card?",
        text = "\"${entry.payload.title}\" and its pictures will be deleted from the wallet. This cannot be undone.",
        onConfirm = { onConfirm(entry.id) },
        onDismiss = onDismiss,
    )
}

@Composable
private fun MessagePanel(padding: PaddingValues, icon: ImageVector, title: String, text: String, action: (@Composable () -> Unit)? = null) {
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
        Spacer(Modifier.height(24.dp))
        Text(WALLET_DISCLAIMER, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, textAlign = TextAlign.Center)
    }
}

@Composable
private fun WalletList(
    padding: PaddingValues,
    state: WalletUiState,
    query: String,
    onQuery: (String) -> Unit,
    onOpen: (String) -> Unit,
    onEdit: (String) -> Unit,
    onDelete: (String) -> Unit,
    onRemoveUnreadable: () -> Unit,
) {
    val today = remember { Dates.today() }
    val visible = remember(state.entries, query) { WalletValidation.filter(state.entries, query) { it.payload } }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 96.dp),
    ) {
        item(key = "disclaimer") {
            Text(WALLET_DISCLAIMER, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(bottom = 8.dp))
        }
        if (state.unreadableIds.isNotEmpty()) {
            item(key = "unreadable") {
                AdCard(Modifier.padding(bottom = 8.dp)) {
                    Text("${state.unreadableIds.size} card(s) cannot be decrypted", style = MaterialTheme.typography.titleSmall, color = AdColors.Warn)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "This happens when the screen lock was removed and set up again: Android replaced the key, " +
                            "so cards saved before that are unrecoverable on this device.",
                        style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                    )
                    TextButton(onClick = onRemoveUnreadable) { Text("Remove unreadable cards", color = AdColors.Bad) }
                }
            }
        }
        if (state.entries.isEmpty()) {
            item(key = "empty") {
                EmptyState(Icons.Filled.Badge, "No cards yet", "Add a copy of your Aadhaar, PAN, licence, passport or membership cards. Details and pictures are encrypted on this phone.")
            }
        } else {
            if (state.entries.size > 3) {
                item(key = "search") {
                    TextInput(query, onQuery, "Search by title, name or type", maxLength = WalletValidation.MAX_TITLE)
                    Spacer(Modifier.height(8.dp))
                }
            }
            if (visible.isEmpty()) {
                item(key = "nomatch") {
                    Text("No cards match.", color = AdColors.TextDim, modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp), textAlign = TextAlign.Center)
                }
            }
            items(visible, key = { it.id }) { entry ->
                WalletCardRow(entry, today, onOpen = { onOpen(entry.id) }, onEdit = { onEdit(entry.id) }, onDelete = { onDelete(entry.id) })
            }
        }
    }
}

@Composable
internal fun expiryColor(status: ExpiryStatus) = when (status.state) {
    ExpiryState.EXPIRED -> AdColors.Bad
    ExpiryState.EXPIRING, ExpiryState.TODAY -> AdColors.Warn
    ExpiryState.VALID -> AdColors.Good
    ExpiryState.NONE -> AdColors.TextDim
}

/** A card in the wallet stack: type colour and icon, title, masked number and expiry status. */
@Composable
private fun WalletCardRow(entry: WalletEntry, today: Long, onOpen: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    val p = entry.payload
    val kind = p.cardKind
    val (c1, c2) = kindColors(kind)
    val status = Expiry.status(p.expiryDate, today)
    var menu by remember { mutableStateOf(false) }
    Box(
        Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(18.dp))
            .background(Brush.linearGradient(listOf(c1, c2)))
            .clickable(onClick = onOpen)
            .padding(start = 16.dp, top = 12.dp, bottom = 14.dp, end = 4.dp),
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(kindIcon(kind), contentDescription = null, tint = AdColors.Text, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                Text(kind.label, style = MaterialTheme.typography.labelLarge, color = AdColors.Text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Box {
                    IconButton(onClick = { menu = true }, modifier = Modifier.semantics { contentDescription = "More options for this ${kind.label} card" }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = null, tint = AdColors.Text)
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = AdColors.Surface2, modifier = Modifier.tagsAsIds()) {
                        DropdownMenuItem(text = { Text("Edit") }, onClick = { menu = false; onEdit() })
                        DropdownMenuItem(text = { Text("Delete", color = AdColors.Bad) }, onClick = { menu = false; onDelete() })
                    }
                }
            }
            Text(p.title, style = MaterialTheme.typography.titleMedium, color = AdColors.Text, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (p.number.isNotEmpty()) {
                Text(CardNumbers.mask(p.number), style = MaterialTheme.typography.bodyLarge, color = AdColors.Text, fontFamily = FontFamily.Monospace, maxLines = 1)
            }
            Row(Modifier.padding(end = 12.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(p.holder, style = MaterialTheme.typography.bodySmall, color = AdColors.Text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (status.state != ExpiryState.NONE) {
                    if (status.needsAttention) {
                        Icon(Icons.Filled.Warning, contentDescription = null, tint = expiryColor(status), modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(Expiry.label(status), style = MaterialTheme.typography.labelMedium, color = AdColors.Text)
                }
            }
        }
    }
}
