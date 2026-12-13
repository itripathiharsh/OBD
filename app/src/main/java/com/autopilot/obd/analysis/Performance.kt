package com.autopilot.obd.analysis

import kotlin.math.abs

/**
 * Engine power and torque.
 *
 * Preferred source is the ECU's own torque report: actual torque % (PID 62) × reference torque
 * (PID 63), minus friction torque (PID 8E) when reported. Power then follows from P = T·ω.
 *
 * Without those PIDs we estimate from fuel burned, the way most OBD apps do: brake power =
 * fuel mass flow ÷ brake-specific fuel consumption (BSFC). BSFC is ~250 g/kWh for a petrol engine
 * near full load and ~210 g/kWh for a modern diesel. At part throttle engines are less efficient, so
 * the estimate reads high there; it is meant for peak (full-throttle) figures.
 */
object PowerMath {
    const val PETROL_BSFC = 250.0
    const val DIESEL_BSFC = 210.0
    /** Gas fuels hold more energy per kilogram than petrol, so less mass makes the same power. */
    const val CNG_BSFC = 230.0
    const val LPG_BSFC = 235.0

    data class Result(val kw: Double, val nm: Double?, val source: String)

    fun fromTorquePids(actualPct: Double?, referenceNm: Double?, frictionPct: Double?, rpm: Double?): Result? {
        if (actualPct == null || referenceNm == null || referenceNm <= 0 || rpm == null || rpm < 400) return null
        val netPct = actualPct - (frictionPct ?: 0.0)
        val nm = (netPct / 100.0 * referenceNm).coerceAtLeast(0.0)
        return Result(nm * rpm / 9549.0, nm, "ECU torque report (PID 62 × PID 63" + (if (frictionPct != null) " − friction 8E)" else ")"))
    }

    /** Estimate from fuel flow in sold units per hour: litres, or kilograms for CNG. */
    fun fromFuel(fuelLph: Double?, fuel: FuelKind, rpm: Double?, ethanolPct: Double = 0.0): Result? {
        if (fuelLph == null || fuelLph <= 0 || rpm == null || rpm < 400) return null
        if (fuel == FuelKind.UNKNOWN) return null
        // Ethanol carries about 27 MJ/kg against petrol's 43, so a blend needs more mass per kWh.
        val blendEnergy = (ethanolPct / 100.0).let { 43.0 / (43.0 * (1 - it) + 26.8 * it) }
        val bsfc = when (fuel) {
            FuelKind.DIESEL -> DIESEL_BSFC
            FuelKind.CNG -> CNG_BSFC
            FuelKind.LPG -> LPG_BSFC
            else -> PETROL_BSFC * blendEnergy
        }
        val kw = fuelLph * FuelMath.gramsPerUnit(fuel, ethanolPct) / bsfc
        return Result(kw, kw * 9549.0 / rpm, "Estimated from fuel burned (BSFC %.0f g/kWh)".format(java.util.Locale.US, bsfc))
    }

    fun kwToHp(kw: Double) = kw * 1.341
    fun kwToPs(kw: Double) = kw * 1.3596
}

/** Air-fuel ratio from lambda: λ × stoichiometric ratio of the fuel in use. */
object AfrMath {
    fun stoich(fuel: FuelKind, ethanolPct: Double? = null): Double = FuelMath.stoichAfr(fuel, ethanolPct ?: 0.0)
}

/**
 * Gear from the ratio of engine speed to road speed. In any one gear rpm / speed is constant
 * (rpm = speed × gear ratio × final drive ÷ tyre circumference), so steady samples cluster around one
 * value per gear. Clusters seen often enough become gears, numbered from the highest ratio (1st).
 *
 * Limits, stated in the UI: gears never used this session cannot be numbered, so if 1st is never
 * used, 2nd is called "1". CVTs have no fixed ratios and get no estimate.
 */
class GearEstimator {
    private data class Cluster(var center: Double, var count: Int)
    private val clusters = mutableListOf<Cluster>()
    private var previous: Double? = null

    fun reset() { clusters.clear(); previous = null }

    /** Feed a steady sample; returns the current gear (1 = lowest) or null when unclear. */
    fun update(rpm: Double?, speedKph: Double?): Int? {
        if (rpm == null || speedKph == null || speedKph < 8 || rpm < 700) { previous = null; return null }
        val r = rpm / speedKph
        val prev = previous
        previous = r
        // Only use the ratio when it held for two samples in a row (clutch engaged, not mid-shift).
        if (prev == null || abs(r - prev) / prev > 0.04) return current(r)
        val near = clusters.minByOrNull { abs(it.center - r) }
        if (near != null && abs(near.center - r) / near.center < 0.07) {
            near.center = (near.center * near.count + r) / (near.count + 1)
            near.count = (near.count + 1).coerceAtMost(500)
        } else if (clusters.size < 12) {
            clusters += Cluster(r, 1)
        }
        // Merge clusters that drifted together.
        clusters.sortByDescending { it.center }
        var i = 0
        while (i < clusters.size - 1) {
            val a = clusters[i]; val b = clusters[i + 1]
            if ((a.center - b.center) / b.center < 0.07) {
                a.center = (a.center * a.count + b.center * b.count) / (a.count + b.count); a.count += b.count; clusters.removeAt(i + 1)
            } else i++
        }
        return current(r)
    }

    private fun gears(): List<Cluster> = clusters.filter { it.count >= 12 }.sortedByDescending { it.center }

    private fun current(r: Double): Int? {
        val g = gears()
        if (g.size > 8) return null // no fixed ratios: CVT or slipping torque converter
        val idx = g.indexOfFirst { abs(it.center - r) / it.center < 0.07 }
        return if (idx >= 0) idx + 1 else null
    }

