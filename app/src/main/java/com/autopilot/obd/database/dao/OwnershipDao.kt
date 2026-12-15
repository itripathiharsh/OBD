package com.autopilot.obd.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import com.autopilot.obd.database.entities.FreezeFrameValueEntity
import com.autopilot.obd.database.entities.FuelFillEntity
import com.autopilot.obd.database.entities.KnownCodeEntity
import com.autopilot.obd.database.entities.OdometerReadingEntity
import com.autopilot.obd.database.entities.ServiceItemEntity
import com.autopilot.obd.database.entities.TripPointEntity
import kotlinx.coroutines.flow.Flow

/** Fuel log, odometer, service reminders, GPS route points and known fault codes. */
@Dao
interface OwnershipDao {
    // Fuel log
    @Query("SELECT * FROM fuel_fills WHERE vehicleId = :vehicleId ORDER BY odometerKm ASC, timeMs ASC")
    fun observeFills(vehicleId: Long): Flow<List<FuelFillEntity>>

    @Query("SELECT * FROM fuel_fills WHERE vehicleId = :vehicleId ORDER BY odometerKm ASC, timeMs ASC")
    suspend fun fills(vehicleId: Long): List<FuelFillEntity>

    @Upsert
    suspend fun upsertFill(fill: FuelFillEntity): Long

    @Query("DELETE FROM fuel_fills WHERE id = :id")
    suspend fun deleteFill(id: Long)

    // Odometer
    @Query("SELECT * FROM odometer_readings WHERE vehicleId = :vehicleId ORDER BY timeMs DESC LIMIT 1")
    suspend fun latestOdometer(vehicleId: Long): OdometerReadingEntity?

    @Query("SELECT * FROM odometer_readings WHERE vehicleId = :vehicleId ORDER BY timeMs DESC LIMIT 1")
    fun observeLatestOdometer(vehicleId: Long): Flow<OdometerReadingEntity?>

    @Insert
    suspend fun insertOdometer(reading: OdometerReadingEntity): Long

    /** Distance of logged trips after a moment: what the car has done since its odometer was last known. */
    @Query("SELECT COALESCE(SUM(distanceKm), 0) FROM trips WHERE vehicleId = :vehicleId AND inProgress = 0 AND startedAtMs > :afterMs")
    suspend fun tripKmSince(vehicleId: Long, afterMs: Long): Double

    @Query("SELECT COALESCE(SUM(distanceKm), 0) FROM trips WHERE vehicleId = :vehicleId AND inProgress = 0 AND startedAtMs > :afterMs")
    fun observeTripKmSince(vehicleId: Long, afterMs: Long): Flow<Double>

    // Service reminders
    @Query("SELECT * FROM service_items WHERE vehicleId = :vehicleId ORDER BY id")
    fun observeServiceItems(vehicleId: Long): Flow<List<ServiceItemEntity>>

    @Query("SELECT * FROM service_items WHERE vehicleId = :vehicleId ORDER BY id")
    suspend fun serviceItems(vehicleId: Long): List<ServiceItemEntity>

    @Query("SELECT * FROM service_items WHERE enabled = 1")
    suspend fun enabledServiceItems(): List<ServiceItemEntity>

    @Upsert
    suspend fun upsertServiceItem(item: ServiceItemEntity): Long

    @Insert
    suspend fun insertServiceItems(items: List<ServiceItemEntity>)

    @Query("UPDATE service_items SET notified = :notified WHERE id = :id")
    suspend fun markNotified(id: Long, notified: String?)

    @Query("DELETE FROM service_items WHERE id = :id")
    suspend fun deleteServiceItem(id: Long)

    // Freeze frames
    @Insert
    suspend fun insertFreezeValues(values: List<FreezeFrameValueEntity>)

    @Query("SELECT * FROM freeze_frame_values WHERE freezeFrameId = :freezeFrameId ORDER BY id")
    suspend fun freezeValues(freezeFrameId: Long): List<FreezeFrameValueEntity>

    @Query("DELETE FROM freeze_frames WHERE scanId NOT IN (SELECT id FROM diagnostic_scans)")
    suspend fun deleteOrphanFreezeFrames(): Int

    @Query("DELETE FROM freeze_frame_values WHERE freezeFrameId NOT IN (SELECT id FROM freeze_frames)")
    suspend fun deleteOrphanFreezeValues(): Int

    // GPS route
    @Insert
    suspend fun insertPoint(point: TripPointEntity): Long

    @Query("SELECT * FROM trip_points WHERE vehicleId = :vehicleId AND tripStartMs = :tripStartMs ORDER BY timeMs")
    suspend fun points(vehicleId: Long, tripStartMs: Long): List<TripPointEntity>

    @Query("DELETE FROM trip_points WHERE vehicleId = :vehicleId AND tripStartMs = :tripStartMs")
    suspend fun deletePoints(vehicleId: Long, tripStartMs: Long)

    /** Points whose trip was thrown away (too short) or deleted. */
    @Query("DELETE FROM trip_points WHERE timeMs < :beforeMs AND NOT EXISTS (SELECT 1 FROM trips t WHERE t.vehicleId = trip_points.vehicleId AND t.startedAtMs = trip_points.tripStartMs)")
    suspend fun deleteOrphanPoints(beforeMs: Long): Int

    // Known fault codes
    @Query("SELECT * FROM known_codes WHERE vehicleId = :vehicleId")
    suspend fun knownCodes(vehicleId: Long): List<KnownCodeEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putKnownCodes(codes: List<KnownCodeEntity>)

    @Query("DELETE FROM known_codes WHERE vehicleId = :vehicleId AND code = :code AND kind = :kind")
    suspend fun forgetCode(vehicleId: Long, code: String, kind: String)
}
