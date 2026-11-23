package com.adone.app.feature.clients.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.LocalCurrencySymbol
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Money
import com.adone.app.feature.clients.data.ClientsStore
import com.adone.app.feature.clients.domain.Client
import com.adone.app.feature.clients.domain.ClientErrors
import com.adone.app.feature.clients.domain.ClientRules
import kotlinx.coroutines.launch

private val FILTERS = listOf("All", "Renewals", "Servers", "Websites")

/** Renewals further away than this are not listed under "Renewals". */
private const val RENEWAL_WINDOW_DAYS = 90

/** Copies and says what happened. */
internal fun Context.clientsCopy(text: String): String {
    if (text.isEmpty()) return "Nothing to copy"
    val clipboard = getSystemService(ClipboardManager::class.java) ?: return "The clipboard is not available"
    return try {
        clipboard.setPrimaryClip(ClipData.newPlainText("AD ONE", text.take(10_000)))
        "Copied $text".take(60)
    } catch (e: RuntimeException) {
        "Could not copy"
    }
}

/** Hands an intent to another app. False when no app takes it. */
internal fun Context.clientsStart(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (e: ActivityNotFoundException) {
    false
} catch (e: RuntimeException) {
    false
}

/** Shows one message at a time; a newer one replaces the one on screen. */
@Composable
internal fun rememberClientsNotify(snackbar: SnackbarHostState): (String) -> Unit {
    val scope = rememberCoroutineScope()
    return remember(snackbar) {
        { message: String ->
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                snackbar.showSnackbar(message)
            }
            Unit
        }
    }
}

/** Red when the day has passed, amber within 30 days, otherwise dim. */
@Composable
internal fun renewalColor(day: Long, today: Long): Color = when {
    day < today -> AdColors.Bad
    day <= today + 30 -> AdColors.Warn
    else -> AdColors.TextDim
}

internal fun renewalWhen(day: Long, today: Long): String = if (day < today) "Overdue · " + Dates.formatDate(day) else Dates.relative(day, today)

private fun plural(n: Int, one: String) = if (n == 1) "1 $one" else "$n ${one}s"

