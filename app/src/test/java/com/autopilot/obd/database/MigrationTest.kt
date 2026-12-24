package com.autopilot.obd.database

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.autopilot.obd.analysis.FuelKind
import com.autopilot.obd.database.entities.TripEntity
import com.autopilot.obd.vehicle.specs.SpecCatalog
import com.autopilot.obd.vehicle.specs.SpecSource
import com.autopilot.obd.vehicle.specs.VehicleDnaService
import com.autopilot.obd.vehicle.specs.VehicleSpecs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Updating the app must keep the user's history. Builds a real version-3 file and opens it with the current app. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
class MigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun createVersion3(name: String): SQLiteDatabase = createVersion(name, 3)

    private fun createVersion(name: String, version: Int): SQLiteDatabase {
        val schema = JSONObject(File("schemas/com.autopilot.obd.database.AutoPilotDatabase/$version.json").readText()).getJSONObject("database")
        val file = context.getDatabasePath(name).also { it.parentFile?.mkdirs(); it.delete() }
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        val entities = schema.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val e = entities.getJSONObject(i)
            val table = e.getString("tableName")
            db.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", table))
            val indices = e.optJSONArray("indices") ?: continue
            for (k in 0 until indices.length()) db.execSQL(indices.getJSONObject(k).getString("createSql").replace("\${TABLE_NAME}", table))
        }
        val setup = schema.getJSONArray("setupQueries")
        for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
        db.version = version
        return db
    }

    /** Inserts a row, filling every required column that [values] leaves out. */
    private fun SQLiteDatabase.put(table: String, values: Map<String, Any>) {
        val all = LinkedHashMap<String, Any>(values)
        rawQuery("PRAGMA table_info(`$table`)", null).use { c ->
            while (c.moveToNext()) {
                val col = c.getString(1)
                if (c.getInt(3) == 1 && c.getInt(5) == 0 && col !in all) all[col] = if (c.getString(2) == "TEXT") "" else 0
            }
        }
        execSQL("INSERT INTO `$table` (${all.keys.joinToString { "`$it`" }}) VALUES (${all.keys.joinToString { "?" }})", all.values.toTypedArray())
    }

    @Test fun version3DataSurvivesTheUpdate() = runBlocking {
        val db = createVersion3("autopilot.migration")
        db.put("vehicles", mapOf("id" to 7, "name" to "My Swift"))
        db.put("diagnostic_scans", mapOf("id" to 1, "vehicleId" to 7, "source" to "LIVE", "notes" to "Could not read service 03 (timeout)"))
        db.put("diagnostic_scans", mapOf("id" to 2, "vehicleId" to 7, "source" to "DEMO"))
        db.put("trips", mapOf("vehicleId" to 7, "vehicleName" to "My Swift", "distanceKm" to 12.5))
        db.put("vehicle_specs", mapOf("vehicleId" to 7, "fuel" to "PETROL", "aspiration" to "NATURAL", "transmission" to "MANUAL", "redlineRpm" to 6200))
        db.close()

        val room = Room.databaseBuilder(context, AutoPilotDatabase::class.java, "autopilot.migration")
            .addMigrations(AutoPilotDatabase.MIGRATION_1_2, AutoPilotDatabase.MIGRATION_2_3, AutoPilotDatabase.MIGRATION_3_4, AutoPilotDatabase.MIGRATION_4_5, AutoPilotDatabase.MIGRATION_5_6, AutoPilotDatabase.MIGRATION_6_7, AutoPilotDatabase.MIGRATION_7_8, AutoPilotDatabase.MIGRATION_8_9, AutoPilotDatabase.MIGRATION_9_10)
            .allowMainThreadQueries().build()
        try {
            assertEquals("My Swift", room.vehicleDao().find(7)!!.name)
            val failed = room.scanDao().scan(1)!!
            assertEquals("an old failed read is no longer shown as clean", "FAILED", failed.storedRead)
            assertEquals(false, failed.milKnown)
            assertEquals(true, room.scanDao().scan(2)!!.isDemo)
            val old = room.specDao().observeTrips(10).first().single()
            assertEquals(12.5, old.distanceKm, 0.0)
            assertEquals("an old trip has no health values", "", old.signals)
            assertNull(old.recordingId)
            assertEquals(false, old.keep)
            val specs = room.specDao().specs(7)!!
            assertEquals(6200, specs.redlineRpm)
            assertNull(specs.ethanolPct)
            val id = room.inspectionDao().insert(com.autopilot.obd.database.entities.InspectionEntity(createdAtMs = 1, updatedAtMs = 1, title = "x"))
            assertEquals("inspections work after the update", "x", room.inspectionDao().find(id)!!.title)
        } finally {
            room.close()
        }
    }

    @Test fun version6FreezeFramesAndFaultHistorySurviveTheUpdate() = runBlocking {
        val db = createVersion("autopilot.migration6", 6)
        db.put("vehicles", mapOf("id" to 3, "name" to "Creta"))
        db.put("diagnostic_scans", mapOf("id" to 9, "vehicleId" to 3, "source" to "LIVE"))
        db.put("freeze_frames", mapOf("id" to 4, "scanId" to 9, "vehicleId" to 3, "frameNumber" to 0, "dtc" to "P0301",
            "payload" to "020C=1850.000|0205=92.000|020D=n/a|dtc=P0301", "timestampMs" to 5))
        db.put("diagnostic_codes", mapOf("vehicleId" to 3, "scanId" to 9, "code" to "P0301", "kind" to "STORED", "system" to "POWERTRAIN", "firstSeenMs" to 1, "lastSeenMs" to 2))
        db.put("diagnostic_codes", mapOf("vehicleId" to 3, "scanId" to 10, "code" to "P0301", "kind" to "STORED", "system" to "POWERTRAIN", "firstSeenMs" to 3, "lastSeenMs" to 8))
        db.close()

        val room = Room.databaseBuilder(context, AutoPilotDatabase::class.java, "autopilot.migration6")
            .addMigrations(AutoPilotDatabase.MIGRATION_6_7, AutoPilotDatabase.MIGRATION_7_8, AutoPilotDatabase.MIGRATION_8_9, AutoPilotDatabase.MIGRATION_9_10).allowMainThreadQueries().build()
        try {
            val values = room.scanDao().freezeValues(4)
            assertEquals("each sensor of the old text became a row", listOf(0x0C, 0x05, 0x0D), values.map { it.pid })
            assertEquals(1850.0, values[0].value!!, 0.0)
            assertEquals("rpm", values[0].unit)
            assertNull("a value the car did not give stays empty", values[2].value)
            val repo = com.autopilot.obd.vehicle.repository.VehicleRepository(room.vehicleDao(), room.scanDao())
            assertEquals("P0301", repo.savedFreezeFrame(9)!!.dtc)
            val known = room.ownershipDao().knownCodes(3).single()
            assertEquals("codes in the history do not raise a new-fault alert after the update", "P0301", known.code)
            assertEquals(1L, known.firstSeenMs)
            assertEquals(8L, known.lastSeenMs)
            assertTrue(room.ownershipDao().fills(3).isEmpty())
        } finally {
            room.close()
        }
    }

    @Test fun version7TripsKeepTheirDataAndGearsCanBeSaved() = runBlocking {
        val db = createVersion("autopilot.migration7", 7)
        db.put("vehicles", mapOf("id" to 5, "name" to "Baleno"))
        db.put("trips", mapOf("id" to 11, "vehicleId" to 5, "vehicleName" to "Baleno", "distanceKm" to 8.2, "ecoScore" to 81))
        db.close()

        val room = Room.databaseBuilder(context, AutoPilotDatabase::class.java, "autopilot.migration7")
            .addMigrations(AutoPilotDatabase.MIGRATION_7_8, AutoPilotDatabase.MIGRATION_8_9, AutoPilotDatabase.MIGRATION_9_10).allowMainThreadQueries().build()
        try {
            val trip = room.specDao().trip(11)!!
            assertEquals(8.2, trip.distanceKm, 0.0)
            assertEquals(81, trip.ecoScore)
            assertEquals("old trips have no skills data", "", trip.skills)
            room.specDao().upsertGearProfile(com.autopilot.obd.database.entities.GearProfileEntity(5, "10:5,20:7", 1))
            assertEquals("10:5,20:7", room.specDao().gearProfile(5)!!.histogram)
        } finally {
            room.close()
        }
    }

    @Test fun version8InspectionsStayAndNewVehicleChecksCanBeSaved() = runBlocking {
        val db = createVersion("autopilot.migration8", 8)
        db.put("inspections", mapOf("id" to 4, "title" to "Old Swift"))
        db.close()

        val room = Room.databaseBuilder(context, AutoPilotDatabase::class.java, "autopilot.migration8")
            .addMigrations(AutoPilotDatabase.MIGRATION_8_9, AutoPilotDatabase.MIGRATION_9_10).allowMainThreadQueries().build()
        try {
            assertEquals("Old Swift", room.inspectionDao().find(4)!!.title)
            val id = room.newVehicleDao().insert(com.autopilot.obd.database.entities.NewVehicleEntity(createdAtMs = 1, updatedAtMs = 1, title = "Red Nexon"))
            assertEquals("Red Nexon", room.newVehicleDao().find(id)!!.title)
        } finally {
            room.close()
        }
    }

    @Test fun version9ChecksKeepTheirScanAndCanStoreTests() = runBlocking {
        val db = createVersion("autopilot.migration9", 9)
        db.put("new_vehicle_checks", mapOf("id" to 6, "title" to "Red Nexon", "scan" to "{\"at\":5}", "answers" to "{}"))
        db.close()

        val room = Room.databaseBuilder(context, AutoPilotDatabase::class.java, "autopilot.migration9")
            .addMigrations(AutoPilotDatabase.MIGRATION_9_10).allowMainThreadQueries().build()
        try {
            val old = room.newVehicleDao().find(6)!!
            assertEquals("Red Nexon", old.title)
            assertEquals("{\"at\":5}", old.scan)
            assertEquals("nothing measured yet", "{}", old.tests)
        } finally {
            room.close()
        }
    }

    private fun memory() = Room.inMemoryDatabaseBuilder(context, AutoPilotDatabase::class.java).allowMainThreadQueries().build()

    @Test fun runningTripIsKeptWhenTheAppDies() = runBlocking { // B51
        val room = memory()
        val dao = room.specDao()
        val trip = TripEntity(
            vehicleId = 1, vehicleName = "x", startedAtMs = 1, endedAtMs = 2, distanceKm = 5.0, fuelUsed = null, fuelUnit = "L", cost = null,
            economy = null, efficiencyPct = null, ecoScore = 90, healthScore = null, idleSeconds = 0, idleWaste = null, maxSpeedKph = null,
            harshAccelerations = 0, harshBrakes = 0, events = "", highlight = "", tip = "", source = "LIVE", inProgress = true,
        )
        val id = dao.upsertTrip(trip)
        dao.upsertTrip(trip.copy(id = id, distanceKm = 9.0))
        assertTrue(dao.observeTrips(10).first().isEmpty())
        dao.closeUnfinishedTrips()
        assertEquals(9.0, dao.observeTrips(10).first().single().distanceKm, 0.0)
        room.close()
    }

    @Test fun profileEditReachesTheCalculations() = runBlocking { // B67
        val room = memory()
        val dna = VehicleDnaService(room.specDao())
        dna.applyCatalog(1, SpecCatalog.entries.first { it.model == "City" }, 2021)
        dna.applyProfile(1, "Honda", "City", 2021, FuelKind.CNG)
        assertEquals(FuelKind.CNG, dna.specs(1)!!.fuel)
        assertEquals("same car keeps its figures", 6800, dna.specs(1)!!.redlineRpm)
        dna.applyProfile(1, "Hyundai", "Creta", 2021, FuelKind.DIESEL)
        assertNull(dna.specs(1)!!.redlineRpm)
        assertEquals(FuelKind.DIESEL, dna.specs(1)!!.fuel)
        room.close()
    }

    @Test fun changingTheModelDropsTheOldModelsFigures() = runBlocking { // B53
        val room = memory()
        val dna = VehicleDnaService(room.specDao())
        dna.save(1, VehicleSpecs(vin = "MAKGM667AKN000001"))
        val city = SpecCatalog.entries.first { it.model == "City" }
        val creta = SpecCatalog.entries.first { it.model == "Creta" }
        assertEquals(6800, dna.applyCatalog(1, city, 2021).redlineRpm)
        dna.setField(1, { copy(fuelPricePerUnit = 101.0, ethanolPct = 10.0) }, "fuelPricePerUnit")
        dna.setField(1, { copy(ethanolPct = 10.0) }, "ethanolPct")
        val after = dna.applyCatalog(1, creta, 2021)
        assertNull(after.redlineRpm)
        assertEquals("Creta", after.model)
        assertEquals(101.0, after.fuelPricePerUnit!!, 0.0)
        assertEquals(10.0, dna.specs(1)!!.ethanolPct!!, 0.0)
        assertEquals(SpecSource.USER, after.sourceOf("fuelPricePerUnit"))
        assertEquals("MAKGM667AKN000001", after.vin)
        assertEquals(FuelKind.PETROL, after.fuel)
        room.close()
    }
}
