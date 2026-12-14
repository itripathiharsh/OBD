package com.autopilot.obd.analysis

import java.util.Locale
import kotlin.math.abs
import com.autopilot.obd.coaching.DrivingCoach
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** One decoded value with the time the adapter returned it. */
data class Sample(val pid: Int, val timestampMs: Long, val value: Double)

/** Running statistics for one PID (Welford's algorithm: stable, O(1) per sample). */
class RunningStat {
    var count = 0L; private set
    var mean = 0.0; private set
    private var m2 = 0.0
    var min = Double.POSITIVE_INFINITY; private set
    var max = Double.NEGATIVE_INFINITY; private set
    var firstTs = 0L; private set
    var lastTs = 0L; private set
    var last = 0.0; private set

    fun add(value: Double, ts: Long) {
        if (count == 0L) firstTs = ts
        count++
        val delta = value - mean
        mean += delta / count
        m2 += delta * (value - mean)
        min = min(min, value)
        max = max(max, value)
        lastTs = ts
        last = value
    }

    val stdDev: Double get() = if (count > 1) sqrt(m2 / (count - 1)) else 0.0

    fun summary(pid: Int) = PidStats(
        pid = pid,
        count = count,
        min = if (count > 0) min else null,
        max = if (count > 0) max else null,
        mean = if (count > 0) mean else null,
        stdDev = if (count > 1) stdDev else null,
        last = if (count > 0) last else null,
        firstTs = firstTs,
        lastTs = lastTs,
        rateHz = if (count > 1 && lastTs > firstTs) (count - 1) * 1000.0 / (lastTs - firstTs) else null,
    )
}

data class PidStats(
    val pid: Int,
    val count: Long,
    val min: Double?,
    val max: Double?,
    val mean: Double?,
    val stdDev: Double?,
    val last: Double?,
    val firstTs: Long,
    val lastTs: Long,
    val rateHz: Double?,
)

enum class SystemArea(val label: String) {
    ENGINE("Engine"),
    COOLING("Cooling"),
    FUEL("Fuel system"),
    AIR("Air & intake"),
    ELECTRICAL("Charging"),
    EMISSIONS("Emissions"),
    DRIVING("Driving"),
}

enum class FindingSeverity(val label: String, val rank: Int) {
    INFO("Note", 0),
    WATCH("Watch", 1),
    ATTENTION("Attention", 2),
}

/**
 * A conclusion drawn from the data, with the evidence that produced it.
 *
 * Findings are raised only after a condition holds for a minimum time and cleared only after it has
 * been false for a while (hysteresis), so a single noisy sample never flips the verdict.
 */
data class Finding(
    val id: String,
    val area: SystemArea,
    val severity: FindingSeverity,
    val title: String,
    val evidence: String,
    val advice: String,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val active: Boolean,
)

enum class SystemHealth(val label: String) { NO_DATA("Not enough data"), OK("No issues seen"), WATCH("Watch"), ATTENTION("Attention") }

data class SystemStatus(val area: SystemArea, val health: SystemHealth, val summary: String)

/** Numbers derived from several PIDs over time. Null means "could not be derived from this car's data". */
data class DerivedMetrics(
    val runTimeMs: Long = 0,
    val idleMs: Long = 0,
    val movingMs: Long = 0,
    val distanceKm: Double = 0.0,
    val maxSpeedKph: Double? = null,
    val avgMovingSpeedKph: Double? = null,
    val maxRpm: Double? = null,
    val highRpmMs: Long = 0,
    val harshAccelerations: Int = 0,
    val harshBrakes: Int = 0,
    val peakAccelMs2: Double? = null,
    val peakBrakeMs2: Double? = null,
    val fuelRateLph: Double? = null,
    val fuelRateSource: String? = null,
    val fuelUsedL: Double? = null,
    val instantKmPerL: Double? = null,
    val avgKmPerL: Double? = null,
    /** Distance covered while fuel was being measured; the only distance [avgKmPerL] may use. */
    val fuelDistanceKm: Double = 0.0,
    /** Ethanol share used in the fuel maths, percent. Null for fuels without one. */
    val ethanolPct: Double? = null,
    val fuelCut: Boolean = false,
    /** Highest charging voltage in the last 10 minutes of running. */
    val chargingPeakV: Double? = null,
    val co2Kg: Double? = null,
    val warmupSeconds: Long? = null,
    val startCoolantC: Double? = null,
    val crankingMinV: Double? = null,
    val chargingAvgV: Double? = null,
    val restingV: Double? = null,
    val idleRpmMean: Double? = null,
    val idleRpmStdDev: Double? = null,
    val idleLoadMean: Double? = null,
    val idleMapMean: Double? = null,
    val trimIdleB1: Double? = null,
    val trimLoadB1: Double? = null,
    val trimIdleB2: Double? = null,
    val trimLoadB2: Double? = null,
    val o2UpstreamSpanV: Double? = null,
    val o2DownstreamSpanV: Double? = null,
    /** Engine speed barely changed during the last minute. Only then does the rear sensor say something about the catalyst. */
    val o2Steady: Boolean = false,
    val boostNowKpa: Double? = null,
    val peakBoostKpa: Double? = null,
    val turboDetected: Boolean = false,
    val baroKpa: Double? = null,
    val samplesPerSecond: Double? = null,
    /** Engine power now, kW, and where it came from (ECU torque report or fuel-based estimate). */
    val powerKw: Double? = null,
    val torqueNm: Double? = null,
    val powerSource: String? = null,
    val peakPowerKw: Double? = null,
    val peakPowerRpm: Double? = null,
    val peakTorqueNm: Double? = null,
    val lambda: Double? = null,
    val lambdaSource: String? = null,
    val afr: Double? = null,
    val gear: Int? = null,
    val gearSource: String? = null,
    val gearRatios: List<Double> = emptyList(),
    val performance: PerformanceTimer.Results = PerformanceTimer.Results(),
)

data class AnalysisSnapshot(
    val context: VehicleContext = VehicleContext(),
    val stats: Map<Int, PidStats> = emptyMap(),
    val derived: DerivedMetrics = DerivedMetrics(),
    val findings: List<Finding> = emptyList(),
    val systems: List<SystemStatus> = emptyList(),
    val startedAtMs: Long = 0,
    val lastSampleMs: Long = 0,
    val sampleCount: Long = 0,
) {
    val activeFindings: List<Finding> get() = findings.filter { it.active }
    val durationMs: Long get() = if (lastSampleMs > startedAtMs) lastSampleMs - startedAtMs else 0
}

