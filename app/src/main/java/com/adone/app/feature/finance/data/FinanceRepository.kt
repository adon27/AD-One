package com.adone.app.feature.finance.data

import com.adone.app.core.database.dao.AccountDao
import com.adone.app.core.database.dao.BudgetDao
import com.adone.app.core.database.dao.FinCategoryDao
import com.adone.app.core.database.dao.TransactionDao
import com.adone.app.core.database.entity.Account
import com.adone.app.core.database.entity.Budget
import com.adone.app.core.database.entity.FinCategory
import com.adone.app.core.database.entity.Transaction
import com.adone.app.core.database.entity.TxType
import com.adone.app.core.di.AppContainer
import kotlinx.coroutines.flow.Flow

class FinanceRepository(
    private val accounts: AccountDao,
    private val categories: FinCategoryDao,
    private val transactions: TransactionDao,
    private val budgets: BudgetDao,
) {
    constructor(c: AppContainer) : this(c.db.accountDao(), c.db.finCategoryDao(), c.db.transactionDao(), c.db.budgetDao())

    fun observeAccounts(): Flow<List<Account>> = accounts.observeAll()
    fun observeCategories(): Flow<List<FinCategory>> = categories.observeAll()
    fun observeTransactions(): Flow<List<Transaction>> = transactions.observeAll()
    fun observeBudgets(): Flow<List<Budget>> = budgets.observeAll()

    /**
     * Creates the default category set the first time Finance is opened. Uses fixed ids so two devices
     * that both initialise before their first sync end up with one set, not two.
     */
    suspend fun ensureDefaultCategories() {
        if (categories.countAny() > 0) return
        val expense = DEFAULT_EXPENSE.map { (key, name) -> FinCategory(id = "default-expense-$key", name = name, kind = TxType.EXPENSE) }
        val income = DEFAULT_INCOME.map { (key, name) -> FinCategory(id = "default-income-$key", name = name, kind = TxType.INCOME) }
        // updatedAt = 0: a rename or delete made on any device always wins over freshly seeded defaults.
        categories.upsertAll((expense + income).map { it.copy(updatedAt = 0) })
    }

    suspend fun saveAccount(account: Account) = accounts.save(account)

    /** Deleting an account also removes every transaction that touches it (including transfers). */
    suspend fun deleteAccount(accountId: String) {
        transactions.softDeleteByAccount(accountId, System.currentTimeMillis())
        accounts.softDelete(accountId)
    }

    suspend fun saveCategory(category: FinCategory) = categories.save(category)

    /** Transactions keep their amounts but become uncategorised; budgets of the category are removed. */
    suspend fun deleteCategory(categoryId: String) {
        val now = System.currentTimeMillis()
        transactions.clearCategory(categoryId, now)
        budgets.softDeleteByCategory(categoryId, now)
        categories.softDelete(categoryId)
    }

    suspend fun saveTransaction(tx: Transaction) = transactions.save(tx)
    suspend fun deleteTransaction(id: String) = transactions.softDelete(id)

    /**
     * One budget per category per month: when a budget already exists for ([monthKey], [categoryId]) its limit
     * is replaced. [editingId] is the budget being edited, removed if the edit moved it onto another category.
     */
    suspend fun setBudget(editingId: String?, monthKey: Int, categoryId: String, limitMinor: Long) {
        val target = budgets.getFor(monthKey, categoryId)
        val editing = editingId?.let { budgets.get(it) }
        when {
            target != null -> {
                budgets.save(target.copy(limitMinor = limitMinor))
                if (editing != null && editing.id != target.id) budgets.softDelete(editing.id)
            }
            editing != null -> budgets.save(editing.copy(categoryId = categoryId, monthKey = monthKey, limitMinor = limitMinor))
            else -> budgets.save(Budget(categoryId = categoryId, monthKey = monthKey, limitMinor = limitMinor))
        }
    }

    suspend fun deleteBudget(id: String) = budgets.softDelete(id)

    private companion object {
        val DEFAULT_EXPENSE = listOf(
            "food" to "Food & Dining", "groceries" to "Groceries", "transport" to "Transport",
            "housing" to "Housing & Rent", "utilities" to "Bills & Utilities", "health" to "Health",
            "shopping" to "Shopping", "entertainment" to "Entertainment", "education" to "Education",
            "travel" to "Travel", "other" to "Other",
        )
        val DEFAULT_INCOME = listOf(
            "salary" to "Salary", "business" to "Business", "investments" to "Interest & Investments",
            "gifts" to "Gifts", "other" to "Other income",
        )
    }
}
