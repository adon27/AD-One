package com.adone.app.feature.lend.ui

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DateInput
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.LocalCurrencySymbol
import com.adone.app.core.ui.MoneyInput
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.StatTile
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.money
import com.adone.app.core.database.entity.Person
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Money
import com.adone.app.feature.lend.data.LendRepository
import com.adone.app.feature.lend.domain.Direction
import com.adone.app.feature.lend.domain.LendEntry
import com.adone.app.feature.lend.domain.LendFormErrors
import com.adone.app.feature.lend.domain.LendInput
import com.adone.app.feature.lend.domain.LendMath
import com.adone.app.feature.lend.domain.LendText
import com.adone.app.feature.lend.domain.PersonBalance
import com.adone.app.feature.lend.domain.Split
import com.adone.app.feature.lend.domain.SplitForm
import com.adone.app.feature.lend.domain.SplitInput

@Composable
fun LendScreen(onBack: () -> Unit) {
    val vm = adViewModel { LendViewModel(LendRepository(it)) }
    val state by vm.state.collectState()
    val message by vm.message.collectState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it); vm.message.value = null }
    }
    val context = LocalContext.current
    val symbol = LocalCurrencySymbol.current

    // Dialog state survives rotation by keeping only ids / flags in rememberSaveable.
    var selectedKey by rememberSaveable { mutableStateOf<String?>(null) }
    var showCreate by rememberSaveable { mutableStateOf(false) }
    var showSplit by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    var settlingId by rememberSaveable { mutableStateOf<String?>(null) }
    var removingEntryId by rememberSaveable { mutableStateOf<String?>(null) }
    var removingSettlementId by rememberSaveable { mutableStateOf<String?>(null) }

    val selected = state.balances.firstOrNull { it.key == selectedKey }
    val allEntries = remember(state.balances) { state.balances.flatMap { it.entries } }
    BackHandler(enabled = selected != null) { selectedKey = null }

    ScreenScaffold(
        title = selected?.person ?: "Split & Lend",
        onBack = { if (selected != null) selectedKey = null else onBack() },
        actions = {
            if (selected == null) {
                IconButton(onClick = { showSplit = true }, modifier = Modifier.testTag("lend_split")) {
                    Icon(Icons.Filled.Calculate, contentDescription = "Split a bill")
                }
            } else if (selected.netMinor != 0L) {
                IconButton(
                    onClick = { if (!shareText(context, reminderText(selected, symbol))) vm.say("No app on this phone can share text.") },
                    modifier = Modifier.testTag("lend_share"),
                ) { Icon(Icons.Filled.Share, contentDescription = "Share a reminder message") }
            }
        },
        fab = { AddFab("New entry") { showCreate = true } },
        snackbar = snackbar,
    ) { padding ->
        val listPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 96.dp)
        when {
            state.loading -> CenterMessage("Loading…")
            selected != null -> LazyColumn(Modifier.fillMaxSize().testTag("lend_person_list"), contentPadding = listPadding) {
                item {
                    StatTile(
                        label = balanceLabel(selected.netMinor), value = money(kotlin.math.abs(selected.netMinor)),
                        modifier = Modifier.fillMaxWidth().testTag("lend_person_net"),
                        sub = "${selected.openCount} open of ${selected.entries.size} ${if (selected.entries.size == 1) "entry" else "entries"}",
                        valueColor = balanceColor(selected.netMinor),
                    )
                }
                item { SectionHeader("Entries") }
                items(selected.entries, key = { it.id }) { e ->
                    EntryCard(
                        e, state.today,
                        onSettle = { settlingId = e.id }, onSettleAll = { vm.settleFully(e) },
                        onEdit = { editingId = e.id }, onDelete = { deletingId = e.id },
                        onRemoveSettlement = { sid -> removingEntryId = e.id; removingSettlementId = sid },
                    )
                }
            }
            state.balances.isEmpty() -> EmptyState(
                Icons.Filled.People, "Nothing lent or borrowed",
                "Add money you lent or borrowed, or split a bill, and see who owes whom at a glance.",
                Modifier.padding(padding),
            )
            else -> LazyColumn(Modifier.fillMaxSize().testTag("lend_list"), contentPadding = listPadding) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile("You are owed", money(state.totals.owedToYouMinor), Modifier.weight(1f).testTag("lend_owed_to_you"), valueColor = AdColors.Good)
                        StatTile("You owe", money(state.totals.youOweMinor), Modifier.weight(1f).testTag("lend_you_owe"), valueColor = if (state.totals.youOweMinor > 0) AdColors.Bad else AdColors.Text)
                    }
                }
                item { SectionHeader("People") }
                items(state.balances, key = { it.key }) { b ->
                    ListRow(
                        title = b.person,
                        subtitle = when {
                            b.netMinor > 0 -> "Owes you ${money(b.netMinor)} · ${b.openCount} open"
                            b.netMinor < 0 -> "You owe ${money(-b.netMinor)} · ${b.openCount} open"
                            b.openCount > 0 -> "Even · ${b.openCount} open"
                            else -> "All settled"
                        },
                        modifier = Modifier.testTag("lend_person_${b.person}"),
                        onClick = { selectedKey = b.key },
                    )
                }
            }
        }
    }

    if (showCreate) EntryForm(null, selected, state.people, vm, onClose = { showCreate = false })
    allEntries.firstOrNull { it.id == editingId }?.let { EntryForm(it, null, state.people, vm, onClose = { editingId = null }) }
    allEntries.firstOrNull { it.id == settlingId }?.let { SettleDialog(it, vm, onClose = { settlingId = null }) }
    if (showSplit) SplitDialog(vm, onClose = { showSplit = false })
    allEntries.firstOrNull { it.id == deletingId }?.let { e ->
        ConfirmDialog(
            title = "Delete entry?",
            text = "${money(e.amountMinor)} with ${e.person} and its part payments will be deleted.",
            onConfirm = { vm.delete(e); deletingId = null },
            onDismiss = { deletingId = null },
        )
    }
    val removingEntry = allEntries.firstOrNull { it.id == removingEntryId }
    removingEntry?.settlements?.firstOrNull { it.id == removingSettlementId }?.let { s ->
        ConfirmDialog(
            title = "Remove payment?",
            text = "The payment of ${money(s.amountMinor)} on ${Dates.formatDate(s.date)} will be removed and that amount becomes open again.",
            confirmLabel = "Remove",
            onConfirm = {
                removingEntryId?.let { entryId -> vm.removeSettlement(entryId, s.id) }
                removingSettlementId = null; removingEntryId = null
            },
            onDismiss = { removingSettlementId = null; removingEntryId = null },
        )
    }
}

