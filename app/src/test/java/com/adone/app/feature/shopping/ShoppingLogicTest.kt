package com.adone.app.feature.shopping

import com.adone.app.feature.shopping.domain.ChoreDue
import com.adone.app.feature.shopping.domain.ChoreSchedule
import com.adone.app.feature.shopping.domain.ExpiryState
import com.adone.app.feature.shopping.domain.LineItem
import com.adone.app.feature.shopping.domain.ListTotals
import com.adone.app.feature.shopping.domain.ShoppingMath
import com.adone.app.feature.shopping.domain.Stock
import com.adone.app.feature.shopping.domain.StockLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShoppingLogicTest {
    private val today = 20_777L

    // ── list totals ──

    @Test fun emptyListTotals() {
        val t = ShoppingMath.totals(emptyList())
        assertEquals(ListTotals(), t)
        assertEquals(0f, t.progress, 0f)
        assertEquals(0, t.remaining)
    }

    @Test fun totalsSplitCheckedAndUnchecked() {
        val t = ShoppingMath.totals(
            listOf(
                LineItem(2.0, 150_00, checked = false),   // 300.00
                LineItem(1.0, 99_99, checked = true),     // 99.99
                LineItem(0.5, 80_00, checked = false),    // 40.00
                LineItem(3.0, 0, checked = true),         // no price
            )
        )
        assertEquals(4, t.total)
        assertEquals(2, t.checked)
        assertEquals(2, t.remaining)
        assertEquals(439_99L, t.estimateAllMinor)
        assertEquals(340_00L, t.estimateUncheckedMinor)
        assertEquals(0.5f, t.progress, 0.0001f)
    }

    @Test fun allCheckedMeansNothingLeftToBuy() {
        val t = ShoppingMath.totals(listOf(LineItem(1.0, 10_00, true), LineItem(2.0, 5_00, true)))
        assertEquals(1f, t.progress, 0f)
        assertEquals(0L, t.estimateUncheckedMinor)
        assertEquals(20_00L, t.estimateAllMinor)
    }

    @Test fun lineTotalRoundsHalfUpAndGuardsBadInput() {
        assertEquals(33L, ShoppingMath.lineTotal(0.333, 100))   // 33.3 → 33
        assertEquals(1L, ShoppingMath.lineTotal(0.5, 1))        // 0.5 → 1
        assertEquals(3_33L, ShoppingMath.lineTotal(3.0, 1_11))
        assertEquals(0L, ShoppingMath.lineTotal(0.0, 100))
        assertEquals(0L, ShoppingMath.lineTotal(-1.0, 100))
        assertEquals(0L, ShoppingMath.lineTotal(2.0, 0))
        assertEquals(0L, ShoppingMath.lineTotal(2.0, -5))
        assertEquals(0L, ShoppingMath.lineTotal(Double.NaN, 100))
        // 0.1 × 3 must not pick up binary floating point noise
        assertEquals(30L, ShoppingMath.lineTotal(0.1, 300))
    }

    @Test fun progressBoundaries() {
        assertEquals(0f, ShoppingMath.progress(0, 0), 0f)
        assertEquals(0f, ShoppingMath.progress(0, 5), 0f)
        assertEquals(1f, ShoppingMath.progress(5, 5), 0f)
        assertEquals(1f, ShoppingMath.progress(9, 5), 0f)
        assertEquals(0.25f, ShoppingMath.progress(1, 4), 0.0001f)
    }

    @Test fun quantityFormatting() {
        assertEquals("2", ShoppingMath.formatQuantity(2.0))
        assertEquals("1.5", ShoppingMath.formatQuantity(1.5))
        assertEquals("0.25", ShoppingMath.formatQuantity(0.25))
        assertEquals("0", ShoppingMath.formatQuantity(0.0))
        assertEquals("100", ShoppingMath.formatQuantity(100.0))
        assertEquals("0.333", ShoppingMath.formatQuantity(1.0 / 3))
        assertEquals("0", ShoppingMath.formatQuantity(Double.NaN))
    }

    @Test fun quantityValidation() {
        assertNotNull(ShoppingMath.quantityError(""))
        assertNotNull(ShoppingMath.quantityError("abc"))
        assertNotNull(ShoppingMath.quantityError("1.2.3"))
        assertNotNull(ShoppingMath.quantityError("0"))
        assertNotNull(ShoppingMath.quantityError("-1"))
        assertNull(ShoppingMath.quantityError("0.5"))
        assertNull(ShoppingMath.quantityError(" 3 "))
        assertNotNull(ShoppingMath.quantityError("100001"))
        // inventory allows zero but still not negative
        assertNull(ShoppingMath.quantityError("0", allowZero = true))
        assertNotNull(ShoppingMath.quantityError("-0.1", allowZero = true))
        assertNull(ShoppingMath.parseQuantity("NaN"))
        assertEquals(2.5, ShoppingMath.parseQuantity(" 2.5 ")!!, 0.0)
    }

    // ── stock ──

    @Test fun stockLevels() {
        assertEquals(StockLevel.OUT, Stock.level(0.0, 0.0))
        assertEquals(StockLevel.OUT, Stock.level(0.0, 2.0))
        assertEquals(StockLevel.LOW, Stock.level(1.0, 2.0))
        assertEquals(StockLevel.LOW, Stock.level(2.0, 2.0))   // at the minimum counts as low
        assertEquals(StockLevel.OK, Stock.level(2.5, 2.0))
        assertEquals(StockLevel.OK, Stock.level(1.0, 0.0))    // no minimum set
        assertTrue(Stock.isLow(0.0, 0.0))
        assertFalse(Stock.isLow(3.0, 2.0))
    }

    @Test fun expiryStates() {
        assertEquals(ExpiryState.NONE, Stock.expiry(null, today))
        assertEquals(ExpiryState.EXPIRED, Stock.expiry(today - 1, today))
        assertEquals(ExpiryState.EXPIRING, Stock.expiry(today, today))
        assertEquals(ExpiryState.EXPIRING, Stock.expiry(today + 7, today))
        assertEquals(ExpiryState.FRESH, Stock.expiry(today + 8, today))
        assertFalse(Stock.needsAttention(null, today))
        assertTrue(Stock.needsAttention(today - 30, today))
        assertTrue(Stock.needsAttention(today + 7, today))
        assertFalse(Stock.needsAttention(today + 8, today))
    }

    @Test fun expiryLabels() {
        assertNull(Stock.expiryLabel(null, today))
        assertNull(Stock.expiryLabel(today + 30, today))
        assertEquals("Expired", Stock.expiryLabel(today - 1, today))
        assertEquals("Expires today", Stock.expiryLabel(today, today))
        assertEquals("Expires tomorrow", Stock.expiryLabel(today + 1, today))
        assertEquals("Expires in 7 days", Stock.expiryLabel(today + 7, today))
    }

    @Test fun adjustNeverGoesBelowZero() {
        assertEquals(3.0, Stock.adjust(2.0, 1.0), 0.0)
        assertEquals(1.0, Stock.adjust(2.0, -1.0), 0.0)
        assertEquals(0.0, Stock.adjust(1.0, -1.0), 0.0)
        assertEquals(0.0, Stock.adjust(0.5, -1.0), 0.0)
        assertEquals(0.0, Stock.adjust(0.0, -1.0), 0.0)
        assertEquals(1.5, Stock.adjust(0.5, 1.0), 0.0)
        assertEquals(0.3, Stock.adjust(0.1, 0.2), 0.0) // exact, no 0.30000000000000004
    }

    // ── chores ──

    @Test fun nextDueForRepeatingChore() {
        assertEquals(today + 7, ChoreSchedule.nextDue(today, 7))
        assertEquals(today + 1, ChoreSchedule.nextDue(today, 1))
        // Done late or early: always counted from the day it was actually done.
        assertEquals(today + 3 + 14, ChoreSchedule.nextDue(today + 3, 14))
    }

    @Test fun oneOffChoreHasNoNextDue() {
        assertNull(ChoreSchedule.nextDue(today, 0))
        assertNull(ChoreSchedule.nextDue(today, -1))
        assertTrue(ChoreSchedule.isOneOff(0))
        assertFalse(ChoreSchedule.isOneOff(1))
    }

    @Test fun dueStates() {
        assertEquals(ChoreDue.OVERDUE, ChoreSchedule.dueState(today - 1, today))
        assertEquals(ChoreDue.TODAY, ChoreSchedule.dueState(today, today))
        assertEquals(ChoreDue.UPCOMING, ChoreSchedule.dueState(today + 1, today))
    }

    @Test fun dueAndIntervalLabels() {
        assertEquals("Overdue by 1 day", ChoreSchedule.dueLabel(today - 1, today))
        assertEquals("Overdue by 5 days", ChoreSchedule.dueLabel(today - 5, today))
        assertEquals("Due today", ChoreSchedule.dueLabel(today, today))
        assertEquals("Due tomorrow", ChoreSchedule.dueLabel(today + 1, today))
        assertEquals("Due in 10 days", ChoreSchedule.dueLabel(today + 10, today))
        assertEquals("One-off", ChoreSchedule.intervalLabel(0))
        assertEquals("Every day", ChoreSchedule.intervalLabel(1))
        assertEquals("Every week", ChoreSchedule.intervalLabel(7))
        assertEquals("Every 30 days", ChoreSchedule.intervalLabel(30))
    }

    @Test fun intervalValidation() {
        assertNotNull(ChoreSchedule.intervalError(""))
        assertNotNull(ChoreSchedule.intervalError("x"))
        assertNull(ChoreSchedule.intervalError("0"))
        assertNull(ChoreSchedule.intervalError("7"))
        assertNull(ChoreSchedule.intervalError("3650"))
        assertNotNull(ChoreSchedule.intervalError("3651"))
        assertNotNull(ChoreSchedule.intervalError("-1"))
    }
}
