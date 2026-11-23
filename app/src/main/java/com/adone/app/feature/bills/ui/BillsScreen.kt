package com.adone.app.feature.bills.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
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
import com.adone.app.core.ui.MoneyInput
import com.adone.app.core.ui.NumberInput
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.StatTile
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.money
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Money
import com.adone.app.feature.bills.data.BillsRepository
import com.adone.app.feature.bills.domain.Bill
import com.adone.app.feature.bills.domain.BillForm
import com.adone.app.feature.bills.domain.BillFormErrors
import com.adone.app.feature.bills.domain.BillInput
import com.adone.app.feature.bills.domain.BillMath
import com.adone.app.feature.bills.domain.BillPayment
import com.adone.app.feature.bills.domain.BillStatus
import com.adone.app.feature.bills.domain.Cycle

@Composable
fun BillsScreen(onBack: () -> Unit) {
    val vm = adViewModel { BillsViewModel(BillsRepository(it)) }
    val state by vm.state.collectState()
    val message by vm.message.collectState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it); vm.message.value = null }
    }

    // Dialog state survives rotation by keeping only ids / flags in rememberSaveable.
    var showCreate by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    var payingId by rememberSaveable { mutableStateOf<String?>(null) }
    var removingPaymentId by rememberSaveable { mutableStateOf<String?>(null) }

    ScreenScaffold(
        title = "Bills & Subscriptions",
        onBack = onBack,
        fab = { AddFab("New bill") { showCreate = true } },
        snackbar = snackbar,
    ) { padding ->
        when {
            state.loading -> CenterMessage("Loading…")
            state.rows.isEmpty() -> EmptyState(
                Icons.Filled.CalendarMonth, "No bills yet",
                "Add your rent, electricity, phone, insurance premiums and subscriptions to see what is due and what they cost you each month.",
                Modifier.padding(padding),
            )
            else -> LazyColumn(
                Modifier.fillMaxSize().testTag("bills_list"),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 96.dp),
            ) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile("Per month", money(state.totals.perMonthMinor), Modifier.weight(1f).testTag("bills_per_month"), sub = "all active bills")
                        StatTile("Per year", money(state.totals.perYearMinor), Modifier.weight(1f).testTag("bills_per_year"))
                    }
                }
                item {
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile(
                            "Overdue", state.overdueCount.toString(), Modifier.weight(1f).testTag("bills_overdue"),
                            sub = if (state.overdueCount > 0) money(state.overdueMinor) else "nothing overdue",
                            valueColor = if (state.overdueCount > 0) AdColors.Bad else AdColors.Text,
                        )
                        StatTile("Due in 30 days", money(state.next30Minor), Modifier.weight(1f).testTag("bills_next_30"))
                    }
                }
                BillStatus.entries.forEach { status ->
                    val group = state.rows.filter { it.status == status }
                    if (group.isNotEmpty()) {
                        item(key = "header_${status.name}") { SectionHeader(status.label) }
                        items(group, key = { it.bill.id }) { row ->
                            BillListRow(
                                row, state.today,
                                onOpen = { detailId = row.bill.id }, onPaid = { payingId = row.bill.id },
                                onEdit = { editingId = row.bill.id }, onDelete = { deletingId = row.bill.id },
                                onToggle = { vm.setActive(row.bill, !row.bill.active) },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCreate) BillFormDialog(null, state.categories, vm, onClose = { showCreate = false })
    state.rows.firstOrNull { it.bill.id == editingId }?.let { BillFormDialog(it.bill, state.categories, vm, onClose = { editingId = null }) }
    state.rows.firstOrNull { it.bill.id == detailId }?.let { row ->
        BillDetail(row, state, onClose = { detailId = null }, onRemovePayment = { removingPaymentId = it.id })
    }
    state.rows.firstOrNull { it.bill.id == payingId }?.let { PayDialog(it.bill, state, vm, onClose = { payingId = null }) }
    state.rows.firstOrNull { it.bill.id == deletingId }?.let { row ->
        ConfirmDialog(
            title = "Delete bill?",
            text = "\"${row.bill.name}\", its payment history and its reminder will be deleted. Entries already added to Finance stay there.",
            onConfirm = { vm.delete(row.bill); deletingId = null },
            onDismiss = { deletingId = null },
        )
    }
    state.payments.firstOrNull { it.id == removingPaymentId }?.let { p ->
        ConfirmDialog(
            title = "Remove payment?",
            text = "The payment of ${money(p.amountMinor)} on ${Dates.formatDate(p.paidOn)} will be removed from the history" +
                (if (p.inFinance) " and from Finance." else ".") + " If it was the latest payment, the bill becomes due again.",
            confirmLabel = "Remove",
            onConfirm = { vm.removePayment(p); removingPaymentId = null },
            onDismiss = { removingPaymentId = null },
        )
    }
}

@Composable
private fun statusColor(status: BillStatus): Color = when (status) {
    BillStatus.OVERDUE -> AdColors.Bad
    BillStatus.DUE_SOON -> AdColors.Warn
    BillStatus.LATER -> AdColors.Good
    BillStatus.PAUSED -> AdColors.Outline
}

private fun dueText(bill: Bill, status: BillStatus, today: Long): String = when (status) {
    BillStatus.PAUSED -> "Paused"
    BillStatus.OVERDUE -> "Overdue since ${Dates.formatShort(bill.nextDue)}"
    else -> "Due " + Dates.relative(bill.nextDue, today).let { if (it == "Today" || it == "Tomorrow") it.lowercase() else it }
}

@Composable
private fun BillListRow(row: BillRow, today: Long, onOpen: () -> Unit, onPaid: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit, onToggle: () -> Unit) {
    val b = row.bill
    val parts = listOf(money(b.amountMinor), Cycle.describe(b.cycle, b.customDays), dueText(b, row.status, today), if (b.autoPay) "Auto-pay" else "")
    ListRow(
        title = b.name,
        subtitle = parts.filter { it.isNotEmpty() }.joinToString(" · "),
        modifier = Modifier.testTag("bill_row_${b.name}"),
        // The dot repeats what the subtitle says in words, so the state never depends on colour alone.
        leading = { Box(Modifier.size(12.dp).clip(CircleShape).background(statusColor(row.status))) },
        trailing = if (b.active) ({
            TextButton(onClick = onPaid, modifier = Modifier.testTag("bill_paid_${b.name}")) { Text("Paid") }
        }) else null,
        onClick = onOpen, onEdit = onEdit, onDelete = onDelete,
        extraMenu = listOf((if (b.active) "Pause" else "Resume") to onToggle),
    )
}

@Composable
private fun BillFormDialog(existing: Bill?, categories: List<String>, vm: BillsViewModel, onClose: () -> Unit) {
    val start = remember(existing?.id) { existing?.let { BillForm.inputOf(it) } ?: BillInput(nextDue = Dates.today()) }
    var name by rememberSaveable { mutableStateOf(start.name) }
    var amount by rememberSaveable { mutableStateOf(start.amount) }
    var category by rememberSaveable { mutableStateOf(start.category) }
    var cycle by rememberSaveable { mutableStateOf(start.cycle) }
    var customDays by rememberSaveable { mutableStateOf(start.customDays) }
    var nextDue by rememberSaveable { mutableStateOf(start.nextDue) }
    var method by rememberSaveable { mutableStateOf(start.method) }
    var autoPay by rememberSaveable { mutableStateOf(start.autoPay) }
    var notes by rememberSaveable { mutableStateOf(start.notes) }
    var remind by rememberSaveable { mutableStateOf(start.remind) }
    var remindDays by rememberSaveable { mutableStateOf(start.remindDays) }
    var errors by remember { mutableStateOf(BillFormErrors()) }

    FormDialog(
        title = if (existing == null) "New bill" else "Edit bill",
        onDismiss = onClose,
        onSave = {
            errors = vm.save(existing, BillInput(name, amount, category, cycle, customDays, nextDue, method, autoPay, notes, remind, remindDays))
            if (errors.ok) onClose()
        },
    ) {
        TextInput(name, { name = it }, "Name", error = errors.name, maxLength = BillMath.MAX_NAME, placeholder = "e.g. Electricity, Netflix, LIC premium")
        MoneyInput(amount, { amount = it }, error = errors.amount)
        DropdownInput("Repeats", Cycle.all, cycle, { cycle = it }, optionLabel = { Cycle.label(it) })
        if (cycle == Cycle.CUSTOM) NumberInput(customDays, { customDays = it }, "Every how many days", error = errors.customDays)
        DateInput("Next due date", nextDue, { nextDue = it }, error = errors.nextDue)
        TextInput(category, { category = it }, "Category", maxLength = BillMath.MAX_CATEGORY, placeholder = "e.g. Utilities, Entertainment")
        if (categories.isNotEmpty()) ChipRow(categories, categories.firstOrNull { it.equals(category.trim(), ignoreCase = true) }, { category = it })
        TextInput(method, { method = it }, "Paid with", maxLength = BillMath.MAX_METHOD, placeholder = "e.g. UPI, HDFC card. Do not type card numbers.")
        SwitchRow("Auto-pay", autoPay, { autoPay = it }, description = "The amount is taken automatically on the due date")
        SwitchRow("Remind me", remind, { remind = it })
        if (remind) NumberInput(remindDays, { remindDays = it }, "Days before due date", error = errors.remindDays)
        TextInput(notes, { notes = it }, "Notes", singleLine = false, maxLength = BillMath.MAX_NOTES)
        errors.general?.let { Text(it, color = AdColors.Bad, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("bill_form_error")) }
    }
}

@Composable
private fun PayDialog(bill: Bill, state: BillsUiState, vm: BillsViewModel, onClose: () -> Unit) {
    var amount by rememberSaveable { mutableStateOf(Money.editable(bill.amountMinor)) }
    var paidOn by rememberSaveable { mutableStateOf<Long?>(Dates.today()) }
    var addToFinance by rememberSaveable { mutableStateOf(false) }
    var accountId by rememberSaveable { mutableStateOf<String?>(null) }
    var errors by remember { mutableStateOf(PayErrors()) }

    FormDialog(
        title = "Mark paid",
        onDismiss = onClose,
        onSave = {
            errors = vm.markPaid(bill, amount, paidOn, addToFinance, accountId)
            if (errors.ok) onClose()
        },
        saveLabel = "Mark paid",
    ) {
        Text(
            "${bill.name}, due ${Dates.formatDate(bill.nextDue)}. The next due date becomes ${Dates.formatDate(BillMath.nextDue(bill))}.",
            color = AdColors.TextDim, style = MaterialTheme.typography.bodyMedium,
        )
        MoneyInput(amount, { amount = it }, label = "Amount paid", error = errors.amount)
        DateInput("Paid on", paidOn, { paidOn = it }, error = errors.date)
        if (state.accounts.isNotEmpty()) {
            SwitchRow("Also add to Finance", addToFinance, { addToFinance = it }, description = "Adds this payment as an expense")
            if (addToFinance) {
                DropdownInput(
                    "Account", state.accounts, state.accounts.firstOrNull { it.id == accountId }, { accountId = it.id },
                    error = errors.account, optionLabel = { it.name },
                )
            }
        }
    }
}

@Composable
private fun BillDetail(row: BillRow, state: BillsUiState, onClose: () -> Unit, onRemovePayment: (BillPayment) -> Unit) {
    val b = row.bill
    val history = remember(state.payments, b.id) {
        state.payments.filter { it.billId == b.id }.sortedWith(compareByDescending<BillPayment> { it.dueDate }.thenByDescending { it.paidOn })
    }
    FormDialog(title = b.name, onDismiss = onClose, onSave = onClose, saveLabel = "Close") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile("Amount", money(b.amountMinor), Modifier.weight(1f), sub = Cycle.describe(b.cycle, b.customDays))
            StatTile("Per year", money(BillMath.perYearMinor(b)), Modifier.weight(1f), sub = "${money(BillMath.perMonthMinor(b))} a month")
        }
        Text(dueText(b, row.status, state.today) + " (${Dates.formatDate(b.nextDue)})", style = MaterialTheme.typography.bodyLarge)
        val facts = listOf(
            if (b.category.isNotBlank()) "Category: ${b.category}" else "",
            if (b.method.isNotBlank()) "Paid with: ${b.method}" else "",
            if (b.autoPay) "Auto-pay is on" else "",
            when {
                b.remindDays < 0 -> "No reminder"
                b.remindDays == 0 -> "Reminder on the due date"
                else -> "Reminder ${b.remindDays} days before"
            },
        ).filter { it.isNotEmpty() }
        Text(facts.joinToString("\n"), color = AdColors.TextDim, style = MaterialTheme.typography.bodyMedium)
        if (b.notes.isNotBlank()) Text(b.notes, style = MaterialTheme.typography.bodyMedium)
        SectionHeader("Payment history")
        if (history.isEmpty()) Text("No payments recorded yet.", color = AdColors.TextDim, style = MaterialTheme.typography.bodyMedium)
        history.take(MAX_HISTORY_SHOWN).forEach { p ->
            Row(Modifier.fillMaxWidth().testTag("bill_payment_row"), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${money(p.amountMinor)} · paid ${Dates.formatDate(p.paidOn)}", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "For the bill due ${Dates.formatDate(p.dueDate)}" + (if (p.inFinance) " · in Finance" else ""),
                        color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall,
                    )
                }
                TextButton(onClick = { onRemovePayment(p) }, modifier = Modifier.testTag("bill_payment_remove")) { Text("Remove", color = AdColors.Bad) }
            }
        }
        if (history.size > MAX_HISTORY_SHOWN) {
            Text("Showing the latest $MAX_HISTORY_SHOWN of ${history.size} payments.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private const val MAX_HISTORY_SHOWN = 36
