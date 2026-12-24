package com.autopilot.obd.inspection

import com.autopilot.obd.analysis.FindingSeverity
import com.autopilot.obd.analysis.FuelKind
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.obd.services.ObdSessionController
import com.autopilot.obd.testing.simulator.DemoDriver
import com.autopilot.obd.ui.i18n.tr
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** The parts of the engine test, in order. */
enum class EngineStage(val label: String) { OFF("Engine off"), START("Start"), WARM_UP("Warm up"), MEASURE("Measure") }

/** What the person sees while a test runs. */
data class LiveNow(val rpm: Double? = null, val coolantC: Double? = null, val volts: Double? = null, val trimPct: Double? = null)

/**
 * What one engine test measured, from the cold engine to a warm idle. Raw values, so a report can be written in any
 * language later. Null means that this part was not reached, or that the car does not report it (see the no... flags).
 */
data class EngineRun(
    val coldC: Double? = null,
    val airC: Double? = null,
    val restV: Double? = null,
    val crankV: Double? = null,
    /** The engine was started, but no dip in voltage was seen. The adapter was too slow, so this is not a good result. */
    val crankMissed: Boolean = false,
    val chargeV: Double? = null,
    val chargePeakV: Double? = null,
    val startC: Double? = null,
    val maxC: Double? = null,
    val warmed: Boolean = false,
    val runS: Int = 0,
    val idleRpm: Double? = null,
    val idleSd: Double? = null,
    val trimPct: Double? = null,
    val misfireWorst: Int? = null,
    val misfireCylinder: Int? = null,
    val warnings: List<String> = emptyList(),
    val warningsBad: Boolean = false,
    val noVolts: Boolean = false,
    val noCoolant: Boolean = false,
    val noTrims: Boolean = false,
    val noMisfires: Boolean = false,
) {
    val started: Boolean get() = runS > 0
}

/**
 * Measures the connected car while a person does one thing at a time. The used-car check and the new vehicle check
 * both use it. Nothing is judged here, and nothing is ever written to the car.
 */
