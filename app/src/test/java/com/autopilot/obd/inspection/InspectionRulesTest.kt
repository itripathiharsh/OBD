package com.autopilot.obd.inspection

import com.autopilot.obd.analysis.AnalysisSnapshot
import com.autopilot.obd.analysis.DerivedMetrics
import com.autopilot.obd.analysis.FuelKind
import com.autopilot.obd.analysis.VehicleContext
import com.autopilot.obd.diagnostics.dtc.CodeRead
import com.autopilot.obd.diagnostics.dtc.DtcParser
import com.autopilot.obd.diagnostics.dtc.DtcScan
import com.autopilot.obd.diagnostics.monitor.MonitorGroup
import com.autopilot.obd.diagnostics.monitor.MonitorTest
import com.autopilot.obd.diagnostics.monitor.MonitorTestReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules that decide what a buyer is told. */
class InspectionRulesTest {
    private fun scan(vararg low: Int, read: CodeRead = CodeRead.OK, mil: Boolean? = false) = DtcScan(
        stored = low.map { DtcParser.decodePair(0x03, it) }, pending = emptyList(), permanent = emptyList(),
        milOn = mil, dtcCountFromStatus = null, scanTimeMs = 0, notes = emptyList(), storedRead = read,
    )

    private fun volts(avg: Double?, peak: Double? = null, fuel: FuelKind = FuelKind.PETROL) =
        CarData(analysis = AnalysisSnapshot(context = VehicleContext(fuel = fuel), derived = DerivedMetrics(chargingAvgV = avg, chargingPeakV = peak)))

    /** Every check good, except the ones in [change]. */
    private fun checks(change: (Check) -> CheckStatus = { CheckStatus.GOOD }): List<Check> =
        (Checklist.items.map { Checklist.check(it, null) } + CarChecks.all(emptyMap())).map { it.copy(status = change(it)) }

    // ------------------------------------------------------------------ scoring

    @Test fun emptyInspectionHasNoScore() {
        val r = InspectionScoring.report(checks { CheckStatus.NOT_CHECKED })
        assertEquals(Verdict.NOT_FINISHED, r.verdict)
        assertNull(r.score)
        assertEquals(0, r.progress)
        assertTrue(r.sections.all { it.score == null })
    }

    @Test fun allGoodLooksGood() {
        val r = InspectionScoring.report(checks())
        assertEquals(Verdict.LOOKS_GOOD, r.verdict)
        assertEquals(100, r.score)
        assertEquals(100, r.progress)
    }

    @Test fun oneSeriousProblemDecidesEvenWhenAllElseIsGood() {
        val r = InspectionScoring.report(checks { if (it.id == "flood") CheckStatus.PROBLEM else CheckStatus.GOOD })
        assertEquals(Verdict.AVOID, r.verdict)
        assertTrue(r.score!! <= InspectionScoring.CRITICAL_CAP)
        assertEquals("flood", r.problems.first().id)
    }

    @Test fun seriousProblemDecidesBeforeTheEnd() {
        val r = InspectionScoring.report(checks { if (it.id == "chassis") CheckStatus.PROBLEM else CheckStatus.NOT_CHECKED })
        assertEquals(Verdict.AVOID, r.verdict)
        assertNull(r.score)
    }

    @Test fun everyCriticalItemAloneMeansAvoid() {
        Checklist.items.filter { it.critical }.forEach { item ->
            assertEquals(item.id, Verdict.AVOID, InspectionScoring.report(checks { if (it.id == item.id) CheckStatus.PROBLEM else CheckStatus.GOOD }).verdict)
        }
    }

    @Test fun anOrdinaryProblemIsNeverLooksGood() {
        Checklist.items.filter { !it.critical }.forEach { item ->
            val r = InspectionScoring.report(checks { if (it.id == item.id) CheckStatus.PROBLEM else CheckStatus.GOOD })
            assertEquals(item.id, Verdict.NEGOTIATE, r.verdict)
            assertTrue(item.id, r.score!! <= InspectionScoring.PROBLEM_CAP + InspectionScoring.MARGIN)
        }
    }

    @Test fun withoutTheCodeScanThereIsNoResult() {
        val r = InspectionScoring.report(checks { if (it.id == CarChecks.CODES) CheckStatus.NOT_CHECKED else CheckStatus.GOOD })
        assertEquals(Verdict.NOT_FINISHED, r.verdict)
    }

    @Test fun withoutTheTestDriveThereIsNoResult() {
        val r = InspectionScoring.report(checks { if (it.section == Section.DRIVE) CheckStatus.NOT_CHECKED else CheckStatus.GOOD })
        assertEquals(Verdict.NOT_FINISHED, r.verdict)
    }

    @Test fun aMissedBatteryReadingIsNamedButDoesNotBlock() {
        val r = InspectionScoring.report(checks { if (it.id in setOf(CarChecks.REST, CarChecks.CRANK)) CheckStatus.NOT_CHECKED else CheckStatus.GOOD })
        assertEquals(Verdict.LOOKS_GOOD, r.verdict)
        assertEquals(listOf(Section.BATTERY), r.leftOut)
    }