    /** Learned ratios (rpm per km/h), 1st first. */
    fun ratios(): List<Double> = gears().map { it.center }
}

/**
 * Acceleration and braking timers from road speed, like a performance meter:
 * 0-60, 0-100, 60-100, 80-120 km/h, 100-0 and 60-0 braking distance, and the quarter mile.
 *
 * Road speed (PID 0D) arrives a few times a second in 1 km/h steps, so the crossing time of each
 * threshold is interpolated between the two samples either side of it. A run is abandoned if the
 * car stops accelerating (or braking) on the way, so only clean runs are recorded; the best of each
 * is kept.
 */
class PerformanceTimer {
    data class Results(
        val zeroTo60: Double? = null,
        val zeroTo100: Double? = null,
        val sixtyTo100: Double? = null,
        val eightyTo120: Double? = null,
        val brake100Distance: Double? = null,
        val brake60Distance: Double? = null,
        val quarterMileS: Double? = null,
        val quarterMileTrapKph: Double? = null,
        val runs: Int = 0,
    )

    private class Run(val fromKph: Double, val startMs: Double, var distanceM: Double = 0.0, var peak: Double)

    var results = Results()
        private set
    private var lastTs: Long? = null
    private var lastKph: Double? = null
    private var launch: Run? = null // from standstill
    private val rolling = HashMap<Int, Run>() // keyed by start speed (60, 80)
    private var braking: Run? = null

    fun reset() { results = Results(); lastTs = null; lastKph = null; launch = null; rolling.clear(); braking = null }

    private fun crossTime(t0: Long, v0: Double, t1: Long, v1: Double, target: Double): Double =
        if (v1 == v0) t1.toDouble() else t0 + (target - v0) / (v1 - v0) * (t1 - t0)

    private fun better(old: Double?, new: Double) = if (old == null || new < old) new else old

    fun update(ts: Long, kph: Double) {
        val t0 = lastTs; val v0 = lastKph
        lastTs = ts; lastKph = kph
        if (t0 == null || v0 == null) return
        val dt = ts - t0
        if (dt <= 0 || dt > 2_500) { launch = null; rolling.clear(); braking = null; return }
        val stepM = (v0 + kph) / 2 / 3.6 * dt / 1000.0

        // ---- launch from standstill (0-60, 0-100, quarter mile)
        if (v0 <= 0.5 && kph > 0.5) launch = Run(0.0, crossTime(t0, v0, ts, kph, 0.5).coerceAtMost(ts.toDouble()), peak = kph)
        launch?.let { run ->
            if (kph < run.peak - 3) { launch = null; return@let } // lifted off: not a clean run
            run.peak = maxOf(run.peak, kph)
            val before = run.distanceM
            run.distanceM += stepM
            if (v0 < 60 && kph >= 60) results = results.copy(zeroTo60 = better(results.zeroTo60, (crossTime(t0, v0, ts, kph, 60.0) - run.startMs) / 1000))
            if (v0 < 100 && kph >= 100) results = results.copy(zeroTo100 = better(results.zeroTo100, (crossTime(t0, v0, ts, kph, 100.0) - run.startMs) / 1000), runs = results.runs + 1)
            if (before < 402.3 && run.distanceM >= 402.3) {
                val frac = (402.3 - before) / stepM
                val tq = (t0 + frac * dt - run.startMs) / 1000
                if (results.quarterMileS == null || tq < results.quarterMileS!!) results = results.copy(quarterMileS = tq, quarterMileTrapKph = v0 + (kph - v0) * frac)
                launch = null
            }
            if (run.distanceM > 450 && kph >= 100) launch = null
            if ((ts - run.startMs) > 40_000) launch = null
        }

        // ---- rolling 60-100 and 80-120
        for ((from, to) in listOf(60 to 100, 80 to 120)) {
            if (v0 < from && kph >= from) rolling[from] = Run(from.toDouble(), crossTime(t0, v0, ts, kph, from.toDouble()), peak = kph)
            val run = rolling[from] ?: continue
            if (kph < run.peak - 3 || ts - run.startMs > 30_000) { rolling.remove(from); continue }
            run.peak = maxOf(run.peak, kph)
            if (v0 < to && kph >= to) {
                val s = (crossTime(t0, v0, ts, kph, to.toDouble()) - run.startMs) / 1000
                results = if (from == 60) results.copy(sixtyTo100 = better(results.sixtyTo100, s)) else results.copy(eightyTo120 = better(results.eightyTo120, s))
                rolling.remove(from)
            }
        }

        // ---- braking from 100 or 60 to standstill: distance
        if (braking == null) {
            if (v0 >= 100 && kph < 100) braking = Run(100.0, ts.toDouble(), peak = kph)
            else if (v0 >= 60 && kph < 60) braking = Run(60.0, ts.toDouble(), peak = kph)
            braking?.let { it.distanceM = stepM * (it.fromKph - kph) / (v0 - kph).coerceAtLeast(0.1) }
        } else {
            val run = braking!!
            if (kph > run.peak + 2 || ts - run.startMs > 20_000) { braking = null; return }
            run.peak = minOf(run.peak, kph)
            run.distanceM += stepM
            if (kph <= 0.5) {
                // Only a firm stop (average at least 3.5 m/s², about 0.36 g) is a braking-distance figure;
                // rolling gently to a light is not.
                val v = run.fromKph / 3.6
                if (v * v / (2 * run.distanceM.coerceAtLeast(0.1)) < 3.5) { braking = null; return }
                results = if (run.fromKph >= 100) results.copy(brake100Distance = better(results.brake100Distance, run.distanceM))
                else results.copy(brake60Distance = better(results.brake60Distance, run.distanceM))
                braking = null
            }
        }
    }
}
