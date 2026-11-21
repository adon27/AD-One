package com.adone.app.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.adone.app.core.database.entity.*
import kotlinx.coroutines.flow.Flow

@Dao
interface DocumentFileDao {
    @Upsert
    suspend fun upsert(item: DocumentFile)

    @Upsert
    suspend fun upsertAll(items: List<DocumentFile>)

    suspend fun save(item: DocumentFile) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE documents SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM documents WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): DocumentFile?

    @Query("SELECT * FROM documents WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<DocumentFile?>

    @Query("SELECT * FROM documents WHERE deleted = 0 ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DocumentFile>>

    @Query("SELECT * FROM documents WHERE deleted = 0 ORDER BY createdAt DESC")
    suspend fun getAll(): List<DocumentFile>

    @Query("SELECT * FROM documents WHERE deleted = 0 AND kind = :kind ORDER BY createdAt DESC")
    fun observeByKind(kind: String): Flow<List<DocumentFile>>

    /** File names still referenced by a live row; used to clean up orphaned files. */
    @Query("SELECT fileName FROM documents WHERE deleted = 0")
    suspend fun liveFileNames(): List<String>
}
