package com.adone.app.feature.vehicle

import com.adone.app.feature.vehicle.domain.Fill
import com.adone.app.feature.vehicle.domain.FuelEconomy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FuelEconomyTest {
    private fun fill(day: Long, odo: Double, qty: Double, cost: Long = 0, full: Boolean = true, id: String = "f$day") =
        Fill(date = day, odometerKm = odo, quantity = qty, costMinor = cost, fullTank = full, id = id)

    @Test fun noFillsGivesEmptyStats() {
        val s = FuelEconomy.stats(emptyList())
        assertNull(s.kmPerUnit)
        assertNull(s.costPerKmMinor)
        assertEquals(0, s.totalSpendMinor)
        assertEquals(0.0, s.totalDistanceKm, 0.0)
        assertEquals(0, s.fillCount)
    }

    @Test fun singleFillHasSpendButNoEconomy() {
        val s = FuelEconomy.stats(listOf(fill(1, 1000.0, 40.0, cost = 4000_00)))
        assertNull(s.kmPerUnit)
        assertNull(s.costPerKmMinor)
        assertEquals(4000_00, s.totalSpendMinor)
        assertEquals(0.0, s.totalDistanceKm, 0.0)
        assertEquals(1, s.fillCount)
    }

    @Test fun twoFullFillsUseTheSecondFillsFuel() {
        // 500 km on the 25 L needed to refill: 20 km/L. The first fill's 40 L was burnt before tracking began.
        val s = FuelEconomy.stats(listOf(fill(1, 1000.0, 40.0, cost = 4000_00), fill(8, 1500.0, 25.0, cost = 2500_00)))
        assertEquals(20.0, s.kmPerUnit!!, 1e-9)
        assertEquals(500.0, s.totalDistanceKm, 1e-9)
        assertEquals(6500_00, s.totalSpendMinor)
        // 2500.00 for 500 km = 5.00 per km.
        assertEquals(5_00L, s.costPerKmMinor)
    }

    @Test fun partialFillsAccumulateUntilTheNextFullTank() {
        val s = FuelEconomy.stats(
            listOf(
                fill(1, 1000.0, 40.0),
                fill(4, 1300.0, 10.0, full = false),
                fill(6, 1450.0, 5.0, full = false),
                fill(9, 1600.0, 15.0),
            )
        )
        // 600 km on 10 + 5 + 15 = 30 L.
        assertEquals(20.0, s.kmPerUnit!!, 1e-9)
        assertEquals(600.0, s.totalDistanceKm, 1e-9)
    }

    @Test fun severalSegmentsAreWeightedByDistance() {
        val s = FuelEconomy.stats(listOf(fill(1, 0.0, 30.0), fill(2, 100.0, 10.0), fill(3, 500.0, 20.0)))
        // 500 km on 30 L, not the mean of 10 and 20 km/L.
        assertEquals(500.0 / 30.0, s.kmPerUnit!!, 1e-9)
    }

    @Test fun unorderedInputGivesTheSameResult() {
        val ordered = listOf(
            fill(1, 1000.0, 40.0, cost = 100_00), fill(4, 1300.0, 10.0, cost = 30_00, full = false),
            fill(9, 1600.0, 20.0, cost = 60_00), fill(15, 2100.0, 30.0, cost = 90_00),
        )
        val expected = FuelEconomy.stats(ordered)
        assertEquals(expected, FuelEconomy.stats(ordered.reversed()))
        assertEquals(expected, FuelEconomy.stats(listOf(ordered[2], ordered[0], ordered[3], ordered[1])))
        assertEquals(1100.0 / 60.0, expected.kmPerUnit!!, 1e-9)
    }

    @Test fun zeroDistanceGivesNoEconomyInsteadOfDividingByZero() {
        val s = FuelEconomy.stats(listOf(fill(1, 1000.0, 40.0, cost = 10_00), fill(2, 1000.0, 5.0, cost = 5_00)))
        assertNull(s.kmPerUnit)
        assertNull(s.costPerKmMinor)
        assertEquals(0.0, s.totalDistanceKm, 0.0)
        assertEquals(15_00, s.totalSpendMinor)
    }

    @Test fun fuelFromAZeroDistanceFillCarriesIntoTheNextStretch() {
        val s = FuelEconomy.stats(listOf(fill(1, 1000.0, 40.0), fill(2, 1000.0, 5.0), fill(5, 1300.0, 10.0)))
        // 300 km on 5 + 10 = 15 L.
        assertEquals(20.0, s.kmPerUnit!!, 1e-9)
    }

    @Test fun zeroQuantityNeverProducesInfinity() {
        val s = FuelEconomy.stats(listOf(fill(1, 1000.0, 40.0), fill(2, 1200.0, 0.0)))
        assertNull(s.kmPerUnit)
        assertEquals(200.0, s.totalDistanceKm, 1e-9)
    }

    @Test fun onlyPartialFillsCannotMeasureEconomy() {
        val s = FuelEconomy.stats(listOf(fill(1, 1000.0, 10.0, full = false), fill(2, 1200.0, 12.0, full = false)))
        assertNull(s.kmPerUnit)
        assertEquals(200.0, s.totalDistanceKm, 1e-9)
    }

    @Test fun fillsBeforeTheFirstFullTankAndAfterTheLastAreLeftOut() {
        val s = FuelEconomy.stats(
            listOf(
                fill(1, 900.0, 12.0, full = false),
                fill(2, 1000.0, 30.0),
                fill(6, 1500.0, 25.0),
                fill(8, 1700.0, 9.0, full = false),
            )
        )
        assertEquals(20.0, s.kmPerUnit!!, 1e-9)
        assertEquals(800.0, s.totalDistanceKm, 1e-9)
    }

    @Test fun costPerKmExcludesTheFirstFillAndRounds() {
        val s = FuelEconomy.stats(listOf(fill(1, 1000.0, 40.0, cost = 9999_00), fill(5, 1300.0, 20.0, cost = 1000_00)))
        // 1000.00 / 300 km = 3.3333 → 3.33 per km.
        assertEquals(3_33L, s.costPerKmMinor)
    }

    @Test fun invalidReadingsAreIgnored() {
        val s = FuelEconomy.stats(listOf(fill(1, 1000.0, 40.0), fill(2, Double.NaN, 10.0), fill(3, -5.0, 10.0), fill(4, 1500.0, 25.0)))
        assertEquals(2, s.fillCount)
        assertEquals(20.0, s.kmPerUnit!!, 1e-9)
    }

    // ── Odometer warnings ──

    @Test fun increasingReadingsRaiseNoWarning() {
        assertTrue(FuelEconomy.odometerWarnings(listOf(fill(1, 1000.0, 1.0), fill(2, 1200.0, 1.0), fill(3, 1200.0, 1.0))).isEmpty())
        assertTrue(FuelEconomy.odometerWarnings(emptyList()).isEmpty())
    }

    @Test fun readingLowerThanAnEarlierDateIsFlagged() {
        val fills = listOf(fill(3, 1100.0, 1.0, id = "late"), fill(1, 1000.0, 1.0, id = "a"), fill(2, 1500.0, 1.0, id = "b"))
        assertEquals(setOf("late"), FuelEconomy.odometerWarnings(fills))
    }

    @Test fun sameDayFillsDoNotFlagEachOther() {
        val fills = listOf(fill(1, 1000.0, 1.0, id = "a"), fill(1, 900.0, 1.0, id = "b"))
        assertTrue(FuelEconomy.odometerWarnings(fills).isEmpty())
    }

    @Test fun belowEarlierChecksAProspectiveEntry() {
        val fills = listOf(fill(1, 1000.0, 1.0, id = "a"), fill(5, 1500.0, 1.0, id = "b"))
        assertTrue(FuelEconomy.isBelowEarlier(fills, date = 6, odometerKm = 1400.0))
        assertFalse(FuelEconomy.isBelowEarlier(fills, date = 6, odometerKm = 1500.0))
        assertFalse(FuelEconomy.isBelowEarlier(fills, date = 3, odometerKm = 1200.0))
        // Editing entry "b" itself must not compare it with its own old value.
        assertFalse(FuelEconomy.isBelowEarlier(fills, date = 6, odometerKm = 1400.0, ignoreId = "b"))
    }
}
