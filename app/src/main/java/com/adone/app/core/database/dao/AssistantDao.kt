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
interface ReminderDao {
    @Upsert
    suspend fun upsert(item: Reminder)

    @Upsert
    suspend fun upsertAll(items: List<Reminder>)

    suspend fun save(item: Reminder) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE reminders SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM reminders WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): Reminder?

    @Query("SELECT * FROM reminders WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<Reminder?>

    @Query("SELECT * FROM reminders WHERE deleted = 0 ORDER BY done ASC, triggerAt ASC")
    fun observeAll(): Flow<List<Reminder>>

    @Query("SELECT * FROM reminders WHERE deleted = 0 ORDER BY done ASC, triggerAt ASC")
    suspend fun getAll(): List<Reminder>

    @Query("SELECT * FROM reminders WHERE deleted = 0 AND done = 0 ORDER BY triggerAt ASC")
    fun observePending(): Flow<List<Reminder>>

    @Query("SELECT * FROM reminders WHERE deleted = 0 AND done = 0 ORDER BY triggerAt ASC")
    suspend fun getPending(): List<Reminder>

    @Query("SELECT * FROM reminders WHERE deleted = 0 AND sourceModule = :sourceModule ORDER BY done ASC, triggerAt ASC")
    fun observeBySourceModule(sourceModule: String): Flow<List<Reminder>>

    @Query("SELECT * FROM reminders WHERE deleted = 0 AND sourceModule = :sourceModule AND sourceId = :sourceId")
    suspend fun getBySource(sourceModule: String, sourceId: String): List<Reminder>

    /** Includes tombstoned and completed rows; used by the alarm receiver. */
    @Query("SELECT * FROM reminders WHERE id = :id")
    suspend fun getRaw(id: String): Reminder?
}

@Dao
interface InboxItemDao {
    @Upsert
    suspend fun upsert(item: InboxItem)

    @Upsert
    suspend fun upsertAll(items: List<InboxItem>)

    suspend fun save(item: InboxItem) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE inbox_items SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM inbox_items WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): InboxItem?

    @Query("SELECT * FROM inbox_items WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<InboxItem?>

    @Query("SELECT * FROM inbox_items WHERE deleted = 0 ORDER BY processed ASC, createdAt DESC")
    fun observeAll(): Flow<List<InboxItem>>

    @Query("SELECT * FROM inbox_items WHERE deleted = 0 ORDER BY processed ASC, createdAt DESC")
    suspend fun getAll(): List<InboxItem>

    @Query("SELECT COUNT(*) FROM inbox_items WHERE deleted = 0 AND processed = 0")
    fun observeOpenCount(): Flow<Int>
}
