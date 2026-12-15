package com.autopilot.obd.ownership

import com.autopilot.obd.analysis.FuelKind
import com.autopilot.obd.database.entities.FuelFillEntity
import com.autopilot.obd.database.entities.KnownCodeEntity
import com.autopilot.obd.database.entities.ServiceItemEntity
import com.autopilot.obd.database.entities.TripEntity
import com.autopilot.obd.diagnostics.dtc.CodeRead
import com.autopilot.obd.diagnostics.dtc.DtcParser
import com.autopilot.obd.diagnostics.dtc.DtcScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnershipLogicTest {
    private val day = 24L * 60 * 60 * 1000
    private fun fill(id: Long, d: Int, odo: Double, qty: Double, full: Boolean = true, missed: Boolean = false, unit: String = "L", price: Double? = 100.0) =
        FuelFillEntity(id = id, vehicleId = 1, timeMs = d * day, odometerKm = odo, quantity = qty, unit = unit, pricePerUnit = price, fullTank = full, missedBefore = missed)

    // Fuel log

    @Test
    fun mileageIsDistanceBetweenFullTanksOverFuelAddedAfterTheFirst() {
        val s = FuelEconomy.compute(listOf(fill(1, 0, 10_000.0, 30.0), fill(2, 7, 10_450.0, 25.0), fill(3, 14, 10_900.0, 30.0)))
        assertEquals(2, s.intervals.size)
        assertEquals(18.0, s.intervals[0].economy, 1e-9) // 450 km / 25 L
        assertEquals(15.0, s.intervals[1].economy, 1e-9) // 450 / 30
        assertEquals(900.0 / 55.0, s.average!!, 1e-9) // distance-weighted, not the mean of 18 and 15
    }

    @Test
    fun topUpsCountTowardsTheNextFullTank() {
        val s = FuelEconomy.compute(listOf(fill(1, 0, 0.0, 35.0), fill(2, 3, 200.0, 10.0, full = false), fill(3, 6, 500.0, 20.0)))
        assertEquals(1, s.intervals.size)
        assertEquals(500.0 / 30.0, s.intervals[0].economy, 1e-9)
    }

    @Test
    fun aMissedFillSpoilsOnlyItsOwnInterval() {
        val s = FuelEconomy.compute(listOf(fill(1, 0, 0.0, 30.0), fill(2, 7, 900.0, 30.0, missed = true), fill(3, 14, 1_350.0, 30.0)))
        assertEquals(1, s.intervals.size)
        assertEquals(2L, s.intervals[0].fromFillId)
        assertEquals(15.0, s.intervals[0].economy, 1e-9)
    }

    @Test
    fun firstFillIsOnlyAStartingPoint() {
        val s = FuelEconomy.compute(listOf(fill(1, 0, 0.0, 30.0)))
        assertNull(s.average)
        assertTrue(s.note!!.contains("once more"))
    }

    @Test
    fun aPartialFirstFillWaitsForAFullTank() {
        val s = FuelEconomy.compute(listOf(fill(1, 0, 0.0, 10.0, full = false), fill(2, 2, 100.0, 30.0), fill(3, 9, 550.0, 30.0)))
        assertEquals(1, s.intervals.size)
        assertEquals(15.0, s.intervals[0].economy, 1e-9)
    }

    @Test
    fun cngAndPetrolInOneIntervalAreNotMixed() {
        val s = FuelEconomy.compute(listOf(fill(1, 0, 0.0, 30.0), fill(2, 3, 200.0, 8.0, unit = "kg", full = false), fill(3, 6, 500.0, 20.0)))
        assertTrue(s.intervals.isEmpty())
        assertTrue(s.note!!.contains("Two fuels"))
    }

    @Test
    fun impossibleResultsAreFlaggedNotAveraged() {
        val s = FuelEconomy.compute(listOf(fill(1, 0, 0.0, 30.0), fill(2, 7, 9_000.0, 30.0), fill(3, 14, 9_450.0, 30.0)))
        assertTrue(s.intervals[0].suspect) // 300 km/L
        assertFalse(s.intervals[1].suspect)
        assertEquals(15.0, s.average!!, 1e-9)
    }

    @Test
    fun costPerKmUsesMeasuredIntervals() {
        val s = FuelEconomy.compute(listOf(fill(1, 0, 0.0, 30.0, price = 100.0), fill(2, 7, 500.0, 25.0, price = 100.0)))
        assertEquals(2_500.0 / 500.0, s.costPerKm!!, 1e-9)
    }

    @Test
    fun amountsFillInTheMissingOne() {
        assertEquals(30.0, FuelEconomy.completeAmounts(null, 100.0, 3_000.0).quantity!!, 1e-9)
        assertEquals(3_000.0, FuelEconomy.completeAmounts(30.0, 100.0, null).total!!, 1e-9)
        assertEquals(100.0, FuelEconomy.completeAmounts(30.0, null, 3_000.0).price!!, 1e-9)
        assertNull(FuelEconomy.completeAmounts(30.0, 100.0, 3_040.0).warning) // pump rounding
        assertNotNull(FuelEconomy.completeAmounts(30.0, 100.0, 3_500.0).warning)
    }

    @Test
    fun validationCatchesAnOdometerGoingBackwards() {
        val existing = listOf(fill(1, 0, 10_000.0, 30.0))
        val problems = FuelEconomy.validate(fill(0, 5, 9_000.0, 30.0), existing, 37.0)
        assertTrue(problems.any { it.contains("lower") })
        assertTrue(FuelEconomy.validate(fill(0, 5, 10_400.0, 60.0), existing, 37.0).any { it.contains("tank holds") })
        assertTrue(FuelEconomy.validate(fill(0, 5, 10_400.0, 30.0), existing, 37.0).isEmpty())
    }

    @Test
    fun sensorEstimateNeedsTripsCoveringTheDistance() {
        fun trip(d: Int, km: Double, fuel: Double) = TripEntity(vehicleId = 1, vehicleName = "", startedAtMs = d * day + 1, endedAtMs = d * day + 2, distanceKm = km,
            fuelUsed = fuel, fuelUnit = "L", cost = null, economy = null, efficiencyPct = null, ecoScore = 0, healthScore = null, idleSeconds = 0, idleWaste = null,
            maxSpeedKph = null, harshAccelerations = 0, harshBrakes = 0, events = "", highlight = "", tip = "", source = "LIVE")
        val fills = listOf(fill(1, 0, 0.0, 30.0), fill(2, 10, 450.0, 30.0))
        val covered = FuelEconomy.compute(fills, listOf(trip(2, 200.0, 12.0), trip(5, 200.0, 12.0)))
        assertEquals(400.0 / 24.0, covered.intervals[0].sensorEconomy!!, 1e-9)
        assertEquals((400.0 / 24.0) / 15.0, covered.sensorBias!!, 1e-9)
        val sparse = FuelEconomy.compute(fills, listOf(trip(2, 100.0, 6.0)))
        assertNull(sparse.intervals[0].sensorEconomy)
    }

    // Service reminders

    private fun item(km: Int? = 10_000, months: Int? = 12, lastMs: Long? = 0, lastKm: Double? = 10_000.0, expires: Long? = null, notified: String? = null) =
        ServiceItemEntity(id = 7, vehicleId = 1, kind = "ENGINE_OIL", title = "Engine oil", intervalKm = km, intervalMonths = months,
            lastDoneMs = lastMs, lastDoneKm = lastKm, expiresMs = expires, enabled = true, notified = notified)

    @Test
    fun dueAtWhicheverComesFirst() {
        val now = 100 * day
        assertEquals(ServiceSchedule.Level.OK, ServiceSchedule.status(item(), 12_000.0, now).level)
        assertEquals(ServiceSchedule.Level.SOON, ServiceSchedule.status(item(), 19_200.0, now).level) // 800 km left, under 1,000
        assertEquals(ServiceSchedule.Level.DUE, ServiceSchedule.status(item(), 20_100.0, now).level)
        // Little driving, but a year has passed.
        val yearLater = ServiceSchedule.addMonths(0, 12) + day
        assertEquals(ServiceSchedule.Level.DUE, ServiceSchedule.status(item(), 11_000.0, yearLater).level)
    }

    @Test
    fun withoutAnOdometerOnlyTimeCounts() {
        val s = ServiceSchedule.status(item(), null, 10 * day)
        assertEquals(ServiceSchedule.Level.OK, s.level)
        assertNull(s.kmLeft)
    }

    @Test
    fun documentsGoByExpiryDate() {
        val doc = item(km = null, months = null, lastMs = null, lastKm = null, expires = 50 * day).copy(kind = "PUC")
        assertEquals(ServiceSchedule.Level.SOON, ServiceSchedule.status(doc, 30_000.0, 30 * day).level)
        assertEquals(ServiceSchedule.Level.DUE, ServiceSchedule.status(doc, 30_000.0, 51 * day).level)
        assertTrue(ServiceSchedule.status(doc, null, 51 * day).text.startsWith("Expired"))
    }

    @Test
    fun anItemWithNoHistoryAsksForIt() {
        val s = ServiceSchedule.status(item(lastMs = null, lastKm = null), 30_000.0, 0)
        assertEquals(ServiceSchedule.Level.UNKNOWN, s.level)
    }

    @Test
    fun eachReminderIsSentOnce() {
        val i = item()
        val soon = ServiceSchedule.status(i, 19_200.0, day)
        val tag = ServiceSchedule.reminderToSend(i, soon)!!
        assertNull(ServiceSchedule.reminderToSend(i.copy(notified = tag), soon))
        val due = ServiceSchedule.status(i, 20_100.0, day)
        assertNotNull(ServiceSchedule.reminderToSend(i.copy(notified = tag), due)) // moving from soon to due notifies again
    }

    @Test
    fun defaultsFitTheFuel() {
        val diesel = ServiceSchedule.defaultsFor(1, FuelKind.DIESEL).map { it.kind }
        assertFalse("SPARK_PLUGS" in diesel)
        assertTrue("FUEL_FILTER" in diesel)
        val petrol = ServiceSchedule.defaultsFor(1, FuelKind.PETROL)
        assertTrue(petrol.single { it.kind == "ENGINE_OIL" }.enabled)
        assertFalse(petrol.single { it.kind == "SPARK_PLUGS" }.enabled)
        assertNull(petrol.single { it.kind == "SPARK_PLUGS" }.intervalKm) // too variable to guess
    }

    // New fault codes

    private fun code(c: String): com.autopilot.obd.diagnostics.dtc.DiagnosticCode {
        val type = "PCBU".indexOf(c[0])
        val a = (type shl 6) or (c[1].digitToInt(16) shl 4) or c[2].digitToInt(16)
        return DtcParser.decodePair(a, c.substring(3).toInt(16))
    }
    private fun scan(stored: List<String> = emptyList(), pending: List<String> = emptyList(), pendingRead: CodeRead = CodeRead.OK) = DtcScan(
        stored = stored.map(::code), pending = pending.map(::code), permanent = emptyList(), milOn = stored.isNotEmpty(), dtcCountFromStatus = stored.size,
        scanTimeMs = 0, notes = emptyList(), pendingRead = pendingRead,
    )

    @Test
    fun onlyCodesNotThereLastTimeAlert() {
        val known = listOf(KnownCodeEntity(1, "P0420", "STORED", 0, 0))
        val fresh = FaultCheck.newCodes(known, scan(stored = listOf("P0420", "P0301")))
        assertEquals(listOf("P0301"), fresh.map { it.code })
    }

    @Test
    fun aPendingCodeBecomingConfirmedAlertsAgain() {
        val known = listOf(KnownCodeEntity(1, "P0301", "PENDING", 0, 0))
        val fresh = FaultCheck.newCodes(known, scan(stored = listOf("P0301"), pending = listOf("P0301")))
        assertEquals("STORED", fresh.single().kind)
    }

    @Test
    fun aClearedCodeThatReturnsAlertsAgain() {
        val known = listOf(KnownCodeEntity(1, "P0301", "STORED", 0, 0))
        val cleared = scan()
        val gone = FaultCheck.gone(known, cleared)
        assertEquals(1, gone.size)
        val afterClear = known - gone.toSet()
        assertEquals(1, FaultCheck.newCodes(afterClear, scan(stored = listOf("P0301"))).size)
    }

    @Test
    fun aListThatCouldNotBeReadForgetsNothing() {
        val known = listOf(KnownCodeEntity(1, "P0171", "PENDING", 0, 0))
        assertTrue(FaultCheck.gone(known, scan(pendingRead = CodeRead.FAILED)).isEmpty())
    }
}
