package com.adone.app.feature.shopping.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.adone.app.core.database.entity.Chore
import com.adone.app.core.database.entity.InventoryItem
import com.adone.app.core.database.entity.ShoppingList
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DateInput
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.NumberInput
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.util.Dates
import com.adone.app.feature.shopping.data.ShoppingRepository
import com.adone.app.feature.shopping.domain.ChoreDue
import com.adone.app.feature.shopping.domain.ChoreSchedule
import com.adone.app.feature.shopping.domain.ShoppingMath
import com.adone.app.feature.shopping.domain.Stock
import com.adone.app.feature.shopping.domain.StockLevel

private const val TAB_LISTS = 0
private const val TAB_INVENTORY = 1
private const val TAB_CHORES = 2
private val TAB_TITLES = listOf("Lists", "Inventory", "Chores")

private const val FILTER_ALL = "All"
private const val FILTER_LOW = "Low stock"
private const val FILTER_EXPIRING = "Expiring"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShoppingScreen(onBack: () -> Unit, onOpenList: (String) -> Unit) {
    val vm = adViewModel { ShoppingViewModel(ShoppingRepository(it)) }
    val state by vm.state.collectState()
    val snackbar = remember { SnackbarHostState() }

    var tab by rememberSaveable { mutableIntStateOf(TAB_LISTS) }
    var showCreate by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    var addToListId by rememberSaveable { mutableStateOf<String?>(null) }
    var inventoryFilter by rememberSaveable { mutableStateOf(FILTER_ALL) }

    val notice = vm.notice
    LaunchedEffect(notice) {
        if (notice != null) {
            snackbar.showSnackbar(notice)
            vm.noticeShown()
        }
    }

    val closeDialogs = { showCreate = false; editingId = null; deletingId = null; addToListId = null }

    ScreenScaffold(
        title = "Shopping & Home",
        onBack = onBack,
        snackbar = snackbar,
        fab = {
            AddFab(when (tab) { TAB_LISTS -> "New list"; TAB_INVENTORY -> "New item"; else -> "New chore" }) { showCreate = true }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            PrimaryTabRow(selectedTabIndex = tab, containerColor = AdColors.Black, contentColor = AdColors.Blue) {
                TAB_TITLES.forEachIndexed { index, title ->
                    Tab(
                        selected = tab == index, onClick = { closeDialogs(); tab = index },
                        text = { Text(title, maxLines = 1) },
                        selectedContentColor = AdColors.Blue, unselectedContentColor = AdColors.TextDim,
                        modifier = Modifier.testTag("tab_$title"),
                    )
                }
            }
            when {
                state.loading -> CenterMessage("Loading…")
                tab == TAB_LISTS -> ListsTab(
                    state.lists, onOpen = onOpenList, onEdit = { editingId = it }, onDelete = { deletingId = it },
                    onArchive = { list, archived -> vm.setArchived(list, archived) },
                )
                tab == TAB_INVENTORY -> InventoryTab(
                    state.inventory, state.today, inventoryFilter, onFilter = { inventoryFilter = it },
                    onAdjust = { id, delta -> vm.adjustInventory(id, delta) },
                    onEdit = { editingId = it }, onDelete = { deletingId = it }, onAddToList = { addToListId = it },
                )
                else -> ChoresTab(
                    state.chores, state.today, onDone = { vm.markChoreDone(it) },
                    onEdit = { editingId = it }, onDelete = { deletingId = it },
                )
            }
        }
    }

    when (tab) {
        TAB_LISTS -> {
            if (showCreate) ListForm(null, vm, onClose = { showCreate = false })
            state.lists.firstOrNull { it.list.id == editingId }?.let { ListForm(it.list, vm, onClose = { editingId = null }) }
            state.lists.firstOrNull { it.list.id == deletingId }?.let { row ->
                ConfirmDialog(
                    title = "Delete list?",
                    text = "\"${row.list.name}\" and its ${row.total} item(s) will be deleted.",
                    onConfirm = { vm.deleteList(row.list.id); deletingId = null },
                    onDismiss = { deletingId = null },
                )
            }
        }
        TAB_INVENTORY -> {
            if (showCreate) InventoryForm(null, vm, onClose = { showCreate = false })
            state.inventory.firstOrNull { it.id == editingId }?.let { InventoryForm(it, vm, onClose = { editingId = null }) }
            state.inventory.firstOrNull { it.id == deletingId }?.let { item ->
                ConfirmDialog(
                    title = "Delete item?",
                    text = "\"${item.name}\" will be removed from the inventory.",
                    onConfirm = { vm.deleteInventory(item.id); deletingId = null },
                    onDismiss = { deletingId = null },
                )
            }
            state.inventory.firstOrNull { it.id == addToListId }?.let { item ->
                AddToListDialog(item, state.lists.map { it.list }.filter { !it.archived }, vm, onClose = { addToListId = null })
            }
        }
        else -> {
            if (showCreate) ChoreForm(null, state.today, vm, onClose = { showCreate = false })
            state.chores.firstOrNull { it.id == editingId }?.let { ChoreForm(it, state.today, vm, onClose = { editingId = null }) }
            state.chores.firstOrNull { it.id == deletingId }?.let { chore ->
                ConfirmDialog(
                    title = "Delete chore?",
                    text = "\"${chore.title}\" and its reminder will be deleted.",
                    onConfirm = { vm.deleteChore(chore.id); deletingId = null },
                    onDismiss = { deletingId = null },
                )
            }
        }
    }
}

