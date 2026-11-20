package com.adone.app.feature.vehicle.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.LocalGasStation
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.adone.app.core.database.entity.FuelLog
import com.adone.app.core.database.entity.ServiceRecord
import com.adone.app.core.database.entity.VehicleDoc
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DateInput
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.MoneyInput
import com.adone.app.core.ui.NumberInput
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.StatTile
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.money
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Money
import com.adone.app.feature.vehicle.data.VehicleRepository
import com.adone.app.feature.vehicle.domain.DocRules
import com.adone.app.feature.vehicle.domain.DocState
import java.math.BigDecimal
import java.util.Locale

private val TABS = listOf("Fuel", "Service", "Documents")
private const val TAB_FUEL = 0
private const val TAB_SERVICE = 1
private const val TAB_DOCS = 2

/** "12,345" or "12,345.6" — for display. */
private fun num(value: Double, decimals: Int = 1): String {
    val text = String.format(Locale.US, "%,.${decimals}f", value)
    return if (decimals > 0 && text.endsWith("." + "0".repeat(decimals))) text.dropLast(decimals + 1) else text
}

/** Plain digits for pre-filling a number field. */
private fun editable(value: Double): String = BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()

@Composable
fun VehicleDetailScreen(vehicleId: String, onBack: () -> Unit) {
    val vm = adViewModel(key = "vehicle_$vehicleId") { VehicleDetailViewModel(VehicleRepository(it), vehicleId) }
    val state by vm.state.collectState()

    var tab by rememberSaveable { mutableIntStateOf(TAB_FUEL) }
    var creatingTab by rememberSaveable { mutableStateOf<Int?>(null) }
    var editFuelId by rememberSaveable { mutableStateOf<String?>(null) }
    var editServiceId by rememberSaveable { mutableStateOf<String?>(null) }
    var editDocId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteFuelId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteServiceId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteDocId by rememberSaveable { mutableStateOf<String?>(null) }

    val vehicle = state.vehicle
    ScreenScaffold(
        title = vehicle?.name ?: "Vehicle",
        onBack = onBack,
        fab = if (vehicle == null) null else ({
            when (tab) {
                TAB_FUEL -> AddFab("Add fuel") { creatingTab = TAB_FUEL }
                TAB_SERVICE -> AddFab("Add service") { creatingTab = TAB_SERVICE }
                else -> AddFab("Add document") { creatingTab = TAB_DOCS }
            }
        }),
    ) { padding ->
        when {
            state.loading -> CenterMessage("Loading…")
            vehicle == null -> CenterMessage("This vehicle no longer exists.")
            else -> Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
                VehicleTabs(tab) { tab = it }
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp)) {
                    item(key = "vehicle_header") {
                        Text(vehicleSummary(vehicle), style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim, modifier = Modifier.padding(vertical = 8.dp))
                    }
                    when (tab) {
                        TAB_FUEL -> fuelTab(state, onEdit = { editFuelId = it }, onDelete = { deleteFuelId = it })
                        TAB_SERVICE -> serviceTab(state, onEdit = { editServiceId = it }, onDelete = { deleteServiceId = it })
                        else -> docsTab(state, onEdit = { editDocId = it }, onDelete = { deleteDocId = it })
                    }
                }
            }
        }
    }

    if (vehicle != null) {
        when (creatingTab) {
            TAB_FUEL -> FuelForm(null, state, vm, onClose = { creatingTab = null })
            TAB_SERVICE -> ServiceForm(null, state, vm, onClose = { creatingTab = null })
            TAB_DOCS -> DocForm(null, state, vm, onClose = { creatingTab = null })
            else -> Unit
        }
        state.fuelLogs.firstOrNull { it.id == editFuelId }?.let { FuelForm(it, state, vm, onClose = { editFuelId = null }) }
        state.services.firstOrNull { it.id == editServiceId }?.let { ServiceForm(it, state, vm, onClose = { editServiceId = null }) }
        state.docs.firstOrNull { it.doc.id == editDocId }?.let { DocForm(it.doc, state, vm, onClose = { editDocId = null }) }
    }

    state.fuelLogs.firstOrNull { it.id == deleteFuelId }?.let { log ->
        ConfirmDialog(
            title = "Delete fuel log?",
            text = "The fill of ${num(log.quantity, 2)} ${state.unit} on ${Dates.formatDate(log.date)} will be deleted. Fuel economy is recalculated.",
            onConfirm = { vm.deleteFuel(log.id); deleteFuelId = null },
            onDismiss = { deleteFuelId = null },
        )
    }
    state.services.firstOrNull { it.id == deleteServiceId }?.let { record ->
        ConfirmDialog(
            title = "Delete service record?",
            text = "\"${record.kind}\" on ${Dates.formatDate(record.date)} will be deleted" +
                if (record.nextDueDate != null) " and its next-due reminder cancelled." else ".",
            onConfirm = { vm.deleteService(record.id); deleteServiceId = null },
            onDismiss = { deleteServiceId = null },
        )
    }
    state.docs.firstOrNull { it.doc.id == deleteDocId }?.let { row ->
        ConfirmDialog(
            title = "Delete document?",
            text = "The ${row.doc.kind.lowercase()} document will be deleted and its expiry reminder cancelled.",
            onConfirm = { vm.deleteDoc(row.doc.id); deleteDocId = null },
            onDismiss = { deleteDocId = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VehicleTabs(selected: Int, onSelect: (Int) -> Unit) {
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

// ── Fuel ──

private fun LazyListScope.fuelTab(state: VehicleDetailUiState, onEdit: (String) -> Unit, onDelete: (String) -> Unit) {
    if (state.fuelLogs.isEmpty()) {
        item(key = "empty") { EmptyState(Icons.Filled.LocalGasStation, "No fuel logs yet", "Log each fill with the odometer reading to see fuel economy and running cost.") }
        return
    }
    val s = state.fuelStats
    item(key = "stats") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile(
                    "Fuel economy", s.kmPerUnit?.let { "${num(it, 2)} km/${state.unit}" } ?: "Not enough data", Modifier.weight(1f),
                    sub = if (s.kmPerUnit == null) "Needs two full-tank fills" else "Between full-tank fills",
                )
                StatTile(
                    "Cost per km", s.costPerKmMinor?.let { money(it) } ?: "Not enough data", Modifier.weight(1f),
                    sub = if (s.costPerKmMinor == null) "Needs two fills" else "Fuel only",
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile("Total fuel spend", money(s.totalSpendMinor), Modifier.weight(1f), sub = "${s.fillCount} fill${if (s.fillCount == 1) "" else "s"}")
                StatTile("Distance tracked", "${num(s.totalDistanceKm)} km", Modifier.weight(1f))
            }
        }
    }
    if (state.odometerWarnings.isNotEmpty()) {
        item(key = "odo_warning") {
            AdCard(Modifier.padding(top = 8.dp)) {
                Text("Check odometer readings", style = MaterialTheme.typography.titleSmall, color = AdColors.Warn, fontWeight = FontWeight.SemiBold)
                val n = state.odometerWarnings.size
                Text(
                    "$n ${if (n == 1) "entry has a reading" else "entries have readings"} lower than an earlier fill. " +
                        "The marked entries below may contain a typo, which makes the statistics unreliable.",
                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                )
            }
        }
    }
    items(state.fuelLogs, key = { it.id }) { log ->
        val flagged = log.id in state.odometerWarnings
        ListRow(
            title = "${Dates.formatDate(log.date)} · ${num(log.quantity, 2)} ${state.unit}",
            subtitle = (if (flagged) "Warning: odometer lower than an earlier entry\n" else "") +
                "${num(log.odometerKm)} km · ${if (log.fullTank) "Full tank" else "Partial fill"}",
            onClick = { onEdit(log.id) }, onEdit = { onEdit(log.id) }, onDelete = { onDelete(log.id) },
            trailing = { Text(money(log.costMinor), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold) },
        )
    }
}

@Composable
private fun FuelForm(existing: FuelLog?, state: VehicleDetailUiState, vm: VehicleDetailViewModel, onClose: () -> Unit) {
    var date by rememberSaveable { mutableStateOf<Long?>(existing?.date ?: state.today) }
    var odometer by rememberSaveable { mutableStateOf(existing?.let { editable(it.odometerKm) } ?: "") }
    var quantity by rememberSaveable { mutableStateOf(existing?.let { editable(it.quantity) } ?: "") }
    var cost by rememberSaveable { mutableStateOf(existing?.let { Money.editable(it.costMinor).ifEmpty { "0" } } ?: "") }
    var fullTank by rememberSaveable { mutableStateOf(existing?.fullTank ?: true) }
    var errors by remember { mutableStateOf(FuelFormErrors()) }
    val hint = vm.odometerHint(existing, date, odometer)

    FormDialog(
        title = if (existing == null) "Add fuel" else "Edit fuel log",
        onDismiss = onClose,
        onSave = {
            errors = vm.saveFuel(existing, date, odometer, quantity, cost, fullTank)
            if (errors.ok) onClose()
        },
    ) {
        DateInput("Date", date, { date = it }, error = errors.date)
        NumberInput(odometer, { odometer = it }, "Odometer (km)", error = errors.odometer, decimal = true)
        if (hint != null && errors.odometer == null) Text("Warning: $hint", style = MaterialTheme.typography.bodySmall, color = AdColors.Warn)
        NumberInput(quantity, { quantity = it }, "Quantity (${state.unit})", error = errors.quantity, decimal = true)
        MoneyInput(cost, { cost = it }, label = "Total cost", error = errors.cost)
        SwitchRow("Full tank", fullTank, { fullTank = it }, description = "Fuel economy is measured between full-tank fills. Turn off for a partial fill.")
    }
}

// ── Service ──

private fun LazyListScope.serviceTab(state: VehicleDetailUiState, onEdit: (String) -> Unit, onDelete: (String) -> Unit) {
    if (state.services.isEmpty()) {
        item(key = "empty") { EmptyState(Icons.Filled.Build, "No service records yet", "Record services and repairs, and set the next due date to get a reminder.") }
        return
    }
    item(key = "stats") {
        StatTile(
            "Total service spend", money(state.serviceSpendMinor), Modifier.fillMaxWidth(),
            sub = "${state.services.size} record${if (state.services.size == 1) "" else "s"}",
        )
    }
    items(state.services, key = { it.id }) { r ->
        val due = r.nextDueDate
        // The due line comes first so a long note can never push it out of the two-line subtitle.
        val subtitle = when {
            due == null -> ""
            due < state.today -> "Next service was due ${Dates.formatDate(due)} (overdue)\n"
            else -> "Next due ${Dates.formatDate(due)}\n"
        } + listOfNotNull(
            Dates.formatDate(r.date),
            r.odometerKm?.let { "${num(it)} km" },
            r.note.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
        ListRow(
            title = r.kind, subtitle = subtitle,
            onClick = { onEdit(r.id) }, onEdit = { onEdit(r.id) }, onDelete = { onDelete(r.id) },
            trailing = { Text(money(r.costMinor), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold) },
        )
    }
}

@Composable
private fun ServiceForm(existing: ServiceRecord?, state: VehicleDetailUiState, vm: VehicleDetailViewModel, onClose: () -> Unit) {
    var date by rememberSaveable { mutableStateOf<Long?>(existing?.date ?: state.today) }
    var kind by rememberSaveable { mutableStateOf(existing?.kind ?: "") }
    var odometer by rememberSaveable { mutableStateOf(existing?.odometerKm?.let { editable(it) } ?: "") }
    var cost by rememberSaveable { mutableStateOf(existing?.let { Money.editable(it.costMinor) } ?: "") }
    var note by rememberSaveable { mutableStateOf(existing?.note ?: "") }
    var nextDue by rememberSaveable { mutableStateOf(existing?.nextDueDate) }
    var errors by remember { mutableStateOf(ServiceFormErrors()) }

    FormDialog(
        title = if (existing == null) "Add service" else "Edit service",
        onDismiss = onClose,
        onSave = {
            errors = vm.saveService(existing, date, kind, odometer, cost, note, nextDue)
            if (errors.ok) onClose()
        },
    ) {
        TextInput(kind, { kind = it }, "Service type", error = errors.kind, placeholder = "e.g. Oil change", maxLength = 60)
        DateInput("Date", date, { date = it }, error = errors.date)
        NumberInput(odometer, { odometer = it }, "Odometer (km, optional)", error = errors.odometer, decimal = true)
        MoneyInput(cost, { cost = it }, label = "Cost", error = errors.cost)
        TextInput(note, { note = it }, "Note", error = errors.note, singleLine = false, maxLength = 500)
        DateInput("Next due date (optional)", nextDue, { nextDue = it }, error = errors.nextDue, allowClear = true)
        Text("You get a reminder at 9:00 on the next due date.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
    }
}

// ── Documents ──

private fun LazyListScope.docsTab(state: VehicleDetailUiState, onEdit: (String) -> Unit, onDelete: (String) -> Unit) {
    if (state.docs.isEmpty()) {
        item(key = "empty") { EmptyState(Icons.Filled.Description, "No documents yet", "Add insurance, pollution and registration papers to be reminded before they expire.") }
        return
    }
    items(state.docs, key = { it.doc.id }) { row ->
        val d = row.doc
        ListRow(
            title = if (d.number.isBlank()) d.kind else "${d.kind} · ${d.number}",
            subtitle = "${DocRules.statusText(row.status)}\nExpires ${Dates.formatDate(d.expiryDate)} · reminder ${d.remindDaysBefore} day${if (d.remindDaysBefore == 1) "" else "s"} before",
            onClick = { onEdit(d.id) }, onEdit = { onEdit(d.id) }, onDelete = { onDelete(d.id) },
            trailing = {
                // The label states the status; colour only reinforces it.
                Text(
                    when (row.status.state) { DocState.EXPIRED -> "Expired"; DocState.EXPIRING_SOON -> "Expiring soon"; DocState.VALID -> "Valid" },
                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                    color = when (row.status.state) { DocState.EXPIRED -> AdColors.Bad; DocState.EXPIRING_SOON -> AdColors.Warn; DocState.VALID -> AdColors.Good },
                )
            },
        )
    }
}

@Composable
private fun DocForm(existing: VehicleDoc?, state: VehicleDetailUiState, vm: VehicleDetailViewModel, onClose: () -> Unit) {
    var kind by rememberSaveable { mutableStateOf(existing?.kind?.takeIf { it in DOC_KINDS } ?: "Insurance") }
    var number by rememberSaveable { mutableStateOf(existing?.number ?: "") }
    var expiry by rememberSaveable { mutableStateOf(existing?.expiryDate) }
    var remindDays by rememberSaveable { mutableStateOf((existing?.remindDaysBefore ?: 15).toString()) }
    var errors by remember { mutableStateOf(DocFormErrors()) }

    FormDialog(
        title = if (existing == null) "Add document" else "Edit document",
        onDismiss = onClose,
        onSave = {
            errors = vm.saveDoc(existing, kind, number, expiry, remindDays)
            if (errors.ok) onClose()
        },
    ) {
        DropdownInput("Document type", DOC_KINDS, kind, { kind = it }, error = errors.kind)
        TextInput(number, { number = it }, "Document number", error = errors.number, maxLength = 40)
        DateInput("Expiry date", expiry, { expiry = it }, error = errors.expiry)
        NumberInput(remindDays, { if (it.length <= 3) remindDays = it }, "Remind days before", error = errors.remindDays)
        val e = expiry
        val days = remindDays.trim().toIntOrNull()
        if (e != null && days != null && days in 0..DocRules.MAX_REMIND_DAYS) {
            val day = DocRules.reminderDay(e, days)
            Text(
                if (day < state.today) "The reminder date (${Dates.formatDate(day)}) has already passed, so no reminder will be set."
                else "You get a reminder at 9:00 on ${Dates.formatDate(day)}.",
                style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
            )
        }
    }
}
