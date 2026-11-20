package com.adone.app.feature.vehicle.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.FuelLog
import com.adone.app.core.database.entity.ServiceRecord
import com.adone.app.core.database.entity.Vehicle
import com.adone.app.core.database.entity.VehicleDoc
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Money
import com.adone.app.core.util.Validate
import com.adone.app.feature.vehicle.data.VehicleRepository
import com.adone.app.feature.vehicle.domain.DocRules
import com.adone.app.feature.vehicle.domain.DocStatus
import com.adone.app.feature.vehicle.domain.Fill
import com.adone.app.feature.vehicle.domain.FuelEconomy
import com.adone.app.feature.vehicle.domain.FuelStats
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

val DOC_KINDS = listOf("Insurance", "Pollution", "Registration", "Permit", "Other")

data class DocRow(val doc: VehicleDoc, val status: DocStatus)

data class VehicleDetailUiState(
    val loading: Boolean = true,
    val vehicle: Vehicle? = null,
    /** Newest first. */
    val fuelLogs: List<FuelLog> = emptyList(),
    val fuelStats: FuelStats = FuelStats(),
    /** Ids of fuel logs whose odometer is lower than an earlier-dated log. */
    val odometerWarnings: Set<String> = emptySet(),
    val services: List<ServiceRecord> = emptyList(),
    val serviceSpendMinor: Long = 0,
    val docs: List<DocRow> = emptyList(),
    val today: Long = Dates.today(),
) {
    /** "L", or "kWh" for electric vehicles. */
    val unit: String get() = if (vehicle?.fuelType == "Electric") "kWh" else "L"
}

data class FuelFormErrors(val date: String? = null, val odometer: String? = null, val quantity: String? = null, val cost: String? = null) {
    val ok get() = date == null && odometer == null && quantity == null && cost == null
}

data class ServiceFormErrors(
    val date: String? = null, val kind: String? = null, val odometer: String? = null,
    val cost: String? = null, val note: String? = null, val nextDue: String? = null,
) {
    val ok get() = date == null && kind == null && odometer == null && cost == null && note == null && nextDue == null
}

data class DocFormErrors(val kind: String? = null, val number: String? = null, val expiry: String? = null, val remindDays: String? = null) {
    val ok get() = kind == null && number == null && expiry == null && remindDays == null
}

internal fun FuelLog.toFill() = Fill(date = date, odometerKm = odometerKm, quantity = quantity, costMinor = costMinor, fullTank = fullTank, id = id)

class VehicleDetailViewModel(private val repo: VehicleRepository, private val vehicleId: String) : ViewModel() {
    private val today = Dates.today()

    val state: StateFlow<VehicleDetailUiState> = combine(
        repo.observeVehicle(vehicleId), repo.observeFuel(vehicleId), repo.observeServices(vehicleId), repo.observeDocs(vehicleId),
    ) { vehicle, fuel, services, docs ->
        val fills = fuel.map { it.toFill() }
        VehicleDetailUiState(
            loading = false,
            vehicle = vehicle,
            fuelLogs = fuel.sortedWith(compareByDescending<FuelLog> { it.date }.thenByDescending { it.odometerKm }),
            fuelStats = FuelEconomy.stats(fills),
            odometerWarnings = FuelEconomy.odometerWarnings(fills),
            services = services,
            serviceSpendMinor = services.sumOf { it.costMinor },
            docs = docs.map { DocRow(it, DocRules.status(it.expiryDate, it.remindDaysBefore, today)) },
            today = today,
        )
    }.stateInVm(viewModelScope, VehicleDetailUiState())

    // ── Fuel ──

    fun validateFuel(date: Long?, odometer: String, quantity: String, cost: String) = FuelFormErrors(
        date = when {
            date == null -> "Date is required"
            date > today -> "Date cannot be in the future"
            else -> null
        },
        odometer = Validate.positiveDecimal(odometer, "Odometer", max = 5_000_000.0),
        quantity = Validate.positiveDecimal(quantity, "Quantity", max = 10_000.0),
        cost = Validate.amount(cost, "Cost", allowZero = true),
    )

