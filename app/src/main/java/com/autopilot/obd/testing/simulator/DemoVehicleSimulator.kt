package com.autopilot.obd.testing.simulator

import com.autopilot.obd.core.common.AdapterInfo
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.communication.adapter.ObdAdapter
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Simulation profiles. Each one drives a physically plausible engine model, so the same dashboards,
 * decoders and DTC pipeline used for a real car are exercised end to end.
 */
enum class DemoScenario(
    val label: String,
    val description: String,
    val fuelType: String,
    val vin: String,
) {
    PETROL_NORMAL(
        "Petrol · normal operation",
        "Warm 2.0 L petrol engine, city and motorway driving, everything healthy.",
        "Petrol",
        "WDB2110061A000001",
    ),
    DIESEL_NORMAL(
        "Diesel · normal operation",
        "Warm 2.0 L common-rail diesel with DPF, normal soot loading and EGR activity.",
        "Diesel",
        "WVWZZZ3CZJE000002",
    ),
    PETROL_OVERHEAT(
        "Petrol · high coolant temperature",
        "Warm petrol engine with a failing thermostat and a climbing coolant temperature.",
        "Petrol",
        "JTDBE30K000000003",
    ),
    PETROL_LOW_VOLTAGE(
        "Petrol · low voltage",
        "Charging system failure: module voltage drifts below 12 V, with a P0562 stored.",
        "Petrol",
        "1FAFP34N000000004",
    ),
    PETROL_HIGH_FUEL_TRIMS(
        "Petrol · high fuel trims",
        "Vacuum leak after the MAF: Bank 1 long-term trim climbs while STFT chases it.",
        "Petrol",
        "KMHDU46D000000005",
    ),
    PETROL_MISFIRE(
        "Petrol · misfire",
        "Cylinder 3 misfire with P0303 stored and a flashing-MIL-like roughness pattern.",
        "Petrol",
        "AUXGZ14K000000006",
    ),
    PETROL_ROUGH_IDLE(
        "Petrol · rough idle",
        "Carboned throttle body: unstable idle RPM with P0507 pending.",
        "Petrol",
        "SB1KZ76E000000007",
    ),
    PETROL_HIGH_RPM(
        "Petrol · high RPM",
        "Sustained high-revving drive: elevated load, MAF and timing advance.",
        "Petrol",
        "WF0AXXGC000000008",
    ),
}

/**
 * A deterministic-ish vehicle simulator.
 *
 * Values evolve with elapsed time (not random noise): the driver input follows a smooth 90-second
 * loop of idle, acceleration, cruise and deceleration, and every sensor is derived from the same
 * engine state so the data set is internally consistent (RPM, load, MAF and fuel rate all agree).
 *
 * Nothing here is used for real vehicles; the dashboard labels all demo data clearly.
 */
