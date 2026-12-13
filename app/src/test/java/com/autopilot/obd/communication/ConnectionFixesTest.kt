package com.autopilot.obd.communication

import android.bluetooth.BluetoothGattCharacteristic
import com.autopilot.obd.communication.adapter.AdapterTimeouts
import com.autopilot.obd.communication.adapter.ConnectionManager
import com.autopilot.obd.communication.adapter.ObdAdapter
import com.autopilot.obd.communication.ble.BleObdAdapter
import com.autopilot.obd.core.common.AdapterInfo
import com.autopilot.obd.core.common.ConnectionState
import com.autopilot.obd.core.common.DataStatus
import com.autopilot.obd.core.errors.ObdError
import com.autopilot.obd.core.errors.ObdException
import com.autopilot.obd.obd.commands.CommandQueue
import com.autopilot.obd.obd.elm327.Elm327Client
import com.autopilot.obd.obd.services.ObdSessionController
import com.autopilot.obd.telemetry.scheduler.TelemetryScheduler
import com.autopilot.obd.testing.simulator.DemoObdAdapter
import com.autopilot.obd.testing.simulator.DemoScenario
import com.autopilot.obd.testing.simulator.DemoVehicleSimulator
import com.autopilot.obd.vehicle.vin.Vin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Connection faults from BUGS.md, run against scripted adapters. */
class ConnectionFixesTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After fun tearDown() = scope.cancel()

    /** Answers through [reply]; counts commands and disconnects. */
    private open class Fake(private val reply: suspend (String) -> String) : ObdAdapter {
        override val id = "f"; override val displayName = "f"; override val modeLabel = "f"; override val endpointDescription = "f"
        override var isOpen = false
        @Volatile var sent = 0
        @Volatile var closed = 0
        private val state = MutableStateFlow(ConnectionState.CONNECTED)
        override fun connectionState() = state
        override suspend fun connect() { isOpen = true }
        override suspend fun disconnect() { isOpen = false; closed++ }
        override suspend fun getAdapterInfo() = AdapterInfo(name = "f")
        override suspend fun sendCommand(command: String): String { sent++; return reply(command) }
    }

    private val elm: suspend (String) -> String = { c ->
        when {
            c == "ATZ" -> "ELM327 v1.5"
            c == "0100" -> "4100BE3EB813"
            c == "ATDPN" -> "A6"
            c.startsWith("AT") -> "OK"
            c.startsWith("010C") -> "410C0FA0"
            else -> "NO DATA"
        }
    }

    @Test fun silentDeviceFailsCleanlyInsteadOfHanging() = runBlocking { // B28
        val a = Fake { throw ObdException(ObdError.Timeout(it)) }
        val m = ConnectionManager(scope)
        val e = runCatching { m.connect(a) }.exceptionOrNull() as ObdException
        assertTrue(e.error.userMessage, "never answered" in e.error.userMessage)
        assertEquals(ConnectionState.ERROR, m.state.value)
        assertEquals(1, a.closed)
    }

    @Test fun oneMissedSetupReplyDoesNotStopTheConnection() = runBlocking { // B28
        var first = true
        val m = ConnectionManager(scope)
        m.connect(Fake { c -> if (c == "ATZ" && first) { first = false; throw ObdException(ObdError.Timeout(c)) } else elm(c) })
        assertEquals(ConnectionState.CONNECTED, m.state.value)
        m.disconnect()
    }

    @Test fun cancelledConnectReleasesTheAdapter() = runBlocking { // B28
        val a = Fake { delay(60_000); "" }
        val m = ConnectionManager(scope)
        val job = launch(Dispatchers.Default) { m.connect(a, AdapterTimeouts()) }
        delay(200)
        job.cancel(); job.join()
        assertEquals(1, a.closed)
        assertEquals(ConnectionState.DISCONNECTED, m.state.value)
    }

    @Test fun pollingWaitsWhileTheLinkIsRebuilt() = runBlocking { // B27
        val a = Fake(elm)
        var paused = false
        val s = TelemetryScheduler(Elm327Client(a, CommandQueue(1_000))) { paused }
        s.configure(setOf(0x0C)); s.start(scope)
        delay(600)
        assertEquals(1000.0, s.readings.value[0x0C]!!.value!!, 0.0)
        paused = true
        delay(300)
        val before = a.sent
        delay(700)
        assertEquals(before, a.sent)
        paused = false
        delay(600)
        assertTrue(a.sent > before)
        s.stop()
    }

    /** An adapter that loses power and refuses the first [refusals] attempts to come back. */
    private fun flaky(refusals: Int): Fake = object : Fake(elm) {
        var tries = 0
        override suspend fun connect() { if (tries++ in 1..refusals) throw ObdException(ObdError.Transport("refused")) else isOpen = true }
    }

    @Test fun longerDropsRecoverWithoutReportingAnError() = runBlocking { // B56, B69
        val a = flaky(3)
        val m = ConnectionManager(scope)
        m.connect(a)
        val seen = java.util.concurrent.CopyOnWriteArrayList<ConnectionState>()
        val job = scope.launch { m.state.collect { seen += it } }
        a.isOpen = false
        kotlinx.coroutines.withTimeout(25_000) { while (ConnectionState.RECONNECTING !in seen || m.state.value != ConnectionState.CONNECTED) delay(100) }
        job.cancel()
        assertEquals(listOf(ConnectionState.CONNECTED, ConnectionState.RECONNECTING, ConnectionState.CONNECTED), seen.toList())
    }

    @Test fun givesUpOnceWhenTheAdapterStaysAway() = runBlocking { // B56
        val a = flaky(Int.MAX_VALUE - 1)
        val m = ConnectionManager(scope, retryForMs = 2_000)
        m.connect(a)
        a.isOpen = false
        kotlinx.coroutines.withTimeout(15_000) { while (m.state.value != ConnectionState.ERROR) delay(100) }
        delay(4_000)
        assertEquals(ConnectionState.ERROR, m.state.value)
    }

    @Test fun oldReadingsAreMarkedStale() = runBlocking { // B46
        val s = TelemetryScheduler(Elm327Client(Fake(elm), CommandQueue(1_000)))
        s.configure(setOf(0x0C)); s.start(scope)
        delay(400)
        s.stop()
        assertEquals(DataStatus.AVAILABLE, s.readings.value[0x0C]!!.status)
        delay(900)
        s.refreshFreshness(staleAfterMs = 100)
        assertEquals(DataStatus.STALE, s.readings.value[0x0C]!!.status)
    }

    @Test fun bleWriteTypeFollowsTheCharacteristic() { // B31
        val w = BluetoothGattCharacteristic.PROPERTY_WRITE
        val n = BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
        val def = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        val no = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        assertEquals(def, BleObdAdapter.chooseWriteType(w, preferNoResponse = true))
        assertEquals(no, BleObdAdapter.chooseWriteType(n, preferNoResponse = false))
        assertEquals(no, BleObdAdapter.chooseWriteType(w or n, preferNoResponse = true))
        assertEquals(def, BleObdAdapter.chooseWriteType(w or n, preferNoResponse = false))
    }

    @Test fun carsWithoutVinAreToldApartBySensors() { // B52
        val swift = (1..20).toSet()
        assertTrue(ObdSessionController.sameCar(swift, swift - 3))
        assertFalse(ObdSessionController.sameCar(swift, (12..40).toSet()))
        assertTrue("nothing known yet", ObdSessionController.sameCar(emptySet(), swift))
    }

    @Test fun modelYearOnlyWhereTheLawDefinesIt() { // B59
        assertNull(Vin.check("MAKGM667AKN000001").modelYear)
        assertEquals("MG Motor India", Vin.maker("MZ7"))
        assertEquals("Citroën India", Vin.maker("MZZ"))
        assertEquals("India", Vin.check("MZBFC81ALLN000001").country)
        assertEquals(1989, Vin.check("1M8GDM9AXKP042788", now = 2026).modelYear)
        assertEquals("letter in position 7 means 2010 or later", 2019, Vin.check("1HGCV1F30KA000001", now = 2026).modelYear)
    }

    @Test fun demoCarConnects() = runBlocking { // B9, B14: the simulator speaks the same protocol as a car
        for (scenario in DemoScenario.entries) {
            val m = ConnectionManager(scope)
            val r = m.connect(DemoObdAdapter(DemoVehicleSimulator(scenario)))
            assertNotNull(scenario.name, r.protocol)
            m.disconnect()
        }
    }
}
