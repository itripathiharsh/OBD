package com.autopilot.obd.newvehicle

import com.autopilot.obd.analysis.AnalysisSnapshot
import com.autopilot.obd.analysis.DerivedMetrics
import com.autopilot.obd.analysis.FindingSeverity
import com.autopilot.obd.diagnostics.dtc.CodeRead
import com.autopilot.obd.diagnostics.dtc.DtcScan
import com.autopilot.obd.inspection.CarChecks
import com.autopilot.obd.inspection.CarData
import com.autopilot.obd.inspection.Check
import com.autopilot.obd.inspection.CheckStatus
import com.autopilot.obd.inspection.EngineRun
import com.autopilot.obd.inspection.GuidedTests
import com.autopilot.obd.inspection.TestDrive
import com.autopilot.obd.ui.i18n.tr
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** The tests in which the app measures and the buyer only follows the instructions, in the order in which they make sense. */
enum class NewTest(val key: String, val zone: Zone, val title: String, val intro: String, val fuels: Set<NewFuel>) {
    PEDAL("pedal", Zone.SCAN, "Accelerator sensor",
        "Engine still off, ignition on. Press the accelerator slowly all the way down and let it up again, about 5 seconds each way. Do it twice.", NewFuel.OWN_START),
    ENGINE("engine", Zone.SCAN, "Engine test, from cold to warm",
        "Park in open air: neutral or P, handbrake on, everything switched off. Begin with the engine off and the ignition on. The app measures the battery, the start, the warm-up and the idle.", NewFuel.OWN_START),
    SENSORS("o2", Zone.SCAN, "Catalyst and oxygen sensors",
        "Warm engine, car parked, neutral or P, handbrake on, in open air. Hold about 2,500 rpm steadily for half a minute. Someone must sit at the wheel.", setOf(NewFuel.PETROL, NewFuel.CNG)),
    PETROL("gas", Zone.SCAN, "Petrol and gas compared",
        "Warm engine, parked and idling. Measure one minute on petrol, change the fuel, and measure one minute on gas. A large difference points to the gas kit.", setOf(NewFuel.CNG)),
    GAS("gas", Zone.SCAN, "Petrol and gas compared", "", setOf(NewFuel.CNG)),
    DRIVE("drive", Zone.DRIVE, "Measured drive",
        "The app watches the temperature, warnings and pressures while you drive, and scans again at the end. Drive normally: no full acceleration in a new car. The driver must not use the phone.", NewFuel.entries.toSet()),
}

/** What the measured drive saw. Null pressures mean that this car does not report them. */
data class DriveRun(
    val km: Double, val topKph: Double, val maxC: Double?, val staysCold: Boolean, val enough: Boolean,
    val warnings: List<String>, val warningsBad: Boolean,
    /** False when the scan after the drive did not work. Then an empty list says nothing. */
    val scanned: Boolean, val newCodes: List<String>, val comparedBefore: Boolean,
    val manual: Boolean?, val slips: Int, val loadSeen: Boolean,
    val rail: Follow?, val boost: Follow?, val egr: Follow?,
) {
    data class Follow(val worst: Double, val samples: Int)
}

fun TestDrive.run(a: AnalysisSnapshot, after: DtcScan?, supported: Set<Int>): DriveRun {
    val hits = CarChecks.raisedSince(a, startedAtMs)
    fun f(x: TestDrive.Follow, has: Boolean) = if (has) DriveRun.Follow(x.worst, x.samples) else null
    return DriveRun(
        distanceKm, maxSpeedKph, maxCoolantC, a.activeFindings.any { it.id == "thermostat" }, enough,
        hits.map { it.title }.distinct(), hits.any { it.severity == FindingSeverity.ATTENTION },
        after?.storedRead == CodeRead.OK, after?.let { s -> (s.stored + s.pending).map { it.code }.distinct() - codesBefore.orEmpty() }.orEmpty(), codesBefore != null,
        manual, slips, loadSeen, f(rail, 0x6D in supported), f(boost, 0x70 in supported), f(egr, TestDrive.hasEgr(supported)),
    )
}

