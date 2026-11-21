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
interface VaultItemDao {
    @Upsert
    suspend fun upsert(item: VaultItem)

    @Upsert
    suspend fun upsertAll(items: List<VaultItem>)

    suspend fun save(item: VaultItem) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE vault_items SET deleted = 1, cipher = '', updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM vault_items WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): VaultItem?

    @Query("SELECT * FROM vault_items WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<VaultItem?>

    @Query("SELECT * FROM vault_items WHERE deleted = 0 ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<VaultItem>>

    @Query("SELECT * FROM vault_items WHERE deleted = 0 ORDER BY createdAt DESC")
    suspend fun getAll(): List<VaultItem>

    @Query("SELECT COUNT(*) FROM vault_items WHERE deleted = 0")
    fun observeCount(): Flow<Int>

    /** Tombstones every item (used by "Reset vault" after the Keystore key was invalidated). */
    @Query("UPDATE vault_items SET deleted = 1, cipher = '', updatedAt = :now WHERE deleted = 0")
    suspend fun softDeleteAll(now: Long)

    /** Physically removes every local vault row WITHOUT leaving tombstones, so a local reset can never delete items on other synced devices. */
    @Query("DELETE FROM vault_items")
    suspend fun hardDeleteAllLocal()
}
