package com.adone.app.feature.finance.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.adone.app.core.database.entity.AccountType
import com.adone.app.core.database.entity.Transaction
import com.adone.app.core.database.entity.TxType
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.BarChart
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.LabeledProgress
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.StatTile
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.money
import com.adone.app.core.util.Dates
import com.adone.app.feature.finance.data.FinanceRepository
import kotlinx.coroutines.launch
import java.time.YearMonth

private val TABS = listOf("Overview", "Transactions", "Accounts", "Budgets", "Categories")
private const val TAB_OVERVIEW = 0
private const val TAB_TRANSACTIONS = 1
private const val TAB_ACCOUNTS = 2
private const val TAB_BUDGETS = 3
private const val TAB_CATEGORIES = 4

private const val FILTER_ALL = "ALL"

internal fun typeLabel(type: String): String = when (type) {
    TxType.EXPENSE -> "Expense"
    TxType.INCOME -> "Income"
    TxType.TRANSFER -> "Transfer"
    FILTER_ALL -> "All"
    else -> type
}

internal fun accountTypeLabel(type: String): String = when (type) {
    AccountType.CASH -> "Cash"
    AccountType.BANK -> "Bank"
    AccountType.CARD -> "Card"
    AccountType.WALLET -> "Wallet"
    else -> type
}

