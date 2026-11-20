package com.adone.app.feature.travel.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.Trip
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Money
import com.adone.app.core.util.Validate
import com.adone.app.feature.travel.data.TravelRepository
import com.adone.app.feature.travel.domain.TripLogic
import com.adone.app.feature.travel.domain.TripPhase
import com.adone.app.feature.travel.domain.TripStatus
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class TripRow(val trip: Trip, val status: TripStatus, val spentMinor: Long)

data class TravelUiState(
    val loading: Boolean = true,
    /** Upcoming and ongoing trips, soonest first. */
    val current: List<TripRow> = emptyList(),
    /** Finished trips, most recent first. */
    val past: List<TripRow> = emptyList(),
) {
    val all: List<TripRow> get() = current + past
}

data class TripFormErrors(
    val name: String? = null, val destination: String? = null, val start: String? = null,
    val end: String? = null, val budget: String? = null, val notes: String? = null,
) {
    val ok get() = name == null && destination == null && start == null && end == null && budget == null && notes == null
}

class TravelViewModel(private val repo: TravelRepository) : ViewModel() {
    private val today = Dates.today()

    val state: StateFlow<TravelUiState> = combine(repo.observeTrips(), repo.observeAllExpenses()) { trips, expenses ->
        val spent = expenses.groupBy { it.tripId }.mapValues { (_, list) -> list.sumOf { it.amountMinor } }
        val rows = trips.map { TripRow(it, TripLogic.status(it.startDate, it.endDate, today), spent[it.id] ?: 0) }
        TravelUiState(
            loading = false,
            current = rows.filter { it.status.phase != TripPhase.PAST }.sortedBy { it.trip.startDate },
            past = rows.filter { it.status.phase == TripPhase.PAST }.sortedByDescending { it.trip.endDate },
        )
    }.stateInVm(viewModelScope, TravelUiState())

    fun validate(name: String, destination: String, start: Long?, end: Long?, budget: String, notes: String) = TripFormErrors(
        name = Validate.name(name, "Trip name", max = 60),
        destination = Validate.maxLength(destination.trim(), 80, "Destination"),
        start = if (start == null) "Start date is required" else null,
        end = TripLogic.endDateError(start, end),
        budget = Validate.optionalAmount(budget),
        notes = Validate.maxLength(notes.trim(), 1000, "Notes"),
    )

    /** Returns the validation result; saves only when valid. */
    fun save(existing: Trip?, name: String, destination: String, start: Long?, end: Long?, budget: String, notes: String): TripFormErrors {
        val errors = validate(name, destination, start, end, budget, notes)
        if (!errors.ok) return errors
        val trip = (existing ?: Trip(name = name.trim(), startDate = start!!, endDate = end!!)).copy(
            name = name.trim(), destination = destination.trim(), startDate = start!!, endDate = end!!,
            budgetMinor = if (budget.isBlank()) 0 else Money.parse(budget)!!, notes = notes.trim(),
        )
        viewModelScope.launch { repo.saveTrip(trip) }
        return errors
    }

    fun delete(trip: Trip) = viewModelScope.launch { repo.deleteTrip(trip.id) }
}
