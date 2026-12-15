package com.autopilot.obd.coaching

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Gears of one car, learned from its own driving.
 *
 * The car does not report the gear (OBD-II has no standard gear value for manual cars), but with the clutch
 * engaged the engine and the wheels turn at a fixed ratio for each gear. So road speed per 1,000 rpm is the
 * same every time the car is in, say, 3rd, and different for every other gear. Plotting how often each
 * value occurs over normal driving gives one sharp peak per gear; each peak is a gear.
 *
 * Learning keeps a histogram of that value over all drives (on a log scale, so every gear gets the same
 * relative width). Only moments when the value held steady are counted, which leaves out shifting,
 * clutch slip and rolling in neutral.
 */
class GearLearner(bins: IntArray? = null) {

    /** Seconds of steady driving per histogram bin. */
    private val counts = DoubleArray(BINS).also { c -> bins?.forEachIndexed { i, v -> if (i < BINS) c[i] = v / 10.0 } }

    private var lastRatio: Double? = null
    private var lastMs = 0L
    private var steadySince = 0L

    /**
     * One paired reading. [kmh] and [rpm] should be read within half a second of each other.
     * Returns true if it was counted.
     */
    fun add(atMs: Long, kmh: Double, rpm: Double): Boolean {
        if (kmh < MIN_KMH || rpm < MIN_RPM) { lastRatio = null; return false }
        val ratio = kmh / rpm * 1000.0
        if (ratio !in MIN_RATIO..MAX_RATIO) { lastRatio = null; return false }
        val prev = lastRatio
        val dt = (atMs - lastMs).coerceAtLeast(0)
        lastRatio = ratio; lastMs = atMs
        // Speed comes in whole km/h, so at low speed one step moves the ratio a lot; allow for that.
        if (prev == null || dt > 2_500 || abs(ratio / prev - 1) > STEADY_TOLERANCE + 1.0 / kmh) { steadySince = atMs; return false }
        if (atMs - steadySince < STEADY_MS) return false
        counts[bin(ratio)] += dt / 1000.0
        return true
    }

    fun totalSeconds(): Double = counts.sum()

    /** Histogram for storage: tenths of a second per bin. */
    fun export(): IntArray = IntArray(BINS) { (counts[it] * 10).roundToInt() }

    /** Gears found so far, lowest first. */
    fun profile(): GearProfile {
        val total = counts.sum()
        if (total < 10) return GearProfile(emptyList())
        // Smooth over neighbouring bins so one peak is not split by where the bin edges fall.
        val smooth = DoubleArray(BINS) { i -> (-2..2).sumOf { d -> counts.getOrNull(i + d)?.times(KERNEL[d + 2]) ?: 0.0 } }
        val peaks = (1 until BINS - 1).filter { i -> smooth[i] > 0 && smooth[i] >= smooth[i - 1] && smooth[i] > smooth[i + 1] }
            .sortedByDescending { smooth[it] }
        val chosen = mutableListOf<Int>()
        for (p in peaks) {
            // Gears are at least ~12% apart (a close 6-speed); anything nearer is the same gear.
            if (chosen.any { abs(it - p) < MIN_GEAR_GAP_BINS }) continue
            val seconds = (-WINDOW_BINS..WINDOW_BINS).sumOf { d -> counts.getOrNull(p + d) ?: 0.0 }
            if (seconds < MIN_GEAR_SECONDS || seconds < total * MIN_GEAR_SHARE) continue
            chosen += p
        }
        val gears = chosen.sorted().take(MAX_GEARS).map { p ->
            val window = (p - WINDOW_BINS..p + WINDOW_BINS).filter { it in 0 until BINS }
            val seconds = window.sumOf { counts[it] }
            val centre = window.sumOf { counts[it] * ratioOf(it) } / seconds
            // Spread: how tightly the readings sit on the gear. Sharp peaks mean a solid, slip-free gear.
            val spread = kotlin.math.sqrt(window.sumOf { counts[it] * (ratioOf(it) / centre - 1).let { e -> e * e } } / seconds)
            Gear(centre, seconds, spread)
        }
        return GearProfile(gears)
    }

    companion object {
        /** 1st gear is mostly used below 20 km/h, so learning starts low. */
        const val MIN_KMH = 8.0
        const val MIN_RPM = 1_000.0
        /** Speed per 1,000 rpm, km/h. A 1st gear is about 6-9, a 6th gear up to about 55. */
        const val MIN_RATIO = 3.0
        const val MAX_RATIO = 80.0
        const val STEADY_TOLERANCE = 0.03
        const val STEADY_MS = 800L
        const val MIN_GEAR_SECONDS = 10.0
        const val MIN_GEAR_SHARE = 0.015
        const val MAX_GEARS = 8

        /** Bin width on the log scale: 1.5%. */
        private const val STEP = 0.015
        val BINS = (ln(MAX_RATIO / MIN_RATIO) / STEP).toInt() + 1
        private const val MIN_GEAR_GAP_BINS = 8
        private const val WINDOW_BINS = 3
        private val KERNEL = doubleArrayOf(0.1, 0.2, 0.4, 0.2, 0.1)

        fun bin(ratio: Double): Int = (ln(ratio / MIN_RATIO) / STEP).toInt().coerceIn(0, BINS - 1)
        fun ratioOf(bin: Int): Double = MIN_RATIO * exp((bin + 0.5) * STEP)

        fun decode(text: String?): IntArray? {
            if (text.isNullOrBlank()) return null
            val out = IntArray(BINS)
            text.split(',').forEach { part ->
                val (i, v) = part.split(':').takeIf { it.size == 2 } ?: return@forEach
                val idx = i.toIntOrNull() ?: return@forEach
                if (idx in 0 until BINS) out[idx] = v.toIntOrNull() ?: 0
            }
            return out
        }

        fun encode(bins: IntArray): String = bins.withIndex().filter { it.value > 0 }.joinToString(",") { "${it.index}:${it.value}" }
    }
}

