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

data class CategorySum(val categoryId: String?, val total: Long)

@Dao
interface AccountDao {
    @Upsert
    suspend fun upsert(item: Account)

    @Upsert
    suspend fun upsertAll(items: List<Account>)

    suspend fun save(item: Account) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE accounts SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM accounts WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): Account?

    @Query("SELECT * FROM accounts WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<Account?>

    @Query("SELECT * FROM accounts WHERE deleted = 0 ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<Account>>

    @Query("SELECT * FROM accounts WHERE deleted = 0 ORDER BY name COLLATE NOCASE")
    suspend fun getAll(): List<Account>

}

@Dao
interface FinCategoryDao {
    @Upsert
    suspend fun upsert(item: FinCategory)

    @Upsert
    suspend fun upsertAll(items: List<FinCategory>)

    suspend fun save(item: FinCategory) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE fin_categories SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM fin_categories WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): FinCategory?

    @Query("SELECT * FROM fin_categories WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<FinCategory?>

    @Query("SELECT * FROM fin_categories WHERE deleted = 0 ORDER BY kind, name COLLATE NOCASE")
    fun observeAll(): Flow<List<FinCategory>>

    @Query("SELECT * FROM fin_categories WHERE deleted = 0 ORDER BY kind, name COLLATE NOCASE")
    suspend fun getAll(): List<FinCategory>

    @Query("SELECT COUNT(*) FROM fin_categories")
    suspend fun countAny(): Int
}

@Dao
interface TransactionDao {
    @Upsert
    suspend fun upsert(item: Transaction)

    @Upsert
    suspend fun upsertAll(items: List<Transaction>)

    suspend fun save(item: Transaction) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE transactions SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM transactions WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): Transaction?

    @Query("SELECT * FROM transactions WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<Transaction?>

    @Query("SELECT * FROM transactions WHERE deleted = 0 ORDER BY date DESC, createdAt DESC")
    fun observeAll(): Flow<List<Transaction>>

    @Query("SELECT * FROM transactions WHERE deleted = 0 ORDER BY date DESC, createdAt DESC")
    suspend fun getAll(): List<Transaction>

    @Query("SELECT * FROM transactions WHERE deleted = 0 AND date BETWEEN :from AND :to ORDER BY date DESC, createdAt DESC")
    fun observeBetween(from: Long, to: Long): Flow<List<Transaction>>

    @Query("SELECT * FROM transactions WHERE deleted = 0 AND (accountId = :accountId OR toAccountId = :accountId) ORDER BY date DESC, createdAt DESC")
    fun observeByAccount(accountId: String): Flow<List<Transaction>>

    @Query("SELECT COALESCE(SUM(amountMinor), 0) FROM transactions WHERE deleted = 0 AND type = :type AND date BETWEEN :from AND :to")
    fun observeSum(type: String, from: Long, to: Long): Flow<Long>

    @Query("SELECT categoryId AS categoryId, SUM(amountMinor) AS total FROM transactions WHERE deleted = 0 AND type = :type AND date BETWEEN :from AND :to GROUP BY categoryId")
    fun observeCategorySums(type: String, from: Long, to: Long): Flow<List<CategorySum>>

    @Query("SELECT * FROM transactions WHERE deleted = 0 AND sourceModule = :sourceModule AND sourceId = :sourceId LIMIT 1")
    suspend fun getBySource(sourceModule: String, sourceId: String): Transaction?

    @Query("UPDATE transactions SET deleted = 1, updatedAt = :now WHERE deleted = 0 AND (accountId = :accountId OR toAccountId = :accountId)")
    suspend fun softDeleteByAccount(accountId: String, now: Long)

    @Query("UPDATE transactions SET categoryId = NULL, updatedAt = :now WHERE deleted = 0 AND categoryId = :categoryId")
    suspend fun clearCategory(categoryId: String, now: Long)

    /** Live transactions posted by another module (e.g. "travel"), so that module can show what is still in Finance. */
    @Query("SELECT * FROM transactions WHERE deleted = 0 AND sourceModule = :sourceModule")
    fun observeBySourceModule(sourceModule: String): Flow<List<Transaction>>
}

@Dao
interface BudgetDao {
    @Upsert
    suspend fun upsert(item: Budget)

    @Upsert
    suspend fun upsertAll(items: List<Budget>)

    suspend fun save(item: Budget) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE budgets SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM budgets WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): Budget?

    @Query("SELECT * FROM budgets WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<Budget?>

    @Query("SELECT * FROM budgets WHERE deleted = 0 ORDER BY monthKey DESC")
    fun observeAll(): Flow<List<Budget>>

    @Query("SELECT * FROM budgets WHERE deleted = 0 ORDER BY monthKey DESC")
    suspend fun getAll(): List<Budget>

    @Query("SELECT * FROM budgets WHERE deleted = 0 AND monthKey = :monthKey")
    fun observeForMonth(monthKey: Int): Flow<List<Budget>>

    @Query("SELECT * FROM budgets WHERE deleted = 0 AND monthKey = :monthKey AND categoryId = :categoryId LIMIT 1")
    suspend fun getFor(monthKey: Int, categoryId: String): Budget?

    @Query("UPDATE budgets SET deleted = 1, updatedAt = :now WHERE deleted = 0 AND categoryId = :categoryId")
    suspend fun softDeleteByCategory(categoryId: String, now: Long)
}
