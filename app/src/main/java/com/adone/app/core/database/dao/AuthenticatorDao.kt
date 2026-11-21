package com.adone.app.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.adone.app.core.database.entity.*
import kotlinx.coroutines.flow.Flow

@Dao
interface TotpAccountDao {
    @Upsert
    suspend fun upsert(item: TotpAccount)

    @Upsert
    suspend fun upsertAll(items: List<TotpAccount>)

    suspend fun save(item: TotpAccount) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE totp_accounts SET deleted = 1, cipher = '', updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM totp_accounts WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): TotpAccount?

    @Query("SELECT * FROM totp_accounts WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<TotpAccount?>

    @Query("SELECT * FROM totp_accounts WHERE deleted = 0 ORDER BY sortOrder ASC, createdAt ASC")
    fun observeAll(): Flow<List<TotpAccount>>

    @Query("SELECT * FROM totp_accounts WHERE deleted = 0 ORDER BY sortOrder ASC, createdAt ASC")
    suspend fun getAll(): List<TotpAccount>

    @Query("SELECT COUNT(*) FROM totp_accounts WHERE deleted = 0")
    fun observeCount(): Flow<Int>

    /** Highest position in use, or -1 when there are no accounts (new accounts are appended after it). */
    @Query("SELECT COALESCE(MAX(sortOrder), -1) FROM totp_accounts WHERE deleted = 0")
    suspend fun maxSortOrder(): Int
}
