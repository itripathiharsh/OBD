package com.autopilot.obd.analysis

import com.autopilot.obd.telemetry.pid.PidRegistry
import com.autopilot.obd.vehicle.specs.VehicleSpecs
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow

/** Physical kind of a derived metric, so the UI can convert units and format range labels. */
enum class MetricUnit { RPM, RPM_SPREAD, PERCENT, SIGNED_PERCENT, KPA, TEMP, SPEED, DISTANCE, ECONOMY, VOLUME, VOLT, G, LPH, SECONDS, KG, COUNT, GRAMS_PER_KM, GRAMS_PER_S, RATIO, KW, NM, AFR, TIMER, METRES, MONEY, HOURS, PPM, MG, GEAR_RATIO, ECONOMY_KG, KG_PER_H }

/**
 * Everything a long-press sheet needs to explain one analysis box: where the value sits against a
 * colour-coded range (low / typical / high), why it reads what it reads right now, how it was
 * worked out, and what to do when it is outside the typical band.
 *
 * Values and ranges are in metric base units; the UI converts them for display.
 */
data class MetricInsight(
    val id: String,
    val title: String,
    val value: Double?,
    val unit: MetricUnit,
    val level: Level,
    val range: PidRange?,
    /** Short verdict for the tile, e.g. "Normal warm idle". */
    val verdict: String,
    /** Why it reads this now, in plain language, using this session's numbers. */
    val why: String,
    /** How the app measured or derived it. */
    val how: String,
    /** What to check when out of range; null when nothing to do. */
    val advice: String? = null,
    /** Supporting numbers shown under the explanation (label to already-formatted metric text). */
    val facts: List<Pair<String, String>> = emptyList(),
    /** Value placed on the range bar when the bar measures something else than [value] (e.g. CO₂ per km). */
    val barValue: Double? = value,
    /** Unit of the bar and its labels when different from [unit]. */
    val barUnit: MetricUnit = unit,
    /** When set, the box is a raw parameter: long-press opens that parameter's own sheet. */
    val pid: Int? = null,
) {
    /** How far to trust the figure: read from the car, worked out from readings, or a model with assumptions. Null without a value. */
    val basis: String?
        get() = when {
            value == null -> null
            "not measured" in how || "not measured" in why || "estimated" in why.lowercase(Locale.US) || "estimated" in how.lowercase(Locale.US) -> "Estimated"
            pid != null || id in MEASURED -> "Measured by the car"
            id == "fuelRate" && "Measured by the car" in how -> "Measured by the car"
            else -> "Calculated"
        }

    private companion object {
        /** Boxes that show a sensor value as sent (or its highest, lowest or average). */
        val MEASURED = setOf(
            "idle", "maxRpm", "peakCoolant", "startCoolant", "baro", "topSpeed", "odometer", "milKm", "lambda",
            "chargeAvg", "restV", "crank", "vMin", "vMax", "catPeak", "o2up", "o2down", "avgLoad",
        )
    }
}

/**
 * Deterministic explanations for every box on the Analysis pages. Same snapshot in, same text out.
 * Ranges are generic engineering values for healthy passenger cars, calibrated with the vehicle's
 * specs where those are known (redline, rated economy, engine size).
 */
object MetricKnowledge {

    private fun f(v: Double?, d: Int = 0) = v?.let { "%.${d}f".format(Locale.US, it) } ?: "—"
    private fun dur(s: Long): String = when {
        s >= 3600 -> "%dh %02dm".format(Locale.US, s / 3600, (s % 3600) / 60)
        s >= 60 -> "%dm %02ds".format(Locale.US, s / 60, s % 60)
        else -> "${s}s"
    }

    private fun judge(range: PidRange?, value: Double?): Level = when {
        value == null -> Level.UNKNOWN
        range == null -> Level.INFO
        else -> range.evaluate(value)
    }

    private fun verdictOf(level: Level, normal: String = "Normal", low: String = "Below typical", high: String = "Above typical") = when (level) {
        Level.UNKNOWN -> "Collecting data"
        Level.INFO -> "Reference value"
        Level.COLD -> "Warming up"
        Level.NORMAL -> normal
        Level.LOW_WATCH -> low
        Level.HIGH_WATCH -> high
        Level.LOW_ALERT -> "Too low"
        Level.HIGH_ALERT -> "Too high"
    }

    private fun isDiesel(a: AnalysisSnapshot) = a.context.fuel == FuelKind.DIESEL
    private fun warm(a: AnalysisSnapshot) = a.context.warm
    private fun coolant(a: AnalysisSnapshot) = a.stats[0x05]?.last

    // ------------------------------------------------------------------ raw parameter boxes

    /** A box that shows one parameter's current value; long-press opens the parameter sheet. */
    fun pidNow(a: AnalysisSnapshot, pid: Int, title: String, unit: MetricUnit, pick: (PidStats) -> Double? = { it.last }): MetricInsight {
        val v = a.stats[pid]?.let(pick)
        val insight = PidKnowledge.insight(pid, v, a.context)
        return MetricInsight(
            id = "pid-$pid-$title", title = title, value = v, unit = unit, level = insight.level, range = insight.range,
            verdict = if (v == null) "Not reported" else insight.range?.let { if (it.judged) insight.level.label else "Reference value" } ?: "Reference value",
            why = insight.explanation, how = "Read directly from the engine computer (PID %02X).".format(pid), advice = insight.advice, pid = pid,
        )
    }

    // ------------------------------------------------------------------ engine: idle

    fun idleRpm(a: AnalysisSnapshot, specs: VehicleSpecs?): MetricInsight {
        val d = a.derived
        val v = d.idleRpmMean
        val diesel = isDiesel(a)
        val isWarm = warm(a)
        val range = when {
            !isWarm -> PidRange(300.0, 1800.0, 700.0, 1450.0, 450.0, 1700.0, condition = "Cold or warming engine: a fast idle is normal")
            diesel -> PidRange(300.0, 1600.0, 650.0, 950.0, 480.0, 1200.0, condition = "Warm diesel at idle")
            else -> PidRange(300.0, 1600.0, 600.0, 950.0, 480.0, 1250.0, condition = "Warm petrol at idle, no pedal")
        }
        val level = judge(range, v)
        val why = when {
            v == null -> "Idle speed is measured only while the car is stationary with the engine running and the foot off the pedal. Let it idle for about 15 seconds."
            !isWarm -> "The engine is still warming (coolant ${f(coolant(a))} °C). The computer deliberately holds a fast idle of 900-1400 rpm to heat the catalytic converter and keep a cold engine running smoothly; it settles as coolant passes ~70 °C."
            level == Level.NORMAL -> "A warm engine idles at ${f(v)} rpm, inside the ${f(range.idealLow)}-${f(range.idealHigh)} rpm band a healthy ${if (diesel) "diesel" else "petrol"} engine holds. The computer keeps this speed with the throttle closed by trimming air and spark."
            level.isWatch && v > (range.idealHigh ?: 0.0) -> "Warm idle at ${f(v)} rpm is higher than typical. The air-conditioning compressor, headlights, rear demister or a battery being recharged all raise idle on purpose. If none are on, extra unmetered air is the usual cause."
            level.isWatch -> "Warm idle at ${f(v)} rpm is lower than typical. The engine is close to its stall point, so it may shake or dip when the AC or steering load comes on."
            v > (range.idealHigh ?: 0.0) -> "Idle at ${f(v)} rpm is far above normal for a warm engine. Something is letting air in or holding the throttle open."
            else -> "Idle at ${f(v)} rpm is far below normal; the engine is at risk of stalling."
        }
        val advice = when {
            level == Level.HIGH_WATCH || level == Level.HIGH_ALERT -> "Turn off AC and electrical loads and re-check. If idle stays high: listen for a hissing vacuum leak, check the intake hoses and PCV valve, and clean the throttle body. A sticking idle-control valve gives the same symptom."
            level == Level.LOW_WATCH || level == Level.LOW_ALERT -> "A dirty throttle body or idle-air passage, worn spark plugs, or a weak ignition coil can drag idle down. A throttle relearn after cleaning usually restores it."
            else -> null
        }
        return MetricInsight(
            "idleRpm", "Idle speed", v, MetricUnit.RPM, level, range,
            verdictOf(level, normal = if (isWarm) "Normal warm idle" else "Normal fast idle", low = "Low idle", high = "High idle"),
            why,
            "Average engine speed over every moment the car was stationary (speed 0) with the engine running and the throttle closed. ${f(d.idleMs / 1000.0)} s of idle measured.",
            advice,
            listOfNotNull("Coolant now" to "${f(coolant(a))} °C", specs?.displacementL?.let { "Engine" to "%.1f L".format(Locale.US, it) }),
        )
    }

    fun idleStability(a: AnalysisSnapshot): MetricInsight {
        val v = a.derived.idleRpmStdDev
        val range = PidRange(0.0, 200.0, 0.0, 50.0, alertHigh = 120.0, condition = "Variation of idle speed (±1 standard deviation)")
        val level = judge(range, v)
        val why = when {
            v == null -> "Needs about 15-30 seconds of steady idle to measure."
            v <= 25 -> "Idle wanders only ±${f(v)} rpm. The engine is firing evenly on every cylinder and the computer's idle control is calm."
            v <= 50 -> "Idle varies by ±${f(v)} rpm: acceptable. Small swings come from the AC compressor cycling or the cooling fan switching on."
            v <= 120 -> "Idle swings by ±${f(v)} rpm, more than a healthy engine shows. You may feel it as a gentle hunt or shake at standstill."
            else -> "Idle swings by ±${f(v)} rpm. The engine is struggling to hold a steady speed, which usually means a misfire or an air leak."
        }
        return MetricInsight(
            "idleSd", "Idle stability", v, MetricUnit.RPM_SPREAD, level, range,
            verdictOf(level, normal = if ((v ?: 0.0) <= 25) "Very smooth" else "Smooth", high = "Uneven idle"),
            why,
            "Standard deviation of engine speed across the idle samples. 68% of idle readings fall within ± this value of the average idle speed.",
            if (level.isWatch || level.isAlert) "Check spark plugs and coils (a misfire shows as a stored or pending P030x code), engine mounts, a dirty throttle body, and vacuum hoses. Run Diagnostics › Monitor tests for misfire counts." else null,
            listOf("Average idle" to "${f(a.derived.idleRpmMean)} rpm"),
        )
    }

