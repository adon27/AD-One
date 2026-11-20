package com.adone.app.feature.vehicle.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.Vehicle
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Validate
import com.adone.app.feature.vehicle.data.VehicleRepository
import com.adone.app.feature.vehicle.domain.DocRules
import com.adone.app.feature.vehicle.domain.DocState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.time.LocalDate

val FUEL_TYPES = listOf("Petrol", "Diesel", "CNG", "Electric", "Hybrid")

data class VehicleRow(val vehicle: Vehicle, val expiredDocs: Int, val expiringDocs: Int)

data class VehiclesUiState(val loading: Boolean = true, val rows: List<VehicleRow> = emptyList())

data class VehicleFormErrors(
    val name: String? = null, val make: String? = null, val model: String? = null,
    val year: String? = null, val plate: String? = null, val fuelType: String? = null,
) {
    val ok get() = name == null && make == null && model == null && year == null && plate == null && fuelType == null
}

class VehicleViewModel(private val repo: VehicleRepository) : ViewModel() {
    private val today = Dates.today()

    val state: StateFlow<VehiclesUiState> = combine(repo.observeVehicles(), repo.observeAllDocs()) { vehicles, docs ->
        val byVehicle = docs.groupBy { it.vehicleId }
        VehiclesUiState(
            loading = false,
            rows = vehicles.map { v ->
                val states = byVehicle[v.id].orEmpty().map { DocRules.status(it.expiryDate, it.remindDaysBefore, today).state }
                VehicleRow(v, states.count { it == DocState.EXPIRED }, states.count { it == DocState.EXPIRING_SOON })
            },
        )
    }.stateInVm(viewModelScope, VehiclesUiState())

    fun validate(name: String, make: String, model: String, year: String, plate: String, fuelType: String) = VehicleFormErrors(
        name = Validate.name(name, "Name", max = 40),
        make = Validate.maxLength(make.trim(), 40, "Make"),
        model = Validate.maxLength(model.trim(), 40, "Model"),
        year = DocRules.yearError(year, LocalDate.now().year),
        plate = Validate.maxLength(plate.trim(), 20, "Plate"),
        fuelType = if (fuelType !in FUEL_TYPES) "Pick a fuel type" else null,
    )

    /** Returns the validation result; saves only when valid. */
    fun save(existing: Vehicle?, name: String, make: String, model: String, year: String, plate: String, fuelType: String): VehicleFormErrors {
        val errors = validate(name, make, model, year, plate, fuelType)
        if (!errors.ok) return errors
        val vehicle = (existing ?: Vehicle(name = name.trim())).copy(
            name = name.trim(), make = make.trim(), model = model.trim(), year = year.trim().toIntOrNull(),
            plate = plate.trim().uppercase(), fuelType = fuelType,
        )
        viewModelScope.launch { repo.saveVehicle(vehicle) }
        return errors
    }

    fun delete(vehicle: Vehicle) = viewModelScope.launch { repo.deleteVehicle(vehicle.id) }
}
