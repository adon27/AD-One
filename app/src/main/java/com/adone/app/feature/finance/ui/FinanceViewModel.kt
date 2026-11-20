package com.adone.app.feature.finance.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.Account
import com.adone.app.core.database.entity.AccountType
import com.adone.app.core.database.entity.Budget
import com.adone.app.core.database.entity.FinCategory
import com.adone.app.core.database.entity.Transaction
import com.adone.app.core.database.entity.TxType
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Money
import com.adone.app.core.util.Validate
import com.adone.app.feature.finance.data.FinanceRepository
import com.adone.app.feature.finance.domain.BudgetProgress
import com.adone.app.feature.finance.domain.FinanceCalc
import com.adone.app.feature.finance.domain.MonthSummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.time.YearMonth

data class AccountRow(val account: Account, val balanceMinor: Long)
data class CategorySpend(val categoryId: String?, val name: String, val totalMinor: Long)
data class BudgetRow(val budget: Budget, val categoryName: String, val progress: BudgetProgress)

data class FinanceUiState(
    val loading: Boolean = true,
    val month: YearMonth = YearMonth.now(),
    val accounts: List<AccountRow> = emptyList(),
    val categories: List<FinCategory> = emptyList(),
    /** Transactions of [month], newest first. */
    val transactions: List<Transaction> = emptyList(),
    val summary: MonthSummary = MonthSummary(),
    val totalBalanceMinor: Long = 0,
    val spend: List<CategorySpend> = emptyList(),
    val budgets: List<BudgetRow> = emptyList(),
) {
    val monthKey: Int get() = Dates.monthKey(month)
    fun accountName(id: String?): String = accounts.firstOrNull { it.account.id == id }?.account?.name ?: "Unknown account"
    fun categoryName(id: String?): String? = categories.firstOrNull { it.id == id }?.name
}

data class TxFormErrors(val amount: String? = null, val account: String? = null, val toAccount: String? = null, val date: String? = null, val note: String? = null) {
    val ok get() = amount == null && account == null && toAccount == null && date == null && note == null
}

data class AccountFormErrors(val name: String? = null, val type: String? = null, val opening: String? = null) {
    val ok get() = name == null && type == null && opening == null
}

data class CategoryFormErrors(val name: String? = null, val kind: String? = null) {
    val ok get() = name == null && kind == null
}

data class BudgetFormErrors(val category: String? = null, val limit: String? = null) {
    val ok get() = category == null && limit == null
}

class FinanceViewModel(private val repo: FinanceRepository) : ViewModel() {
    private val month = MutableStateFlow(YearMonth.now())

    init {
        viewModelScope.launch { repo.ensureDefaultCategories() }
    }

    val state: StateFlow<FinanceUiState> = combine(
        month, repo.observeAccounts(), repo.observeCategories(), repo.observeTransactions(), repo.observeBudgets(),
    ) { ym, accounts, categories, transactions, budgets ->
        val from = Dates.monthStart(ym)
        val to = Dates.monthEnd(ym)
        val balances = FinanceCalc.balances(accounts.associate { it.id to it.openingBalanceMinor }, transactions)
        val names = categories.associate { it.id to it.name }
        val spend = FinanceCalc.spendByCategory(transactions, from, to)
        val spendMap = spend.toMap()
        val key = Dates.monthKey(ym)
        FinanceUiState(
            loading = false,
            month = ym,
            accounts = accounts.map { AccountRow(it, balances[it.id] ?: it.openingBalanceMinor) },
            categories = categories,
            transactions = transactions.filter { FinanceCalc.inRange(it, from, to) },
            summary = FinanceCalc.monthSummary(transactions, from, to),
            totalBalanceMinor = balances.values.sum(),
            spend = spend.map { (id, total) -> CategorySpend(id, names[id] ?: "Uncategorised", total) },
            budgets = budgets.filter { it.monthKey == key }
                .map { BudgetRow(it, names[it.categoryId] ?: "Deleted category", FinanceCalc.budgetProgress(it.limitMinor, spendMap[it.categoryId] ?: 0)) }
                .sortedBy { it.categoryName.lowercase() },
        )
    }.stateInVm(viewModelScope, FinanceUiState())

    fun setMonth(monthKey: Int) { month.value = Dates.yearMonth(monthKey) }

    // ── Transactions ──

    fun validateTransaction(type: String, amount: String, accountId: String?, toAccountId: String?, date: Long?, note: String): TxFormErrors {
        val known = state.value.accounts.map { it.account.id }.toSet()
        return TxFormErrors(
            amount = Validate.amount(amount),
            account = if (accountId == null || accountId !in known) (if (type == TxType.TRANSFER) "Source account is required" else "Account is required") else null,
            toAccount = FinanceCalc.transferTargetError(type, accountId, toAccountId)
                ?: if (type == TxType.TRANSFER && toAccountId !in known) "Destination account is required" else null,
            date = if (date == null) "Date is required" else null,
            note = Validate.maxLength(note.trim(), 200, "Note"),
        )
    }