/** One gear: road speed per 1,000 rpm, how much driving it was seen in, and how tight the readings were. */
data class Gear(val kmhPer1000: Double, val seconds: Double, val spread: Double) {
    /** Enough steady driving in this gear to trust it. */
    val confirmed: Boolean get() = seconds >= 30
}

data class GearProfile(val gears: List<Gear>) {
    val count: Int get() = gears.size

    /**
     * Why the gears cannot be numbered yet, or null if they can. Numbering counts up from the lowest gear
     * found, so a missing 1st (used only briefly when pulling away) would make every gear one off.
     * Road cars' 1st gears give 6-10 km/h per 1,000 rpm; neighbouring gears are rarely more than
     * 1.75× apart (2.1× from 1st to 2nd), so a bigger jump means a gear in between is missing.
     */
    val missing: String?
        get() = when {
            gears.size < 3 -> "Fewer than 3 gears seen so far."
            gears.first().kmhPer1000 > FIRST_GEAR_MAX -> "1st gear not seen yet: pull away and drive in 1st for a few seconds now and then."
            else -> gears.zipWithNext().withIndex().firstOrNull { (i, p) -> p.second.kmhPer1000 / p.first.kmhPer1000 > if (i == 0) 2.1 else 1.75 }
                ?.let { "A gear between the ${ordinalOf(it.index + 1)} and the next one has not been seen yet." }
        }

    val usable: Boolean get() = missing == null

    /**
     * Gear number (1-based) for a reading, or null if it sits between gears: the clutch is pressed or
     * slipping, the car is in neutral, or a shift is under way.
     */
    fun gearOf(kmh: Double, rpm: Double): Int? {
        if (!usable || rpm < 400 || kmh < 3) return null
        val r = kmh / rpm * 1000.0
        // Low speeds are read in whole km/h, which blurs the ratio; allow for that.
        val tol = MATCH_TOLERANCE + 1.0 / kmh
        val best = gears.withIndex().minByOrNull { abs(r / it.value.kmhPer1000 - 1) } ?: return null
        return if (abs(r / best.value.kmhPer1000 - 1) <= tol) best.index + 1 else null
    }

    /** Engine speed in [gear] (1-based) at [kmh]. */
    fun rpmIn(gear: Int, kmh: Double): Double? = gears.getOrNull(gear - 1)?.let { kmh / it.kmhPer1000 * 1000.0 }

    /** Road speed in [gear] at [rpm]. */
    fun kmhAt(gear: Int, rpm: Double): Double? = gears.getOrNull(gear - 1)?.let { rpm * it.kmhPer1000 / 1000.0 }

    companion object {
        const val MATCH_TOLERANCE = 0.05
        const val FIRST_GEAR_MAX = 11.5
        private fun ordinalOf(n: Int) = when (n) { 1 -> "1st"; 2 -> "2nd"; 3 -> "3rd"; else -> "${n}th" }
    }
}

/**
 * Where to change gear on this car, from its engine and its learned gears.
 *
 * Economy driving keeps the engine low in its rev range but never so low that it labours. The upshift
 * point for each gear is therefore the lowest rpm that still lands the engine at or above [minPullRpm]
 * in the next gear, but not below [upshiftLow], and never above [upshiftHigh].
 */
data class ShiftGuide(
    /** Lowest rpm at which the engine pulls cleanly under light load. */
    val minPullRpm: Int,
    /** Below this, heavy load makes the engine labour (from [com.autopilot.obd.vehicle.specs.VehicleSpecs.luggingRpm]). */
    val luggingRpm: Int,
    val upshiftLow: Int,
    val upshiftHigh: Int,
    val redline: Int,
) {
    /** Best rpm to leave [gear] for the next one. */
    fun upshiftRpm(profile: GearProfile, gear: Int): Int? {
        val now = profile.gears.getOrNull(gear - 1) ?: return null
        val next = profile.gears.getOrNull(gear) ?: return null
        val step = next.kmhPer1000 / now.kmhPer1000
        return (minPullRpm * step).roundToInt().coerceIn(upshiftLow, upshiftHigh)
    }

    /** Road speed at which to change up from [gear], km/h. */
    fun upshiftKmh(profile: GearProfile, gear: Int): Double? = upshiftRpm(profile, gear)?.let { profile.kmhAt(gear, it.toDouble()) }

    /** Highest gear that keeps the engine at or above [floorRpm] at [kmh]. */
    fun bestGear(profile: GearProfile, kmh: Double, floorRpm: Int = minPullRpm): Int? =
        (profile.count downTo 1).firstOrNull { g -> (profile.rpmIn(g, kmh) ?: 0.0) >= floorRpm }

    companion object {
        fun of(specs: com.autopilot.obd.vehicle.specs.VehicleSpecs): ShiftGuide {
            val diesel = specs.fuel == com.autopilot.obd.analysis.FuelKind.DIESEL
            val turbo = specs.aspiration.forced
            val redline = specs.effectiveRedline
            // Diesels and turbo petrols make their torque low; a naturally aspirated petrol needs a little more.
            val minPull = when { diesel -> 1_400; turbo -> 1_400; else -> 1_300 }
            val low = when { diesel -> 1_800; turbo -> 1_900; else -> 2_000 }
            val high = minOf(when { diesel -> 2_600; turbo -> 2_800; else -> 3_000 }, (redline * 0.55).roundToInt()).coerceAtLeast(low + 300)
            return ShiftGuide(minPull, specs.luggingRpm, low, high, redline)
        }
    }
}