private fun balanceLabel(net: Long): String = when {
    net > 0 -> "Owes you"
    net < 0 -> "You owe"
    else -> "Settled"
}

@Composable
private fun balanceColor(net: Long) = when {
    net > 0 -> AdColors.Good
    net < 0 -> AdColors.Bad
    else -> AdColors.Text
}

private fun reminderText(balance: PersonBalance, symbol: String): String {
    val lines = balance.entries.filter { !it.isSettled }.take(10).map { e ->
        listOf(
            Money.format(e.outstandingMinor, symbol) + (if (e.direction == Direction.I_OWE) " (I owe you)" else ""),
            Dates.formatDate(e.date), e.note.replace('\n', ' ').take(60),
        ).filter { it.isNotBlank() }.joinToString(" · ")
    }
    return LendText.reminder(balance.person, balance.netMinor, symbol, lines)
}

/** Opens the share sheet. False when nothing on the phone can take the text. */
private fun shareText(context: Context, text: String): Boolean = try {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, "Share reminder").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (t: Throwable) {
    false
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EntryCard(
    e: LendEntry, today: Long,
    onSettle: () -> Unit, onSettleAll: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit, onRemoveSettlement: (String) -> Unit,
) {
    AdCard(Modifier.padding(vertical = 4.dp).testTag("lend_entry")) {
        Text("${money(e.amountMinor)} · ${Direction.label(e.direction)}", style = MaterialTheme.typography.titleMedium)
        val due = e.dueDate
        val facts = listOf(
            Dates.formatDate(e.date),
            when {
                due == null || e.isSettled -> ""
                due < today -> "was due ${Dates.formatDate(due)}"
                else -> "due ${Dates.formatDate(due)}"
            },
        ).filter { it.isNotEmpty() }.joinToString(" · ")
        Text(facts, color = if (due != null && !e.isSettled && due < today) AdColors.Bad else AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
        if (e.note.isNotBlank()) Text(e.note, style = MaterialTheme.typography.bodyMedium)
        Text(
            when {
                e.isSettled -> "Settled"
                e.settledMinor > 0 -> "Paid back ${money(e.settledMinor)} · ${money(e.outstandingMinor)} still open"
                else -> "Nothing paid back yet"
            },
            color = if (e.isSettled) AdColors.Good else AdColors.TextDim, style = MaterialTheme.typography.bodyMedium,
        )
        e.settlements.forEach { s ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${money(s.amountMinor)} on ${Dates.formatDate(s.date)}" + (if (s.note.isBlank()) "" else " · ${s.note}"),
                    modifier = Modifier.weight(1f), color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = { onRemoveSettlement(s.id) }, modifier = Modifier.testTag("lend_settlement_remove")) { Text("Remove", color = AdColors.Bad) }
            }
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (!e.isSettled) {
                TextButton(onClick = onSettle, modifier = Modifier.testTag("lend_settle")) { Text("Part payment") }
                TextButton(onClick = onSettleAll, modifier = Modifier.testTag("lend_settle_all")) { Text("Settle all") }
            }
            TextButton(onClick = onEdit, modifier = Modifier.testTag("lend_edit")) { Text("Edit") }
            TextButton(onClick = onDelete, modifier = Modifier.testTag("lend_delete")) { Text("Delete", color = AdColors.Bad) }
        }
    }
}

