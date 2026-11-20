package com.adone.app.feature.travel.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.Account
import com.adone.app.core.database.entity.ItineraryItem
import com.adone.app.core.database.entity.PackingItem
import com.adone.app.core.database.entity.Transaction
import com.adone.app.core.database.entity.Trip
import com.adone.app.core.database.entity.TripExpense
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Money
import com.adone.app.core.util.Validate
import com.adone.app.feature.travel.data.TravelRepository
import com.adone.app.feature.travel.domain.PackingProgress
import com.adone.app.feature.travel.domain.TripBudget
import com.adone.app.feature.travel.domain.TripLogic
import com.adone.app.feature.travel.domain.TripStatus
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

val ITINERARY_KINDS = listOf("Flight", "Train", "Stay", "Activity", "Food", "Other")
val EXPENSE_CATEGORIES = listOf("Transport", "Stay", "Food", "Activities", "Shopping", "Other")

data class TripDetailUiState(
    val loading: Boolean = true,
    val trip: Trip? = null,
    val status: TripStatus? = null,
    val itinerary: List<ItineraryItem> = emptyList(),
    val packing: List<PackingItem> = emptyList(),
    val packingProgress: PackingProgress = PackingProgress(0, 0),
    val expenses: List<TripExpense> = emptyList(),
    val budget: TripBudget = TripBudget(0, 0),
    val accounts: List<Account> = emptyList(),
    /** Finance transactions that still exist for this trip's expenses, keyed by expense id. */
    val posted: Map<String, Transaction> = emptyMap(),
)

data class ItineraryFormErrors(
    val title: String? = null, val date: String? = null, val kind: String? = null,
    val location: String? = null, val confirmation: String? = null, val note: String? = null,
) {
    val ok get() = title == null && date == null && kind == null && location == null && confirmation == null && note == null
}

data class PackingFormErrors(val name: String? = null, val quantity: String? = null) {
    val ok get() = name == null && quantity == null
}

data class ExpenseFormErrors(
    val date: String? = null, val amount: String? = null, val category: String? = null,
    val note: String? = null, val account: String? = null,
) {
    val ok get() = date == null && amount == null && category == null && note == null && account == null
}

private data class Children(val itinerary: List<ItineraryItem>, val packing: List<PackingItem>, val expenses: List<TripExpense>)

class TripDetailViewModel(private val repo: TravelRepository, private val tripId: String) : ViewModel() {
    private val today = Dates.today()

    private val children = combine(repo.observeItinerary(tripId), repo.observePacking(tripId), repo.observeExpenses(tripId), ::Children)

    val state: StateFlow<TripDetailUiState> =
        combine(repo.observeTrip(tripId), children, repo.observeAccounts(), repo.observePosted()) { trip, c, accounts, posted ->
            val ids = c.expenses.map { it.id }.toSet()
            TripDetailUiState(
                loading = false,
                trip = trip,
                status = trip?.let { TripLogic.status(it.startDate, it.endDate, today) },
                itinerary = c.itinerary,
                packing = c.packing,
                packingProgress = TripLogic.packing(c.packing.map { it.packed }),
                expenses = c.expenses,
                budget = TripLogic.budget(trip?.budgetMinor ?: 0, c.expenses.sumOf { it.amountMinor }),
                accounts = accounts,
                posted = posted.filterKeys { it in ids },
            )
        }.stateInVm(viewModelScope, TripDetailUiState())

    // ── Itinerary ──

    fun validateItinerary(title: String, date: Long?, kind: String, location: String, confirmation: String, note: String): ItineraryFormErrors {
        val trip = state.value.trip
        return ItineraryFormErrors(
            title = Validate.name(title, "Title", max = 80),
            date = when {
                date == null -> "Date is required"
                trip != null && !TripLogic.inRange(date, trip.startDate, trip.endDate) ->
                    "Pick a date within the trip (${Dates.formatShort(trip.startDate)} to ${Dates.formatShort(trip.endDate)})"
                else -> null
            },
            kind = if (kind !in ITINERARY_KINDS) "Pick a kind" else null,
            location = Validate.maxLength(location.trim(), 120, "Location"),
            confirmation = Validate.maxLength(confirmation.trim(), 60, "Confirmation"),
            note = Validate.maxLength(note.trim(), 500, "Note"),
        )
    }

    fun saveItinerary(
        existing: ItineraryItem?, title: String, date: Long?, minuteOfDay: Int?, kind: String,
        location: String, confirmation: String, note: String,
    ): ItineraryFormErrors {
        val errors = validateItinerary(title, date, kind, location, confirmation, note)
        if (!errors.ok) return errors
        val item = (existing ?: ItineraryItem(tripId = tripId, date = date!!, title = title.trim())).copy(
            date = date!!, minuteOfDay = minuteOfDay, title = title.trim(), kind = kind,
            location = location.trim(), confirmation = confirmation.trim(), note = note.trim(),
        )
        viewModelScope.launch { repo.saveItinerary(item) }
        return errors
    }

    fun deleteItinerary(id: String) = viewModelScope.launch { repo.deleteItinerary(id) }

    // ── Packing ──

    fun validatePacking(name: String, quantity: String) = PackingFormErrors(
        name = Validate.name(name, "Item", max = 60),
        quantity = Validate.positiveInt(quantity, "Quantity", max = 999),
    )

    fun savePacking(existing: PackingItem?, name: String, quantity: String): PackingFormErrors {
        val errors = validatePacking(name, quantity)
        if (!errors.ok) return errors
        val item = (existing ?: PackingItem(tripId = tripId, name = name.trim())).copy(name = name.trim(), quantity = quantity.trim().toInt())
        viewModelScope.launch { repo.savePacking(item) }
        return errors
    }

    fun setPacked(item: PackingItem, packed: Boolean) = viewModelScope.launch { repo.savePacking(item.copy(packed = packed)) }
    fun deletePacking(id: String) = viewModelScope.launch { repo.deletePacking(id) }

    // ── Expenses ──

    fun validateExpense(date: Long?, amount: String, category: String, note: String, addToFinance: Boolean, accountId: String?) = ExpenseFormErrors(
        date = if (date == null) "Date is required" else null,
        amount = Validate.amount(amount),
        category = if (category !in EXPENSE_CATEGORIES) "Pick a category" else null,
        note = Validate.maxLength(note.trim(), 200, "Note"),
        account = if (addToFinance && state.value.accounts.none { it.id == accountId }) "Pick the account that paid" else null,
    )

    fun saveExpense(
        existing: TripExpense?, date: Long?, amount: String, category: String, note: String,
        addToFinance: Boolean, accountId: String?,
    ): ExpenseFormErrors {
        val errors = validateExpense(date, amount, category, note, addToFinance, accountId)
        if (!errors.ok) return errors
        val minor = Money.parse(amount)!!
        val expense = (existing ?: TripExpense(tripId = tripId, date = date!!, amountMinor = minor)).copy(
            date = date!!, amountMinor = minor, category = category, note = note.trim(),
        )
        val tripName = state.value.trip?.name ?: "Trip"
        viewModelScope.launch { repo.saveExpense(expense, tripName, if (addToFinance) accountId else null) }
        return errors
    }

    fun deleteExpense(expense: TripExpense) = viewModelScope.launch { repo.deleteExpense(expense) }
}