    @Test fun whatACarCannotReportIsNotHeldAgainstIt() {
        val r = InspectionScoring.report(checks { if (it.id in setOf(CarChecks.ODOMETER, CarChecks.VIN, CarChecks.TRIMS, CarChecks.SELF_TESTS)) CheckStatus.NOT_AVAILABLE else CheckStatus.GOOD })
        assertEquals(Verdict.LOOKS_GOOD, r.verdict)
        assertEquals("still listed as unknown", 4, r.open.size)
    }

    // ------------------------------------------------------------------ charging: the old false alarm

    @Test fun smartChargingIsNotAFault() {
        assertEquals(CheckStatus.GOOD, CarChecks.charging(volts(12.6, peak = 14.4)).status)
        assertEquals(CheckStatus.GOOD, CarChecks.charging(volts(12.6, fuel = FuelKind.HYBRID)).status)
    }

    @Test fun realChargingFaultsAreStillFound() {
        assertEquals(CheckStatus.PROBLEM, CarChecks.charging(volts(12.5)).status)
        assertEquals(CheckStatus.PROBLEM, CarChecks.charging(volts(11.8, peak = 14.4)).status)
        assertEquals(CheckStatus.PROBLEM, CarChecks.charging(volts(15.5)).status)
        assertEquals(CheckStatus.NOT_CHECKED, CarChecks.charging(volts(null)).status)
    }

    // ------------------------------------------------------------------ identity

    @Test fun vinComparison() {
        val car = "MAKGM667AKN000001"
        assertEquals(CheckStatus.GOOD, CarChecks.vin(car, "makgm667akn000001").status)
        assertEquals(CheckStatus.GOOD, CarChecks.vin(car, "N000001").status)
        assertEquals("too short to prove anything", CheckStatus.NOT_CHECKED, CarChecks.vin(car, "001").status)
        assertEquals(CheckStatus.NOT_AVAILABLE, CarChecks.vin(null, "N000001").status)
        val wrong = CarChecks.vin(car, "MAKGM667AKN000002")
        assertEquals(CheckStatus.PROBLEM, wrong.status)
        assertTrue(wrong.critical)
    }

    @Test fun odometerComparison() {
        fun s(ecu: Double? = null, clear: Double? = null, hours: Double? = null, dash: Double? = 60_000.0) =
            CarChecks.odometer(CarData(odometerKm = ecu, kmSinceClear = clear, engineHours = hours, supported = setOf(0x0C)), dash)
        assertEquals(CheckStatus.GOOD, s(ecu = 60_100.0).status)
        assertTrue(s(ecu = 120_000.0).let { it.status == CheckStatus.PROBLEM && it.critical })
        assertEquals(CheckStatus.WATCH, s(ecu = 20_000.0).status)
        assertEquals(CheckStatus.PROBLEM, s(clear = 64_000.0).status)
        assertEquals("a full counter says nothing", CheckStatus.NOT_AVAILABLE, s(clear = 65_535.0).status)
        assertEquals(CheckStatus.WATCH, s(hours = 6_000.0).status)
        assertEquals("silence is not agreement", CheckStatus.NOT_AVAILABLE, s().status)
        assertEquals(CheckStatus.NOT_CHECKED, s(ecu = 60_000.0, dash = null).status)
    }

    // ------------------------------------------------------------------ fault memory

    @Test fun aFailedScanIsNotClean() {
        assertEquals(CheckStatus.NOT_CHECKED, CarChecks.codes(CarData(scan = scan(read = CodeRead.FAILED))).status)
        assertEquals(CheckStatus.GOOD, CarChecks.codes(CarData(scan = scan())).status)
        assertEquals(CheckStatus.PROBLEM, CarChecks.codes(CarData(scan = scan(0x03))).status)
        assertEquals("lamp on without a code", CheckStatus.PROBLEM, CarChecks.codes(CarData(scan = scan(mil = true))).status)
    }

    @Test fun recentClearIsFlagged() {
        assertEquals(CheckStatus.PROBLEM, CarChecks.cleared(CarData(kmSinceClear = 40.0)).status)
        assertEquals(CheckStatus.WATCH, CarChecks.cleared(CarData(kmSinceClear = 300.0)).status)
        assertEquals(CheckStatus.GOOD, CarChecks.cleared(CarData(kmSinceClear = 9_000.0, warmupsSinceClear = 200.0)).status)
        assertEquals(CheckStatus.NOT_AVAILABLE, CarChecks.cleared(CarData(supported = setOf(0x0C))).status)
    }

    @Test fun selfTestsThatNeverRanAreNotPasses() {
        fun report(raw: Int, max: Int) = MonitorTestReport(
            true, listOf(MonitorGroup(0x21, "Catalyst", listOf(MonitorTest(0x21, 1, "t", null, null, null, "", raw, 0, max, raw <= max, false)))), emptyList(), null, null, 0, 0,
        )
        assertEquals(CheckStatus.NOT_CHECKED, CarChecks.selfTests(CarData(monitorTests = report(0, 0))).status)
        assertEquals(CheckStatus.GOOD, CarChecks.selfTests(CarData(monitorTests = report(5, 10))).status)
        assertEquals(CheckStatus.PROBLEM, CarChecks.selfTests(CarData(monitorTests = report(20, 10))).status)
    }

