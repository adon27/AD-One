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

data class LastContact(val personId: String, val lastDate: Long)

@Dao
interface PersonDao {
    @Upsert
    suspend fun upsert(item: Person)

    @Upsert
    suspend fun upsertAll(items: List<Person>)

    suspend fun save(item: Person) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE people SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM people WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): Person?

    @Query("SELECT * FROM people WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<Person?>

    @Query("SELECT * FROM people WHERE deleted = 0 ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<Person>>

    @Query("SELECT * FROM people WHERE deleted = 0 ORDER BY name COLLATE NOCASE")
    suspend fun getAll(): List<Person>

}

@Dao
interface InteractionDao {
    @Upsert
    suspend fun upsert(item: Interaction)

    @Upsert
    suspend fun upsertAll(items: List<Interaction>)

    suspend fun save(item: Interaction) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE interactions SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM interactions WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): Interaction?

    @Query("SELECT * FROM interactions WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<Interaction?>

    @Query("SELECT * FROM interactions WHERE deleted = 0 ORDER BY date DESC, createdAt DESC")
    fun observeAll(): Flow<List<Interaction>>

    @Query("SELECT * FROM interactions WHERE deleted = 0 ORDER BY date DESC, createdAt DESC")
    suspend fun getAll(): List<Interaction>

    @Query("SELECT * FROM interactions WHERE deleted = 0 AND personId = :personId ORDER BY date DESC, createdAt DESC")
    fun observeForPerson(personId: String): Flow<List<Interaction>>

    @Query("SELECT personId AS personId, MAX(date) AS lastDate FROM interactions WHERE deleted = 0 GROUP BY personId")
    fun observeLastContacts(): Flow<List<LastContact>>

    @Query("UPDATE interactions SET deleted = 1, updatedAt = :now WHERE deleted = 0 AND personId = :personId")
    suspend fun softDeleteByPerson(personId: String, now: Long)
}
