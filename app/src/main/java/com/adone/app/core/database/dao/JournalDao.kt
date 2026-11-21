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
interface JournalEntryDao {
    @Upsert
    suspend fun upsert(item: JournalEntry)

    @Upsert
    suspend fun upsertAll(items: List<JournalEntry>)

    suspend fun save(item: JournalEntry) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE journal_entries SET deleted = 1, title = '', content = '', tags = '', updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM journal_entries WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): JournalEntry?

    @Query("SELECT * FROM journal_entries WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<JournalEntry?>

    @Query("SELECT * FROM journal_entries WHERE deleted = 0 ORDER BY date DESC, createdAt DESC")
    fun observeAll(): Flow<List<JournalEntry>>

    @Query("SELECT * FROM journal_entries WHERE deleted = 0 ORDER BY date DESC, createdAt DESC")
    suspend fun getAll(): List<JournalEntry>

    @Query("SELECT * FROM journal_entries WHERE deleted = 0 AND date BETWEEN :from AND :to ORDER BY date DESC, createdAt DESC")
    fun observeBetween(from: Long, to: Long): Flow<List<JournalEntry>>

    @Query("SELECT COUNT(*) FROM journal_entries WHERE deleted = 0 AND date = :date")
    fun observeCountForDate(date: Long): Flow<Int>
}
