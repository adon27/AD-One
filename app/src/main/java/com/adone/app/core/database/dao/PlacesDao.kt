package com.adone.app.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.adone.app.core.database.entity.*
import kotlinx.coroutines.flow.Flow

@Dao
interface SavedPlaceDao {
    @Upsert
    suspend fun upsert(item: SavedPlace)

    @Upsert
    suspend fun upsertAll(items: List<SavedPlace>)

    suspend fun save(item: SavedPlace) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE saved_places SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM saved_places WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): SavedPlace?

    @Query("SELECT * FROM saved_places WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<SavedPlace?>

    @Query("SELECT * FROM saved_places WHERE deleted = 0 ORDER BY kind, name COLLATE NOCASE")
    fun observeAll(): Flow<List<SavedPlace>>

    @Query("SELECT * FROM saved_places WHERE deleted = 0 ORDER BY kind, name COLLATE NOCASE")
    suspend fun getAll(): List<SavedPlace>

}

@Dao
interface WeatherLocationDao {
    @Upsert
    suspend fun upsert(item: WeatherLocation)

    @Upsert
    suspend fun upsertAll(items: List<WeatherLocation>)

    suspend fun save(item: WeatherLocation) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE weather_locations SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM weather_locations WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): WeatherLocation?

    @Query("SELECT * FROM weather_locations WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<WeatherLocation?>

    @Query("SELECT * FROM weather_locations WHERE deleted = 0 ORDER BY isDefault DESC, name COLLATE NOCASE")
    fun observeAll(): Flow<List<WeatherLocation>>

    @Query("SELECT * FROM weather_locations WHERE deleted = 0 ORDER BY isDefault DESC, name COLLATE NOCASE")
    suspend fun getAll(): List<WeatherLocation>

    @Query("SELECT * FROM weather_locations WHERE deleted = 0 AND isDefault = 1 LIMIT 1")
    fun observeDefault(): Flow<WeatherLocation?>

    @Query("UPDATE weather_locations SET isDefault = 0, updatedAt = :now WHERE deleted = 0 AND isDefault = 1")
    suspend fun clearDefault(now: Long)
}
