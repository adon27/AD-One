package com.adone.app.feature.receipts.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DateInput
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.MoneyInput
import com.adone.app.core.ui.NumberInput
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.TimeInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.money
import com.adone.app.core.util.Money
import com.adone.app.feature.receipts.data.ReceiptsRepository
import com.adone.app.feature.receipts.domain.Confidence
import com.adone.app.feature.receipts.domain.ItemDraft
import com.adone.app.feature.receipts.domain.ItemFormErrors
import com.adone.app.feature.receipts.domain.PaymentMethods
import com.adone.app.feature.receipts.domain.ReceiptFields
import com.adone.app.feature.receipts.domain.ReceiptForm
import com.adone.app.feature.receipts.domain.ReceiptMath
import kotlin.math.abs

private const val NEW_ITEM = "new"
private const val NO_METHOD = "Not stated"

/**
 * Review screen: always shown before a receipt is saved. Used for a freshly read photo ([tempName]),
 * manual entry (both arguments empty) and editing a saved receipt ([receiptId]).
 */
@Composable
fun ReceiptEditScreen(receiptId: String, tempName: String, onBack: () -> Unit, onSaved: (id: String, wasNew: Boolean) -> Unit) {
    val vm = adViewModel(key = "receipt-edit-$receiptId-$tempName") { ReceiptEditViewModel(ReceiptsRepository(it), receiptId, tempName) }
    val state by vm.state.collectState()
    val accounts by vm.accounts.collectState()
    val categories by vm.categories.collectState()

    var editingKey by rememberSaveable { mutableStateOf<String?>(null) }
    var removingKey by rememberSaveable { mutableStateOf<String?>(null) }
    var showPhoto by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(state.phase) {
        val id = state.savedId
        if (state.phase == EditPhase.SAVED && id != null) onSaved(id, state.isNew)
    }

    val title = when {
        receiptId.isNotEmpty() -> "Edit receipt"
        tempName.isNotEmpty() -> "Check the receipt"
        else -> "New receipt"
    }
    ScreenScaffold(title = title, onBack = onBack) { padding ->
        when (state.phase) {
            EditPhase.LOADING -> CenterMessage("Loading…")
            EditPhase.NOT_FOUND -> CenterMessage("This receipt no longer exists.")
            EditPhase.READING -> Column(Modifier.fillMaxSize().padding(padding).padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Reading the receipt on this phone…", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(16.dp))
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Spacer(Modifier.height(16.dp))
                Text("The photo is not sent anywhere. Go back to cancel.", color = AdColors.TextDim)
            }
            else -> {
                val d = state.draft
                val e = state.errors
                val saving = state.phase != EditPhase.READY
                Column(
                    Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (state.notice.isNotEmpty() || state.photo != null) AdCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            state.photo?.let { file ->
                                PhotoThumbnail(file, Modifier.size(72.dp, 96.dp).clip(MaterialTheme.shapes.small).testTag("receipt_thumbnail")) { showPhoto = true }
                                Spacer(Modifier.width(12.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                if (state.notice.isNotEmpty()) Text(state.notice, style = MaterialTheme.typography.bodyMedium)
                                if (state.photo != null) Text("Tap the photo to see it full screen.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
                                val flagged = state.flags.size + d.items.count { it.needsCheck }
                                if (flagged > 0) Text("$flagged places are marked \"check\" below.", color = AdColors.Warn, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }

                    SectionHeader("Shop")
                    TextInput(d.merchant, { v -> vm.edit(ReceiptFields.MERCHANT) { copy(merchant = v) } }, "Merchant", error = e.merchant, maxLength = ReceiptForm.MERCHANT_MAX)
                    Hint(state.flags[ReceiptFields.MERCHANT])
                    TextInput(d.address, { v -> vm.edit(ReceiptFields.ADDRESS) { copy(address = v) } }, "Address", error = e.address, singleLine = false, maxLength = ReceiptForm.ADDRESS_MAX)
                    Hint(state.flags[ReceiptFields.ADDRESS], optional = true)
                    TextInput(d.phone, { v -> vm.edit(ReceiptFields.PHONE) { copy(phone = v) } }, "Phone", error = e.phone, keyboardType = KeyboardType.Phone, maxLength = 20)
                    Hint(state.flags[ReceiptFields.PHONE], optional = true)
                    TextInput(d.gstin, { v -> vm.edit(ReceiptFields.GSTIN) { copy(gstin = v.uppercase().filter { it.isLetterOrDigit() }) } }, "GSTIN", error = e.gstin, keyboardType = KeyboardType.Ascii, maxLength = 15)
                    val gstinWarning = ReceiptForm.gstinWarning(d.gstin)
                    if (gstinWarning != null) WarnLine(gstinWarning) else Hint(state.flags[ReceiptFields.GSTIN], optional = true)

                    SectionHeader("Bill")
                    TextInput(d.receiptNumber, { v -> vm.edit(ReceiptFields.NUMBER) { copy(receiptNumber = v) } }, "Bill number", error = e.receiptNumber, keyboardType = KeyboardType.Ascii, maxLength = ReceiptForm.NUMBER_MAX)
                    Hint(state.flags[ReceiptFields.NUMBER], optional = true)
                    DateInput("Date", d.date, { v -> vm.edit(ReceiptFields.DATE) { copy(date = v) } }, error = e.date)
                    Hint(state.flags[ReceiptFields.DATE], missingText = "No date was found. Today's date is filled in. Change it if needed.", guessedText = "Check the date against the paper.")
                    TimeInput("Time", d.minuteOfDay, { v -> vm.edit(ReceiptFields.TIME) { copy(minuteOfDay = v) } }, allowClear = true)

                    SectionHeader("Items", actionLabel = "Add item", onAction = { editingKey = NEW_ITEM })
                    if (e.items != null) Text(e.items, color = AdColors.Bad, style = MaterialTheme.typography.bodySmall)
                    if (d.items.isEmpty()) Text("No items. Add them, or save only the totals.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
                    d.items.forEachIndexed { index, item ->
                        key(item.key) {
                            ItemCard(
                                item, first = index == 0, last = index == d.items.lastIndex, invalid = !vm.validateItem(item.name, item.quantity, item.unitPrice, item.amount).ok,
                                onEdit = { editingKey = item.key }, onUp = { vm.moveItem(item.key, -1) }, onDown = { vm.moveItem(item.key, 1) }, onRemove = { removingKey = item.key },
                            )
                        }
                    }

                    SectionHeader("Totals")
                    MoneyInput(d.subtotal, { v -> vm.edit(ReceiptFields.SUBTOTAL) { copy(subtotal = v) } }, "Subtotal", error = e.subtotal)
                    Hint(state.flags[ReceiptFields.SUBTOTAL], optional = true, guessedText = "Not printed as such: this is the sum of the items.")
                    MoneyInput(d.tax, { v -> vm.edit(ReceiptFields.TAX) { copy(tax = v) } }, "Tax", error = e.tax)
                    Text("CGST, SGST, IGST, VAT and service charge added together.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
                    MoneyInput(d.discount, { v -> vm.edit(ReceiptFields.DISCOUNT) { copy(discount = v) } }, "Discount", error = e.discount)
                    MoneyInput(d.total, { v -> vm.edit(ReceiptFields.TOTAL) { copy(total = v) } }, "Total", error = e.total)
                    Hint(state.flags[ReceiptFields.TOTAL], missingText = "No total was found. Enter it from the paper.", guessedText = "No clearly labelled total was found. This one is a guess. Check it.")
                    BalanceCard(ReceiptForm.balance(d), hasItems = d.items.isNotEmpty())

                    SectionHeader("Payment")
                    ChipRow(listOf(NO_METHOD) + PaymentMethods.all, d.paymentMethod.ifEmpty { NO_METHOD }, { v -> vm.edit(ReceiptFields.PAYMENT) { copy(paymentMethod = if (v == NO_METHOD) "" else v) } })
                    Hint(state.flags[ReceiptFields.PAYMENT], optional = true)
                    TextInput(d.note, { v -> vm.edit { copy(note = v) } }, "Note", error = e.note, singleLine = false, maxLength = ReceiptForm.NOTE_MAX)

                    SectionHeader("Log in Finance (optional)")
                    if (accounts.isEmpty()) {
                        Text("There are no Finance accounts yet. Add one in Finance if you want receipts logged as expenses.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
                    } else {
                        DropdownInput(
                            "Account", listOf("") + accounts.map { it.id }, state.accountId, { vm.setAccount(it) },
                            optionLabel = { id -> accounts.firstOrNull { it.id == id }?.name ?: "Do not log" },
                        )
                        if (state.accountId.isNotEmpty() && categories.isNotEmpty()) {
                            DropdownInput(
                                "Expense category", listOf("") + categories.map { it.id }, state.categoryId, { vm.setCategory(it) },
                                optionLabel = { id -> categories.firstOrNull { it.id == id }?.name ?: "No category" },
                            )
                        }
                        Text(
                            if (state.accountId.isEmpty()) "Nothing will be logged in Finance." else "The total will be logged as one expense on the receipt's date.",
                            color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall,
                        )
                    }

                    if (!e.ok) Text("Some fields need fixing. They are marked above.", color = AdColors.Bad)
                    Button(onClick = { vm.save() }, enabled = !saving, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("receipt_save")) {
                        Text(if (saving) "Saving…" else "Save receipt")
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }

    val photo = state.photo
    if (showPhoto && photo != null) PhotoViewer(photo) { showPhoto = false }

    editingKey?.let { key ->
        val item = state.draft.items.firstOrNull { it.key == key }
        if (key == NEW_ITEM || item != null) ItemForm(item, vm, onClose = { editingKey = null })
    }
    state.draft.items.firstOrNull { it.key == removingKey }?.let { item ->
        ConfirmDialog(
            title = "Remove item?", text = "\"${item.name}\" will be removed from this receipt.", confirmLabel = "Remove",
            onConfirm = { vm.removeItem(item.key); removingKey = null }, onDismiss = { removingKey = null },
        )
    }
}

@Composable
private fun WarnLine(text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(Icons.Filled.Warning, contentDescription = null, tint = AdColors.Warn, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, color = AdColors.Warn, style = MaterialTheme.typography.bodySmall)
    }
}

/** Says in words (not only colour) that a field was guessed or not found. */
@Composable
private fun Hint(
    confidence: Confidence?, optional: Boolean = false,
    missingText: String = "Not found on the receipt.", guessedText: String = "Check: this was a guess.",
) {
    when (confidence) {
        Confidence.GUESSED -> WarnLine(guessedText)
        Confidence.MISSING -> if (optional) Text("$missingText Leave empty if it is not printed.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall) else WarnLine(missingText)
        else -> {}
    }
}

@Composable
private fun BalanceCard(balance: ReceiptMath.Balance, hasItems: Boolean) {
    val base = if (hasItems) "Items" else "Subtotal"
    AdCard(Modifier.testTag("receipt_balance")) {
        when (balance) {
            is ReceiptMath.Balance.NothingToCheck -> Text("Add items or a subtotal and the total will be checked against them.", color = AdColors.TextDim)
            is ReceiptMath.Balance.Balanced -> Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = AdColors.Good, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("$base + tax − discount = ${money(balance.expectedMinor)}, which agrees with the total.")
            }
            is ReceiptMath.Balance.TaxIncluded -> Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = AdColors.Good, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("$base − discount = ${money(balance.expectedMinor)}, which agrees with the total. The prices already include the tax.")
            }
            is ReceiptMath.Balance.Mismatch -> Row(verticalAlignment = Alignment.Top) {
                Icon(Icons.Filled.Warning, contentDescription = null, tint = AdColors.Warn, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                val diff = balance.differenceMinor
                Text(
                    "Warning: the numbers do not add up. $base + tax − discount = ${money(balance.expectedMinor)}, but the total is " +
                        "${money(abs(diff))} ${if (diff > 0) "higher" else "lower"}. Check the items and amounts. You can still save.",
                    color = AdColors.Warn,
                )
            }
        }
    }
}

@Composable
private fun ItemCard(item: ItemDraft, first: Boolean, last: Boolean, invalid: Boolean, onEdit: () -> Unit, onUp: () -> Unit, onDown: () -> Unit, onRemove: () -> Unit) {
    AdCard(onClick = onEdit) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(item.name.ifBlank { "(no name)" }, style = MaterialTheme.typography.bodyLarge)
                val amount = Money.parse(item.amount)
                val unit = Money.parse(item.unitPrice)
                Text(
                    "${item.quantity} × ${if (unit != null && unit > 0) money(unit) else "?"} = ${if (amount != null) money(amount) else "?"}",
                    color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall,
                )
                if (invalid) Text("Incomplete. Tap to fix.", color = AdColors.Bad, style = MaterialTheme.typography.bodySmall)
                else if (item.needsCheck) Text("Check: quantity or price was a guess.", color = AdColors.Warn, style = MaterialTheme.typography.bodySmall)
            }
            IconButton(onClick = onUp, enabled = !first) { Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Move ${item.name} up") }
            IconButton(onClick = onDown, enabled = !last) { Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Move ${item.name} down") }
            IconButton(onClick = onRemove) { Icon(Icons.Filled.Delete, contentDescription = "Remove ${item.name}", tint = AdColors.TextDim) }
        }
    }
}

@Composable
private fun ItemForm(existing: ItemDraft?, vm: ReceiptEditViewModel, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(existing?.name ?: "") }
    var quantity by rememberSaveable { mutableStateOf(existing?.quantity ?: "1") }
    var unitPrice by rememberSaveable { mutableStateOf(existing?.unitPrice ?: "") }
    var amount by rememberSaveable { mutableStateOf(existing?.amount ?: "") }
    var errors by remember { mutableStateOf(ItemFormErrors()) }

    // Quantity × unit price fills the amount; the amount can still be typed over (bills round).
    fun recompute() {
        val q = ReceiptForm.parseQuantity(quantity)
        val u = Money.parse(unitPrice)
        if (q != null && u != null && u > 0) amount = Money.editable(ReceiptMath.lineAmount(q, u)).ifEmpty { "0" }
    }

    FormDialog(
        title = if (existing == null) "Add item" else "Edit item", onDismiss = onClose,
        onSave = {
            errors = vm.saveItem(existing?.key, name, quantity, unitPrice, amount)
            if (errors.ok) onClose()
        },
    ) {
        TextInput(name, { name = it }, "Item name", error = errors.name, maxLength = ReceiptForm.ITEM_NAME_MAX)
        NumberInput(quantity, { quantity = it; recompute() }, "Quantity", error = errors.quantity, decimal = true)
        MoneyInput(unitPrice, { unitPrice = it; recompute() }, "Unit price", error = errors.unitPrice)
        MoneyInput(amount, { amount = it }, "Amount", error = errors.amount)
    }
}
