package com.adone.app.feature.vehicle.data

import com.adone.app.core.database.dao.FuelLogDao
import com.adone.app.core.database.dao.ServiceRecordDao
import com.adone.app.core.database.dao.VehicleDao
import com.adone.app.core.database.dao.VehicleDocDao
import com.adone.app.core.database.entity.FuelLog
import com.adone.app.core.database.entity.ServiceRecord
import com.adone.app.core.database.entity.Vehicle
import com.adone.app.core.database.entity.VehicleDoc
import com.adone.app.core.di.AppContainer
import com.adone.app.core.reminders.ReminderCenter
import com.adone.app.core.ui.Routes
import com.adone.app.core.util.Dates
import com.adone.app.feature.vehicle.domain.DocRules
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

class VehicleRepository(
    private val vehicles: VehicleDao,
    private val fuel: FuelLogDao,
    private val services: ServiceRecordDao,
    private val docs: VehicleDocDao,
    private val reminders: ReminderCenter,
) {
    constructor(c: AppContainer) : this(c.db.vehicleDao(), c.db.fuelLogDao(), c.db.serviceRecordDao(), c.db.vehicleDocDao(), c.reminderCenter)

    fun observeVehicles(): Flow<List<Vehicle>> = vehicles.observeAll()
    fun observeVehicle(id: String): Flow<Vehicle?> = vehicles.observe(id)
    fun observeAllDocs(): Flow<List<VehicleDoc>> = docs.observeAll()
    fun observeFuel(vehicleId: String): Flow<List<FuelLog>> = fuel.observeForVehicle(vehicleId)
    fun observeServices(vehicleId: String): Flow<List<ServiceRecord>> = services.observeForVehicle(vehicleId)
    fun observeDocs(vehicleId: String): Flow<List<VehicleDoc>> = docs.observeForVehicle(vehicleId)

    // ── Vehicles ──

    suspend fun saveVehicle(vehicle: Vehicle) {
        vehicles.save(vehicle)
        // Reminder titles carry the vehicle name, so refresh them in case it was renamed.
        services.observeForVehicle(vehicle.id).first().forEach { syncServiceReminder(it, vehicle.name) }
        docs.getForVehicle(vehicle.id).forEach { syncDocReminder(it, vehicle.name) }
    }

    /** Soft-deletes the vehicle with its fuel logs, service records and documents, and clears their reminders. */
    suspend fun deleteVehicle(vehicleId: String) {
        val now = System.currentTimeMillis()
        services.observeForVehicle(vehicleId).first().forEach { reminders.clearFor(Routes.VEHICLE, it.id) }
        docs.getForVehicle(vehicleId).forEach { reminders.clearFor(Routes.VEHICLE, it.id) }
        fuel.softDeleteByVehicle(vehicleId, now)
        services.softDeleteByVehicle(vehicleId, now)
        docs.softDeleteByVehicle(vehicleId, now)
        vehicles.softDelete(vehicleId)
    }

    // ── Fuel ──

    suspend fun saveFuel(log: FuelLog) = fuel.save(log)
    suspend fun deleteFuel(id: String) = fuel.softDelete(id)

    // ── Service ──

    suspend fun saveService(record: ServiceRecord) {
        services.save(record)
        syncServiceReminder(record, vehicles.get(record.vehicleId)?.name)
    }

    suspend fun deleteService(id: String) {
        services.softDelete(id)
        reminders.clearFor(Routes.VEHICLE, id)
    }

    private suspend fun syncServiceReminder(record: ServiceRecord, vehicleName: String?) {
        val due = record.nextDueDate
        if (due == null) {
            reminders.clearFor(Routes.VEHICLE, record.id)
        } else {
            // A due date that has already passed is dropped by ReminderCenter, which also clears the old alarm.
            reminders.setFor(
                Routes.VEHICLE, record.id,
                title = "${vehicleName ?: "Vehicle"}: ${record.kind} due ${Dates.formatShort(due)}",
                note = "Next service was planned for ${Dates.formatDate(due)}",
                triggerAt = Dates.toMillis(due, DocRules.REMINDER_MINUTE),
            )
        }
    }

    // ── Documents ──

    suspend fun saveDoc(doc: VehicleDoc) {
        docs.save(doc)
        syncDocReminder(doc, vehicles.get(doc.vehicleId)?.name)
    }

    suspend fun deleteDoc(id: String) {
        docs.softDelete(id)
        reminders.clearFor(Routes.VEHICLE, id)
    }

    private suspend fun syncDocReminder(doc: VehicleDoc, vehicleName: String?) {
        reminders.setFor(
            Routes.VEHICLE, doc.id,
            title = "${vehicleName ?: "Vehicle"}: ${doc.kind} expires ${Dates.formatDate(doc.expiryDate)}",
            note = if (doc.number.isBlank()) "Renew it before it expires" else "No. ${doc.number} · renew it before it expires",
            triggerAt = Dates.toMillis(DocRules.reminderDay(doc.expiryDate, doc.remindDaysBefore), DocRules.REMINDER_MINUTE),
            // Reminder day already passed but the document is still valid: tell the user now rather than never.
            ifPast = if (doc.expiryDate >= Dates.today()) System.currentTimeMillis() + 60_000 else null,
        )
    }
}