    fun idleLoad(a: AnalysisSnapshot): MetricInsight {
        val v = a.derived.idleLoadMean
        val isWarm = warm(a)
        val range = PidRange(0.0, 80.0, 12.0, if (isWarm) 35.0 else 45.0, alertHigh = 60.0, condition = if (isWarm) "Warm idle" else "Cold idle (friction is higher)")
        val level = judge(range, v)
        val why = when {
            v == null -> "Measured while idling. Let the engine idle for 15 seconds."
            level == Level.NORMAL -> "At idle the engine only has to overcome its own friction and drive the alternator and pumps, so it uses ${f(v)}% of its available air. Healthy engines sit between ${f(range.idealLow)} and ${f(range.idealHigh)}%."
            level == Level.LOW_WATCH -> "Idle load of ${f(v)}% is unusually low. Some engines report load differently; on its own this is rarely a fault."
            else -> "The engine is working harder than usual just to idle (${f(v)}%). The AC compressor, a heavy electrical load, a dragging accessory or a slipping clutch/torque converter adds load."
        }
        return MetricInsight(
            "idleLoad", "Idle load", v, MetricUnit.PERCENT, level, range,
            verdictOf(level, high = "Heavy idle load"), why,
            "Average of calculated engine load (PID 04) while idling. Load is the air the engine takes in as a share of the most it could take in at that rpm.",
            if (level.isWatch && v != null && v > (range.idealHigh ?: 100.0) || level.isAlert) "Re-check with AC and lights off. If it stays high, check for a dragging alternator or AC clutch and, on automatics, whether the car creeps hard in Drive." else null,
        )
    }

    fun idleMap(a: AnalysisSnapshot): MetricInsight {
        val v = a.derived.idleMapMean
        val diesel = isDiesel(a)
        val baro = a.derived.baroKpa ?: 101.0
        val scale = baro / 101.0
        val range = if (diesel) {
            PidRange(10.0, 120.0, 85.0 * scale, 115.0, condition = "Diesel: no throttle, so manifold pressure stays near outside air pressure", judged = v != null)
        } else {
            PidRange(10.0, 110.0, 20.0 * scale, (if (warm(a)) 45.0 else 55.0) * scale, alertHigh = 65.0 * scale, condition = "Petrol at idle: a strong vacuum means a low reading")
        }
        val level = judge(range, v)
        val why = when {
            v == null -> "Needs the manifold pressure sensor (PID 0B) while idling."
            diesel -> "A diesel has no throttle plate, so the intake sits at about outside air pressure (${f(v)} kPa vs ${f(baro)} kPa outside). This is expected, not a leak."
            level == Level.NORMAL -> "With the throttle shut, the pistons pull the intake down to ${f(v)} kPa (outside air is ${f(baro)} kPa). That ${f(baro - v)} kPa of vacuum shows the engine is sealing well."
            v > (range.idealHigh ?: 200.0) -> "The intake holds only ${f(baro - v)} kPa of vacuum at idle (${f(v)} kPa). Air is getting in past the throttle, or the cylinders are not sealing fully."
            else -> "Idle vacuum is unusually strong (${f(v)} kPa). It can mean the throttle is very clean and closed, or the engine is barely idling."
        }
        return MetricInsight(
            "idleMap", "Idle vacuum (MAP)", v, MetricUnit.KPA, level, range,
            if (diesel) "As expected for diesel" else verdictOf(level, normal = "Good vacuum", high = "Weak vacuum", low = "Very strong vacuum"),
            why,
            "Average intake manifold absolute pressure (PID 0B) while idling. Lower = more vacuum. Limits are scaled for your altitude using barometric pressure.",
            if (!diesel && (level == Level.HIGH_WATCH || level == Level.HIGH_ALERT)) "Look for cracked vacuum hoses, a leaking intake gasket, a stuck-open PCV or brake-booster hose. Low compression (worn rings or valves) also weakens vacuum; a compression test confirms." else null,
            listOf("Outside air pressure" to "${f(baro)} kPa"),
        )
    }

    // ------------------------------------------------------------------ engine: temperature

    fun warmup(a: AnalysisSnapshot): MetricInsight {
        val s = a.derived.warmupSeconds
        val diesel = isDiesel(a)
        val target = if (diesel) 75 else 80
        val ideal = if (diesel) 900.0 else 600.0
        val range = PidRange(0.0, 1800.0, 0.0, ideal, alertHigh = 1500.0, condition = "Cold start to $target °C, normal driving")
        val v = s?.toDouble()
        val level = judge(range, v)
        val why = when {
            s == null && (a.derived.startCoolantC ?: 0.0) >= 60 -> "This session started with a warm engine (${f(a.derived.startCoolantC)} °C), so there was no warm-up to time. Connect before a cold start to measure it."
            s == null -> "Timing from a cold start; not yet at $target °C (now ${f(coolant(a))} °C)."
            (a.derived.startCoolantC ?: 0.0) >= 40 -> "The engine reached $target °C in ${dur(s)}, but it started part-warm at ${f(a.derived.startCoolantC)} °C, so this is quicker than a true cold start would be."
            level == Level.NORMAL -> "The engine reached $target °C in ${dur(s)}. The thermostat stays shut until then so the engine heats itself quickly."
            else -> "It took ${dur(s)} to reach $target °C. Idling warms an engine slowly (and cold weather slows it more), but a long warm-up while driving points to a thermostat stuck open."
        }
        return MetricInsight(
            "warmup", "Warm-up time", v, MetricUnit.SECONDS, level, range,
            if (s == null) (if ((a.derived.startCoolantC ?: 0.0) >= 60) "Started warm" else "Timing…") else verdictOf(level, normal = "Healthy warm-up", high = "Slow warm-up"),
            why,
            "Time from engine start until coolant temperature (PID 05) first reached $target °C. Only measured when the session starts with coolant below 60 °C; a start below 40 °C gives a true cold-start figure.",
            if (level.isWatch || level.isAlert) "A thermostat stuck open lets coolant flow through the radiator too early: slow warm-up, weak heater, higher fuel use. Replacement is inexpensive." else null,
            listOf("Coolant at start" to "${f(a.derived.startCoolantC)} °C", "Coolant now" to "${f(coolant(a))} °C"),
        )
    }

    fun startCoolant(a: AnalysisSnapshot): MetricInsight {
        val v = a.derived.startCoolantC
        val range = PidRange(-20.0, 110.0, null, null, condition = "Engine temperature when this session began", judged = false)
        val why = when {
            v == null -> "Recorded at the first coolant reading of the session."
            v < 40 -> "The engine was cold (${f(v)} °C) when the session began, close to outside temperature. Cold starts wear an engine most, so gentle driving for the first few minutes helps."
            v < 75 -> "The engine was partly warm (${f(v)} °C): it had been off for a while but not long enough to cool fully."
            else -> "The engine was already warm (${f(v)} °C): a restart soon after a drive."
        }
        return MetricInsight("startCoolant", "Coolant at start", v, MetricUnit.TEMP, if (v == null) Level.UNKNOWN else Level.INFO, range,
            when { v == null -> "Collecting"; v < 40 -> "Cold start"; v < 75 -> "Part-warm start"; else -> "Warm restart" },
            why, "First coolant temperature (PID 05) the adapter returned after connecting.")
    }

    fun peakCoolant(a: AnalysisSnapshot): MetricInsight {
        val v = a.stats[0x05]?.max
        val diesel = isDiesel(a)
        val longRun = a.derived.runTimeMs > 20 * 60_000
        val range = PidRange(20.0, 125.0, if (longRun) (if (diesel) 75.0 else 80.0) else null, if (diesel) 100.0 else 105.0, alertHigh = if (diesel) 108.0 else 110.0,
            condition = if (longRun) "After 20+ minutes of running" else "Highest this session")
        val level = judge(range, v)
        val why = when {
            v == null -> "Needs coolant temperature (PID 05)."
            level == Level.NORMAL -> "The hottest the engine got was ${f(v)} °C. Modern engines run at 85-105 °C under a pressurised cap, so this is healthy."
            level == Level.LOW_WATCH -> "After ${dur(a.derived.runTimeMs / 1000)} of running, coolant only reached ${f(v)} °C. The engine never got fully warm, which suggests the thermostat is opening too early."
            else -> "Coolant peaked at ${f(v)} °C, above the normal operating band. Brief rises in traffic or climbing are possible; sustained values mean the cooling system is not keeping up."
        }
        return MetricInsight("peakCoolant", "Peak coolant", v, MetricUnit.TEMP, level, range, verdictOf(level, normal = "Within normal", low = "Never fully warm", high = "Running hot"), why,
            "Highest coolant temperature (PID 05) seen since connecting.",
            when {
                level.isAlert || level == Level.HIGH_WATCH -> "Check the coolant level (engine cold), that the radiator fan runs when hot, and the radiator for blockage. Stop if the temperature keeps rising: overheating can warp the cylinder head."
                level == Level.LOW_WATCH -> "Have the thermostat checked; a stuck-open thermostat raises fuel use and wear."
                else -> null
            },
            listOf("Coolant now" to "${f(coolant(a))} °C", "Engine running" to dur(a.derived.runTimeMs / 1000)),
        )
    }

    // ------------------------------------------------------------------ engine: load and speed

    private fun redline(a: AnalysisSnapshot, specs: VehicleSpecs?): Int = specs?.effectiveRedline ?: if (isDiesel(a)) 4500 else 6500

    fun maxRpm(a: AnalysisSnapshot, specs: VehicleSpecs?): MetricInsight {
        val v = a.derived.maxRpm
        val red = redline(a, specs).toDouble()
        val range = PidRange(0.0, red + 800, null, red * 0.85, alertHigh = red, condition = "Redline ${f(red)} rpm" + if (specs?.redlineRpm != null) " (from your car's specs)" else " (typical for this fuel type)")
        val level = judge(range, v)
        val why = when {
            v == null -> "Needs engine speed (PID 0C)."
            level == Level.NORMAL -> "The highest engine speed this session was ${f(v)} rpm, ${f(v / red * 100)}% of the redline. The engine was never pushed to its limit."
            level == Level.HIGH_WATCH -> "Engine speed reached ${f(v)} rpm, close to the ${f(red)} rpm redline. Fine on a warm engine for overtaking, but it uses a lot of fuel."
            else -> "Engine speed reached ${f(v)} rpm, at or past the redline. The rev limiter cuts fuel there; repeated hits stress the valve train."
        }
        return MetricInsight("maxRpm", "Max rpm", v, MetricUnit.RPM, level, range, verdictOf(level, normal = "Well below redline", high = "Near redline", ), why,
            "Highest engine speed (PID 0C) seen since connecting.",
            if (level.isAlert) "Shift up earlier, and avoid high rpm until the engine is fully warm." else null,
            listOf("Redline" to "${f(red)} rpm"))
    }