/** Everything the tests measured on one new vehicle. Raw values, so the words follow the language of the app. */
data class TestValues(
    val atMs: Long = 0,
    val engine: EngineRun? = null,
    val pedal: GuidedTests.PedalValues? = null,
    val sensors: GuidedTests.SensorValues? = null,
    val petrolTrim: Double? = null,
    val gasTrim: Double? = null,
    /** The car does not report its fuel corrections. */
    val noTrims: Boolean = false,
    val drive: DriveRun? = null,
    /** Manual gearbox. Clutch slip is measured only there. */
    val manual: Boolean? = null,
) {
    fun done(t: NewTest): Boolean = when (t) {
        NewTest.PEDAL -> pedal != null
        NewTest.ENGINE -> engine != null
        NewTest.SENSORS -> sensors != null
        NewTest.PETROL -> petrolTrim != null || noTrims
        NewTest.GAS -> gasTrim != null || noTrims
        NewTest.DRIVE -> drive != null
    }

    val any: Boolean get() = NewTest.entries.any(::done)

    fun toJson(): String = JSONObject().put("at", atMs).apply {
        putOpt("petrol", petrolTrim); putOpt("gas", gasTrim); putOpt("manual", manual)
        if (noTrims) put("noTrims", true)
        engine?.let { e ->
            put("engine", JSONObject().apply {
                putOpt("cold", e.coldC); putOpt("air", e.airC); putOpt("rest", e.restV); putOpt("crank", e.crankV); put("crankMissed", e.crankMissed)
                putOpt("charge", e.chargeV); putOpt("chargePeak", e.chargePeakV); putOpt("startC", e.startC); putOpt("maxC", e.maxC)
                put("warmed", e.warmed); put("runS", e.runS); putOpt("idle", e.idleRpm); putOpt("sd", e.idleSd); putOpt("trim", e.trimPct)
                putOpt("misfire", e.misfireWorst); putOpt("cylinder", e.misfireCylinder); put("warnings", JSONArray(e.warnings)); put("bad", e.warningsBad)
                put("noVolts", e.noVolts); put("noCoolant", e.noCoolant); put("noTrims", e.noTrims); put("noMisfires", e.noMisfires)
            })
        }
        pedal?.let { p -> put("pedal", JSONObject().put("own", p.ownSensor).put("n", p.points).put("range", p.range).put("step", p.step).put("jumps", p.jumps)) }
        sensors?.let { s ->
            put("o2", JSONObject().put("fn", s.frontN).put("fs", s.frontSwing).put("ff", s.frontFlips).put("rn", s.rearN).put("rs", s.rearSwing).put("rf", s.rearFlips).put("rm", s.rearMean))
        }
        drive?.let { d ->
            fun f(x: DriveRun.Follow?) = x?.let { JSONObject().put("w", it.worst).put("n", it.samples) }
            put("drive", JSONObject().apply {
                put("km", d.km); put("top", d.topKph); putOpt("maxC", d.maxC); put("cold", d.staysCold); put("enough", d.enough)
                put("warnings", JSONArray(d.warnings)); put("bad", d.warningsBad); put("scanned", d.scanned); put("codes", JSONArray(d.newCodes)); put("before", d.comparedBefore)
                putOpt("manual", d.manual); put("slips", d.slips); put("load", d.loadSeen); putOpt("rail", f(d.rail)); putOpt("boost", f(d.boost)); putOpt("egr", f(d.egr))
            })
        }
    }.toString()

    companion object {
        private fun JSONObject.num(k: String) = if (has(k)) optDouble(k).takeIf { it.isFinite() } else null
        private fun JSONObject.whole(k: String) = num(k)?.toInt()
        private fun JSONObject.yes(k: String) = if (has(k)) optBoolean(k) else null
        private fun JSONObject.list(k: String) = optJSONArray(k)?.let { a -> List(a.length()) { a.optString(it) } }.orEmpty()

        /** Damaged or missing data reads as "nothing measured". */
        fun parse(json: String): TestValues {
            val o = runCatching { JSONObject(json) }.getOrNull() ?: return TestValues()
            return TestValues(
                o.optLong("at"),
                o.optJSONObject("engine")?.let { e ->
                    EngineRun(
                        e.num("cold"), e.num("air"), e.num("rest"), e.num("crank"), e.optBoolean("crankMissed"), e.num("charge"), e.num("chargePeak"), e.num("startC"), e.num("maxC"),
                        e.optBoolean("warmed"), e.optInt("runS"), e.num("idle"), e.num("sd"), e.num("trim"), e.whole("misfire"), e.whole("cylinder"), e.list("warnings"), e.optBoolean("bad"),
                        e.optBoolean("noVolts"), e.optBoolean("noCoolant"), e.optBoolean("noTrims"), e.optBoolean("noMisfires"),
                    )
                },
                o.optJSONObject("pedal")?.let { GuidedTests.PedalValues(it.optBoolean("own"), it.optInt("n"), it.num("range") ?: 0.0, it.num("step") ?: 0.0, it.optInt("jumps")) },
                o.optJSONObject("o2")?.let { GuidedTests.SensorValues(it.optInt("fn"), it.num("fs") ?: 0.0, it.optInt("ff"), it.optInt("rn"), it.num("rs") ?: 0.0, it.optInt("rf"), it.num("rm") ?: 0.0) },
                o.num("petrol"), o.num("gas"), o.optBoolean("noTrims"),
                o.optJSONObject("drive")?.let { d ->
                    fun f(k: String) = d.optJSONObject(k)?.let { DriveRun.Follow(it.num("w") ?: 0.0, it.optInt("n")) }
                    DriveRun(
                        d.num("km") ?: 0.0, d.num("top") ?: 0.0, d.num("maxC"), d.optBoolean("cold"), d.optBoolean("enough"), d.list("warnings"), d.optBoolean("bad"),
                        d.optBoolean("scanned"), d.list("codes"), d.optBoolean("before"), d.yes("manual"), d.optInt("slips"), d.optBoolean("load"), f("rail"), f("boost"), f("egr"),
                    )
                },
                o.yes("manual"),
            )
        }

        /** A second run started warm does not erase the cold start, and one cut short does not erase the warm idle. */
        fun merge(old: EngineRun?, new: EngineRun): EngineRun {
            old ?: return new
            val warm = if (new.warmed || !old.warmed) new else old
            return warm.copy(
                coldC = new.coldC ?: old.coldC, airC = if (new.coldC != null) new.airC else old.airC, restV = new.restV ?: old.restV,
                crankV = new.crankV ?: old.crankV, crankMissed = new.crankMissed && old.crankV == null || new.crankV == null && old.crankMissed,
                chargeV = new.chargeV ?: old.chargeV, chargePeakV = if (new.chargeV != null) new.chargePeakV else old.chargePeakV,
                // Nothing alarming from a run that was cut short may disappear.
                maxC = listOfNotNull(warm.maxC, new.maxC).maxOrNull(),
                warnings = (warm.warnings + new.warnings).distinct(), warningsBad = warm.warningsBad || new.warningsBad,
            )
        }

        /** A full repeat replaces the earlier drive. One cut short does so only when it found something. */
        fun merge(old: DriveRun?, new: DriveRun): DriveRun =
            if (old == null || new.enough || !old.enough || new.newCodes.isNotEmpty() || new.warnings.isNotEmpty() || (new.maxC ?: 0.0) > 105) new else old
    }
}

