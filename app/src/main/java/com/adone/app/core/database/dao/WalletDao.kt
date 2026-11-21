package com.adone.app.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.adone.app.core.database.entity.*
import kotlinx.coroutines.flow.Flow

@Dao
interface WalletCardDao {
    @Upsert
    suspend fun upsert(item: WalletCard)

    @Upsert
    suspend fun upsertAll(items: List<WalletCard>)

    suspend fun save(item: WalletCard) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE wallet_cards SET deleted = 1, cipher = '', updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM wallet_cards WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): WalletCard?

    @Query("SELECT * FROM wallet_cards WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<WalletCard?>

    @Query("SELECT * FROM wallet_cards WHERE deleted = 0 ORDER BY sortOrder ASC, createdAt ASC")
    fun observeAll(): Flow<List<WalletCard>>

    @Query("SELECT * FROM wallet_cards WHERE deleted = 0 ORDER BY sortOrder ASC, createdAt ASC")
    suspend fun getAll(): List<WalletCard>

    @Query("SELECT COUNT(*) FROM wallet_cards WHERE deleted = 0")
    fun observeCount(): Flow<Int>
}
