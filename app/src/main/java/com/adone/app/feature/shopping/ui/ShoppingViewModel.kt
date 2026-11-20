package com.adone.app.feature.shopping.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.Chore
import com.adone.app.core.database.entity.InventoryItem
import com.adone.app.core.database.entity.ShoppingItem
import com.adone.app.core.database.entity.ShoppingList
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Money
import com.adone.app.core.util.Validate
import com.adone.app.feature.shopping.data.ShoppingRepository
import com.adone.app.feature.shopping.domain.ChoreSchedule
import com.adone.app.feature.shopping.domain.LineItem
import com.adone.app.feature.shopping.domain.ListTotals
import com.adone.app.feature.shopping.domain.ShoppingMath
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class ListRowState(val list: ShoppingList, val total: Int, val checked: Int)

data class ShoppingUiState(
    val loading: Boolean = true,
    val today: Long = Dates.today(),
    val lists: List<ListRowState> = emptyList(),
    val inventory: List<InventoryItem> = emptyList(),
    val chores: List<Chore> = emptyList(),
)

data class ListFormErrors(val name: String? = null) { val ok get() = name == null }

data class InventoryFormErrors(
    val name: String? = null, val location: String? = null, val quantity: String? = null,
    val minQuantity: String? = null, val note: String? = null,
) {
    val ok get() = name == null && location == null && quantity == null && minQuantity == null && note == null
}

data class ChoreFormErrors(val title: String? = null, val interval: String? = null, val dueDate: String? = null, val note: String? = null) {
    val ok get() = title == null && interval == null && dueDate == null && note == null
}

class ShoppingViewModel(private val repo: ShoppingRepository) : ViewModel() {
    val state: StateFlow<ShoppingUiState> =
        combine(repo.observeLists(), repo.observeCounts(), repo.observeInventory(), repo.observeChores()) { lists, counts, inventory, chores ->
            val byList = counts.associateBy { it.listId }
            ShoppingUiState(
                loading = false,
                today = Dates.today(),
                lists = lists.map { ListRowState(it, byList[it.id]?.total ?: 0, byList[it.id]?.checked ?: 0) },
                inventory = inventory,
                chores = chores,
            )
        }.stateInVm(viewModelScope, ShoppingUiState())

    /** One-shot user message for the snackbar. */
    var notice by mutableStateOf<String?>(null)
        private set
    fun noticeShown() { notice = null }

    // ── lists ──

    fun saveList(existing: ShoppingList?, name: String): ListFormErrors {
        val errors = ListFormErrors(name = Validate.name(name, "List name", max = 60))
        if (!errors.ok) return errors
        val list = (existing ?: ShoppingList(name = name.trim())).copy(name = name.trim())
        viewModelScope.launch { repo.saveList(list) }
        return errors
    }

    fun setArchived(list: ShoppingList, archived: Boolean) = viewModelScope.launch { repo.saveList(list.copy(archived = archived)) }
    fun deleteList(id: String) = viewModelScope.launch { repo.deleteList(id) }

    // ── inventory ──

    fun saveInventory(
        existing: InventoryItem?, name: String, location: String, quantity: String, minQuantity: String, expiryDate: Long?, note: String,
    ): InventoryFormErrors {
        val errors = InventoryFormErrors(
            name = Validate.name(name, "Name", max = 80),
            location = Validate.maxLength(location.trim(), 60, "Location"),
            quantity = ShoppingMath.quantityError(quantity, "Quantity", allowZero = true),
            minQuantity = if (minQuantity.isBlank()) null else ShoppingMath.quantityError(minQuantity, "Minimum quantity", allowZero = true),
            note = Validate.maxLength(note.trim(), 300, "Note"),
        )
        if (!errors.ok) return errors
        val item = (existing ?: InventoryItem(name = name.trim())).copy(
            name = name.trim(), location = location.trim(),
            quantity = ShoppingMath.parseQuantity(quantity) ?: 0.0,
            minQuantity = ShoppingMath.parseQuantity(minQuantity) ?: 0.0,
            expiryDate = expiryDate, note = note.trim(),
        )
        viewModelScope.launch { repo.saveInventory(item) }
        return errors
    }

