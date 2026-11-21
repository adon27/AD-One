package com.adone.app.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.adone.app.core.database.entity.*
import kotlinx.coroutines.flow.Flow

@Dao
interface ReceiptDao {
    @Upsert
    suspend fun upsert(item: Receipt)

    @Upsert
    suspend fun upsertAll(items: List<Receipt>)

    suspend fun save(item: Receipt) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE receipts SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM receipts WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): Receipt?

    @Query("SELECT * FROM receipts WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<Receipt?>

    @Query("SELECT * FROM receipts WHERE deleted = 0 ORDER BY date DESC, createdAt DESC")
    fun observeAll(): Flow<List<Receipt>>

    @Query("SELECT * FROM receipts WHERE deleted = 0 ORDER BY date DESC, createdAt DESC")
    suspend fun getAll(): List<Receipt>

    @Query("SELECT * FROM receipts WHERE deleted = 0 AND date BETWEEN :from AND :to ORDER BY date DESC, createdAt DESC")
    fun observeBetween(from: Long, to: Long): Flow<List<Receipt>>
}

@Dao
interface ReceiptItemDao {
    @Upsert
    suspend fun upsert(item: ReceiptItem)

    @Upsert
    suspend fun upsertAll(items: List<ReceiptItem>)

    suspend fun save(item: ReceiptItem) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE receipt_items SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM receipt_items WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): ReceiptItem?

    @Query("SELECT * FROM receipt_items WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<ReceiptItem?>

    @Query("SELECT * FROM receipt_items WHERE deleted = 0 ORDER BY receiptId, position ASC")
    fun observeAll(): Flow<List<ReceiptItem>>

    @Query("SELECT * FROM receipt_items WHERE deleted = 0 ORDER BY receiptId, position ASC")
    suspend fun getAll(): List<ReceiptItem>

    @Query("SELECT * FROM receipt_items WHERE deleted = 0 AND receiptId = :receiptId ORDER BY position ASC")
    fun observeForReceipt(receiptId: String): Flow<List<ReceiptItem>>

    @Query("SELECT * FROM receipt_items WHERE deleted = 0 AND receiptId = :receiptId ORDER BY position ASC")
    suspend fun getForReceipt(receiptId: String): List<ReceiptItem>

    @Query("UPDATE receipt_items SET deleted = 1, updatedAt = :now WHERE deleted = 0 AND receiptId = :receiptId")
    suspend fun softDeleteByReceipt(receiptId: String, now: Long)
}
