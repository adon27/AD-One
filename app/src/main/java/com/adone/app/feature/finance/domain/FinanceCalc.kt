package com.adone.app.feature.finance.domain

import com.adone.app.core.database.entity.Transaction
import com.adone.app.core.database.entity.TxType

/** Income and expense of a period. Transfers move money between own accounts and count as neither. */
data class MonthSummary(val incomeMinor: Long = 0, val expenseMinor: Long = 0) {
    val netMinor: Long get() = incomeMinor - expenseMinor
}

/** Spend against a monthly limit. */
data class BudgetProgress(val limitMinor: Long, val spentMinor: Long) {
    val remainingMinor: Long get() = limitMinor - spentMinor
    val over: Boolean get() = spentMinor > limitMinor

    /** 0..1 for progress bars. */
    val fraction: Float
        get() = when {
            limitMinor <= 0 -> if (spentMinor > 0) 1f else 0f
            else -> (spentMinor.toDouble() / limitMinor.toDouble()).toFloat().coerceIn(0f, 1f)
        }

    /** Whole percent of the limit used; may exceed 100. */
    val percent: Int
        get() = if (limitMinor <= 0) (if (spentMinor > 0) 100 else 0) else ((spentMinor * 100) / limitMinor).toInt()
}

/** Pure finance arithmetic (unit tested). Amounts are minor units; dates are epoch days. */
object FinanceCalc {

    /** Effect of one transaction on [accountId]: positive adds to the balance, negative reduces it. */
    fun effectOn(accountId: String, tx: Transaction): Long {
        if (tx.deleted) return 0
        return when (tx.type) {
            TxType.INCOME -> if (tx.accountId == accountId) tx.amountMinor else 0
            TxType.EXPENSE -> if (tx.accountId == accountId) -tx.amountMinor else 0
            TxType.TRANSFER -> {
                var delta = 0L
                if (tx.accountId == accountId) delta -= tx.amountMinor
                if (tx.toAccountId == accountId) delta += tx.amountMinor
                delta
            }
            else -> 0
        }
    }

    /** opening + income − expense − transfers out + transfers in. */
    fun accountBalance(accountId: String, openingMinor: Long, transactions: List<Transaction>): Long =
        openingMinor + transactions.sumOf { effectOn(accountId, it) }

    /** Balances for many accounts in one pass. [openings] = account id to opening balance. */
    fun balances(openings: Map<String, Long>, transactions: List<Transaction>): Map<String, Long> {
        val result = openings.toMutableMap()
        for (tx in transactions) {
            if (tx.deleted) continue
            when (tx.type) {
                TxType.INCOME -> result.computeIfPresent(tx.accountId) { _, v -> v + tx.amountMinor }
                TxType.EXPENSE -> result.computeIfPresent(tx.accountId) { _, v -> v - tx.amountMinor }
                TxType.TRANSFER -> {
                    result.computeIfPresent(tx.accountId) { _, v -> v - tx.amountMinor }
                    tx.toAccountId?.let { to -> result.computeIfPresent(to) { _, v -> v + tx.amountMinor } }
                }
            }
        }
        return result
    }

    fun inRange(tx: Transaction, from: Long, to: Long): Boolean = !tx.deleted && tx.date in from..to

    /** Income and expense between [from] and [to] (inclusive epoch days). */
    fun monthSummary(transactions: List<Transaction>, from: Long, to: Long): MonthSummary {
        var income = 0L
        var expense = 0L
        for (tx in transactions) {
            if (!inRange(tx, from, to)) continue
            when (tx.type) {
                TxType.INCOME -> income += tx.amountMinor
                TxType.EXPENSE -> expense += tx.amountMinor
            }
        }
        return MonthSummary(income, expense)
    }

    /** Expense total per category id (null = uncategorised) between [from] and [to], largest first. */
    fun spendByCategory(transactions: List<Transaction>, from: Long, to: Long): List<Pair<String?, Long>> =
        transactions.asSequence()
            .filter { inRange(it, from, to) && it.type == TxType.EXPENSE }
            .groupBy { it.categoryId }
            .map { (id, list) -> id to list.sumOf { it.amountMinor } }
            .sortedByDescending { it.second }

    fun budgetProgress(limitMinor: Long, spentMinor: Long): BudgetProgress =
        BudgetProgress(limitMinor.coerceAtLeast(0), spentMinor.coerceAtLeast(0))

    /** A category may be attached only to a transaction of the same kind; transfers carry none. */
    fun categoryAllowed(txType: String, categoryKind: String?): Boolean =
        categoryKind == null || (txType != TxType.TRANSFER && txType == categoryKind)

    /** Error text for the destination account of a transaction, or null when valid. */
    fun transferTargetError(txType: String, accountId: String?, toAccountId: String?): String? = when {
        txType != TxType.TRANSFER -> null
        toAccountId.isNullOrBlank() -> "Destination account is required"
        toAccountId == accountId -> "Destination must differ from the source account"
        else -> null
    }
}
