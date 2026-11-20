package com.adone.app.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.adone.app.core.database.entity.*
import kotlinx.coroutines.flow.Flow

// Standard members of every DAO:
//   save(item)        upsert and bump updatedAt (ALWAYS use this for user edits so sync sees the change)
//   upsert(item)      raw upsert, keeps updatedAt as given
//   softDelete(id)    tombstone the row
//   get / observe / observeAll / getAll   read non-deleted rows

@Dao
interface TripDao {
    @Upsert
    suspend fun upsert(item: Trip)

    @Upsert
    suspend fun upsertAll(items: List<Trip>)

    suspend fun save(item: Trip) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE trips SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM trips WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): Trip?

    @Query("SELECT * FROM trips WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<Trip?>

    @Query("SELECT * FROM trips WHERE deleted = 0 ORDER BY startDate DESC")
    fun observeAll(): Flow<List<Trip>>

    @Query("SELECT * FROM trips WHERE deleted = 0 ORDER BY startDate DESC")
    suspend fun getAll(): List<Trip>

}

@Dao
interface ItineraryItemDao {
    @Upsert
    suspend fun upsert(item: ItineraryItem)

    @Upsert
    suspend fun upsertAll(items: List<ItineraryItem>)

    suspend fun save(item: ItineraryItem) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE itinerary_items SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM itinerary_items WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): ItineraryItem?

    @Query("SELECT * FROM itinerary_items WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<ItineraryItem?>

    @Query("SELECT * FROM itinerary_items WHERE deleted = 0 ORDER BY date ASC, (minuteOfDay IS NULL) ASC, minuteOfDay ASC")
    fun observeAll(): Flow<List<ItineraryItem>>

    @Query("SELECT * FROM itinerary_items WHERE deleted = 0 ORDER BY date ASC, (minuteOfDay IS NULL) ASC, minuteOfDay ASC")
    suspend fun getAll(): List<ItineraryItem>

    @Query("SELECT * FROM itinerary_items WHERE deleted = 0 AND tripId = :tripId ORDER BY date ASC, (minuteOfDay IS NULL) ASC, minuteOfDay ASC")
    fun observeForTrip(tripId: String): Flow<List<ItineraryItem>>

    @Query("UPDATE itinerary_items SET deleted = 1, updatedAt = :now WHERE deleted = 0 AND tripId = :tripId")
    suspend fun softDeleteByTrip(tripId: String, now: Long)
}

@Dao
interface PackingItemDao {
    @Upsert
    suspend fun upsert(item: PackingItem)

    @Upsert
    suspend fun upsertAll(items: List<PackingItem>)

    suspend fun save(item: PackingItem) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE packing_items SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM packing_items WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): PackingItem?

    @Query("SELECT * FROM packing_items WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<PackingItem?>

    @Query("SELECT * FROM packing_items WHERE deleted = 0 ORDER BY packed ASC, createdAt ASC")
    fun observeAll(): Flow<List<PackingItem>>

    @Query("SELECT * FROM packing_items WHERE deleted = 0 ORDER BY packed ASC, createdAt ASC")
    suspend fun getAll(): List<PackingItem>

    @Query("SELECT * FROM packing_items WHERE deleted = 0 AND tripId = :tripId ORDER BY packed ASC, createdAt ASC")
    fun observeForTrip(tripId: String): Flow<List<PackingItem>>

    @Query("UPDATE packing_items SET deleted = 1, updatedAt = :now WHERE deleted = 0 AND tripId = :tripId")
    suspend fun softDeleteByTrip(tripId: String, now: Long)
}

@Dao
interface TripExpenseDao {
    @Upsert
    suspend fun upsert(item: TripExpense)

    @Upsert
    suspend fun upsertAll(items: List<TripExpense>)

    suspend fun save(item: TripExpense) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE trip_expenses SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM trip_expenses WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): TripExpense?

    @Query("SELECT * FROM trip_expenses WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<TripExpense?>

    @Query("SELECT * FROM trip_expenses WHERE deleted = 0 ORDER BY date DESC, createdAt DESC")
    fun observeAll(): Flow<List<TripExpense>>

    @Query("SELECT * FROM trip_expenses WHERE deleted = 0 ORDER BY date DESC, createdAt DESC")
    suspend fun getAll(): List<TripExpense>

    @Query("SELECT * FROM trip_expenses WHERE deleted = 0 AND tripId = :tripId ORDER BY date DESC, createdAt DESC")
    fun observeForTrip(tripId: String): Flow<List<TripExpense>>

    @Query("SELECT COALESCE(SUM(amountMinor), 0) FROM trip_expenses WHERE deleted = 0 AND tripId = :tripId")
    fun observeTotalForTrip(tripId: String): Flow<Long>

    @Query("SELECT * FROM trip_expenses WHERE deleted = 0 AND tripId = :tripId")
    suspend fun getForTrip(tripId: String): List<TripExpense>

    @Query("UPDATE trip_expenses SET deleted = 1, updatedAt = :now WHERE deleted = 0 AND tripId = :tripId")
    suspend fun softDeleteByTrip(tripId: String, now: Long)
}
