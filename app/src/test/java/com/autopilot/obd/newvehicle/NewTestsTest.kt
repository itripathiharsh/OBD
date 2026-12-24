package com.autopilot.obd.newvehicle

import com.autopilot.obd.database.entities.NewVehicleEntity
import com.autopilot.obd.inspection.CheckStatus
import com.autopilot.obd.inspection.EngineRun
import com.autopilot.obd.inspection.GuidedTests
import com.autopilot.obd.inspection.LiveTests
import com.autopilot.obd.ui.i18n.Lang
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The rules that turn measured values into lines of the new vehicle report. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
class NewTestsTest {
    @Before fun english() = Lang.set("en")
    @After fun reset() = Lang.set("")

    private fun setup(fuel: NewFuel = NewFuel.PETROL, kind: VehicleKind = VehicleKind.CAR) = NewSetup(kind, fuel)
    private fun lines(v: TestValues, fuel: NewFuel = NewFuel.PETROL) = NewTests.lines(v, setup(fuel)).associateBy { it.id }

    private val good = EngineRun(
        coldC = 24.0, airC = 22.0, restV = 12.6, crankV = 10.8, chargeV = 14.1, chargePeakV = 14.3, startC = 24.0, maxC = 91.0, warmed = true, runS = 400,
        idleRpm = 780.0, idleSd = 9.0, trimPct = 2.0, misfireWorst = 0,
    )
    private val drive = DriveRun(5.0, 62.0, 92.0, false, true, emptyList(), false, true, emptyList(), true, true, 0, true, null, null, null)

    @Test fun aGoodEngineIsGoodInEveryLine() {
        val l = lines(TestValues(engine = good)).filterKeys { it.startsWith("test.engine.") }
        assertEquals(9, l.size)
        l.values.forEach { assertEquals(it.title, CheckStatus.GOOD, it.status) }
    }

    @Test fun nothingMeasuredIsNeverGood() {
        for (f in NewFuel.entries) NewTests.lines(TestValues(), setup(f)).forEach { assertEquals("$f ${it.id}", CheckStatus.NOT_CHECKED, it.status) }
        // A test that ended right after the start of the engine.
        val l = lines(TestValues(engine = EngineRun(coldC = 24.0, airC = 22.0, restV = 12.6, crankMissed = true, startC = 24.0, maxC = 31.0, runS = 5)))
        assertEquals(CheckStatus.GOOD, l[NewTests.COLD]!!.status)
        for (id in listOf(NewTests.CRANK, NewTests.CHARGE, NewTests.TEMPERATURE, NewTests.IDLE, NewTests.MIXTURE, NewTests.MISFIRE, NewTests.WARNINGS))
            assertEquals(id, CheckStatus.NOT_CHECKED, l[id]!!.status)
    }

    @Test fun whatTheCarDoesNotReportIsNotAFault() {
        val l = lines(TestValues(engine = good.copy(noVolts = true, noCoolant = true, noTrims = true, noMisfires = true, restV = null, crankV = null, chargeV = null, maxC = null, trimPct = null, misfireWorst = null)))
        for (id in listOf(NewTests.COLD, NewTests.REST, NewTests.CRANK, NewTests.CHARGE, NewTests.TEMPERATURE, NewTests.MIXTURE, NewTests.MISFIRE))
            assertEquals(id, CheckStatus.NOT_AVAILABLE, l[id]!!.status)
    }

    @Test fun faultsAreFound() {
        val l = lines(TestValues(engine = good.copy(coldC = 70.0, restV = 11.9, crankV = 9.1, chargeV = 12.4, chargePeakV = 12.5, idleSd = 140.0, trimPct = 24.0, misfireWorst = 84, misfireCylinder = 3)))
        assertEquals(CheckStatus.WATCH, l[NewTests.COLD]!!.status)
        for (id in listOf(NewTests.REST, NewTests.CRANK, NewTests.IDLE, NewTests.MIXTURE, NewTests.MISFIRE)) assertEquals(id, CheckStatus.PROBLEM, l[id]!!.status)
        assertTrue("weak charging is not good: ${l[NewTests.CHARGE]!!.status}", l[NewTests.CHARGE]!!.status in setOf(CheckStatus.WATCH, CheckStatus.PROBLEM))
        assertTrue(l[NewTests.MISFIRE]!!.detail, "Cylinder 3" in l[NewTests.MISFIRE]!!.detail)
        l.values.filter { it.found }.forEach { assertTrue("${it.id} says what to do", it.action.isNotBlank()) }
    }

