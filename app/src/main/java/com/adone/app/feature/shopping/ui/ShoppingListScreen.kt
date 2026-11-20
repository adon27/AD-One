package com.adone.app.feature.shopping.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.adone.app.core.database.entity.ShoppingItem
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.LabeledProgress
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.MoneyInput
import com.adone.app.core.ui.NumberInput
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.StatTile
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.money
import com.adone.app.core.util.Money
import com.adone.app.feature.shopping.data.ShoppingRepository
import com.adone.app.feature.shopping.domain.ShoppingMath

/** Items of one shopping list (route "shopping/{id}"). */
@Composable
fun ShoppingListScreen(listId: String, onBack: () -> Unit) {
    val vm = adViewModel(key = "shopping_list_$listId") { ShoppingListViewModel(ShoppingRepository(it), listId) }
    val state by vm.state.collectState()

    var showCreate by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }

    val list = state.list
    ScreenScaffold(
        title = list?.name ?: "Shopping list",
        onBack = onBack,
        fab = if (list != null) ({ AddFab("New item") { showCreate = true } }) else null,
    ) { padding ->
        when {
            state.loading -> CenterMessage("Loading…")
            list == null -> CenterMessage("This list no longer exists.")
            else -> LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 96.dp),
            ) {
                val t = state.totals
                item(key = "summary") {
                    LabeledProgress("Checked off", t.progress, "${t.checked} of ${t.total}")
                    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile("Still to buy", money(t.estimateUncheckedMinor), Modifier.weight(1f), sub = "${t.remaining} item(s), estimated")
                        StatTile("Whole list", money(t.estimateAllMinor), Modifier.weight(1f), sub = "${t.total} item(s), estimated")
                    }
                }
                if (state.items.isEmpty()) {
                    item(key = "empty") { EmptyState(Icons.Filled.ShoppingCart, "No items yet", "Add what you need to buy.") }
                } else {
                    item(key = "header") {
                        if (t.checked > 0) SectionHeader("Items", actionLabel = "Clear checked", onAction = { confirmClear = true })
                        else SectionHeader("Items")
                    }
                }
                items(state.items, key = { it.id }) { item ->
                    val line = ShoppingMath.lineTotal(item.quantity, item.estPriceMinor)
                    val parts = listOfNotNull(
                        if (item.checked) "Checked" else null,
                        (ShoppingMath.formatQuantity(item.quantity) + " " + item.unit).trim(),
                        if (line > 0) money(line) else null,
                    )
                    ListRow(
                        title = item.name,
                        subtitle = parts.joinToString(" · "),
                        onClick = { vm.setChecked(item, !item.checked) },
                        onEdit = { editingId = item.id }, onDelete = { deletingId = item.id },
                        leading = {
                            Checkbox(
                                checked = item.checked, onCheckedChange = { vm.setChecked(item, it) },
                                modifier = Modifier.semantics { contentDescription = if (item.checked) "Uncheck ${item.name}" else "Check off ${item.name}" },
                            )
                        },
                    )
                }
            }
        }
    }

    if (showCreate) ItemForm(null, vm, onClose = { showCreate = false })
    state.items.firstOrNull { it.id == editingId }?.let { ItemForm(it, vm, onClose = { editingId = null }) }
    state.items.firstOrNull { it.id == deletingId }?.let { item ->
        ConfirmDialog(
            title = "Delete item?",
            text = "\"${item.name}\" will be removed from the list.",
            onConfirm = { vm.deleteItem(item.id); deletingId = null },
            onDismiss = { deletingId = null },
        )
    }
    if (confirmClear) {
        ConfirmDialog(
            title = "Clear checked items?",
            text = "${state.totals.checked} checked item(s) will be removed from the list.",
            confirmLabel = "Clear",
            onConfirm = { vm.clearChecked(); confirmClear = false },
            onDismiss = { confirmClear = false },
        )
    }
}

@Composable
private fun ItemForm(existing: ShoppingItem?, vm: ShoppingListViewModel, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(existing?.name ?: "") }
    var quantity by rememberSaveable { mutableStateOf(ShoppingMath.formatQuantity(existing?.quantity ?: 1.0)) }
    var unit by rememberSaveable { mutableStateOf(existing?.unit ?: "") }
    var price by rememberSaveable { mutableStateOf(Money.editable(existing?.estPriceMinor ?: 0)) }
    var errors by remember { mutableStateOf(ItemFormErrors()) }

    FormDialog(
        title = if (existing == null) "New item" else "Edit item",
        onDismiss = onClose,
        onSave = {
            errors = vm.saveItem(existing, name, quantity, unit, price)
            if (errors.ok) onClose()
        },
    ) {
        TextInput(name, { name = it }, "Item name", error = errors.name, maxLength = 80)
        NumberInput(quantity, { quantity = it }, "Quantity", error = errors.quantity, decimal = true)
        TextInput(unit, { unit = it }, "Unit", error = errors.unit, placeholder = "e.g. kg, pack", maxLength = 20)
        MoneyInput(price, { price = it }, label = "Estimated price per unit", error = errors.price)
    }
}