/**
 * Judges the tests of a new vehicle. The limits are the ones of the used-car check, asked from the same functions,
 * so both checks always agree. Only the words are different.
 */
object NewTests {
    const val COLD = "test.engine.cold"
    const val REST = "test.engine.rest"
    const val CRANK = "test.engine.crank"
    const val CHARGE = "test.engine.charge"
    const val TEMPERATURE = "test.engine.temp"
    const val IDLE = "test.engine.idle"
    const val MIXTURE = "test.engine.mixture"
    const val MISFIRE = "test.engine.misfire"
    const val WARNINGS = "test.engine.warnings"
    const val PEDAL = "test.pedal.pedal"
    const val FRONT_O2 = "test.o2.front"
    const val CATALYST = "test.o2.catalyst"
    const val GAS = "test.gas.compare"
    const val DRIVE_TEMP = "test.drive.temp"
    const val DRIVE_WARNINGS = "test.drive.warnings"
    const val DRIVE_CODES = "test.drive.codes"
    const val DRIVE_SLIP = "test.drive.slip"
    const val DRIVE_RAIL = "test.drive.rail"
    const val DRIVE_BOOST = "test.drive.boost"
    const val DRIVE_EGR = "test.drive.egr"

    fun prefix(t: NewTest) = "test.${t.key}."