class LiveTests(
    private val session: ObdSessionController,
    /** The demo car does what a test asks. Off only to prove that a test refuses the wrong moment. */
    private val demoHelps: Boolean = true,
) {
    /** Ends a test. The message says why, in the language of the app. */
    class Stop(message: String) : Exception(message)

    private val busy = AtomicBoolean(false)

    /** One test at a time may use the car, whichever check started it. Every success needs one [release]. */
    fun claim(): Boolean = busy.compareAndSet(false, true)
    fun release() { DemoDriver.ask = null; busy.set(false) }

    private fun connected() = session.connectionState.value == ConnectionState.CONNECTED
    private fun sameCar(car: Long?) = connected() && session.session.value.vehicle?.id == car
    private val helped: Boolean get() = demoHelps && session.session.value.isDemo

    private fun check(car: Long?) { if (!sameCar(car)) throw Stop(tr("The connection was lost, so the test stopped.")) }

    /** Current value, or null when it is missing or old. Stops the test when the car is gone or was swapped. */
    private fun now(pid: Int, car: Long?): Double? {
        check(car)
        return session.readings.value[pid]?.takeIf { it.status.isUsable && System.currentTimeMillis() - it.timestampMs < 3_000 }?.value
    }

    /** Some cars never send their sensor list. Then the test simply tries. */
    private fun offers(pid: Int): Boolean = session.session.value.supportedPids.let { it.isEmpty() || pid in it }

    private suspend fun ask(what: DemoDriver.Ask, settleMs: Long = 3_500) {
        if (!helped) return
        DemoDriver.ask = what
        delay(settleMs) // until no reading from before is left
    }

    private fun f(v: Double?, pattern: String) = v?.let { pattern.format(Locale.US, it) } ?: "–"

    // ------------------------------------------------------------------ accelerator

    /** The pedal, engine off. */
    suspend fun pedal(show: (String, Float) -> Unit): GuidedTests.PedalValues {
        val car = session.session.value.vehicle?.id
        val fuel = session.analysis.value.context.fuel
        if (fuel == FuelKind.HYBRID || fuel == FuelKind.ELECTRIC) throw Stop(tr("Not for hybrid or electric cars: with the ignition on they could drive off."))
        val pid = listOf(0x49, 0x11).firstOrNull(::offers) ?: return GuidedTests.PedalValues(false, 0, 0.0, 0.0, 0)
        ask(DemoDriver.Ask.PEDAL)
        val points = mutableListOf<GuidedTests.Point>()
        val began = System.currentTimeMillis()
        while (true) {
            val rpm = now(0x0C, car)
            val t = System.currentTimeMillis() - began
            if (rpm != null && rpm > 0) throw Stop(tr("The engine is running. Switch it off, leave the ignition on, and start this test again."))
            if (rpm == null && t > 4_000) throw Stop(tr("The engine speed could not be read, so the app cannot tell that the engine is off."))
            if (t >= GuidedTests.PEDAL_MS) break
            if (rpm != null) session.readNow(listOf(pid))[pid]?.let { points += GuidedTests.Point(t, it) }
            show(tr("Press slowly to the floor, then let go slowly. Now: %s").format(f(points.lastOrNull()?.v, "%.0f%%")), t.toFloat() / GuidedTests.PEDAL_MS)
            delay(40)
        }
        return GuidedTests.values(points, pid == 0x49)
    }

    // ------------------------------------------------------------------ catalyst and oxygen sensors

    suspend fun sensors(show: (String, Float) -> Unit): GuidedTests.SensorValues {
        val car = session.session.value.vehicle?.id
        if (!offers(0x15)) return GuidedTests.values(emptyList(), emptyList())
        val pids = listOf(0x14, 0x15).filter(::offers)
        ask(DemoDriver.Ask.HOLD)
        val a = mutableListOf<GuidedTests.Point>()
        val b = mutableListOf<GuidedTests.Point>()
        val began = System.currentTimeMillis()
        var steadySince: Long? = null
        var measured = 0L
        var last = began
        while (measured < GuidedTests.SENSOR_MS) {
            val t = System.currentTimeMillis()
            if (t - began > 240_000) throw Stop(tr("The engine speed was not held steady long enough. Try again."))
            parkedAndWarm(car)
            val rpm = now(0x0C, car)
            val ok = rpm != null && rpm in GuidedTests.HOLD_RPM
            // A change of engine speed upsets both sensors, so each new start waits first.
            if (!ok) steadySince = null else if (steadySince == null) steadySince = t
            val settled = steadySince?.let { t - it >= (if (a.isEmpty() && b.isEmpty()) GuidedTests.SENSOR_SETTLE_MS else 3_000L) } == true
            if (settled) {
                val v = session.readNow(pids)
                v[0x14]?.let { a += GuidedTests.Point(t, it) }
                v[0x15]?.let { b += GuidedTests.Point(t, it) }
                measured += System.currentTimeMillis() - last
            }
            last = System.currentTimeMillis()
            show(tr(if (ok) "Good, hold it there. Now: %s" else "Hold about 2,500 rpm. Now: %s").format(f(rpm, "%,.0f rpm")), measured.toFloat() / GuidedTests.SENSOR_MS)
            delay(30)
        }
        return GuidedTests.values(a, b)
    }

    // ------------------------------------------------------------------ fuel correction at idle

    /** Average correction in percent at warm idle, or null when the car does not report it. */
    suspend fun trim(show: (String, Float) -> Unit): Double? {
        val car = session.session.value.vehicle?.id
        if (!offers(0x06) || !offers(0x07)) return null
        ask(DemoDriver.Ask.IDLE)
        val values = mutableListOf<Double>()
        val began = System.currentTimeMillis()
        val total = GuidedTests.TRIM_SETTLE_MS + GuidedTests.TRIM_MS
        while (true) {
            val t = System.currentTimeMillis() - began
            if (t >= total) break
            parkedAndWarm(car)
            val rpm = now(0x0C, car)
            if (rpm != null && rpm > 1_300) throw Stop(tr("Leave the engine idling without touching the accelerator, then start again."))
            if (t >= GuidedTests.TRIM_SETTLE_MS) {
                val v = session.readNow(listOf(0x06, 0x07))
                val short = v[0x06]
                val long = v[0x07]
                if (short != null && long != null) values += short + long
            }
            show(tr(if (t < GuidedTests.TRIM_SETTLE_MS) "Waiting for the engine to settle…" else "Measuring. Leave it idling."), t.toFloat() / total)
            delay(300)
        }
        if (values.size < 20) throw Stop(tr("Too few readings arrived. Try again."))
        if (values.all { it == 0.0 }) throw Stop(tr("The engine is not correcting its fuel right now, so there is nothing to compare. Try again when it is fully warm."))
        return values.average()
    }

    private fun parkedAndWarm(car: Long?) {
        if ((now(0x0D, car) ?: 0.0) > 2) throw Stop(tr("The car is moving. This test is only for a parked car."))
        if (now(0x0C, car)?.let { it < 300 } == true) throw Stop(tr("Start the engine first."))
        val coolant = session.readings.value[0x05]?.takeIf { it.status.isUsable }?.value
        if (coolant != null && coolant < 70) throw Stop(tr("The engine is at %s. Let it warm up to at least 70 °C first.").format(f(coolant, "%.0f °C")))
    }

    // ------------------------------------------------------------------ the engine, from cold to warm

    /**
     * Follows one start of the engine: battery at rest, the dip while starting, warming up, then a steady warm idle.
     * With the engine already running, the first two parts stay empty. When the test ends early, what was measured
     * until then is returned with the reason.
     */
    suspend fun engine(diesel: Boolean, finishNow: () -> Boolean, show: (EngineStage, String, Float, LiveNow) -> Unit): Pair<EngineRun, String?> {
        val car = session.session.value.vehicle?.id
        check(car)
        val w = EngineWork(car, diesel, finishNow, show)
        ask(DemoDriver.Ask.ENGINE_OFF)
        val beganAt = System.currentTimeMillis()
        var why: String? = null
        try {
            w.beforeStart()
            w.idle()
        } catch (s: Stop) {
            if (!w.measuredAnything) throw s
            why = s.message
        }
        if (w.run.started && sameCar(car)) w.finish(beganAt)
        return w.run to why
    }

    private inner class EngineWork(private val car: Long?, private val diesel: Boolean, private val finishNow: () -> Boolean, private val show: (EngineStage, String, Float, LiveNow) -> Unit) {
        var run = EngineRun(noVolts = !offers(0x42), noCoolant = !offers(0x05), noTrims = diesel || !offers(0x06) || !offers(0x07))
            private set
        val measuredAnything: Boolean get() = run.coldC != null || run.restV != null || run.started
        private val trimPids = if (run.noTrims) emptyList() else listOf(0x06, 0x07, 0x08, 0x09).filter(::offers)

        private suspend fun read(vararg pids: Int): Map<Int, Double> = session.readNow(pids.filter(::offers))

        suspend fun beforeStart() {
            val began = System.currentTimeMillis()
            // Right after a run the battery still shows its charge from the alternator, which looks better than it is.
            val ranBefore = !helped && session.analysis.value.derived.runTimeMs > 0
            val rest = mutableListOf<Double>()
            var silent = 0
            var off = false
            while (true) {
                check(car)
                val t = System.currentTimeMillis() - began
                val v = read(0x0C, 0x42, 0x05, 0x0F, 0x46)
                val rpm = v[0x0C]
                if (rpm != null && rpm > 0) { if (t < REST_MS) rest.clear(); break }
                if (rpm == null) { if (++silent > 8 && t > 6_000) throw Stop(tr("The car does not answer. Switch the ignition on, leave the engine off, and start this test again.")) }
                else if (t > 2_000) v[0x42]?.let(rest::add)
                val air = listOfNotNull(v[0x0F], v[0x46]).minOrNull()
                if (rpm != null && v[0x05] != null && air != null && run.coldC == null) run = run.copy(coldC = v[0x05], airC = air)
                show(EngineStage.OFF, tr("Leave the engine off. Measuring the battery and the temperature."), t.toFloat() / REST_MS * 0.1f, LiveNow(rpm, v[0x05], v[0x42]))
                if (t >= REST_MS && rpm != null) { off = true; break }
                delay(100)
            }
            if (rest.size >= 3 && !ranBefore) run = run.copy(restV = rest.average())
            if (off) waitForStart(if (rest.isEmpty()) null else rest.average())
        }

        /** The dip lasts about a second. So only two values are read here, as fast as the adapter can. */
        private suspend fun waitForStart(atRest: Double?) {
            val began = System.currentTimeMillis()
            ask(DemoDriver.Ask.START, 0)
            var lowest = atRest ?: 0.0
            var runningAt: Long? = null
            var gone: Long? = null
            while (true) {
                val t = System.currentTimeMillis()
                // Some cars restart their computer while starting, so a short silence is normal here.
                if (sameCar(car)) gone = null else if (gone == null) gone = t else if (t - gone > 25_000) check(car)
                val v = if (gone == null) read(0x42, 0x0C) else emptyMap()
                v[0x42]?.takeIf { it > 5 }?.let { lowest = min(lowest, it) }
                if ((v[0x0C] ?: 0.0) > 300 && runningAt == null) runningAt = t
                if (runningAt != null && t - runningAt > 2_000) break
                if (runningAt == null && t - began > 120_000) throw Stop(tr("The engine was not started within two minutes, so the test ended."))
                show(EngineStage.START, tr("Now start the engine. Do not touch the accelerator."), 0.12f, LiveNow(v[0x0C], null, v[0x42]))
                delay(if (gone == null) 20 else 500)
            }
            // Every starter motor pulls the voltage down. Without a dip the moment was missed, and that is no result.
            if (atRest == null) return
            run = if (atRest - lowest >= 0.4) run.copy(crankV = lowest) else run.copy(crankMissed = !run.noVolts)
        }

        suspend fun idle() {
            val began = System.currentTimeMillis()
            var last = began
            var warmMs = 0L
            var stoppedAt: Long? = null
            var volts = 0.0
            var voltsN = 0
            val rpms = mutableListOf<GuidedTests.Point>()
            // Each side of a V engine is averaged by itself, or a lean and a rich side would look normal together.
            val trims = listOf(mutableListOf<Double>(), mutableListOf())
            val warmAt = if (diesel) 75.0 else 80.0
            while (true) {
                check(car)
                val v = read(0x0C, 0x0D, 0x05, 0x42, *trimPids.toIntArray())
                val at = System.currentTimeMillis()
                val t = at - began
                val rpm = v[0x0C]
                if (rpm == null || rpm < 300) {
                    if (stoppedAt == null) stoppedAt = at
                    if (at - stoppedAt > 5_000) throw Stop(tr(if (rpm == null) "The car stopped answering, so the test ended." else "The engine stopped, so the test ended. If nobody switched it off, tell the dealer."))
                    delay(200)
                    last = at
                    continue
                }
                stoppedAt = null
                if ((v[0x0D] ?: 0.0) > 2) throw Stop(tr("The car is moving. This test is only for a parked car."))
                val c = v[0x05]
                if (c != null) run = run.copy(startC = run.startC ?: c, maxC = max(run.maxC ?: c, c))
                // The alternator needs a moment after the start.
                if (t > 20_000) v[0x42]?.let { volts += it; voltsN++; run = run.copy(chargeV = volts / voltsN, chargePeakV = max(run.chargePeakV ?: it, it)) }
                val trim = listOf(0x06 to 0x07, 0x08 to 0x09).map { (s, l) -> v[s]?.let { a -> v[l]?.let { b -> a + b } } }
                val quiet = rpm < 1_300
                val warm = if (run.noCoolant) t > 180_000 else (c ?: 0.0) >= warmAt
                if (warm && quiet) {
                    warmMs += min(at - last, 2_000)
                    rpms += GuidedTests.Point(at, rpm)
                    trim.forEachIndexed { i, x -> x?.let(trims[i]::add) }
                }
                last = at
                run = run.copy(
                    runS = max(1, (t / 1000).toInt()), warmed = run.warmed || (warm && warmMs >= WARM_MS / 2),
                    idleRpm = if (rpms.isEmpty()) null else rpms.map { it.v }.average(), idleSd = unevenness(rpms),
                    // All zeros mean that the engine is not correcting yet. That is no measurement.
                    trimPct = trims.filter { n -> n.size >= 20 && n.any { it != 0.0 } }.map { it.average() }.maxByOrNull { abs(it) },
                )
                val live = LiveNow(rpm, c, v[0x42], trim.filterNotNull().maxByOrNull { abs(it) })
                if (c != null && c > 115) throw Stop(tr("The engine is too hot. Switch it off now."))
                if (warmMs >= WARM_MS || finishNow() || t > 25 * 60_000) return
                when {
                    !quiet && warm -> show(EngineStage.MEASURE, tr("Leave the accelerator alone. The engine must idle by itself."), progress(warmMs), live)
                    warm -> show(EngineStage.MEASURE, tr("Warm. Leave it idling, less than a minute to go."), progress(warmMs), live)
                    else -> {
                        val from = run.startC ?: 20.0
                        val done = if (c == null) t / 180_000f else ((c - from) / (warmAt - from).coerceAtLeast(1.0)).toFloat()
                        show(EngineStage.WARM_UP, tr("Leave it idling until it is warm. This can take 10 minutes."), 0.15f + 0.6f * done.coerceIn(0f, 1f), live)
                    }
                }
                delay(150)
            }
        }

        private fun progress(warmMs: Long) = 0.75f + 0.25f * warmMs / WARM_MS

        /** Misfire counters and the app's own warnings, once the engine has run. */
        suspend fun finish(beganAt: Long) {
            val a = session.analysis.value
            val hits = CarChecks.raisedSince(a, beganAt)
            run = run.copy(warnings = hits.map { it.title }.distinct(), warningsBad = hits.any { it.severity == FindingSeverity.ATTENTION })
            if (diesel || !run.warmed) { run = run.copy(noMisfires = diesel); return }
            show(EngineStage.MEASURE, tr("Reading the misfire counters…"), 0.99f, LiveNow())
            // No answer at all is not the same as "not offered".
            val report = session.readMonitorTests() ?: return
            val worst = CarChecks.misfireCounts(report).maxByOrNull { it.second }
            run = if (worst == null) run.copy(noMisfires = true) else run.copy(misfireWorst = worst.second, misfireCylinder = worst.first)
        }
    }

    // ------------------------------------------------------------------ test drive

    /** Feeds [t] until it is cancelled. During a short drop, or with another car, nothing is counted. */
    suspend fun watch(t: TestDrive, car: Long?, changed: () -> Unit): Unit = coroutineScope {
        val supported = session.session.value.supportedPids
        val pressure = listOf(0x6D, 0x70, 0x69, 0x2C, 0x2D).filter { it in supported }.let { if (0x69 in it) it - setOf(0x2C, 0x2D) else it }
        fun fresh(pid: Int, now: Long, maxAge: Long) = session.readings.value[pid]?.takeIf { it.status.isUsable && now - it.timestampMs < maxAge }?.value
        // Once a second, both values from the same moment. A separate loop, so a slow answer never delays the rest.
        if (pressure.isNotEmpty()) launch {
            while (true) {
                if (sameCar(car)) {
                    val v = session.readNow(pressure)
                    val now = System.currentTimeMillis()
                    t.pressures(v, fresh(0x04, now, 2_000), fresh(0x0C, now, 2_000))
                }
                delay(1_000)
            }
        }
        while (true) {
            val now = System.currentTimeMillis()
            if (sameCar(car)) {
                fun v(pid: Int) = fresh(pid, now, 3_000)
                t.sample(now, session.analysis.value.derived.distanceKm, v(0x0D), v(0x0C), v(0x05), v(0x04))
                changed()
            }
            delay(250)
        }
    }

    companion object {
        /** Engine off, before the start. */
        const val REST_MS = 9_000L
        /** Warm idle that is measured. */
        const val WARM_MS = 45_000L

        /**
         * How much the engine speed swings, in rpm. Taken from pieces of 15 seconds, because a fan or compressor that
         * switches on moves the idle once, and that is not rough running.
         */
        internal fun unevenness(p: List<GuidedTests.Point>): Double? {
            if (p.isEmpty()) return null
            val parts = p.groupBy { (it.t - p.first().t) / 15_000 }.values.filter { it.size >= 8 }.map { part ->
                val mean = part.map { it.v }.average()
                sqrt(part.sumOf { (it.v - mean) * (it.v - mean) } / part.size)
            }.sorted()
            return if (parts.isEmpty()) null else parts[parts.size / 2]
        }
    }
}
