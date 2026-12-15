package com.autopilot.obd.obd

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.autopilot.obd.analysis.FuelKind
import com.autopilot.obd.analysis.Sample
import com.autopilot.obd.communication.adapter.ConnectionManager
import com.autopilot.obd.communication.adapter.ObdAdapter
import com.autopilot.obd.communication.adapter.StreamObdAdapter
import com.autopilot.obd.core.common.AdapterInfo
import com.autopilot.obd.core.common.ConnectionMode
import com.autopilot.obd.database.AutoPilotDatabase
import com.autopilot.obd.diagnostics.monitor.MonitorTestService
import com.autopilot.obd.obd.elm327.ElmResponse
import com.autopilot.obd.obd.elm327.ElmResponseParser
import com.autopilot.obd.obd.services.ObdSessionController
import com.autopilot.obd.recording.RecordingManager
import com.autopilot.obd.telemetry.repository.TelemetryRepository
import com.autopilot.obd.testing.simulator.DemoObdAdapter
import com.autopilot.obd.testing.simulator.DemoScenario
import com.autopilot.obd.testing.simulator.DemoVehicleSimulator
import com.autopilot.obd.vehicle.profiles.SettingsRepository
import com.autopilot.obd.vehicle.repository.VehicleRepository
import com.autopilot.obd.vehicle.specs.SpecCatalog
import com.autopilot.obd.vehicle.specs.VehicleDnaService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.InputStream
import java.io.OutputStream

