package com.autopilot.obd.inspection

import android.content.Context
import android.graphics.Bitmap
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.autopilot.obd.communication.adapter.ConnectionManager
import com.autopilot.obd.core.common.ConnectionMode
import com.autopilot.obd.database.AutoPilotDatabase
import com.autopilot.obd.obd.services.ObdSessionController
import com.autopilot.obd.recording.RecordingManager
import com.autopilot.obd.telemetry.repository.TelemetryRepository
import com.autopilot.obd.testing.simulator.DemoObdAdapter
import com.autopilot.obd.testing.simulator.DemoScenario
import com.autopilot.obd.testing.simulator.DemoVehicleSimulator
import com.autopilot.obd.vehicle.profiles.SettingsRepository
import com.autopilot.obd.vehicle.repository.VehicleRepository
import com.autopilot.obd.vehicle.specs.VehicleDnaService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Saving, photos and copying from a (simulated) car, with the real session controller and database. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
class InspectionControllerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val room = Room.inMemoryDatabaseBuilder(context, AutoPilotDatabase::class.java).allowMainThreadQueries().build()
    private val session = ObdSessionController(
        scope, RecordingManager(context, scope, room.recordingDao()), ConnectionManager(scope), VehicleRepository(room.vehicleDao(), room.scanDao()),
        TelemetryRepository(room.telemetryDao(), room.supportedPidDao(), scope), SettingsRepository(context), VehicleDnaService(room.specDao()), null, room.specDao(),
    )
    private val c = InspectionController(context, scope, room.inspectionDao(), session)

    @After fun tearDown() { scope.cancel(); room.close() }

    private suspend fun connect(s: DemoScenario) {
        session.prepareDemo(s)
        assertTrue(session.connect(DemoObdAdapter(DemoVehicleSimulator(s)), ConnectionMode.DEMO).isSuccess)
    }

    private suspend fun find(id: Long) = room.inspectionDao().find(id)!!
    private suspend fun car(id: Long) = InspectionJson.carChecks(find(id).carChecks)

    private suspend fun scan(id: Long) {
        c.scan(id)
        withTimeout(60_000) { while (car(id)[CarChecks.CODES]?.status?.judged != true || c.scanning.value) delay(50) }
    }

    @Test fun answersSurviveParallelSaves() = runBlocking {
        val id = c.create("a")
        Checklist.items.map { item -> async(Dispatchers.Default) { c.answer(id, item.id) { it.copy(status = CheckStatus.GOOD, note = "n \"${item.id}\"") } } }.awaitAll()
        val saved = InspectionJson.answers(find(id).answers)
        assertEquals(Checklist.items.size, saved.size)
        assertEquals("n \"flood\"", saved["flood"]!!.note)
        assertEquals("no car was read, so no result", Verdict.NOT_FINISHED, find(id).report().verdict)
    }

    @Test fun damagedOrNewerDataDoesNotCrash() {
        assertTrue(InspectionJson.answers("not json").isEmpty())
        assertTrue(InspectionJson.answers("""{"from_a_newer_version":{"s":"GOOD"}}""").isEmpty())
        assertTrue(InspectionJson.carChecks("""{"car.future":{"s":"GOOD"}}""").isEmpty())
        assertEquals(CheckStatus.NOT_CHECKED, InspectionJson.answers("""{"flood":{"s":"??"}}""")["flood"]!!.status)
    }

    @Test fun aFaultyCarIsReadAndAnotherCarIsRefused() = runBlocking {
        connect(DemoScenario.PETROL_MISFIRE)
        val id = c.create("misfire")
        scan(id)
        val first = find(id)
        assertEquals(CheckStatus.PROBLEM, car(id)[CarChecks.CODES]!!.status)
        assertTrue("marked as demo", first.isDemo)
        assertNotNull(first.vehicleId)

        connect(DemoScenario.DIESEL_NORMAL)
        assertNotNull(c.blockedReason(first))
        c.capture(id, InspectionStep.START)
        c.capture(id, InspectionStep.IDLE)
        assertEquals("nothing from the other car", first.carChecks, find(id).carChecks)

        val other = c.create("diesel")
        scan(other)
        assertEquals(CheckStatus.GOOD, car(other)[CarChecks.CODES]!!.status)
    }

    @Test fun typedNumbersAreComparedAgainWhenChanged() = runBlocking {
        connect(DemoScenario.PETROL_NORMAL)
        val id = c.create("vin")
        scan(id)
        c.updateDetails(id) { it.copy(paperVin = "WRONGNUMBER") }
        assertEquals(CheckStatus.PROBLEM, car(id)[CarChecks.VIN]!!.status)
        session.disconnect()
        c.updateDetails(id) { it.copy(paperVin = DemoScenario.PETROL_NORMAL.vin) }
        assertEquals("a corrected typo clears the alarm, even offline", CheckStatus.GOOD, car(id)[CarChecks.VIN]!!.status)
    }

    @Test fun testDriveRunsAndIsSaved() = runBlocking {
        connect(DemoScenario.PETROL_NORMAL)
        val id = c.create("drive")
        c.edit(id) { it.copy(gearbox = "MANUAL") }
        c.startDrive(id)
        withTimeout(10_000) { while (!c.drive.value.active) delay(20) }
        delay(3_000)
        c.finishDrive()
        withTimeout(60_000) { while (c.drive.value.active) delay(50) }
        val r = car(id)
        assertNotNull(r[CarChecks.DRIVE_COOLING])
        assertEquals("three seconds is no test drive", CheckStatus.NOT_CHECKED, r[CarChecks.DRIVE_CODES]!!.status)
    }

    @Test fun driveNeedsAConnection() = runBlocking {
        val id = c.create("x")
        c.startDrive(id)
        withTimeout(5_000) { while (c.message.value == null) delay(20) }
        assertFalse(c.drive.value.active)
    }

    @Test fun photosAreKeptRemovedAndDeletedWithTheInspection() = runBlocking {
        val id = c.create("p")
        fun shot() = c.newPhotoFile(id, "rust").also { f -> f.outputStream().use { Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 80, it) } }
        val a = shot(); delay(5); val b = shot()
        c.keepPhoto(id, "rust", a)
        c.keepPhoto(id, "rust", b)
        assertEquals(listOf(a.name, b.name), InspectionJson.answers(find(id).answers)["rust"]!!.photos)
        c.removePhoto(id, "rust", a.name)
        assertFalse(a.exists())
        assertTrue(b.exists())
        c.delete(id)
        assertNull(room.inspectionDao().find(id))
        assertFalse(b.exists())
    }
}