    /** Non-blocking hint shown under the form while typing. */
    fun odometerHint(existing: FuelLog?, date: Long?, odometer: String): String? {
        val odo = odometer.trim().toDoubleOrNull() ?: return null
        if (date == null) return null
        val fills = state.value.fuelLogs.map { it.toFill() }
        return if (FuelEconomy.isBelowEarlier(fills, date, odo, ignoreId = existing?.id)) {
            "This reading is lower than an earlier entry. Check the odometer or the date."
        } else null
    }

    fun saveFuel(existing: FuelLog?, date: Long?, odometer: String, quantity: String, cost: String, fullTank: Boolean): FuelFormErrors {
        val errors = validateFuel(date, odometer, quantity, cost)
        if (!errors.ok) return errors
        val odo = odometer.trim().toDouble()
        val qty = quantity.trim().toDouble()
        val log = (existing ?: FuelLog(vehicleId = vehicleId, date = date!!, odometerKm = odo, quantity = qty, costMinor = 0)).copy(
            date = date!!, odometerKm = odo, quantity = qty, costMinor = Money.parse(cost)!!, fullTank = fullTank,
        )
        viewModelScope.launch { repo.saveFuel(log) }
        return errors
    }

    fun deleteFuel(id: String) = viewModelScope.launch { repo.deleteFuel(id) }

    // ── Service ──

    fun validateService(date: Long?, kind: String, odometer: String, cost: String, note: String, nextDue: Long?) = ServiceFormErrors(
        date = when {
            date == null -> "Date is required"
            date > today -> "Date cannot be in the future"
            else -> null
        },
        kind = Validate.name(kind, "Service type", max = 60),
        odometer = Validate.optionalDecimal(odometer, "Odometer", max = 5_000_000.0),
        cost = Validate.optionalAmount(cost),
        note = Validate.maxLength(note.trim(), 500, "Note"),
        nextDue = if (nextDue != null && date != null && nextDue <= date) "Next due date must be after the service date" else null,
    )

    fun saveService(existing: ServiceRecord?, date: Long?, kind: String, odometer: String, cost: String, note: String, nextDue: Long?): ServiceFormErrors {
        val errors = validateService(date, kind, odometer, cost, note, nextDue)
        if (!errors.ok) return errors
        val record = (existing ?: ServiceRecord(vehicleId = vehicleId, date = date!!, kind = kind.trim())).copy(
            date = date!!, kind = kind.trim(), odometerKm = odometer.trim().toDoubleOrNull(),
            costMinor = if (cost.isBlank()) 0 else Money.parse(cost)!!, note = note.trim(), nextDueDate = nextDue,
        )
        viewModelScope.launch { repo.saveService(record) }
        return errors
    }

    fun deleteService(id: String) = viewModelScope.launch { repo.deleteService(id) }

    // ── Documents ──

    fun validateDoc(kind: String, number: String, expiry: Long?, remindDays: String) = DocFormErrors(
        kind = if (kind !in DOC_KINDS) "Pick a document type" else null,
        number = Validate.maxLength(number.trim(), 40, "Number"),
        expiry = if (expiry == null) "Expiry date is required" else null,
        remindDays = Validate.required(remindDays, "Remind days")
            ?: Validate.optionalInt(remindDays, "Remind days", min = 0, max = DocRules.MAX_REMIND_DAYS),
    )

    fun saveDoc(existing: VehicleDoc?, kind: String, number: String, expiry: Long?, remindDays: String): DocFormErrors {
        val errors = validateDoc(kind, number, expiry, remindDays)
        if (!errors.ok) return errors
        val doc = (existing ?: VehicleDoc(vehicleId = vehicleId, kind = kind, expiryDate = expiry!!)).copy(
            kind = kind, number = number.trim(), expiryDate = expiry!!, remindDaysBefore = remindDays.trim().toInt(),
        )
        viewModelScope.launch { repo.saveDoc(doc) }
        return errors
    }

    fun deleteDoc(id: String) = viewModelScope.launch { repo.deleteDoc(id) }
}