/**
 * Deterministic, offline vehicle analysis.
 *
 * Feed it samples in time order (live, or replayed from a recording) and it maintains per-PID statistics,
 * trip metrics and rule-based findings. Time comes from the samples themselves, never the wall clock, so
 * replaying a recording gives exactly the same result as watching it live.
 */
class LiveAnalyzer(
    private var fuel: FuelKind = FuelKind.UNKNOWN,
    private var displacementL: Double? = null,
    private var ethanolPct: Double = 0.0,
) {
    private val stats = HashMap<Int, RunningStat>()
    private val latest = HashMap<Int, Sample>()
    private val windows = HashMap<Int, ArrayDeque<Sample>>()
    private val trackers = LinkedHashMap<String, Tracker>()
    private var sampleCount = 0L
    private var startedAt = 0L
    private var lastTs = 0L
    private var lastEvalTs = 0L

    // Trip state
    private var runTimeMs = 0L
    private var idleMs = 0L
    private var movingMs = 0L
    private var highRpmMs = 0L
    private var lastStateTs = 0L
    private var distanceKm = 0.0
    private var lastSpeed: Sample? = null
    private var movingSpeedSum = 0.0
    private var movingSpeedN = 0L
    private var fuelUsedL = 0.0
    private var fuelIntegrated = false
    private var lastFuelRate: Pair<Long, Double>? = null
    private var fuelDistanceKm = 0.0
    private var distanceAtFuelRate = 0.0
    private var closedThrottle: Double? = null
    private var closedPedal: Double? = null
    private var chargingHighTs = 0L
    private var chargingHighV = 0.0
    private var engineOffTs: Long? = null
    private var engineRan = false
    private val restPending = ArrayDeque<Sample>()
    private var harshAccel = 0
    private var harshBrake = 0
    private var lastHarshBrakeTs = 0L
    private var lastHarshTs = 0L
    private var peakAccel: Double? = null
    private var peakBrake: Double? = null
    private var engineStartTs: Long? = null
    private var startCoolant: Double? = null
    private var warmupSeconds: Long? = null
    private var sawEngineOff = false
    private var crankingMinV: Double? = null
    private var crankWindowUntil = 0L
    private var chargingV = RunningStat()
    private var restingV = RunningStat()
    private var baro: Double? = null
    private var peakBoost: Double? = null
    private var idleSinceTs: Long? = null
    private val idleTrimB1 = RollingMean(80)
    private val loadTrimB1 = RollingMean(80)
    private val idleTrimB2 = RollingMean(80)
    private val loadTrimB2 = RollingMean(80)
    private val gearEstimator = GearEstimator()
    private val performance = PerformanceTimer()
    private var gearNow: Int? = null
    private var peakPowerKw: Double? = null
    private var peakPowerRpm: Double? = null
    private var peakTorqueNm: Double? = null

    fun configure(fuel: FuelKind, displacementL: Double?, ethanolPct: Double = 0.0) {
        // Kilograms and litres cannot share one total: a switch between gas and petrol starts it again.
        if (FuelMath.unit(fuel) != FuelMath.unit(this.fuel)) {
            fuelUsedL = 0.0; fuelIntegrated = false; lastFuelRate = null; fuelDistanceKm = 0.0
        }
        this.ethanolPct = ethanolPct
        this.fuel = fuel
        this.displacementL = displacementL
    }

    fun reset() {
        stats.clear(); latest.clear(); windows.clear(); trackers.clear()
        sampleCount = 0; startedAt = 0; lastTs = 0; lastEvalTs = 0
        runTimeMs = 0; idleMs = 0; movingMs = 0; highRpmMs = 0; lastStateTs = 0
        distanceKm = 0.0; lastSpeed = null; movingSpeedSum = 0.0; movingSpeedN = 0
        fuelUsedL = 0.0; fuelIntegrated = false; lastFuelRate = null
        fuelDistanceKm = 0.0; distanceAtFuelRate = 0.0; closedThrottle = null; closedPedal = null; closedAtIdle = false
        chargingHighTs = 0; chargingHighV = 0.0; engineOffTs = null; engineRan = false; restPending.clear()
        harshAccel = 0; harshBrake = 0; lastHarshTs = 0; lastHarshBrakeTs = 0; peakAccel = null; peakBrake = null
        engineStartTs = null; startCoolant = null; warmupSeconds = null; sawEngineOff = false
        crankingMinV = null; crankWindowUntil = 0
        chargingV = RunningStat(); restingV = RunningStat(); baro = null; peakBoost = null; idleSinceTs = null
        idleTrimB1.clear(); loadTrimB1.clear(); idleTrimB2.clear(); loadTrimB2.clear()
        gearEstimator.reset(); performance.reset(); gearNow = null; peakPowerKw = null; peakPowerRpm = null; peakTorqueNm = null
    }

    private fun value(pid: Int): Double? = latest[pid]?.value

    private fun fresh(pid: Int, now: Long, maxAgeMs: Long = 5_000): Double? =
        latest[pid]?.takeIf { now - it.timestampMs <= maxAgeMs }?.value

    fun context(now: Long = lastTs): VehicleContext {
        val rpm = fresh(0x0C, now)
        val speed = fresh(0x0D, now)
        val running = (rpm ?: 0.0) > 300
        return VehicleContext(
            fuel = fuel,
            engineRunning = running,
            coolantC = value(0x05),
            rpm = rpm,
            speedKph = speed,
            idling = running && (speed ?: 0.0) < 2.0 && !revving(now, rpm ?: 0.0),
            egrCommandPct = fresh(0x2C, now, 30_000) ?: fresh(0x69, now, 30_000),
            chargingSeen = chargingSeen(now),
            turboDetected = (peakBoost ?: 0.0) > 15.0,
            baroKpa = baro,
            displacementL = displacementL,
            runTimeS = runTimeMs / 1000,
        )
    }

    /** Parked with a foot on the pedal is not idling. */
    private fun revving(now: Long, rpm: Double): Boolean {
        fun pressed(pid: Int, closed: Double?) = fresh(pid, now)?.let { v -> closed != null && v > closed + 5 } ?: false
        return rpm > 1_800 || pressed(0x49, closedPedal) || (fuel != FuelKind.DIESEL && !latest.containsKey(0x49) && pressed(0x11, closedThrottle))
    }

    private fun chargingSeen(now: Long) = chargingHighTs > 0 && now - chargingHighTs < CHARGING_MEMORY_MS

    /** Pedal released: from the pedal sensor when the car has one, else a petrol throttle plate at its stop. */
    private fun pedalReleased(now: Long): Boolean {
        val pedal = fresh(0x49, now)
        if (pedal != null) return closedPedal?.let { pedal <= it + 2 } ?: false
        if (fuel == FuelKind.DIESEL) return false
        val t = fresh(0x11, now) ?: return false
        return closedThrottle?.let { t <= it + 2 } ?: false
    }

    /**
     * Fuel cut on overrun: rolling in gear with the pedal released. PID 03 value 4 means "open loop for
     * load or fuel cut", so together with a released pedal it can only be the cut. Cars without PID 03
     * are judged by the pedal and engine speed alone; closed loop (2) always means fuel is flowing.
     */
    private fun fuelCut(now: Long): Boolean {
        val rpm = fresh(0x0C, now) ?: return false
        if (rpm < 1_200 || (fresh(0x0D, now) ?: 0.0) < 15 || !pedalReleased(now)) return false
        return when (fresh(0x03, now, 6_000)?.toInt()) {
            4 -> true
            null -> !latest.containsKey(0x03) && closedAtIdle && rpm > 1_400
            else -> false
        }
    }

    fun ingest(sample: Sample) {
        val ts = sample.timestampMs
        if (startedAt == 0L) startedAt = ts
        if (ts < lastTs - 60_000) return // ignore samples far out of order
        sampleCount++
        stats.getOrPut(sample.pid) { RunningStat() }.add(sample.value, ts)
        latest[sample.pid] = sample
        if (sample.pid in WINDOWED) {
            val w = windows.getOrPut(sample.pid) { ArrayDeque() }
            w.addLast(sample)
            while (w.isNotEmpty() && ts - w.first().timestampMs > WINDOW_MS) w.removeFirst()
        }
        lastTs = max(lastTs, ts)
        when (sample.pid) {
            0x0C -> onRpm(sample)
            0x0D -> onSpeed(sample)
            0x05 -> onCoolant(sample)
            0x42 -> onVoltage(sample)
            0x33 -> baro = sample.value
            0x11 -> { closedThrottle = min(closedThrottle ?: sample.value, sample.value); noteClosed(ts) }
            0x49 -> { closedPedal = min(closedPedal ?: sample.value, sample.value); noteClosed(ts) }
            0x0B -> { onMap(sample); currentFlow(ts)?.takeIf { it.method.trigger == 0x0B }?.let { onFuelRate(ts, it.perHour) } }
            0x10, 0x5E, 0x9D -> currentFlow(ts)?.takeIf { it.method.trigger == sample.pid }?.let { onFuelRate(ts, it.perHour) }
            0x06, 0x07, 0x08, 0x09 -> onTrim(sample)
        }
        if (sample.pid == 0x0D) {
            performance.update(ts, sample.value)
            gearNow = gearEstimator.update(fresh(0x0C, ts, 1_500), sample.value)
        }
        if (sample.pid == 0x0C || sample.pid == 0x62 || sample.pid == 0x10 || sample.pid == 0x5E || sample.pid == 0x9D) trackPower(ts)
        advanceState(ts)
        if (ts - lastEvalTs >= 500) {
            evaluateRules(ts)
            lastEvalTs = ts
        }
    }

    private val FuelMath.Method.trigger: Int get() = when (this) {
        FuelMath.Method.ECU_RATE -> 0x5E
        FuelMath.Method.ECU_MASS -> 0x9D
        FuelMath.Method.MAF -> 0x10
        FuelMath.Method.SPEED_DENSITY -> 0x0B
    }

    /** Fuel flow from the freshest inputs, with the method chosen by [FuelMath.method]. */
    private fun currentFlow(now: Long): FuelMath.Flow? {
        val trim = (fresh(0x06, now) ?: 0.0) + (fresh(0x07, now) ?: 0.0)
        return FuelMath.flow(
            fuel = fuel,
            rate5E = fresh(0x5E, now, MAX_GAP_MS),
            mafGs = fresh(0x10, now, MAX_GAP_MS),
            mapKpa = fresh(0x0B, now, MAX_GAP_MS),
            // Air temperature drifts slowly; a two-minute-old value is still within a few percent.
            iatC = fresh(0x0F, now, 120_000),
            rpm = fresh(0x0C, now),
            displacementCc = displacementL?.let { (it * 1000).toInt() },
            trimPct = trim,
            mass9D = fresh(0x9D, now, MAX_GAP_MS),
            ethanolPct = blendPct(),
            lambda = fresh(0x44, now),
            fuelCut = fuelCut(now),
        )
    }

    private var closedAtIdle = false

    /** A minimum seen only at cruise is not the closed position; one seen at standstill is. */
    private fun noteClosed(ts: Long) {
        if ((fresh(0x0C, ts) ?: 0.0) > 300 && (fresh(0x0D, ts) ?: 99.0) < 2) closedAtIdle = true
    }

    /** The car's own ethanol sensor when fitted, else the blend set for this car. 0 for other fuels. */
    private fun blendPct(): Double = if (fuel != FuelKind.PETROL && fuel != FuelKind.HYBRID) 0.0
        else value(0x52)?.takeIf { it > 0 } ?: ethanolPct

    private fun onFuelRate(ts: Long, lph: Double?) {
        if (lph == null) return
        val prev = lastFuelRate
        if (prev != null) {
            val dt = ts - prev.first
            if (dt in 1..MAX_GAP_MS) {
                // Average of both ends: on a slow adapter one reading would stand for seconds of driving.
                fuelUsedL += (prev.second + lph) / 2 * dt / 3_600_000.0
                fuelDistanceKm += distanceKm - distanceAtFuelRate
                fuelIntegrated = true
            }
        }
        distanceAtFuelRate = distanceKm
        lastFuelRate = ts to lph
    }

    private fun onRpm(s: Sample) {
        val running = s.value > 300
        if (!running) {
            sawEngineOff = true
            engineStartTs = null
            if (engineOffTs == null) engineOffTs = s.timestampMs
        } else if (engineStartTs == null) {
            engineStartTs = s.timestampMs
            engineOffTs = null
            engineRan = true
            restPending.clear() // the last seconds before this were cranking, not rest
            startCoolant = value(0x05)
            warmupSeconds = null
            if (sawEngineOff) {
                // Engine just started under our eyes: watch voltage for the cranking dip.
                crankWindowUntil = s.timestampMs + 3_000
                crankingMinV = windowStats(0x42, s.timestampMs, 4_000)?.min
            }
        }
    }

    private fun onVoltage(s: Sample) {
        val v = s.value
        val now = s.timestampMs
        if (now <= crankWindowUntil) crankingMinV = min(crankingMinV ?: v, v)
        val ctx = context(now)
        if (!ctx.engineRunning) {
            // Rest only counts with the engine known to be stopped, and not for the first minute after
            // it ran (the battery still shows surface charge). Readings wait 5 s so that the dip of a
            // start attempt can be dropped.
            val rpm = fresh(0x0C, now) ?: return
            val off = engineOffTs ?: return
            if (rpm > 0) { restPending.clear(); return }
            if (engineRan && now - off < 60_000) return
            restPending.addLast(s)
            while (restPending.isNotEmpty() && now - restPending.first().timestampMs >= 5_000) {
                val settled = restPending.removeFirst()
                restingV.add(settled.value, settled.timestampMs)
            }
        } else if (engineStartTs != null && now - engineStartTs!! > 20_000) {
            chargingV.add(v, now)
            if (v >= 13.2) {
                chargingHighV = if (chargingSeen(now)) max(chargingHighV, v) else v
                chargingHighTs = now
            }
        }
    }

    private fun onCoolant(s: Sample) {
        val start = engineStartTs ?: return
        if (startCoolant == null) startCoolant = s.value
        if (warmupSeconds == null && s.value >= (if (fuel == FuelKind.DIESEL) 75.0 else 80.0) && (startCoolant ?: 0.0) < 60.0) {
            warmupSeconds = (s.timestampMs - start) / 1000
        }
    }

    private fun onMap(s: Sample) {
        val rpm = value(0x0C) ?: 0.0
        if (rpm < 300 && baro == null) baro = s.value // engine-off MAP equals barometric pressure
        val b = baro ?: return
        val boost = s.value - b
        if (boost > 0) peakBoost = max(peakBoost ?: 0.0, boost)
    }

    private fun onSpeed(s: Sample) {
        val prev = lastSpeed
        if (prev != null) {
            val dt = s.timestampMs - prev.timestampMs
            if (dt in 1..MAX_GAP_MS) {
                distanceKm += (prev.value + s.value) / 2.0 * dt / 3_600_000.0
            }
        }
        if (s.value > 3) {
            movingSpeedSum += s.value
            movingSpeedN++
        }
        // Acceleration over ~1 s, which smooths the 1 km/h resolution of PID 0D.
        val w = windows[0x0D]
        if (w != null) {
            val ref = w.lastOrNull { s.timestampMs - it.timestampMs in 900..2_500 }
            if (ref != null && kotlin.math.abs((s.value - ref.value) / 3.6 / ((s.timestampMs - ref.timestampMs) / 1000.0)) <= 12.0) {
                // (Above 12 m/s² is no real car: a dropped or stale sample, not driving.)
                val a = (s.value - ref.value) / 3.6 / ((s.timestampMs - ref.timestampMs) / 1000.0)
                if (a > 0) peakAccel = max(peakAccel ?: 0.0, a) else peakBrake = min(peakBrake ?: 0.0, a)
                if (a >= HARSH_ACCEL && s.timestampMs - lastHarshTs > 3_000) { harshAccel++; lastHarshTs = s.timestampMs }
                // Same rule as the driving coach, so both screens show the same number of hard stops.
                if (a <= DrivingCoach.HARSH_BRAKE_MS2 && ref.value > 20 && (lastHarshBrakeTs == 0L || s.timestampMs - lastHarshBrakeTs >= DrivingCoach.HARSH_COOLDOWN_MS)) {
                    harshBrake++; lastHarshBrakeTs = s.timestampMs
                }
            }
        }
        lastSpeed = s
    }

    private fun powerNow(now: Long): PowerMath.Result? {
        val rpm = fresh(0x0C, now, 2_000)
        // One source per car: jumping between the ECU's torque and the fuel estimate fakes power changes.
        if (latest.containsKey(0x62) && latest.containsKey(0x63)) {
            return PowerMath.fromTorquePids(fresh(0x62, now, 7_000), value(0x63), fresh(0x8E, now, 30_000), rpm)
        }
        return PowerMath.fromFuel(currentFlow(now)?.perHour, fuel, rpm, blendPct())
    }

    /** Peaks: from the ECU torque report always; from the fuel estimate only near full throttle, where it is valid. */
    private fun trackPower(now: Long) {
        val p = powerNow(now) ?: return
        val fromEcu = p.source.startsWith("ECU")
        val wideOpen = (fresh(0x11, now, 2_000) ?: fresh(0x49, now, 2_000) ?: 0.0) >= 70 || (fresh(0x04, now, 2_000) ?: 0.0) >= 85
        if (!fromEcu && !wideOpen) return
        if (p.kw > (peakPowerKw ?: 0.0)) { peakPowerKw = p.kw; peakPowerRpm = fresh(0x0C, now, 2_000) }
        p.nm?.let { if (it > (peakTorqueNm ?: 0.0)) peakTorqueNm = it }
    }

    private fun onTrim(s: Sample) {
        val ctx = context(s.timestampMs)
        if (!ctx.engineRunning || !ctx.warm) return
        val bank1 = s.pid == 0x06 || s.pid == 0x07
        val total = (value(if (bank1) 0x06 else 0x08) ?: 0.0) + (value(if (bank1) 0x07 else 0x09) ?: 0.0)
        val load = (value(0x04) ?: 0.0)
        when {
            ctx.idling -> (if (bank1) idleTrimB1 else idleTrimB2).add(total)
            (ctx.speedKph ?: 0.0) > 20 && load in 20.0..70.0 -> (if (bank1) loadTrimB1 else loadTrimB2).add(total)
        }
    }

    private fun advanceState(ts: Long) {
        val prev = lastStateTs
        lastStateTs = ts
        if (prev == 0L) return
        val dt = ts - prev
        if (dt <= 0 || dt > 5_000) return
        val ctx = context(ts)
        if (ctx.engineRunning) {
            runTimeMs += dt
            if (ctx.idling) idleMs += dt
            val highRpm = if (fuel == FuelKind.DIESEL) 3_500.0 else 4_000.0
            if ((ctx.rpm ?: 0.0) >= highRpm) highRpmMs += dt
        }
        if ((ctx.speedKph ?: 0.0) > 3) movingMs += dt
        idleSinceTs = if (ctx.idling) idleSinceTs ?: ts else null
    }

    // ------------------------------------------------------------------ rules

    private inner class Tracker(
        val id: String,
        val area: SystemArea,
        val raiseAfterMs: Long,
        val clearAfterMs: Long,
    ) {
        var trueSince: Long? = null
        var falseSince: Long? = null
        var active = false
        var firstSeen = 0L
        var lastSeen = 0L
        var severity = FindingSeverity.WATCH
        var title = ""
        var evidence = ""
        var advice = ""
        var everRaised = false

        fun update(now: Long, hit: Hit?) {
            if (hit != null) {
                falseSince = null
                if (trueSince == null) trueSince = now
                if (active || now - trueSince!! >= raiseAfterMs) {
                    if (!active) { active = true; if (!everRaised) firstSeen = now; everRaised = true }
                    lastSeen = now
                    severity = hit.severity
                    title = hit.title; evidence = hit.evidence; advice = hit.advice
                }
            } else {
                trueSince = null
                if (active) {
                    if (falseSince == null) falseSince = now
                    if (now - falseSince!! >= clearAfterMs) active = false
                }
            }
        }

        fun finding(): Finding? = if (!everRaised) null else Finding(id, area, severity, title, evidence, advice, firstSeen, lastSeen, active)
    }

    private data class Hit(val severity: FindingSeverity, val title: String, val evidence: String, val advice: String)

    private fun track(id: String, area: SystemArea, raiseMs: Long, clearMs: Long, now: Long, hit: () -> Hit?) {
        trackers.getOrPut(id) { Tracker(id, area, raiseMs, clearMs) }.update(now, hit())
    }

    private fun windowStats(pid: Int, now: Long, spanMs: Long): RunningStat? {
        val w = windows[pid] ?: return null
        val s = RunningStat()
        for (x in w) if (now - x.timestampMs <= spanMs) s.add(x.value, x.timestampMs)
        return s.takeIf { it.count > 0 }
    }

    private fun f(v: Double, d: Int = 0) = "%.${d}f".format(Locale.US, v)

    private fun evaluateRules(now: Long) {
        val ctx = context(now)
        val running = ctx.engineRunning
        val diesel = fuel == FuelKind.DIESEL

        // Cooling ---------------------------------------------------------------------------
        track("coolant_hot", SystemArea.COOLING, 10_000, 30_000, now) {
            val c = fresh(0x05, now, 25_000) ?: return@track null
            when {
                c > 110 -> Hit(FindingSeverity.ATTENTION, "Engine overheating", "Coolant at ${f(c)} °C (normal 80-105 °C).",
                    "Stop safely and let the engine cool. Check coolant level, fan and for leaks before driving on.")
                c > 105 -> Hit(FindingSeverity.WATCH, "Engine running warm", "Coolant at ${f(c)} °C for a sustained period.",
                    "Normal in slow traffic on hot days if it comes back down. If it keeps climbing, check the fan and coolant level.")
                else -> null
            }
        }
        track("thermostat", SystemArea.COOLING, 30_000, 60_000, now) {
            val c = fresh(0x05, now, 60_000) ?: return@track null
            val needMs = if (diesel) 20 * 60_000L else 15 * 60_000L
            if (running && runTimeMs > needMs && movingMs > needMs / 2 && c < 70) {
                Hit(FindingSeverity.WATCH, "Slow engine warm-up", "Coolant only ${f(c)} °C after ${runTimeMs / 60_000} min of running, ${movingMs / 60_000} min of it driving.",
                    "A thermostat stuck open is the usual cause; it also raises fuel use. In very cold weather this can be normal.")
            } else null
        }
        track("oil_hot", SystemArea.COOLING, 20_000, 30_000, now) {
            val o = fresh(0x5C, now, 25_000) ?: return@track null
            when {
                o > 140 -> Hit(FindingSeverity.ATTENTION, "Oil very hot", "Oil temperature ${f(o)} °C.", "Ease off. Check oil level and cooling.")
                o > 130 -> Hit(FindingSeverity.WATCH, "Oil running hot", "Oil temperature ${f(o)} °C for a sustained period.", "Usually from sustained high load. Check oil level.")
                else -> null
            }
        }

        // Charging ----------------------------------------------------------------------------
        track("charging", SystemArea.ELECTRICAL, 20_000, 20_000, now) {
            if (!running || (engineStartTs?.let { now - it } ?: 0) < 30_000) return@track null
            // Falls back to the whole minute, so cars polled only every few seconds are judged too.
            val span = if ((windowStats(0x42, now, 20_000)?.count ?: 0) >= 5) 20_000L else WINDOW_MS
            val v = windowStats(0x42, now, span)?.takeIf { it.count >= 4 }?.mean ?: return@track null
            when {
                fuel == FuelKind.HYBRID && v in 12.0..15.2 -> null
                // Seen charging in the last minutes: the dip is the smart alternator resting, unless it is deep.
                chargingSeen(now) && v in 12.0..15.2 -> null
                v < 12.8 -> Hit(FindingSeverity.ATTENTION, "Alternator not charging", "Average ${f(v, 2)} V with the engine running (expected 13.4-14.8 V).",
                    "Check the alternator, its drive belt and battery cables. The battery will run down if this continues.")
                v < 13.2 -> Hit(FindingSeverity.WATCH, "Low charging voltage", "Average ${f(v, 2)} V with the engine running.",
                    "No higher voltage was seen in the last 10 minutes. Cars with smart charging dip at times; otherwise have the alternator tested.")
                v > 15.2 -> Hit(FindingSeverity.ATTENTION, "Over-charging", "Average ${f(v, 2)} V (expected below 14.8 V).",
                    "A faulty voltage regulator can boil the battery and damage electronics. Have it tested.")
                else -> null
            }
        }
        track("battery_rest", SystemArea.ELECTRICAL, 10_000, 20_000, now) {
            if (running) return@track null
            val v = windowStats(0x42, now, 10_000)?.takeIf { it.count >= 3 }?.mean ?: return@track null
            when {
                v < 11.8 -> Hit(FindingSeverity.ATTENTION, "Battery low", "Resting voltage ${f(v, 2)} V (healthy ≥ 12.4 V).", "The engine may not start. Charge or test the battery.")
                v < 12.2 -> Hit(FindingSeverity.WATCH, "Battery partly discharged", "Resting voltage ${f(v, 2)} V.", "A longer drive or a charger will help. Test the battery if it keeps happening.")
                else -> null
            }
        }
        track("cranking", SystemArea.ELECTRICAL, 0, Long.MAX_VALUE / 4, now) {
            val v = crankingMinV ?: return@track null
            if (now > crankWindowUntil && v < 9.6) {
                Hit(FindingSeverity.WATCH, "Weak cranking voltage", "Voltage dipped to ${f(v, 2)} V while starting (healthy stays above 9.6 V).",
                    "The battery may be ageing. Have it load-tested. Note: at the sample rate available this is an approximation.")
            } else null
        }

        // Fuel trims --------------------------------------------------------------------------
        fun trimRule(id: String, bank: Int, idle: RollingMean, load: RollingMean) {
            track(id, SystemArea.FUEL, 20_000, 30_000, now) {
                if (!ctx.warm) return@track null
                val i = idle.meanIf(25)
                val l = load.meanIf(25)
                val worst = listOfNotNull(i, l).maxByOrNull { abs(it) } ?: return@track null
                if (abs(worst) < 12) return@track null
                val lean = worst > 0
                val where = when {
                    i != null && l != null && abs(i) >= 12 && abs(l) < 8 -> "mainly at idle"
                    i != null && l != null && abs(l) >= 12 && abs(i) < 8 -> "mainly under load"
                    else -> "at idle and under load"
                }
                val sev = if (abs(worst) >= 20) FindingSeverity.ATTENTION else FindingSeverity.WATCH
                val ev = buildString {
                    append("Total fuel trim bank $bank: ")
                    append(listOfNotNull(i?.let { "idle ${sign(it)}%" }, l?.let { "cruise ${sign(it)}%" }).joinToString(", "))
                    append(" (healthy within ±10%).")
                }
                val advice = if (lean) {
                    if (where == "mainly at idle") "Lean at idle but fine under load points to a vacuum leak: check hoses, intake gasket and PCV valve."
                    else if (where == "mainly under load") "Lean under load points to fuel delivery: check fuel pressure, filter and pump, or a dirty MAF sensor."
                    else "Check for vacuum leaks, clean the MAF sensor and test fuel pressure."
                } else {
                    "Running rich: check for leaking injectors, a stuck-open purge valve, high fuel pressure or a faulty oxygen sensor."
                }
                Hit(sev, if (lean) "Engine running lean (bank $bank), $where" else "Engine running rich (bank $bank), $where", ev, advice)
            }
        }
        if (!diesel) {
            trimRule("trim_b1", 1, idleTrimB1, loadTrimB1)
            if (latest.containsKey(0x08)) trimRule("trim_b2", 2, idleTrimB2, loadTrimB2)
        }

        // Idle quality --------------------------------------------------------------------------
        val idleFor = idleSinceTs?.let { now - it } ?: 0
        track("idle_rough", SystemArea.ENGINE, 10_000, 20_000, now) {
            if (!ctx.idling || !ctx.warm || idleFor < 15_000) return@track null
            val s = windowStats(0x0C, now, 15_000)?.takeIf { it.count >= 10 } ?: return@track null
            when {
                s.stdDev > 120 -> Hit(FindingSeverity.ATTENTION, "Unstable idle", "Idle rpm varies by ±${f(s.stdDev)} rpm (healthy within ±50).",
                    "Hunting idle often comes from a vacuum leak, a dirty throttle body or misfire. Check Diagnostics › Misfire.")
                s.stdDev > 60 -> Hit(FindingSeverity.WATCH, "Slightly uneven idle", "Idle rpm varies by ±${f(s.stdDev)} rpm.",
                    "Can be caused by accessories switching (A/C, fan). If it persists with them off, check the throttle body and for misfire.")
                else -> null
            }
        }
        track("idle_high", SystemArea.ENGINE, 20_000, 20_000, now) {
            if (!ctx.idling || (ctx.coolantC ?: 0.0) < 80 || idleFor < 20_000) return@track null
            val m = windowStats(0x0C, now, 20_000)?.takeIf { it.count >= 10 }?.mean ?: return@track null
            val limit = if (diesel) 1_000.0 else 1_100.0
            if (m > limit) Hit(FindingSeverity.WATCH, "High warm idle", "Warm idle averaging ${f(m)} rpm (typical below ${f(limit)} rpm).",
                "Switch off A/C and electrical loads and recheck. Otherwise check for vacuum leaks or do a throttle relearn.") else null
        }
        track("idle_vacuum", SystemArea.AIR, 20_000, 20_000, now) {
            if (diesel || fuel == FuelKind.UNKNOWN || !ctx.idling || !ctx.warm || idleFor < 20_000) return@track null
            val m = windowStats(0x0B, now, 20_000)?.takeIf { it.count >= 8 }?.mean ?: return@track null
            if (m > 65) Hit(FindingSeverity.WATCH, "Weak idle vacuum", "Manifold pressure ${f(m)} kPa at warm idle (typical 25-45 kPa).",
                "Points to a vacuum leak, valve-timing issue or a MAP sensor fault.") else null
        }
        track("idle_load", SystemArea.ENGINE, 20_000, 20_000, now) {
            if (!ctx.idling || !ctx.warm || idleFor < 20_000) return@track null
            val m = windowStats(0x04, now, 20_000)?.takeIf { it.count >= 10 }?.mean ?: return@track null
            if (m > 45) Hit(FindingSeverity.WATCH, "High load at idle", "Engine load ${f(m)}% at warm idle (typical 15-35%).",
                "Heavy A/C or electrical load, or a dragging accessory, makes the engine work harder at idle.") else null
        }

        // Air --------------------------------------------------------------------------------------
        track("iat_hot", SystemArea.AIR, 30_000, 30_000, now) {
            val t = fresh(0x0F, now, 60_000) ?: return@track null
            if (t > 65 && (ctx.speedKph ?: 0.0) > 30) Hit(FindingSeverity.WATCH, "Hot intake air while moving", "Intake air at ${f(t)} °C at ${f(ctx.speedKph ?: 0.0)} km/h.",
                "Hot intake air cuts power and raises knock risk. Check intake routing and the IAT sensor.") else null
        }
        track("knock_retard", SystemArea.ENGINE, 5_000, 20_000, now) {
            if (diesel) return@track null
            val t = fresh(0x0E, now, 3_000) ?: return@track null
            val load = fresh(0x04, now, 3_000) ?: return@track null
            if (t < -2 && load > 60 && (ctx.speedKph ?: 0.0) > 15) Hit(FindingSeverity.WATCH, "Timing pulled under load", "Ignition at ${f(t, 1)}° with ${f(load)}% load.",
                "The knock sensor is likely retarding timing. Use the recommended fuel grade; carbon build-up or a faulty knock sensor are other causes.") else null
        }

        // Emissions ---------------------------------------------------------------------------------
        track("o2_stuck", SystemArea.EMISSIONS, 30_000, 30_000, now) {
            if (diesel || !ctx.warm || !running || runTimeMs < 180_000) return@track null
            if (latest.containsKey(0x24) || latest.containsKey(0x34) || fuel == FuelKind.UNKNOWN) return@track null // wide-band sensors do not swing
            val s = windowStats(0x14, now, WINDOW_MS)?.takeIf { it.count >= 10 } ?: return@track null
            if (s.max - s.min < 0.15) Hit(FindingSeverity.WATCH, "Upstream O2 sensor not switching", "Bank 1 sensor 1 stayed between ${f(s.min, 2)} and ${f(s.max, 2)} V for a minute.",
                "A healthy warm sensor swings between ~0.1 and 0.9 V. A lazy or stuck sensor hurts economy and emissions.") else null
        }
        track("cat_hot", SystemArea.EMISSIONS, 10_000, 30_000, now) {
            val t = fresh(0x3C, now, 10_000) ?: return@track null
            if (t > 900) Hit(FindingSeverity.ATTENTION, "Catalyst overheating", "Catalyst at ${f(t)} °C.", "Usually caused by misfire or a rich mixture. Reduce load and check for misfire.") else null
        }
        track("mil_distance", SystemArea.EMISSIONS, 0, 10_000, now) {
            val d = value(0x21) ?: return@track null
            if (d > 0) Hit(FindingSeverity.ATTENTION, "Driven with check-engine light on", "${f(d)} km driven since the MIL came on.",
                "Read the codes in Diagnostics and have the fault repaired.") else null
        }

        // Driving / info -------------------------------------------------------------------------------
        track("fuel_low", SystemArea.DRIVING, 5_000, 30_000, now) {
            val l = fresh(0x2F, now, 30_000) ?: return@track null
            if (l < 12) Hit(FindingSeverity.INFO, "Fuel low", "Tank at ${f(l)}%.", "Refuel soon.") else null
        }
        track("harsh", SystemArea.DRIVING, 0, 600_000, now) {
            val events = harshAccel + harshBrake
            if (events >= 3) Hit(FindingSeverity.INFO, "Hard driving detected", "$harshAccel hard accelerations and $harshBrake hard brakes this session.",
                "Smoother inputs reduce fuel use and brake and tyre wear.") else null
        }
    }

    private fun sign(v: Double) = (if (v >= 0) "+" else "") + f(v, 1)

    // ------------------------------------------------------------------ output

    fun snapshot(): AnalysisSnapshot {
        val now = lastTs
        val ctx = context(now)
        val findings = trackers.values.mapNotNull { it.finding() }
            .sortedWith(compareByDescending<Finding> { it.active }.thenByDescending { it.severity.rank }.thenByDescending { it.lastSeenMs })
        val flow = currentFlow(now)
        val rate = flow?.perHour
        val speed = ctx.speedKph
        val idleRpm = if (ctx.idling) windowStats(0x0C, now, 15_000)?.takeIf { it.count >= 5 } else null
        val power = if (ctx.engineRunning) powerNow(now) else null
        // A car with a sensor shows the sensor or nothing; the ECU's target is only used where no sensor exists.
        val lambda = when {
            latest.containsKey(0x24) -> fresh(0x24, now, MAX_GAP_MS)?.let { it to "Measured by the wide-band O2 sensor B1S1 (PID 24)" }
            latest.containsKey(0x34) -> fresh(0x34, now, MAX_GAP_MS)?.let { it to "Measured by the wide-band O2 sensor B1S1 (PID 34)" }
            else -> fresh(0x44, now)?.let { it to "$COMMANDED (PID 44), not a measurement" }
        }
        val gearPid = fresh(0x1000 + 0xA4 * 16 + 1, now, 3_000)?.toInt()?.takeIf { it in 1..10 }
        val derived = DerivedMetrics(
            runTimeMs = runTimeMs,
            idleMs = idleMs,
            movingMs = movingMs,
            distanceKm = distanceKm,
            maxSpeedKph = stats[0x0D]?.max?.takeIf { stats[0x0D]!!.count > 0 },
            avgMovingSpeedKph = if (movingSpeedN > 0) movingSpeedSum / movingSpeedN else null,
            maxRpm = stats[0x0C]?.max?.takeIf { stats[0x0C]!!.count > 0 },
            highRpmMs = highRpmMs,
            harshAccelerations = harshAccel,
            harshBrakes = harshBrake,
            peakAccelMs2 = peakAccel,
            peakBrakeMs2 = peakBrake,
            fuelRateLph = rate,
            fuelRateSource = flow?.method?.label,
            fuelUsedL = if (fuelIntegrated) fuelUsedL else null,
            instantKmPerL = if (rate != null && rate > 0.05 && speed != null && speed > 5) speed / rate else null,
            avgKmPerL = if (fuelIntegrated && fuelUsedL > 0.02 && fuelDistanceKm > 0.2) fuelDistanceKm / fuelUsedL else null,
            fuelDistanceKm = fuelDistanceKm,
            ethanolPct = blendPct().takeIf { fuel == FuelKind.PETROL || fuel == FuelKind.HYBRID },
            fuelCut = fuelCut(now),
            chargingPeakV = chargingHighV.takeIf { chargingSeen(now) },
            co2Kg = if (fuelIntegrated && fuel != FuelKind.UNKNOWN) fuelUsedL * FuelMath.co2PerUnit(fuel, blendPct()) else null,
            warmupSeconds = warmupSeconds,
            startCoolantC = startCoolant,
            crankingMinV = crankingMinV?.takeIf { lastTs > crankWindowUntil },
            chargingAvgV = chargingV.takeIf { it.count > 0 }?.mean,
            restingV = restingV.takeIf { it.count > 0 }?.mean,
            idleRpmMean = idleRpm?.mean,
            idleRpmStdDev = idleRpm?.stdDev,
            idleLoadMean = if (ctx.idling) windowStats(0x04, now, 15_000)?.mean else null,
            idleMapMean = if (ctx.idling) windowStats(0x0B, now, 15_000)?.mean else null,
            trimIdleB1 = idleTrimB1.meanIf(10),
            trimLoadB1 = loadTrimB1.meanIf(10),
            trimIdleB2 = idleTrimB2.meanIf(10),
            trimLoadB2 = loadTrimB2.meanIf(10),
            // One or two samples have no meaningful spread and would make a good sensor look stuck.
            o2UpstreamSpanV = windowStats(0x14, now, WINDOW_MS)?.takeIf { it.count >= 10 }?.let { it.max - it.min },
            o2DownstreamSpanV = windowStats(0x15, now, WINDOW_MS)?.takeIf { it.count >= 10 }?.let { it.max - it.min },
            o2Steady = windowStats(0x0C, now, WINDOW_MS)?.let { it.count >= 10 && it.min > 300 && it.max - it.min <= 500 } == true && !fuelCut(now),
            boostNowKpa = baro?.let { b -> fresh(0x0B, now)?.let { it - b } },
            peakBoostKpa = peakBoost,
            turboDetected = ctx.turboDetected,
            powerKw = power?.kw,
            torqueNm = power?.nm,
            powerSource = power?.source,
            peakPowerKw = peakPowerKw,
            peakPowerRpm = peakPowerRpm,
            peakTorqueNm = peakTorqueNm,
            lambda = lambda?.first,
            lambdaSource = lambda?.second,
            afr = lambda?.first?.takeIf { fuel != FuelKind.UNKNOWN }?.let { it * AfrMath.stoich(fuel, blendPct()) },
            gear = gearPid ?: gearNow,
            gearSource = when { gearPid != null -> "Gearbox report (PID A4)"; gearNow != null -> "Estimated from rpm ÷ speed"; else -> null },
            gearRatios = gearEstimator.ratios(),
            performance = performance.results,
            baroKpa = baro,
            samplesPerSecond = if (lastTs > startedAt) sampleCount * 1000.0 / (lastTs - startedAt) else null,
        )
        return AnalysisSnapshot(
            context = ctx,
            stats = stats.mapValues { (pid, s) -> s.summary(pid) },
            derived = derived,
            findings = findings,
            systems = systems(findings),
            startedAtMs = startedAt,
            lastSampleMs = lastTs,
            sampleCount = sampleCount,
        )
    }

    private fun systems(findings: List<Finding>): List<SystemStatus> {
        val evidence = mapOf(
            SystemArea.ENGINE to listOf(0x0C, 0x04),
            SystemArea.COOLING to listOf(0x05),
            SystemArea.FUEL to listOf(0x06, 0x07),
            SystemArea.AIR to listOf(0x0B, 0x10, 0x0F),
            SystemArea.ELECTRICAL to listOf(0x42),
            SystemArea.EMISSIONS to listOf(0x14, 0x15, 0x3C, 0x21),
            SystemArea.DRIVING to listOf(0x0D),
        )
        return SystemArea.entries.map { area ->
            val active = findings.filter { it.area == area && it.active && it.severity != FindingSeverity.INFO }
            val hasData = evidence[area].orEmpty().any { (stats[it]?.count ?: 0) > 3 }
            when {
                active.any { it.severity == FindingSeverity.ATTENTION } ->
                    SystemStatus(area, SystemHealth.ATTENTION, active.first { it.severity == FindingSeverity.ATTENTION }.title)
                active.isNotEmpty() -> SystemStatus(area, SystemHealth.WATCH, active.first().title)
                !hasData -> SystemStatus(area, SystemHealth.NO_DATA, "This vehicle has not reported the parameters needed yet")
                else -> SystemStatus(area, SystemHealth.OK, "Checks passing on current data")
            }
        }
    }

    private class RollingMean(private val capacity: Int) {
        private val values = ArrayDeque<Double>()
        private var sum = 0.0
        fun add(v: Double) {
            values.addLast(v); sum += v
            if (values.size > capacity) sum -= values.removeFirst()
        }
        fun clear() { values.clear(); sum = 0.0 }
        fun meanIf(minCount: Int): Double? = if (values.size >= minCount) sum / values.size else null
    }

    companion object {
        const val COMMANDED = "Commanded by the ECU"
        private const val WINDOW_MS = 60_000L
        /** Longest gap between two readings that is still integrated; speed and fuel share it on purpose. */
        private const val MAX_GAP_MS = 12_000L
        private const val CHARGING_MEMORY_MS = 600_000L
        private const val HARSH_ACCEL = 3.0   // m/s² ≈ 0-100 km/h in 9 s
        private val WINDOWED = setOf(0x0C, 0x0D, 0x04, 0x0B, 0x42, 0x14, 0x15, 0x05)
    }
}
