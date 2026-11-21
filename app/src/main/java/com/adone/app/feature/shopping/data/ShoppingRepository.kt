package com.adone.app.feature.shopping.data

import com.adone.app.core.database.dao.ChoreDao
import com.adone.app.core.database.dao.InventoryItemDao
import com.adone.app.core.database.dao.ListCount
import com.adone.app.core.database.dao.ShoppingItemDao
import com.adone.app.core.database.dao.ShoppingListDao
import com.adone.app.core.database.entity.Chore
import com.adone.app.core.database.entity.InventoryItem
import com.adone.app.core.database.entity.ShoppingItem
import com.adone.app.core.database.entity.ShoppingList
import com.adone.app.core.di.AppContainer
import com.adone.app.core.reminders.ReminderCenter
import com.adone.app.core.ui.Routes
import com.adone.app.core.util.Dates
import com.adone.app.feature.shopping.domain.ChoreSchedule
import com.adone.app.feature.shopping.domain.Stock
import kotlinx.coroutines.flow.Flow

class ShoppingRepository(
    private val lists: ShoppingListDao,
    private val items: ShoppingItemDao,
    private val inventory: InventoryItemDao,
    private val chores: ChoreDao,
    private val reminders: ReminderCenter,
) {
    constructor(c: AppContainer) : this(
        c.db.shoppingListDao(), c.db.shoppingItemDao(), c.db.inventoryItemDao(), c.db.choreDao(), c.reminderCenter,
    )

    // ── lists ──
    fun observeLists(): Flow<List<ShoppingList>> = lists.observeAll()
    fun observeList(id: String): Flow<ShoppingList?> = lists.observe(id)
    fun observeCounts(): Flow<List<ListCount>> = items.observeCounts()
    suspend fun saveList(list: ShoppingList) = lists.save(list)

    /** Deleting a list also soft-deletes its items. */
    suspend fun deleteList(id: String) {
        lists.softDelete(id)
        items.softDeleteByList(id, System.currentTimeMillis())
    }

    // ── items ──
    fun observeItems(listId: String): Flow<List<ShoppingItem>> = items.observeForList(listId)
    suspend fun saveItem(item: ShoppingItem) = items.save(item)
    suspend fun deleteItem(id: String) = items.softDelete(id)
    suspend fun clearChecked(listId: String) = items.softDeleteChecked(listId, System.currentTimeMillis())

    /** Returns false when the list no longer exists or is archived. */
    suspend fun addToList(listId: String, name: String): Boolean {
        val list = lists.get(listId) ?: return false
        if (list.archived) return false
        items.save(ShoppingItem(listId = listId, name = name))
        return true
    }

    // ── inventory ──
    fun observeInventory(): Flow<List<InventoryItem>> = inventory.observeAll()
    suspend fun saveInventory(item: InventoryItem) = inventory.save(item)
    suspend fun deleteInventory(id: String) = inventory.softDelete(id)

    /** Re-reads the row first so quick repeated taps on +/− add up instead of overwriting each other. */
    suspend fun adjustInventory(id: String, delta: Double) {
        val current = inventory.get(id) ?: return
        val next = Stock.adjust(current.quantity, delta)
        if (next != current.quantity) inventory.save(current.copy(quantity = next))
    }

    // ── chores ──
    fun observeChores(): Flow<List<Chore>> = chores.observeAll()

    suspend fun saveChore(chore: Chore) {
        chores.save(chore)
        syncReminder(chore)
    }

    suspend fun deleteChore(id: String) {
        chores.softDelete(id)
        reminders.clearFor(Routes.SHOPPING, reminderId(id))
    }

    /** Repeating chores move to today + interval; a one-off chore is finished and therefore soft-deleted. */
    suspend fun markChoreDone(id: String, today: Long) {
        val chore = chores.get(id) ?: return
        val next = ChoreSchedule.nextDue(today, chore.intervalDays)
        if (next == null) {
            chores.save(chore.copy(lastDoneDate = today))
            deleteChore(id)
        } else {
            saveChore(chore.copy(lastDoneDate = today, nextDueDate = next))
        }
    }

    private fun reminderId(choreId: String) = "chore:$choreId"

    /** One reminder at 09:00 on the due date. A time that has already passed simply clears the reminder. */
    private suspend fun syncReminder(chore: Chore) {
        reminders.setFor(
            Routes.SHOPPING, reminderId(chore.id),
            title = chore.title, note = "Chore due today",
            triggerAt = Dates.toMillis(chore.nextDueDate, ChoreSchedule.REMINDER_MINUTE_OF_DAY),
            // Saved after the morning reminder time on its due day: remind shortly instead of never.
            ifPast = if (chore.nextDueDate >= Dates.today()) System.currentTimeMillis() + 60_000 else null,
        )
    }
}