    fun adjustInventory(id: String, delta: Double) = viewModelScope.launch { repo.adjustInventory(id, delta) }
    fun deleteInventory(id: String) = viewModelScope.launch { repo.deleteInventory(id) }

    fun addToList(item: InventoryItem, list: ShoppingList) = viewModelScope.launch {
        notice = if (repo.addToList(list.id, item.name)) "\"${item.name}\" added to ${list.name}" else "That list is no longer available"
    }

    // ── chores ──

    fun saveChore(existing: Chore?, title: String, interval: String, dueDate: Long?, note: String): ChoreFormErrors {
        val errors = ChoreFormErrors(
            title = Validate.name(title, "Title", max = 80),
            interval = ChoreSchedule.intervalError(interval),
            dueDate = if (dueDate == null) "Next due date is required" else null,
            note = Validate.maxLength(note.trim(), 300, "Note"),
        )
        if (!errors.ok || dueDate == null) return errors
        val chore = (existing ?: Chore(title = title.trim(), nextDueDate = dueDate)).copy(
            title = title.trim(), intervalDays = interval.trim().toInt(), nextDueDate = dueDate, note = note.trim(),
        )
        viewModelScope.launch { repo.saveChore(chore) }
        return errors
    }

    fun markChoreDone(chore: Chore) = viewModelScope.launch {
        repo.markChoreDone(chore.id, Dates.today())
        notice = if (ChoreSchedule.isOneOff(chore.intervalDays)) "\"${chore.title}\" done" else "\"${chore.title}\" done — next in ${chore.intervalDays} day(s)"
    }

    fun deleteChore(id: String) = viewModelScope.launch { repo.deleteChore(id) }
}

// ───────────────────────── list detail ─────────────────────────

data class ListDetailUiState(
    val loading: Boolean = true,
    val list: ShoppingList? = null,
    val items: List<ShoppingItem> = emptyList(),
    val totals: ListTotals = ListTotals(),
)

data class ItemFormErrors(val name: String? = null, val quantity: String? = null, val unit: String? = null, val price: String? = null) {
    val ok get() = name == null && quantity == null && unit == null && price == null
}

class ShoppingListViewModel(private val repo: ShoppingRepository, private val listId: String) : ViewModel() {
    val state: StateFlow<ListDetailUiState> =
        combine(repo.observeList(listId), repo.observeItems(listId)) { list, items ->
            ListDetailUiState(
                loading = false, list = list, items = items,
                totals = ShoppingMath.totals(items.map { LineItem(it.quantity, it.estPriceMinor, it.checked) }),
            )
        }.stateInVm(viewModelScope, ListDetailUiState())

    fun saveItem(existing: ShoppingItem?, name: String, quantity: String, unit: String, price: String): ItemFormErrors {
        val errors = ItemFormErrors(
            name = Validate.name(name, "Item name", max = 80),
            quantity = ShoppingMath.quantityError(quantity),
            unit = Validate.maxLength(unit.trim(), 20, "Unit"),
            price = Validate.optionalAmount(price),
        )
        if (!errors.ok) return errors
        val item = (existing ?: ShoppingItem(listId = listId, name = name.trim())).copy(
            name = name.trim(), quantity = ShoppingMath.parseQuantity(quantity) ?: 1.0, unit = unit.trim(),
            estPriceMinor = if (price.isBlank()) 0 else Money.parse(price) ?: 0,
        )
        viewModelScope.launch { repo.saveItem(item) }
        return errors
    }

    fun setChecked(item: ShoppingItem, checked: Boolean) = viewModelScope.launch { repo.saveItem(item.copy(checked = checked)) }
    fun deleteItem(id: String) = viewModelScope.launch { repo.deleteItem(id) }
    fun clearChecked() = viewModelScope.launch { repo.clearChecked(listId) }
}
