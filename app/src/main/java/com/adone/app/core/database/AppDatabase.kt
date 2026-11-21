package com.adone.app.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.adone.app.core.database.dao.*
import com.adone.app.core.database.entity.*

@Database(
    entities = [
        Account::class,
        FinCategory::class,
        Transaction::class,
        Budget::class,
        HealthMetric::class,
        Workout::class,
        Habit::class,
        HabitCheckin::class,
        CalendarEvent::class,
        TaskItem::class,
        Note::class,
        LearningItem::class,
        Flashcard::class,
        JournalEntry::class,
        VaultItem::class,
        Person::class,
        Interaction::class,
        Vehicle::class,
        FuelLog::class,
        ServiceRecord::class,
        VehicleDoc::class,
        ShoppingList::class,
        ShoppingItem::class,
        InventoryItem::class,
        Chore::class,
        Trip::class,
        ItineraryItem::class,
        PackingItem::class,
        TripExpense::class,
        Reminder::class,
        InboxItem::class,
        EmergencyContact::class,
        SafetyProfile::class,
        SafetyCheckin::class,
        FocusSession::class,
        AppLimit::class,
        UpiPayment::class,
        Receipt::class,
        ReceiptItem::class,
        TotpAccount::class,
        WalletCard::class,
        DocumentFile::class,
        Recording::class,
        SavedPlace::class,
        WeatherLocation::class,
    ],
    version = AppDatabase.VERSION,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun finCategoryDao(): FinCategoryDao
    abstract fun transactionDao(): TransactionDao
    abstract fun budgetDao(): BudgetDao
    abstract fun healthMetricDao(): HealthMetricDao
    abstract fun workoutDao(): WorkoutDao
    abstract fun habitDao(): HabitDao
    abstract fun habitCheckinDao(): HabitCheckinDao
    abstract fun eventDao(): EventDao
    abstract fun taskDao(): TaskDao
    abstract fun noteDao(): NoteDao
    abstract fun learningItemDao(): LearningItemDao
    abstract fun flashcardDao(): FlashcardDao
    abstract fun journalEntryDao(): JournalEntryDao
    abstract fun vaultItemDao(): VaultItemDao
    abstract fun personDao(): PersonDao
    abstract fun interactionDao(): InteractionDao
    abstract fun vehicleDao(): VehicleDao
    abstract fun fuelLogDao(): FuelLogDao
    abstract fun serviceRecordDao(): ServiceRecordDao
    abstract fun vehicleDocDao(): VehicleDocDao
    abstract fun shoppingListDao(): ShoppingListDao
    abstract fun shoppingItemDao(): ShoppingItemDao
    abstract fun inventoryItemDao(): InventoryItemDao
    abstract fun choreDao(): ChoreDao
    abstract fun tripDao(): TripDao
    abstract fun itineraryItemDao(): ItineraryItemDao
    abstract fun packingItemDao(): PackingItemDao
    abstract fun tripExpenseDao(): TripExpenseDao
    abstract fun reminderDao(): ReminderDao
    abstract fun inboxItemDao(): InboxItemDao
    abstract fun emergencyContactDao(): EmergencyContactDao
    abstract fun safetyProfileDao(): SafetyProfileDao
    abstract fun safetyCheckinDao(): SafetyCheckinDao
    abstract fun focusSessionDao(): FocusSessionDao
    abstract fun appLimitDao(): AppLimitDao
    abstract fun upiPaymentDao(): UpiPaymentDao
    abstract fun receiptDao(): ReceiptDao
    abstract fun receiptItemDao(): ReceiptItemDao
    abstract fun totpAccountDao(): TotpAccountDao
    abstract fun walletCardDao(): WalletCardDao
    abstract fun documentFileDao(): DocumentFileDao
    abstract fun recordingDao(): RecordingDao
    abstract fun savedPlaceDao(): SavedPlaceDao
    abstract fun weatherLocationDao(): WeatherLocationDao
    abstract fun summaryDao(): SummaryDao

    companion object {
        const val VERSION = 3
        const val NAME = "adone.db"

        /** Every user-data table. Drives generic backup, export, sync and tombstone purge. */
        val TABLES: List<String> = listOf(
            "accounts",
            "fin_categories",
            "transactions",
            "budgets",
            "health_metrics",
            "workouts",
            "habits",
            "habit_checkins",
            "events",
            "tasks",
            "notes",
            "learning_items",
            "flashcards",
            "journal_entries",
            "vault_items",
            "people",
            "interactions",
            "vehicles",
            "fuel_logs",
            "service_records",
            "vehicle_docs",
            "shopping_lists",
            "shopping_items",
            "home_inventory",
            "home_chores",
            "trips",
            "itinerary_items",
            "packing_items",
            "trip_expenses",
            "reminders",
            "inbox_items",
            "emergency_contacts",
            "safety_profile",
            "safety_checkins",
            "focus_sessions",
            "app_limits",
            "upi_payments",
            "receipts",
            "receipt_items",
            "totp_accounts",
            "wallet_cards",
            "documents",
            "recordings",
            "saved_places",
            "weather_locations",
        )

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, NAME)
                .addMigrations(*Migrations.ALL)
                .build()

        fun inMemory(context: Context): AppDatabase =
            Room.inMemoryDatabaseBuilder(context.applicationContext, AppDatabase::class.java)
                .allowMainThreadQueries()
                .build()
    }
}