    /** The tests that fit this vehicle, in order. Two-wheelers have none. */
    fun forSetup(s: NewSetup): List<NewTest> = if (s.hasScan) NewTest.entries.filter { s.fuel in it.fuels } else emptyList()

    fun lines(v: TestValues, s: NewSetup): List<NewLine> = forSetup(s).flatMap { t ->
        when (t) {
            NewTest.PEDAL -> listOf(pedal(v.pedal))
            NewTest.ENGINE -> engine(v.engine, s.fuel == NewFuel.DIESEL)
            NewTest.SENSORS -> sensors(v.sensors)
            NewTest.PETROL -> listOf(gas(v))
            NewTest.GAS -> emptyList()
            NewTest.DRIVE -> drive(v.drive, s.fuel == NewFuel.ELECTRIC)
        }
    }

    private class Line(val id: String, val zone: Zone, val title: String) {
        fun on(status: CheckStatus, detail: String, action: String = "", stop: Boolean = false) =
            NewLine(id, zone, tr(title), status, detail, if (status == CheckStatus.WATCH || status == CheckStatus.PROBLEM) action else "", stop, fromCar = true, optional = true)
        fun open(why: String = tr("Not measured yet.")) = on(CheckStatus.NOT_CHECKED, why)
        fun missing() = on(CheckStatus.NOT_AVAILABLE, tr("This car does not report it."))
    }

    private fun n(v: Double, pattern: String) = pattern.format(Locale.US, v)
    private fun volts(v: Double) = n(v, "%.1f V")
    private fun degrees(v: Double) = n(v, "%.0f °C")

    /** The verdict of the used-car check for one measured value. */
    private fun ask(judge: (CarData) -> Check, m: DerivedMetrics) = judge(CarData(analysis = AnalysisSnapshot(derived = m))).status

    // ------------------------------------------------------------------ engine off

    private fun pedal(p: GuidedTests.PedalValues?): NewLine {
        val l = Line(PEDAL, Zone.SCAN, "Accelerator sensor")
        p ?: return l.open()
        val r = GuidedTests.pedal(p)
        return when (r) {
            GuidedTests.Pedal.STILL -> l.missing()
            GuidedTests.Pedal.FEW -> l.open(tr("Too few readings arrived. The adapter may be too slow for this test."))
            GuidedTests.Pedal.NOT_PRESSED -> l.open(tr("It moved only %s. Press it all the way down and repeat.").format(n(p.range, "%.0f%%")))
            GuidedTests.Pedal.TOO_QUICK -> l.open(tr("Pressed too quickly to judge. Repeat it slowly."))
            GuidedTests.Pedal.JUMPS -> l.on(r.status, tr("The signal jumped %d times during a slow press.").format(p.jumps), tr("Have the sensor replaced before delivery."))
            GuidedTests.Pedal.ONE_JUMP -> l.on(r.status, tr("One jump was seen during a slow press."), tr("Repeat the test. If it comes back, have the sensor tested."))
            GuidedTests.Pedal.SMOOTH -> l.on(r.status, tr("Smooth over %s of its travel.").format(n(p.range, "%.0f%%")))
        }
    }

    // ------------------------------------------------------------------ engine test

