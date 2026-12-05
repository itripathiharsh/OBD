package com.autopilot.obd.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.autopilot.obd.database.dao.AdapterDao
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
    ],
    version = 1,
    exportSchema = true,
)
abstract class AutoPilotDatabase : RoomDatabase() {
    abstract fun vehicleDao(): VehicleDao
    abstract fun adapterDao(): AdapterDao
    abstract fun supportedPidDao(): SupportedPidDao
    abstract fun telemetryDao(): TelemetryDao
    abstract fun scanDao(): ScanDao

    companion object {
        const val NAME = "autopilot.db"

        fun build(context: Context): AutoPilotDatabase =
            Room.databaseBuilder(context.applicationContext, AutoPilotDatabase::class.java, NAME)
                // v1 ships with exportSchema; future versions add explicit migrations here.
                .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
                .build()
    }
}