    @Test fun waitingNeverErasesAMeasurement() {
        val measured = CarChecks.make(CarChecks.CRANK, CheckStatus.PROBLEM, "Lowest 8.9 V")
        val merged = CarChecks.merge(mapOf(CarChecks.CRANK to measured), listOf(CarChecks.crank(CarData())))
        assertEquals(measured, merged[CarChecks.CRANK])
    }

    // ------------------------------------------------------------------ test drive

    private fun drive(km: Double, speed: Double, coolant: Double = 90.0, manual: Boolean? = true, before: Set<String>? = emptySet()) = TestDrive(0, before, manual).apply {
        for (i in 0..100) sample(i * 1_000L, km * i / 100, speed, 2_000.0, coolant, 40.0)
    }

    private fun TestDrive.statusOf(id: String, after: DtcScan? = scan()) = results(AnalysisSnapshot(), after).first { it.id == id }.status

    @Test fun aShortDriveProvesNothing() {
        val d = drive(1.0, 30.0)
        assertFalse(d.enough)
        CarChecks.all(emptyMap()).filter { it.section == Section.DRIVE }.forEach { assertFalse(it.id, d.statusOf(it.id) == CheckStatus.GOOD) }
    }

    @Test fun aShortDriveStillReportsAFault() {
        assertEquals(CheckStatus.PROBLEM, drive(1.0, 30.0, coolant = 115.0).statusOf(CarChecks.DRIVE_COOLING))
        assertEquals(CheckStatus.PROBLEM, drive(1.0, 30.0).statusOf(CarChecks.DRIVE_CODES, scan(0x03)))
    }

    @Test fun aFullDriveGivesResults() {
        val d = drive(4.0, 60.0)
        listOf(CarChecks.DRIVE_COOLING, CarChecks.DRIVE_WARNINGS, CarChecks.DRIVE_CODES, CarChecks.DRIVE_SLIP).forEach { assertEquals(it, CheckStatus.GOOD, d.statusOf(it)) }
        assertEquals("no scan, no claim", CheckStatus.NOT_CHECKED, d.statusOf(CarChecks.DRIVE_CODES, null))
    }

    @Test fun oldCodesAreNotCalledNew() {
        val known = scan(0x03).stored.map { it.code }.toSet()
        assertEquals(CheckStatus.GOOD, drive(4.0, 60.0, before = known).statusOf(CarChecks.DRIVE_CODES, scan(0x03)))
        val unknown = drive(4.0, 60.0, before = null).results(AnalysisSnapshot(), scan(0x03)).first { it.id == CarChecks.DRIVE_CODES }
        assertFalse(unknown.detail.contains("New"))
    }

    @Test fun distanceSurvivesAReconnect() {
        val d = TestDrive(0, null, null)
        listOf(10.0, 11.0, 0.0, 1.5).forEachIndexed { i, km -> d.sample(i * 1_000L, km, 50.0, 2_000.0, 90.0, 40.0) }
        assertEquals(2.5, d.distanceKm, 1e-9)
    }

    /** Steady pull in one gear, then rpm rises by [rpmGain] while the road speed stays. */
    private fun pulls(times: Int, rpmGain: Double, manual: Boolean?): TestDrive {
        val d = TestDrive(0, emptySet(), manual)
        var t = 0L
        repeat(times) {
            repeat(12) { t += 250; d.sample(t, t / 10_000.0, 60.0, 2_000.0, 90.0, 80.0) }
            repeat(12) { t += 250; d.sample(t, t / 10_000.0, 60.0, 2_000.0 * rpmGain, 90.0, 80.0) }
            t += 250; d.sample(t, t / 10_000.0, 60.0, 2_000.0, 90.0, 10.0)
        }
        return d
    }

    @Test fun clutchSlipNeedsRepeatedRunaway() {
        assertEquals(CheckStatus.WATCH, pulls(3, 1.3, true).statusOf(CarChecks.DRIVE_SLIP))
        assertEquals(0, pulls(3, 1.03, true).slips)
        assertEquals(1, pulls(1, 1.3, true).slips)
        assertFalse("once can be chance", pulls(1, 1.3, true).statusOf(CarChecks.DRIVE_SLIP) == CheckStatus.WATCH)
        assertEquals(CheckStatus.NOT_AVAILABLE, pulls(3, 1.3, false).statusOf(CarChecks.DRIVE_SLIP))
    }

    @Test fun checklistIsConsistent() {
        assertEquals("ids are unique", Checklist.items.size, Checklist.byId.size)
        assertTrue(Checklist.items.all { it.title.isNotBlank() && it.good.isNotBlank() && it.problem.isNotBlank() && it.action.isNotBlank() })
        assertTrue("papers hold personal data", Checklist.items.filter { it.section == Section.PAPERS }.none { it.photo })
        assertNotNull(Checklist.byId["airbag"])
    }
}
