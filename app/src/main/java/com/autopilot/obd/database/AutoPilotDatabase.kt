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
    ],
    version = 6,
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

        fun build(context: Context): AutoPilotDatabase =
            Room.databaseBuilder(context.applicationContext, AutoPilotDatabase::class.java, NAME)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
                .build()
    }
}
