package com.autopilot.obd.database

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import com.autopilot.obd.database.entities.TelemetryEntity
import com.autopilot.obd.database.entities.VehicleEntity
import com.autopilot.obd.diagnostics.dtc.DtcParser
import com.autopilot.obd.diagnostics.dtc.DtcScan
import com.autopilot.obd.diagnostics.readiness.ReadinessDecoder
import com.autopilot.obd.telemetry.repository.TelemetryRepository
import com.autopilot.obd.vehicle.repository.VehicleRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Persistence contract for scans, codes, readiness and telemetry.
 *
 * History is the long-term record of a vehicle's fault timeline, so these tests check that a scan
 * and its child rows survive a round trip and that readiness is summarised, not silently dropped.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
class DatabasePersistenceTest {

    private lateinit var database: AutoPilotDatabase
    private lateinit var repository: VehicleRepository
    private lateinit var telemetry: TelemetryRepository
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AutoPilotDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = VehicleRepository(database.vehicleDao(), database.scanDao())
        telemetry = TelemetryRepository(database.telemetryDao(), database.supportedPidDao(), scope)
    }

    @After
    fun tearDown() {
        database.close()
    }

    /** Builds a scan whose stored codes are decoded from 2-byte values so descriptions resolve. */
    private fun scan(vararg codePairs: IntArray, milOn: Boolean = false) = DtcScan(
        stored = codePairs.map { DtcParser.decodePair(it[0], it[1]) },
        pending = emptyList(),
        permanent = emptyList(),
        milOn = milOn,
        dtcCountFromStatus = codePairs.size,
        scanTimeMs = System.currentTimeMillis(),
        notes = emptyList(),
    )

    private fun p0303() = intArrayOf(0x03, 0x03)

    private fun p0171() = intArrayOf(0x01, 0x71)

    @Test
    fun `a scan stores its codes as child rows`() = runBlocking {
        val vehicleId = repository.insertVehicle(VehicleEntity(name = "Golf"))
        val scanId = repository.saveScan(vehicleId, scan(p0303(), p0171()), "ISO 15765-4 CAN", "ELM327", "LIVE")

        val storedScan = repository.scan(scanId)
        assertNotNull(storedScan)
        assertEquals(2, storedScan!!.storedCount)
        assertEquals("ISO 15765-4 CAN", storedScan.protocol)

        val codes = repository.codesFor(scanId)
        assertEquals(listOf("P0171", "P0303"), codes.map { it.code }.sorted())
        assertTrue(codes.all { it.kind == "STORED" })
    }

    @Test
    fun `code rows keep the first-seen timestamp across rescans`() = runBlocking {
        val vehicleId = repository.insertVehicle(VehicleEntity(name = "Golf"))
        val firstScan = repository.saveScan(vehicleId, scan(p0303()), null, null, "LIVE")
        val firstSeen = repository.codesFor(firstScan).first().firstSeenMs

        Thread.sleep(5)
        val secondScan = repository.saveScan(vehicleId, scan(p0303()), null, null, "LIVE")
        val rescan = repository.codesFor(secondScan).first()

        assertEquals(firstSeen, rescan.firstSeenMs)
        assertTrue(rescan.lastSeenMs >= firstSeen)
    }

    @Test
    fun `readiness is persisted as monitor rows`() = runBlocking {
        // Misfire complete, fuel system incomplete, catalyst present and complete.
        val readiness = ReadinessDecoder.decode(intArrayOf(0x00, 0b0000_0010, 0x00, 0b0000_0001))
        val vehicleId = repository.insertVehicle(VehicleEntity(name = "Golf"))

        val scanId = repository.saveScanWithReadiness(
            vehicleId = vehicleId,
            result = scan(p0303()),
            readiness = readiness,
            protocol = null,
            adapterName = null,
            source = "LIVE",
        )

        val rows = repository.observeMonitors(scanId).first()
        assertTrue(rows.isNotEmpty())
        assertTrue(rows.any { it.key == "MISFIRE" && it.state == "COMPLETE" })
        assertTrue(rows.any { it.key == "FUEL_SYSTEM" && it.state == "INCOMPLETE" })
    }

    @Test
    fun `readiness summary is written back to the scan row`() = runBlocking {
        // No supported non-continuous monitors and all continuous complete -> fully complete.
        val ready = ReadinessDecoder.decode(intArrayOf(0x00, 0x00, 0x00, 0x00))
        val vehicleId = repository.insertVehicle(VehicleEntity(name = "Golf"))

        val scanId = repository.saveScanWithReadiness(
            vehicleId, scan(p0303()), ready, null, null, "LIVE",
        )
        val stored = repository.scan(scanId)!!

        assertTrue("fully complete readiness must be recorded", stored.readinessComplete)
        assertEquals("3/3 monitors complete", stored.readinessSummary)
    }

    @Test
    fun `incomplete readiness is recorded as not complete with an explanatory summary`() = runBlocking {
        // Fuel system incomplete, nothing else supported.
        val incomplete = ReadinessDecoder.decode(intArrayOf(0x00, 0b0000_0010, 0x00, 0x00))
        val vehicleId = repository.insertVehicle(VehicleEntity(name = "Golf"))

        val scanId = repository.saveScanWithReadiness(
            vehicleId, scan(), incomplete, null, null, "LIVE",
        )
        val stored = repository.scan(scanId)!!

        assertFalse(stored.readinessComplete)
        assertEquals("2/3 monitors complete", stored.readinessSummary)
    }

    @Test
    fun `readiness that the vehicle did not report is labelled rather than claimed complete`() = runBlocking {
        val vehicleId = repository.insertVehicle(VehicleEntity(name = "Golf"))
        val scanId = repository.saveScanWithReadiness(
            vehicleId, scan(), com.autopilot.obd.diagnostics.dtc.Readiness.Unavailable, null, null, "LIVE",
        )
        val stored = repository.scan(scanId)!!

        assertFalse(stored.readinessComplete)
        assertEquals("Readiness not reported", stored.readinessSummary)
    }

    @Test
    fun `telemetry samples are returned for the requested window only`() = runBlocking {
        val vehicleId = repository.insertVehicle(VehicleEntity(name = "Golf"))
        val base = 1_700_000_000_000
        database.telemetryDao().insertAll(
            listOf(
                TelemetryEntity(vehicleId = vehicleId, pid = 0x0C, value = 800.0, unit = "rpm", status = "AVAILABLE", source = "LIVE", timestampMs = base),
                TelemetryEntity(vehicleId = vehicleId, pid = 0x0C, value = 900.0, unit = "rpm", status = "AVAILABLE", source = "LIVE", timestampMs = base + 5_000),
                TelemetryEntity(vehicleId = vehicleId, pid = 0x0C, value = 1000.0, unit = "rpm", status = "AVAILABLE", source = "LIVE", timestampMs = base + 60_000),
            ),
        )

        val window = telemetry.samplesInRange(vehicleId, base, base + 10_000)
        assertEquals(2, window.size)
        assertTrue(window.all { it.value <= 900.0 })
    }

    @Test
    fun `supported pid entities are read back for a vehicle`() = runBlocking {
        val vehicleId = repository.insertVehicle(VehicleEntity(name = "Golf"))
        telemetry.saveSupportedPids(vehicleId, setOf(0x0C, 0x0D, 0x05))

        val entities = telemetry.supportedPidEntities(vehicleId)

        assertEquals(listOf(0x05, 0x0C, 0x0D), entities.map { it.pid })
        assertEquals("Engine RPM", entities.first { it.pid == 0x0C }.name)
    }

    @Test
    fun `history keeps an earlier scan after a clear event is recorded`() = runBlocking {
        val vehicleId = repository.insertVehicle(VehicleEntity(name = "Golf"))
        val faultScan = repository.saveScan(vehicleId, scan(p0303(), milOn = true), null, null, "LIVE")
        repository.recordCodeClearEvent(vehicleId, listOf("P0303"), "ELM327", null)

        // The original fault must still be retrievable.
        val original = repository.scan(faultScan)
        assertNotNull(original)
        assertTrue(original!!.milOn)
        assertEquals(1, original.storedCount)
    }

    @Test
    fun `scan notes round-trip`() = runBlocking {
        val vehicleId = repository.insertVehicle(VehicleEntity(name = "Golf"))
        val result = DtcScan(
            stored = emptyList(),
            pending = emptyList(),
            permanent = emptyList(),
            milOn = false,
            dtcCountFromStatus = 0,
            scanTimeMs = System.currentTimeMillis(),
            notes = listOf("Readiness not reported", "Freeze frame unavailable"),
        )
        val scanId = repository.saveScan(vehicleId, result, null, null, "DEMO")
        val stored = repository.scan(scanId)!!

        assertTrue(stored.notes!!.contains("Readiness not reported"))
        assertTrue(stored.notes!!.contains("Freeze frame unavailable"))
        assertNull(stored.readinessSummary)
    }
}