@Composable
private fun EntryForm(existing: LendEntry?, forPerson: PersonBalance?, people: List<Person>, vm: LendViewModel, onClose: () -> Unit) {
    // A new entry started from a person's page is for that person.
    val startPerson = existing?.person ?: forPerson?.person ?: ""
    val startPersonId = existing?.personId ?: forPerson?.entries?.firstNotNullOfOrNull { it.personId }
    var person by rememberSaveable { mutableStateOf(startPerson) }
    var personId by rememberSaveable { mutableStateOf(startPersonId) }
    var amount by rememberSaveable { mutableStateOf(existing?.let { Money.editable(it.amountMinor) } ?: "") }
    var direction by rememberSaveable { mutableStateOf(existing?.direction ?: Direction.OWED_TO_ME) }
    var date by rememberSaveable { mutableStateOf<Long?>(existing?.date ?: Dates.today()) }
    var dueDate by rememberSaveable { mutableStateOf(existing?.dueDate) }
    var note by rememberSaveable { mutableStateOf(existing?.note ?: "") }
    var errors by remember { mutableStateOf(LendFormErrors()) }

    FormDialog(
        title = if (existing == null) "New entry" else "Edit entry",
        onDismiss = onClose,
        onSave = {
            errors = vm.save(existing, LendInput(person, personId, amount, direction, date, note, dueDate))
            if (errors.ok) onClose()
        },
    ) {
        // Typing a name by hand drops the link to the People list; picking one sets it again.
        TextInput(person, { person = it; personId = null }, "Person", error = errors.person, maxLength = LendMath.MAX_PERSON)
        if (people.isNotEmpty()) {
            DropdownInput(
                "Or pick from People", people, people.firstOrNull { it.id == personId },
                { person = it.name.take(LendMath.MAX_PERSON); personId = it.id }, optionLabel = { it.name },
            )
        }
        ChipRow(Direction.all, direction, { direction = it }, label = { Direction.label(it) })
        MoneyInput(amount, { amount = it }, error = errors.amount)
        DateInput("Date", date, { date = it }, error = errors.date)
        DateInput("Due date", dueDate, { dueDate = it }, error = errors.dueDate, allowClear = true)
        TextInput(note, { note = it }, "Note", singleLine = false, maxLength = LendMath.MAX_NOTE, placeholder = "What was it for?")
        errors.general?.let { Text(it, color = AdColors.Bad, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("lend_form_error")) }
    }
}

