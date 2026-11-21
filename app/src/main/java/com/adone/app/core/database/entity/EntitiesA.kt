package com.adone.app.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

/**
 * Conventions shared by EVERY table (relied on by backup, export, sync and soft delete):
 *  - id: UUID string primary key
 *  - createdAt / updatedAt: epoch millis
 *  - deleted: tombstone flag; user-facing queries filter deleted = 0
 * Money is stored in minor units (Long). Calendar dates are epoch days (Long). Enumerations are Strings.
 */
fun newId(): String = UUID.randomUUID().toString()
fun nowMillis(): Long = System.currentTimeMillis()

// ───────────────────────── Finance ─────────────────────────

object AccountType { const val CASH = "CASH"; const val BANK = "BANK"; const val CARD = "CARD"; const val WALLET = "WALLET"
    val all = listOf(CASH, BANK, CARD, WALLET) }
object TxType { const val INCOME = "INCOME"; const val EXPENSE = "EXPENSE"; const val TRANSFER = "TRANSFER"
    val all = listOf(EXPENSE, INCOME, TRANSFER) }

@Entity(tableName = "accounts")
data class Account(
    @PrimaryKey val id: String = newId(),
    val name: String,
    val type: String = AccountType.BANK,
    val openingBalanceMinor: Long = 0,
    val archived: Boolean = false,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

@Entity(tableName = "fin_categories")
data class FinCategory(
    @PrimaryKey val id: String = newId(),
    val name: String,
    /** TxType.INCOME or TxType.EXPENSE */
    val kind: String = TxType.EXPENSE,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

@Entity(tableName = "transactions", indices = [Index("accountId"), Index("date"), Index("categoryId")])
data class Transaction(
    @PrimaryKey val id: String = newId(),
    val accountId: String,
    /** Destination account, only for TRANSFER */
    val toAccountId: String? = null,
    val type: String = TxType.EXPENSE,
    /** Always positive */
    val amountMinor: Long,
    val categoryId: String? = null,
    val note: String = "",
    val date: Long,
    /** Set when another module posted this transaction (e.g. "travel", "vehicle") */
    val sourceModule: String? = null,
    val sourceId: String? = null,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

@Entity(tableName = "budgets", indices = [Index("categoryId"), Index("monthKey")])
data class Budget(
    @PrimaryKey val id: String = newId(),
    val categoryId: String,
    /** yyyymm, e.g. 202611 */
    val monthKey: Int,
    val limitMinor: Long,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

// ───────────────────────── Health & Fitness ─────────────────────────

object MetricType {
    const val WEIGHT = "WEIGHT"       // kg
    const val WATER = "WATER"         // ml
    const val SLEEP = "SLEEP"         // hours
    const val STEPS = "STEPS"         // count
    const val HEART_RATE = "HEART_RATE" // bpm
    const val BLOOD_PRESSURE = "BLOOD_PRESSURE" // value = systolic, value2 = diastolic
    val all = listOf(WEIGHT, WATER, SLEEP, STEPS, HEART_RATE, BLOOD_PRESSURE)
}

@Entity(tableName = "health_metrics", indices = [Index("type"), Index("date")])
data class HealthMetric(
    @PrimaryKey val id: String = newId(),
    val type: String,
    val value: Double,
    val value2: Double? = null,
    val date: Long,
    val note: String = "",
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

@Entity(tableName = "workouts", indices = [Index("date")])
data class Workout(
    @PrimaryKey val id: String = newId(),
    val name: String,
    /** e.g. Cardio, Strength, Yoga, Sport, Other */
    val kind: String = "Cardio",
    val durationMin: Int,
    val calories: Int = 0,
    val date: Long,
    val note: String = "",
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

// ───────────────────────── Habits ─────────────────────────

@Entity(tableName = "habits")
data class Habit(
    @PrimaryKey val id: String = newId(),
    val name: String,
    val description: String = "",
    /** Bitmask of ISO days: bit0 = Monday … bit6 = Sunday. 127 = every day. */
    val daysMask: Int = 127,
    val targetPerDay: Int = 1,
    /** Minute of day for the daily nudge, or null for none */
    val reminderMinute: Int? = null,
    val archived: Boolean = false,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

@Entity(tableName = "habit_checkins", indices = [Index("habitId"), Index("date")])
data class HabitCheckin(
    /** Deterministic id "<habitId>_<date>" so two devices merge the same day into one row */
    @PrimaryKey val id: String,
    val habitId: String,
    val date: Long,
    val count: Int = 1,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

// ───────────────────────── Calendar & Productivity ─────────────────────────

object Recurrence { const val NONE = "NONE"; const val DAILY = "DAILY"; const val WEEKLY = "WEEKLY"
    const val MONTHLY = "MONTHLY"; const val YEARLY = "YEARLY"
    val all = listOf(NONE, DAILY, WEEKLY, MONTHLY, YEARLY) }

@Entity(tableName = "events", indices = [Index("startMillis")])
data class CalendarEvent(
    @PrimaryKey val id: String = newId(),
    val title: String,
    val description: String = "",
    val location: String = "",
    val startMillis: Long,
    val endMillis: Long,
    val allDay: Boolean = false,
    /** Minutes before start to notify, or null for no reminder */
    val reminderMinutesBefore: Int? = null,
    val recurrence: String = Recurrence.NONE,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

@Entity(tableName = "tasks", indices = [Index("dueDate"), Index("done")])
data class TaskItem(
    @PrimaryKey val id: String = newId(),
    val title: String,
    val notes: String = "",
    val dueDate: Long? = null,
    /** Minute of day on dueDate for a reminder, or null */
    val dueMinute: Int? = null,
    /** 0 = low, 1 = normal, 2 = high */
    val priority: Int = 1,
    val project: String = "",
    /** Added in schema v3: parent task id for a sub-task, or null */
    val parentId: String? = null,
    /** Added in schema v3: section inside the project, "" for none */
    @androidx.room.ColumnInfo(defaultValue = "") val section: String = "",
    /** Added in schema v3: Recurrence.* - completing a repeating task schedules the next one */
    @androidx.room.ColumnInfo(defaultValue = "NONE") val recurrence: String = Recurrence.NONE,
    val done: Boolean = false,
    val completedAt: Long? = null,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

// ───────────────────────── Knowledge & Learning ─────────────────────────

@Entity(tableName = "notes")
data class Note(
    @PrimaryKey val id: String = newId(),
    val title: String,
    val content: String = "",
    /** Comma separated */
    val tags: String = "",
    val pinned: Boolean = false,
    /** Added in schema v3 */
    @androidx.room.ColumnInfo(defaultValue = "0") val archived: Boolean = false,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

object LearningStatus { const val PLANNED = "PLANNED"; const val IN_PROGRESS = "IN_PROGRESS"; const val DONE = "DONE"
    val all = listOf(PLANNED, IN_PROGRESS, DONE) }

@Entity(tableName = "learning_items")
data class LearningItem(
    @PrimaryKey val id: String = newId(),
    val title: String,
    /** Book, Course, Article, Video, Other */
    val kind: String = "Book",
    val author: String = "",
    /** Pages / lessons / chapters */
    val totalUnits: Int = 0,
    val doneUnits: Int = 0,
    val status: String = LearningStatus.PLANNED,
    val url: String = "",
    val notes: String = "",
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

@Entity(tableName = "flashcards", indices = [Index("deck"), Index("dueDate")])
data class Flashcard(
    @PrimaryKey val id: String = newId(),
    val deck: String,
    val front: String,
    val back: String,
    /** SM-2 ease factor */
    val ease: Double = 2.5,
    val intervalDays: Int = 0,
    val reps: Int = 0,
    val dueDate: Long,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

// ───────────────────────── Journal ─────────────────────────

@Entity(tableName = "journal_entries", indices = [Index("date")])
data class JournalEntry(
    @PrimaryKey val id: String = newId(),
    val date: Long,
    val title: String = "",
    val content: String,
    /** 1 (awful) … 5 (great) */
    val mood: Int = 3,
    val tags: String = "",
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

// ───────────────────────── Personal Vault ─────────────────────────

object VaultCategory { const val LOGIN = "LOGIN"; const val CARD = "CARD"; const val IDENTITY = "IDENTITY"; const val NOTE = "NOTE"
    val all = listOf(LOGIN, CARD, IDENTITY, NOTE) }

@Entity(tableName = "vault_items")
data class VaultItem(
    @PrimaryKey val id: String = newId(),
    val category: String = VaultCategory.LOGIN,
    /**
     * Base64(IV || AES-256-GCM ciphertext) of a JSON object holding ALL user content, including the title.
     * Nothing about a vault item is stored in plaintext except its category.
     */
    val cipher: String,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)
