package com.adone.app.feature.finance

import com.adone.app.core.database.entity.Transaction
import com.adone.app.core.database.entity.TxType
import com.adone.app.feature.finance.domain.FinanceCalc
import com.adone.app.feature.finance.domain.MonthSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class FinanceCalcTest {
    private val nov1 = LocalDate.of(2026, 11, 1).toEpochDay()
    private val nov30 = LocalDate.of(2026, 11, 30).toEpochDay()

    private fun tx(
        type: String, amount: Long, account: String = "a", to: String? = null, category: String? = null,
        date: Long = nov1 + 5, deleted: Boolean = false,
    ) = Transaction(accountId = account, toAccountId = to, type = type, amountMinor = amount, categoryId = category, date = date, deleted = deleted)

    // ── Account balance ──

    @Test fun balanceWithoutTransactionsIsOpening() {
        assertEquals(500_00, FinanceCalc.accountBalance("a", 500_00, emptyList()))
        assertEquals(0, FinanceCalc.accountBalance("a", 0, emptyList()))
    }

    @Test fun balanceAddsIncomeAndSubtractsExpense() {
        val txs = listOf(tx(TxType.INCOME, 1000_00), tx(TxType.EXPENSE, 250_50), tx(TxType.EXPENSE, 49_50))
        assertEquals(100_00 + 1000_00 - 300_00, FinanceCalc.accountBalance("a", 100_00, txs))
    }

    @Test fun transferMovesMoneyBetweenAccounts() {
        val txs = listOf(tx(TxType.TRANSFER, 300_00, account = "a", to = "b"))
        assertEquals(700_00, FinanceCalc.accountBalance("a", 1000_00, txs))
        assertEquals(350_00, FinanceCalc.accountBalance("b", 50_00, txs))
        assertEquals(10_00, FinanceCalc.accountBalance("c", 10_00, txs))
    }

    @Test fun balanceIgnoresOtherAccountsAndDeletedRows() {
        val txs = listOf(
            tx(TxType.INCOME, 100_00, account = "b"),
            tx(TxType.EXPENSE, 40_00, deleted = true),
            tx(TxType.TRANSFER, 10_00, account = "b", to = "a", deleted = true),
        )
        assertEquals(0, FinanceCalc.accountBalance("a", 0, txs))
    }

    @Test fun balanceCanGoNegative() {
        assertEquals(-75_00, FinanceCalc.accountBalance("a", 25_00, listOf(tx(TxType.EXPENSE, 100_00))))
        assertEquals(-150_00, FinanceCalc.accountBalance("a", -50_00, listOf(tx(TxType.EXPENSE, 100_00))))
    }

    @Test fun balancesMatchPerAccountCalculation() {
        val txs = listOf(
            tx(TxType.INCOME, 900_00, account = "a"), tx(TxType.EXPENSE, 120_00, account = "b"),
            tx(TxType.TRANSFER, 200_00, account = "a", to = "b"), tx(TxType.TRANSFER, 5_00, account = "b", to = "gone"),
            tx(TxType.EXPENSE, 1_00, account = "a", deleted = true),
        )
        val openings = mapOf("a" to 10_00L, "b" to 0L)
        val all = FinanceCalc.balances(openings, txs)
        assertEquals(setOf("a", "b"), all.keys)
        openings.forEach { (id, opening) -> assertEquals(FinanceCalc.accountBalance(id, opening, txs), all[id]) }
        assertEquals(710_00L, all["a"])
        assertEquals(75_00L, all["b"])
    }

    @Test fun transferBetweenOwnAccountsKeepsTotal() {
        val openings = mapOf("a" to 400_00L, "b" to 100_00L)
        val all = FinanceCalc.balances(openings, listOf(tx(TxType.TRANSFER, 250_00, account = "a", to = "b")))
        assertEquals(500_00L, all.values.sum())
    }

    // ── Month summary ──

    @Test fun summaryOfNothingIsZero() {
        assertEquals(MonthSummary(0, 0), FinanceCalc.monthSummary(emptyList(), nov1, nov30))
        assertEquals(0, FinanceCalc.monthSummary(emptyList(), nov1, nov30).netMinor)
    }

    @Test fun summaryCountsOnlyTheMonthAndExcludesTransfers() {
        val txs = listOf(
            tx(TxType.INCOME, 5000_00, date = nov1),
            tx(TxType.EXPENSE, 1200_00, date = nov30),
            tx(TxType.EXPENSE, 300_00, date = nov1 - 1),
            tx(TxType.INCOME, 700_00, date = nov30 + 1),
            tx(TxType.TRANSFER, 999_00, to = "b", date = nov1 + 3),
            tx(TxType.EXPENSE, 50_00, deleted = true),
        )
        val s = FinanceCalc.monthSummary(txs, nov1, nov30)
        assertEquals(5000_00, s.incomeMinor)
        assertEquals(1200_00, s.expenseMinor)
        assertEquals(3800_00, s.netMinor)
    }

    @Test fun netIsNegativeWhenSpendingExceedsIncome() {
        val s = FinanceCalc.monthSummary(listOf(tx(TxType.INCOME, 100_00), tx(TxType.EXPENSE, 130_00)), nov1, nov30)
        assertEquals(-30_00, s.netMinor)
    }

    @Test fun spendByCategoryGroupsExpensesLargestFirst() {
        val txs = listOf(
            tx(TxType.EXPENSE, 100_00, category = "food"), tx(TxType.EXPENSE, 50_00, category = "food"),
            tx(TxType.EXPENSE, 400_00, category = "rent"), tx(TxType.EXPENSE, 20_00, category = null),
            tx(TxType.INCOME, 900_00, category = "salary"), tx(TxType.EXPENSE, 77_00, category = "food", date = nov30 + 2),
        )
        assertEquals(listOf("rent" to 400_00L, "food" to 150_00L, null to 20_00L), FinanceCalc.spendByCategory(txs, nov1, nov30))
        assertTrue(FinanceCalc.spendByCategory(emptyList(), nov1, nov30).isEmpty())
    }

    // ── Budget progress ──

    @Test fun budgetUnderLimit() {
        val p = FinanceCalc.budgetProgress(1000_00, 250_00)
        assertFalse(p.over)
        assertEquals(750_00, p.remainingMinor)
        assertEquals(0.25f, p.fraction, 0.0001f)
        assertEquals(25, p.percent)
    }

    @Test fun budgetExactlyAtLimitIsNotOver() {
        val p = FinanceCalc.budgetProgress(1000_00, 1000_00)
        assertFalse(p.over)
        assertEquals(0, p.remainingMinor)
        assertEquals(1f, p.fraction, 0.0001f)
        assertEquals(100, p.percent)
    }

    @Test fun budgetOverLimitClampsFractionButNotPercent() {
        val p = FinanceCalc.budgetProgress(1000_00, 1500_01)
        assertTrue(p.over)
        assertEquals(-500_01, p.remainingMinor)
        assertEquals(1f, p.fraction, 0.0001f)
        assertEquals(150, p.percent)
    }

    @Test fun budgetWithNoSpendAndZeroLimit() {
        val none = FinanceCalc.budgetProgress(1000_00, 0)
        assertEquals(0f, none.fraction, 0.0001f)
        assertEquals(0, none.percent)
        val zero = FinanceCalc.budgetProgress(0, 0)
        assertFalse(zero.over)
        assertEquals(0f, zero.fraction, 0.0001f)
        val zeroSpent = FinanceCalc.budgetProgress(0, 10_00)
        assertTrue(zeroSpent.over)
        assertEquals(1f, zeroSpent.fraction, 0.0001f)
    }

    // ── Form rules ──

    @Test fun categoryMustMatchTransactionKind() {
        assertTrue(FinanceCalc.categoryAllowed(TxType.EXPENSE, TxType.EXPENSE))
        assertTrue(FinanceCalc.categoryAllowed(TxType.INCOME, TxType.INCOME))
        assertFalse(FinanceCalc.categoryAllowed(TxType.EXPENSE, TxType.INCOME))
        assertFalse(FinanceCalc.categoryAllowed(TxType.TRANSFER, TxType.EXPENSE))
        assertTrue(FinanceCalc.categoryAllowed(TxType.TRANSFER, null))
    }

    @Test fun transferNeedsADifferentDestination() {
        assertNull(FinanceCalc.transferTargetError(TxType.EXPENSE, "a", null))
        assertNotNull(FinanceCalc.transferTargetError(TxType.TRANSFER, "a", null))
        assertNotNull(FinanceCalc.transferTargetError(TxType.TRANSFER, "a", ""))
        assertNotNull(FinanceCalc.transferTargetError(TxType.TRANSFER, "a", "a"))
        assertNull(FinanceCalc.transferTargetError(TxType.TRANSFER, "a", "b"))
    }
}
