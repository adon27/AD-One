package com.adone.app.feature.travel.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Flight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.adone.app.core.database.entity.Trip
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DateInput
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.MoneyInput
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.money
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Money
import com.adone.app.feature.travel.data.TravelRepository
import com.adone.app.feature.travel.domain.TripLogic

@Composable
fun TravelScreen(onBack: () -> Unit, onOpenTrip: (String) -> Unit) {
    val vm = adViewModel { TravelViewModel(TravelRepository(it)) }
    val state by vm.state.collectState()

    var showCreate by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }

    ScreenScaffold(
        title = "Travel",
        onBack = onBack,
        fab = { AddFab("New trip") { showCreate = true } },
    ) { padding ->
        when {
            state.loading -> CenterMessage("Loading…")
            state.all.isEmpty() -> EmptyState(Icons.Filled.Flight, "No trips yet", "Plan a trip to keep its itinerary, packing list and expenses together.", Modifier.padding(padding))
            else -> LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 96.dp),
            ) {
                if (state.current.isNotEmpty()) item(key = "h_current") { SectionHeader("Upcoming and ongoing") }
                items(state.current, key = { it.trip.id }) { row ->
                    TripListRow(row, onOpen = { onOpenTrip(row.trip.id) }, onEdit = { editingId = row.trip.id }, onDelete = { deletingId = row.trip.id })
                }
                if (state.past.isNotEmpty()) item(key = "h_past") { SectionHeader("Past") }
                items(state.past, key = { it.trip.id }) { row ->
                    TripListRow(row, onOpen = { onOpenTrip(row.trip.id) }, onEdit = { editingId = row.trip.id }, onDelete = { deletingId = row.trip.id })
                }
            }
        }
    }

    if (showCreate) TripForm(null, vm, onClose = { showCreate = false })
    state.all.firstOrNull { it.trip.id == editingId }?.let { TripForm(it.trip, vm, onClose = { editingId = null }) }
    state.all.firstOrNull { it.trip.id == deletingId }?.let { row ->
        ConfirmDialog(
            title = "Delete trip?",
            text = "\"${row.trip.name}\" will be deleted with its itinerary, packing list and expenses. Expenses that were added to Finance are removed from Finance too.",
            onConfirm = { vm.delete(row.trip); deletingId = null },
            onDismiss = { deletingId = null },
        )
    }
}

@Composable
private fun TripListRow(row: TripRow, onOpen: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    val t = row.trip
    val dates = if (t.startDate == t.endDate) Dates.formatDate(t.startDate) else "${Dates.formatShort(t.startDate)} – ${Dates.formatDate(t.endDate)}"
    val spend = when {
        t.budgetMinor > 0 -> " · ${money(row.spentMinor)} of ${money(t.budgetMinor)}"
        row.spentMinor > 0 -> " · ${money(row.spentMinor)} spent"
        else -> ""
    }
    ListRow(
        title = if (t.destination.isBlank()) t.name else "${t.name} · ${t.destination}",
        subtitle = "${TripLogic.statusText(row.status)}$spend\n$dates",
        onClick = onOpen, onEdit = onEdit, onDelete = onDelete,
    )
}

@Composable
internal fun TripForm(existing: Trip?, vm: TravelViewModel, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(existing?.name ?: "") }
    var destination by rememberSaveable { mutableStateOf(existing?.destination ?: "") }
    var start by rememberSaveable { mutableStateOf<Long?>(existing?.startDate ?: Dates.today()) }
    var end by rememberSaveable { mutableStateOf<Long?>(existing?.endDate ?: Dates.today()) }
    var budget by rememberSaveable { mutableStateOf(existing?.let { Money.editable(it.budgetMinor) } ?: "") }
    var notes by rememberSaveable { mutableStateOf(existing?.notes ?: "") }
    var errors by remember { mutableStateOf(TripFormErrors()) }

    FormDialog(
        title = if (existing == null) "New trip" else "Edit trip",
        onDismiss = onClose,
        onSave = {
            errors = vm.save(existing, name, destination, start, end, budget, notes)
            if (errors.ok) onClose()
        },
    ) {
        TextInput(name, { name = it }, "Trip name", error = errors.name, maxLength = 60)
        TextInput(destination, { destination = it }, "Destination", error = errors.destination, maxLength = 80)
        DateInput("Start date", start, { picked ->
            // Keep the range valid while the user is still choosing: push the end date along with the start.
            val oldStart = start
            start = picked
            val e = end
            if (picked != null && (e == null || e < picked || e == oldStart)) end = picked
        }, error = errors.start)
        DateInput("End date", end, { end = it }, error = errors.end)
        MoneyInput(budget, { budget = it }, label = "Budget (optional)", error = errors.budget)
        TextInput(notes, { notes = it }, "Notes", error = errors.notes, singleLine = false, minLines = 2, maxLength = 1000)
    }
}
