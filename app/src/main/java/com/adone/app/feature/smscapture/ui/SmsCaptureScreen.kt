package com.adone.app.feature.smscapture.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.adone.app.core.database.entity.Account
import com.adone.app.core.database.entity.TxType
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.MoneyInput
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.money
import com.adone.app.core.ui.selectedChipColors
import com.adone.app.core.ui.tagsAsIds
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Money
import com.adone.app.feature.smscapture.data.SmsCaptureRepository
import com.adone.app.feature.smscapture.domain.AccountHints
import com.adone.app.feature.smscapture.domain.ProposalStatus
import com.adone.app.feature.smscapture.domain.SmsConfidence
import com.adone.app.feature.smscapture.domain.SmsDirection
import com.adone.app.feature.smscapture.domain.SmsInstrument

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun periodLabel(days: Int) = if (days >= 365) "1 year" else "$days days"

/** One account number seen in the messages, to be matched to an AD ONE account once. */
private data class HintGroup(val key: String, val bank: String?, val card: Boolean, val count: Int) {
    val label: String
        get() = if (key == AccountHints.NONE) "Messages without an account number"
        else listOfNotNull(bank, (if (card) "card" else "A/c") + " ending $key").joinToString(" ")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SmsCaptureScreen(onBack: () -> Unit, onOpenFinance: () -> Unit) {
    val vm = adViewModel { SmsCaptureViewModel(SmsCaptureRepository(it)) }
    val state by vm.state.collectState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }

    // Only a hash is kept across rotation; the row itself lives in the ViewModel's memory.
    var editingKey by rememberSaveable { mutableStateOf<String?>(null) }
    var granted by remember { mutableStateOf(vm.hasPermission()) }
    var denied by rememberSaveable { mutableStateOf(false) }
    // Denied without Android being willing to ask again: "Don't allow" twice, or a restricted setting.
    var blocked by rememberSaveable { mutableStateOf(false) }

