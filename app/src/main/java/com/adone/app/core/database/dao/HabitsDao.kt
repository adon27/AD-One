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
interface HabitDao {
    @Upsert
    suspend fun upsert(item: Habit)

    @Upsert
    suspend fun upsertAll(items: List<Habit>)

    suspend fun save(item: Habit) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE habits SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM habits WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): Habit?

    @Query("SELECT * FROM habits WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<Habit?>

    @Query("SELECT * FROM habits WHERE deleted = 0 ORDER BY archived, name COLLATE NOCASE")
    fun observeAll(): Flow<List<Habit>>

    @Query("SELECT * FROM habits WHERE deleted = 0 ORDER BY archived, name COLLATE NOCASE")
    suspend fun getAll(): List<Habit>

}

@Dao
interface HabitCheckinDao {
    @Upsert
    suspend fun upsert(item: HabitCheckin)

    @Upsert
    suspend fun upsertAll(items: List<HabitCheckin>)

    suspend fun save(item: HabitCheckin) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE habit_checkins SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM habit_checkins WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): HabitCheckin?

    @Query("SELECT * FROM habit_checkins WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<HabitCheckin?>

    @Query("SELECT * FROM habit_checkins WHERE deleted = 0 ORDER BY date DESC")
    fun observeAll(): Flow<List<HabitCheckin>>

    @Query("SELECT * FROM habit_checkins WHERE deleted = 0 ORDER BY date DESC")
    suspend fun getAll(): List<HabitCheckin>

    @Query("SELECT * FROM habit_checkins WHERE deleted = 0 AND habitId = :habitId ORDER BY date DESC")
    fun observeForHabit(habitId: String): Flow<List<HabitCheckin>>

    @Query("SELECT * FROM habit_checkins WHERE deleted = 0 AND date BETWEEN :from AND :to")
    fun observeBetween(from: Long, to: Long): Flow<List<HabitCheckin>>

    @Query("SELECT * FROM habit_checkins WHERE deleted = 0 AND date = :date")
    fun observeForDate(date: Long): Flow<List<HabitCheckin>>

    /** Includes tombstoned rows so a re-check on the same day revives the deterministic id. */
    @Query("SELECT * FROM habit_checkins WHERE habitId = :habitId AND date = :date LIMIT 1")
    suspend fun getForHabitDate(habitId: String, date: Long): HabitCheckin?

    @Query("UPDATE habit_checkins SET deleted = 1, updatedAt = :now WHERE deleted = 0 AND habitId = :habitId")
    suspend fun softDeleteByHabit(habitId: String, now: Long)
}
