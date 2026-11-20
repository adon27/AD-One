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
interface FocusSessionDao {
    @Upsert
    suspend fun upsert(item: FocusSession)

    @Upsert
    suspend fun upsertAll(items: List<FocusSession>)

    suspend fun save(item: FocusSession) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE focus_sessions SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM focus_sessions WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): FocusSession?

    @Query("SELECT * FROM focus_sessions WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<FocusSession?>

    @Query("SELECT * FROM focus_sessions WHERE deleted = 0 ORDER BY startedAt DESC")
    fun observeAll(): Flow<List<FocusSession>>

    @Query("SELECT * FROM focus_sessions WHERE deleted = 0 ORDER BY startedAt DESC")
    suspend fun getAll(): List<FocusSession>

    @Query("SELECT * FROM focus_sessions WHERE deleted = 0 AND startedAt BETWEEN :from AND :to ORDER BY startedAt DESC")
    fun observeBetween(from: Long, to: Long): Flow<List<FocusSession>>

    @Query("SELECT COALESCE(SUM(actualMinutes), 0) FROM focus_sessions WHERE deleted = 0 AND startedAt BETWEEN :from AND :to")
    fun observeMinutesBetween(from: Long, to: Long): Flow<Int>
}

@Dao
interface AppLimitDao {
    @Upsert
    suspend fun upsert(item: AppLimit)

    @Upsert
    suspend fun upsertAll(items: List<AppLimit>)

    suspend fun save(item: AppLimit) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE app_limits SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM app_limits WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): AppLimit?

    @Query("SELECT * FROM app_limits WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<AppLimit?>

    @Query("SELECT * FROM app_limits WHERE deleted = 0 ORDER BY appLabel COLLATE NOCASE")
    fun observeAll(): Flow<List<AppLimit>>

    @Query("SELECT * FROM app_limits WHERE deleted = 0 ORDER BY appLabel COLLATE NOCASE")
    suspend fun getAll(): List<AppLimit>

}
