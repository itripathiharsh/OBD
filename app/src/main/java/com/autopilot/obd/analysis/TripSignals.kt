package com.autopilot.obd.analysis

import org.json.JSONObject
import kotlin.math.abs

/**
 * Health values of one drive. Each one is measured the same way on every trip, so a slow change across
 * many trips points to wear. A value stays null when the car did not report it, or when the drive did not
 * give enough readings under the right conditions (for example no cold start, or no idling).
 */
data class TripSignals(
    /** Charging voltage the alternator reaches: 90th percentile with the engine running above 800 rpm. */
    val chargeV: Double? = null,
    /** Minutes from a cold start (coolant below 40 °C) until the engine is warm. */
    val warmupMin: Double? = null,
    /** Coolant at the start of the drive, °C. */
    val startCoolantC: Double? = null,
    /** Outside air (or intake air if the car has no outside sensor) at the start, °C. */
    val ambientC: Double? = null,
    /** How hot the engine runs once warm: 95th percentile of coolant, °C. */
    val hotCoolantC: Double? = null,
    /** Short plus long fuel trim of bank 1 with a warm engine, percent. */
    val fuelTrimPct: Double? = null,
    /** Average change of engine speed between two readings while idling warm, rpm. Higher means rougher. */
    val idleRoughRpm: Double? = null,
    /** Typical idle speed with a warm engine, rpm. */
    val idleRpm: Double? = null,
) {
    val isEmpty: Boolean get() = this == TripSignals()

    fun toJson(): String {
        if (isEmpty) return ""
        val o = JSONObject()
        fun put(k: String, v: Double?) { if (v != null && v.isFinite()) o.put(k, Math.round(v * 100) / 100.0) }
        put("chargeV", chargeV); put("warmupMin", warmupMin); put("startCoolantC", startCoolantC); put("ambientC", ambientC)
        put("hotCoolantC", hotCoolantC); put("fuelTrimPct", fuelTrimPct); put("idleRoughRpm", idleRoughRpm); put("idleRpm", idleRpm)
        return o.toString()
    }

    companion object {
        fun fromJson(json: String?): TripSignals {
            if (json.isNullOrBlank()) return TripSignals()
            val o = runCatching { JSONObject(json) }.getOrNull() ?: return TripSignals()
            fun get(k: String) = if (o.has(k)) o.optDouble(k).takeIf { it.isFinite() } else null
            return TripSignals(
                get("chargeV"), get("warmupMin"), get("startCoolantC"), get("ambientC"),
                get("hotCoolantC"), get("fuelTrimPct"), get("idleRoughRpm"), get("idleRpm"),
            )
        }
    }
}

/**
 * Collects [TripSignals] from the samples of one drive. Not thread-safe: fed from the session's ingest lock.
 * Readings older than [FRESH_MS] are not combined with new ones, so a silent sensor cannot fake a condition.
 */
class TripSignalsCollector(private val diesel: Boolean = false) {
    private val latest = HashMap<Int, Sample>()
    private var engineStartTs: Long? = null
    private var startCoolant: Double? = null
    private var ambient: Double? = null
    private var ambientFromOutside = false
    private var warmedAtTs: Long? = null
    private var everWarm = false
    private val volts = ArrayList<Double>()
    private val hot = ArrayList<Double>()
    private val trims = ArrayList<Double>()
    private val idleSteps = ArrayList<Double>()
    private val idleRpms = ArrayList<Double>()
    private var lastIdle: Sample? = null

    private val warmC get() = if (diesel) 75.0 else 80.0

    private fun fresh(pid: Int, now: Long): Double? = latest[pid]?.takeIf { now - it.timestampMs <= FRESH_MS }?.value

    fun add(s: Sample) {
        latest[s.pid] = s
        val now = s.timestampMs
        when (s.pid) {
            0x0C -> onRpm(s)
            0x05 -> onCoolant(s)
            // First reading only: intake air heats up once the car has run.
            0x46 -> if (!ambientFromOutside) { ambient = s.value; ambientFromOutside = true }
            0x0F -> if (ambient == null) ambient = s.value
            0x42 -> {
                val start = engineStartTs ?: return
                val rpm = fresh(0x0C, now) ?: return
                if (rpm > 800 && now - start > 60_000) volts += s.value
            }
            0x06, 0x07 -> {
                if (!everWarm) return
                val rpm = fresh(0x0C, now) ?: return
                val st = fresh(0x06, now) ?: return
                val lt = fresh(0x07, now) ?: return
                if (rpm > 500) trims += st + lt
            }
        }
    }

    private fun onRpm(s: Sample) {
        val now = s.timestampMs
        if (s.value > 300 && engineStartTs == null) {
            engineStartTs = now
            startCoolant = fresh(0x05, now)
        }
        val speed = fresh(0x0D, now)
        val idling = everWarm && speed != null && speed < 2 && s.value in 400.0..1400.0
        if (!idling) { lastIdle = null; return }
        idleRpms += s.value
        lastIdle?.let { prev -> if (now - prev.timestampMs <= 4_000) idleSteps += abs(s.value - prev.value) }
        lastIdle = s
    }

    private fun onCoolant(s: Sample) {
        if (engineStartTs == null) return
        if (startCoolant == null) startCoolant = s.value
        if (s.value >= warmC) {
            if (warmedAtTs == null) warmedAtTs = s.timestampMs
            everWarm = true
        }
        if (everWarm && (fresh(0x0C, s.timestampMs) ?: 0.0) > 300) hot += s.value
    }

    fun result(): TripSignals {
        val start = engineStartTs
        val cold = startCoolant?.let { it < COLD_START_C } == true
        val warmup = if (start != null && cold) warmedAtTs?.let { (it - start) / 60_000.0 } else null
        return TripSignals(
            chargeV = percentile(volts, 0.90).takeIf { volts.size >= MIN_READINGS },
            warmupMin = warmup,
            startCoolantC = startCoolant,
            ambientC = ambient,
            hotCoolantC = percentile(hot, 0.95).takeIf { hot.size >= MIN_READINGS },
            fuelTrimPct = trims.takeIf { it.size >= MIN_READINGS }?.average(),
            idleRoughRpm = idleSteps.takeIf { it.size >= MIN_IDLE }?.average(),
            idleRpm = percentile(idleRpms, 0.5).takeIf { idleRpms.size >= MIN_IDLE },
        )
    }

    companion object {
        const val FRESH_MS = 5_000L
        const val COLD_START_C = 40.0
        const val MIN_READINGS = 60
        const val MIN_IDLE = 30

        /** Linear-interpolated percentile; null for an empty list. */
        fun percentile(values: List<Double>, p: Double): Double? {
            if (values.isEmpty()) return null
            val sorted = values.sorted()
            val pos = p.coerceIn(0.0, 1.0) * (sorted.size - 1)
            val lo = pos.toInt()
            val hi = minOf(lo + 1, sorted.size - 1)
            return sorted[lo] + (sorted[hi] - sorted[lo]) * (pos - lo)
        }
    }
}
