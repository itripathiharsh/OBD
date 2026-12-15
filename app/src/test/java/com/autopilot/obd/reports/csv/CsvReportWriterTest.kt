package com.autopilot.obd.reports.csv

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.autopilot.obd.core.common.DataSource
import com.autopilot.obd.core.common.DataStatus
import com.autopilot.obd.core.common.SensorReading
import com.autopilot.obd.database.AutoPilotDatabase
import com.autopilot.obd.database.entities.TelemetryEntity
import com.autopilot.obd.database.entities.VehicleEntity
import com.autopilot.obd.telemetry.repository.TelemetryRepository
import com.autopilot.obd.vehicle.repository.VehicleRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * CSV export and Room persistence contract.
 *
 * The CSV is the only artifact an owner can hand to a workshop, so its header has to stay stable and
 * its encoding has to survive Excel. These tests read the produced file back as bytes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
class CsvReportWriterTest {

    private lateinit var context: Context
    private lateinit var database: AutoPilotDatabase
    private lateinit var writer: CsvReportWriter
    private lateinit var vehicleRepository: VehicleRepository
    private lateinit var telemetryRepository: TelemetryRepository
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AutoPilotDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        vehicleRepository = VehicleRepository(database.vehicleDao(), database.scanDao())
        telemetryRepository = TelemetryRepository(
            database.telemetryDao(),
            database.supportedPidDao(),
            scope,
        )
        writer = CsvReportWriter(context, vehicleRepository, telemetryRepository)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun reading(
        pid: Int,
        name: String,
        value: Double?,
        unit: String,
        status: DataStatus = DataStatus.AVAILABLE,
        raw: String = "",
        source: DataSource = DataSource.LIVE,
    ) = SensorReading(
        pid = pid,
        name = name,
        value = value,
        unit = unit,
        status = status,
        source = source,
        raw = raw,
        timestampMs = 1_700_000_000_000,
        decimals = 1,
    )

    @Test
    fun `snapshot has a UTF-8 BOM so Excel renders degree signs`() {
        val file = writer.exportSnapshot(
            listOf(reading(0x05, "Engine Coolant Temperature", 90.0, "°C", raw = "05 82")),
            "Test car",
        )
        val bytes = file.file.readBytes()

        assertEquals(0xEF.toByte(), bytes[0])
        assertEquals(0xBB.toByte(), bytes[1])
        assertEquals(0xBF.toByte(), bytes[2])
        assertTrue("`°C` must be valid UTF-8", String(bytes.drop(3).toByteArray(), Charsets.UTF_8).contains("°C"))
    }

    @Test
    fun `snapshot header is stable and parsed by column name`() {
        val file = writer.exportSnapshot(
            listOf(reading(0x0C, "Engine RPM", 800.0, "rpm")),
            "Test car",
        )
        val lines = file.file.readLines(Charsets.UTF_8).map { it.removePrefix("\uFEFF") }

        val header = lines.first { !it.startsWith("#") }
        assertEquals(
            "timestamp,pid,parameter,raw_response,decoded_value,unit,status,data_source",
            header,
        )
        assertEquals("text/csv", file.mimeType)
        assertTrue(file.displayName.endsWith(".csv"))
    }

    @Test
    fun `snapshot rows carry decoded values, status and source`() {
        val file = writer.exportSnapshot(
            listOf(
                reading(0x0C, "Engine RPM", 1726.0, "rpm", raw = "0C 1A F8", source = DataSource.DEMO),
                reading(0x2F, "Fuel Level", null, "%", status = DataStatus.UNSUPPORTED),
            ),
            "Demo car",
        )
        val lines = file.file.readLines(Charsets.UTF_8).map { it.removePrefix("\uFEFF") }
        val dataRows = lines.filterNot { it.startsWith("#") }.drop(1)

        assertEquals(2, dataRows.size)
        assertTrue(dataRows[0].contains("Engine RPM"))
        assertTrue(dataRows[0].contains("1726.0"))
        assertTrue(dataRows[0].contains("DEMO"))
        // An unsupported parameter is exported as an empty value, never as 0.
        assertTrue(dataRows[1].contains("UNSUPPORTED"))
        assertFalse("a null value must not be written as 0", dataRows[1].contains(",0.0,"))
    }

    @Test
    fun `metadata preamble names the vehicle and source`() {
        val file = writer.exportSnapshot(
            listOf(reading(0x0D, "Vehicle Speed", 50.0, "km/h", source = DataSource.LIVE)),
            "My Golf",
        )
        val text = file.file.readText(Charsets.UTF_8)

        assertTrue(text.contains("# vehicle=My Golf"))
        assertTrue(text.contains("# data_source=LIVE"))
        assertTrue(text.contains("# AutoPilot Intelligence telemetry export"))
    }

    @Test
    fun `fields containing commas and quotes stay parseable`() {
        val file = writer.exportSnapshot(
            listOf(reading(0x0C, "Odd, name with \"quotes\"", 1.0, "rpm")),
            "Car, with comma",
        )
        val lines = file.file.readLines(Charsets.UTF_8).map { it.removePrefix("\uFEFF") }
        val row = lines.first { it.contains("Odd, name") }

        // Quoted, with internal quotes doubled.
        assertTrue(row.contains("\"Odd, name with \"\"quotes\"\"\""))
        assertTrue(lines.any { it == "# vehicle=Car, with comma" })
    }

    @Test
    fun `stored export reads samples back out of Room`() = runBlocking {
        val vehicleId = vehicleRepository.insertVehicle(VehicleEntity(name = "Golf", isDemo = false))
        val now = System.currentTimeMillis()
        database.telemetryDao().insertAll(
            listOf(
                TelemetryEntity(
                    vehicleId = vehicleId,
                    pid = 0x0C,
                    value = 900.0,
                    unit = "rpm",
                    status = "AVAILABLE",
                    source = "LIVE",
                    timestampMs = now,
                ),
                TelemetryEntity(
                    vehicleId = vehicleId,
                    pid = 0x05,
                    value = 88.0,
                    unit = "°C",
                    status = "AVAILABLE",
                    source = "LIVE",
                    timestampMs = now + 1_000,
                ),
            ),
        )

        val file = writer.exportStored(vehicleId, now - 60_000, now + 60_000)
        val lines = file.file.readLines(Charsets.UTF_8).map { it.removePrefix("\uFEFF") }
        val dataRows = lines.filterNot { it.startsWith("#") }.drop(1)

        assertEquals(2, dataRows.size)
        assertTrue(dataRows[0].contains("0C"))
        assertTrue(dataRows[1].contains("05"))
        assertTrue(lines.any { it == "# vehicle=Golf" })
    }

    @Test
    fun `stored export of an empty range still writes a valid header`() = runBlocking {
        val vehicleId = vehicleRepository.insertVehicle(VehicleEntity(name = "Empty", isDemo = false))
        val file = writer.exportStored(vehicleId, 0, 1)
        val lines = file.file.readLines(Charsets.UTF_8).map { it.removePrefix("\uFEFF") }

        val header = lines.first { !it.startsWith("#") }
        assertTrue(header.startsWith("timestamp,epoch_ms,pid,parameter"))
        assertEquals(5, lines.size) // 4 metadata lines (incl. units) + header
        assertTrue(lines.contains("# units=metric"))
    }
}
