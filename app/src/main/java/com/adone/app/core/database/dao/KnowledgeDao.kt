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
interface NoteDao {
    @Upsert
    suspend fun upsert(item: Note)

    @Upsert
    suspend fun upsertAll(items: List<Note>)

    suspend fun save(item: Note) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE notes SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM notes WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): Note?

    @Query("SELECT * FROM notes WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<Note?>

    @Query("SELECT * FROM notes WHERE deleted = 0 ORDER BY pinned DESC, updatedAt DESC")
    fun observeAll(): Flow<List<Note>>

    @Query("SELECT * FROM notes WHERE deleted = 0 ORDER BY pinned DESC, updatedAt DESC")
    suspend fun getAll(): List<Note>

}

@Dao
interface LearningItemDao {
    @Upsert
    suspend fun upsert(item: LearningItem)

    @Upsert
    suspend fun upsertAll(items: List<LearningItem>)

    suspend fun save(item: LearningItem) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE learning_items SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM learning_items WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): LearningItem?

    @Query("SELECT * FROM learning_items WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<LearningItem?>

    @Query("SELECT * FROM learning_items WHERE deleted = 0 ORDER BY status, title COLLATE NOCASE")
    fun observeAll(): Flow<List<LearningItem>>

    @Query("SELECT * FROM learning_items WHERE deleted = 0 ORDER BY status, title COLLATE NOCASE")
    suspend fun getAll(): List<LearningItem>

}

@Dao
interface FlashcardDao {
    @Upsert
    suspend fun upsert(item: Flashcard)

    @Upsert
    suspend fun upsertAll(items: List<Flashcard>)

    suspend fun save(item: Flashcard) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE flashcards SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM flashcards WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): Flashcard?

    @Query("SELECT * FROM flashcards WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<Flashcard?>

    @Query("SELECT * FROM flashcards WHERE deleted = 0 ORDER BY deck COLLATE NOCASE, createdAt ASC")
    fun observeAll(): Flow<List<Flashcard>>

    @Query("SELECT * FROM flashcards WHERE deleted = 0 ORDER BY deck COLLATE NOCASE, createdAt ASC")
    suspend fun getAll(): List<Flashcard>

    @Query("SELECT * FROM flashcards WHERE deleted = 0 AND dueDate <= :today ORDER BY dueDate ASC")
    fun observeDue(today: Long): Flow<List<Flashcard>>

    @Query("SELECT * FROM flashcards WHERE deleted = 0 AND deck = :deck ORDER BY createdAt ASC")
    fun observeByDeck(deck: String): Flow<List<Flashcard>>

    @Query("SELECT COUNT(*) FROM flashcards WHERE deleted = 0 AND dueDate <= :today")
    fun observeDueCount(today: Long): Flow<Int>
}