private val listPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp)

// ───────────────────────── lists ─────────────────────────

@Composable
private fun ListsTab(
    rows: List<ListRowState>,
    onOpen: (String) -> Unit,
    onEdit: (String) -> Unit,
    onDelete: (String) -> Unit,
    onArchive: (ShoppingList, Boolean) -> Unit,
) {
    if (rows.isEmpty()) {
        EmptyState(Icons.Filled.ShoppingCart, "No shopping lists", "Create a list, then add the things you need to buy.")
        return
    }
    val active = rows.filter { !it.list.archived }
    val archived = rows.filter { it.list.archived }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding) {
        if (active.isNotEmpty()) item(key = "h_active") { SectionHeader("Active") }
        items(active, key = { it.list.id }) { row ->
            ListRow(
                title = row.list.name, subtitle = countLabel(row),
                onClick = { onOpen(row.list.id) }, onEdit = { onEdit(row.list.id) }, onDelete = { onDelete(row.list.id) },
                extraMenu = listOf("Archive" to { onArchive(row.list, true) }),
            )
        }
        if (archived.isNotEmpty()) item(key = "h_archived") { SectionHeader("Archived") }
        items(archived, key = { it.list.id }) { row ->
            ListRow(
                title = row.list.name, subtitle = "Archived · " + countLabel(row),
                onClick = { onOpen(row.list.id) }, onEdit = { onEdit(row.list.id) }, onDelete = { onDelete(row.list.id) },
                extraMenu = listOf("Restore" to { onArchive(row.list, false) }),
            )
        }
    }
}

private fun countLabel(row: ListRowState): String = when {
    row.total == 0 -> "No items"
    row.checked == row.total -> "All ${row.total} checked"
    else -> "${row.checked} of ${row.total} checked"
}

@Composable
private fun ListForm(existing: ShoppingList?, vm: ShoppingViewModel, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(existing?.name ?: "") }
    var errors by remember { mutableStateOf(ListFormErrors()) }
    FormDialog(
        title = if (existing == null) "New list" else "Rename list",
        onDismiss = onClose,
        onSave = {
            errors = vm.saveList(existing, name)
            if (errors.ok) onClose()
        },
    ) {
        TextInput(name, { name = it }, "List name", error = errors.name, maxLength = 60)
    }
}

// ───────────────────────── inventory ─────────────────────────