    fun saveTransaction(
        existing: Transaction?, type: String, amount: String, accountId: String?, toAccountId: String?,
        categoryId: String?, date: Long?, note: String,
    ): TxFormErrors {
        val errors = validateTransaction(type, amount, accountId, toAccountId, date, note)
        if (!errors.ok) return errors
        val kind = state.value.categories.firstOrNull { it.id == categoryId }?.kind
        val category = if (kind != null && FinanceCalc.categoryAllowed(type, kind)) categoryId else null
        val minor = Money.parse(amount)!!
        val tx = (existing ?: Transaction(accountId = accountId!!, amountMinor = minor, date = date!!)).copy(
            accountId = accountId!!,
            toAccountId = if (type == TxType.TRANSFER) toAccountId else null,
            type = type, amountMinor = minor, categoryId = category, date = date!!, note = note.trim(),
        )
        viewModelScope.launch { repo.saveTransaction(tx) }
        return errors
    }

    fun deleteTransaction(id: String) = viewModelScope.launch { repo.deleteTransaction(id) }

    // ── Accounts ──

    fun validateAccount(existing: Account?, name: String, type: String, opening: String): AccountFormErrors {
        val trimmed = name.trim()
        val duplicate = state.value.accounts.any { it.account.id != existing?.id && it.account.name.equals(trimmed, ignoreCase = true) }
        return AccountFormErrors(
            name = Validate.name(name, "Account name", max = 40) ?: if (duplicate) "An account with this name already exists" else null,
            type = if (type !in AccountType.all) "Pick an account type" else null,
            opening = Validate.optionalAmount(opening),
        )
    }

    fun saveAccount(existing: Account?, name: String, type: String, opening: String, openingNegative: Boolean, archived: Boolean): AccountFormErrors {
        val errors = validateAccount(existing, name, type, opening)
        if (!errors.ok) return errors
        val minor = (if (opening.isBlank()) 0L else Money.parse(opening)!!).let { if (openingNegative) -it else it }
        val account = (existing ?: Account(name = name.trim())).copy(name = name.trim(), type = type, openingBalanceMinor = minor, archived = archived)
        viewModelScope.launch { repo.saveAccount(account) }
        return errors
    }

    fun deleteAccount(id: String) = viewModelScope.launch { repo.deleteAccount(id) }

    // ── Categories ──

    fun validateCategory(existing: FinCategory?, name: String, kind: String): CategoryFormErrors {
        val trimmed = name.trim()
        val duplicate = state.value.categories.any { it.id != existing?.id && it.kind == kind && it.name.equals(trimmed, ignoreCase = true) }
        return CategoryFormErrors(
            name = Validate.name(name, "Category name", max = 40) ?: if (duplicate) "This category already exists" else null,
            kind = if (kind != TxType.EXPENSE && kind != TxType.INCOME) "Pick expense or income" else null,
        )
    }

    fun saveCategory(existing: FinCategory?, name: String, kind: String): CategoryFormErrors {
        // The kind of an existing category is fixed: its transactions and budgets depend on it.
        val effectiveKind = existing?.kind ?: kind
        val errors = validateCategory(existing, name, effectiveKind)
        if (!errors.ok) return errors
        val category = (existing ?: FinCategory(name = name.trim())).copy(name = name.trim(), kind = effectiveKind)
        viewModelScope.launch { repo.saveCategory(category) }
        return errors
    }

    fun deleteCategory(id: String) = viewModelScope.launch { repo.deleteCategory(id) }

    // ── Budgets ──

    fun validateBudget(categoryId: String?, limit: String): BudgetFormErrors {
        val category = state.value.categories.firstOrNull { it.id == categoryId }
        return BudgetFormErrors(
            category = if (category == null || category.kind != TxType.EXPENSE) "Pick an expense category" else null,
            limit = Validate.amount(limit, "Monthly limit"),
        )
    }

    fun saveBudget(existing: Budget?, categoryId: String?, limit: String): BudgetFormErrors {
        val errors = validateBudget(categoryId, limit)
        if (!errors.ok) return errors
        val monthKey = existing?.monthKey ?: state.value.monthKey
        val minor = Money.parse(limit)!!
        viewModelScope.launch { repo.setBudget(existing?.id, monthKey, categoryId!!, minor) }
        return errors
    }

    fun deleteBudget(id: String) = viewModelScope.launch { repo.deleteBudget(id) }
}
