package com.adone.app.feature.vehicle.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.adone.app.core.database.entity.Vehicle
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.NumberInput
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.feature.vehicle.data.VehicleRepository

internal fun vehicleSummary(v: Vehicle): String =
    listOfNotNull(
        listOf(v.make, v.model).filter { it.isNotBlank() }.joinToString(" ").takeIf { it.isNotBlank() },
        v.year?.toString(),
        v.plate.takeIf { it.isNotBlank() },
        v.fuelType,
    ).joinToString(" · ")

@Composable
fun VehicleScreen(onBack: () -> Unit, onOpenVehicle: (String) -> Unit) {
    val vm = adViewModel { VehicleViewModel(VehicleRepository(it)) }
    val state by vm.state.collectState()

    var showCreate by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }

    ScreenScaffold(
        title = "Vehicles",
        onBack = onBack,
        fab = { AddFab("New vehicle") { showCreate = true } },
    ) { padding ->
        when {
            state.loading -> CenterMessage("Loading…")
            state.rows.isEmpty() -> EmptyState(Icons.Filled.DirectionsCar, "No vehicles yet", "Add a vehicle to track its fuel, service history and documents.", Modifier.padding(padding))
            else -> LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 96.dp),
            ) {
                items(state.rows, key = { it.vehicle.id }) { row ->
                    val alerts = listOfNotNull(
                        if (row.expiredDocs > 0) "${row.expiredDocs} document${if (row.expiredDocs == 1) "" else "s"} expired" else null,
                        if (row.expiringDocs > 0) "${row.expiringDocs} expiring soon" else null,
                    ).joinToString(" · ")
                    ListRow(
                        title = row.vehicle.name,
                        subtitle = (if (alerts.isEmpty()) "" else "$alerts\n") + vehicleSummary(row.vehicle),
                        onClick = { onOpenVehicle(row.vehicle.id) },
                        onEdit = { editingId = row.vehicle.id },
                        onDelete = { deletingId = row.vehicle.id },
                    )
                }
            }
        }
    }

    if (showCreate) VehicleForm(null, vm, onClose = { showCreate = false })
    state.rows.firstOrNull { it.vehicle.id == editingId }?.let { VehicleForm(it.vehicle, vm, onClose = { editingId = null }) }
    state.rows.firstOrNull { it.vehicle.id == deletingId }?.let { row ->
        ConfirmDialog(
            title = "Delete vehicle?",
            text = "\"${row.vehicle.name}\" will be deleted with its fuel logs, service records and documents. Their reminders are cancelled.",
            onConfirm = { vm.delete(row.vehicle); deletingId = null },
            onDismiss = { deletingId = null },
        )
    }
}

@Composable
private fun VehicleForm(existing: Vehicle?, vm: VehicleViewModel, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(existing?.name ?: "") }
    var make by rememberSaveable { mutableStateOf(existing?.make ?: "") }
    var model by rememberSaveable { mutableStateOf(existing?.model ?: "") }
    var year by rememberSaveable { mutableStateOf(existing?.year?.toString() ?: "") }
    var plate by rememberSaveable { mutableStateOf(existing?.plate ?: "") }
    var fuelType by rememberSaveable { mutableStateOf(existing?.fuelType?.takeIf { it in FUEL_TYPES } ?: "Petrol") }
    var errors by remember { mutableStateOf(VehicleFormErrors()) }

    FormDialog(
        title = if (existing == null) "New vehicle" else "Edit vehicle",
        onDismiss = onClose,
        onSave = {
            errors = vm.save(existing, name, make, model, year, plate, fuelType)
            if (errors.ok) onClose()
        },
    ) {
        TextInput(name, { name = it }, "Name", error = errors.name, placeholder = "e.g. Family car", maxLength = 40)
        TextInput(make, { make = it }, "Make", error = errors.make, maxLength = 40)
        TextInput(model, { model = it }, "Model", error = errors.model, maxLength = 40)
        NumberInput(year, { if (it.length <= 4) year = it }, "Year", error = errors.year)
        TextInput(plate, { plate = it }, "Plate number", error = errors.plate, maxLength = 20)
        DropdownInput("Fuel type", FUEL_TYPES, fuelType, { fuelType = it }, error = errors.fuelType)
    }
}