@Composable
private fun InventoryTab(
    items: List<InventoryItem>,
    today: Long,
    filter: String,
    onFilter: (String) -> Unit,
    onAdjust: (String, Double) -> Unit,
    onEdit: (String) -> Unit,
    onDelete: (String) -> Unit,
    onAddToList: (String) -> Unit,
) {
    if (items.isEmpty()) {
        EmptyState(Icons.Filled.Inventory2, "Inventory is empty", "Track what you have at home, when it runs low and when it expires.")
        return
    }
    val visible = when (filter) {
        FILTER_LOW -> items.filter { Stock.isLow(it.quantity, it.minQuantity) }
        FILTER_EXPIRING -> items.filter { Stock.needsAttention(it.expiryDate, today) }
        else -> items
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding) {
        item(key = "filters") {
            ChipRow(listOf(FILTER_ALL, FILTER_LOW, FILTER_EXPIRING), filter, onFilter)
            Spacer(Modifier.height(4.dp))
        }
        if (visible.isEmpty()) {
            item(key = "none") {
                Text(
                    if (filter == FILTER_LOW) "Nothing is running low." else "Nothing is expired or expiring within ${Stock.EXPIRY_WINDOW_DAYS} days.",
                    color = AdColors.TextDim, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                )
            }
        }
        items(visible, key = { it.id }) { item ->
            val level = Stock.level(item.quantity, item.minQuantity)
            val status = listOfNotNull(level.label, Stock.expiryLabel(item.expiryDate, today))
            val details = listOfNotNull(
                item.location.takeIf { it.isNotBlank() },
                item.expiryDate?.takeIf { status.none { s -> s.startsWith("Exp") } }?.let { "Best before ${Dates.formatDate(it)}" },
            )
            ListRow(
                title = item.name,
                subtitle = (status + details).joinToString(" · ").ifEmpty { null },
                onClick = { onEdit(item.id) }, onEdit = { onEdit(item.id) }, onDelete = { onDelete(item.id) },
                extraMenu = listOf("Add to shopping list" to { onAddToList(item.id) }),
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { onAdjust(item.id, -1.0) }, enabled = item.quantity > 0.0) {
                            Icon(Icons.Filled.Remove, contentDescription = "Decrease ${item.name}")
                        }
                        Text(
                            ShoppingMath.formatQuantity(item.quantity),
                            style = MaterialTheme.typography.titleMedium,
                            color = if (level == StockLevel.OK) AdColors.Text else AdColors.Warn,
                        )
                        IconButton(onClick = { onAdjust(item.id, 1.0) }) {
                            Icon(Icons.Filled.Add, contentDescription = "Increase ${item.name}")
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun InventoryForm(existing: InventoryItem?, vm: ShoppingViewModel, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(existing?.name ?: "") }
    var location by rememberSaveable { mutableStateOf(existing?.location ?: "") }
    var quantity by rememberSaveable { mutableStateOf(ShoppingMath.formatQuantity(existing?.quantity ?: 1.0)) }
    var minQuantity by rememberSaveable { mutableStateOf(existing?.minQuantity?.takeIf { it > 0 }?.let(ShoppingMath::formatQuantity) ?: "") }
    var expiry by rememberSaveable { mutableStateOf(existing?.expiryDate) }
    var note by rememberSaveable { mutableStateOf(existing?.note ?: "") }
    var errors by remember { mutableStateOf(InventoryFormErrors()) }

    FormDialog(
        title = if (existing == null) "New inventory item" else "Edit inventory item",
        onDismiss = onClose,
        onSave = {
            errors = vm.saveInventory(existing, name, location, quantity, minQuantity, expiry, note)
            if (errors.ok) onClose()
        },
    ) {
        TextInput(name, { name = it }, "Name", error = errors.name, maxLength = 80)
        TextInput(location, { location = it }, "Location", error = errors.location, placeholder = "e.g. Kitchen shelf", maxLength = 60)
        NumberInput(quantity, { quantity = it }, "Quantity", error = errors.quantity, decimal = true)
        NumberInput(minQuantity, { minQuantity = it }, "Minimum quantity (low-stock alert)", error = errors.minQuantity, decimal = true)
        DateInput("Expiry date", expiry, { expiry = it }, allowClear = true)
        TextInput(note, { note = it }, "Note", error = errors.note, singleLine = false, maxLength = 300)
    }
}

@Composable
private fun AddToListDialog(item: InventoryItem, lists: List<ShoppingList>, vm: ShoppingViewModel, onClose: () -> Unit) {
    var selectedId by rememberSaveable { mutableStateOf(lists.firstOrNull()?.id) }
    var error by remember { mutableStateOf<String?>(null) }
    val selected = lists.firstOrNull { it.id == selectedId }

    FormDialog(
        title = "Add to shopping list",
        onDismiss = onClose,
        onSave = {
            when {
                lists.isEmpty() -> onClose()
                selected == null -> error = "Choose a list"
                else -> { vm.addToList(item, selected); onClose() }
            }
        },
        saveLabel = if (lists.isEmpty()) "Close" else "Add",
    ) {
        if (lists.isEmpty()) {
            Text("You have no active shopping list. Create one on the Lists tab first.", color = AdColors.TextDim)
        } else {
            Text("\"${item.name}\" will be added as a new item.", color = AdColors.TextDim)
            DropdownInput("Shopping list", lists, selected, { selectedId = it.id; error = null }, error = error, optionLabel = { it.name })
        }
    }
}

// ───────────────────────── chores ─────────────────────────

@Composable
private fun ChoresTab(chores: List<Chore>, today: Long, onDone: (Chore) -> Unit, onEdit: (String) -> Unit, onDelete: (String) -> Unit) {
    if (chores.isEmpty()) {
        EmptyState(Icons.Filled.CleaningServices, "No chores", "Add recurring or one-off chores and get reminded at 09:00 on the day they are due.")
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding) {
        items(chores, key = { it.id }) { chore ->
            val due = ChoreSchedule.dueState(chore.nextDueDate, today)
            val parts = listOfNotNull(
                ChoreSchedule.dueLabel(chore.nextDueDate, today) + " (${Dates.formatShort(chore.nextDueDate)})",
                ChoreSchedule.intervalLabel(chore.intervalDays),
                chore.lastDoneDate?.let { "Last done ${Dates.formatShort(it)}" },
            )
            ListRow(
                title = chore.title,
                subtitle = parts.joinToString(" · "),
                onClick = { onEdit(chore.id) }, onEdit = { onEdit(chore.id) }, onDelete = { onDelete(chore.id) },
                leading = {
                    FilledIconButton(
                        onClick = { onDone(chore) },
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = when (due) { ChoreDue.OVERDUE -> AdColors.Bad; ChoreDue.TODAY -> AdColors.Blue; ChoreDue.UPCOMING -> AdColors.Surface2 },
                            contentColor = if (due == ChoreDue.UPCOMING) AdColors.TextDim else AdColors.Black,
                        ),
                    ) { Icon(Icons.Filled.Check, contentDescription = "Mark ${chore.title} done") }
                },
            )
        }
    }
}

@Composable
private fun ChoreForm(existing: Chore?, today: Long, vm: ShoppingViewModel, onClose: () -> Unit) {
    var title by rememberSaveable { mutableStateOf(existing?.title ?: "") }
    var interval by rememberSaveable { mutableStateOf((existing?.intervalDays ?: 7).toString()) }
    var dueDate by rememberSaveable { mutableStateOf<Long?>(existing?.nextDueDate ?: today) }
    var note by rememberSaveable { mutableStateOf(existing?.note ?: "") }
    var errors by remember { mutableStateOf(ChoreFormErrors()) }

    FormDialog(
        title = if (existing == null) "New chore" else "Edit chore",
        onDismiss = onClose,
        onSave = {
            errors = vm.saveChore(existing, title, interval, dueDate, note)
            if (errors.ok) onClose()
        },
    ) {
        TextInput(title, { title = it }, "Title", error = errors.title, maxLength = 80)
        NumberInput(interval, { if (it.length <= 4) interval = it }, "Repeat every (days, 0 = one-off)", error = errors.interval)
        DateInput("Next due date", dueDate, { dueDate = it }, error = errors.dueDate)
        TextInput(note, { note = it }, "Note", error = errors.note, singleLine = false, maxLength = 300)
        Text("You are reminded at 09:00 on the due date.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
    }
}
