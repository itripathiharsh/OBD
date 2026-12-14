package com.autopilot.obd.inspection

import com.autopilot.obd.analysis.AnalysisSnapshot
import com.autopilot.obd.analysis.DerivedMetrics
import com.autopilot.obd.analysis.FuelKind
import com.autopilot.obd.analysis.VehicleContext
import com.autopilot.obd.diagnostics.dtc.DtcParser
import com.autopilot.obd.diagnostics.dtc.DtcScan
import com.autopilot.obd.diagnostics.freeze_frame.FreezeFrameService
import com.autopilot.obd.diagnostics.monitor.MisfireCylinder
import com.autopilot.obd.diagnostics.monitor.MonitorTestReport
import com.autopilot.obd.inspection.GuidedTests.Point
import com.autopilot.obd.telemetry.pid.PidRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/** The short guided tests and the checks added with them. */
class GuidedTestsTest {
    /** 25 s at [perSecond] readings of a sensor that swings [amp] around 0.45 V. */
    private fun wave(hz: Double, amp: Double, mid: Double = 0.45, perSecond: Int = 5) =
        (0 until 25 * perSecond).map { Point(it * 1000L / perSecond, mid + amp * sin(2 * PI * hz * it / perSecond)) }

    private fun List<Check>.of(id: String) = first { it.id == id }

    @Test fun aGoodCatalystStaysSteady() {
        val r = GuidedTests.sensors(wave(0.7, 0.4), wave(0.05, 0.05, 0.65))
        assertEquals(CheckStatus.GOOD, r.of(CarChecks.FRONT_O2).status)
        assertEquals(CheckStatus.GOOD, r.of(CarChecks.CATALYST).status)
    }

    @Test fun aWornCatalystCopiesTheFrontSensor() {
        assertEquals(CheckStatus.PROBLEM, GuidedTests.sensors(wave(0.7, 0.4), wave(0.7, 0.35)).of(CarChecks.CATALYST).status)
    }

    @Test fun oneSlowDriftIsNotAWornCatalyst() {
        assertEquals(CheckStatus.GOOD, GuidedTests.sensors(wave(0.7, 0.4), wave(0.03, 0.35)).of(CarChecks.CATALYST).status)
        assertEquals("partly worn", CheckStatus.WATCH, GuidedTests.sensors(wave(0.7, 0.4), wave(0.2, 0.3)).of(CarChecks.CATALYST).status)
    }

    @Test fun aSlowAdapterComparesFairly() {
        val good = GuidedTests.sensors(wave(0.7, 0.4, perSecond = 2), wave(0.05, 0.05, 0.65, perSecond = 2))
        assertEquals(CheckStatus.GOOD, good.of(CarChecks.CATALYST).status)
        val worn = GuidedTests.sensors(wave(0.7, 0.4, perSecond = 2), wave(0.7, 0.35, perSecond = 2))
        assertEquals(CheckStatus.PROBLEM, worn.of(CarChecks.CATALYST).status)
    }

    @Test fun aDeadFrontSensorSaysNothingAboutTheCatalyst() {
        val r = GuidedTests.sensors(wave(0.7, 0.05), wave(0.05, 0.02, 0.65))
        assertEquals(CheckStatus.WATCH, r.of(CarChecks.FRONT_O2).status)
        assertEquals(CheckStatus.NOT_CHECKED, r.of(CarChecks.CATALYST).status)
    }

    @Test fun nothingIsCalledGoodWithoutASensorOrReadings() {
        assertTrue(GuidedTests.sensors(emptyList(), emptyList()).all { it.status == CheckStatus.NOT_AVAILABLE })
        assertTrue(GuidedTests.sensors(wave(0.7, 0.4).take(8), wave(0.1, 0.02).take(8)).all { it.status == CheckStatus.NOT_CHECKED })
        assertEquals("wide-band front sensor: steady rear proves nothing", CheckStatus.NOT_AVAILABLE, GuidedTests.sensors(emptyList(), wave(0.05, 0.02, 0.65)).of(CarChecks.CATALYST).status)
        assertEquals("rear sensor stuck at zero", CheckStatus.WATCH, GuidedTests.sensors(wave(0.7, 0.4), wave(0.05, 0.0, 0.02)).of(CarChecks.CATALYST).status)
    }

    private fun press(change: (Int, Double) -> Double = { _, v -> v }) = (0..100).map { i -> Point(i * 200L, change(i, 15 + 70 * (1 - kotlin.math.abs(i % 50 - 25) / 25.0))) }

