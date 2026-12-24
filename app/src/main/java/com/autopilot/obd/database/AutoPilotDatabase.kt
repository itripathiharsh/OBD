package com.autopilot.obd.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.autopilot.obd.database.dao.AdapterDao
import com.autopilot.obd.database.dao.RecordingDao
import com.autopilot.obd.database.entities.RecordingSampleEntity
import com.autopilot.obd.database.entities.RecordingSessionEntity
import com.autopilot.obd.database.dao.ScanDao
import com.autopilot.obd.database.dao.SupportedPidDao
import com.autopilot.obd.database.dao.TelemetryDao
import com.autopilot.obd.database.dao.VehicleDao
import com.autopilot.obd.database.entities.AdapterEntity
import com.autopilot.obd.database.entities.ConnectionHistoryEntity
import com.autopilot.obd.database.entities.DiagnosticCodeEntity
import com.autopilot.obd.database.entities.DiagnosticScanEntity
import com.autopilot.obd.database.entities.FreezeFrameEntity
import com.autopilot.obd.database.entities.ReadinessMonitorEntity
import com.autopilot.obd.database.entities.SupportedPidEntity
import com.autopilot.obd.database.entities.TelemetryEntity
import com.autopilot.obd.database.entities.UserSettingsEntity
import com.autopilot.obd.database.entities.VehicleEntity

@Database(
    entities = [
        VehicleEntity::class,
        AdapterEntity::class,
        SupportedPidEntity::class,
        TelemetryEntity::class,
        DiagnosticCodeEntity::class,
        DiagnosticScanEntity::class,
        FreezeFrameEntity::class,
        ReadinessMonitorEntity::class,
        ConnectionHistoryEntity::class,
        UserSettingsEntity::class,
        RecordingSessionEntity::class,
        RecordingSampleEntity::class,
        com.autopilot.obd.database.entities.VehicleSpecsEntity::class,
        com.autopilot.obd.database.entities.TripEntity::class,
        com.autopilot.obd.database.entities.InspectionEntity::class,
        com.autopilot.obd.database.entities.FuelFillEntity::class,
        com.autopilot.obd.database.entities.OdometerReadingEntity::class,
        com.autopilot.obd.database.entities.ServiceItemEntity::class,
        com.autopilot.obd.database.entities.FreezeFrameValueEntity::class,
        com.autopilot.obd.database.entities.TripPointEntity::class,
        com.autopilot.obd.database.entities.KnownCodeEntity::class,
        com.autopilot.obd.database.entities.GearProfileEntity::class,
        com.autopilot.obd.database.entities.NewVehicleEntity::class,
    ],
    version = 10,
    exportSchema = true,
)
abstract class AutoPilotDatabase : RoomDatabase() {
    abstract fun vehicleDao(): VehicleDao
    abstract fun adapterDao(): AdapterDao
    abstract fun supportedPidDao(): SupportedPidDao
    abstract fun telemetryDao(): TelemetryDao
    abstract fun scanDao(): ScanDao
    abstract fun recordingDao(): RecordingDao
    abstract fun specDao(): com.autopilot.obd.database.dao.SpecDao
    abstract fun inspectionDao(): com.autopilot.obd.database.dao.InspectionDao
    abstract fun newVehicleDao(): com.autopilot.obd.database.dao.NewVehicleDao
    abstract fun ownershipDao(): com.autopilot.obd.database.dao.OwnershipDao

