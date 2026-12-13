package com.autopilot.obd.ui

import com.autopilot.obd.analysis.AnalysisSnapshot
import com.autopilot.obd.analysis.DerivedMetrics
import com.autopilot.obd.analysis.FuelKind
import com.autopilot.obd.analysis.Level
import com.autopilot.obd.analysis.MetricKnowledge
import com.autopilot.obd.analysis.MetricUnit
import com.autopilot.obd.analysis.PidKnowledge
import com.autopilot.obd.analysis.VehicleContext
import com.autopilot.obd.telemetry.pid.PidRegistry
import com.autopilot.obd.ui.format.ChartSeries
import com.autopilot.obd.ui.format.UnitText
import com.autopilot.obd.update.ApkCheck
import com.autopilot.obd.update.ApkFacts
import com.autopilot.obd.update.UpdateInfo
import com.autopilot.obd.vehicle.profiles.AppSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenFixesTest {

    @After fun tearDown() { PidRegistry.fourBankOxygen = false }

    @Test fun sentencesFollowTheUnitSetting() { // B64
        val s = "Coolant peaked at 100 °C at 80 km/h over 10.0 km, 85-105 °C is normal, 15.0 km/L, 120 g/km"
        assertEquals(s, UnitText.localize(s, false))
        assertEquals("Coolant peaked at 212 °F at 50 mph over 6.2 mi, 185-221 °F is normal, 35.3 mpg, 193 g/mi", UnitText.localize(s, true))
    }

    @Test fun longChartsKeepTheirPeaks() { // B71
        val points = (0 until 20_000).map { it.toLong() to if (it == 12_345) 6500.0 else if (it == 777) 0.0 else 2000.0 }
        val small = ChartSeries.downsample(points)
        assertTrue("${small.size}", small.size <= 600)
        assertEquals(6500.0, small.maxOf { it.second }, 0.0)
        assertEquals(0.0, small.minOf { it.second }, 0.0)
        assertEquals(small.map { it.first }.sorted(), small.map { it.first })
    }

    private val info = UpdateInfo("1.2.0", "v1.2.0", "", "https://x/a.apk", 1000, "", sha256 = "aa")
    private val mine = ApkFacts(0, "", "com.autopilot.obd", 2, setOf("key"))
    private val good = ApkFacts(1000, "aa", "com.autopilot.obd", 3, setOf("key"))

    @Test fun updaterRefusesAnythingButTheGenuineFile() { // B70
        assertNull(ApkCheck.problem(info, good, mine))
        assertNull("old releases have no checksum", ApkCheck.problem(info.copy(sha256 = null), good, mine))
        assertNotNull("cut short", ApkCheck.problem(info, good.copy(sizeBytes = 999), mine))
        assertNotNull("changed", ApkCheck.problem(info, good.copy(sha256 = "bb"), mine))
        assertNotNull("not an app", ApkCheck.problem(info, good.copy(packageName = null), mine))
        assertNotNull("another app", ApkCheck.problem(info, good.copy(packageName = "com.other"), mine))
        assertNotNull("older", ApkCheck.problem(info, good.copy(versionCode = 1), mine))
        assertNotNull("other key", ApkCheck.problem(info, good.copy(signers = setOf("other")), mine))
        assertNotNull("unsigned", ApkCheck.problem(info, good.copy(signers = emptySet()), mine))
    }

    @Test fun vinIsNotSentAnywhereByDefault() { // B62
        assertFalse(AppSettings().onlineSpecLookup)
    }

    @Test fun wifiNeedsNoPermissionPrompt() { // B72
        val needed = com.autopilot.obd.core.permissions.PermissionHelper.requiredFor(com.autopilot.obd.core.common.ConnectionMode.WIFI)
        assertEquals(listOf("android.permission.ACCESS_WIFI_STATE"), needed.map { it.manifestName })
    }

    @Test fun fourBankCarsGetTheRightOxygenSensorNames() { // B49
        assertEquals("O2 B2S1", PidRegistry.find(0x18)!!.shortName)
        assertEquals("O2 B1S3", PidRegistry.find(0x16)!!.shortName)
        assertFalse(PidRegistry.usesFourBanks(setOf(0x13, 0x14)))
        PidRegistry.fourBankOxygen = PidRegistry.usesFourBanks(setOf(0x1D, 0x14))
        assertEquals("O2 B3S1", PidRegistry.find(0x18)!!.shortName)
        assertEquals("O2 B2S1", PidRegistry.find(0x16)!!.shortName)
        assertEquals("λ B2S1", PidRegistry.find(0x26)!!.shortName)
        assertEquals(8, (0x14..0x1B).map { PidRegistry.find(it)!!.shortName }.toSet().size)
        val warm = VehicleContext(fuel = FuelKind.PETROL, engineRunning = true, coolantC = 90.0, idling = true)
        assertEquals("a front sensor swings low; that is its job", Level.INFO, PidKnowledge.evaluate(0x16, 0.1, warm))
        PidRegistry.fourBankOxygen = false
        assertTrue("a rear sensor that low is unusual", PidKnowledge.evaluate(0x16, 0.1, warm).isWatch)
    }

    @Test fun everyFigureSaysWhereItComesFrom() { // B11
        fun snap(source: String) = AnalysisSnapshot(derived = DerivedMetrics(fuelRateLph = 3.0, fuelRateSource = source, maxSpeedKph = 80.0, distanceKm = 10.0), context = VehicleContext(fuel = FuelKind.PETROL, engineRunning = true))
        assertEquals("Measured by the car", MetricKnowledge.fuelRate(snap("ECU fuel rate (PID 5E)"), null).basis)
        assertEquals("Estimated", MetricKnowledge.fuelRate(snap("Airflow (PID 10)"), null).basis)
        assertEquals("Calculated", MetricKnowledge.distance(snap("x")).basis)
        assertNull(MetricKnowledge.fuelRate(AnalysisSnapshot(), null).basis)
    }

    @Test fun cngIsShownPerKilogram() { // B8
        val a = AnalysisSnapshot(derived = DerivedMetrics(fuelRateLph = 1.0, instantKmPerL = 25.0, avgKmPerL = 25.0, fuelUsedL = 1.0, fuelRateSource = "Airflow (PID 10)"), context = VehicleContext(fuel = FuelKind.CNG))
        assertEquals(MetricUnit.KG_PER_H, MetricKnowledge.fuelRate(a, null).unit)
        assertEquals(MetricUnit.ECONOMY_KG, MetricKnowledge.avgEconomy(a, null).unit)
        assertEquals(MetricUnit.KG, MetricKnowledge.fuelUsed(a).unit)
    }
}