    fun highRpmTime(a: AnalysisSnapshot): MetricInsight {
        val d = a.derived
        val v = d.highRpmMs / 1000.0
        val share = if (d.runTimeMs > 0) d.highRpmMs * 100.0 / d.runTimeMs else 0.0
        val limit = max(60.0, d.runTimeMs / 1000.0 * 0.05)
        val range = PidRange(0.0, max(limit * 3, v * 1.2), 0.0, limit, alertHigh = limit * 2.5, condition = "Up to 5% of running time is typical of brisk driving")
        val level = judge(range, v)
        val threshold = if (isDiesel(a)) 3500 else 4000
        return MetricInsight("highRpm", "Time above $threshold rpm", v, MetricUnit.SECONDS, level, range, verdictOf(level, normal = "Relaxed driving", high = "Revving hard"),
            if (d.runTimeMs == 0L) "Measured while the engine runs." else "The engine spent ${dur(d.highRpmMs / 1000)} (${f(share, 1)}% of running time) above $threshold rpm. " +
                if (level == Level.NORMAL) "Most driving happened in the efficient mid-range." else "High rpm burns much more fuel per km; shifting up earlier saves fuel with little loss of pace.",
            "Total time engine speed (PID 0C) stayed above $threshold rpm.",
            null, listOf("Engine running" to dur(d.runTimeMs / 1000)))
    }

    fun runTime(a: AnalysisSnapshot): MetricInsight {
        val v = a.derived.runTimeMs / 1000.0
        return MetricInsight("runTime", "Engine running", v, MetricUnit.SECONDS, Level.INFO, null, "This session",
            "The engine has run for ${dur(a.derived.runTimeMs / 1000)} since the app connected: ${dur(a.derived.movingMs / 1000)} moving and ${dur(a.derived.idleMs / 1000)} idling. Longer sessions make every other statistic on this page more reliable.",
            "Time with engine speed above ~300 rpm since connecting.")
    }

    fun avgLoad(a: AnalysisSnapshot): MetricInsight {
        val v = a.stats[0x04]?.mean
        val range = PidRange(0.0, 100.0, 10.0, 60.0, alertHigh = 80.0, condition = "Average over the whole session")
        val level = judge(range, v)
        return MetricInsight("avgLoad", "Avg load", v, MetricUnit.PERCENT, level, range, verdictOf(level, normal = "Moderate use", high = "Heavy use", low = "Mostly idling"),
            when {
                v == null -> "Needs calculated load (PID 04)."
                level == Level.LOW_WATCH -> "The engine averaged only ${f(v)}% load: the session was mostly idle or coasting."
                level == Level.NORMAL -> "On average the engine worked at ${f(v)}% of its capacity, typical for mixed driving: low at idle and cruise, high only when accelerating."
                else -> "The engine averaged ${f(v)}% load, which means long stretches of hard acceleration, climbing, towing or a full load."
            },
            "Mean of calculated engine load (PID 04) across every sample this session.",
            null, listOf("Peak load" to "${f(a.stats[0x04]?.max)}%"))
    }

    // ------------------------------------------------------------------ air

    fun peakBoost(a: AnalysisSnapshot): MetricInsight {
        val d = a.derived
        val v = d.peakBoostKpa
        val range = PidRange(-20.0, 200.0, null, null, condition = "Pressure above outside air in the intake", judged = false)
        return MetricInsight("boost", "Peak boost", v, MetricUnit.KPA, if (v == null) Level.UNKNOWN else Level.INFO, range,
            if (d.turboDetected) "Turbo detected" else "No boost seen",
            when {
                v == null -> "Needs manifold pressure (PID 0B) and barometric pressure."
                d.turboDetected -> "The turbo pushed intake pressure ${f(v)} kPa above outside air (${f(v / 100, 2)} bar). Small turbo petrols reach 80-150 kPa at full throttle; peaks depend on how hard you accelerated."
                else -> "Intake pressure never rose above outside air, so this engine is naturally aspirated (or the turbo was not used hard this session)."
            },
            "Highest intake manifold pressure minus barometric pressure.",
            facts = listOf("Boost now" to "${f(d.boostNowKpa)} kPa"))
    }

    fun baro(a: AnalysisSnapshot): MetricInsight {
        val v = a.derived.baroKpa
        val range = PidRange(60.0, 110.0, 70.0, 106.0, 55.0, 110.0, condition = "Sea level ≈ 101 kPa; about 1 kPa less per 85 m of altitude")
        val level = judge(range, v)
        val altitude = v?.let { 44330 * (1 - (it / 101.325).pow(0.1903)) }
        return MetricInsight("baro", "Barometric", v, MetricUnit.KPA, level, range, if (v == null) "Collecting" else "≈ ${f(altitude?.coerceAtLeast(0.0))} m altitude",
            if (v == null) "Needs PID 33." else "Outside air pressure is ${f(v)} kPa, which puts you roughly ${f(altitude?.coerceAtLeast(0.0))} m above sea level. Thin air at altitude means less power and lower manifold pressures; the app scales its limits with this.",
            "Barometric pressure sensor (PID 33), or the manifold sensor before the engine starts.")
    }

    // ------------------------------------------------------------------ fuel

    fun fuelRate(a: AnalysisSnapshot, specs: VehicleSpecs?): MetricInsight {
        val d = a.derived
        val v = d.fuelRateLph
        val litres = specs?.displacementL ?: a.context.displacementL ?: 1.5
        val idling = a.context.idling
        val range = if (idling) {
            PidRange(0.0, 4.0, 0.25 * litres, 0.8 * litres + 0.3, alertHigh = 1.4 * litres + 0.6, condition = "Idle, %.1f L engine".format(Locale.US, litres))
        } else {
            PidRange(0.0, 20.0, null, null, condition = "Driving: rises with load and speed", judged = false)
        }
        val level = if (v == null) Level.UNKNOWN else range.evaluate(v)
        return MetricInsight("fuelRate", "Fuel flow now", v, if (unit(a) == "kg") MetricUnit.KG_PER_H else MetricUnit.LPH, level, range,
            if (v == null) "Not available" else if (idling) verdictOf(level, normal = "Normal idle use", high = "High idle use") else "While driving",
            when {
                v == null -> fuelMissing(a)
                idling -> "Standing still the engine burns ${f(v, 2)} ${unit(a)} per hour just to keep running. For a ${"%.1f".format(Locale.US, litres)} L engine ${f(range.idealLow, 1)}-${f(range.idealHigh, 1)} ${unit(a)}/h is typical; the AC adds to it."
                d.fuelCut -> "Foot off the accelerator in gear: the engine computer has cut the fuel, so the car is rolling on zero ${if (unit(a) == "kg") "gas" else "fuel"}."
                else -> "Right now the engine burns ${f(v, 2)} ${unit(a)} per hour. It jumps when accelerating and falls to zero when coasting in gear (fuel cut-off)."
            },
            fuelMethod(a),
            if (idling && (level.isWatch || level.isAlert) && (v ?: 0.0) > (range.idealHigh ?: 99.0)) "High idle fuel use with a normal idle speed points to a rich mixture: check fuel trims on this page and the coolant sensor (a 'cold' reading makes the ECU over-fuel)." else null)
    }

    private fun perUnit(a: AnalysisSnapshot) = "km/" + unit(a)
    private fun economyUnit(a: AnalysisSnapshot) = if (unit(a) == "kg") MetricUnit.ECONOMY_KG else MetricUnit.ECONOMY

    private fun unit(a: AnalysisSnapshot) = com.autopilot.obd.analysis.FuelMath.unit(a.context.fuel).removeSuffix("/h")

    /** How far the fuel figures can be trusted: measured by the car, or worked out from the air it breathes. */
    private fun fuelMethod(a: AnalysisSnapshot): String {
        val d = a.derived
        val src = d.fuelRateSource ?: return "Fuel rate from the engine computer (PID 5E or 9D) or, failing that, worked out from the air the engine breathes."
        if ("ECU" in src) return "Measured by the car: ${src}."
        val blend = d.ethanolPct?.takeIf { a.stats[0x52] == null }?.let { " Petrol is taken as E${f(it)}; change it in My Car if you fill something else." } ?: ""
        return "Calculated from ${src.replaceFirstChar { it.lowercase() }}, not measured. Usually within about 10% on a healthy engine; engine size and sensor errors shift it.$blend"
    }

    private fun fuelMissing(a: AnalysisSnapshot) = when {
        a.context.fuel == FuelKind.UNKNOWN -> "Set the fuel type in My Car. Petrol and diesel need different maths, so the app does not guess."
        isDiesel(a) -> "This diesel does not report its fuel rate (PID 5E or 9D). Diesels always take in spare air, so fuel cannot be worked out from airflow."
        a.context.displacementL == null && a.stats[0x10] == null -> "This car reports no fuel rate or airflow. Enter the engine size in My Car so fuel can be calculated from manifold pressure."
        else -> "This car reports neither fuel rate (PID 5E, 9D) nor airflow (PID 10), so fuel flow is not available."
    }

    fun instantEconomy(a: AnalysisSnapshot, specs: VehicleSpecs?): MetricInsight {
        val v = a.derived.instantKmPerL
        val rated = specs?.ratedKmpl
        val range = PidRange(0.0, max(40.0, (rated ?: 15.0) * 2.5), null, null, condition = "Moment-to-moment: swings with every pedal movement", judged = false)
        return MetricInsight("instantEco", "Instant economy", v, economyUnit(a), if (v == null) Level.UNKNOWN else Level.INFO, range,
            if (v == null) "Only while moving" else "Right now",
            if (v == null) "Shown only while the car is moving with a fuel-rate source." else "At this instant the car covers ${f(v, 1)} km per ${if (unit(a) == "kg") "kg" else "litre"}. Steady cruising in top gear gives the best figures; accelerating can drop it to a fraction of that for a moment." +
                (rated?.let { " Your car's rated figure is ${f(it, 1)} ${perUnit(a)}." } ?: ""),
            "Road speed (PID 0D) ÷ fuel flow, recalculated every sample. " + fuelMethod(a))
    }