    private fun engine(e: EngineRun?, diesel: Boolean): List<NewLine> {
        val toTheEnd = tr("Needs a warm engine at idle. Repeat the engine test to the end.")
        val fromOff = tr("The engine was already running. Switch it off and repeat the engine test.")
        val cold = Line(COLD, Zone.SCAN, "Engine cold before the start")
        val rest = Line(REST, Zone.SCAN, "Battery before the start")
        val crank = Line(CRANK, Zone.SCAN, "Battery while starting")
        val charge = Line(CHARGE, Zone.SCAN, "Charging with the engine running")
        val temp = Line(TEMPERATURE, Zone.SCAN, "Engine temperature")
        val idle = Line(IDLE, Zone.SCAN, "Idle")
        val mix = Line(MIXTURE, Zone.SCAN, "Fuel mixture")
        val misfire = Line(MISFIRE, Zone.SCAN, "Misfires")
        val warn = Line(WARNINGS, Zone.SCAN, "Warnings during the engine test")
        val shown = listOfNotNull(cold, rest, crank, charge, temp, idle, mix.takeIf { !diesel }, misfire.takeIf { !diesel }, warn)
        e ?: return shown.map { it.open() }
        val out = listOf(
            when {
                e.noCoolant -> cold.missing()
                e.coldC == null || e.airC == null -> cold.open(fromOff)
                CarChecks.cold(CarData(coolantC = e.coldC, intakeC = e.airC, rpm = 0.0)).status == CheckStatus.GOOD ->
                    cold.on(CheckStatus.GOOD, tr("Engine %1\$s, air %2\$s: a true cold start.").format(degrees(e.coldC), degrees(e.airC)))
                else -> cold.on(CheckStatus.WATCH, tr("Engine %1\$s, air %2\$s: it has run recently.").format(degrees(e.coldC), degrees(e.airC)),
                    tr("A warm engine can hide starting trouble. Ask for a cold start on another visit."))
            },
            when {
                e.noVolts -> rest.missing()
                e.restV == null -> rest.open(if (e.coldC == null) fromOff else tr("The engine ran just before. Let the car stand for an hour, then repeat."))
                else -> ask(CarChecks::rest, DerivedMetrics(restingV = e.restV)).let { rest.on(it, volts(e.restV), tr("A new car often stands for weeks. Have the battery charged and load-tested, or replaced, before delivery.")) }
            },
            when {
                e.noVolts -> crank.missing()
                e.crankV != null -> ask(CarChecks::crank, DerivedMetrics(crankingMinV = e.crankV)).let { crank.on(it, tr("Lowest value seen: %s.").format(volts(e.crankV)), tr("Have the battery load-tested, or replaced, before delivery.")) }
                e.crankMissed -> crank.open(tr("The adapter was too slow to see the start. This is not a good result."))
                else -> crank.open(if (e.coldC == null && e.restV == null) fromOff else tr("The engine was not started during the test."))
            },
            when {
                e.noVolts -> charge.missing()
                e.chargeV == null -> charge.open(tr("Needs the engine running for half a minute."))
                else -> ask(CarChecks::charging, DerivedMetrics(chargingAvgV = e.chargeV, chargingPeakV = e.chargePeakV?.takeIf { it >= 13.2 }))
                    .let { charge.on(it, tr("%s on average.").format(volts(e.chargeV)), tr("Have the battery and its charging tested.")) }
            },
            temperature(temp, e.maxC, e.noCoolant, false, e.warmed, toTheEnd, e.startC),
            when {
                e.idleSd == null || !e.warmed -> idle.open(toTheEnd)
                else -> ask(CarChecks::idle, DerivedMetrics(idleRpmStdDev = e.idleSd)).let {
                    idle.on(it, tr("%1\$s, varies by ±%2\$d.").format(n(e.idleRpm ?: 0.0, "%,.0f rpm"), Math.round(e.idleSd).toInt()), tr("A new engine must idle evenly. Ask for a written diagnosis."))
                }
            },
            when {
                e.noTrims -> mix.missing()
                e.trimPct == null || !e.warmed -> mix.open(if (e.warmed) tr("The engine was not correcting its fuel yet. Repeat it when fully warm.") else toTheEnd)
                else -> ask(CarChecks::trims, DerivedMetrics(trimIdleB1 = e.trimPct)).let {
                    mix.on(it, tr("Correction %s at idle. Up to 10%% is normal.").format(n(e.trimPct, "%+.0f%%")),
                        tr(if (e.trimPct > 0) "Too little fuel or extra air, often an air leak. Ask for a written diagnosis." else "Too much fuel, often an injector or sensor. Ask for a written diagnosis."))
                }
            },
            when {
                e.noMisfires -> misfire.missing()
                e.misfireWorst == null -> misfire.open(toTheEnd)
                else -> CarChecks.misfireStatus(e.misfireWorst).let {
                    if (it == CheckStatus.GOOD) misfire.on(it, tr(if (e.misfireWorst == 0) "None counted by the car." else "Almost none counted by the car."))
                    else misfire.on(it, tr("Cylinder %1\$d: %2\$d counted by the car.").format(e.misfireCylinder ?: 0, e.misfireWorst), tr("A new engine should not misfire. Ask for a written diagnosis."))
                }
            },
            when {
                e.warnings.isNotEmpty() -> warn.on(if (e.warningsBad) CheckStatus.PROBLEM else CheckStatus.WATCH, e.warnings.joinToString { tr(it) } + ".", tr("Ask for a written diagnosis."))
                !e.warmed -> warn.open(toTheEnd)
                else -> warn.on(CheckStatus.GOOD, tr("None."))
            },
        )
        val ids = shown.map { it.id }.toSet()
        return out.filter { it.id in ids }
    }

