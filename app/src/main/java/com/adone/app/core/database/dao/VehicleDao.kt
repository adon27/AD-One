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
interface VehicleDao {
    @Upsert
    suspend fun upsert(item: Vehicle)

    @Upsert
    suspend fun upsertAll(items: List<Vehicle>)

    suspend fun save(item: Vehicle) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE vehicles SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM vehicles WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): Vehicle?

    @Query("SELECT * FROM vehicles WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<Vehicle?>

    @Query("SELECT * FROM vehicles WHERE deleted = 0 ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<Vehicle>>

    @Query("SELECT * FROM vehicles WHERE deleted = 0 ORDER BY name COLLATE NOCASE")
    suspend fun getAll(): List<Vehicle>

}

@Dao
interface FuelLogDao {
    @Upsert
    suspend fun upsert(item: FuelLog)

    @Upsert
    suspend fun upsertAll(items: List<FuelLog>)

    suspend fun save(item: FuelLog) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE fuel_logs SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM fuel_logs WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): FuelLog?

    @Query("SELECT * FROM fuel_logs WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<FuelLog?>

    @Query("SELECT * FROM fuel_logs WHERE deleted = 0 ORDER BY date DESC, odometerKm DESC")
    fun observeAll(): Flow<List<FuelLog>>

    @Query("SELECT * FROM fuel_logs WHERE deleted = 0 ORDER BY date DESC, odometerKm DESC")
    suspend fun getAll(): List<FuelLog>

    @Query("SELECT * FROM fuel_logs WHERE deleted = 0 AND vehicleId = :vehicleId ORDER BY odometerKm ASC")
    fun observeForVehicle(vehicleId: String): Flow<List<FuelLog>>

    @Query("UPDATE fuel_logs SET deleted = 1, updatedAt = :now WHERE deleted = 0 AND vehicleId = :vehicleId")
    suspend fun softDeleteByVehicle(vehicleId: String, now: Long)
}

@Dao
interface ServiceRecordDao {
    @Upsert
    suspend fun upsert(item: ServiceRecord)

    @Upsert
    suspend fun upsertAll(items: List<ServiceRecord>)

    suspend fun save(item: ServiceRecord) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE service_records SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM service_records WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): ServiceRecord?

    @Query("SELECT * FROM service_records WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<ServiceRecord?>

    @Query("SELECT * FROM service_records WHERE deleted = 0 ORDER BY date DESC")
    fun observeAll(): Flow<List<ServiceRecord>>

    @Query("SELECT * FROM service_records WHERE deleted = 0 ORDER BY date DESC")
    suspend fun getAll(): List<ServiceRecord>

    @Query("SELECT * FROM service_records WHERE deleted = 0 AND vehicleId = :vehicleId ORDER BY date DESC")
    fun observeForVehicle(vehicleId: String): Flow<List<ServiceRecord>>

    @Query("UPDATE service_records SET deleted = 1, updatedAt = :now WHERE deleted = 0 AND vehicleId = :vehicleId")
    suspend fun softDeleteByVehicle(vehicleId: String, now: Long)
}

@Dao
interface VehicleDocDao {
    @Upsert
    suspend fun upsert(item: VehicleDoc)

    @Upsert
    suspend fun upsertAll(items: List<VehicleDoc>)

    suspend fun save(item: VehicleDoc) = upsert(item.copy(updatedAt = System.currentTimeMillis()))

    @Query("UPDATE vehicle_docs SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDeleteAt(id: String, now: Long)

    suspend fun softDelete(id: String) = softDeleteAt(id, System.currentTimeMillis())

    @Query("SELECT * FROM vehicle_docs WHERE id = :id AND deleted = 0")
    suspend fun get(id: String): VehicleDoc?

    @Query("SELECT * FROM vehicle_docs WHERE id = :id AND deleted = 0")
    fun observe(id: String): Flow<VehicleDoc?>

    @Query("SELECT * FROM vehicle_docs WHERE deleted = 0 ORDER BY expiryDate ASC")
    fun observeAll(): Flow<List<VehicleDoc>>

    @Query("SELECT * FROM vehicle_docs WHERE deleted = 0 ORDER BY expiryDate ASC")
    suspend fun getAll(): List<VehicleDoc>

    @Query("SELECT * FROM vehicle_docs WHERE deleted = 0 AND vehicleId = :vehicleId ORDER BY expiryDate ASC")
    fun observeForVehicle(vehicleId: String): Flow<List<VehicleDoc>>

    @Query("SELECT * FROM vehicle_docs WHERE deleted = 0 AND vehicleId = :vehicleId")
    suspend fun getForVehicle(vehicleId: String): List<VehicleDoc>

    @Query("UPDATE vehicle_docs SET deleted = 1, updatedAt = :now WHERE deleted = 0 AND vehicleId = :vehicleId")
    suspend fun softDeleteByVehicle(vehicleId: String, now: Long)
}
