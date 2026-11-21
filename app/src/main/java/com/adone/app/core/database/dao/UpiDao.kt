package com.adone.app.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.adone.app.core.database.entity.*
import kotlinx.coroutines.flow.Flow

@Dao
interface UpiPaymentDao {
    @Upsert
    suspend fun upsert(item: UpiPayment)

    @Upsert
    suspend fun upsertAll(items: List<UpiPayment>)

    suspend fun save(item: UpiPayment) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE upi_payments SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM upi_payments WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): UpiPayment?

    @Query("SELECT * FROM upi_payments WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<UpiPayment?>

    @Query("SELECT * FROM upi_payments WHERE deleted = 0 ORDER BY date DESC, createdAt DESC")
    fun observeAll(): Flow<List<UpiPayment>>

    @Query("SELECT * FROM upi_payments WHERE deleted = 0 ORDER BY date DESC, createdAt DESC")
    suspend fun getAll(): List<UpiPayment>

    @Query("SELECT * FROM upi_payments WHERE deleted = 0 AND status = :status ORDER BY date DESC, createdAt DESC")
    fun observeByStatus(status: String): Flow<List<UpiPayment>>

    @Query("SELECT * FROM upi_payments WHERE deleted = 0 AND txnRef = :txnRef LIMIT 1")
    suspend fun getByRef(txnRef: String): UpiPayment?
}