    private fun temperature(l: Line, maxC: Double?, notReported: Boolean, staysCold: Boolean, enough: Boolean, short: String, startC: Double? = null): NewLine {
        if (notReported) return l.missing()
        maxC ?: return l.open()
        val shown = if (startC != null && startC < maxC - 3) tr("Rose from %1\$s to %2\$s.").format(degrees(startC), degrees(maxC)) else tr("Highest value: %s.").format(degrees(maxC))
        return when (val s = CarChecks.temperature(CarChecks.COOLING, maxC, emptyList())?.status) {
            CheckStatus.PROBLEM -> l.on(s, shown, tr("Overheating. Switch it off, and do not accept the car until the cause is found."), stop = true)
            CheckStatus.WATCH -> l.on(s, shown, tr("Warmer than usual. Have the coolant level and the fan checked, then repeat."))
            else -> when {
                !enough -> l.open("$shown $short")
                staysCold -> l.on(CheckStatus.WATCH, shown, tr("It stays too cold. Have the thermostat checked."))
                s == CheckStatus.GOOD || (maxC >= 75 && l.id == TEMPERATURE) -> l.on(CheckStatus.GOOD, shown)
                else -> l.open("$shown $short")
            }
        }
    }

    // ------------------------------------------------------------------ catalyst and gas

    private fun sensors(v: GuidedTests.SensorValues?): List<NewLine> {
        val front = Line(FRONT_O2, Zone.SCAN, "Front oxygen sensor")
        val cat = Line(CATALYST, Zone.SCAN, "Catalyst")
        v ?: return listOf(front.open(), cat.open())
        val slow = tr("Too few readings arrived. The adapter may be too slow for this test.")
        val diagnose = tr("Ask for a written diagnosis.")
        val f = GuidedTests.front(v)
        val c = GuidedTests.catalyst(v)
        fun flips(a: Int, b: Int) = tr("The rear sensor changed %1\$d times while the front one changed %2\$d times.").format(a, b)
        return listOf(
            when (f) {
                GuidedTests.Front.MISSING -> front.on(f.status, tr("This car has a type of front sensor that cannot be tested this way."))
                GuidedTests.Front.FEW -> front.open(slow)
                GuidedTests.Front.WEAK -> front.on(f.status, tr("It moved only %s at a steady 2,500 rpm.").format(n(v.frontSwing, "%.2f V")), diagnose)
                GuidedTests.Front.SLOW -> front.on(f.status, tr("It changed only %d times in 25 seconds.").format(v.frontFlips), diagnose)
                GuidedTests.Front.GOOD -> front.on(f.status, tr("Swings %s and reacts quickly.").format(n(v.frontSwing, "%.2f V")))
            },
            when (c) {
                GuidedTests.Catalyst.MISSING -> cat.missing()
                GuidedTests.Catalyst.FEW -> cat.open(slow)
                GuidedTests.Catalyst.REAR_DEAD -> cat.on(c.status, tr("The rear sensor stayed near 0 V, so the catalyst could not be judged."), diagnose)
                GuidedTests.Catalyst.UNPROVEN -> cat.on(c.status, tr("The rear sensor was steady, but with this type of front sensor that does not prove the catalyst is good."))
                GuidedTests.Catalyst.FRONT_BAD -> cat.open(tr("The front sensor did not swing properly, so the rear one proves nothing."))
                GuidedTests.Catalyst.MOVES_ALONE -> cat.on(c.status, tr("The rear sensor changed %d times at steady speed. It should stay steady.").format(v.rearFlips), diagnose)
                GuidedTests.Catalyst.COPIES, GuidedTests.Catalyst.MOVES -> cat.on(c.status, flips(v.rearFlips, v.frontFlips), tr("Repeat it after a 15-minute drive. If it stays, ask for a written diagnosis."))
                GuidedTests.Catalyst.GOOD -> cat.on(c.status, flips(v.rearFlips, v.frontFlips))
            },
        )
    }