@Composable
fun FinanceScreen(onBack: () -> Unit) {
    val vm = adViewModel { FinanceViewModel(FinanceRepository(it)) }
    val state by vm.state.collectState()

    var tab by rememberSaveable { mutableIntStateOf(TAB_OVERVIEW) }
    var monthKey by rememberSaveable { mutableIntStateOf(Dates.monthKey(YearMonth.now())) }
    var typeFilter by rememberSaveable { mutableStateOf(FILTER_ALL) }
    LaunchedEffect(monthKey) { vm.setMonth(monthKey) }

    // Dialog state: ids / flags only, so it survives rotation and process death.
    var creatingTab by rememberSaveable { mutableStateOf<Int?>(null) }
    var editTxId by rememberSaveable { mutableStateOf<String?>(null) }
    var editAccountId by rememberSaveable { mutableStateOf<String?>(null) }
    var editBudgetId by rememberSaveable { mutableStateOf<String?>(null) }
    var editCategoryId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteTxId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteAccountId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteBudgetId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteCategoryId by rememberSaveable { mutableStateOf<String?>(null) }

    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val shiftMonth: (Long) -> Unit = { delta -> monthKey = Dates.monthKey(Dates.yearMonth(monthKey).plusMonths(delta)) }

    ScreenScaffold(
        title = "Finance",
        onBack = onBack,
        snackbar = snackbar,
        fab = when (tab) {
            TAB_TRANSACTIONS -> ({
                AddFab("New transaction") {
                    if (state.accounts.none { !it.account.archived }) {
                        tab = TAB_ACCOUNTS
                        scope.launch { snackbar.showSnackbar("Add an account first, then record transactions.") }
                    } else creatingTab = TAB_TRANSACTIONS
                }
            })
            TAB_ACCOUNTS -> ({ AddFab("New account") { creatingTab = TAB_ACCOUNTS } })
            TAB_BUDGETS -> ({
                AddFab("Set budget") {
                    if (state.categories.none { it.kind == TxType.EXPENSE }) {
                        tab = TAB_CATEGORIES
                        scope.launch { snackbar.showSnackbar("Add an expense category first, then set a budget for it.") }
                    } else creatingTab = TAB_BUDGETS
                }
            })
            TAB_CATEGORIES -> ({ AddFab("New category") { creatingTab = TAB_CATEGORIES } })
            else -> null
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            FinanceTabs(tab) { tab = it }
            if (state.loading) {
                CenterMessage("Loading…")
            } else {
                val listPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp)
                LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding) {
                    when (tab) {
                        TAB_OVERVIEW -> overviewTab(state, shiftMonth)
                        TAB_TRANSACTIONS -> transactionsTab(
                            state, typeFilter, onFilter = { typeFilter = it }, shiftMonth = shiftMonth,
                            onEdit = { editTxId = it }, onDelete = { deleteTxId = it },
                        )
                        TAB_ACCOUNTS -> accountsTab(state, onEdit = { editAccountId = it }, onDelete = { deleteAccountId = it })
                        TAB_BUDGETS -> budgetsTab(state, shiftMonth, onEdit = { editBudgetId = it }, onDelete = { deleteBudgetId = it })
                        else -> categoriesTab(state, onEdit = { editCategoryId = it }, onDelete = { deleteCategoryId = it })
                    }
                }
            }
        }
    }

    // ── Create / edit dialogs ──
    when (creatingTab) {
        TAB_TRANSACTIONS -> TransactionForm(null, state, vm, onClose = { creatingTab = null })
        TAB_ACCOUNTS -> AccountForm(null, vm, onClose = { creatingTab = null })
        TAB_BUDGETS -> BudgetForm(null, state, vm, onClose = { creatingTab = null })
        TAB_CATEGORIES -> CategoryForm(null, vm, onClose = { creatingTab = null })
        else -> Unit
    }
    state.transactions.firstOrNull { it.id == editTxId }?.let { TransactionForm(it, state, vm, onClose = { editTxId = null }) }
    state.accounts.firstOrNull { it.account.id == editAccountId }?.let { AccountForm(it.account, vm, onClose = { editAccountId = null }) }
    state.budgets.firstOrNull { it.budget.id == editBudgetId }?.let { BudgetForm(it.budget, state, vm, onClose = { editBudgetId = null }) }
    state.categories.firstOrNull { it.id == editCategoryId }?.let { CategoryForm(it, vm, onClose = { editCategoryId = null }) }

    // ── Delete confirmations ──
    state.transactions.firstOrNull { it.id == deleteTxId }?.let { tx ->
        ConfirmDialog(
            title = "Delete transaction?",
            text = "This ${typeLabel(tx.type).lowercase()} of ${money(tx.amountMinor)} on ${Dates.formatDate(tx.date)} will be deleted and account balances will change.",
            onConfirm = { vm.deleteTransaction(tx.id); deleteTxId = null },
            onDismiss = { deleteTxId = null },
        )
    }
    state.accounts.firstOrNull { it.account.id == deleteAccountId }?.let { row ->
        ConfirmDialog(
            title = "Delete account?",
            text = "\"${row.account.name}\" will be deleted together with every transaction in it, including transfers to and from other accounts. Their balances will change.",
            onConfirm = { vm.deleteAccount(row.account.id); deleteAccountId = null },
            onDismiss = { deleteAccountId = null },
        )
    }
    state.budgets.firstOrNull { it.budget.id == deleteBudgetId }?.let { row ->
        ConfirmDialog(
            title = "Delete budget?",
            text = "The ${Dates.formatMonth(state.month)} budget for \"${row.categoryName}\" will be deleted. Transactions are not affected.",
            onConfirm = { vm.deleteBudget(row.budget.id); deleteBudgetId = null },
            onDismiss = { deleteBudgetId = null },
        )
    }
    state.categories.firstOrNull { it.id == deleteCategoryId }?.let { c ->
        ConfirmDialog(
            title = "Delete category?",
            text = "\"${c.name}\" will be deleted. Its transactions are kept but become uncategorised, and its budgets are deleted.",
            onConfirm = { vm.deleteCategory(c.id); deleteCategoryId = null },
            onDismiss = { deleteCategoryId = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FinanceTabs(selected: Int, onSelect: (Int) -> Unit) {
    PrimaryScrollableTabRow(
        selectedTabIndex = selected, containerColor = AdColors.Black, contentColor = AdColors.Blue, edgePadding = 8.dp,
    ) {
        TABS.forEachIndexed { i, label ->
            Tab(
                selected = i == selected, onClick = { onSelect(i) }, text = { Text(label) },
                selectedContentColor = AdColors.Blue, unselectedContentColor = AdColors.TextDim,
                modifier = Modifier.testTag("tab_$label"),
            )
        }
    }
}

@Composable
private fun MonthSelector(month: YearMonth, shiftMonth: (Long) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { shiftMonth(-1) }, modifier = Modifier.testTag("month_prev")) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous month")
        }
        Text(
            Dates.formatMonth(month), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
        )
        IconButton(onClick = { shiftMonth(1) }, modifier = Modifier.testTag("month_next")) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next month")
        }
    }
}

