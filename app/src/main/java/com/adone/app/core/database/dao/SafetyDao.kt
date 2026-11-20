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
interface EmergencyContactDao {
    @Upsert
    suspend fun upsert(item: EmergencyContact)

    @Upsert
    suspend fun upsertAll(items: List<EmergencyContact>)

    suspend fun save(item: EmergencyContact) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE emergency_contacts SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM emergency_contacts WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): EmergencyContact?

    @Query("SELECT * FROM emergency_contacts WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<EmergencyContact?>

    @Query("SELECT * FROM emergency_contacts WHERE deleted = 0 ORDER BY priority ASC, name COLLATE NOCASE")
    fun observeAll(): Flow<List<EmergencyContact>>

    @Query("SELECT * FROM emergency_contacts WHERE deleted = 0 ORDER BY priority ASC, name COLLATE NOCASE")
    suspend fun getAll(): List<EmergencyContact>

}

@Dao
interface SafetyProfileDao {
    @Upsert
    suspend fun upsert(item: SafetyProfile)

    @Upsert
    suspend fun upsertAll(items: List<SafetyProfile>)

    suspend fun save(item: SafetyProfile) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE safety_profile SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM safety_profile WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): SafetyProfile?

    @Query("SELECT * FROM safety_profile WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<SafetyProfile?>

    @Query("SELECT * FROM safety_profile WHERE deleted = 0 ORDER BY id")
    fun observeAll(): Flow<List<SafetyProfile>>

    @Query("SELECT * FROM safety_profile WHERE deleted = 0 ORDER BY id")
    suspend fun getAll(): List<SafetyProfile>

    @Query("SELECT * FROM safety_profile WHERE id = 'profile' AND deleted = 0")
    fun observeProfile(): Flow<SafetyProfile?>
}

@Dao
interface SafetyCheckinDao {
    @Upsert
    suspend fun upsert(item: SafetyCheckin)

    @Upsert
    suspend fun upsertAll(items: List<SafetyCheckin>)

    suspend fun save(item: SafetyCheckin) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE safety_checkins SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM safety_checkins WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): SafetyCheckin?

    @Query("SELECT * FROM safety_checkins WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<SafetyCheckin?>

    @Query("SELECT * FROM safety_checkins WHERE deleted = 0 ORDER BY startedAt DESC")
    fun observeAll(): Flow<List<SafetyCheckin>>

    @Query("SELECT * FROM safety_checkins WHERE deleted = 0 ORDER BY startedAt DESC")
    suspend fun getAll(): List<SafetyCheckin>

    @Query("SELECT * FROM safety_checkins WHERE deleted = 0 AND status = 'ACTIVE' ORDER BY deadlineAt ASC")
    fun observeActive(): Flow<List<SafetyCheckin>>

    @Query("SELECT * FROM safety_checkins WHERE deleted = 0 AND status = 'ACTIVE'")
    suspend fun getActive(): List<SafetyCheckin>
}
