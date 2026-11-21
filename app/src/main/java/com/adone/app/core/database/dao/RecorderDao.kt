package com.adone.app.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.adone.app.core.database.entity.*
import kotlinx.coroutines.flow.Flow

@Dao
interface RecordingDao {
    @Upsert
    suspend fun upsert(item: Recording)

    @Upsert
    suspend fun upsertAll(items: List<Recording>)

    suspend fun save(item: Recording) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE recordings SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM recordings WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): Recording?

    @Query("SELECT * FROM recordings WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<Recording?>

    @Query("SELECT * FROM recordings WHERE deleted = 0 ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<Recording>>

    @Query("SELECT * FROM recordings WHERE deleted = 0 ORDER BY createdAt DESC")
    suspend fun getAll(): List<Recording>

    @Query("SELECT fileName FROM recordings WHERE deleted = 0")
    suspend fun liveFileNames(): List<String>
}