private fun LazyListScope.overviewTab(state: FinanceUiState, shiftMonth: (Long) -> Unit) {
    item(key = "month") { MonthSelector(state.month, shiftMonth) }
    item(key = "tiles") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile("Income", money(state.summary.incomeMinor), Modifier.weight(1f))
                StatTile("Expense", money(state.summary.expenseMinor), Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val net = state.summary.netMinor
                StatTile(
                    "Net this month", money(net), Modifier.weight(1f),
                    sub = if (net < 0) "Spent more than earned" else if (net > 0) "Saved" else null,
                    valueColor = if (net < 0) AdColors.Bad else AdColors.Text,
                )
                StatTile(
                    "Total balance", money(state.totalBalanceMinor), Modifier.weight(1f),
                    sub = "${state.accounts.size} account${if (state.accounts.size == 1) "" else "s"}",
                    valueColor = if (state.totalBalanceMinor < 0) AdColors.Bad else AdColors.Text,
                )
            }
        }
    }
    item(key = "spend_header") { SectionHeader("Spending by category") }
    if (state.spend.isEmpty()) {
        item(key = "spend_empty") {
            EmptyState(Icons.Filled.PieChart, "No spending this month", "Expenses you record in ${Dates.formatMonth(state.month)} appear here by category.")
        }
    } else {
        item(key = "spend_chart") {
            AdCard {
                BarChart(
                    bars = state.spend.take(6).map { it.name.take(8) to it.totalMinor / 100f },
                    description = "Spending by category",
                )
            }
        }
        val total = state.summary.expenseMinor.coerceAtLeast(1)
        items(state.spend, key = { "spend_${it.categoryId}" }) { s ->
            LabeledProgress(
                label = s.name,
                progress = s.totalMinor.toFloat() / total.toFloat(),
                trailing = "${money(s.totalMinor)} · ${(s.totalMinor * 100 / total)}%",
            )
        }
    }
}

private fun LazyListScope.transactionsTab(
    state: FinanceUiState, typeFilter: String, onFilter: (String) -> Unit, shiftMonth: (Long) -> Unit,
    onEdit: (String) -> Unit, onDelete: (String) -> Unit,
) {
    item(key = "month") { MonthSelector(state.month, shiftMonth) }
    item(key = "filter") {
        ChipRow(options = listOf(FILTER_ALL) + TxType.all, selected = typeFilter, onSelect = onFilter, label = ::typeLabel)
        Spacer(Modifier.height(4.dp))
    }
    val rows = if (typeFilter == FILTER_ALL) state.transactions else state.transactions.filter { it.type == typeFilter }
    if (rows.isEmpty()) {
        item(key = "empty") {
            EmptyState(
                Icons.Filled.ReceiptLong,
                if (state.transactions.isEmpty()) "No transactions in ${Dates.formatMonth(state.month)}" else "No ${typeLabel(typeFilter).lowercase()} transactions",
                if (state.accounts.isEmpty()) "Add an account in the Accounts tab, then record income and spending here."
                else "Record income, spending or a transfer with New transaction.",
            )
        }
    } else {
        items(rows, key = { it.id }) { tx ->
            TransactionRow(tx, state, onEdit = { onEdit(tx.id) }, onDelete = { onDelete(tx.id) })
        }
    }
}

@Composable
private fun TransactionRow(tx: Transaction, state: FinanceUiState, onEdit: () -> Unit, onDelete: () -> Unit) {
    val title = when (tx.type) {
        TxType.TRANSFER -> "Transfer"
        else -> state.categoryName(tx.categoryId) ?: "Uncategorised ${typeLabel(tx.type).lowercase()}"
    }
    val accounts = if (tx.type == TxType.TRANSFER) "${state.accountName(tx.accountId)} → ${state.accountName(tx.toAccountId)}" else state.accountName(tx.accountId)
    val subtitle = buildString {
        append(Dates.formatShort(tx.date)).append(" · ").append(accounts)
        if (tx.sourceModule != null) append(" · from ").append(tx.sourceModule.replaceFirstChar { it.uppercase() })
        if (tx.note.isNotBlank()) append(" · ").append(tx.note)
    }
    // The sign carries the meaning; colour only reinforces it.
    val amount = when (tx.type) {
        TxType.INCOME -> "+${money(tx.amountMinor)}"
        TxType.EXPENSE -> "−${money(tx.amountMinor)}"
        else -> money(tx.amountMinor)
    }
    ListRow(
        title = title, subtitle = subtitle, onClick = onEdit, onEdit = onEdit, onDelete = onDelete,
        trailing = {
            Text(
                amount, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold,
                color = when (tx.type) { TxType.INCOME -> AdColors.Good; TxType.EXPENSE -> AdColors.Bad; else -> AdColors.Text },
            )
        },
    )
}