class DemoVehicleSimulator(
    val scenario: DemoScenario,
    private val seed: Long = scenario.ordinal.toLong() * 7919L + 17L,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val random = Random(seed)
    private val startMs = clock()
    private var lastSpeed = 0.0
    private var lastSpeedT = -1.0
    private var distanceKm = 12.4
    private var fuelLitres = 41.0
    private var engineRuntimeBase = 640.0
    private var milMinutes = 0.0

    /**
     * Mirrors what a real ECU does on Service 04: stored and pending codes are erased and readiness
     * is reset, but permanent codes survive until the ECU itself verifies the fault is gone.
     */
    private var codesCleared = false

    // What the test on the screen asked for, see DemoDriver.
    private var lastAsk: DemoDriver.Ask? = null
    private var askedT = 0.0
    private var cooledDown = false
    private var startedT: Double? = null

    private val odometerStart = when (scenario) {
        DemoScenario.DIESEL_NORMAL -> 88_120.0
        DemoScenario.PETROL_HIGH_RPM -> 143_990.0
        else -> 61_480.0 + scenario.ordinal * 1_234.0
    }

    private val minRpm: Double = when (scenario) {
        DemoScenario.PETROL_HIGH_RPM -> 2_600.0
        DemoScenario.DIESEL_NORMAL -> 700.0
        else -> 720.0
    }

    /** Engine state derived once per sample and shared by every PID. */
    data class EngineState(
        val rpm: Double,
        val speedKph: Double,
        val loadPercent: Double,
        val throttlePercent: Double,
        val coolantC: Double,
        val intakeC: Double,
        val ambientC: Double,
        val mafGps: Double,
        val mapKpa: Double,
        val stft1: Double,
        val ltft1: Double,
        val stft2: Double,
        val ltft2: Double,
        val fuelRateLph: Double,
        val moduleVoltage: Double,
        val timingAdvance: Double,
        val o2B1S1: Double,
        val o2B1S2: Double,
        val o2B2S1: Double,
        val fuelLevelPercent: Double,
        val engineRuntimeS: Double,
        val oilTempC: Double,
        val catalystC: Double,
        val baroKpa: Double,
        val railPressureKpa: Double,
        val dpfC: Double,
        val ethanolPercent: Double,
        val misfireActive: Boolean,
        val fuelCut: Boolean,
        val pedalPercent: Double,
    )

    fun state(): EngineState {
        val t = (clock() - startMs) / 1000.0
        // 90 s driving loop: 0-8 s idle, 8-22 accelerate, 22-62 cruise, 62-76 slow down, then stand still.
        val phase = t % 90.0
        val ask = DemoDriver.ask
        if (ask != lastAsk) {
            askedT = t
            if (ask == DemoDriver.Ask.ENGINE_OFF) { cooledDown = true; startedT = null }
            else if (cooledDown && startedT == null && ask != DemoDriver.Ask.PEDAL) startedT = t
            lastAsk = ask
        }
        val parked = ask != null
        val engineOff = ask == DemoDriver.Ask.ENGINE_OFF || ask == DemoDriver.Ask.PEDAL
        val cranking = ask == DemoDriver.Ask.START && startedT?.let { t - it < 1.5 } == true
        val drive = if (parked) 0.0 else driveFactor(phase)

        val idleRoughness = if (scenario == DemoScenario.PETROL_ROUGH_IDLE) 1.0 else if (scenario == DemoScenario.PETROL_MISFIRE) 0.45 else 0.0
        val baseRpm = minRpm + drive * if (scenario == DemoScenario.PETROL_HIGH_RPM) 4_200.0 else if (scenario == DemoScenario.DIESEL_NORMAL) 1_300.0 else 1_800.0
        val rpmNoise = sin(t * 7.3) * 18.0 + sin(t * 17.1) * 9.0 + if (idleRoughness > 0) sin(t * 23.0) * 90.0 * idleRoughness else 0.0
        val rpm = when {
            engineOff -> 0.0
            cranking -> 220.0
            ask == DemoDriver.Ask.HOLD -> 2_500.0 + rpmNoise
            else -> (baseRpm + rpmNoise).coerceAtLeast(minRpm - 60.0)
        }

        // Speed integrates the drive factor with a realistic lag.
        val targetSpeed = drive * if (scenario == DemoScenario.PETROL_HIGH_RPM) 118.0 else 92.0
        // Time-based lag (18% of the gap per second), so the poll rate does not change how fast the car accelerates.
        val dtS = if (lastSpeedT < 0) 1.0 else (t - lastSpeedT).coerceIn(0.0, 5.0)
        lastSpeedT = t
        val rate = if (targetSpeed < lastSpeed) 0.45 else 0.198 // brakes follow faster than the engine pulls
        lastSpeed += (targetSpeed - lastSpeed) * (1.0 - kotlin.math.exp(-rate * dtS))
        if (parked || (drive == 0.0 && lastSpeed < 3.0)) lastSpeed = 0.0 // standing still
        val speed = lastSpeed.coerceAtLeast(0.0)
        distanceKm += speed / 3600.0 * dtS

        // Fuel follows the work done: rolling + air resistance + acceleration of a 1,150 kg car at the engine's gross efficiency, plus friction that grows with rpm.
        val diesel = scenario == DemoScenario.DIESEL_NORMAL
        val v = speed / 3.6
        val accel = (targetSpeed - speed) * rate / 3.6
        val wheelKw = (135.0 + 0.40 * v * v + 1_200.0 * accel) * v / 1000.0
        // Coasting in gear with the pedal up: a real ECU shuts the injectors and reports open loop.
        val fuelCut = wheelKw < -0.5 && rpm > 1_300
        val fuelGps = if (fuelCut) 0.0 else (wheelKw.coerceAtLeast(0.0) / 0.9 / if (diesel) 0.45 * 42.6 else 0.38 * 43.0) + rpm / 800.0 * if (diesel) 0.10 else 0.15
        val turning = rpm.coerceAtLeast(50.0) // a stopped engine would divide by zero below
        val fullAirGps = turning / 120.0 * 2.0 * 1.16 * 0.88

        // Thermal model: warms up towards a target, overheat scenario keeps climbing.
        val targetCoolant = when (scenario) {
            DemoScenario.PETROL_OVERHEAT -> 108.0 + sin(t / 11.0) * 3.0
            DemoScenario.DIESEL_NORMAL -> 89.0
            else -> 91.0
        }
        val ambient = 18.0 + sin(t / 240.0) * 3.0
        val warmup = min(1.0, (t + 25.0) / 60.0)
        val fluctuation = sin(t / 13.0) * 1.6 + sin(t * 0.7) * 0.6
        val coolant = if (cooledDown) {
            // Warms up in 40 seconds instead of ten minutes, because nobody waits that long for a demo.
            val end = if (scenario == DemoScenario.PETROL_OVERHEAT) 113.0 else targetCoolant
            ambient + 1.0 + (end - ambient) * (startedT?.let { ((t - it) / 40.0).coerceIn(0.0, 1.0) } ?: 0.0)
        } else if (scenario == DemoScenario.PETROL_OVERHEAT) {
            // Climbs from ~95 towards the target as time passes.
            95.0 + min(t / 8.0, 15.0) + sin(t / 5.0) * 2.0
        } else {
            (22.0 + (targetCoolant - 22.0) * warmup + fluctuation).coerceIn(18.0, 118.0)
        }

        val intake = coolant * 0.35 + ambient * 0.65 + drive * 4.0 + sin(t / 9.0) * 1.2
        val oil = coolant + 6.0 + drive * 8.0

        // Petrol engines meter air to the fuel; diesels take all they can and add boost under load.
        val maf = if (diesel) fullAirGps * (1.0 + (fuelGps / 3.0).coerceAtMost(0.9)) else (fuelGps * 14.4).coerceIn(fullAirGps * 0.12, fullAirGps)
        val map = (maf / 28.97 * 8.314 * (intake + 273.15) / (turning / 120.0 * 2.0 * 0.88) + sin(t * 3.1) * 0.8).coerceIn(20.0, if (diesel) 220.0 else 101.0)
        val load = (if (diesel) 12.0 + fuelGps * 22.0 else maf / fullAirGps * 100.0).coerceIn(8.0, 96.0)
        val throttle = (if (fuelCut) 12.0 else 12.0 + (load - 25.0).coerceAtLeast(0.0) * 0.8 + sin(t * 1.7) * 0.4).coerceIn(1.0, 90.0)

        val baseLtft = when (scenario) {
            DemoScenario.PETROL_HIGH_FUEL_TRIMS -> 18.5 + sin(t / 30.0) * 3.0
            DemoScenario.PETROL_MISFIRE -> 6.0
            DemoScenario.DIESEL_NORMAL -> 1.5
            else -> 2.0 + sin(t / 45.0) * 1.2
        }
        val stftNoise = sin(t * 1.9) * 3.2 + sin(t * 0.6) * 1.5
        val stft1 = (-baseLtft * 1.4 + stftNoise + drive * -1.8).coerceIn(-25.0, 24.0)
        val ltft1 = (baseLtft + sin(t / 60.0) * 0.8).coerceIn(-25.0, 25.0)
        val stft2 = (stft1 * 0.82 + sin(t * 1.3) * 2.0).coerceIn(-25.0, 24.0)
        val ltft2 = (ltft1 * 0.9).coerceIn(-25.0, 25.0)

        val fuelRate = 3.6 * fuelGps / if (diesel) 0.832 else 0.745 // g/s -> L/h

        val weak = scenario == DemoScenario.PETROL_LOW_VOLTAGE
        val voltage = if (engineOff) (if (weak) 11.9 else 12.65) else if (cranking) (if (weak) 9.1 else 10.9) else when (scenario) {
            DemoScenario.PETROL_LOW_VOLTAGE -> (11.2 - min(t / 90.0, 0.9) + sin(t / 4.0) * 0.08).coerceIn(9.8, 12.2)
            else -> 13.9 + sin(t / 21.0) * 0.09 + if (drive > 0.2) 0.05 else -0.12
        }
        val timing = if (scenario == DemoScenario.DIESEL_NORMAL) 4.0 + drive * 6.5 else 8.0 + drive * 18.0 + sin(t * 2.0) * 1.5

        val o2Switch = ((t * (1.6 + drive * 2.4)) % (2 * PI))
        val o2Stoich = 0.47 + 0.4 * sin(o2Switch)
        val o2Upstream = when {
            scenario == DemoScenario.PETROL_HIGH_FUEL_TRIMS -> 0.22 + 0.06 * sin(o2Switch)
            scenario == DemoScenario.PETROL_MISFIRE -> 0.75 + 0.18 * sin(o2Switch * 0.5)
            scenario == DemoScenario.DIESEL_NORMAL -> 0.68
            else -> o2Stoich
        }
        val catalystTemp = when (scenario) {
            DemoScenario.PETROL_MISFIRE -> 880.0 + sin(t / 7.0) * 45.0
            DemoScenario.DIESEL_NORMAL -> 310.0 + drive * 90.0
            else -> 610.0 + drive * 150.0 + sin(t / 17.0) * 22.0
        }

        fuelLitres = (fuelLitres - fuelRate / 3600.0 * dtS).coerceAtLeast(6.0)
        val fuelLevel = (fuelLitres / 60.0 * 100.0).coerceIn(4.0, 100.0)
        engineRuntimeBase += dtS

        val baro = 101.3 + sin(t / 300.0) * 0.6
        val railPressure = when (scenario) {
            DemoScenario.DIESEL_NORMAL -> 46_000.0 + drive * 72_000.0
            else -> 4_200.0 + drive * 6_800.0
        }
        val dpf = if (scenario == DemoScenario.DIESEL_NORMAL) 290.0 + drive * 260.0 + sin(t / 40.0) * 30.0 else 180.0

        val misfire = scenario == DemoScenario.PETROL_MISFIRE && (phase in 8.0..20.0 || phase in 58.0..70.0)

        return EngineState(
            rpm = rpm,
            speedKph = speed,
            loadPercent = load,
            throttlePercent = throttle,
            coolantC = coolant,
            intakeC = intake,
            ambientC = ambient,
            mafGps = maf,
            mapKpa = map,
            stft1 = stft1,
            ltft1 = ltft1,
            stft2 = stft2,
            ltft2 = ltft2,
            fuelRateLph = fuelRate,
            fuelCut = fuelCut,
            // The whole way down in 5 seconds, and up again.
            pedalPercent = if (ask == DemoDriver.Ask.PEDAL) 100.0 * (1.0 - abs((t - askedT) % 10.0 - 5.0) / 5.0) else ((throttle - 12.5) * 1.2).coerceIn(0.0, 100.0),
            moduleVoltage = voltage,
            timingAdvance = timing,
            o2B1S1 = o2Upstream,
            o2B1S2 = 0.62 + 0.05 * sin(t / 3.0),
            o2B2S1 = (o2Upstream * 0.97 + 0.03).coerceIn(0.0, 1.275),
            fuelLevelPercent = fuelLevel,
            engineRuntimeS = engineRuntimeBase,
            oilTempC = oil,
            catalystC = catalystTemp,
            baroKpa = baro,
            railPressureKpa = railPressure,
            dpfC = dpf,
            ethanolPercent = if (scenario == DemoScenario.PETROL_NORMAL) 9.8 else 0.0,
            misfireActive = misfire,
        )
    }

    private fun driveFactor(phase: Double): Double = when {
        phase < 8.0 -> 0.0
        phase < 22.0 -> smoothStep((phase - 8.0) / 14.0)
        phase < 62.0 -> 1.0 - 0.18 * sin((phase - 22.0) / 40.0 * PI)
        phase < 76.0 -> 1.0 - smoothStep((phase - 62.0) / 14.0)
        else -> 0.0
    }

    private fun smoothStep(x: Double): Double {
        val c = x.coerceIn(0.0, 1.0)
        return c * c * (3 - 2 * c)
    }

    /** PID support set: mirrors what these demo vehicles actually expose. */
    fun supportedPids(): Set<Int> {
        val diesel = scenario == DemoScenario.DIESEL_NORMAL
        val base = mutableSetOf(
            0x01, 0x03, 0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11,
            0x1C, 0x1F, 0x21, 0x2F, 0x31, 0x42, 0x43, 0x45, 0x46, 0x4C, 0x4D, 0x4E, 0x51, 0x5C, 0x5E,
        )
        if (diesel) {
            base += setOf(0x22, 0x23, 0x33, 0x5D, 0x61, 0x62, 0x63, 0x7C, 0x69, 0x6D, 0x70, 0x71, 0x74, 0x75, 0x77, 0x78, 0x7A, 0x7F, 0x85, 0x9D, 0xA6, 0x8E)
        } else {
            base += setOf(0x08, 0x09, 0x0A, 0x14, 0x15, 0x18, 0x33, 0x3C, 0x44, 0x49, 0x4A, 0x52, 0x5B, 0x61, 0x62, 0x63, 0x24, 0x3E, 0x67, 0x68, 0xA4, 0xA6)
        }
        if (scenario == DemoScenario.PETROL_NORMAL) base += 0x5B
        return base
    }

    /** Raw-mode 01 payload for a PID, in the same shape a real ECU returns. */
    fun pidBytes(pid: Int): IntArray? {
        val s = state()
        fun a16(value: Double): IntArray {
            val scaled = (value * 4).toInt().coerceIn(0, 0xFFFF)
            return intArrayOf((scaled shr 8) and 0xFF, scaled and 0xFF)
        }
        fun pct(value: Double): IntArray = intArrayOf((value * 255.0 / 100.0).toInt().coerceIn(0, 255))
        fun temp(value: Double): IntArray = intArrayOf((value + 40).toInt().coerceIn(0, 255))
        fun word(value: Int): IntArray = intArrayOf((value shr 8) and 0xFF, value and 0xFF)
        fun dword(value: Long): IntArray = intArrayOf(((value shr 24) and 0xFF).toInt(), ((value shr 16) and 0xFF).toInt(), ((value shr 8) and 0xFF).toInt(), (value and 0xFF).toInt())

        return when (pid) {
            0x01 -> readinessBytes()
            0x03 -> if (s.fuelCut) intArrayOf(0x04, 0x04) else intArrayOf(0x02, 0x02) // open loop on overrun, else closed loop
            0x04 -> pct(s.loadPercent)
            0x05 -> temp(s.coolantC)
            0x06 -> intArrayOf(((s.stft1 * 128.0 / 100.0) + 128).toInt().coerceIn(0, 255))
            0x07 -> intArrayOf(((s.ltft1 * 128.0 / 100.0) + 128).toInt().coerceIn(0, 255))
            0x08 -> intArrayOf(((s.stft2 * 128.0 / 100.0) + 128).toInt().coerceIn(0, 255))
            0x09 -> intArrayOf(((s.ltft2 * 128.0 / 100.0) + 128).toInt().coerceIn(0, 255))
            0x0A -> intArrayOf((s.mapKpa / 3.0).toInt().coerceIn(0, 255))
            0x0B -> intArrayOf(s.mapKpa.toInt().coerceIn(0, 255))
            0x0C -> a16(s.rpm)
            0x0D -> intArrayOf(s.speedKph.toInt().coerceIn(0, 255))
            0x0E -> intArrayOf(((s.timingAdvance + 64.0) * 2.0).toInt().coerceIn(0, 255))
            0x0F -> temp(s.intakeC)
            0x10 -> word((s.mafGps * 100).toInt().coerceIn(0, 65_535))
            0x11 -> pct(s.throttlePercent)
            0x14 -> intArrayOf((s.o2B1S1 * 200).toInt().coerceIn(0, 255))
            0x15 -> intArrayOf((s.o2B1S2 * 200).toInt().coerceIn(0, 255))
            0x18 -> intArrayOf((s.o2B2S1 * 200).toInt().coerceIn(0, 255))
            0x1C -> intArrayOf(if (scenario == DemoScenario.DIESEL_NORMAL) 0x06 else 0x06)
            0x1F -> word(s.engineRuntimeS.toInt() % 65_535)
            0x21 -> word(if (milOn()) 42 else 0)
            0x22 -> word((s.railPressureKpa / 0.079).toInt().coerceIn(0, 65_535))
            0x23 -> word((s.railPressureKpa / 10.0).toInt().coerceIn(0, 65_535))
            0x2F -> pct(s.fuelLevelPercent)
            0x31 -> word((odometerStart * 0.01).toInt() % 65_535)
            0x33 -> intArrayOf(s.baroKpa.toInt().coerceIn(0, 255))
            0x3C -> word(((s.catalystC + 40.0) * 10).toInt().coerceIn(0, 65_535))
            0x42 -> word((s.moduleVoltage * 1000).toInt().coerceIn(0, 65_535))
            0x43 -> word((s.loadPercent * 255.0 / 100.0).toInt().coerceIn(0, 65_535))
            0x44 -> word((1.0 * 32768).toInt())
            0x45 -> pct(s.throttlePercent * 0.97)
            0x46 -> temp(s.ambientC)
            0x49 -> pct(s.pedalPercent) // pedal: 0 when released
            0x4A -> pct(s.throttlePercent * 0.94)
            0x4C -> pct(s.throttlePercent)
            0x4D -> word(milMinutes.toInt() % 65_535)
            0x4E -> word((s.engineRuntimeS / 3.0).toInt() % 65_535)
            0x51 -> intArrayOf(if (scenario == DemoScenario.DIESEL_NORMAL) 0x04 else 0x01)
            0x52 -> pct(s.ethanolPercent)
            0x5B -> pct(if (scenario == DemoScenario.DIESEL_NORMAL) 0.0 else 64.0)
            0x5C -> temp(s.oilTempC)
            0x5D -> word(((s.timingAdvance + 210.0) * 128).toInt().coerceIn(0, 65_535))
            0x5E -> word((s.fuelRateLph * 20).toInt().coerceIn(0, 65_535))
            0x61 -> intArrayOf((s.loadPercent + 125).toInt().coerceIn(0, 255))
            0x62 -> intArrayOf((s.loadPercent * 0.92 + 125).toInt().coerceIn(0, 255))
            0x63 -> word(320)
            0x7C -> intArrayOf(0x03) + word(((s.dpfC + 40.0) * 10).toInt()) + word(((s.dpfC + 20.0) * 10).toInt()) + word(0) + word(0)
            // ---- extended PIDs (J1979 0x24-0xA6), shaped like real ECU replies
            0x24 -> { val lambda = 1.0 - (s.o2B1S1 - 0.45) * 0.05; word((lambda * 32768).toInt()) + word((s.o2B1S1 * 8192).toInt()) }
            0x3E -> word(((s.catalystC - 70 + 40.0) * 10).toInt().coerceIn(0, 65_535))
            0x67 -> intArrayOf(0x03, (s.coolantC + 40).toInt(), (s.coolantC - 3 + 40).toInt().coerceIn(0, 255))
            0x68 -> intArrayOf(0x03, (s.intakeC + 40).toInt(), (s.ambientC + 2 + 40).toInt().coerceIn(0, 255))
            0x69 -> { val cmd = if (s.loadPercent < 50) 35.0 - s.loadPercent * 0.5 else 0.0; val act = cmd + sin(s.engineRuntimeS) * 2.5
                intArrayOf(0x07, (cmd * 2.55).toInt().coerceIn(0, 255), (act * 2.55).toInt().coerceIn(0, 255), ((act - cmd) * 1.28 + 128).toInt().coerceIn(0, 255)) }
            0x6D -> word((s.railPressureKpa / 10).toInt().coerceIn(0, 65_535)) .let { intArrayOf(0x07) + it + word((s.railPressureKpa * 0.985 / 10).toInt().coerceIn(0, 65_535)) + intArrayOf((s.intakeC + 15 + 40).toInt()) }
            0x70 -> { val target = s.baroKpa + s.loadPercent * 1.1; intArrayOf(0x03) + word((target / 0.03125).toInt()) + word(((target - 3) / 0.03125).toInt()) + intArrayOf(0, 0, 0, 0, 0) }
            0x71 -> intArrayOf(0x03, (70 - s.loadPercent * 0.5).let { (it * 2.55).toInt() }, (69 - s.loadPercent * 0.5).let { (it * 2.55).toInt() }, 0, 0)
            0x74 -> intArrayOf(0x01) + word(((25_000 + s.loadPercent * 1_300) / 10).toInt()) + word(0)
            0x75 -> { val inlet = s.intakeC; val out = inlet + s.loadPercent * 1.1 + 10; val turb = s.dpfC + 60
                intArrayOf(0x0F, (inlet + 40).toInt(), (out + 40).toInt().coerceIn(0, 255)) + word(((turb + 40) * 10).toInt()) + word(((s.dpfC + 40) * 10).toInt()) }
            0x77 -> intArrayOf(0x01, (s.intakeC + 8 + 40).toInt().coerceIn(0, 255), 0)
            0x78 -> intArrayOf(0x03) + word(((s.dpfC + 50 + 40) * 10).toInt()) + word(((s.dpfC + 40) * 10).toInt()) + word(0) + word(0)
            0x7A -> { val dp = 0.8 + s.loadPercent * 0.06; intArrayOf(0x07) + word((dp / 0.01).toInt()) + word(((s.baroKpa + dp + 4) / 0.01).toInt()) + word(((s.baroKpa + 4) / 0.01).toInt()) }
            0x7F -> { val run = 4_312L * 3600 + s.engineRuntimeS.toLong(); val idle = 1_206L * 3600
                intArrayOf(0x03) + dword(run) + dword(idle) + dword(0) }
            0x85 -> intArrayOf(0x04, 0, 0, 0, 0, (62 * 2.55).toInt(), 0, 0, 0, 0)
            0x8E -> intArrayOf(125 + 6)
            0x9D -> word((s.fuelRateLph * 832 / 3600 / 0.02).toInt().coerceIn(0, 65_535)) + word((s.fuelRateLph * 832 / 3600 / 0.02).toInt().coerceIn(0, 65_535))
            0xA4 -> { val g = when { s.speedKph < 3 -> 0; s.speedKph < 18 -> 1; s.speedKph < 32 -> 2; s.speedKph < 50 -> 3; s.speedKph < 70 -> 4; else -> 5 }
                val ratio = listOf(0.0, 3.55, 1.95, 1.28, 0.97, 0.78)[g]; intArrayOf(0x03, g shl 4) + word((ratio * 1000).toInt()) }
            0xA6 -> dword((odometerStart * 10).toLong())
            else -> null
        }
    }

    fun milOn(): Boolean = !codesCleared && scenario in setOf(
        DemoScenario.PETROL_OVERHEAT,
        DemoScenario.PETROL_LOW_VOLTAGE,
        DemoScenario.PETROL_HIGH_FUEL_TRIMS,
        DemoScenario.PETROL_MISFIRE,
    )

    /** An ECU counts confirmed codes only, so this always agrees with Service 03. */
    fun dtcCount(): Int = storedCodes().size

    fun storedCodes(): List<String> = if (codesCleared) emptyList() else when (scenario) {
        DemoScenario.PETROL_OVERHEAT -> listOf("P0128")
        DemoScenario.PETROL_LOW_VOLTAGE -> listOf("P0562")
        DemoScenario.PETROL_HIGH_FUEL_TRIMS -> listOf("P0171")
        DemoScenario.PETROL_MISFIRE -> listOf("P0303")
        DemoScenario.PETROL_ROUGH_IDLE -> emptyList()
        else -> emptyList()
    }

    fun pendingCodes(): List<String> = if (codesCleared) emptyList() else when (scenario) {
        DemoScenario.PETROL_HIGH_FUEL_TRIMS -> listOf("P0174")
        DemoScenario.PETROL_ROUGH_IDLE -> listOf("P0507")
        DemoScenario.PETROL_MISFIRE -> listOf("P0300")
        else -> emptyList()
    }

    /** True once Service 04 has been accepted by this simulated ECU. */
    fun onClearRequested() {
        codesCleared = true
    }

    /** Service 06 results: MID -> list of (TID, UASID, value, min, max), as raw J1979 integers. */
    fun monitorTests(): Map<Int, List<IntArray>> {
        val misfire = scenario == DemoScenario.PETROL_MISFIRE
        val out = linkedMapOf<Int, List<IntArray>>()
        out[0x01] = listOf(
            intArrayOf(0x01, 0x0A, 3689, 2459, 4918),
            intArrayOf(0x05, 0x10, if (misfire) 131 else 72, 0, 160),
        )
        out[0x21] = listOf(intArrayOf(0x80, 0x24, if (misfire) 560 else 210, 0, 640))
        if (scenario != DemoScenario.DIESEL_NORMAL) {
            out[0x39] = listOf(intArrayOf(0x80, 0x29, 120, 0, 400))
            val perCyl = (1..4).map { c -> if (misfire && c == 3) intArrayOf(84, 31) else intArrayOf(if (c == 2) 1 else 0, 0) }
            out[0xA1] = listOf(intArrayOf(0x0B, 0x24, perCyl.sumOf { it[1] }, 0, 65535), intArrayOf(0x0C, 0x24, perCyl.sumOf { it[0] }, 0, 65535))
            perCyl.forEachIndexed { i, v ->
                out[0xA2 + i] = listOf(intArrayOf(0x0B, 0x24, v[1], 0, 65535), intArrayOf(0x0C, 0x24, v[0], 0, 65535))
            }
        }
        return out
    }

    fun permanentCodes(): List<String> = when (scenario) {
        DemoScenario.PETROL_MISFIRE -> listOf("P0303")
        else -> emptyList()
    }

    fun readinessBytes(): IntArray {
        // SAE J1979 layout. B: bits 0-2 supported, bit 3 ignition type, bits 4-6 incomplete.
        // C: supported non-continuous monitors. D: incomplete flags for the same monitors.
        val spark = scenario != DemoScenario.DIESEL_NORMAL
        val supported = if (spark) 0xE5 else 0xE9 // petrol: cat/EVAP/O2/heater/EGR; diesel: NMHC/boost/gas/PM/EGR
        val b = (if (spark) 0x07 else 0x0F) or (if (codesCleared) 0x70 else 0x00)
        val incomplete = if (codesCleared) {
            supported
        } else {
            if (spark) 0x04 else 0x40 // EVAP incomplete on petrol; PM filter incomplete on diesel
        }
        return intArrayOf(if (milOn()) 0x80 or dtcCount() else dtcCount(), b, supported, incomplete)
    }

    /** Empty (code 0000) unless a confirmed code stored a snapshot, as on a real ECU. */
    fun freezeFrame(): Map<Int, IntArray> = if (storedCodes().isEmpty()) mapOf(0x02 to intArrayOf(0, 0)) else mapOf(
        0x02 to storedCodes().first().let { intArrayOf(it.substring(1, 3).toInt(16), it.substring(3, 5).toInt(16)) },
        0x04 to intArrayOf((state().loadPercent * 255 / 100).toInt().coerceIn(0, 255)),
        0x05 to intArrayOf((state().coolantC + 40).toInt().coerceIn(0, 255)),
        0x0B to intArrayOf(state().mapKpa.toInt().coerceIn(0, 255)),
        0x0C to intArrayOf(0x0F, 0xA0),
        0x0D to intArrayOf(0x00),
        0x0F to intArrayOf((state().intakeC + 40).toInt().coerceIn(0, 255)),
        0x10 to intArrayOf(0x01, 0x2C),
        0x11 to intArrayOf(0x12),
        0x42 to intArrayOf(0x36, 0x6E),
    )

    val adapterInfo: AdapterInfo = AdapterInfo(
        name = "CarReadout Simulator (${scenario.label})",
        firmware = "DEMO-ELM327 v1.5",
        deviceIdentifier = "demo://${scenario.name.lowercase()}",
        transport = "Demo mode",
        voltage = 13.9,
        notes = listOf("Simulated data. No vehicle is connected."),
    )
}