    @Test fun pedalTest() {
        assertEquals(CheckStatus.GOOD, GuidedTests.pedal(press(), true).status)
        assertEquals(CheckStatus.WATCH, GuidedTests.pedal(press { i, v -> if (i == 20) 5.0 else v }, true).status)
        assertEquals(CheckStatus.PROBLEM, GuidedTests.pedal(press { i, v -> if (i == 20 || i == 70) 5.0 else v }, true).status)
        assertEquals("not pressed", CheckStatus.NOT_CHECKED, GuidedTests.pedal(press { _, _ -> 15.0 }, true).status)
        assertEquals("throttle plate that stays still", CheckStatus.NOT_AVAILABLE, GuidedTests.pedal(press { _, _ -> 15.0 }, false).status)
        assertEquals("pumped quickly", CheckStatus.NOT_CHECKED, GuidedTests.pedal((0..60).map { Point(it * 200L, if (it % 4 < 2) 15.0 else 85.0) }, true).status)
    }

    @Test fun gasKit() {
        assertEquals(CheckStatus.GOOD, GuidedTests.gas(2.0, 6.0).status)
        assertEquals(CheckStatus.WATCH, GuidedTests.gas(2.0, 15.0).status)
        assertEquals(CheckStatus.PROBLEM, GuidedTests.gas(1.0, -26.0).status)
        assertTrue("same error on both fuels is the engine", "engine first" in GuidedTests.gas(14.0, 16.0).action)
    }

    // ------------------------------------------------------------------ checks from the scan

    private fun misfires(vararg n: Int) = MonitorTestReport(supported = true, groups = emptyList(), misfire = n.mapIndexed { i, v -> MisfireCylinder(i + 1, v, 0) }, misfireTotalCurrent = n.sum(), note = null, readAtMs = 0, durationMs = 0)

    @Test fun misfireCounts() {
        assertEquals(CheckStatus.NOT_CHECKED, CarChecks.misfires(CarData()).status)
        assertEquals(CheckStatus.NOT_AVAILABLE, CarChecks.misfires(CarData(monitorTests = misfires())).status)
        assertEquals(CheckStatus.GOOD, CarChecks.misfires(CarData(monitorTests = misfires(0, 1, 0))).status)
        val bad = CarChecks.misfires(CarData(monitorTests = misfires(0, 1, 84)))
        assertEquals(CheckStatus.PROBLEM, bad.status)
        assertTrue(bad.detail, "Cylinder 3: 84" in bad.detail)
        assertEquals("zero right after a clear proves nothing", CheckStatus.NOT_CHECKED, CarChecks.misfires(CarData(monitorTests = misfires(0, 0, 0), kmSinceClear = 5.0)).status)
    }

    @Test fun coldStart() {
        fun d(c: Double?, air: Double?, rpm: Double? = 0.0, ran: Long = 0) = CarData(coolantC = c, intakeC = air, rpm = rpm, analysis = AnalysisSnapshot(derived = DerivedMetrics(runTimeMs = ran)))
        assertEquals(CheckStatus.GOOD, CarChecks.cold(d(31.0, 29.0)).status)
        assertEquals(CheckStatus.WATCH, CarChecks.cold(d(62.0, 35.0)).status)
        assertEquals("engine running", CheckStatus.NOT_CHECKED, CarChecks.cold(d(31.0, 29.0, rpm = 900.0)).status)
        assertEquals("ran before", CheckStatus.NOT_CHECKED, CarChecks.cold(d(80.0, 29.0, ran = 60_000)).status)
        assertEquals(CheckStatus.NOT_CHECKED, CarChecks.cold(d(31.0, null)).status)
        assertEquals(CheckStatus.NOT_AVAILABLE, CarChecks.cold(CarData(supported = setOf(0x05, 0x0C))).status)
        val good = CarChecks.cold(d(31.0, 29.0))
        assertEquals("a later stop does not undo it", CheckStatus.GOOD, CarChecks.merge(mapOf(CarChecks.COLD to good), listOf(CarChecks.cold(d(88.0, 40.0))))[CarChecks.COLD]!!.status)
    }

    @Test fun kilometresPerStart() {
        fun s(starts: Int?, km: Double?, fuel: FuelKind = FuelKind.PETROL) =
            CarChecks.startKm(CarData(engineStarts = starts, infoRead = true, analysis = AnalysisSnapshot(context = VehicleContext(fuel = fuel))), km).status
        assertEquals(CheckStatus.GOOD, s(8_000, 60_000.0))
        assertEquals(CheckStatus.WATCH, s(30_000, 45_000.0))
        assertEquals("counter was reset", CheckStatus.NOT_AVAILABLE, s(40, 45_000.0))
        assertEquals(CheckStatus.NOT_AVAILABLE, s(null, 45_000.0))
        assertEquals(CheckStatus.NOT_CHECKED, s(8_000, null))
        assertEquals(CheckStatus.NOT_AVAILABLE, s(30_000, 45_000.0, FuelKind.HYBRID))
    }

