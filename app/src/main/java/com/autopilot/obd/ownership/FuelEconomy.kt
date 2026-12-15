package com.autopilot.obd.ownership

import com.autopilot.obd.database.entities.FuelFillEntity
import com.autopilot.obd.database.entities.TripEntity
import kotlin.math.abs

/**
 * True mileage from the fuel log, by the full-tank method.
 *
 * Fill the tank until the pump clicks off and note the odometer. At the next full fill, the fuel put in is what
 * the car burned since the last one. Mileage = distance between the two full fills ÷ all fuel added after the
 * first one, up to and including the second (partial top-ups in between count, because that fuel was burned too).
 *
 * An interval is not measured when:
 * - a fill in it is marked "missed the fill before" (unknown fuel went in);
 * - it mixes fuels (CNG kg with petrol litres on a dual-fuel car);
 * - its distance or fuel is not positive (typing mistake).
 * Intervals whose result is outside what any car can do are kept but marked [Interval.suspect].
 */
object FuelEconomy {

    data class Interval(
        val fromFillId: Long,
        val toFillId: Long,
        val startMs: Long,
        val endMs: Long,
        val distanceKm: Double,
        val quantity: Double,
        val unit: String,
        /** km per litre, or km per kg for CNG. */
        val economy: Double,
        val cost: Double?,
        /** The app's own sensor estimate over the same drives, when the logged trips cover most of the distance. */
        val sensorEconomy: Double? = null,
        val suspect: Boolean = false,
    )

    data class Summary(
        val intervals: List<Interval>,
        /** Distance-weighted: all measured km ÷ all measured fuel. Null until one interval exists. */
        val average: Double?,
        val unit: String?,
        val last: Interval?,
        val best: Interval?,
        val worst: Interval?,
        val totalCost: Double,
        val totalQuantity: Double,
        val costPerKm: Double?,
        /** Why the newest fills are not yet a result, in plain words. */
        val note: String?,
        /** Sensor estimate ÷ measured mileage, median of recent intervals; 1.08 means the app reads 8 % high. */
        val sensorBias: Double?,
    )

    /** Plausible range in km per unit. Outside it, the entry is far more likely wrong than the car. */
    fun plausible(unit: String, economy: Double): Boolean = if (unit == UNIT_KG) economy in 8.0..45.0 else economy in 3.0..45.0

    fun compute(fills: List<FuelFillEntity>, trips: List<TripEntity> = emptyList()): Summary {
        val sorted = fills.sortedWith(compareBy({ it.odometerKm }, { it.timeMs }))
        val intervals = mutableListOf<Interval>()
        var anchor: FuelFillEntity? = null
        var qty = 0.0
        var cost = 0.0
        var costKnown = true
        var unitOk = true
        var broken = false
        var note: String? = null

        for (fill in sorted) {
            if (fill.missedBefore) {
                // Unknown fuel went in before this fill. Whatever was being measured is lost.
                broken = true
            }
            if (anchor == null) {
                if (fill.fullTank) { anchor = fill; qty = 0.0; cost = 0.0; costKnown = true; unitOk = true; broken = false }
                continue
            }
            qty += fill.quantity
            val c = fill.totalCost ?: fill.pricePerUnit?.let { it * fill.quantity }
            if (c == null) costKnown = false else cost += c
            if (fill.unit != anchor.unit) unitOk = false
            if (!fill.fullTank) continue

            val distance = fill.odometerKm - anchor.odometerKm
            when {
                broken -> note = "A missed fill-up broke the measurement. It starts again from the full tank on ${shortDate(fill.timeMs)}."
                !unitOk -> note = "Two fuels were filled between these full tanks, so neither mileage can be measured."
                distance <= 0 || qty <= 0 -> note = "Check the odometer on the fill of ${shortDate(fill.timeMs)}: it is not higher than the full tank before."
                else -> {
                    val economy = distance / qty
                    intervals += Interval(
                        fromFillId = anchor.id,
                        toFillId = fill.id,
                        startMs = anchor.timeMs,
                        endMs = fill.timeMs,
                        distanceKm = distance,
                        quantity = qty,
                        unit = fill.unit,
                        economy = economy,
                        cost = if (costKnown) cost else null,
                        sensorEconomy = sensorEstimate(trips, anchor.timeMs, fill.timeMs, distance, fill.unit),
                        suspect = !plausible(fill.unit, economy),
                    )
                    note = null
                }
            }
            anchor = fill; qty = 0.0; cost = 0.0; costKnown = true; unitOk = true; broken = false
        }

        if (note == null) {
            note = when {
                sorted.isEmpty() -> null
                anchor == null -> "Mileage starts at your first full tank."
                intervals.isEmpty() -> "Fill the tank full once more to get the first mileage."
                sorted.last().let { !it.fullTank } -> "Top-ups since the last full tank are counted at the next full fill."
                else -> null
            }
        }

        // One fuel decides the headline: the one most measured. A dual-fuel car shows each fuel in the list.
        val unit = intervals.groupBy { it.unit }.maxByOrNull { (_, v) -> v.sumOf { it.distanceKm } }?.key
        val main = intervals.filter { it.unit == unit && !it.suspect }
        val average = main.takeIf { it.isNotEmpty() }?.let { m -> m.sumOf { it.distanceKm } / m.sumOf { it.quantity } }
        val totalCost = sorted.sumOf { it.totalCost ?: it.pricePerUnit?.let { p -> p * it.quantity } ?: 0.0 }
        val costed = intervals.filter { it.cost != null }
        val costPerKm = costed.takeIf { it.isNotEmpty() }?.let { c -> c.sumOf { it.cost!! } / c.sumOf { it.distanceKm } }
        val ratios = main.takeLast(3).mapNotNull { i -> i.sensorEconomy?.let { it / i.economy } }.sorted()
        return Summary(
            intervals = intervals,
            average = average,
            unit = unit,
            last = intervals.lastOrNull(),
            best = main.maxByOrNull { it.economy },
            worst = main.minByOrNull { it.economy },
            totalCost = totalCost,
            totalQuantity = sorted.sumOf { it.quantity },
            costPerKm = costPerKm,
            note = note,
            sensorBias = ratios.takeIf { it.isNotEmpty() }?.let { it[it.size / 2] },
        )
    }

