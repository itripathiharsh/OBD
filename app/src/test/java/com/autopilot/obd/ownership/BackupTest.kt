package com.autopilot.obd.ownership

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.autopilot.obd.database.AutoPilotDatabase
import com.autopilot.obd.database.entities.FuelFillEntity
import com.autopilot.obd.database.entities.VehicleEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
class BackupTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test fun aBackupRestoresEverything() = runBlocking {
        context.deleteDatabase(AutoPilotDatabase.NAME)
        val db = AutoPilotDatabase.build(context)
        val id = db.vehicleDao().insert(VehicleEntity(name = "My Swift"))
        db.ownershipDao().upsertFill(FuelFillEntity(vehicleId = id, timeMs = 1, odometerKm = 1000.0, quantity = 30.0, unit = "L"))
        File(context.filesDir, "maker_codes.json").writeText("[\"kept\"]")
        File(context.filesDir, "inspections/1").apply { mkdirs() }.resolve("photo.jpg").writeText("jpeg")
        val check = db.newVehicleDao().insert(com.autopilot.obd.database.entities.NewVehicleEntity(createdAtMs = 1, updatedAtMs = 1, title = "Red Nexon"))
        File(context.filesDir, "inspections/new-$check").apply { mkdirs() }.resolve("vin-1.jpg").writeText("new")
        val bytes = ByteArrayOutputStream().also { Backup.write(context, db, it) }.toByteArray()
        db.close()

        // Everything is lost…
        context.deleteDatabase(AutoPilotDatabase.NAME)
        File(context.filesDir, "maker_codes.json").delete()
        File(context.filesDir, "inspections").deleteRecursively()

        // …and comes back.
        val info = Backup.stage(context, ByteArrayInputStream(bytes), currentDbVersion = 10)
        assertEquals(10, info.dbVersion)
        assertTrue(Backup.hasStaged(context))
        assertTrue(Backup.applyStaged(context))
        assertFalse(Backup.hasStaged(context))
        val back = AutoPilotDatabase.build(context)
        try {
            assertEquals("My Swift", back.vehicleDao().find(id)!!.name)
            assertEquals("Red Nexon", back.newVehicleDao().find(check)!!.title)
            assertEquals(30.0, back.ownershipDao().fills(id).single().quantity, 0.0)
        } finally {
            back.close()
        }
        assertEquals("[\"kept\"]", File(context.filesDir, "maker_codes.json").readText())
        assertEquals("jpeg", File(context.filesDir, "inspections/1/photo.jpg").readText())
        assertEquals("new", File(context.filesDir, "inspections/new-$check/vin-1.jpg").readText())
    }

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> entries.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
    }.toByteArray()

    private fun rejects(bytes: ByteArray, words: String) {
        try {
            Backup.stage(context, ByteArrayInputStream(bytes), currentDbVersion = 10)
            fail("accepted a bad backup")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message, e.message!!.contains(words))
        }
        assertFalse("a rejected file leaves nothing staged", Backup.hasStaged(context))
    }

    @Test fun foreignFilesAreRejected() {
        rejects(zip("photo.jpg" to byteArrayOf(1, 2)), "not a CarReadout backup")
    }

    @Test fun aNewerBackupIsRejected() {
        rejects(zip("manifest.json" to """{"format":1,"dbVersion":99}""".toByteArray(), "database/autopilot.db" to ByteArray(10)), "newer version")
    }

    @Test fun aDamagedDatabaseIsRejected() {
        rejects(zip("manifest.json" to """{"format":1,"dbVersion":7}""".toByteArray(), "database/autopilot.db" to "not sqlite at all".toByteArray()), "damaged")
    }

    @Test fun entriesCannotEscapeTheStagingFolder() {
        val evil = zip("manifest.json" to """{"format":1,"dbVersion":7}""".toByteArray(), "files/inspections/../../../evil.txt" to "x".toByteArray())
        rejects(evil, "no database")
        assertFalse(File(context.filesDir.parentFile, "evil.txt").exists())
    }
}
