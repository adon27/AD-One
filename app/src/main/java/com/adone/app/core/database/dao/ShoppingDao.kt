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

data class ListCount(val listId: String, val total: Int, val checked: Int)

@Dao
interface ShoppingListDao {
    @Upsert
    suspend fun upsert(item: ShoppingList)

    @Upsert
    suspend fun upsertAll(items: List<ShoppingList>)

    suspend fun save(item: ShoppingList) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE shopping_lists SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM shopping_lists WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): ShoppingList?

    @Query("SELECT * FROM shopping_lists WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<ShoppingList?>

    @Query("SELECT * FROM shopping_lists WHERE deleted = 0 ORDER BY archived, createdAt DESC")
    fun observeAll(): Flow<List<ShoppingList>>

    @Query("SELECT * FROM shopping_lists WHERE deleted = 0 ORDER BY archived, createdAt DESC")
    suspend fun getAll(): List<ShoppingList>

}

@Dao
interface ShoppingItemDao {
    @Upsert
    suspend fun upsert(item: ShoppingItem)

    @Upsert
    suspend fun upsertAll(items: List<ShoppingItem>)

    suspend fun save(item: ShoppingItem) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE shopping_items SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM shopping_items WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): ShoppingItem?

    @Query("SELECT * FROM shopping_items WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<ShoppingItem?>

    @Query("SELECT * FROM shopping_items WHERE deleted = 0 ORDER BY checked ASC, createdAt ASC")
    fun observeAll(): Flow<List<ShoppingItem>>

    @Query("SELECT * FROM shopping_items WHERE deleted = 0 ORDER BY checked ASC, createdAt ASC")
    suspend fun getAll(): List<ShoppingItem>

    @Query("SELECT * FROM shopping_items WHERE deleted = 0 AND listId = :listId ORDER BY checked ASC, createdAt ASC")
    fun observeForList(listId: String): Flow<List<ShoppingItem>>

    @Query("SELECT listId AS listId, COUNT(*) AS total, COALESCE(SUM(checked), 0) AS checked FROM shopping_items WHERE deleted = 0 GROUP BY listId")
    fun observeCounts(): Flow<List<ListCount>>

    @Query("UPDATE shopping_items SET deleted = 1, updatedAt = :now WHERE deleted = 0 AND listId = :listId")
    suspend fun softDeleteByList(listId: String, now: Long)

    @Query("UPDATE shopping_items SET deleted = 1, updatedAt = :now WHERE deleted = 0 AND listId = :listId AND checked = 1")
    suspend fun softDeleteChecked(listId: String, now: Long)
}

@Dao
interface InventoryItemDao {
    @Upsert
    suspend fun upsert(item: InventoryItem)

    @Upsert
    suspend fun upsertAll(items: List<InventoryItem>)

    suspend fun save(item: InventoryItem) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE home_inventory SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM home_inventory WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): InventoryItem?

    @Query("SELECT * FROM home_inventory WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<InventoryItem?>

    @Query("SELECT * FROM home_inventory WHERE deleted = 0 ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<InventoryItem>>

    @Query("SELECT * FROM home_inventory WHERE deleted = 0 ORDER BY name COLLATE NOCASE")
    suspend fun getAll(): List<InventoryItem>

}

@Dao
interface ChoreDao {
    @Upsert
    suspend fun upsert(item: Chore)

    @Upsert
    suspend fun upsertAll(items: List<Chore>)

    suspend fun save(item: Chore) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE home_chores SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM home_chores WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): Chore?

    @Query("SELECT * FROM home_chores WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<Chore?>

    @Query("SELECT * FROM home_chores WHERE deleted = 0 ORDER BY nextDueDate ASC")
    fun observeAll(): Flow<List<Chore>>

    @Query("SELECT * FROM home_chores WHERE deleted = 0 ORDER BY nextDueDate ASC")
    suspend fun getAll(): List<Chore>

    @Query("SELECT * FROM home_chores WHERE deleted = 0 AND nextDueDate <= :date ORDER BY nextDueDate ASC")
    fun observeDueThrough(date: Long): Flow<List<Chore>>
}