    /**
     * The app's own estimate over the drives between two fills. Only given when the logged trips cover at least
     * 80 % of the distance on the odometer; otherwise drives without the adapter would skew it.
     */
    fun sensorEstimate(trips: List<TripEntity>, fromMs: Long, toMs: Long, odometerKm: Double, unit: String): Double? {
        val inside = trips.filter { it.startedAtMs >= fromMs && it.endedAtMs <= toMs && !it.inProgress }
        val km = inside.sumOf { it.distanceKm }
        if (km < 0.8 * odometerKm || km <= 0) return null
        val wantedUnit = if (unit == UNIT_KG) "kg" else "L"
        val fuelled = inside.filter { it.fuelUsed != null && it.fuelUnit.equals(wantedUnit, ignoreCase = true) }
        val fuel = fuelled.sumOf { it.fuelUsed!! }
        val fuelledKm = fuelled.sumOf { it.distanceKm }
        if (fuel <= 0 || fuelledKm < 0.8 * km) return null
        return fuelledKm / fuel
    }

    /**
     * Fills in whichever of quantity, price and total is missing, and says when all three disagree.
     * Pumps round the total, so up to 2 % difference is accepted.
     */
    data class Amounts(val quantity: Double?, val price: Double?, val total: Double?, val warning: String?)

    fun completeAmounts(quantity: Double?, price: Double?, total: Double?): Amounts {
        val q = quantity?.takeIf { it > 0 }
        val p = price?.takeIf { it > 0 }
        val t = total?.takeIf { it > 0 }
        return when {
            q != null && p != null && t != null -> {
                val warn = if (abs(q * p - t) > 0.02 * t) "Quantity × price is ${"%.2f".format(q * p)}, not ${"%.2f".format(t)}. Check the numbers." else null
                Amounts(q, p, t, warn)
            }
            q != null && p != null -> Amounts(q, p, q * p, null)
            q != null && t != null -> Amounts(q, t / q, t, null)
            p != null && t != null -> Amounts(t / p, p, t, null)
            else -> Amounts(q, p, t, null)
        }
    }

    /** Problems with a new fill before it is saved. Empty when it can be saved. */
    fun validate(fill: FuelFillEntity, others: List<FuelFillEntity>, tankCapacity: Double?): List<String> {
        val problems = mutableListOf<String>()
        if (fill.quantity <= 0) problems += "Enter how much fuel went in."
        if (fill.odometerKm <= 0) problems += "Enter the odometer reading."
        tankCapacity?.takeIf { it > 0 && fill.unit != UNIT_KG }?.let { cap ->
            if (fill.quantity > cap * 1.15) problems += "That is more than the tank holds (${"%.0f".format(cap)} L). Check the quantity."
        }
        val rest = others.filter { it.id != fill.id }
        val before = rest.filter { it.timeMs < fill.timeMs }.maxByOrNull { it.timeMs }
        val after = rest.filter { it.timeMs > fill.timeMs }.minByOrNull { it.timeMs }
        if (before != null && fill.odometerKm < before.odometerKm) problems += "The odometer is lower than on the fill of ${shortDate(before.timeMs)} (${"%.0f".format(before.odometerKm)} km)."
        if (after != null && fill.odometerKm > after.odometerKm) problems += "The odometer is higher than on the later fill of ${shortDate(after.timeMs)} (${"%.0f".format(after.odometerKm)} km)."
        return problems
    }

    const val UNIT_LITRE = "L"
    const val UNIT_KG = "kg"

    private fun shortDate(ms: Long): String = java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault()).format(java.util.Date(ms))
}