/** Faults from BUGS.md that only show with the real session controller, adapter stream or recorder. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
class SessionFixesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val room = Room.inMemoryDatabaseBuilder(context, AutoPilotDatabase::class.java).allowMainThreadQueries().build()
    private val telemetry = TelemetryRepository(room.telemetryDao(), room.supportedPidDao(), scope)
    private val vehicles = VehicleRepository(room.vehicleDao(), room.scanDao())
    private val recorder = RecordingManager(context, scope, room.recordingDao())
    private val session = ObdSessionController(
        scope, recorder, ConnectionManager(scope), vehicles, telemetry, SettingsRepository(context), VehicleDnaService(room.specDao()), null, room.specDao(),
    )

    @After fun tearDown() { scope.cancel(); room.close() }

    private fun demo(s: DemoScenario): DemoObdAdapter { session.prepareDemo(s); return DemoObdAdapter(DemoVehicleSimulator(s)) }

    /** A demo car that can stop answering the sensor search. */
    private class Deaf(private val inner: ObdAdapter) : ObdAdapter by inner {
        @Volatile var deaf = false
        override suspend fun sendCommand(command: String): String =
            if (deaf && command.startsWith("01") && command.length >= 4 && command.substring(2, 4).toInt(16) % 0x20 == 0) "NO DATA\r" else inner.sendCommand(command)
    }

    @Test fun connectingAnotherCarDropsTheOldCarsScan() = runBlocking { // B17, B32
        assertTrue(session.connect(demo(DemoScenario.PETROL_MISFIRE), ConnectionMode.DEMO).isSuccess)
        val first = session.session.value.vehicle!!.id
        assertTrue(session.runDiagnostics()!!.codeCount > 0)
        assertTrue(session.connect(demo(DemoScenario.DIESEL_NORMAL), ConnectionMode.DEMO).isSuccess)
        assertNull(session.session.value.lastScan)
        val second = session.session.value.vehicle!!.id
        assertNotEquals(first, second)
        delay(1_500)
        val mark = System.currentTimeMillis()
        delay(2_000)
        session.disconnect()
        assertTrue("the old car's polling has stopped", telemetry.samplesInRange(first, mark, Long.MAX_VALUE).isEmpty())
        assertTrue(telemetry.samplesInRange(second, mark, Long.MAX_VALUE).isNotEmpty())
    }

    @Test fun switchingCarsMovesTheReadings() = runBlocking { // B57, B65
        session.connect(demo(DemoScenario.PETROL_NORMAL), ConnectionMode.DEMO)
        val old = session.session.value.vehicle!!
        val id = vehicles.insertVehicle(old.copy(id = 0, name = "Other car", vin = null))
        delay(1_000)
        session.setVehicle(vehicles.findVehicle(id)!!)
        delay(1_500)
        val mark = System.currentTimeMillis()
        delay(2_500)
        session.disconnect()
        assertTrue(telemetry.samplesInRange(old.id, mark, Long.MAX_VALUE).isEmpty())
        assertTrue(telemetry.samplesInRange(id, mark, Long.MAX_VALUE).isNotEmpty())
    }

    @Test fun failedSensorSearchKeepsTheOldList() = runBlocking { // B29
        val a = Deaf(demo(DemoScenario.PETROL_NORMAL))
        session.connect(a, ConnectionMode.DEMO)
        val before = session.session.value.supportedPids
        assertTrue(before.size > 20)
        a.deaf = true
        session.rediscoverPids()
        assertEquals(before, session.session.value.supportedPids)
        assertTrue(session.session.value.warnings.any { "previous sensor list" in it })
        session.disconnect()
    }

    @Test fun reopenedRecordingKeepsFuelWithoutAirflowSensor() = runBlocking { // B42
        recorder.start(1, "Car", "LIVE", FuelKind.PETROL, 1.498)
        val id = recorder.state.value.sessionId!!
        val t0 = System.currentTimeMillis()
        for (i in 0 until 600) {
            val t = t0 + i * 500L
            listOf(0x0C to 2000.0, 0x0D to 60.0, 0x0B to 45.0, 0x0F to 35.0, 0x05 to 90.0).forEach { (p, v) -> recorder.offer(Sample(p, t, v)) }
        }
        recorder.stop()
        val replay = recorder.analyse(id)!!.first
        assertNotNull(replay.derived.fuelUsedL)
        assertTrue("${replay.derived.fuelUsedL}", replay.derived.fuelUsedL!! > 0.05)
    }

    /** A link whose read blocks until the stream is closed, like a Bluetooth or Wi-Fi socket. */
    private class Socket : StreamObdAdapter("s", "s", "s") {
        override val endpointDescription = "s"
        @Volatile var writer: Thread? = null
        @Volatile var quietOnce = true
        private val lock = Object()
        @Volatile private var closed = false
        private var pending = 0
        override suspend fun getAdapterInfo() = AdapterInfo(name = "s")
        override suspend fun openStreams(): Pair<InputStream, OutputStream> = object : InputStream() {
            override fun read(): Int = error("unused")
            override fun read(b: ByteArray, off: Int, len: Int): Int = synchronized(lock) {
                if (quietOnce) { quietOnce = false; throw java.net.SocketTimeoutException("quiet") }
                while (!closed && pending == 0) runCatching { lock.wait() }
                if (closed) return -1
                pending = 0
                b[off] = 'O'.code.toByte(); b[off + 1] = 'K'.code.toByte(); b[off + 2] = '>'.code.toByte(); 3
            }
        } to object : OutputStream() {
            override fun write(b: Int) = Unit
            override fun write(b: ByteArray) { writer = Thread.currentThread(); synchronized(lock) { pending++; lock.notifyAll() } }
        }
        override suspend fun closeStreams() { synchronized(lock) { closed = true; lock.notifyAll() } }
    }

    @Test fun writesLeaveTheCallersThreadAndDisconnectNeverHangs() = runBlocking { // B24, B25
        val s = Socket()
        s.connect()
        delay(200)
        assertTrue("a quiet moment does not close the link", s.isOpen)
        assertEquals("OK", s.sendCommand("ATZ").trim())
        assertNotEquals("network writes are not allowed on the main thread", Thread.currentThread(), s.writer)
        withTimeout(3_000) { s.disconnect() }
        assertFalse(s.isOpen)
    }

    @Test fun olderCarsAndCompactHeadersAreUnderstood() { // B26, B30
        assertTrue(ElmResponseParser.parse("BUS INIT: ...OK\r41 00 BE 3E B8 11\r\r") is ElmResponse.Data)
        assertTrue(ElmResponseParser.parse("BUS INIT: ...ERROR\r") is ElmResponse.BusError)
        val f = ElmResponseParser.parse("7E8064100BE3EB811\r7E906410080000001\r") as ElmResponse.Data
        assertEquals(listOf("7E8", "7E9"), f.frames.map { it.header })
    }

    @Test fun monitorResultsAreHonest() { // B21, B22
        val never = MonitorTestService.parseRecords(intArrayOf(0x46, 0x21, 0x80, 0x24, 0, 0, 0, 0, 0, 0)).single()
        assertTrue(never.notRun)
        val litres = MonitorTestService.parseRecords(intArrayOf(0x46, 0x3D, 0x80, 0x3F, 0, 100, 0, 0, 1, 0)).single()
        assertEquals("L", litres.unit)
        assertEquals(1.0, litres.value!!, 1e-9)
    }

    @Test fun catalogFiguresWereCorrected() { // B58
        fun car(model: String, part: String, year: Int) = SpecCatalog.entries.first { it.model == model && part in it.variant && it.covers(year) }.specs
        assertEquals(174.6, car("Fortuner", "2.8", 2018).maxPowerHp!!, 0.1)
        assertEquals(201.2, car("Fortuner", "2.8", 2022).maxPowerHp!!, 0.1)
        assertEquals(370.0, car("Scorpio-N", "diesel MT", 2023).maxTorqueNm!!, 0.1)
        assertEquals(400.0, car("Scorpio-N", "diesel AT", 2023).maxTorqueNm!!, 0.1)
        assertEquals(300.0, car("Thar", "petrol MT", 2022).maxTorqueNm!!, 0.1)
        assertEquals(17.4, car("Creta", "petrol MT", 2024).ratedCombinedKmpl!!, 0.01)
    }

    @Test fun onlyOldTripRecordingsAreRemoved() = runBlocking {
        val dao = room.recordingDao()
        suspend fun session(at: Long, auto: Boolean) = dao.insertSession(
            com.autopilot.obd.database.entities.RecordingSessionEntity(vehicleId = 1, vehicleName = "Car", startedAtMs = at, endedAtMs = at + 1, source = "LIVE", auto = auto),
        ).also { dao.insertSamples(listOf(com.autopilot.obd.database.entities.RecordingSampleEntity(sessionId = it, pid = 0x0C, timestampMs = at, value = 800.0))) }
        val autos = (1..5).map { session(it * 1000L, auto = true) }
        val mine = session(500L, auto = false)
        val trip = com.autopilot.obd.database.entities.TripEntity(
            vehicleId = 1, vehicleName = "Car", startedAtMs = 1, endedAtMs = 2, distanceKm = 5.0, fuelUsed = null, fuelUnit = "L", cost = null,
            economy = null, efficiencyPct = null, ecoScore = 80, healthScore = null, idleSeconds = 0, idleWaste = null, maxSpeedKph = null,
            harshAccelerations = 0, harshBrakes = 0, events = "", highlight = "", tip = "", source = "LIVE",
        )
        val specs = room.specDao()
        val kept = specs.insertTrip(trip.copy(recordingId = autos[0], keep = true))
        val dropped = specs.insertTrip(trip.copy(recordingId = autos[1]))
        assertEquals(2, recorder.pruneTripRecordings(2))
        val left = dao.observeSessions().first().map { it.id }.toSet()
        assertEquals("newest two, the kept one and the user's own", setOf(autos[4], autos[3], autos[0], mine), left)
        assertEquals(autos[0], specs.trip(kept)!!.recordingId)
        assertNull("the trip stays but loses the link", specs.trip(dropped)!!.recordingId)
        assertEquals(0, dao.sampleCount(autos[1]))
    }

    @Test fun aTripRecordsItselfAndATooShortOneLeavesNothingBehind() = runBlocking {
        assertTrue(session.connect(demo(DemoScenario.PETROL_NORMAL), ConnectionMode.DEMO).isSuccess)
        withTimeout(20_000) { while (!(recorder.state.value.active && recorder.state.value.auto)) delay(100) }
        val id = recorder.state.value.sessionId!!
        assertTrue(room.recordingDao().session(id)!!.auto)
        session.disconnect()
        withTimeout(10_000) { while (recorder.state.value.active || room.recordingDao().session(id) != null) delay(100) }
        assertTrue("a few seconds of engine running is not a trip", room.specDao().observeTrips(10).first().isEmpty())
    }

    @Test fun theDemoNeverReplacesTheSavedAdapter() = runBlocking {
        val settings = SettingsRepository(context)
        settings.setLastAdapter(null, null)
        val inner = demo(DemoScenario.PETROL_NORMAL)
        val wifi = object : ObdAdapter by inner {
            override val id = "tcp://192.168.0.10:35000"
            override val displayName = "Wi-Fi ELM327 (192.168.0.10:35000)"
        }
        assertTrue(session.connect(wifi, ConnectionMode.WIFI).isSuccess)
        session.disconnect()
        assertTrue(session.connect(demo(DemoScenario.DIESEL_NORMAL), ConnectionMode.DEMO).isSuccess)
        session.disconnect()
        val saved = com.autopilot.obd.obd.services.SavedAdapter.from(settings.settings.first())
        assertEquals(com.autopilot.obd.obd.services.SavedAdapter("tcp://192.168.0.10:35000", ConnectionMode.WIFI, "Wi-Fi ELM327 (192.168.0.10:35000)"), saved)
        settings.setLastAdapter(null, null)
    }

    @Test fun theUsersOwnRecordingIsNeverStoppedByATrip() = runBlocking {
        assertTrue(session.connect(demo(DemoScenario.PETROL_NORMAL), ConnectionMode.DEMO).isSuccess)
        session.startRecording()
        val mine = recorder.state.value.sessionId!!
        assertFalse(recorder.state.value.auto)
        withTimeout(20_000) { while (!session.tripActive.value) delay(100) }
        delay(500)
        assertEquals("the trip uses the running recording", mine, recorder.state.value.sessionId)
        session.disconnect()
        delay(1_000)
        assertNotNull("ending the trip does not delete the user's recording", room.recordingDao().session(mine))
    }
}