    fun avgEconomy(a: AnalysisSnapshot, specs: VehicleSpecs?): MetricInsight {
        val v = a.derived.avgKmPerL
        val rated = specs?.ratedKmpl
        val diesel = isDiesel(a)
        val range = if (rated != null) {
            PidRange(0.0, rated * 1.6, rated * 0.8, null, alertLow = rated * 0.6, condition = "Against your car's rated ${f(rated, 1)} ${perUnit(a)}")
        } else if (diesel) {
            PidRange(0.0, 35.0, 13.0, null, alertLow = 8.0, condition = "Typical for a small/medium diesel")
        } else {
            PidRange(0.0, 30.0, 10.0, null, alertLow = 6.5, condition = "Typical for a small/medium petrol", judged = a.context.fuel != FuelKind.UNKNOWN)
        }
        val level = judge(range, v)
        val idleShare = if (a.derived.runTimeMs > 0) a.derived.idleMs * 100.0 / a.derived.runTimeMs else 0.0
        return MetricInsight("avgEco", "Average economy", v, economyUnit(a), level, range,
            verdictOf(level, normal = "Good economy", low = "Below typical"),
            when {
                v == null -> if (a.derived.fuelRateSource == null) fuelMissing(a) else "Needs at least 0.2 km of driving."
                level == Level.NORMAL || !range.judged -> "Over ${f(a.derived.fuelDistanceKm, 1)} km the car averaged ${f(v, 1)} ${perUnit(a)}" + (rated?.let { ", ${f(v / it * 100)}% of its rated figure." } ?: ".")
                else -> "Averaging ${f(v, 1)} ${perUnit(a)} over ${f(a.derived.fuelDistanceKm, 1)} km. " +
                    (if (idleShare > 25) "${f(idleShare)}% of the time was spent idling, which burns fuel without covering distance. " else "") +
                    "Short trips with a cold engine, traffic, AC and hard acceleration all pull the average down."
            },
            "Distance ÷ fuel used, over the kilometres during which fuel was measured. " + fuelMethod(a),
            if (level.isWatch || level.isAlert) "Check tyre pressures, avoid long idling, and compare with a steady highway run. If economy is poor even on the highway, look at fuel trims, the thermostat (peak coolant) and dragging brakes." else null,
            listOfNotNull("Fuel used" to "${f(a.derived.fuelUsedL, 2)} ${unit(a)}", "Distance with fuel data" to "${f(a.derived.fuelDistanceKm, 1)} km", rated?.let { "Rated" to "${f(it, 1)} ${perUnit(a)}" }))
    }

    fun fuelUsed(a: AnalysisSnapshot): MetricInsight {
        val v = a.derived.fuelUsedL
        return MetricInsight("fuelUsed", "Fuel used", v, if (unit(a) == "kg") MetricUnit.KG else MetricUnit.VOLUME, if (v == null) Level.UNKNOWN else Level.INFO, null, "This session",
            if (v == null) fuelMissing(a) else "The engine has burned ${f(v, 2)} ${unit(a)} since connecting, including ${f(a.derived.idleMs / 1000.0 / 60, 0)} min of idle.",
            "Fuel flow added up over time. " + fuelMethod(a))
    }

    fun distance(a: AnalysisSnapshot): MetricInsight {
        val v = a.derived.distanceKm
        return MetricInsight("distance", "Distance", v, MetricUnit.DISTANCE, Level.INFO, null, "This session",
            "The car has covered ${f(v, 2)} km since connecting, at an average moving speed of ${f(a.derived.avgMovingSpeedKph)} km/h.",
            "Calculated from the engine computer's road speed (PID 0D) over time. That speed comes in whole km/h and depends on tyre size and wear, so expect a difference of a few percent from the odometer or GPS.")
    }

    fun co2(a: AnalysisSnapshot): MetricInsight {
        val v = a.derived.co2Kg
        val perKm = if (v != null && a.derived.fuelDistanceKm > 0.2) v * 1000 / a.derived.fuelDistanceKm else null
        val range = PidRange(0.0, 300.0, null, 120.0, alertHigh = 200.0, condition = "Grams of CO₂ per km: under 120 is efficient")
        val level = judge(range, perKm)
        val factor = f(com.autopilot.obd.analysis.FuelMath.co2PerUnit(a.context.fuel, a.derived.ethanolPct ?: 0.0), 2)
        return MetricInsight("co2", "CO₂ emitted", v, MetricUnit.KG, if (v == null) Level.UNKNOWN else if (perKm == null) Level.INFO else level, range,
            perKm?.let { "${f(it)} g/km" } ?: "This session",
            if (v == null) fuelMissing(a) else "Burning fuel produced ${f(v, 2)} kg of CO₂" + (perKm?.let { ", or ${f(it)} g per km. Small petrol cars manage 100-130 g/km on the road; the bar shows g/km." } ?: ". Per-km figures appear after 0.2 km."),
            "Calculated: each ${if (unit(a) == "kg") "kg" else "litre"} of ${a.context.fuel.label} burned makes $factor kg of CO₂" + (a.derived.ethanolPct?.takeIf { it > 0 }?.let { " (E${f(it)} blend)" } ?: "") + ".",
            facts = listOfNotNull(perKm?.let { "Per km" to "${f(it)} g/km" }),
            barValue = perKm, barUnit = MetricUnit.GRAMS_PER_KM,
        )
    }

    fun fuelTrim(a: AnalysisSnapshot, label: String, value: Double?, idle: Boolean): MetricInsight {
        val range = PidRange(-30.0, 30.0, -10.0, 10.0, -20.0, 20.0, condition = "Short + long term on a warm engine")
        val level = judge(range, value)
        val why = when {
            value == null -> "Needs a warm engine in closed loop " + if (idle) "at idle." else "at steady cruise (load 30-70%)."
            abs(value) <= 5 -> "The computer is adding only ${f(value, 1)}% to its base fuel calculation: the engine's air and fuel measurement agree almost perfectly."
            abs(value) <= 10 -> "A ${f(value, 1)}% correction is within normal wear and fuel-quality variation."
            value > 0 && idle -> "The computer adds ${f(value, 1)}% fuel at idle because the oxygen sensor sees lean exhaust. Extra air at idle (when vacuum is highest) is the classic sign of a vacuum leak."
            value > 0 -> "The computer adds ${f(value, 1)}% fuel under load. Lean only under load points to fuel delivery: a weak pump, clogged filter or dirty injectors."
            else -> "The computer removes ${f(-value, 1)}% fuel because the exhaust is rich: a leaking injector, high fuel pressure, a sticking purge valve or a faulty sensor."
        }
        return MetricInsight("trim-$label", label, value, MetricUnit.SIGNED_PERCENT, level, range,
            verdictOf(level, normal = "Balanced", low = "Running rich", high = "Running lean"),
            why,
            "Short-term (PID 06/08) plus long-term (PID 07/09) fuel trim, averaged while warm " + if (idle) "at idle." else "at steady cruise.",
            if (level.isWatch || level.isAlert) (if ((value ?: 0.0) > 0) "Lean: check vacuum hoses and the intake for leaks (idle), fuel pressure and filter (load), and the MAF sensor (clean with MAF cleaner)." else "Rich: check for a leaking injector, the purge valve, and the coolant and MAF sensors.") else null)
    }

    // ------------------------------------------------------------------ charging

    fun chargingAvg(a: AnalysisSnapshot): MetricInsight {
        val v = a.derived.chargingAvgV
        val smart = (a.derived.chargingPeakV ?: 0.0) >= 13.2
        val range = if (smart || a.context.hybrid) PidRange(11.5, 16.0, 12.2, 15.0, 11.8, 15.2, condition = if (smart) "Seen charging: dips are normal with smart charging" else "Hybrid: fed by the high-voltage battery")
            else PidRange(11.5, 16.0, 13.2, 15.0, 12.8, 15.2, condition = "Engine running, alternator charging")
        val level = judge(range, v)
        return MetricInsight("chargeAvg", "Charging average", v, MetricUnit.VOLT, level, range,
            verdictOf(level, normal = "Charging well", low = "Weak charging", high = "Over-charging"),
            when {
                v == null -> "Measured while the engine runs; needs control-module voltage (PID 42)."
                level == Level.NORMAL -> "With the engine running the system averaged ${f(v, 2)} V" + (a.derived.chargingPeakV?.let { ", reaching ${f(it, 2)} V in the last 10 minutes" } ?: "") + ". Most alternators hold 13.4-14.8 V; newer smart ones drop lower at times to save fuel."
                v < (range.idealLow ?: 0.0) -> "Average running voltage is ${f(v, 2)} V. Smart-charging cars dip to ~12.8 V while cruising on purpose, but a low average at idle with lights on means the alternator is not keeping up."
                else -> "Average running voltage is ${f(v, 2)} V, higher than normal. A faulty voltage regulator can overcharge and boil the battery."
            },
            "Mean of module voltage (PID 42) over samples with the engine running.",
            when {
                v != null && v < (range.idealLow ?: 0.0) -> "Check the alternator belt and connections, then have the alternator output tested at idle with headlights and blower on."
                v != null && v > (range.idealHigh ?: 99.0) -> "Have the voltage regulator / alternator tested; check for a hot or swollen battery."
                else -> null
            })
    }

    fun restingV(a: AnalysisSnapshot): MetricInsight {
        val v = a.derived.restingV
        val range = PidRange(11.0, 13.5, 12.4, 12.9, alertLow = 11.9, condition = "Engine off, battery resting")
        val level = judge(range, v)
        val charge = v?.let { ((it - 11.9) / (12.7 - 11.9) * 100).coerceIn(0.0, 100.0) }
        return MetricInsight("restV", "Resting (engine off)", v, MetricUnit.VOLT, level, range,
            if (v == null) "Engine off needed" else when (level) {
                Level.NORMAL -> "Charged"; Level.HIGH_WATCH -> "Surface charge"; Level.LOW_WATCH -> "Partly charged"; else -> verdictOf(level)
            },
            when {
                v == null -> "Measured with the ignition on and the engine off. Connect before starting the car to capture it."
                level == Level.HIGH_WATCH -> "${f(v, 2)} V just after the engine stopped is 'surface charge' left by the alternator. It settles to the true value after a few minutes."
                else -> "With the engine off the battery reads ${f(v, 2)} V, roughly ${f(charge)}% charged. A healthy, fully charged 12 V battery rests at 12.6-12.8 V."
            },
            "Module voltage (PID 42) with ignition on and engine stopped, before cranking.",
            if (level == Level.LOW_WATCH || level == Level.LOW_ALERT) "Charge the battery fully and re-test after it rests. If it drops below 12.4 V overnight, the battery is ageing or something drains it while parked." else null,
            listOfNotNull(charge?.let { "State of charge (approx.)" to "${f(it)}%" }))
    }

