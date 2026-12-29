package com.autopilot.obd.share

import com.autopilot.obd.analysis.DerivedMetrics
import com.autopilot.obd.analysis.HealthReport
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.core.common.DataSource
import com.autopilot.obd.core.common.DataStatus
import com.autopilot.obd.core.common.SensorReading
import com.autopilot.obd.database.entities.VehicleEntity
import com.autopilot.obd.diagnostics.dtc.CodeRead
import com.autopilot.obd.diagnostics.dtc.CodeSystem
import com.autopilot.obd.diagnostics.dtc.CodeType
import com.autopilot.obd.diagnostics.dtc.DiagnosticCode
import com.autopilot.obd.diagnostics.dtc.DtcScan
import com.autopilot.obd.obd.services.ObdSessionController.SessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class LiveShareTest {
    private val now = 1_000_000L
    private fun reading(pid: Int, v: Double?, ago: Long = 0, status: DataStatus = DataStatus.AVAILABLE) =
        pid to SensorReading(pid, "x", v, "", status, DataSource.LIVE, "", now - ago)
    private fun code(c: String) = DiagnosticCode(c, CodeSystem.POWERTRAIN, CodeType.GENERIC, "words $c", true)
    private fun of(s: SessionState, vararg r: Pair<Int, SensorReading>, redline: Int? = null) =
        LiveShare.of(s, mapOf(*r), DerivedMetrics(), HealthReport(null, emptyList()), redline, true, now)

    @Test fun `without a car only the link state is shared`() {
        val m = of(SessionState(), reading(0x0C, 900.0))
        assertEquals("off", m["state"])
        assertEquals(true, m["hasAdapter"])
        assertEquals(setOf("version", "state", "hasAdapter"), m.keys)
        assertEquals("connecting", of(SessionState(ConnectionState.HANDSHAKING))["state"])
        assertEquals("failed", of(SessionState(ConnectionState.ERROR))["state"])
    }

    @Test fun `old and unsupported values are left out, never zero`() {
        val s = SessionState(ConnectionState.CONNECTED, isDemo = true)
        val m = of(s, reading(0x0C, 2400.0), reading(0x0D, 62.0, ago = 20_000), reading(0x05, 91.0, ago = 20_000), reading(0x2F, null, status = DataStatus.UNSUPPORTED), redline = 6200)
        assertEquals(2400.0, m["rpm"])
        assertNull(m["kmh"])
        assertEquals(91.0, m["coolant"])
        assertFalse("fuel" in m)
        assertEquals(6200, m["redline"])
        assertEquals(true, m["demo"])
    }

    @Test fun `codes read in the background are shared, and the newest read wins`() {
        val old = DtcScan(listOf(code("P0301")), emptyList(), emptyList(), true, 1, now - 60_000, emptyList())
        val clean = DtcScan(emptyList(), emptyList(), emptyList(), false, 0, now, emptyList())
        val watched = of(SessionState(ConnectionState.CONNECTED, watched = old))
        assertEquals(listOf("P0301"), watched["codes"])
        assertEquals(true, watched["engineLight"])
        assertEquals(emptyList<String>(), of(SessionState(ConnectionState.CONNECTED, lastScan = clean, watched = old))["codes"])
        assertEquals(listOf("P0301"), of(SessionState(ConnectionState.CONNECTED, lastScan = clean.copy(scanTimeMs = now - 90_000), watched = old))["codes"])
    }

    @Test fun `a failed read never looks like a clean car`() {
        val failed = DtcScan(emptyList(), emptyList(), emptyList(), true, null, now, emptyList(), storedRead = CodeRead.FAILED)
        val m = of(SessionState(ConnectionState.CONNECTED, watched = failed))
        assertEquals(true, m["engineLight"])
        assertFalse("codes" in m)
        assertFalse("scannedAt" in m)
    }

    @Test fun `the identification number never leaves`() {
        val scan = DtcScan(listOf(code("P0301")), listOf(code("P0171")), listOf(code("P0301")), true, 1, now, emptyList())
        val s = SessionState(ConnectionState.CONNECTED, vehicle = VehicleEntity(name = "Swift", vin = "SECRETVIN"), vin = "SECRETVIN", lastScan = scan)
        val m = of(s)
        assertFalse(m.values.any { "SECRETVIN" in it.toString() })
        assertEquals("Swift", m["car"])
        assertEquals(listOf("P0301"), m["codes"])
        assertEquals(listOf("words P0301"), m["codeWords"])
        assertEquals(listOf("P0171"), m["pending"])
        assertEquals(true, m["engineLight"])
    }
}
