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
interface EventDao {
    @Upsert
    suspend fun upsert(item: CalendarEvent)

    @Upsert
    suspend fun upsertAll(items: List<CalendarEvent>)

    suspend fun save(item: CalendarEvent) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE events SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM events WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): CalendarEvent?

    @Query("SELECT * FROM events WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<CalendarEvent?>

    @Query("SELECT * FROM events WHERE deleted = 0 ORDER BY startMillis ASC")
    fun observeAll(): Flow<List<CalendarEvent>>

    @Query("SELECT * FROM events WHERE deleted = 0 ORDER BY startMillis ASC")
    suspend fun getAll(): List<CalendarEvent>

    /** Non-recurring events overlapping [from, to). */
    @Query("SELECT * FROM events WHERE deleted = 0 AND recurrence = 'NONE' AND startMillis < :to AND endMillis >= :from ORDER BY startMillis ASC")
    fun observeBetween(from: Long, to: Long): Flow<List<CalendarEvent>>

    /** Recurring events that started before [to]; occurrences are expanded in the domain layer. */
    @Query("SELECT * FROM events WHERE deleted = 0 AND recurrence != 'NONE' AND startMillis < :to ORDER BY startMillis ASC")
    fun observeRecurringBefore(to: Long): Flow<List<CalendarEvent>>
}

@Dao
interface TaskDao {
    @Upsert
    suspend fun upsert(item: TaskItem)

    @Upsert
    suspend fun upsertAll(items: List<TaskItem>)

    suspend fun save(item: TaskItem) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE tasks SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM tasks WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): TaskItem?

    @Query("SELECT * FROM tasks WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<TaskItem?>

    @Query("SELECT * FROM tasks WHERE deleted = 0 ORDER BY done ASC, (dueDate IS NULL) ASC, dueDate ASC, priority DESC, createdAt DESC")
    fun observeAll(): Flow<List<TaskItem>>

    @Query("SELECT * FROM tasks WHERE deleted = 0 ORDER BY done ASC, (dueDate IS NULL) ASC, dueDate ASC, priority DESC, createdAt DESC")
    suspend fun getAll(): List<TaskItem>

    @Query("SELECT * FROM tasks WHERE deleted = 0 AND done = 0 ORDER BY (dueDate IS NULL) ASC, dueDate ASC, priority DESC")
    fun observeOpen(): Flow<List<TaskItem>>

    @Query("SELECT * FROM tasks WHERE deleted = 0 AND done = 0 AND dueDate IS NOT NULL AND dueDate <= :date ORDER BY dueDate ASC, priority DESC")
    fun observeOpenDueThrough(date: Long): Flow<List<TaskItem>>

    @Query("SELECT * FROM tasks WHERE deleted = 0 AND dueDate BETWEEN :from AND :to ORDER BY dueDate ASC")
    fun observeDueBetween(from: Long, to: Long): Flow<List<TaskItem>>

    // ── Added for the phase-2 tasks upgrade (sub-tasks, projects, clear completed) ──

    /** Sub-tasks of [parentId], oldest first. */
    @Query("SELECT * FROM tasks WHERE deleted = 0 AND parentId = :parentId ORDER BY createdAt ASC")
    suspend fun getChildren(parentId: String): List<TaskItem>

    @Query("UPDATE tasks SET deleted = 1, updatedAt = :now WHERE parentId = :parentId AND deleted = 0")
    suspend fun softDeleteByParent(parentId: String, now: Long)

    @Query("SELECT * FROM tasks WHERE deleted = 0 AND done = 1")
    suspend fun getCompleted(): List<TaskItem>
}