    companion object {
        const val NAME = "autopilot.db"

        /** v2 adds user recordings. Additive only: existing vehicles, scans and telemetry are untouched. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `recording_sessions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`vehicleId` INTEGER NOT NULL, `vehicleName` TEXT NOT NULL, `startedAtMs` INTEGER NOT NULL, " +
                        "`endedAtMs` INTEGER, `sampleCount` INTEGER NOT NULL, `distanceKm` REAL, `fuelUsedL` REAL, " +
                        "`findingCount` INTEGER NOT NULL, `source` TEXT NOT NULL, `fuelType` TEXT)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_recording_sessions_vehicleId` ON `recording_sessions` (`vehicleId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `recording_samples` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`sessionId` INTEGER NOT NULL, `pid` INTEGER NOT NULL, `timestampMs` INTEGER NOT NULL, `value` REAL NOT NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_recording_samples_sessionId` ON `recording_samples` (`sessionId`)")
            }
        }

        /** v3 adds cached vehicle specs and automatic trips. Additive only. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `vehicle_specs` (`vehicleId` INTEGER NOT NULL, `vin` TEXT, `make` TEXT, `model` TEXT, " +
                        "`year` INTEGER, `variant` TEXT, `fuel` TEXT NOT NULL, `displacementCc` INTEGER, `cylinders` INTEGER, " +
                        "`aspiration` TEXT NOT NULL, `transmission` TEXT NOT NULL, `maxPowerHp` REAL, `maxPowerRpm` INTEGER, " +
                        "`maxTorqueNm` REAL, `torqueRpmLow` INTEGER, `torqueRpmHigh` INTEGER, `redlineRpm` INTEGER, " +
                        "`curbWeightKg` INTEGER, `tankLitres` REAL, `ratedCityKmpl` REAL, `ratedHighwayKmpl` REAL, " +
                        "`ratedCombinedKmpl` REAL, `fuelPricePerUnit` REAL, `tyreSize` TEXT, `sources` TEXT NOT NULL, " +
                        "`vinSource` TEXT, `updatedAtMs` INTEGER NOT NULL, PRIMARY KEY(`vehicleId`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `trips` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `vehicleId` INTEGER NOT NULL, " +
                        "`vehicleName` TEXT NOT NULL, `startedAtMs` INTEGER NOT NULL, `endedAtMs` INTEGER NOT NULL, " +
                        "`distanceKm` REAL NOT NULL, `fuelUsed` REAL, `fuelUnit` TEXT NOT NULL, `cost` REAL, `economy` REAL, " +
                        "`efficiencyPct` REAL, `ecoScore` INTEGER NOT NULL, `healthScore` INTEGER, `idleSeconds` INTEGER NOT NULL, " +
                        "`idleWaste` REAL, `maxSpeedKph` REAL, `harshAccelerations` INTEGER NOT NULL, `harshBrakes` INTEGER NOT NULL, " +
                        "`events` TEXT NOT NULL, `highlight` TEXT NOT NULL, `tip` TEXT NOT NULL, `source` TEXT NOT NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_trips_vehicleId` ON `trips` (`vehicleId`)")
            }
        }

        /** v4 records what was really read in a scan, unfinished trips, and fuel-maths inputs. Additive only. */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `diagnostic_scans` ADD COLUMN `milKnown` INTEGER NOT NULL DEFAULT 1")
                listOf("storedRead", "pendingRead", "permanentRead").forEach {
                    db.execSQL("ALTER TABLE `diagnostic_scans` ADD COLUMN `$it` TEXT NOT NULL DEFAULT 'OK'")
                }
                db.execSQL("ALTER TABLE `diagnostic_scans` ADD COLUMN `isDemo` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE `diagnostic_scans` SET `isDemo` = 1 WHERE `source` = 'DEMO'")
                // Older versions saved failed reads as "no codes". The note is the only trace left; use it.
                mapOf("03" to "storedRead", "07" to "pendingRead", "0A" to "permanentRead").forEach { (service, column) ->
                    db.execSQL("UPDATE `diagnostic_scans` SET `$column` = 'FAILED' WHERE `notes` LIKE '%Could not read service $service%'")
                }
                db.execSQL("UPDATE `diagnostic_scans` SET `milKnown` = 0 WHERE `milOn` = 0 AND `storedRead` = 'FAILED'")
                db.execSQL("ALTER TABLE `vehicle_specs` ADD COLUMN `ethanolPct` REAL")
                db.execSQL("ALTER TABLE `trips` ADD COLUMN `inProgress` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `recording_sessions` ADD COLUMN `displacementL` REAL")
                db.execSQL("ALTER TABLE `recording_sessions` ADD COLUMN `ethanolPct` REAL")
            }
        }

        /** v5 adds saved used-car inspections. Additive only. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `inspections` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `createdAtMs` INTEGER NOT NULL, " +
                        "`updatedAtMs` INTEGER NOT NULL, `title` TEXT NOT NULL, `registration` TEXT, `year` INTEGER, `dashKm` REAL, `paperVin` TEXT, " +
                        "`askingPrice` REAL, `gearbox` TEXT, `vehicleId` INTEGER, `carVin` TEXT, `isDemo` INTEGER NOT NULL, " +
                        "`answers` TEXT NOT NULL, `carChecks` TEXT NOT NULL)",
                )
            }
        }

        /** v6 links trips to their sensor recordings and stores health values per trip. Additive only. */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `trips` ADD COLUMN `signals` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `trips` ADD COLUMN `recordingId` INTEGER")
                db.execSQL("ALTER TABLE `trips` ADD COLUMN `keep` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `recording_sessions` ADD COLUMN `auto` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * v7 adds the fuel log, odometer readings, service reminders, GPS route points and known fault codes, and
         * stores freeze frames one sensor per row. Existing freeze frames are copied into the new rows; their text
         * column stays, so nothing is lost.
         */
        /** v8 adds learned gears per car and the driving-skills summary of each trip. Additive only. */
        /** v10 adds the measured tests of a new vehicle. Additive only. */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `new_vehicle_checks` ADD COLUMN `tests` TEXT NOT NULL DEFAULT '{}'")
            }
        }

        /** v9 adds the checks of new vehicles. Additive only. */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `new_vehicle_checks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `createdAtMs` INTEGER NOT NULL, " +
                        "`updatedAtMs` INTEGER NOT NULL, `title` TEXT NOT NULL, `kind` TEXT NOT NULL, `fuel` TEXT NOT NULL, `features` TEXT NOT NULL, " +
                        "`quick` INTEGER NOT NULL, `vin` TEXT, `dashKm` REAL, `dealer` TEXT, `visit` TEXT NOT NULL, `answers` TEXT NOT NULL, " +
                        "`rechecks` TEXT NOT NULL, `scan` TEXT NOT NULL, `scanRefused` INTEGER NOT NULL, `vehicleId` INTEGER, `isDemo` INTEGER NOT NULL)",
                )
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `trips` ADD COLUMN `skills` TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `gear_profiles` (`vehicleId` INTEGER NOT NULL, `histogram` TEXT NOT NULL, " +
                        "`updatedAtMs` INTEGER NOT NULL, PRIMARY KEY(`vehicleId`))",
                )
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `fuel_fills` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `vehicleId` INTEGER NOT NULL, " +
                        "`timeMs` INTEGER NOT NULL, `odometerKm` REAL NOT NULL, `quantity` REAL NOT NULL, `unit` TEXT NOT NULL, " +
                        "`pricePerUnit` REAL, `totalCost` REAL, `fullTank` INTEGER NOT NULL, `missedBefore` INTEGER NOT NULL, `note` TEXT)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_fuel_fills_vehicleId` ON `fuel_fills` (`vehicleId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `odometer_readings` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `vehicleId` INTEGER NOT NULL, " +
                        "`timeMs` INTEGER NOT NULL, `km` REAL NOT NULL, `source` TEXT NOT NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_odometer_readings_vehicleId` ON `odometer_readings` (`vehicleId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `service_items` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `vehicleId` INTEGER NOT NULL, " +
                        "`kind` TEXT NOT NULL, `title` TEXT NOT NULL, `intervalKm` INTEGER, `intervalMonths` INTEGER, `lastDoneMs` INTEGER, " +
                        "`lastDoneKm` REAL, `expiresMs` INTEGER, `enabled` INTEGER NOT NULL, `notified` TEXT, `note` TEXT)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_service_items_vehicleId` ON `service_items` (`vehicleId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `freeze_frame_values` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `freezeFrameId` INTEGER NOT NULL, " +
                        "`pid` INTEGER NOT NULL, `name` TEXT NOT NULL, `value` REAL, `unit` TEXT NOT NULL, `raw` TEXT NOT NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_freeze_frame_values_freezeFrameId` ON `freeze_frame_values` (`freezeFrameId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `trip_points` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `vehicleId` INTEGER NOT NULL, " +
                        "`tripStartMs` INTEGER NOT NULL, `timeMs` INTEGER NOT NULL, `lat` REAL NOT NULL, `lon` REAL NOT NULL, " +
                        "`accuracyM` REAL NOT NULL, `gpsSpeedKph` REAL, `obdSpeedKph` REAL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_trip_points_vehicleId_tripStartMs` ON `trip_points` (`vehicleId`, `tripStartMs`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `known_codes` (`vehicleId` INTEGER NOT NULL, `code` TEXT NOT NULL, `kind` TEXT NOT NULL, " +
                        "`firstSeenMs` INTEGER NOT NULL, `lastSeenMs` INTEGER NOT NULL, PRIMARY KEY(`vehicleId`, `code`, `kind`))",
                )
                // Codes already in the history are known: they must not raise a "new fault" alert after the update.
                db.execSQL(
                    "INSERT OR IGNORE INTO `known_codes` (vehicleId, code, kind, firstSeenMs, lastSeenMs) " +
                        "SELECT vehicleId, code, kind, MIN(firstSeenMs), MAX(lastSeenMs) FROM diagnostic_codes GROUP BY vehicleId, code, kind",
                )
                val frames = mutableListOf<Pair<Long, String>>()
                db.query("SELECT id, payload FROM freeze_frames").use { c -> while (c.moveToNext()) frames += c.getLong(0) to c.getString(1) }
                frames.forEach { (id, payload) ->
                    com.autopilot.obd.diagnostics.freeze_frame.FreezeFrameService.fromStored(payload)?.values?.forEach { v ->
                        db.execSQL(
                            "INSERT INTO `freeze_frame_values` (freezeFrameId, pid, name, value, unit, raw) VALUES (?, ?, ?, ?, ?, '')",
                            arrayOf<Any?>(id, v.pid, v.name, v.value, v.unit),
                        )
                    }
                }
            }
        }

        fun build(context: Context): AutoPilotDatabase =
            Room.databaseBuilder(context.applicationContext, AutoPilotDatabase::class.java, NAME)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10)
                .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
                .build()
    }
}