    private fun gas(v: TestValues): NewLine {
        val l = Line(GAS, Zone.SCAN, "Petrol and gas compared")
        val p = v.petrolTrim
        val g = v.gasTrim
        if (v.noTrims) return l.missing()
        if (p == null && g == null) return l.open()
        if (p == null || g == null) return l.open(tr(if (g == null) "Petrol is measured. Now change to gas and measure again." else "Gas is measured. Now change to petrol and measure again."))
        val s = GuidedTests.gas(p, g).status
        return l.on(s, tr("Correction %1\$s on petrol, %2\$s on gas.").format(n(p, "%+.0f%%"), n(g, "%+.0f%%")), tr("Have the gas kit calibrated and checked before delivery."))
    }

    // ------------------------------------------------------------------ measured drive

    private fun drive(d: DriveRun?, electric: Boolean): List<NewLine> {
        val temp = Line(DRIVE_TEMP, Zone.DRIVE, "Temperature while driving")
        val warn = Line(DRIVE_WARNINGS, Zone.DRIVE, "Warnings while driving")
        val codes = Line(DRIVE_CODES, Zone.DRIVE, "New codes after the drive")
        val slip = Line(DRIVE_SLIP, Zone.DRIVE, "Clutch slip")
        if (d == null) return listOfNotNull(temp.takeIf { !electric }, warn, codes).map { it.open() }
        val short = tr("Drove %1\$s, up to %2\$s. It needs at least 3 km and 40 km/h.").format(n(d.km, "%.1f km"), n(d.topKph, "%.0f km/h"))
        fun follow(id: String, title: String, f: DriveRun.Follow?, limit: TestDrive.Limit, what: String): NewLine? {
            f ?: return null
            val l = Line(id, Zone.DRIVE, title)
            return when (val s = limit.judge(f.worst, f.samples, d.enough)) {
                CheckStatus.GOOD -> l.on(s, tr("Follows what the engine computer asks for."))
                CheckStatus.WATCH, CheckStatus.PROBLEM -> l.on(s, tr("%s off its target for several seconds.").format(n(f.worst, "%.0f%%")), tr(what))
                else -> l.open(if (d.enough) tr("The engine was never under enough load for a result. That is fine in a new car.") else short)
            }
        }
        return listOfNotNull(
            if (electric) null else temperature(temp, d.maxC, d.maxC == null, d.staysCold, d.enough, short),
            when {
                d.warnings.isNotEmpty() -> warn.on(if (d.warningsBad) CheckStatus.PROBLEM else CheckStatus.WATCH, d.warnings.joinToString { tr(it) } + ".", tr("Ask for a written diagnosis."))
                !d.enough -> warn.open(short)
                else -> warn.on(CheckStatus.GOOD, tr("None."))
            },
            when {
                d.newCodes.isNotEmpty() -> codes.on(CheckStatus.PROBLEM, tr(if (d.comparedBefore) "New since the drive: %s." else "Found after the drive: %s.").format(d.newCodes.joinToString()),
                    tr("Ask for a written diagnosis. Do not let them only clear it."))
                !d.scanned -> codes.open(tr("The scan after the drive did not work. Scan again."))
                !d.enough -> codes.open(short)
                else -> codes.on(CheckStatus.GOOD, tr("None."))
            },
            if (d.manual != true) null else when {
                d.slips >= 2 -> slip.on(CheckStatus.WATCH, tr("Engine speed ran ahead of road speed %d times under load.").format(d.slips), tr("Have the clutch checked before delivery."))
                !d.loadSeen -> slip.missing()
                !d.enough -> slip.open(short)
                else -> slip.on(CheckStatus.GOOD, tr("No signs seen."))
            },
            follow(DRIVE_RAIL, "Fuel pressure under load", d.rail, TestDrive.Limit.RAIL, "Can be a filter, the high-pressure pump or an injector. Ask for a written diagnosis."),
            follow(DRIVE_BOOST, "Turbo pressure under load", d.boost, TestDrive.Limit.BOOST, "Can be a loose hose or the turbo control. Ask for a written diagnosis."),
            follow(DRIVE_EGR, "Exhaust recirculation (EGR)", d.egr, TestDrive.Limit.EGR, "Can be a sticking valve. Ask for a written diagnosis."),
        )
    }
}
