package com.autopilot.obd.newvehicle

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.autopilot.obd.communication.adapter.ConnectionManager
import com.autopilot.obd.core.common.ConnectionMode
import com.autopilot.obd.database.AutoPilotDatabase
import com.autopilot.obd.database.entities.NewVehicleEntity
import com.autopilot.obd.inspection.CheckStatus
import com.autopilot.obd.obd.services.ObdSessionController
import com.autopilot.obd.recording.RecordingManager
import com.autopilot.obd.telemetry.repository.TelemetryRepository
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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Saving, photos, stamps and a scan of a (simulated) car, with the real session controller and database. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NewVehicleControllerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val room = Room.inMemoryDatabaseBuilder(context, AutoPilotDatabase::class.java).allowMainThreadQueries().build()
    private val session = ObdSessionController(
        scope, RecordingManager(context, scope, room.recordingDao()), ConnectionManager(scope), VehicleRepository(room.vehicleDao(), room.scanDao()),
        TelemetryRepository(room.telemetryDao(), room.supportedPidDao(), scope), SettingsRepository(context), VehicleDnaService(room.specDao()), null, room.specDao(),
    )
    private val c = NewVehicleController(context, scope, room.newVehicleDao(), session)

    @Before fun english() = Lang.set("en")
    @After fun tearDown() { Lang.set(""); scope.cancel(); room.close() }

    private suspend fun new(title: String) = c.create(NewVehicleEntity(createdAtMs = 0, updatedAtMs = 0, title = title))
    private suspend fun find(id: Long) = room.newVehicleDao().find(id)!!

    private suspend fun connect(s: DemoScenario) {
        session.prepareDemo(s)
        assertTrue(session.connect(DemoObdAdapter(DemoVehicleSimulator(s)), ConnectionMode.DEMO).isSuccess)
    }

    private suspend fun scan(id: Long) {
        c.scan(id)
        withTimeout(60_000) { while (c.scanning.value) delay(50) }
    }

    private suspend fun shoot(id: Long, item: String, w: Int = 800, h: Int = 600): String {
        val file = c.newPhotoFile(id, item)
        file.outputStream().use { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        c.keepPhoto(id, item, file)
        return NewJson.answers(find(id).answers)[item]!!.photos.last()
    }

    @Test fun answersSurviveParallelSaves() = runBlocking {
        val id = new("a")
        NewChecklist.items.map { i -> async(Dispatchers.Default) { c.answer(id, i.id) { it.copy(status = CheckStatus.GOOD, note = "n \"${i.id}\"") } } }.awaitAll()
        val saved = NewJson.answers(find(id).answers)
        assertEquals(NewChecklist.items.size, saved.size)
        assertEquals("n \"vin\"", saved["vin"]!!.note)
    }

    @Test fun aChangedAnswerTakesTheRepairedMarkBack() = runBlocking {
        val id = new("a")
        c.answer(id, "vin") { it.copy(status = CheckStatus.PROBLEM) }
        c.recheck(id, "vin", true)
        c.answer(id, "vin") { it.copy(note = "a note changes nothing") }
        assertEquals(true, NewJson.rechecks(find(id).rechecks)["vin"])
        c.answer(id, "vin") { it.copy(status = CheckStatus.WATCH) }
        assertNull(NewJson.rechecks(find(id).rechecks)["vin"])
    }

    @Test fun aScanIsSavedAndAnotherCarIsRefused() = runBlocking {
        val id = new("misfire")
        scan(id)
        assertNotNull("not connected", c.message.value)
        assertEquals("{}", find(id).scan)
        connect(DemoScenario.PETROL_MISFIRE)
        scan(id)
        val v = find(id)
        assertTrue(v.isDemo)
        val lines = v.report().lines.associateBy { it.id }
        assertEquals(CheckStatus.PROBLEM, lines[NewScan.CODES]!!.status)
        assertTrue(lines[NewScan.CODES]!!.detail, "P0303" in lines[NewScan.CODES]!!.detail)
        assertEquals("the VIN is compared after it was typed", CheckStatus.NOT_CHECKED, lines[NewScan.VIN]!!.status)
        c.edit(id) { it.copy(vin = DemoScenario.PETROL_MISFIRE.vin) }
        assertEquals(CheckStatus.GOOD, find(id).report().lines.first { it.id == NewScan.VIN }.status)

        connect(DemoScenario.DIESEL_NORMAL)
        c.clearMessage()
        val before = find(id).scan
        scan(id)
        assertEquals("nothing from the other car", before, find(id).scan)
        assertTrue(c.message.value!!, "Another car" in c.message.value!!)
        c.clearScan(id)
        scan(id)
        assertNotEquals("after removing the scan the right car can be read", "{}", find(id).scan)
        assertEquals(CheckStatus.GOOD, find(id).report().lines.first { it.id == NewScan.CODES }.status)
    }

    @Test fun photosAreStampedOnACopyAndDeletedWithTheCheck() = runBlocking {
        val id = new("p")
        c.edit(id) { it.copy(vin = "MA3FJEB1S00123456") }
        val name = shoot(id, "r.paint")
        val original = c.photo(id, name)
        assertTrue("the moment is in the name", System.currentTimeMillis() - PhotoStamp.takenAt(name)!! in 0..60_000)
        assertEquals("VIN MA3FJEB1S00123456", PhotoStamp.lines(name, find(id).vin, "-")[1])
        val bytes = original.readBytes()
        val copy = c.stamped(find(id), listOf(name, "gone-1.jpg"))
        assertEquals("a lost photo is left out", setOf(name), copy.keys)
        assertTrue("the original is unchanged", bytes.contentEquals(original.readBytes()))
        val b = BitmapFactory.decodeFile(copy[name]!!.path)
        assertTrue("the band darkens the bottom", Color.green(b.getPixel(b.width - 4, b.height - 4)) < 150)
        assertTrue("the picture stays clear", Color.green(b.getPixel(b.width / 2, b.height / 3)) > 220)
        c.delete(id)
        assertNull(room.newVehicleDao().find(id))
        assertFalse(original.exists())
        assertFalse(copy[name]!!.exists())
    }
}