private fun LazyListScope.accountsTab(state: FinanceUiState, onEdit: (String) -> Unit, onDelete: (String) -> Unit) {
    if (state.accounts.isEmpty()) {
        item(key = "empty") {
            EmptyState(Icons.Filled.AccountBalanceWallet, "No accounts yet", "Add your bank accounts, cards, wallets or cash to track balances.")
        }
        return
    }
    item(key = "total") {
        StatTile(
            "Total balance", money(state.totalBalanceMinor), Modifier.fillMaxWidth(),
            sub = "Opening balances plus income, minus expenses",
            valueColor = if (state.totalBalanceMinor < 0) AdColors.Bad else AdColors.Text,
        )
    }
    val active = state.accounts.filter { !it.account.archived }
    val archived = state.accounts.filter { it.account.archived }
    if (active.isNotEmpty()) item(key = "h_active") { SectionHeader("Accounts") }
    items(active, key = { it.account.id }) { row -> AccountListRow(row, onEdit, onDelete) }
    if (archived.isNotEmpty()) item(key = "h_archived") { SectionHeader("Archived") }
    items(archived, key = { it.account.id }) { row -> AccountListRow(row, onEdit, onDelete) }
}

@Composable
private fun AccountListRow(row: AccountRow, onEdit: (String) -> Unit, onDelete: (String) -> Unit) {
    val a = row.account
    ListRow(
        title = a.name,
        subtitle = accountTypeLabel(a.type) + (if (a.archived) " · Archived" else "") + " · Opening ${money(a.openingBalanceMinor)}",
        onClick = { onEdit(a.id) }, onEdit = { onEdit(a.id) }, onDelete = { onDelete(a.id) },
        trailing = {
            Text(
                money(row.balanceMinor), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold,
                color = if (row.balanceMinor < 0) AdColors.Bad else AdColors.Text,
            )
        },
    )
}

private fun LazyListScope.budgetsTab(state: FinanceUiState, shiftMonth: (Long) -> Unit, onEdit: (String) -> Unit, onDelete: (String) -> Unit) {
    item(key = "month") { MonthSelector(state.month, shiftMonth) }
    if (state.budgets.isEmpty()) {
        item(key = "empty") {
            EmptyState(Icons.Filled.PieChart, "No budgets for ${Dates.formatMonth(state.month)}", "Set a monthly limit for an expense category to track spending against it.")
        }
        return
    }
    item(key = "summary") {
        val limit = state.budgets.sumOf { it.progress.limitMinor }
        val spent = state.budgets.sumOf { it.progress.spentMinor }
        val over = state.budgets.count { it.progress.over }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile("Budgeted", money(limit), Modifier.weight(1f))
            StatTile(
                "Spent", money(spent), Modifier.weight(1f),
                sub = if (over > 0) "$over over budget" else "All within budget",
                valueColor = if (over > 0) AdColors.Bad else AdColors.Text,
            )
        }
    }
    items(state.budgets, key = { it.budget.id }) { row ->
        val p = row.progress
        ListRow(
            title = row.categoryName,
            subtitle = if (p.over) "Over budget by ${money(-p.remainingMinor)} (${p.percent}% used)"
            else "${money(p.remainingMinor)} left (${p.percent}% used)",
            onClick = { onEdit(row.budget.id) }, onEdit = { onEdit(row.budget.id) }, onDelete = { onDelete(row.budget.id) },
        )
        LabeledProgress(
            label = if (p.over) "Over budget" else "Within budget",
            progress = p.fraction,
            trailing = "${money(p.spentMinor)} of ${money(p.limitMinor)}",
            over = p.over,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

private fun LazyListScope.categoriesTab(state: FinanceUiState, onEdit: (String) -> Unit, onDelete: (String) -> Unit) {
    if (state.categories.isEmpty()) {
        item(key = "empty") {
            EmptyState(Icons.Filled.Category, "No categories", "Add categories to group your income and spending.")
        }
        return
    }
    val expense = state.categories.filter { it.kind == TxType.EXPENSE }
    val income = state.categories.filter { it.kind == TxType.INCOME }
    if (expense.isNotEmpty()) item(key = "h_expense") { SectionHeader("Expense categories") }
    items(expense, key = { it.id }) { c ->
        ListRow(title = c.name, subtitle = "Expense", onClick = { onEdit(c.id) }, onEdit = { onEdit(c.id) }, onDelete = { onDelete(c.id) })
    }
    if (income.isNotEmpty()) item(key = "h_income") { SectionHeader("Income categories") }
    items(income, key = { it.id }) { c ->
        ListRow(title = c.name, subtitle = "Income", onClick = { onEdit(c.id) }, onEdit = { onEdit(c.id) }, onDelete = { onDelete(c.id) })
    }
}
