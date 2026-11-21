package com.adone.app.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// ───────────────────────── Relationships ─────────────────────────

@Entity(tableName = "people")
data class Person(
    @PrimaryKey val id: String = newId(),
    val name: String,
    /** Family, Friend, Colleague, Partner, Other */
    val relation: String = "Friend",
    val phone: String = "",
    val email: String = "",
    val birthdayMonth: Int? = null,
    val birthdayDay: Int? = null,
    val birthYear: Int? = null,
    /** Desired contact cadence in days, or null */
    val keepInTouchDays: Int? = null,
    val notes: String = "",
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

@Entity(tableName = "interactions", indices = [Index("personId"), Index("date")])
data class Interaction(
    @PrimaryKey val id: String = newId(),
    val personId: String,
    val date: Long,
    /** Call, Message, Meeting, Gift, Other */
    val kind: String = "Call",
    val note: String = "",
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

// ───────────────────────── Vehicle Manager ─────────────────────────

@Entity(tableName = "vehicles")
data class Vehicle(
    @PrimaryKey val id: String = newId(),
    val name: String,
    val make: String = "",
    val model: String = "",
    val year: Int? = null,
    val plate: String = "",
    /** Petrol, Diesel, CNG, Electric, Hybrid */
    val fuelType: String = "Petrol",
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

@Entity(tableName = "fuel_logs", indices = [Index("vehicleId"), Index("date")])
data class FuelLog(
    @PrimaryKey val id: String = newId(),
    val vehicleId: String,
    val date: Long,
    val odometerKm: Double,
    /** Litres, or kWh for electric */
    val quantity: Double,
    val costMinor: Long,
    val fullTank: Boolean = true,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

@Entity(tableName = "service_records", indices = [Index("vehicleId"), Index("date")])
data class ServiceRecord(
    @PrimaryKey val id: String = newId(),
    val vehicleId: String,
    val date: Long,
    val odometerKm: Double? = null,
    val kind: String,
    val costMinor: Long = 0,
    val note: String = "",
    val nextDueDate: Long? = null,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

@Entity(tableName = "vehicle_docs", indices = [Index("vehicleId"), Index("expiryDate")])
data class VehicleDoc(
    @PrimaryKey val id: String = newId(),
    val vehicleId: String,
    /** Insurance, Pollution, Registration, Permit, Other */
    val kind: String,
    val number: String = "",
    val expiryDate: Long,
    val remindDaysBefore: Int = 15,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

// ───────────────────────── Shopping & Home ─────────────────────────

@Entity(tableName = "shopping_lists")
data class ShoppingList(
    @PrimaryKey val id: String = newId(),
    val name: String,
    val archived: Boolean = false,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

@Entity(tableName = "shopping_items", indices = [Index("listId")])
data class ShoppingItem(
    @PrimaryKey val id: String = newId(),
    val listId: String,
    val name: String,
    val quantity: Double = 1.0,
    val unit: String = "",
    val estPriceMinor: Long = 0,
    val checked: Boolean = false,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

@Entity(tableName = "home_inventory")
data class InventoryItem(
    @PrimaryKey val id: String = newId(),
    val name: String,
    val location: String = "",
    val quantity: Double = 1.0,
    /** Low-stock threshold */
    val minQuantity: Double = 0.0,
    val expiryDate: Long? = null,
    val note: String = "",
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

@Entity(tableName = "home_chores", indices = [Index("nextDueDate")])
data class Chore(
    @PrimaryKey val id: String = newId(),
    val title: String,
    /** Repeat interval in days; 0 = one-off */
    val intervalDays: Int = 7,
    val lastDoneDate: Long? = null,
    val nextDueDate: Long,
    val note: String = "",
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

// ───────────────────────── Travel ─────────────────────────

@Entity(tableName = "trips", indices = [Index("startDate")])
data class Trip(
    @PrimaryKey val id: String = newId(),
    val name: String,
    val destination: String = "",
    val startDate: Long,
    val endDate: Long,
    val budgetMinor: Long = 0,
    val notes: String = "",
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

@Entity(tableName = "itinerary_items", indices = [Index("tripId"), Index("date")])
data class ItineraryItem(
    @PrimaryKey val id: String = newId(),
    val tripId: String,
    val date: Long,
    val minuteOfDay: Int? = null,
    val title: String,
    /** Flight, Train, Stay, Activity, Food, Other */
    val kind: String = "Activity",
    val location: String = "",
    val confirmation: String = "",
    val note: String = "",
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

@Entity(tableName = "packing_items", indices = [Index("tripId")])
data class PackingItem(
    @PrimaryKey val id: String = newId(),
    val tripId: String,
    val name: String,
    val quantity: Int = 1,
    val packed: Boolean = false,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

@Entity(tableName = "trip_expenses", indices = [Index("tripId")])
data class TripExpense(
    @PrimaryKey val id: String = newId(),
    val tripId: String,
    val date: Long,
    val amountMinor: Long,
    val category: String = "Other",
    val note: String = "",
    /** Finance transaction created for this expense, if the user chose to post it */
    val postedTransactionId: String? = null,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

// ───────────────────────── Personal Assistant (shared reminder store) ─────────────────────────

object Repeat { const val NONE = "NONE"; const val DAILY = "DAILY"; const val WEEKLY = "WEEKLY"
    const val MONTHLY = "MONTHLY"; const val YEARLY = "YEARLY"
    val all = listOf(NONE, DAILY, WEEKLY, MONTHLY, YEARLY) }

/**
 * The single source of truth for everything that must notify the user at a time.
 * The Assistant module creates user reminders (sourceModule = "assistant"); other modules
 * create linked reminders through ReminderCenter with their own sourceModule / sourceId.
 */
@Entity(tableName = "reminders", indices = [Index("triggerAt"), Index(value = ["sourceModule", "sourceId"])])
data class Reminder(
    @PrimaryKey val id: String = newId(),
    val title: String,
    val note: String = "",
    val triggerAt: Long,
    val repeat: String = Repeat.NONE,
    val done: Boolean = false,
    /** Last time a notification was posted for this reminder */
    val lastFiredAt: Long? = null,
    /** Added in schema v2: first occurrence of a repeating series; later occurrences are computed from it. */
    val anchorAt: Long? = null,
    val sourceModule: String = "assistant",
    val sourceId: String? = null,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

@Entity(tableName = "inbox_items")
data class InboxItem(
    @PrimaryKey val id: String = newId(),
    val text: String,
    val processed: Boolean = false,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

// ───────────────────────── Personal Safety ─────────────────────────

@Entity(tableName = "emergency_contacts")
data class EmergencyContact(
    @PrimaryKey val id: String = newId(),
    val name: String,
    val phone: String,
    val relation: String = "",
    /** Lower number = called first */
    val priority: Int = 1,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

/** Single-row table: id is always [SafetyProfile.ID]. */
@Entity(tableName = "safety_profile")
data class SafetyProfile(
    @PrimaryKey val id: String = ID,
    val bloodGroup: String = "",
    val allergies: String = "",
    val medications: String = "",
    val conditions: String = "",
    val notes: String = "",
    val sosMessage: String = "I need help. This is my last known location:",
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
) { companion object { const val ID = "profile" } }

object CheckinStatus { const val ACTIVE = "ACTIVE"; const val CONFIRMED = "CONFIRMED"; const val MISSED = "MISSED" }

@Entity(tableName = "safety_checkins", indices = [Index("deadlineAt")])
data class SafetyCheckin(
    @PrimaryKey val id: String = newId(),
    val label: String,
    val startedAt: Long,
    val deadlineAt: Long,
    val status: String = CheckinStatus.ACTIVE,
    /** Added in schema v2: the user dismissed the "missed check-in" alert. */
    @androidx.room.ColumnInfo(defaultValue = "0") val acknowledged: Boolean = false,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

// ───────────────────────── Digital Wellbeing ─────────────────────────

@Entity(tableName = "focus_sessions", indices = [Index("startedAt")])
data class FocusSession(
    @PrimaryKey val id: String = newId(),
    val label: String = "",
    val startedAt: Long,
    val plannedMinutes: Int,
    val actualMinutes: Int = 0,
    val completed: Boolean = false,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

@Entity(tableName = "app_limits", indices = [Index(value = ["packageName"])])
data class AppLimit(
    @PrimaryKey val id: String = newId(),
    val packageName: String,
    val appLabel: String,
    val dailyLimitMinutes: Int,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)
