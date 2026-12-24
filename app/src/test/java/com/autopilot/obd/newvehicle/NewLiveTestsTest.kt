package com.autopilot.obd.newvehicle

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.autopilot.obd.communication.adapter.ConnectionManager
import com.autopilot.obd.core.common.ConnectionMode
import com.autopilot.obd.database.AutoPilotDatabase
import com.autopilot.obd.database.entities.NewVehicleEntity
import com.autopilot.obd.inspection.CheckStatus
import com.autopilot.obd.inspection.EngineStage
import com.autopilot.obd.inspection.LiveTests
import com.autopilot.obd.obd.services.ObdSessionController
import com.autopilot.obd.recording.RecordingManager
import com.autopilot.obd.telemetry.repository.TelemetryRepository
import com.autopilot.obd.testing.simulator.DemoDriver
import com.autopilot.obd.testing.simulator.DemoObdAdapter
import com.autopilot.obd.testing.simulator.DemoScenario
import com.autopilot.obd.testing.simulator.DemoVehicleSimulator
import com.autopilot.obd.ui.i18n.Lang
import com.autopilot.obd.vehicle.profiles.SettingsRepository
import com.autopilot.obd.vehicle.repository.VehicleRepository
import com.autopilot.obd.vehicle.specs.VehicleDnaService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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