    @Test fun theSnapshotBelongsToItsOwnCode() {
        val f = FreezeFrameService.Frame(0, "P0303", listOf(FreezeFrameService.FreezeFrameValue(0x0D, "Speed", 62.0, "km/h", "", 0), FreezeFrameService.FreezeFrameValue(0x05, "Coolant", 40.0, "°C", "", 0)), 0)
        assertTrue("at 62 km/h" in CarChecks.moment(f, listOf("P0303")))
        assertTrue("still cold" in CarChecks.moment(f, listOf("P0303")))
        assertEquals("", CarChecks.moment(f, listOf("P0420")))
        assertEquals("", CarChecks.moment(null, listOf("P0303")))
    }

    @Test fun rarePartsAppearOnlyWithAResult() {
        val ids = CarChecks.all(emptyMap()).map { it.id }
        listOf(CarChecks.GAS, CarChecks.ADBLUE, CarChecks.DRIVE_RAIL, CarChecks.DRIVE_BOOST, CarChecks.DRIVE_EGR).forEach { assertFalse(it, it in ids) }
        val gas = GuidedTests.gas(2.0, 15.0)
        assertTrue(CarChecks.GAS in CarChecks.all(mapOf(gas.id to gas)).map { it.id })
    }

    @Test fun aDieselIsNotAskedForTheSensorTest() {
        val d = CarData(analysis = AnalysisSnapshot(context = VehicleContext(fuel = FuelKind.DIESEL)), adBluePct = 6.0)
        val idle = CarChecks.forStep(InspectionStep.IDLE, d, null, null)
        assertEquals(CheckStatus.NOT_AVAILABLE, idle.of(CarChecks.CATALYST).status)
        assertEquals(CheckStatus.WATCH, CarChecks.forStep(InspectionStep.START, d, null, null).of(CarChecks.ADBLUE).status)
    }

    // ------------------------------------------------------------------ pressures on the test drive

    private fun drive(km: Double = 5.0, samples: List<Map<Int, Double>>, load: Double = 80.0) = TestDrive(0, emptySet(), true).apply {
        sample(0, 0.0, 50.0, 2_000.0, 90.0, load); sample(1_000, km, 50.0, 2_000.0, 90.0, load)
        samples.forEach { pressures(it, load, 2_200.0) }
    }.results(AnalysisSnapshot(), DtcScan(listOf<Int>().map { DtcParser.decodePair(0, it) }, emptyList(), emptyList(), false, null, 0, emptyList()), setOf(0x6D, 0x70, 0x69))

    private fun rail(want: Double, got: Double) = mapOf(0x6D to want, PidRegistry.channel(0x6D, 1) to got)

    @Test fun fuelPressureMustStayLowForAWhile() {
        assertEquals(CheckStatus.GOOD, drive(samples = List(10) { rail(100_000.0, 97_000.0) }).of(CarChecks.DRIVE_RAIL).status)
        assertEquals(CheckStatus.PROBLEM, drive(samples = List(10) { rail(100_000.0, 70_000.0) }).of(CarChecks.DRIVE_RAIL).status)
        assertEquals("single dips are normal", CheckStatus.GOOD, drive(samples = List(10) { rail(100_000.0, if (it % 3 == 0) 60_000.0 else 98_000.0) }).of(CarChecks.DRIVE_RAIL).status)
        assertEquals("never under load", CheckStatus.NOT_CHECKED, drive(samples = List(10) { rail(100_000.0, 70_000.0) }, load = 20.0).of(CarChecks.DRIVE_RAIL).status)
    }

    @Test fun turboAndEgr() {
        val bad = drive(samples = List(10) { mapOf(0x70 to 200.0, PidRegistry.channel(0x70, 1) to 140.0, 0x69 to 40.0, PidRegistry.channel(0x69, 1) to 5.0) })
        assertEquals(CheckStatus.PROBLEM, bad.of(CarChecks.DRIVE_BOOST).status)
        assertEquals(CheckStatus.PROBLEM, bad.of(CarChecks.DRIVE_EGR).status)
        val noSensors = TestDrive(0, emptySet(), true).results(AnalysisSnapshot(), null, setOf(0x0C))
        assertNull("a car without these sensors is not asked", noSensors.firstOrNull { it.id == CarChecks.DRIVE_BOOST })
    }
}