    // The permission can change in the phone's settings while this screen waits in the background.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = vm.hasPermission() }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok || vm.hasPermission()
        if (!granted) {
            denied = true
            val activity = context.findActivity()
            blocked = activity == null || !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.READ_SMS)
        }
    }

    // Messages are read here, with the screen open, and nowhere else.
    LaunchedEffect(granted) {
        if (granted) { denied = false; blocked = false; vm.scanIfNeeded() }
    }
    LaunchedEffect(state.message) {
        state.message?.let { snackbar.showSnackbar(it); vm.messageShown() }
    }

    fun askPermission() {
        try { permission.launch(Manifest.permission.READ_SMS) } catch (t: Throwable) { denied = true; blocked = true }
    }

    fun openAppSettings() {
        try {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (t: Throwable) {
            // No settings screen answered (very unusual): the text on screen already says where to go.
        }
    }

    val pendingRows = state.rows.any { it.status != ProposalStatus.ADDED }
    val groups = remember(state.rows) {
        state.rows.filter { it.status != ProposalStatus.ADDED }.groupBy { it.hintKey }
            .map { (k, v) -> HintGroup(k, v.firstNotNullOfOrNull { it.parsed.bank }, v.all { it.parsed.instrument == SmsInstrument.CARD }, v.size) }
            .sortedWith(compareByDescending<HintGroup> { it.count }.thenBy { it.key })
    }

    ScreenScaffold(
        title = "Bank SMS", onBack = onBack, snackbar = snackbar,
        fab = if (granted && pendingRows) ({
            ExtendedFloatingActionButton(
                onClick = { vm.addSelected() },
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text(if (state.adding) "Adding…" else "Add selected (${state.selectedCount})") },
                containerColor = AdColors.Blue, contentColor = AdColors.Black,
                modifier = Modifier.testTag("sms_add_selected"),
            )
        }) else null,
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = 96.dp),
        ) {
            item(key = "about") { AboutCard(short = granted) }

            if (!granted) {
                item(key = "permission") {
                    AdCard(Modifier.padding(top = 8.dp)) {
                        if (denied) {
                            Text(
                                if (blocked) "Android did not let AD ONE ask for SMS access. You can allow it in the app's settings: Permissions > SMS > Allow."
                                else "SMS access was not allowed, so bank messages cannot be read. Everything else in AD ONE works as before.",
                                style = MaterialTheme.typography.bodyMedium, color = AdColors.Warn,
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!blocked) {
                                Button(onClick = { askPermission() }, modifier = Modifier.testTag("sms_scan")) {
                                    Text(if (denied) "Ask again" else "Allow and scan messages")
                                }
                            }
                            if (denied) {
                                OutlinedButton(onClick = { openAppSettings() }, modifier = Modifier.testTag("sms_settings")) { Text("Open app settings") }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "If the phone does not ask, or SMS is greyed out in settings: AD ONE was installed from a file, and Android then " +
                                "protects SMS access. Open App info for AD ONE, tap ⋮ at the top right, choose \"Allow restricted settings\", " +
                                "then come back here and allow SMS.",
                            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                        )
                    }
                }
                return@LazyColumn
            }

            item(key = "controls") {
                AdCard(Modifier.padding(top = 8.dp)) {
                    Text("Look back over", style = MaterialTheme.typography.titleSmall)
                    FlowRow(Modifier.testTag("sms_period"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmsCaptureRepository.PERIODS.forEach { days ->
                            FilterChip(
                                selected = days == state.periodDays, onClick = { vm.setPeriod(days) },
                                enabled = !state.scanning && !state.adding,
                                label = { Text(periodLabel(days)) }, colors = selectedChipColors(),
                                modifier = Modifier.testTag("sms_period_$days"),
                            )
                        }
                    }
                    Button(
                        onClick = { vm.scan() }, enabled = !state.scanning && !state.adding,
                        modifier = Modifier.fillMaxWidth().testTag("sms_scan"),
                    ) { Text(if (state.scanning) "Reading messages…" else "Scan messages") }
                    if (state.scanning) {
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(Modifier.fillMaxWidth(), color = AdColors.Blue, trackColor = AdColors.Surface2)
                    }
                    if (state.scanned) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Looked at ${state.read} messages from the last ${periodLabel(state.periodDays)}. ${state.rows.size} look like bank transactions.",
                            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                        )
                        if (state.capped) {
                            Text(
                                "Only the newest ${SmsCaptureRepository.MAX_MESSAGES} messages were read. Older ones in this period were not looked at.",
                                style = MaterialTheme.typography.bodySmall, color = AdColors.Warn,
                            )
                        }
                    }
                    state.result?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = AdColors.Good, modifier = Modifier.testTag("sms_result"))
                    }
                }
            }

            if (state.scanned && state.rows.isEmpty()) {
                item(key = "empty") {
                    EmptyState(Icons.Filled.Sms, "No bank messages found", "Nothing in this period looked like a completed bank, card or UPI transaction. Try a longer period.")
                }
            }

            if (pendingRows) {
                item(key = "accounts_header") { SectionHeader("Accounts") }
                if (state.accountsLoaded && state.accounts.isEmpty()) {
                    item(key = "no_accounts") {
                        AdCard {
                            Text(
                                "You have no accounts in Finance yet. Add one first (for example your bank account or card), then come back: " +
                                    "every transaction needs an account to go into.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Spacer(Modifier.height(8.dp))
                            Button(onClick = onOpenFinance, modifier = Modifier.testTag("sms_open_finance")) { Text("Open Finance") }
                        }
                    }
                } else {
                    item(key = "accounts") {
                        AdCard {
                            Text(
                                "Tell AD ONE once which of your accounts each number belongs to. It is remembered for next time.",
                                style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                            )
                            groups.forEachIndexed { index, group ->
                                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(group.label, style = MaterialTheme.typography.bodyMedium)
                                        Text(
                                            if (group.count == 1) "1 message" else "${group.count} messages",
                                            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    AccountPicker(
                                        tag = if (index == 0) "sms_account" else "sms_account_$index", label = group.label, accounts = state.accounts,
                                        selected = state.hintAccounts[group.key]?.let { id -> state.accounts.firstOrNull { it.id == id } },
                                        onPick = { vm.setAccount(group.key, it.id) },
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "select_all") {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp)
                            .toggleable(value = state.allTrustedSelected, role = Role.Checkbox, onValueChange = { vm.selectAll(it) })
                            .testTag("sms_select_all"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = state.allTrustedSelected, onCheckedChange = null)
                        Spacer(Modifier.width(12.dp))
                        Text("Select all new (${state.trustedCount})", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Text("${state.selectedCount} selected", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                    }
                }
            }

            val today = Dates.today()
            state.rows.forEachIndexed { index, row ->
                val day = row.parsed.dateEpochDay
                if (index == 0 || state.rows[index - 1].parsed.dateEpochDay != day) {
                    item(key = "day_$day") { SectionHeader(if (day == today) "Today" else if (day == today - 1) "Yesterday" else Dates.formatDay(day)) }
                }
                item(key = row.key) {
                    ProposalCard(
                        index = index, row = row, categoryName = state.categoryFor(row)?.name, accountName = state.accountFor(row)?.name,
                        onToggle = { vm.toggle(row.key) }, onEdit = { editingKey = row.key },
                    )
                }
            }
        }
    }

    state.rows.firstOrNull { it.key == editingKey && it.status != ProposalStatus.ADDED }?.let { row ->
        EditProposal(row, state, vm, onClose = { editingKey = null })
    }
}

@Composable
private fun AboutCard(short: Boolean) {
    AdCard {
        Text("Turn bank messages into Finance entries", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(4.dp))
        Text(
            if (short) {
                "Messages are read on this phone only while this screen is open. Nothing is sent anywhere, and the message text is not saved: " +
                    "only the transactions you add."
            } else {
                "AD ONE can read the text messages already on this phone and pick out bank, card and UPI alerts (\"Rs 500 debited from A/c XX1234\").\n\n" +
                    "• What is read: the sender, text and time of messages in your inbox, for the period you choose, only while this screen is open. " +
                    "AD ONE never reads messages in the background and never receives new ones.\n" +
                    "• It stays on the phone: nothing is sent anywhere. This works with no internet connection.\n" +
                    "• Only messages that match bank patterns are kept. One-time passwords, offers, reminders and personal messages are ignored.\n" +
                    "• The message text is not stored. You review a list, and only the transactions you choose to add are saved in Finance."
            },
            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
        )
    }
}

@Composable
private fun AccountPicker(tag: String, label: String, accounts: List<Account>, selected: Account?, onPick: (Account) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { open = true },
            modifier = Modifier.testTag(tag).semantics { contentDescription = "Account for $label: ${selected?.name ?: "not chosen"}" },
        ) { Text(selected?.name ?: "Choose account", maxLines = 1, overflow = TextOverflow.Ellipsis) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = AdColors.Surface2, modifier = Modifier.tagsAsIds()) {
            accounts.forEach { account ->
                DropdownMenuItem(
                    text = { Text(account.name) }, onClick = { open = false; onPick(account) },
                    modifier = Modifier.testTag("option_${account.name}"),
                )
            }
        }
    }
}

/** The state is always written out; the colour only repeats it. */
@Composable
private fun StatusChip(status: ProposalStatus) {
    val label = when (status) {
        ProposalStatus.NEW -> "New"
        ProposalStatus.ADDED -> "Already added"
        ProposalStatus.DUPLICATE -> "Looks like a duplicate"
        ProposalStatus.PERSONAL -> "Personal number"
    }
    val color = when (status) {
        ProposalStatus.NEW -> AdColors.Blue
        ProposalStatus.ADDED -> AdColors.Good
        ProposalStatus.DUPLICATE -> AdColors.Warn
        ProposalStatus.PERSONAL -> AdColors.Bad
    }
    Text(
        label, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1,
        modifier = Modifier.border(1.dp, color, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
private fun amountText(row: SmsRow): String =
    if (row.parsed.currency == "INR") money(row.amountMinor) else "${row.parsed.currency} ${Money.plain(row.amountMinor)}"

@Composable
private fun ProposalCard(index: Int, row: SmsRow, categoryName: String?, accountName: String?, onToggle: () -> Unit, onEdit: () -> Unit) {
    val p = row.parsed
    val debit = p.direction == SmsDirection.DEBIT
    val added = row.status == ProposalStatus.ADDED
    val headline = (if (debit) "Spent " else "Received ") + amountText(row)
    AdCard(Modifier.padding(vertical = 4.dp).testTag("sms_row_$index"), onClick = if (added) null else onEdit) {
        Row(verticalAlignment = Alignment.Top) {
            Checkbox(
                checked = row.selected, onCheckedChange = { onToggle() }, enabled = !added,
                modifier = Modifier.testTag("sms_check_$index").semantics { contentDescription = "Add this one: $headline" },
            )
            Spacer(Modifier.width(4.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        headline, style = MaterialTheme.typography.titleMedium, color = if (debit) AdColors.Text else AdColors.Good,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    StatusChip(row.status)
                }
                Text(
                    row.counterparty.ifBlank { if (debit) "Payee not named in the message" else "Sender not named in the message" },
                    style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOfNotNull(
                        p.bank,
                        p.accountHint?.let { (if (p.instrument == SmsInstrument.CARD) "Card" else "A/c") + " ··$it" },
                        when (p.instrument) {
                            SmsInstrument.UPI -> "UPI"
                            SmsInstrument.WALLET -> "Wallet"
                            SmsInstrument.CARD -> if (p.accountHint == null) "Card" else null
                            SmsInstrument.ACCOUNT -> null
                        },
                        Dates.formatTimeOf(row.receivedAt),
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = AdColors.BlueSoft, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "From ${row.sender.ifBlank { "unknown sender" }}: ${row.snippet}",
                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                val caution = row.reason ?: when {
                    row.status != ProposalStatus.NEW -> null
                    p.currency != "INR" -> "Foreign currency: tap and enter the amount your bank charged in your own currency."
                    p.confidence == SmsConfidence.LOW -> "The sender is not a bank sender ID. Check it before adding."
                    else -> null
                }
                if (caution != null) Text(caution, style = MaterialTheme.typography.bodySmall, color = AdColors.Warn)
                if (!added) {
                    Text(
                        "Category: ${categoryName ?: "none"} · Account: ${accountName ?: "not chosen yet"}",
                        style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun EditProposal(row: SmsRow, state: SmsUiState, vm: SmsCaptureViewModel, onClose: () -> Unit) {
    val debit = row.parsed.direction == SmsDirection.DEBIT
    val kind = if (debit) TxType.EXPENSE else TxType.INCOME
    val options = remember(state.categories, kind) { state.categories.filter { it.kind == kind } }
    // Plain remember, not rememberSaveable: what is typed here comes from a message and must not be written to disk.
    var amount by remember(row.key) { mutableStateOf(Money.editable(row.amountMinor)) }
    var who by remember(row.key) { mutableStateOf(row.counterparty) }
    var category by remember(row.key) { mutableStateOf(state.categoryFor(row)?.id ?: "") }
    var errors by remember { mutableStateOf(SmsEditErrors()) }

    FormDialog(
        title = "Check before adding", onDismiss = onClose, saveLabel = "Done",
        onSave = {
            errors = vm.edit(row.key, amount, who, category.ifEmpty { null })
            if (errors.ok) onClose()
        },
    ) {
        Text(row.snippet, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        if (row.parsed.currency != "INR") {
            Text(
                "The message gives ${row.parsed.currency} ${Money.plain(row.parsed.amountMinor)}. Enter what your bank charged in your own currency.",
                style = MaterialTheme.typography.bodySmall, color = AdColors.Warn,
            )
        }
        MoneyInput(amount, { amount = it }, error = errors.amount)
        TextInput(who, { who = it }, if (debit) "Paid to" else "Received from", error = errors.counterparty, maxLength = 80)
        DropdownInput(
            "Category", listOf("") + options.map { it.id }, category, { category = it },
            optionLabel = { id -> options.firstOrNull { it.id == id }?.name ?: "No category" },
        )
        Text(
            "${if (debit) "Expense" else "Income"} on ${Dates.formatDate(row.parsed.dateEpochDay)} · Account: ${state.accountFor(row)?.name ?: "not chosen yet"}",
            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
        )
    }
}