    fun crankingMin(a: AnalysisSnapshot): MetricInsight {
        val v = a.derived.crankingMinV
        val range = PidRange(7.0, 12.8, 10.0, null, alertLow = 9.6, condition = "Lowest voltage while the starter turns the engine")
        val level = judge(range, v)
        return MetricInsight("crank", "Cranking minimum", v, MetricUnit.VOLT, level, range,
            if (v == null) "Start with app connected" else verdictOf(level, normal = "Strong battery", low = "Borderline"),
            when {
                v == null -> "Captured only if the engine is started while the app is connected."
                level == Level.NORMAL -> "During starting the voltage dipped to ${f(v, 2)} V. The starter draws 100-200 A; a strong battery stays above 10 V while doing it."
                level == Level.LOW_WATCH -> "Voltage dipped to ${f(v, 2)} V while cranking: still starts, but the battery is losing capacity. Cold mornings will make it worse."
                else -> "Voltage fell to ${f(v, 2)} V while cranking, below the 9.6 V load-test limit. The battery is weak and may fail to start the car soon."
            },
            "Lowest module voltage (PID 42) recorded during the start, sampled as fast as the adapter allows. Fast dips can be missed, so a real low may be slightly lower.",
            if (level.isWatch || level.isAlert) "Have the battery load-tested; clean and tighten the terminals. Batteries usually last 3-5 years in hot climates." else null)
    }

    fun voltExtreme(a: AnalysisSnapshot, lowest: Boolean): MetricInsight {
        val s = a.stats[0x42]
        val v = if (lowest) s?.min else s?.max
        val range = PidRange(9.0, 16.0, null, null, condition = "Includes engine-off, cranking and running", judged = false)
        return MetricInsight(if (lowest) "vMin" else "vMax", if (lowest) "Lowest this session" else "Highest this session", v, MetricUnit.VOLT,
            if (v == null) Level.UNKNOWN else Level.INFO, range, "Reference",
            if (lowest) "The lowest reading was ${f(v, 2)} V. This usually happens while cranking; it is judged separately in Cranking minimum."
            else "The highest reading was ${f(v, 2)} V, usually right after starting when the alternator recharges what starting used. Above 15.2 V sustained would be over-charging.",
            "${if (lowest) "Minimum" else "Maximum"} of module voltage (PID 42) since connecting.")
    }

    // ------------------------------------------------------------------ driving

    fun movingTime(a: AnalysisSnapshot) = MetricInsight("moving", "Moving time", a.derived.movingMs / 1000.0, MetricUnit.SECONDS, Level.INFO, null, "Wheels turning",
        "The car was moving for ${dur(a.derived.movingMs / 1000)} out of ${dur(a.derived.runTimeMs / 1000)} of engine running.", "Time with road speed above 2 km/h.")

    fun idleTime(a: AnalysisSnapshot) = MetricInsight("idle", "Idle time", a.derived.idleMs / 1000.0, MetricUnit.SECONDS, Level.INFO, null, "Engine on, standing",
        "The engine idled for ${dur(a.derived.idleMs / 1000)}: traffic lights, jams and warming up. An idling engine burns roughly 0.6-1 L per hour without moving.",
        "Time with the engine running and road speed at 0.")

    fun idleShare(a: AnalysisSnapshot): MetricInsight {
        val d = a.derived
        val v = if (d.runTimeMs > 0) d.idleMs * 100.0 / d.runTimeMs else null
        val range = PidRange(0.0, 100.0, 0.0, 25.0, alertHigh = 55.0, condition = "Share of running time spent idling")
        val level = judge(range, v)
        return MetricInsight("idleShare", "Idle share", v, MetricUnit.PERCENT, level, range, verdictOf(level, normal = "Mostly moving", high = "Lots of idling"),
            if (v == null) "Measured while the engine runs." else "${f(v)}% of engine time was spent standing still. " + when (level) {
                Level.NORMAL -> "Typical of open-road or light-traffic driving."
                Level.HIGH_WATCH -> "Typical of city traffic. Idling hurts economy and counts as severe service for oil changes."
                else -> "Most of the running time was idle. Extended idling wears the engine without warming it fully; switch off for stops longer than a minute."
            }, "Idle time ÷ engine running time.")
    }

    fun topSpeed(a: AnalysisSnapshot) = MetricInsight("topSpeed", "Top speed", a.derived.maxSpeedKph, MetricUnit.SPEED,
        if (a.derived.maxSpeedKph == null) Level.UNKNOWN else Level.INFO, PidRange(0.0, 200.0, null, null, condition = "Highest road speed this session", judged = false), "Reference",
        "The fastest the car went was ${f(a.derived.maxSpeedKph)} km/h, as reported by the engine computer (usually a few percent below the speedometer).",
        "Maximum of vehicle speed (PID 0D).")

    fun avgSpeed(a: AnalysisSnapshot): MetricInsight {
        val v = a.derived.avgMovingSpeedKph
        val kind = when { v == null -> "—"; v < 20 -> "Heavy traffic"; v < 40 -> "City"; v < 70 -> "Suburban"; else -> "Highway" }
        return MetricInsight("avgSpeed", "Avg moving speed", v, MetricUnit.SPEED, if (v == null) Level.UNKNOWN else Level.INFO,
            PidRange(0.0, 120.0, null, null, condition = "Below 20 heavy traffic · 20-40 city · 40-70 suburban · 70+ highway", judged = false), kind,
            if (v == null) "Needs road speed while moving." else "While moving the car averaged ${f(v)} km/h, which looks like $kind driving. Economy is usually best between 50 and 80 km/h in top gear.",
            "Distance ÷ moving time (stops excluded).")
    }

    fun harshEvents(a: AnalysisSnapshot, braking: Boolean): MetricInsight {
        val d = a.derived
        val count = if (braking) d.harshBrakes else d.harshAccelerations
        val per10 = if (d.distanceKm > 1) count * 10.0 / d.distanceKm else null
        val range = PidRange(0.0, max(8.0, count + 2.0), 0.0, 2.0, alertHigh = 5.0, condition = "Events this session (threshold ${if (braking) "0.4" else "0.3"} g)")
        val level = judge(range, count.toDouble())
        val what = if (braking) "hard braking" else "hard acceleration"
        return MetricInsight(if (braking) "hardBrake" else "hardAccel", if (braking) "Hard braking" else "Hard accelerations", count.toDouble(), MetricUnit.COUNT, level, range,
            verdictOf(level, normal = if (count == 0) "None" else "Occasional", high = "Frequent"),
            if (count == 0) "No $what events: speed changes were gradual." else "$count $what event(s) where speed changed faster than ${if (braking) "0.4" else "0.3"} g for about a second" +
                (per10?.let { " (${f(it, 1)} per 10 km)." } ?: ".") + if (braking) " Hard stops wear pads and tyres and often mean following too closely." else " Hard launches use far more fuel than gradual ones.",
            "Change in road speed (PID 0D) over a ~1 s window; impossible jumps above 1.2 g are ignored as data glitches.")
    }

    fun peakG(a: AnalysisSnapshot, braking: Boolean): MetricInsight {
        val d = a.derived
        val v = if (braking) d.peakBrakeMs2?.let { -it / 9.81 } else d.peakAccelMs2?.let { it / 9.81 }
        val range = if (braking) PidRange(0.0, 1.0, 0.0, 0.35, alertHigh = 0.6, condition = "0.3 g firm · 0.6 g emergency stop")
        else PidRange(0.0, 0.7, 0.0, 0.3, alertHigh = 0.45, condition = "0.2 g brisk · 0.4 g+ full throttle")
        val level = judge(range, v)
        return MetricInsight(if (braking) "peakBrake" else "peakAccel", if (braking) "Peak braking" else "Peak acceleration", v, MetricUnit.G, level, range,
            verdictOf(level, normal = "Gentle", high = if (braking) "Very hard stop" else "Full throttle"),
            if (v == null) "Needs road speed while moving." else if (braking) "The hardest stop slowed the car at ${f(v, 2)} g (${f(v * 9.81 * 3.6, 0)} km/h lost per second). 0.3 g is a firm stop; above 0.6 g is an emergency stop."
            else "The quickest acceleration was ${f(v, 2)} g (${f(v * 9.81 * 3.6, 0)} km/h gained per second). Small cars manage 0.3-0.45 g flat out in first gear.",
            "Largest speed change over ~1 s from road speed (PID 0D). Road speed updates in 1 km/h steps a few times a second, so true peaks are a little higher.")
    }

    // ------------------------------------------------------------------ emissions

    fun o2Upstream(a: AnalysisSnapshot): MetricInsight {
        val v = a.derived.o2UpstreamSpanV
        val judged = warm(a) && !isDiesel(a)
        val range = PidRange(0.0, 1.0, 0.5, null, alertLow = 0.15, condition = if (judged) "Warm petrol, closed loop" else "Not judged until warm (or on diesels)", judged = judged)
        val level = if (v == null) Level.UNKNOWN else range.evaluate(v)
        return MetricInsight("o2up", "Upstream activity", v, MetricUnit.VOLT, level, range,
            if (v == null) "Not available" else verdictOf(level, normal = "Switching well", low = "Lazy sensor"),
            when {
                v == null && a.stats[0x14] != null -> "Not enough readings in the last minute to judge the swing."
                v == null -> "This car does not report a narrow-band upstream oxygen sensor (many newer cars use a wide-band sensor reported as λ instead)."
                !judged -> "Before the engine is warm the oxygen sensor is ignored (open loop), so its swing is not judged yet."
                level == Level.NORMAL -> "The sensor before the catalyst swings over ${f(v, 2)} V as the computer toggles the mixture rich and lean around the ideal. A healthy sensor sweeps 0.1-0.9 V several times a second."
                else -> "The upstream sensor only swings ${f(v, 2)} V. A slow or 'lazy' sensor makes the computer's mixture control sluggish, costing economy and raising emissions."
            },
            "Max minus min of upstream O₂ voltage (PID 14) over the last minute, from at least 10 readings.",
            if (level.isWatch || level.isAlert) "Check Diagnostics › Monitor tests for the O₂ sensor response test. Sensors typically last 100,000-150,000 km." else null)
    }