    @Test fun anOverheatingEngineMeansDoNotAccept() {
        val hot = NewVehicleEntity(createdAtMs = 0, updatedAtMs = 0, title = "x", kind = "CAR", fuel = "PETROL", tests = TestValues(engine = good.copy(maxC = 114.0)).toJson())
        assertEquals(NewVerdict.REJECT, hot.report().verdict)
        // Even when the run was cut short because of the heat.
        val l = lines(TestValues(engine = good.copy(maxC = 116.0, warmed = false)))
        assertEquals(CheckStatus.PROBLEM, l[NewTests.TEMPERATURE]!!.status)
        assertEquals(CheckStatus.PROBLEM, lines(TestValues(drive = drive.copy(maxC = 113.0)))[NewTests.DRIVE_TEMP]!!.status)
    }

    @Test fun eachFuelGetsOnlyTestsThatFit() {
        assertEquals(listOf(NewTest.PEDAL, NewTest.ENGINE, NewTest.SENSORS, NewTest.DRIVE), NewTests.forSetup(setup(NewFuel.PETROL)))
        assertEquals(listOf(NewTest.PEDAL, NewTest.ENGINE, NewTest.DRIVE), NewTests.forSetup(setup(NewFuel.DIESEL)))
        assertEquals(NewTest.entries.toList(), NewTests.forSetup(setup(NewFuel.CNG)))
        for (f in listOf(NewFuel.HYBRID, NewFuel.ELECTRIC)) assertEquals(listOf(NewTest.DRIVE), NewTests.forSetup(setup(f)))
        assertTrue(NewTests.forSetup(setup(kind = VehicleKind.BIKE)).isEmpty())
        val diesel = lines(TestValues(engine = good), NewFuel.DIESEL)
        assertFalse(NewTests.MIXTURE in diesel || NewTests.MISFIRE in diesel)
        assertFalse(NewTests.DRIVE_TEMP in lines(TestValues(drive = drive.copy(maxC = null)), NewFuel.ELECTRIC))
        // The old question about the temperature stays only where nothing measures it.
        assertFalse(setup(NewFuel.PETROL).items.any { it.id == "warmup" })
        assertTrue(setup(NewFuel.HYBRID).items.any { it.id == "warmup" })
        // Tests need an adapter, so they never hold back a result.
        NewFuel.entries.forEach { f -> assertTrue(NewTests.lines(TestValues(), setup(f)).all { it.optional && it.fromCar }) }
    }

    @Test fun driveResults() {
        assertTrue(lines(TestValues(drive = drive)).filterKeys { it.startsWith("test.drive.") }.values.all { it.status == CheckStatus.GOOD })
        val codes = lines(TestValues(drive = drive.copy(newCodes = listOf("P0301"))))[NewTests.DRIVE_CODES]!!
        assertEquals(CheckStatus.PROBLEM, codes.status)
        assertTrue(codes.detail, "P0301" in codes.detail)
        assertEquals("no scan, no result", CheckStatus.NOT_CHECKED, lines(TestValues(drive = drive.copy(scanned = false)))[NewTests.DRIVE_CODES]!!.status)
        assertEquals(CheckStatus.WATCH, lines(TestValues(drive = drive.copy(slips = 3)))[NewTests.DRIVE_SLIP]!!.status)
        assertNull("only for a manual gearbox", lines(TestValues(drive = drive.copy(manual = false)))[NewTests.DRIVE_SLIP])
        assertEquals(CheckStatus.PROBLEM, lines(TestValues(drive = drive.copy(rail = DriveRun.Follow(30.0, 40))))[NewTests.DRIVE_RAIL]!!.status)
        val short = lines(TestValues(drive = drive.copy(enough = false, km = 0.4)))
        listOf(NewTests.DRIVE_TEMP, NewTests.DRIVE_WARNINGS, NewTests.DRIVE_CODES).forEach { assertEquals(it, CheckStatus.NOT_CHECKED, short[it]!!.status) }
    }

    @Test fun everythingSurvivesSaving() {
        val v = TestValues(
            9, good.copy(warnings = listOf("Low charge"), warningsBad = true, misfireCylinder = 2), GuidedTests.PedalValues(true, 90, 98.0, 4.0, 1),
            GuidedTests.SensorValues(100, 0.7, 20, 100, 0.1, 1, 0.65), 1.5, -3.0, false, drive.copy(newCodes = listOf("P0420"), rail = DriveRun.Follow(4.0, 30)), true,
        )
        assertEquals(v, TestValues.parse(v.toJson()))
        assertEquals(TestValues(), TestValues.parse("{}"))
        assertEquals("damaged data measures nothing", TestValues(), TestValues.parse("not json"))
    }

