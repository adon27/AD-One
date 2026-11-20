package com.adone.app.feature.vehicle.domain

/** One refuelling, stripped to what the calculator needs. Quantity is litres (kWh for electric vehicles). */
data class Fill(
    val date: Long,
    val odometerKm: Double,
    val quantity: Double,
    val costMinor: Long = 0,
    val fullTank: Boolean = true,
    val id: String = "",
)

data class FuelStats(
    /** Kilometres per litre (or per kWh), or null while there are not two full-tank fills a distance apart. */
    val kmPerUnit: Double? = null,
    /** Running cost in minor units per kilometre, or null while no distance has been covered. */
    val costPerKmMinor: Long? = null,
    val totalSpendMinor: Long = 0,
    val totalDistanceKm: Double = 0.0,
    val fillCount: Int = 0,
)

/** Pure fuel arithmetic (unit tested). Input order does not matter. */
object FuelEconomy {

    private fun usable(f: Fill) = f.odometerKm.isFinite() && f.quantity.isFinite() && f.odometerKm >= 0 && f.quantity >= 0

    /**
     * Economy uses the full-tank method: the fuel added after one full fill, up to and including the next full
     * fill, is what the distance between those two fills consumed. Partial fills in between accumulate.
     * Fills before the first full tank and after the last one cannot be attributed and are left out.
     *
     * Cost per km divides the cost of every fill except the first (by odometer) by the total distance, because
     * the first fill paid for distance driven before tracking started.
     */
    fun stats(fills: List<Fill>): FuelStats {
        val sorted = fills.filter(::usable).sortedWith(compareBy<Fill>({ it.odometerKm }, { it.date }))
        if (sorted.isEmpty()) return FuelStats()
        val totalSpend = sorted.sumOf { it.costMinor }
        val distance = (sorted.last().odometerKm - sorted.first().odometerKm).coerceAtLeast(0.0)

        var measuredKm = 0.0
        var measuredFuel = 0.0
        var anchor: Fill? = null
        var pending = 0.0
        for (f in sorted) {
            val a = anchor
            if (a == null) {
                if (f.fullTank) anchor = f
                continue
            }
            pending += f.quantity
            if (f.fullTank) {
                val d = f.odometerKm - a.odometerKm
                // A full fill at the same reading closes nothing: keep the fuel pending for the next stretch.
                if (d > 0) {
                    measuredKm += d
                    measuredFuel += pending
                    anchor = f
                    pending = 0.0
                }
            }
        }

        return FuelStats(
            kmPerUnit = if (measuredKm > 0 && measuredFuel > 0) measuredKm / measuredFuel else null,
            costPerKmMinor = if (distance > 0) Math.round(sorted.drop(1).sumOf { it.costMinor } / distance) else null,
            totalSpendMinor = totalSpend,
            totalDistanceKm = distance,
            fillCount = sorted.size,
        )
    }

    /**
     * Ids of fills whose odometer reading is lower than that of a fill with an earlier date —
     * usually a typo in one of the two entries.
     */
    fun odometerWarnings(fills: List<Fill>): Set<String> {
        val flagged = mutableSetOf<String>()
        var maxEarlier = Double.NEGATIVE_INFINITY
        fills.groupBy { it.date }.toSortedMap().forEach { (_, sameDay) ->
            sameDay.filter { it.odometerKm < maxEarlier }.forEach { flagged += it.id }
            maxEarlier = maxOf(maxEarlier, sameDay.maxOf { it.odometerKm })
        }
        return flagged
    }

    /** True when [odometerKm] on [date] would be lower than an earlier-dated fill (ignoring [ignoreId]). */
    fun isBelowEarlier(fills: List<Fill>, date: Long, odometerKm: Double, ignoreId: String? = null): Boolean =
        fills.any { it.id != ignoreId && it.date < date && it.odometerKm > odometerKm }
}