@Composable
private fun SettleDialog(entry: LendEntry, vm: LendViewModel, onClose: () -> Unit) {
    var amount by rememberSaveable { mutableStateOf(Money.editable(entry.outstandingMinor)) }
    var date by rememberSaveable { mutableStateOf<Long?>(maxOf(Dates.today(), entry.date)) }
    var note by rememberSaveable { mutableStateOf("") }
    var errors by remember { mutableStateOf(SettleErrors()) }

    FormDialog(
        title = "Record a payment",
        onDismiss = onClose,
        onSave = {
            errors = vm.settle(entry, amount, date, note)
            if (errors.ok) onClose()
        },
    ) {
        Text(
            "${money(entry.outstandingMinor)} is still open with ${entry.person}. Enter less to record a part payment.",
            color = AdColors.TextDim, style = MaterialTheme.typography.bodyMedium,
        )
        MoneyInput(amount, { amount = it }, label = "Amount paid", error = errors.amount)
        DateInput("Paid on", date, { date = it }, error = errors.date)
        TextInput(note, { note = it }, "Note", maxLength = LendMath.MAX_NOTE)
    }
}

@Composable
private fun SplitDialog(vm: LendViewModel, onClose: () -> Unit) {
    var total by rememberSaveable { mutableStateOf("") }
    var what by rememberSaveable { mutableStateOf("") }
    var names by rememberSaveable { mutableStateOf("") }
    var custom by rememberSaveable { mutableStateOf(false) }
    var date by rememberSaveable { mutableStateOf<Long?>(Dates.today()) }
    // Typed custom shares by lower-case name. Kept for the life of the dialog (not across rotation).
    val shares = remember { mutableStateMapOf<String, String>() }
    var error by remember { mutableStateOf<String?>(null) }

    val people = Split.names(names)
    val input = SplitInput(total, what, names, custom, shares.toMap(), date)
    val preview = SplitForm.compute(input)

    FormDialog(
        title = "Split a bill",
        onDismiss = onClose,
        onSave = {
            error = vm.createSplit(input)
            if (error == null) onClose()
        },
        saveLabel = "Add entries",
    ) {
        Text("You paid the bill. Each of the others gets an entry for their share.", color = AdColors.TextDim, style = MaterialTheme.typography.bodyMedium)
        MoneyInput(total, { total = it }, label = "Total bill")
        TextInput(what, { what = it }, "What for", maxLength = 80, placeholder = "e.g. Dinner at Paragon")
        TextInput(names, { names = it }, "Split with", singleLine = false, maxLength = 1500, placeholder = "Names of the others, separated by commas")
        DateInput("Date", date, { date = it })
        SwitchRow("Custom shares", custom, { custom = it }, description = "Off: everyone pays the same, you included")
        if (custom) {
            people.forEach { n ->
                MoneyInput(shares[n.lowercase()].orEmpty(), { shares[n.lowercase()] = it }, label = "Share of $n")
            }
        }
        if (preview.error == null) {
            Column(Modifier.testTag("split_preview")) {
                Text("Your share: ${money(preview.yourShareMinor)}", style = MaterialTheme.typography.bodyMedium)
                preview.others.forEach { (n, share) -> Text("$n owes you ${money(share)}", style = MaterialTheme.typography.bodyMedium) }
            }
        }
        error?.let { Text(it, color = AdColors.Bad, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("split_error")) }
    }
}