    fun o2Downstream(a: AnalysisSnapshot): MetricInsight {
        val v = a.derived.o2DownstreamSpanV
        // Pressing and lifting the pedal also moves this sensor, so it is judged only at steady engine speed.
        val judged = warm(a) && !isDiesel(a) && a.derived.o2Steady
        val range = PidRange(0.0, 1.0, 0.0, 0.3, alertHigh = 0.6, condition = if (judged) "Warm petrol, steady speed: should stay steady" else "Judged only when warm and at steady engine speed", judged = judged)
        val level = if (v == null) Level.UNKNOWN else range.evaluate(v)
        return MetricInsight("o2down", "Downstream activity", v, MetricUnit.VOLT, level, range,
            if (v == null) "Not available" else verdictOf(level, normal = "Catalyst working", high = "Catalyst weak?"),
            when {
                v == null && a.stats[0x15] != null -> "Not enough readings in the last minute to judge the swing."
                v == null -> "No downstream oxygen sensor data (PID 15)."
                !judged -> "Judged only with a warm petrol engine at a steady speed for a minute. Pressing or lifting the pedal moves this sensor too, which says nothing about the catalyst."
                level == Level.NORMAL -> "After the catalyst the sensor moved only ${f(v, 2)} V: the converter stores oxygen and smooths out the upstream swings, which shows it is working."
                else -> "The sensor after the catalyst swings ${f(v, 2)} V, copying the upstream sensor. A worn catalyst no longer stores oxygen, so the downstream signal follows the upstream one."
            },
            "Max minus min of downstream O₂ voltage (PID 15) over the last minute, from at least 10 readings.",
            if (level.isWatch || level.isAlert) "Look for a P0420/P0430 code and the catalyst monitor result in Diagnostics. Misfires and oil burning damage catalysts; fix those first." else null)
    }

    fun catalystPeak(a: AnalysisSnapshot): MetricInsight {
        val v = a.stats[0x3C]?.max
        val range = PidRange(0.0, 1100.0, 300.0, 850.0, alertHigh = 900.0, condition = "Catalyst needs ~300 °C to work; above 900 °C damages it")
        val level = judge(range, v)
        return MetricInsight("catPeak", "Peak catalyst temp", v, MetricUnit.TEMP, level, range,
            if (v == null) "Not reported" else verdictOf(level, normal = "Within normal", low = "Not lit off", high = "Overheating"),
            when {
                v == null -> "This car does not report catalyst temperature (PID 3C). Many cars only model it internally."
                level == Level.LOW_WATCH -> "The catalyst only reached ${f(v)} °C; below ~300 °C it barely cleans the exhaust. Short trips keep it cold."
                level == Level.NORMAL -> "The catalytic converter peaked at ${f(v)} °C, hot enough to clean the exhaust and well below damage temperatures."
                else -> "The catalyst reached ${f(v)} °C. Unburnt fuel from a misfire or a very rich mixture burns inside it and can melt the honeycomb."
            },
            "Highest catalyst temperature (PID 3C, bank 1 sensor 1) this session. Usually calculated by the ECU, not measured.",
            if (level.isAlert) "Check for misfires immediately and avoid hard driving until fixed." else null)
    }

    fun milDistance(a: AnalysisSnapshot): MetricInsight {
        val v = a.stats[0x21]?.last
        val range = PidRange(0.0, max(50.0, (v ?: 0.0) * 1.5), 0.0, 0.0, alertHigh = 0.5, condition = "Should stay at 0")
        val level = judge(range, v)
        return MetricInsight("milKm", "Distance with MIL on", v, MetricUnit.DISTANCE, level, range,
            if (v == null) "Not reported" else if ((v) <= 0.5) "Never driven with fault light" else "Driven with fault light",
            when {
                v == null -> "This car does not report PID 21."
                v <= 0.5 -> "The check-engine light has not been on while driving since codes were last cleared."
                else -> "The car has been driven ${f(v)} km with the check-engine light on. The ECU keeps counting until the fault is fixed and codes are cleared."
            },
            "PID 21: distance travelled while the malfunction indicator lamp (MIL) is on.",
            if ((v ?: 0.0) > 0.5) "Read codes in Diagnostics and fix the cause. A flashing MIL means misfire severe enough to damage the catalyst: stop driving hard." else null)
    }

    // ------------------------------------------------------------------ power, torque, mixture, gear

    private fun ratedKw(specs: VehicleSpecs?) = specs?.maxPowerHp?.let { it / 1.341 }

    fun powerNow(a: AnalysisSnapshot, specs: VehicleSpecs?): MetricInsight {
        val d = a.derived
        val v = d.powerKw
        val rated = ratedKw(specs)
        val range = PidRange(0.0, max(150.0, (rated ?: 0.0) * 1.2), null, null,
            condition = rated?.let { "Rated maximum ${f(it)} kW (${f(specs?.maxPowerHp)} hp)" } ?: "Rises with throttle and rpm", judged = false)
        return MetricInsight("powerNow", "Power now", v, MetricUnit.KW, if (v == null) Level.UNKNOWN else Level.INFO, range,
            when { v == null -> "Engine off / no data"; rated != null -> "${f(v / rated * 100)}% of rated"; else -> "Right now" },
            when {
                v == null -> "Power needs engine speed plus either the ECU's torque report (PIDs 62 + 63) or a fuel-flow source, with the engine running."
                d.powerSource?.startsWith("ECU") == true -> "The engine is making ${f(v)} kW (${f(PowerMath.kwToHp(v))} hp) at this moment. The engine computer reports how much torque it is producing; power is that torque × engine speed."
                else -> "The engine is making roughly ${f(v)} kW (${f(PowerMath.kwToHp(v))} hp). This is estimated from fuel burned: at part throttle an engine wastes more fuel per kW, so the figure reads high when cruising and is most accurate at full throttle."
            },
            (d.powerSource ?: "Torque × rpm") + ". Power (kW) = torque (Nm) × rpm ÷ 9549.",
            facts = listOfNotNull(v?.let { "Horsepower" to "${f(PowerMath.kwToHp(it))} hp / ${f(PowerMath.kwToPs(it))} PS" },
                d.torqueNm?.let { "Torque now" to "${f(it)} Nm" }, a.stats[0x0C]?.last?.let { "Engine speed" to "${f(it)} rpm" }))
    }

    fun peakPower(a: AnalysisSnapshot, specs: VehicleSpecs?): MetricInsight {
        val d = a.derived
        val v = d.peakPowerKw
        val rated = ratedKw(specs)
        val estimate = d.powerSource?.startsWith("ECU") != true
        val range = PidRange(0.0, max(150.0, (rated ?: v ?: 0.0) * 1.3), rated?.times(0.8), rated?.times(1.15),
            condition = rated?.let { "Rated ${f(it)} kW: a full-throttle pull near peak rpm should reach 80-115% of it" } ?: "Set your car's power in My Car to compare",
            judged = false)
        val share = if (v != null && rated != null) v / rated * 100 else null
        return MetricInsight("peakPower", "Peak power", v, MetricUnit.KW, if (v == null) Level.UNKNOWN else Level.INFO, range,
            when { v == null -> "No hard pull yet"; share != null -> "${f(share)}% of rated"; else -> "Best this session" },
            when {
                v == null -> "Peak power is recorded during strong acceleration (throttle above 70% or load above 85%). Accelerate firmly through the gears on a safe, open road."
                share == null -> "The most the engine made this session was ${f(v)} kW (${f(PowerMath.kwToHp(v))} hp)" + (d.peakPowerRpm?.let { " at ${f(it)} rpm." } ?: ".") + " Enter the car's rated power in My Car to see how close this is."
                share >= 80 -> "The engine reached ${f(v)} kW, ${f(share)}% of its rated ${f(rated)} kW" + (d.peakPowerRpm?.let { " at ${f(it)} rpm" } ?: "") + ". It is delivering the power it should."
                else -> "The best seen was ${f(v)} kW, ${f(share)}% of the rated ${f(rated)} kW. That is normal unless you held full throttle up to near the redline: rated power only appears near peak rpm (${specs?.maxPowerRpm?.let { "$it rpm" } ?: "usually 5,500-6,500 rpm on petrols"})."
            } + if (estimate && v != null) " Estimated from fuel flow, so treat it as ±15%." else "",
            (if (estimate) "Fuel-flow estimate (BSFC) recorded only at high throttle or load" else "ECU torque report") + "; highest value this session.",
            if (share != null && share < 70 && v != null && (d.peakPowerRpm ?: 0.0) > (specs?.maxPowerRpm ?: 6000) * 0.85)
                "Well short of rated power even near peak rpm: check the air filter, for boost leaks on turbo engines, fuel pressure, and the Misfire counters. A clogged catalytic converter also chokes power." else null,
            listOfNotNull(v?.let { "Horsepower" to "${f(PowerMath.kwToHp(it))} hp / ${f(PowerMath.kwToPs(it))} PS" },
                d.peakPowerRpm?.let { "At" to "${f(it)} rpm" }, rated?.let { "Rated" to "${f(it)} kW" + (specs?.maxPowerRpm?.let { r -> " at $r rpm" } ?: "") }))
    }