/** The measured tests from the start button to the saved report, on simulated cars and in real time. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
class NewLiveTestsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val room = Room.inMemoryDatabaseBuilder(context, AutoPilotDatabase::class.java).allowMainThreadQueries().build()
    private val session = ObdSessionController(
        scope, RecordingManager(context, scope, room.recordingDao()), ConnectionManager(scope), VehicleRepository(room.vehicleDao(), room.scanDao()),
        TelemetryRepository(room.telemetryDao(), room.supportedPidDao(), scope), SettingsRepository(context), VehicleDnaService(room.specDao()), null, room.specDao(),
    )
    private val live = LiveTests(session)
    private val c = NewVehicleController(context, scope, room.newVehicleDao(), session, live)

    @Before fun english() = Lang.set("en")
    @After fun tearDown() { Lang.set(""); scope.cancel(); DemoDriver.ask = null; room.close() }

    private suspend fun new(fuel: NewFuel = NewFuel.PETROL) = c.create(NewVehicleEntity(createdAtMs = 0, updatedAtMs = 0, title = "x", kind = "CAR", fuel = fuel.name))
    private suspend fun find(id: Long) = room.newVehicleDao().find(id)!!
    private suspend fun lines(id: Long) = find(id).report().lines.associateBy { it.id }

    private suspend fun connect(s: DemoScenario) {
        session.prepareDemo(s)
        assertTrue(session.connect(DemoObdAdapter(DemoVehicleSimulator(s)), ConnectionMode.DEMO).isSuccess)
    }

    private suspend fun finished(limitMs: Long = 60_000) = withTimeout(limitMs) { while (c.test.value.active) delay(50) }

    @Test fun theWholeEngineTestFindsTheMisfire() = runBlocking {
        connect(DemoScenario.PETROL_MISFIRE)
        val id = new()
        c.startTest(id, NewTest.ENGINE)
        val seen = linkedSetOf<EngineStage>()
        withTimeout(170_000) { while (c.test.value.active) { c.test.value.stage?.let(seen::add); delay(50) } }
        assertNull(c.message.value, c.message.value)
        assertEquals(EngineStage.entries, seen.toList())
        val l = lines(id)
        for (k in listOf(NewTests.COLD, NewTests.REST, NewTests.CRANK, NewTests.CHARGE, NewTests.TEMPERATURE)) assertEquals("$k: ${l[k]!!.detail}", CheckStatus.GOOD, l[k]!!.status)
        assertEquals(l[NewTests.MISFIRE]!!.detail, CheckStatus.PROBLEM, l[NewTests.MISFIRE]!!.status)
        assertTrue(l[NewTests.MISFIRE]!!.detail, "Cylinder 3" in l[NewTests.MISFIRE]!!.detail)
        assertTrue("the idle was measured: ${l[NewTests.IDLE]!!.detail}", l[NewTests.IDLE]!!.status.judged)
        assertTrue(find(id).isDemo)
        assertNull("the demo car drives on", DemoDriver.ask)
    }

    @Test fun aWeakBatteryIsFoundAndAnEarlyEndIsSaved() = runBlocking {
        connect(DemoScenario.PETROL_LOW_VOLTAGE)
        val id = new()
        c.startTest(id, NewTest.ENGINE)
        withTimeout(60_000) { while (c.test.value.stage != EngineStage.WARM_UP) delay(50) }
        c.endTest()
        finished()
        val l = lines(id)
        assertEquals(l[NewTests.REST]!!.detail, CheckStatus.PROBLEM, l[NewTests.REST]!!.status)
        assertEquals(l[NewTests.CRANK]!!.detail, CheckStatus.PROBLEM, l[NewTests.CRANK]!!.status)
        assertEquals("the idle was never reached", CheckStatus.NOT_CHECKED, l[NewTests.IDLE]!!.status)
        assertEquals(CheckStatus.NOT_CHECKED, l[NewTests.MISFIRE]!!.status)
    }

    @Test fun pedalAndSensorsRunOnTheDemoCar() = runBlocking {
        connect(DemoScenario.PETROL_NORMAL)
        val id = new()
        c.recheck(id, NewTests.PEDAL, true)
        c.startTest(id, NewTest.PEDAL)
        assertTrue(c.test.value.active)
        assertFalse("one test at a time, for both checks", live.claim())
        finished()
        assertNull(c.message.value, c.message.value)
        assertEquals(lines(id)[NewTests.PEDAL]!!.detail, CheckStatus.GOOD, lines(id)[NewTests.PEDAL]!!.status)
        assertNull("a new measurement needs a new confirmation", NewJson.rechecks(find(id).rechecks)[NewTests.PEDAL])
        c.startTest(id, NewTest.SENSORS)
        finished()
        assertNull(c.message.value, c.message.value)
        for (k in listOf(NewTests.FRONT_O2, NewTests.CATALYST)) assertEquals("$k: ${lines(id)[k]!!.detail}", CheckStatus.GOOD, lines(id)[k]!!.status)
        assertNotNull("both tests are kept", TestValues.parse(find(id).tests).pedal)
        c.clearScan(id)
        assertEquals("{}", find(id).tests)
    }

    @Test fun refusalsAndCancelSaveNothing() = runBlocking {
        val id = new()
        c.startTest(id, NewTest.PEDAL)
        finished()
        assertTrue(c.message.value!!, "Connect" in c.message.value!!)
        connect(DemoScenario.PETROL_NORMAL)
        c.startTest(id, NewTest.ENGINE)
        delay(1_000)
        c.cancelTest()
        finished()
        assertEquals("{}", find(id).tests)
        assertTrue("the car is free again", live.claim())
        c.startTest(id, NewTest.PEDAL)
        assertTrue(c.message.value!!, "Another test" in c.message.value!!)
        live.release()
        // A check that belongs to another car.
        c.edit(id) { it.copy(vehicleId = 999) }
        c.startTest(id, NewTest.PEDAL)
        finished()
        assertTrue(c.message.value!!, "Another car" in c.message.value!!)
        assertEquals("{}", find(id).tests)
    }

    @Test fun aShortDriveIsSavedButProvesNothing() = runBlocking {
        connect(DemoScenario.DIESEL_NORMAL)
        val id = new(NewFuel.DIESEL)
        c.setManual(id, true)
        c.startTest(id, NewTest.DRIVE)
        withTimeout(20_000) { while (c.test.value.drive == null) delay(20) }
        delay(3_000)
        c.endTest()
        finished()
        val v = TestValues.parse(find(id).tests)
        assertEquals(true, v.manual)
        assertTrue("scanned again at the end", v.drive!!.scanned)
        val l = lines(id)
        for (k in listOf(NewTests.DRIVE_WARNINGS, NewTests.DRIVE_CODES, NewTests.DRIVE_RAIL)) assertFalse("$k is not good", l[k]!!.status == CheckStatus.GOOD)
    }
}