@Composable
fun ClientsScreen(onBack: () -> Unit, onClient: (String) -> Unit) {
    val vm = adViewModel { ClientsViewModel(ClientsStore.get(it.appContext)) }
    val data by vm.data.collectState()
    val currency = LocalCurrencySymbol.current
    val snackbar = remember { SnackbarHostState() }
    val notify = rememberClientsNotify(snackbar)
    val notice = vm.notice
    LaunchedEffect(notice) { if (notice != null) { notify(notice); vm.notice = null } }

    val today = remember { Dates.today() }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(FILTERS[0]) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) } // an id, or "" for a new one
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }

    val all = data?.clients
    val shown = remember(all, query, filter) {
        (all ?: emptyList()).filter { c ->
            ClientRules.matches(c, query) && when (filter) {
                "Servers" -> c.servers.isNotEmpty()
                "Websites" -> c.sites.isNotEmpty()
                else -> true
            }
        }.sortedBy { it.name.lowercase() }
    }
    val renewals = remember(all, query, filter, today) {
        if (filter != "Renewals" || all == null) emptyList()
        else {
            val q = query.trim().lowercase()
            ClientRules.renewals(all).filter { it.day <= today + RENEWAL_WINDOW_DAYS && (q.isEmpty() || it.title.lowercase().contains(q) || it.clientName.lowercase().contains(q)) }
        }
    }

    ScreenScaffold(
        title = "Clients & servers", onBack = onBack, snackbar = snackbar,
        fab = { if (all != null) AddFab("Add client") { editing = "" } },
    ) { padding ->
        if (all == null) {
            CenterMessage("Loading…")
        } else {
            LazyColumn(
                Modifier.fillMaxSize().testTag("clients_list"),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 96.dp),
            ) {
                item(key = "head") {
                    TextInput(query, { query = it }, "Search clients, hosts or domains", maxLength = 60)
                    ChipRow(FILTERS, filter, { filter = it }, Modifier.padding(top = 8.dp))
                }
                when {
                    all.isEmpty() -> item(key = "empty") {
                        EmptyState(Icons.Filled.Business, "No clients yet", "Add a client, then note their servers, websites and renewal dates. Passwords stay in the Vault.")
                    }
                    filter == "Renewals" -> {
                        if (renewals.isEmpty()) item(key = "none") { Hint("Nothing is overdue or renews in the next $RENEWAL_WINDOW_DAYS days.") }
                        items(renewals, key = { it.clientId + "/" + it.id }) { r ->
                            ListRow(
                                title = r.title,
                                modifier = Modifier.testTag("clients_renewal_row"),
                                subtitle = listOfNotNull(r.clientName, r.what, r.costMinor?.let { Money.format(it, currency) }).joinToString(" · "),
                                trailing = { Text(renewalWhen(r.day, today), color = renewalColor(r.day, today), style = MaterialTheme.typography.bodySmall) },
                                onClick = { onClient(r.clientId) },
                            )
                        }
                    }
                    shown.isEmpty() -> item(key = "none") { Hint(if (query.isBlank()) "No client has any of these yet." else "Nothing matches \"$query\".") }
                    else -> items(shown, key = { it.id }) { c ->
                        val next = ClientRules.nextRenewal(c, today)
                        val counts = listOfNotNull(
                            c.contact.takeIf { it.isNotBlank() },
                            if (c.servers.isEmpty()) null else plural(c.servers.size, "server"),
                            if (c.sites.isEmpty()) null else plural(c.sites.size, "website"),
                            if (c.services.isEmpty()) null else plural(c.services.size, "service"),
                        ).joinToString(" · ")
                        ListRow(
                            title = c.name,
                            modifier = Modifier.testTag("clients_row"),
                            subtitle = listOfNotNull(counts.takeIf { it.isNotEmpty() }, next?.let { it.title + ": " + renewalWhen(it.day, today) }).joinToString("\n"),
                            leading = { Icon(if (c.servers.isNotEmpty()) Icons.Filled.Dns else Icons.Filled.Business, contentDescription = null, tint = AdColors.Blue) },
                            onClick = { onClient(c.id) },
                            onEdit = { editing = c.id },
                            onDelete = { deleting = c.id },
                        )
                    }
                }
            }
        }
    }

    if (all != null) {
        val current = all.firstOrNull { it.id == editing }
        if (editing != null && (editing == "" || current != null)) {
            ClientForm(current, onClose = { editing = null }, onSubmit = { name, contact, phone, email, notes -> vm.saveClient(current, name, contact, phone, email, notes) })
        }
        all.firstOrNull { it.id == deleting }?.let { c ->
            ConfirmDialog(
                title = "Delete client?",
                text = "\"${c.name}\" and the servers, websites and services noted for them will be removed from AD ONE. Nothing changes on any server.",
                onConfirm = { vm.deleteClient(c.id); deleting = null },
                onDismiss = { deleting = null },
            )
        }
    }
}

@Composable
internal fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(text, color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall, modifier = modifier.fillMaxWidth().padding(vertical = 8.dp))
}

@Composable
internal fun ClientForm(existing: Client?, onClose: () -> Unit, onSubmit: (name: String, contact: String, phone: String, email: String, notes: String) -> ClientErrors) {
    val k = existing?.id ?: "new"
    var name by rememberSaveable(k) { mutableStateOf(existing?.name ?: "") }
    var contact by rememberSaveable(k) { mutableStateOf(existing?.contact ?: "") }
    var phone by rememberSaveable(k) { mutableStateOf(existing?.phone ?: "") }
    var email by rememberSaveable(k) { mutableStateOf(existing?.email ?: "") }
    var notes by rememberSaveable(k) { mutableStateOf(existing?.notes ?: "") }
    var errors by remember { mutableStateOf(ClientErrors()) }
    FormDialog(
        title = if (existing == null) "Add client" else "Edit client",
        onDismiss = onClose,
        onSave = {
            errors = onSubmit(name, contact, phone, email, notes)
            if (errors.ok) onClose()
        },
    ) {
        TextInput(name, { name = it }, "Client name", error = errors.name, maxLength = ClientRules.MAX_NAME)
        TextInput(contact, { contact = it }, "Contact person", maxLength = ClientRules.MAX_SHORT)
        TextInput(phone, { phone = it }, "Phone", error = errors.phone, keyboardType = KeyboardType.Phone, maxLength = 30)
        TextInput(email, { email = it }, "Email", error = errors.email, keyboardType = KeyboardType.Email, maxLength = ClientRules.MAX_SHORT)
        TextInput(notes, { notes = it }, "Notes", singleLine = false, maxLength = ClientRules.MAX_NOTES)
        Hint(ClientRules.VAULT_HINT)
    }
}