    fun torque(a: AnalysisSnapshot, specs: VehicleSpecs?, peak: Boolean): MetricInsight {
        val d = a.derived
        val v = if (peak) d.peakTorqueNm else d.torqueNm
        val rated = specs?.maxTorqueNm
        val range = PidRange(0.0, max(250.0, (rated ?: v ?: 0.0) * 1.3), if (peak) rated?.times(0.8) else null, if (peak) rated?.times(1.15) else null,
            condition = rated?.let { "Rated ${f(it)} Nm between ${specs.effectiveTorqueLow}-${specs.effectiveTorqueHigh} rpm" } ?: "Pulling force at the crankshaft", judged = false)
        val estimate = d.powerSource?.startsWith("ECU") != true
        return MetricInsight(if (peak) "peakTorque" else "torqueNow", if (peak) "Peak torque" else "Torque now", v, MetricUnit.NM,
            if (v == null) Level.UNKNOWN else Level.INFO, range,
            when { v == null -> "No data"; peak && rated != null -> "${f(v / rated * 100)}% of rated"; else -> if (peak) "Best this session" else "Right now" },
            when {
                v == null -> "Torque needs the ECU's torque report (PIDs 62 + 63) or a fuel-flow source with the engine running."
                peak -> "The strongest twisting force seen was ${f(v)} Nm" + (rated?.let { " against a rated ${f(it)} Nm" } ?: "") + ". Torque is what you feel as shove when accelerating; turbo and diesel engines make most of it low in the rev range."
                else -> "The engine is turning the crankshaft with ${f(v)} Nm right now. It rises with throttle opening, not with speed."
            } + if (estimate && v != null) " Derived from estimated power ÷ engine speed, so approximate." else "",
            if (estimate) "Estimated power × 9549 ÷ rpm." else "Actual torque % (PID 62) × reference torque (PID 63)" + (if (a.stats[0x8E] != null) " minus friction torque (PID 8E)." else "."))
    }

    private fun lambdaRange(a: AnalysisSnapshot, scale: Double): Pair<PidRange, Boolean> {
        val commanded = a.derived.lambdaSource?.startsWith(com.autopilot.obd.analysis.LiveAnalyzer.COMMANDED) == true
        val judged = warm(a) && !isDiesel(a) && a.context.fuel != FuelKind.UNKNOWN && a.context.idling && !commanded
        return PidRange(0.6 * scale, 1.6 * scale, 0.97 * scale, 1.03 * scale, 0.9 * scale, 1.1 * scale,
            condition = if (judged) "Warm petrol at idle: held at stoichiometric (λ = 1)" else if (commanded) "Target set by the engine computer, not a measurement" else if (isDiesel(a)) "Diesels always run lean (λ 1.2-4)" else "Judged only at warm idle: enriches under load, lean on overrun", judged = judged) to judged
    }

    fun lambdaNow(a: AnalysisSnapshot): MetricInsight {
        val d = a.derived
        val v = d.lambda
        val (range, judged) = lambdaRange(a, 1.0)
        val level = if (v == null) Level.UNKNOWN else range.evaluate(v)
        val commanded = d.lambdaSource?.startsWith(com.autopilot.obd.analysis.LiveAnalyzer.COMMANDED) == true
        return MetricInsight("lambda", if (commanded) "Commanded λ" else "Measured λ", v, MetricUnit.RATIO, level, range,
            if (v == null) "Not reported" else if (!judged) when { v < 0.95 -> "Rich (normal under load)"; v > 1.05 -> "Lean / fuel cut"; else -> "Stoichiometric" } else verdictOf(level, normal = "On target", low = "Running rich", high = "Running lean"),
            when {
                v == null -> "This car has no wide-band oxygen sensor reported over OBD (PIDs 24-2B / 34-3B)."
                commanded -> "The engine computer is aiming for λ ${f(v, 2)}. This car has no wide-band sensor on OBD, so what really comes out of the engine is not known."
                isDiesel(a) -> "λ ${f(v, 2)}: diesels run with excess air all the time; λ falls toward 1.2 only at full load (smoke limit)."
                judged && level == Level.NORMAL -> "λ ${f(v, 2)} means the exhaust has exactly the oxygen expected from the chemically ideal mix. This is what the catalytic converter needs to clean all three pollutants."
                judged && v < 1 -> "λ ${f(v, 2)} at warm idle is rich: more fuel than the air can burn. Wastes fuel and overheats the catalyst."
                judged -> "λ ${f(v, 2)} at warm idle is lean: more air than expected, usually from a leak or weak fuel delivery."
                else -> "λ ${f(v, 2)} right now. Under hard acceleration the computer enriches to λ 0.8-0.9 to protect the engine; when coasting in gear fuel is cut and λ shoots up. Judged only at warm idle."
            },
            (d.lambdaSource ?: "Wide-band sensor") + ". λ = actual air-fuel ratio ÷ ideal ratio; 1.00 is ideal.",
            if (level.isWatch || level.isAlert) (if (v!! < 1) "Rich: check for leaking injectors, a stuck purge valve and the coolant temperature sensor." else "Lean: look for vacuum and exhaust leaks before the sensor, and check fuel pressure.") else null,
            listOfNotNull(a.stats[0x44]?.last?.let { "Commanded λ" to f(it, 3) }))
    }

    fun afr(a: AnalysisSnapshot): MetricInsight {
        val d = a.derived
        val v = d.afr
        val stoich = AfrMath.stoich(a.context.fuel, a.derived.ethanolPct)
        val (range, judged) = lambdaRange(a, stoich)
        val level = if (v == null) Level.UNKNOWN else range.evaluate(v)
        return MetricInsight("afr", "Air-fuel ratio", v, MetricUnit.AFR, level, range,
            if (v == null) "Not reported" else if (judged) verdictOf(level, normal = "Ideal mix", low = "Rich", high = "Lean") else "Reference",
            if (v == null) "Needs a wide-band oxygen sensor (PIDs 24-2B / 34-3B)." else
                "The engine is burning ${f(v, 1)} kg of air for every kg of fuel. The chemically ideal ratio for ${when (a.context.fuel) { FuelKind.DIESEL -> "diesel"; FuelKind.CNG -> "CNG"; FuelKind.LPG -> "LPG"; else -> "this petrol blend" }} is ${f(stoich, 1)}:1. " +
                    if (judged) "At warm idle it should sit right on that figure." else "Under load a petrol engine runs richer (12-13:1); on overrun fuel is cut and the ratio climbs very high.",
            (if (d.lambdaSource?.startsWith(com.autopilot.obd.analysis.LiveAnalyzer.COMMANDED) == true) "Target λ" else "Measured λ") + " × stoichiometric ratio (${f(stoich, 1)}:1" + (d.ethanolPct?.let { ", ${f(it)}% ethanol " + if (a.stats[0x52] != null) "from PID 52" else "assumed or set in My Car" } ?: "") + ").")
    }

    fun gear(a: AnalysisSnapshot, specs: VehicleSpecs?): MetricInsight {
        val d = a.derived
        val v = d.gear?.toDouble()
        val cvt = specs?.transmission == com.autopilot.obd.vehicle.specs.Transmission.CVT
        return MetricInsight("gear", "Gear", v, MetricUnit.COUNT, if (v == null) Level.UNKNOWN else Level.INFO, null,
            when { v != null -> d.gearSource ?: "Current gear"; cvt -> "CVT: no fixed gears"; else -> "Learning" },
            when {
                d.gearSource?.startsWith("Gearbox") == true -> "The gearbox reports gear ${d.gear}."
                v != null -> "In gear ${d.gear}. The app learns each gear from the fixed ratio between engine speed and road speed; ${d.gearRatios.size} gears learned so far. If 1st has never been used it is not counted, so numbers can be one low until it is."
                cvt -> "A CVT changes its ratio continuously, so there are no gears to detect."
                else -> "Drive steadily in a few different gears. Each gear has a fixed rpm-per-km/h ratio; after about 12 steady samples in a gear the app can name it. Clutch slipping and shifting are ignored."
            },
            d.gearSource ?: "Engine speed (PID 0C) ÷ road speed (PID 0D), clustered into gears.",
            facts = d.gearRatios.mapIndexed { i, r -> "Gear ${i + 1}" to "${f(r, 1)} rpm per km/h" }.take(8))
    }

    fun tripCost(a: AnalysisSnapshot, specs: VehicleSpecs?): MetricInsight {
        val d = a.derived
        val price = specs?.fuelPricePerUnit
        val v = if (price != null && d.fuelUsedL != null) d.fuelUsedL * price else null
        val perKm = if (v != null && d.fuelDistanceKm > 0.5) v / d.fuelDistanceKm else null
        return MetricInsight("tripCost", "Fuel cost", v, MetricUnit.MONEY, if (v == null) Level.UNKNOWN else Level.INFO, null,
            perKm?.let { "₹%.2f per km".format(Locale.US, it) } ?: if (price == null) "Set fuel price" else "This session",
            when {
                price == null -> "Enter your fuel price in My Car › Fuel price to see what this drive cost."
                d.fuelUsedL == null -> fuelMissing(a)
                else -> "This session burned ${f(d.fuelUsedL, 2)} ${unit(a)} at ₹${f(price, 2)} per ${if (unit(a) == "kg") "kg" else "litre"}, costing ₹${f(v)}" + (perKm?.let { ", or ₹%.2f per km.".format(Locale.US, it) } ?: ".")
            },
            "Fuel used × your fuel price (₹${f(price, 2)}/${unit(a)}). " + fuelMethod(a),
            facts = listOfNotNull(perKm?.let { "Per 100 km" to "₹${f(it * 100)}" }, d.fuelUsedL?.let { "Fuel used" to "${f(it, 2)} ${unit(a)}" }))
    }

    // ------------------------------------------------------------------ performance timers

    /** Rough 0-100 time from power-to-weight (kg per hp, driver aboard); typical road-test spread ±15%. */
    fun expectedZeroTo100(specs: VehicleSpecs?): Double? {
        val hp = specs?.maxPowerHp ?: return null
        val kg = specs.curbWeightKg ?: return null
        return 0.95 * (kg + 100) / hp + 0.8
    }