    @Test fun aSecondRunKeepsWhatTheFirstOneSaw() {
        val warmRepeat = EngineRun(chargeV = 14.0, chargePeakV = 14.1, startC = 88.0, maxC = 93.0, warmed = true, runS = 90, idleRpm = 760.0, idleSd = 7.0, trimPct = 1.0, misfireWorst = 0)
        val m = TestValues.merge(good, warmRepeat)
        assertEquals("the cold start stays", 24.0, m.coldC!!, 0.0)
        assertEquals(10.8, m.crankV!!, 0.0)
        assertEquals("the newer idle counts", 760.0, m.idleRpm!!, 0.0)
        val cutShort = TestValues.merge(good, EngineRun(startC = 30.0, maxC = 118.0, runS = 20, warnings = listOf("Hot"), warningsBad = true))
        assertTrue("the full idle stays", cutShort.warmed)
        assertEquals("nothing alarming disappears", 118.0, cutShort.maxC!!, 0.0)
        assertTrue(cutShort.warningsBad)
        assertEquals("a short drive does not replace a full one", drive, TestValues.merge(drive, drive.copy(enough = false, km = 0.2)))
        assertEquals("unless it found something", listOf("P0301"), TestValues.merge(drive, drive.copy(enough = false, newCodes = listOf("P0301"))).newCodes)
    }

    @Test fun aFanThatSwitchesOnIsNotRoughIdle() {
        fun at(i: Int, v: Double) = GuidedTests.Point(i * 500L, v)
        val steady = List(90) { at(it, 800.0 + if (it % 2 == 0) 5 else -5) }
        val fan = steady.mapIndexed { i, p -> if (i >= 45) p.copy(v = p.v + 150) else p }
        val rough = List(90) { at(it, 800.0 + if (it % 2 == 0) 140 else -140) }
        assertTrue(LiveTests.unevenness(steady)!! < 10)
        assertTrue(LiveTests.unevenness(fan)!! < 10)
        assertTrue(LiveTests.unevenness(rough)!! > 100)
        assertNull(LiveTests.unevenness(emptyList()))
    }

    @Test fun gasIsJudgedOnlyWhenBothFuelsWereMeasured() {
        assertEquals(CheckStatus.NOT_CHECKED, lines(TestValues(petrolTrim = 2.0), NewFuel.CNG)[NewTests.GAS]!!.status)
        assertEquals(CheckStatus.GOOD, lines(TestValues(petrolTrim = 2.0, gasTrim = 4.0), NewFuel.CNG)[NewTests.GAS]!!.status)
        assertTrue(lines(TestValues(petrolTrim = 0.0, gasTrim = 25.0), NewFuel.CNG)[NewTests.GAS]!!.found)
        assertEquals(CheckStatus.NOT_AVAILABLE, lines(TestValues(noTrims = true), NewFuel.CNG)[NewTests.GAS]!!.status)
    }

    @Test fun chargingIsShownOnce() {
        val v = NewVehicleEntity(createdAtMs = 0, updatedAtMs = 0, title = "x", kind = "CAR", fuel = "PETROL", tests = TestValues(engine = good).toJson())
        assertTrue(v.report().lines.none { it.id == NewScan.VOLTAGE })
        assertEquals(1, v.report().lines.count { it.id == NewTests.CHARGE })
    }

    /** Warnings are stored by their English title, so each one that can appear needs its Hindi. */
    @Test fun everyWarningHasHindi() {
        val source = java.io.File("src/main/java/com/autopilot/obd/analysis/LiveAnalyzer.kt").readText().replace("\r\n", "\n")
        // Judged by a line of their own, about driving style, or built from parts.
        val elsewhere = setOf("coolant_hot", "thermostat", "trim_b1", "trim_b2", "idle_rough", "mil_distance", "charging", "battery_rest", "cranking", "fuel_low", "harsh")
        val titles = source.split("track(\"").drop(1).filter { it.substringBefore('"') !in elsewhere }
            .flatMap { rule -> Regex("Hit\\(FindingSeverity\\.(?:WATCH|ATTENTION), \"([^\"]+)\"").findAll(rule).map { it.groupValues[1] } }
        assertTrue("found only $titles", titles.size >= 8)
        Lang.set("hi")
        titles.forEach { assertTrue(it, Regex("[\\u0900-\\u097F]").containsMatchIn(com.autopilot.obd.ui.i18n.tr(it))) }
    }

    @Test fun theLinesSwitchToHindi() {
        Lang.set("hi")
        val v = TestValues(engine = good.copy(misfireWorst = 84, misfireCylinder = 3), sensors = GuidedTests.SensorValues(100, 0.7, 20, 100, 0.1, 1, 0.65), pedal = GuidedTests.PedalValues(true, 90, 98.0, 4.0, 0), petrolTrim = 1.0, gasTrim = 2.0, drive = drive)
        NewTests.lines(v, setup(NewFuel.CNG)).forEach { l ->
            assertTrue("${l.id}: ${l.title}", Regex("[\\u0900-\\u097F]").containsMatchIn(l.title))
            assertFalse("${l.id}: ${l.detail}", Regex("%\\d?\\$?[sd]").containsMatchIn(l.detail))
        }
    }
}
