package com.adone.app.feature.travel.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backpack
import androidx.compose.material.icons.filled.EventNote
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.adone.app.core.database.entity.ItineraryItem
import com.adone.app.core.database.entity.PackingItem
import com.adone.app.core.database.entity.Trip
import com.adone.app.core.database.entity.TripExpense
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DateInput
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.LabeledProgress
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.MoneyInput
import com.adone.app.core.ui.NumberInput
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.StatTile
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.TimeInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.money
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Money
import com.adone.app.feature.travel.data.TravelRepository
import com.adone.app.feature.travel.domain.TripLogic

private val TABS = listOf("Itinerary", "Packing", "Expenses")
private const val TAB_ITINERARY = 0
private const val TAB_PACKING = 1
private const val TAB_EXPENSES = 2

@Composable
fun TripDetailScreen(tripId: String, onBack: () -> Unit) {
    val vm = adViewModel(key = "trip_$tripId") { TripDetailViewModel(TravelRepository(it), tripId) }
    val state by vm.state.collectState()

    var tab by rememberSaveable { mutableIntStateOf(TAB_ITINERARY) }
    var creatingTab by rememberSaveable { mutableStateOf<Int?>(null) }
    var editItineraryId by rememberSaveable { mutableStateOf<String?>(null) }
    var editPackingId by rememberSaveable { mutableStateOf<String?>(null) }
    var editExpenseId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteItineraryId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletePackingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteExpenseId by rememberSaveable { mutableStateOf<String?>(null) }

    val trip = state.trip
    ScreenScaffold(
        title = trip?.name ?: "Trip",
        onBack = onBack,
        fab = if (trip == null) null else ({
            when (tab) {
                TAB_ITINERARY -> AddFab("Add plan") { creatingTab = TAB_ITINERARY }
                TAB_PACKING -> AddFab("Add item") { creatingTab = TAB_PACKING }
                else -> AddFab("Add expense") { creatingTab = TAB_EXPENSES }
            }
        }),
    ) { padding ->
        when {
            state.loading -> CenterMessage("Loading…")
            trip == null -> CenterMessage("This trip no longer exists.")
            else -> Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
                TripTabs(tab) { tab = it }
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp)) {
                    item(key = "trip_header") { TripHeader(trip, state) }
                    when (tab) {
                        TAB_ITINERARY -> itineraryTab(state, onEdit = { editItineraryId = it }, onDelete = { deleteItineraryId = it })
                        TAB_PACKING -> packingTab(state, onToggle = vm::setPacked, onEdit = { editPackingId = it }, onDelete = { deletePackingId = it })
                        else -> expensesTab(state, onEdit = { editExpenseId = it }, onDelete = { deleteExpenseId = it })
                    }
                }
            }
        }
    }

    if (trip != null) {
        when (creatingTab) {
            TAB_ITINERARY -> ItineraryForm(null, trip, vm, onClose = { creatingTab = null })
            TAB_PACKING -> PackingForm(null, vm, onClose = { creatingTab = null })
            TAB_EXPENSES -> ExpenseForm(null, trip, state, vm, onClose = { creatingTab = null })
            else -> Unit
        }
        state.itinerary.firstOrNull { it.id == editItineraryId }?.let { ItineraryForm(it, trip, vm, onClose = { editItineraryId = null }) }
        state.packing.firstOrNull { it.id == editPackingId }?.let { PackingForm(it, vm, onClose = { editPackingId = null }) }
        state.expenses.firstOrNull { it.id == editExpenseId }?.let { ExpenseForm(it, trip, state, vm, onClose = { editExpenseId = null }) }
    }

    state.itinerary.firstOrNull { it.id == deleteItineraryId }?.let { item ->
        ConfirmDialog(
            title = "Delete plan?",
            text = "\"${item.title}\" on ${Dates.formatDay(item.date)} will be removed from the itinerary.",
            onConfirm = { vm.deleteItinerary(item.id); deleteItineraryId = null },
            onDismiss = { deleteItineraryId = null },
        )
    }
    state.packing.firstOrNull { it.id == deletePackingId }?.let { item ->
        ConfirmDialog(
            title = "Delete item?",
            text = "\"${item.name}\" will be removed from the packing list.",
            onConfirm = { vm.deletePacking(item.id); deletePackingId = null },
            onDismiss = { deletePackingId = null },
        )
    }
    state.expenses.firstOrNull { it.id == deleteExpenseId }?.let { e ->
        val inFinance = state.posted.containsKey(e.id)
        ConfirmDialog(
            title = "Delete expense?",
            text = "The ${e.category.lowercase()} expense of ${money(e.amountMinor)} will be deleted." +
                if (inFinance) " Its transaction in Finance is deleted too." else "",
            onConfirm = { vm.deleteExpense(e); deleteExpenseId = null },
            onDismiss = { deleteExpenseId = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TripTabs(selected: Int, onSelect: (Int) -> Unit) {
    PrimaryTabRow(selectedTabIndex = selected, containerColor = AdColors.Black, contentColor = AdColors.Blue) {
        TABS.forEachIndexed { i, label ->
            Tab(
                selected = i == selected, onClick = { onSelect(i) }, text = { Text(label) },
                selectedContentColor = AdColors.Blue, unselectedContentColor = AdColors.TextDim,
                modifier = Modifier.testTag("tab_$label"),
            )
        }
    }
}

@Composable
private fun TripHeader(trip: Trip, state: TripDetailUiState) {
    AdCard {
        if (trip.destination.isNotBlank()) Text(trip.destination, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            if (trip.startDate == trip.endDate) Dates.formatDay(trip.startDate) else "${Dates.formatDay(trip.startDate)} – ${Dates.formatDay(trip.endDate)}",
            style = MaterialTheme.typography.bodyMedium,
        )
        state.status?.let { Text(TripLogic.statusText(it), style = MaterialTheme.typography.bodyMedium, color = AdColors.BlueSoft) }
        if (trip.notes.isNotBlank()) Text(trip.notes, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
    }
}

// ── Itinerary ──

private fun LazyListScope.itineraryTab(state: TripDetailUiState, onEdit: (String) -> Unit, onDelete: (String) -> Unit) {
    if (state.itinerary.isEmpty()) {
        item(key = "empty") { EmptyState(Icons.Filled.EventNote, "Nothing planned yet", "Add flights, stays and activities to build the day-by-day plan.") }
        return
    }
    val trip = state.trip
    state.itinerary.groupBy { it.date }.toSortedMap().forEach { (day, list) ->
        item(key = "day_$day") {
            val dayNo = if (trip != null && TripLogic.inRange(day, trip.startDate, trip.endDate)) "Day ${day - trip.startDate + 1} · " else ""
            SectionHeader("$dayNo${Dates.formatDay(day)}")
        }
        items(list, key = { it.id }) { item ->
            val details = listOfNotNull(
                item.kind,
                item.location.takeIf { it.isNotBlank() },
                item.confirmation.takeIf { it.isNotBlank() }?.let { "Ref $it" },
                item.note.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            val outside = trip != null && !TripLogic.inRange(item.date, trip.startDate, trip.endDate)
            ListRow(
                title = (item.minuteOfDay?.let { Dates.formatTime(it) + "  " } ?: "") + item.title,
                subtitle = if (outside) "$details · Outside the trip dates" else details,
                onClick = { onEdit(item.id) }, onEdit = { onEdit(item.id) }, onDelete = { onDelete(item.id) },
            )
        }
    }
}

@Composable
private fun ItineraryForm(existing: ItineraryItem?, trip: Trip, vm: TripDetailViewModel, onClose: () -> Unit) {
    val today = Dates.today()
    val defaultDate = if (TripLogic.inRange(today, trip.startDate, trip.endDate)) today else trip.startDate
    var title by rememberSaveable { mutableStateOf(existing?.title ?: "") }
    var date by rememberSaveable { mutableStateOf<Long?>(existing?.date ?: defaultDate) }
    var minute by rememberSaveable { mutableStateOf(existing?.minuteOfDay) }
    var kind by rememberSaveable { mutableStateOf(existing?.kind ?: "Activity") }
    var location by rememberSaveable { mutableStateOf(existing?.location ?: "") }
    var confirmation by rememberSaveable { mutableStateOf(existing?.confirmation ?: "") }
    var note by rememberSaveable { mutableStateOf(existing?.note ?: "") }
    var errors by remember { mutableStateOf(ItineraryFormErrors()) }

    FormDialog(
        title = if (existing == null) "Add plan" else "Edit plan",
        onDismiss = onClose,
        onSave = {
            errors = vm.saveItinerary(existing, title, date, minute, kind, location, confirmation, note)
            if (errors.ok) onClose()
        },
    ) {
        TextInput(title, { title = it }, "Title", error = errors.title, maxLength = 80)
        DropdownInput("Kind", ITINERARY_KINDS, kind, { kind = it }, error = errors.kind)
        DateInput("Date", date, { date = it }, error = errors.date)
        TimeInput("Time (optional)", minute, { minute = it }, allowClear = true)
        TextInput(location, { location = it }, "Location", error = errors.location, maxLength = 120)
        TextInput(confirmation, { confirmation = it }, "Confirmation number", error = errors.confirmation, maxLength = 60)
        TextInput(note, { note = it }, "Note", error = errors.note, singleLine = false, maxLength = 500)
    }
}

// ── Packing ──

private fun LazyListScope.packingTab(
    state: TripDetailUiState, onToggle: (PackingItem, Boolean) -> Unit, onEdit: (String) -> Unit, onDelete: (String) -> Unit,
) {
    if (state.packing.isEmpty()) {
        item(key = "empty") { EmptyState(Icons.Filled.Backpack, "Packing list is empty", "Add what you need to bring and tick items off as you pack.") }
        return
    }
    item(key = "progress") {
        val p = state.packingProgress
        LabeledProgress(
            label = if (p.complete) "Everything is packed" else "Packed",
            progress = p.fraction,
            trailing = "${p.packed} of ${p.total} items",
        )
    }
    items(state.packing, key = { it.id }) { item ->
        ListRow(
            title = item.name,
            subtitle = (if (item.quantity > 1) "Quantity ${item.quantity} · " else "") + if (item.packed) "Packed" else "Not packed",
            onClick = { onToggle(item, !item.packed) }, onEdit = { onEdit(item.id) }, onDelete = { onDelete(item.id) },
            leading = {
                Checkbox(
                    checked = item.packed, onCheckedChange = { onToggle(item, it) },
                    modifier = Modifier.testTag("packed_${item.name}").semantics {
                        contentDescription = if (item.packed) "Mark ${item.name} as not packed" else "Mark ${item.name} as packed"
                    },
                )
            },
        )
    }
}

@Composable
private fun PackingForm(existing: PackingItem?, vm: TripDetailViewModel, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(existing?.name ?: "") }
    var quantity by rememberSaveable { mutableStateOf((existing?.quantity ?: 1).toString()) }
    var errors by remember { mutableStateOf(PackingFormErrors()) }

    FormDialog(
        title = if (existing == null) "Add item" else "Edit item",
        onDismiss = onClose,
        onSave = {
            errors = vm.savePacking(existing, name, quantity)
            if (errors.ok) onClose()
        },
    ) {
        TextInput(name, { name = it }, "Item", error = errors.name, maxLength = 60)
        NumberInput(quantity, { quantity = it }, "Quantity", error = errors.quantity)
    }
}

// ── Expenses ──

private fun LazyListScope.expensesTab(state: TripDetailUiState, onEdit: (String) -> Unit, onDelete: (String) -> Unit) {
    item(key = "totals") {
        val b = state.budget
        Column(Modifier.padding(top = 8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile("Spent", money(b.spentMinor), Modifier.weight(1f), sub = "${state.expenses.size} expense${if (state.expenses.size == 1) "" else "s"}")
                if (b.hasBudget) {
                    StatTile(
                        if (b.over) "Over budget by" else "Budget left",
                        money(if (b.over) -b.remainingMinor else b.remainingMinor), Modifier.weight(1f),
                        sub = "Budget ${money(b.budgetMinor)}",
                        valueColor = if (b.over) AdColors.Bad else AdColors.Text,
                    )
                } else {
                    StatTile("Budget", "Not set", Modifier.weight(1f), sub = "Edit the trip to add one")
                }
            }
            if (b.hasBudget) {
                LabeledProgress(
                    label = if (b.over) "Over budget" else "Within budget",
                    progress = b.fraction, trailing = "${money(b.spentMinor)} of ${money(b.budgetMinor)}", over = b.over,
                )
            }
        }
    }
    if (state.expenses.isEmpty()) {
        item(key = "empty") { EmptyState(Icons.Filled.Payments, "No expenses yet", "Record what you spend on this trip to compare it with the budget.") }
        return
    }
    items(state.expenses, key = { it.id }) { e ->
        val account = state.posted[e.id]?.let { tx -> state.accounts.firstOrNull { it.id == tx.accountId }?.name }
        val subtitle = listOfNotNull(
            Dates.formatShort(e.date),
            e.note.takeIf { it.isNotBlank() },
            if (state.posted.containsKey(e.id)) "In Finance" + (account?.let { " ($it)" } ?: "") else null,
        ).joinToString(" · ")
        ListRow(
            title = e.category, subtitle = subtitle,
            onClick = { onEdit(e.id) }, onEdit = { onEdit(e.id) }, onDelete = { onDelete(e.id) },
            trailing = { Text(money(e.amountMinor), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold) },
        )
    }
}

@Composable
private fun ExpenseForm(existing: TripExpense?, trip: Trip, state: TripDetailUiState, vm: TripDetailViewModel, onClose: () -> Unit) {
    val today = Dates.today()
    val defaultDate = if (TripLogic.inRange(today, trip.startDate, trip.endDate)) today else minOf(today, trip.startDate)
    val postedTx = existing?.let { state.posted[it.id] }
    // Archived accounts are offered only when this expense is already posted to one.
    val accounts = state.accounts.filter { !it.archived || it.id == postedTx?.accountId }
    var date by rememberSaveable { mutableStateOf<Long?>(existing?.date ?: defaultDate) }
    var amount by rememberSaveable { mutableStateOf(existing?.let { Money.editable(it.amountMinor) } ?: "") }
    var category by rememberSaveable { mutableStateOf(existing?.category?.takeIf { it in EXPENSE_CATEGORIES } ?: "Other") }
    var note by rememberSaveable { mutableStateOf(existing?.note ?: "") }
    var addToFinance by rememberSaveable { mutableStateOf(postedTx != null) }
    var accountId by rememberSaveable { mutableStateOf(postedTx?.accountId ?: accounts.singleOrNull()?.id) }
    var errors by remember { mutableStateOf(ExpenseFormErrors()) }

    FormDialog(
        title = if (existing == null) "Add expense" else "Edit expense",
        onDismiss = onClose,
        onSave = {
            errors = vm.saveExpense(existing, date, amount, category, note, addToFinance, accountId)
            if (errors.ok) onClose()
        },
    ) {
        MoneyInput(amount, { amount = it }, error = errors.amount)
        DropdownInput("Category", EXPENSE_CATEGORIES, category, { category = it }, error = errors.category)
        DateInput("Date", date, { date = it }, error = errors.date)
        TextInput(note, { note = it }, "Note", error = errors.note, maxLength = 200)
        if (accounts.isEmpty()) {
            Text(
                "To also record this in Finance, add an account in the Finance module first.",
                style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
            )
        } else {
            SwitchRow(
                "Add to Finance", addToFinance, { addToFinance = it },
                description = if (postedTx != null) "Turning this off deletes the Finance transaction." else "Also records an expense transaction in the chosen account.",
            )
            if (addToFinance) {
                DropdownInput(
                    "Paid from account", accounts, accounts.firstOrNull { it.id == accountId }, { accountId = it.id },
                    error = errors.account, optionLabel = { it.name },
                )
            }
        }
    }
}
