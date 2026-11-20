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
interface HealthMetricDao {
    @Upsert
    suspend fun upsert(item: HealthMetric)

    @Upsert
    suspend fun upsertAll(items: List<HealthMetric>)

    suspend fun save(item: HealthMetric) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE health_metrics SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM health_metrics WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): HealthMetric?

    @Query("SELECT * FROM health_metrics WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<HealthMetric?>

    @Query("SELECT * FROM health_metrics WHERE deleted = 0 ORDER BY date DESC, createdAt DESC")
    fun observeAll(): Flow<List<HealthMetric>>

    @Query("SELECT * FROM health_metrics WHERE deleted = 0 ORDER BY date DESC, createdAt DESC")
    suspend fun getAll(): List<HealthMetric>

    @Query("SELECT * FROM health_metrics WHERE deleted = 0 AND type = :type ORDER BY date DESC, createdAt DESC")
    fun observeByType(type: String): Flow<List<HealthMetric>>

    @Query("SELECT * FROM health_metrics WHERE deleted = 0 AND type = :type AND date BETWEEN :from AND :to ORDER BY date ASC, createdAt ASC")
    fun observeBetween(type: String, from: Long, to: Long): Flow<List<HealthMetric>>

    @Query("SELECT * FROM health_metrics WHERE deleted = 0 AND date = :date ORDER BY createdAt DESC")
    fun observeForDate(date: Long): Flow<List<HealthMetric>>

    @Query("SELECT COALESCE(SUM(value), 0) FROM health_metrics WHERE deleted = 0 AND type = :type AND date = :date")
    fun observeSumForDate(type: String, date: Long): Flow<Double>
}

@Dao
interface WorkoutDao {
    @Upsert
    suspend fun upsert(item: Workout)

    @Upsert
    suspend fun upsertAll(items: List<Workout>)

    suspend fun save(item: Workout) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE workouts SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM workouts WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): Workout?

    @Query("SELECT * FROM workouts WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<Workout?>

    @Query("SELECT * FROM workouts WHERE deleted = 0 ORDER BY date DESC, createdAt DESC")
    fun observeAll(): Flow<List<Workout>>

    @Query("SELECT * FROM workouts WHERE deleted = 0 ORDER BY date DESC, createdAt DESC")
    suspend fun getAll(): List<Workout>

    @Query("SELECT * FROM workouts WHERE deleted = 0 AND date BETWEEN :from AND :to ORDER BY date DESC, createdAt DESC")
    fun observeBetween(from: Long, to: Long): Flow<List<Workout>>
}
