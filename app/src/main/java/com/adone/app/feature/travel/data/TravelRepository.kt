package com.adone.app.feature.travel.data

import com.adone.app.core.database.dao.AccountDao
import com.adone.app.core.database.dao.FinCategoryDao
import com.adone.app.core.database.dao.ItineraryItemDao
import com.adone.app.core.database.dao.PackingItemDao
import com.adone.app.core.database.dao.TransactionDao
import com.adone.app.core.database.dao.TripDao
import com.adone.app.core.database.dao.TripExpenseDao
import com.adone.app.core.database.entity.Account
import com.adone.app.core.database.entity.ItineraryItem
import com.adone.app.core.database.entity.PackingItem
import com.adone.app.core.database.entity.Transaction
import com.adone.app.core.database.entity.Trip
import com.adone.app.core.database.entity.TripExpense
import com.adone.app.core.database.entity.TxType
import com.adone.app.core.di.AppContainer
import com.adone.app.core.reminders.ReminderCenter
import com.adone.app.core.ui.Routes
import com.adone.app.core.util.Dates
import com.adone.app.feature.travel.domain.TripLogic
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class TravelRepository(
    private val trips: TripDao,
    private val itinerary: ItineraryItemDao,
    private val packing: PackingItemDao,
    private val expenses: TripExpenseDao,
    private val transactions: TransactionDao,
    private val accounts: AccountDao,
    private val finCategories: FinCategoryDao,
    private val reminders: ReminderCenter,
) {
    constructor(c: AppContainer) : this(
        c.db.tripDao(), c.db.itineraryItemDao(), c.db.packingItemDao(), c.db.tripExpenseDao(),
        c.db.transactionDao(), c.db.accountDao(), c.db.finCategoryDao(), c.reminderCenter,
    )

    fun observeTrips(): Flow<List<Trip>> = trips.observeAll()
    fun observeTrip(id: String): Flow<Trip?> = trips.observe(id)
    fun observeAllExpenses(): Flow<List<TripExpense>> = expenses.observeAll()
    fun observeItinerary(tripId: String): Flow<List<ItineraryItem>> = itinerary.observeForTrip(tripId)
    fun observePacking(tripId: String): Flow<List<PackingItem>> = packing.observeForTrip(tripId)
    fun observeExpenses(tripId: String): Flow<List<TripExpense>> = expenses.observeForTrip(tripId)

    /** Finance accounts, including archived ones (the form offers those only when an expense already uses them). */
    fun observeAccounts(): Flow<List<Account>> = accounts.observeAll()

    /** Finance transactions still alive for trip expenses, keyed by expense id. */
    fun observePosted(): Flow<Map<String, Transaction>> =
        transactions.observeBySourceModule(SOURCE).map { list -> list.mapNotNull { t -> t.sourceId?.let { it to t } }.toMap() }

    // ── Trips ──

    suspend fun saveTrip(trip: Trip) {
        trips.save(trip)
        // A reminder time that has already passed is dropped by ReminderCenter, which also clears any old one.
        reminders.setFor(
            Routes.TRAVEL, trip.id,
            title = "Trip tomorrow: ${trip.name}",
            note = if (trip.destination.isBlank()) "Starts ${Dates.formatDay(trip.startDate)}" else "${trip.destination} · starts ${Dates.formatDay(trip.startDate)}",
            triggerAt = Dates.toMillis(TripLogic.reminderDay(trip.startDate), TripLogic.REMINDER_MINUTE),
        )
    }

    /** Soft-deletes the trip, its children and the Finance transactions posted from its expenses. */
    suspend fun deleteTrip(tripId: String) {
        val now = System.currentTimeMillis()
        for (e in expenses.getForTrip(tripId)) removePosted(e)
        itinerary.softDeleteByTrip(tripId, now)
        packing.softDeleteByTrip(tripId, now)
        expenses.softDeleteByTrip(tripId, now)
        trips.softDelete(tripId)
        reminders.clearFor(Routes.TRAVEL, tripId)
    }

    // ── Itinerary / packing ──

    suspend fun saveItinerary(item: ItineraryItem) = itinerary.save(item)
    suspend fun deleteItinerary(id: String) = itinerary.softDelete(id)
    suspend fun savePacking(item: PackingItem) = packing.save(item)
    suspend fun deletePacking(id: String) = packing.softDelete(id)

    // ── Expenses ──

    private suspend fun postedFor(expense: TripExpense): Transaction? =
        expense.postedTransactionId?.let { transactions.get(it) } ?: transactions.getBySource(SOURCE, expense.id)

    private suspend fun removePosted(expense: TripExpense) {
        postedFor(expense)?.let { transactions.softDelete(it.id) }
    }

    /**
     * Saves the expense. With [financeAccountId] set, a Finance EXPENSE transaction mirroring it is created or
     * updated; with null, a previously posted transaction is removed.
     */
    suspend fun saveExpense(expense: TripExpense, tripName: String, financeAccountId: String?) {
        val existing = postedFor(expense)
        if (financeAccountId == null) {
            existing?.let { transactions.softDelete(it.id) }
            expenses.save(expense.copy(postedTransactionId = null))
            return
        }
        val note = listOf(tripName, expense.category, expense.note).filter { it.isNotBlank() }.joinToString(" · ").take(200)
        val tx = if (existing != null) {
            existing.copy(accountId = financeAccountId, amountMinor = expense.amountMinor, date = expense.date, note = note)
        } else {
            Transaction(
                accountId = financeAccountId, type = TxType.EXPENSE, amountMinor = expense.amountMinor,
                categoryId = travelCategoryId(), note = note, date = expense.date,
                sourceModule = SOURCE, sourceId = expense.id,
            )
        }
        transactions.save(tx)
        expenses.save(expense.copy(postedTransactionId = tx.id))
    }

    suspend fun deleteExpense(expense: TripExpense) {
        removePosted(expense)
        expenses.softDelete(expense.id)
    }

    /** Uses the Finance expense category called "Travel" when the user has one; otherwise uncategorised. */
    private suspend fun travelCategoryId(): String? =
        finCategories.getAll().firstOrNull { it.kind == TxType.EXPENSE && it.name.equals("Travel", ignoreCase = true) }?.id

    companion object {
        /** `sourceModule` of transactions posted from trip expenses. */
        const val SOURCE = Routes.TRAVEL
    }
}
