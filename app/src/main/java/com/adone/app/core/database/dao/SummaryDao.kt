package com.adone.app.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** One row of a global search result. [module] matches a route in core.ui.Routes. */
data class SearchHit(
    val module: String,
    val id: String,
    val title: String,
    val subtitle: String,
    val updatedAt: Long,
)

/** Cross-module read-only queries used by global search and the dashboard. The vault is never searched. */
@Dao
interface SummaryDao {

    @Query(
        """
        SELECT 'finance' AS module, id, note AS title, 'Transaction' AS subtitle, updatedAt FROM transactions WHERE deleted = 0 AND note LIKE :q ESCAPE '\'
        UNION ALL SELECT 'finance', id, name, 'Account', updatedAt FROM accounts WHERE deleted = 0 AND name LIKE :q ESCAPE '\'
        UNION ALL SELECT 'health', id, name, 'Workout', updatedAt FROM workouts WHERE deleted = 0 AND (name LIKE :q ESCAPE '\' OR note LIKE :q ESCAPE '\')
        UNION ALL SELECT 'habits', id, name, 'Habit', updatedAt FROM habits WHERE deleted = 0 AND (name LIKE :q ESCAPE '\' OR description LIKE :q ESCAPE '\')
        UNION ALL SELECT 'calendar', id, title, 'Event', updatedAt FROM events WHERE deleted = 0 AND (title LIKE :q ESCAPE '\' OR description LIKE :q ESCAPE '\' OR location LIKE :q ESCAPE '\')
        UNION ALL SELECT 'calendar', id, title, 'Task', updatedAt FROM tasks WHERE deleted = 0 AND (title LIKE :q ESCAPE '\' OR notes LIKE :q ESCAPE '\' OR project LIKE :q ESCAPE '\')
        UNION ALL SELECT 'knowledge', id, title, 'Note', updatedAt FROM notes WHERE deleted = 0 AND (title LIKE :q ESCAPE '\' OR content LIKE :q ESCAPE '\' OR tags LIKE :q ESCAPE '\')
        UNION ALL SELECT 'knowledge', id, title, 'Learning', updatedAt FROM learning_items WHERE deleted = 0 AND (title LIKE :q ESCAPE '\' OR author LIKE :q ESCAPE '\' OR notes LIKE :q ESCAPE '\')
        UNION ALL SELECT 'knowledge', id, front, 'Flashcard', updatedAt FROM flashcards WHERE deleted = 0 AND (front LIKE :q ESCAPE '\' OR back LIKE :q ESCAPE '\')
        UNION ALL SELECT 'relationships', id, name, 'Person', updatedAt FROM people WHERE deleted = 0 AND (name LIKE :q ESCAPE '\' OR notes LIKE :q ESCAPE '\' OR phone LIKE :q ESCAPE '\')
        UNION ALL SELECT 'vehicle', id, name, 'Vehicle', updatedAt FROM vehicles WHERE deleted = 0 AND (name LIKE :q ESCAPE '\' OR plate LIKE :q ESCAPE '\' OR model LIKE :q ESCAPE '\')
        UNION ALL SELECT 'shopping', id, name, 'Shopping item', updatedAt FROM shopping_items WHERE deleted = 0 AND name LIKE :q ESCAPE '\'
        UNION ALL SELECT 'shopping', id, name, 'Home inventory', updatedAt FROM home_inventory WHERE deleted = 0 AND (name LIKE :q ESCAPE '\' OR location LIKE :q ESCAPE '\')
        UNION ALL SELECT 'shopping', id, title, 'Chore', updatedAt FROM home_chores WHERE deleted = 0 AND title LIKE :q ESCAPE '\'
        UNION ALL SELECT 'travel', id, name, 'Trip', updatedAt FROM trips WHERE deleted = 0 AND (name LIKE :q ESCAPE '\' OR destination LIKE :q ESCAPE '\')
        UNION ALL SELECT 'travel', id, title, 'Itinerary', updatedAt FROM itinerary_items WHERE deleted = 0 AND (title LIKE :q ESCAPE '\' OR location LIKE :q ESCAPE '\')
        UNION ALL SELECT 'assistant', id, title, 'Reminder', updatedAt FROM reminders WHERE deleted = 0 AND sourceModule = 'assistant' AND (title LIKE :q ESCAPE '\' OR note LIKE :q ESCAPE '\')
        UNION ALL SELECT 'assistant', id, text, 'Inbox', updatedAt FROM inbox_items WHERE deleted = 0 AND text LIKE :q ESCAPE '\'
        UNION ALL SELECT 'vehicle', id, kind, 'Service record', updatedAt FROM service_records WHERE deleted = 0 AND (kind LIKE :q ESCAPE '\' OR note LIKE :q ESCAPE '\')
        UNION ALL SELECT 'vehicle', id, kind, 'Vehicle document', updatedAt FROM vehicle_docs WHERE deleted = 0 AND (kind LIKE :q ESCAPE '\' OR number LIKE :q ESCAPE '\')
        UNION ALL SELECT 'shopping', id, name, 'Shopping list', updatedAt FROM shopping_lists WHERE deleted = 0 AND name LIKE :q ESCAPE '\'
        UNION ALL SELECT 'travel', id, name, 'Packing item', updatedAt FROM packing_items WHERE deleted = 0 AND name LIKE :q ESCAPE '\'
        UNION ALL SELECT 'travel', id, note, 'Trip expense', updatedAt FROM trip_expenses WHERE deleted = 0 AND note != '' AND (note LIKE :q ESCAPE '\' OR category LIKE :q ESCAPE '\')
        UNION ALL SELECT 'health', id, type, 'Health entry', updatedAt FROM health_metrics WHERE deleted = 0 AND note != '' AND note LIKE :q ESCAPE '\'
        UNION ALL SELECT 'relationships', id, note, 'Contact log', updatedAt FROM interactions WHERE deleted = 0 AND note != '' AND note LIKE :q ESCAPE '\'
        UNION ALL SELECT 'wellbeing', id, label, 'Focus session', updatedAt FROM focus_sessions WHERE deleted = 0 AND label != '' AND label LIKE :q ESCAPE '\'
        UNION ALL SELECT 'safety', id, name, 'Emergency contact', updatedAt FROM emergency_contacts WHERE deleted = 0 AND (name LIKE :q ESCAPE '\' OR phone LIKE :q ESCAPE '\')
        UNION ALL SELECT 'receipts', id, merchant, 'Receipt', updatedAt FROM receipts WHERE deleted = 0 AND (merchant LIKE :q ESCAPE '\' OR note LIKE :q ESCAPE '\' OR receiptNumber LIKE :q ESCAPE '\' OR address LIKE :q ESCAPE '\' OR rawText LIKE :q ESCAPE '\')
        UNION ALL SELECT 'receipts', id, name, 'Receipt item', updatedAt FROM receipt_items WHERE deleted = 0 AND name LIKE :q ESCAPE '\'
        UNION ALL SELECT 'upi', id, CASE WHEN payeeName = '' THEN payeeVpa ELSE payeeName END, 'UPI payment', updatedAt FROM upi_payments WHERE deleted = 0 AND (payeeName LIKE :q ESCAPE '\' OR payeeVpa LIKE :q ESCAPE '\' OR note LIKE :q ESCAPE '\')
        UNION ALL SELECT 'places', id, name, 'Saved place', updatedAt FROM saved_places WHERE deleted = 0 AND (name LIKE :q ESCAPE '\' OR address LIKE :q ESCAPE '\' OR note LIKE :q ESCAPE '\')
        UNION ALL SELECT 'recorder', id, title, 'Recording', updatedAt FROM recordings WHERE deleted = 0 AND (title LIKE :q ESCAPE '\' OR note LIKE :q ESCAPE '\')
        UNION ALL SELECT CASE kind WHEN 'PDF' THEN 'pdftools' WHEN 'IMAGE' THEN 'imagetools' ELSE 'scanner' END, id, title, 'Document', updatedAt FROM documents WHERE deleted = 0 AND (title LIKE :q ESCAPE '\' OR textContent LIKE :q ESCAPE '\')
        UNION ALL SELECT 'weather', id, name, 'Weather place', updatedAt FROM weather_locations WHERE deleted = 0 AND (name LIKE :q ESCAPE '\' OR region LIKE :q ESCAPE '\')
        ORDER BY updatedAt DESC LIMIT 200
        """
    )
    suspend fun search(q: String): List<SearchHit>

    /** Journal is searched separately so it can be excluded while the journal lock is on. */
    @Query(
        """
        SELECT 'journal' AS module, id, CASE WHEN title = '' THEN substr(content, 1, 60) ELSE title END AS title,
               'Journal' AS subtitle, updatedAt
        FROM journal_entries WHERE deleted = 0 AND (title LIKE :q ESCAPE '\' OR content LIKE :q ESCAPE '\' OR tags LIKE :q ESCAPE '\')
        ORDER BY updatedAt DESC LIMIT 50
        """
    )
    suspend fun searchJournal(q: String): List<SearchHit>

    @Query("SELECT COUNT(*) FROM tasks WHERE deleted = 0 AND done = 0")
    fun observeOpenTaskCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM habits WHERE deleted = 0 AND archived = 0")
    fun observeActiveHabitCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM home_inventory WHERE deleted = 0 AND minQuantity > 0 AND quantity <= minQuantity")
    fun observeLowStockCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM shopping_items WHERE deleted = 0 AND checked = 0")
    fun observeOpenShoppingCount(): Flow<Int>
}
