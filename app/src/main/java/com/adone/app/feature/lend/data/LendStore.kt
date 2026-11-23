package com.adone.app.feature.lend.data

import android.content.Context
import com.adone.app.core.database.entity.Person
import com.adone.app.core.database.entity.newId
import com.adone.app.core.di.AppContainer
import com.adone.app.core.util.Dates
import com.adone.app.core.util.JsonFileStore
import com.adone.app.core.util.Money
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.lend.domain.Direction
import com.adone.app.feature.lend.domain.LendData
import com.adone.app.feature.lend.domain.LendEntry
import com.adone.app.feature.lend.domain.LendJson
import com.adone.app.feature.lend.domain.LendMath
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Storage of Split & Lend: one JSON file, `files/lend/lend.json` (no database table).
 * "Erase all data" calls [forget]; a backup copies the folder ([FOLDER]) and calls [reload] after a restore.
 */
object LendStore {
    /** Folder under the app's files directory that holds everything this feature stores. */
    const val FOLDER = "lend"

    val store = JsonFileStore(
        folder = FOLDER, fileName = "lend.json", empty = LendData(),
        maxBytes = 8L * 1024 * 1024, decode = LendJson::decode, encode = LendJson::encode,
    )

    /** Erases every entry. Never throws. */
    fun forget(context: Context) = store.forget(context)

    suspend fun reload(context: Context) { store.reload(context) }
}

/**
 * Entries, part payments and one reminder per open entry that has a due date.
 * Functions that write throw IOException when the file cannot be saved; the view model reports that.
 */
class LendRepository(private val c: AppContainer) {
    private val context: Context get() = c.appContext
    private val store = LendStore.store

    fun observe(): Flow<LendData> = store.observe(context)

    /** People from Relationships, to pick a name from. Read-only. */
    fun observePeople(): Flow<List<Person>> = c.db.personDao().observeAll().map { it.take(MAX_PEOPLE_OFFERED) }

    /** Adds or replaces the entries and returns how many of them are stored afterwards. */
    suspend fun save(entries: List<LendEntry>): Int {
        val after = store.update(context) { LendMath.upsert(it, entries) }
        val stored = after.entries.filter { e -> entries.any { it.id == e.id } }
        stored.forEach { syncReminder(it) }
        return stored.size
    }

    suspend fun delete(entryId: String) {
        store.update(context) { LendMath.delete(it, entryId) }
        safelyOrNull { c.reminderCenter.clearFor(MODULE, entryId) }
    }

    /** Records a part payment. Returns a sentence saying why not, or null when it was recorded. */
    suspend fun settle(entryId: String, amountMinor: Long, date: Long, note: String): String? {
        var error: String? = "This entry no longer exists."
        val after = store.update(context) { data ->
            val entry = data.entries.firstOrNull { it.id == entryId } ?: return@update data
            error = LendMath.settleError(entry, amountMinor)
            val settled = LendMath.settle(entry, newId(), amountMinor, date, note, System.currentTimeMillis()) ?: return@update data
            LendData(data.entries.map { if (it.id == entryId) settled else it })
        }
        after.entries.firstOrNull { it.id == entryId }?.let { syncReminder(it) }
        return error
    }

    suspend fun removeSettlement(entryId: String, settlementId: String) {
        val after = store.update(context) { data ->
            val entry = data.entries.firstOrNull { it.id == entryId } ?: return@update data
            val changed = LendMath.removeSettlement(entry, settlementId, System.currentTimeMillis())
            if (changed === entry) data else LendData(data.entries.map { if (it.id == entryId) changed else it })
        }
        after.entries.firstOrNull { it.id == entryId }?.let { syncReminder(it) }
    }

    private suspend fun syncReminder(entry: LendEntry) {
        safelyOrNull {
            val due = entry.dueDate
            if (due == null || entry.isSettled) {
                c.reminderCenter.clearFor(MODULE, entry.id)
                return@safelyOrNull
            }
            val symbol = safelyOrNull { c.settings.settings.first().currencySymbol } ?: "₹"
            val amount = Money.format(entry.outstandingMinor, symbol)
            // A due date that has already passed is dropped by ReminderCenter, which also clears the old alarm.
            c.reminderCenter.setFor(
                MODULE, entry.id,
                title = if (entry.direction == Direction.I_OWE) "You owe ${entry.person} $amount" else "${entry.person} owes you $amount",
                note = "Due ${Dates.formatDate(due)}" + (if (entry.note.isBlank()) "" else " · ${entry.note.take(80)}"),
                triggerAt = Dates.toMillis(due, REMINDER_MINUTE),
            )
        }
    }

    companion object {
        /** Route of the feature; also the `sourceModule` of its reminders. */
        const val MODULE = "lend"
        const val REMINDER_MINUTE = 9 * 60
        const val MAX_PEOPLE_OFFERED = 300
    }
}