/**
 * Adapter implementation backed by [DemoVehicleSimulator].
 *
 * It answers AT and OBD requests with realistic text so the same Elm327Client, parser, decoders and
 * repositories are used as for hardware. This is what makes demo mode a genuine end-to-end test of
 * the stack rather than a parallel fake UI.
 */
class DemoObdAdapter(
    val simulator: DemoVehicleSimulator,
) : ObdAdapter {
    override val id: String = "demo://${simulator.scenario.name.lowercase()}"
    override val displayName: String = "Demo vehicle (${simulator.scenario.label})"
    override val modeLabel: String = "Demo mode"
    override var isOpen: Boolean = false
        private set
    override var endpointDescription: String = "simulated ELM327"

    private val _state = MutableStateFlow(ConnectionState.DISCONNECTED)
    private var initialisedAt: Long = 0L
    private var echoEnabled: Boolean = true

    override fun connectionState(): StateFlow<ConnectionState> = _state.asStateFlow()

    override suspend fun connect() {
        _state.value = ConnectionState.CONNECTING
        delay(250)
        isOpen = true
        initialisedAt = System.currentTimeMillis()
        echoEnabled = true
        _state.value = ConnectionState.CONNECTED
    }

    override suspend fun disconnect() {
        isOpen = false
        _state.value = ConnectionState.DISCONNECTED
    }

    override suspend fun getAdapterInfo(): AdapterInfo = simulator.adapterInfo

    override suspend fun sendCommand(command: String): String {
        if (!isOpen) throw IllegalStateException("Demo adapter not connected")
        val cmd = command.trim().uppercase().replace(" ", "")

        // An ELM327 echoes every command until ATE0 is accepted. This matters: an echoed line is
        // hex-looking text, so a simulator that always echoes would have its echo parsed as data.
        fun reply(body: String): String = if (echoEnabled) "$cmd\r$body\r>" else "$body\r>"

        return when {
            cmd == "ATZ" -> {
                echoEnabled = true
                reply("ELM327 v1.5 (DEMO)")
            }
            cmd == "ATE0" -> {
                echoEnabled = false
                reply("OK")
            }
            cmd == "ATE1" -> {
                echoEnabled = true
                reply("OK")
            }
            cmd == "ATI" -> reply("ELM327 v1.5 (DEMO)")
            cmd == "ATL0" || cmd == "ATS0" || cmd == "ATH0" ||
                cmd == "ATH1" || cmd == "ATSP0" || cmd == "ATSP6" -> reply("OK")
            cmd == "ATDP" -> reply(
                if (simulator.scenario == DemoScenario.DIESEL_NORMAL) "ISO 15765-4 (CAN 11/500) - DEMO"
                else "ISO 15765-4 (CAN 11/500) - DEMO",
            )
            cmd == "ATDPN" -> reply("A6")
            cmd == "ATRV" -> reply("%.1fV".format(simulator.state().moduleVoltage))
            cmd == "AT@1" -> reply("CarReadout Simulator")
            cmd == "03" -> reply(dtcResponse(0x43, simulator.storedCodes()))
            cmd == "07" -> reply(dtcResponse(0x47, simulator.pendingCodes()))
            cmd == "0A" -> reply(dtcResponse(0x4A, simulator.permanentCodes()))
            cmd == "04" -> {
                simulator.onClearRequested()
                reply("44")
            }
            // Support bitmaps must be answered before the generic 01xx decoder: PID 00/20/40/60 are
            // not data PIDs, and answering them as "NO DATA" breaks discovery and the handshake.
            cmd in setOf("0100", "0120", "0140", "0160", "0180", "01A0", "01C0", "01E0") -> reply(supportBitmap(cmd))
            cmd.startsWith("01") && cmd.length == 4 -> {
                val pid = cmd.substring(2).toIntOrNull(16)
                if (pid == null) reply("?")
                else {
                    val bytes = simulator.pidBytes(pid)
                    if (bytes == null) reply("NO DATA")
                    else reply("41%02X%s".format(pid, bytes.joinToString("") { "%02X".format(it) }))
                }
            }
            cmd.startsWith("06") && cmd.length == 4 -> reply(mode06(cmd.substring(2).toInt(16)))
            cmd.startsWith("09") -> when (cmd) {
                "0902" -> reply("490201" + simulator.scenario.vin.map { "%02X".format(it.code) }.joinToString(""))
                "0904" -> reply("490401" + "DEMO-CAL-0001".padEnd(16, '\u0000').map { "%02X".format(it.code) }.joinToString(""))
                "090A" -> reply("490A01" + "ECM\u0000-EngineControl".padEnd(20, '\u0000').map { "%02X".format(it.code) }.joinToString(""))
                else -> reply("NO DATA")
            }
            cmd.startsWith("02") -> {
                val pid = cmd.substring(2, 4).toIntOrNull(16)
                val value = pid?.let { simulator.freezeFrame()[it] }
                if (pid == null || value == null) reply("NO DATA")
                else reply("42%02X00".format(pid) + value.joinToString("") { "%02X".format(it) })
            }
            else -> reply("?")
        }
    }

    private fun dtcResponse(service: Int, codes: List<String>): String {
        if (codes.isEmpty()) return "%02X00".format(service)
        val header = "%02X%02X".format(service, codes.size)
        val body = codes.joinToString("") { code ->
            val system = when (code[0]) {
                'P' -> 0
                'C' -> 1
                'B' -> 2
                else -> 3
            }
            val type = code[1].digitToIntOrNull() ?: 0
            val a = (system shl 6) or (type shl 4) or (code[2].digitToIntOrNull(16) ?: 0)
            val b = code.substring(3, 5).toIntOrNull(16) ?: 0
            "%02X%02X".format(a, b)
        }
        return header + body
    }

    private fun mode06(mid: Int): String {
        val tests = simulator.monitorTests()
        if (mid % 0x20 == 0) {
            val bytes = IntArray(4)
            for (bit in 0 until 32) {
                val id = mid + bit + 1
                val present = if (bit == 31) tests.keys.any { it > mid + 32 } else id in tests
                if (present) bytes[bit / 8] = bytes[bit / 8] or (0x80 shr (bit % 8))
            }
            if (mid > 0 && bytes.all { it == 0 }) return "NO DATA"
            return "46%02X".format(mid) + bytes.joinToString("") { "%02X".format(it) }
        }
        val records = tests[mid] ?: return "NO DATA"
        return "46" + records.joinToString("") { r ->
            fun w(v: Int) = "%04X".format(v and 0xFFFF)
            "%02X%02X%02X".format(mid, r[0], r[1]) + w(r[2]) + w(r[3]) + w(r[4])
        }
    }

    private fun supportBitmap(command: String): String {
        val base = command.substring(2).toIntOrNull(16) ?: 0
        val supported = simulator.supportedPids()
        val bytes = IntArray(4)
        for (bit in 0 until 32) {
            val pid = base + bit + 1
            val present = if (bit == 31) {
                // Bit 31 advertises that the next 32-PID range is populated. It must be set whenever
                // any supported PID lives in that range, otherwise discovery stops early and PIDs
                // such as 0x42 (module voltage) are never polled.
                supported.any { it > base + 32 }
            } else {
                pid in supported
            }
            if (present) {
                val byteIndex = bit / 8
                val bitInByte = 7 - (bit % 8)
                bytes[byteIndex] = bytes[byteIndex] or (1 shl bitInByte)
            }
        }
        return "41%02X%s".format(base, bytes.joinToString("") { "%02X".format(it) })
    }
}
