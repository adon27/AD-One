package com.adone.app.feature.finance.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.adone.app.core.database.entity.Account
import com.adone.app.core.database.entity.AccountType
import com.adone.app.core.database.entity.Budget
import com.adone.app.core.database.entity.FinCategory
import com.adone.app.core.database.entity.Transaction
import com.adone.app.core.database.entity.TxType
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.DateInput
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.MoneyInput
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.TextInput
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Money
import kotlin.math.abs

/** Sentinel option that lets the user clear the category in a dropdown. */
private val NO_CATEGORY = FinCategory(id = "", name = "No category")

@Composable
internal fun TransactionForm(existing: Transaction?, state: FinanceUiState, vm: FinanceViewModel, onClose: () -> Unit) {
    // Archived accounts are offered only when the transaction being edited already uses them.
    val accounts = state.accounts.map { it.account }
        .filter { !it.archived || it.id == existing?.accountId || it.id == existing?.toAccountId }
    val today = Dates.today()
    val defaultDate = if (today in Dates.monthStart(state.month)..Dates.monthEnd(state.month)) today else Dates.monthStart(state.month)

    var type by rememberSaveable { mutableStateOf(existing?.type ?: TxType.EXPENSE) }
    var amount by rememberSaveable { mutableStateOf(existing?.let { Money.editable(it.amountMinor) } ?: "") }
    var accountId by rememberSaveable { mutableStateOf(existing?.accountId ?: accounts.singleOrNull()?.id) }
    var toAccountId by rememberSaveable { mutableStateOf(existing?.toAccountId) }
    var categoryId by rememberSaveable { mutableStateOf(existing?.categoryId) }
    var date by rememberSaveable { mutableStateOf<Long?>(existing?.date ?: defaultDate) }
    var note by rememberSaveable { mutableStateOf(existing?.note ?: "") }
    var errors by remember { mutableStateOf(TxFormErrors()) }

    FormDialog(
        title = if (existing == null) "New transaction" else "Edit transaction",
        onDismiss = onClose,
        onSave = {
            errors = vm.saveTransaction(existing, type, amount, accountId, toAccountId, categoryId, date, note)
            if (errors.ok) onClose()
        },
    ) {
        Text("Type", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
        ChipRow(
            options = TxType.all, selected = type, label = ::typeLabel,
            onSelect = {
                if (it != type) {
                    type = it
                    categoryId = null
                    if (it != TxType.TRANSFER) toAccountId = null
                }
            },
        )
        MoneyInput(amount, { amount = it }, error = errors.amount)
        DropdownInput(
            label = if (type == TxType.TRANSFER) "From account" else "Account",
            options = accounts, selected = accounts.firstOrNull { it.id == accountId },
            onSelect = { accountId = it.id }, error = errors.account, optionLabel = { it.name },
        )
        if (type == TxType.TRANSFER) {
            DropdownInput(
                label = "To account",
                options = accounts.filter { it.id != accountId }, selected = accounts.firstOrNull { it.id == toAccountId },
                onSelect = { toAccountId = it.id }, error = errors.toAccount, optionLabel = { it.name },
            )
        } else {
            val options = listOf(NO_CATEGORY) + state.categories.filter { it.kind == type }
            DropdownInput(
                label = "Category",
                options = options, selected = options.firstOrNull { it.id == categoryId },
                onSelect = { categoryId = it.id.ifEmpty { null } }, optionLabel = { it.name },
            )
        }
        DateInput("Date", date, { date = it }, error = errors.date)
        TextInput(note, { note = it }, "Note", error = errors.note, maxLength = 200)
    }
}

@Composable
internal fun AccountForm(existing: Account?, vm: FinanceViewModel, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(existing?.name ?: "") }
    var type by rememberSaveable { mutableStateOf(existing?.type ?: AccountType.BANK) }
    var opening by rememberSaveable { mutableStateOf(existing?.let { Money.editable(abs(it.openingBalanceMinor)) } ?: "") }
    var negative by rememberSaveable { mutableStateOf((existing?.openingBalanceMinor ?: 0) < 0) }
    var archived by rememberSaveable { mutableStateOf(existing?.archived ?: false) }
    var errors by remember { mutableStateOf(AccountFormErrors()) }

    FormDialog(
        title = if (existing == null) "New account" else "Edit account",
        onDismiss = onClose,
        onSave = {
            errors = vm.saveAccount(existing, name, type, opening, negative, archived)
            if (errors.ok) onClose()
        },
    ) {
        TextInput(name, { name = it }, "Account name", error = errors.name, maxLength = 40)
        DropdownInput("Type", AccountType.all, type, { type = it }, error = errors.type, optionLabel = ::accountTypeLabel)
        MoneyInput(opening, { opening = it }, label = "Opening balance", error = errors.opening)
        SwitchRow("Opening balance is owed", negative, { negative = it }, description = "Turn on for a credit card or loan that starts below zero.")
        if (existing != null) {
            SwitchRow("Archived", archived, { archived = it }, description = "Hidden when recording new transactions. The balance still counts.")
        }
    }
}

@Composable
internal fun CategoryForm(existing: FinCategory?, vm: FinanceViewModel, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(existing?.name ?: "") }
    var kind by rememberSaveable { mutableStateOf(existing?.kind ?: TxType.EXPENSE) }
    var errors by remember { mutableStateOf(CategoryFormErrors()) }

    FormDialog(
        title = if (existing == null) "New category" else "Edit category",
        onDismiss = onClose,
        onSave = {
            errors = vm.saveCategory(existing, name, kind)
            if (errors.ok) onClose()
        },
    ) {
        TextInput(name, { name = it }, "Category name", error = errors.name, maxLength = 40)
        if (existing == null) {
            DropdownInput("Kind", listOf(TxType.EXPENSE, TxType.INCOME), kind, { kind = it }, error = errors.kind, optionLabel = ::typeLabel)
        } else {
            Text("${typeLabel(existing.kind)} category. The kind cannot be changed after creation.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        }
    }
}

@Composable
internal fun BudgetForm(existing: Budget?, state: FinanceUiState, vm: FinanceViewModel, onClose: () -> Unit) {
    val categories = state.categories.filter { it.kind == TxType.EXPENSE }
    var categoryId by rememberSaveable { mutableStateOf(existing?.categoryId) }
    var limit by rememberSaveable { mutableStateOf(existing?.let { Money.editable(it.limitMinor) } ?: "") }
    var errors by remember { mutableStateOf(BudgetFormErrors()) }
    val replaces = state.budgets.any { it.budget.categoryId == categoryId && it.budget.id != existing?.id }

    FormDialog(
        title = if (existing == null) "Set budget" else "Edit budget",
        onDismiss = onClose,
        onSave = {
            errors = vm.saveBudget(existing, categoryId, limit)
            if (errors.ok) onClose()
        },
    ) {
        Text("Budget for ${Dates.formatMonth(state.month)}", style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim)
        DropdownInput(
            "Category", categories, categories.firstOrNull { it.id == categoryId }, { categoryId = it.id },
            error = errors.category, optionLabel = { it.name },
        )
        MoneyInput(limit, { limit = it }, label = "Monthly limit", error = errors.limit)
        if (replaces) {
            Text("This category already has a budget this month. Saving replaces its limit.", style = MaterialTheme.typography.bodySmall, color = AdColors.Warn)
        }
    }
}