    fun timer(a: AnalysisSnapshot, specs: VehicleSpecs?, id: String): MetricInsight {
        val p = a.derived.performance
        val expected = expectedZeroTo100(specs)
        data class T(val title: String, val v: Double?, val unit: MetricUnit, val max: Double, val condition: String, val what: String, val exp: Double?)
        val t = when (id) {
            "0-60" -> T("0-60 km/h", p.zeroTo60, MetricUnit.TIMER, 15.0, "Under 4 s quick · 4-6 s average · over 6 s leisurely", "from standstill to 60 km/h", expected?.times(0.42))
            "0-100" -> T("0-100 km/h", p.zeroTo100, MetricUnit.TIMER, 25.0, "Under 8 s quick · 8-13 s average · over 13 s leisurely", "from standstill to 100 km/h", expected)
            "60-100" -> T("60-100 km/h", p.sixtyTo100, MetricUnit.TIMER, 20.0, "Overtaking: under 6 s quick · 6-10 s average", "from 60 to 100 km/h (overtaking pace)", expected?.times(0.6))
            "80-120" -> T("80-120 km/h", p.eightyTo120, MetricUnit.TIMER, 25.0, "Highway overtaking: under 7 s quick · 7-12 s average", "from 80 to 120 km/h (highway overtaking)", expected?.times(0.8))
            "100-0" -> T("100-0 km/h stop", p.brake100Distance, MetricUnit.METRES, 110.0, "Emergency stop ≈ 36-42 m on dry tarmac", "braking from 100 km/h to a standstill", null)
            "60-0" -> T("60-0 km/h stop", p.brake60Distance, MetricUnit.METRES, 45.0, "Emergency stop ≈ 13-16 m on dry tarmac", "braking from 60 km/h to a standstill", null)
            else -> T("Quarter mile", p.quarterMileS, MetricUnit.TIMER, 25.0, "402 m from standstill: under 15 s quick · 15-19 s average", "over 402 m from standstill", expected?.let { 10.3 + it * 0.67 })
        }
        val braking = id.endsWith("-0")
        val range = PidRange(0.0, t.max, null, null, condition = t.condition, judged = false)
        val v = t.v
        val fromKph = if (id == "100-0") 100.0 else 60.0
        val decelG = if (braking && v != null) (fromKph / 3.6).pow(2) / (2 * v) / 9.81 else null
        return MetricInsight("perf-$id", t.title, v, t.unit, if (v == null) Level.UNKNOWN else Level.INFO, range,
            when { v == null -> "No run yet"; braking -> "${f(decelG, 2)} g average"; t.exp != null -> if (v <= t.exp * 1.15) "Full-throttle pace" else "Relaxed run"; else -> "Best this session" },
            when {
                v == null && braking -> "Recorded automatically when the car stops firmly (average at least 0.36 g) all the way ${t.what.removePrefix("braking ")}. Gentle stops at lights are ignored."
                v == null -> "Recorded automatically for a continuous run ${t.what}. Lifting off the accelerator part-way (speed drops by 3 km/h) cancels the run. Only try this where it is safe and legal."
                braking -> "The best stop ${t.what} took ${f(v, 1)} m, an average deceleration of ${f(decelG, 2)} g. A full ABS emergency stop on a dry road takes about ${if (fromKph >= 100) "36-42" else "13-16"} m (0.9-1.1 g); everyday firm stops are longer, and that is expected. Distance doubles on wet roads and rises with worn tyres."
                else -> "The quickest run ${t.what} took ${f(v, 2)} s" + (if (id == "quarter") p.quarterMileTrapKph?.let { ", crossing the line at ${f(it)} km/h." } ?: "." else ".") +
                    (t.exp?.let { " For this car's power-to-weight, a full-throttle run takes about ${f(it, 1)} s; a gentler run is naturally slower, so this is not a fault on its own." } ?: " Enter power and kerb weight in My Car for an expected time.")
            },
            if (braking) "Road speed (PID 0D) integrated from the moment speed falls below ${f(fromKph)} km/h until the car stops. Reported speed updates a few times a second, so distances are ±2 m."
            else "Road speed (PID 0D) with each threshold crossing interpolated between samples. The ECU's speed lags the wheels slightly and has 1 km/h steps, so times are ±0.2 s; best clean run kept.",
            facts = listOfNotNull(t.exp?.let { "Expected (full throttle)" to "${f(it, 1)} s" }, decelG?.let { "Average deceleration" to "${f(it, 2)} g" }, "Clean 0-100 runs" to "${p.runs}"))
    }

    // ------------------------------------------------------------------ vehicle totals

    fun odometer(a: AnalysisSnapshot): MetricInsight {
        val v = a.stats[0xA6]?.last
        return MetricInsight("odometer", "Odometer", v, MetricUnit.DISTANCE, if (v == null) Level.UNKNOWN else Level.INFO, null,
            if (v == null) "Not reported" else "Total distance",
            if (v == null) "This car does not report its odometer over OBD (PID A6 is only required on 2019+ US cars; many others leave it out)."
            else "The engine computer has recorded ${f(v)} km in total. Compare with the dashboard odometer: a big difference can mean the instrument cluster was replaced or tampered with.",
            "PID A6, kept by the engine computer in 0.1 km steps.", pid = 0xA6)
    }
}

/** The key boxes of each Analysis section, used to summarise that section in plain language. */
object SectionInsights {
    private fun pid(a: AnalysisSnapshot, pid: Int, title: String, unit: MetricUnit): MetricInsight? =
        a.stats[pid]?.takeIf { it.count > 0 }?.let { MetricKnowledge.pidNow(a, pid, title, unit) }

    /** [page] follows the Analysis tab order: 1 engine, 2 fuel, 3 charging, 4 driving, 5 emissions. */
    fun of(page: Int, a: AnalysisSnapshot, specs: VehicleSpecs?): List<MetricInsight> = with(MetricKnowledge) {
        val d = a.derived
        when (page) {
            1 -> listOfNotNull(
                idleRpm(a, specs), idleStability(a), idleLoad(a), idleMap(a),
                pid(a, 0x05, "Coolant", MetricUnit.TEMP), warmup(a).takeIf { d.warmupSeconds != null }, peakCoolant(a),
                pid(a, 0x5C, "Oil temperature", MetricUnit.TEMP), pid(a, 0x0F, "Intake air", MetricUnit.TEMP),
                maxRpm(a, specs), highRpmTime(a), avgLoad(a),
                powerNow(a, specs).takeIf { d.powerKw != null }, peakPower(a, specs).takeIf { d.peakPowerKw != null }, torque(a, specs, peak = true).takeIf { d.peakTorqueNm != null },
                pid(a, PidRegistry.channel(0x67, 1), "Coolant sensor 2", MetricUnit.TEMP), pid(a, PidRegistry.channel(0x68, 1), "Intake air 2", MetricUnit.TEMP),
                pid(a, 0x77, "Charge-air temp", MetricUnit.TEMP), pid(a, PidRegistry.channel(0x75, 1), "Compressor outlet", MetricUnit.TEMP), pid(a, PidRegistry.channel(0x75, 2), "Turbine inlet", MetricUnit.TEMP),
                pid(a, PidRegistry.channel(0x70, 1), "Boost (absolute)", MetricUnit.KPA), pid(a, 0x74, "Turbo speed", MetricUnit.RPM),
            )
            2 -> listOfNotNull(
                fuelRate(a, specs), avgEconomy(a, specs), co2(a), tripCost(a, specs).takeIf { specs?.fuelPricePerUnit != null && d.fuelUsedL != null }, lambdaNow(a).takeIf { d.lambda != null }, afr(a).takeIf { d.afr != null }, pid(a, 0x2F, "Fuel level", MetricUnit.PERCENT),
                fuelTrim(a, "Idle trim B1", d.trimIdleB1, idle = true), fuelTrim(a, "Cruise trim B1", d.trimLoadB1, idle = false),
                d.trimIdleB2?.let { fuelTrim(a, "Idle trim B2", it, idle = true) }, d.trimLoadB2?.let { fuelTrim(a, "Cruise trim B2", it, idle = false) },
            )
            3 -> if (a.stats[0x42] == null) emptyList() else listOfNotNull(
                pid(a, 0x42, "Voltage now", MetricUnit.VOLT), chargingAvg(a), restingV(a), crankingMin(a),
            )
            4 -> listOfNotNull(idleShare(a), harshEvents(a, braking = false), harshEvents(a, braking = true), peakG(a, braking = false), peakG(a, braking = true), avgSpeed(a),
                gear(a, specs).takeIf { d.gear != null },
                *listOf("0-60", "0-100", "60-100", "80-120", "100-0", "60-0", "quarter").map { id -> timer(a, specs, id) }.filter { it.value != null }.toTypedArray())
            5 -> listOfNotNull(
                o2Upstream(a).takeIf { d.o2UpstreamSpanV != null }, o2Downstream(a).takeIf { d.o2DownstreamSpanV != null },
                catalystPeak(a).takeIf { a.stats[0x3C] != null }, milDistance(a).takeIf { a.stats[0x21] != null },
                pid(a, 0x44, "Commanded λ", MetricUnit.RATIO),
                pid(a, 0x3E, "Catalyst B1 sensor 2", MetricUnit.TEMP), pid(a, 0x78, "Exhaust gas temp", MetricUnit.TEMP), pid(a, PidRegistry.channel(0x83, 1), "NOx after SCR", MetricUnit.PPM),
                pid(a, 0x7A, "DPF pressure drop", MetricUnit.KPA), pid(a, PidRegistry.channel(0x69, 2), "EGR error", MetricUnit.SIGNED_PERCENT),
                pid(a, 0x85, "AdBlue level", MetricUnit.PERCENT), pid(a, PidRegistry.channel(0x9B, 1), "DEF concentration", MetricUnit.PERCENT),
            )
            else -> emptyList()
        }
    }

    /** One-sentence context for a section: what state the data was taken in. */
    fun lead(page: Int, a: AnalysisSnapshot): String {
        val d = a.derived
        fun dur(ms: Long): String { val s = ms / 1000; return if (s >= 3600) "${s / 3600}h ${(s % 3600) / 60}m" else if (s >= 60) "${s / 60} min" else "${s}s" }
        return when (page) {
            1 -> "${a.context.label.replaceFirstChar { it.uppercase() }}. Engine running for ${dur(d.runTimeMs)}, of which ${dur(d.idleMs)} at idle."
            2 -> if (d.fuelRateSource == null) (if (a.context.fuel == FuelKind.UNKNOWN) "Set the fuel type in My Car to see fuel figures." else "This car does not give enough data to work out fuel use.") else
                (if ("ECU" in d.fuelRateSource) "Fuel measured by the car (" else "Fuel calculated from ") + d.fuelRateSource + (if ("ECU" in d.fuelRateSource) ")" else "") + ", over %.1f km.".format(java.util.Locale.US, d.fuelDistanceKm)
            3 -> if (a.stats[0x42] == null) "This car does not report module voltage (PID 42)." else
                if (a.context.engineRunning) "Engine running, so the alternator should be charging." else "Engine off, so the battery is resting."
            4 -> "%.1f km in %s of driving, plus %s standing still.".format(java.util.Locale.US, d.distanceKm, dur(d.movingMs), dur(d.idleMs))
            5 -> if (a.context.warm) "Engine warm: oxygen sensors and catalyst are being judged." else "Engine not yet warm: most emissions checks wait for 75 °C coolant."
            else -> ""
        }
    }
}
