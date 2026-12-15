package com.autopilot.obd.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.autopilot.obd.database.entities.TripEntity
import com.autopilot.obd.database.entities.VehicleEntity
import com.autopilot.obd.database.entities.VehicleSpecsEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SpecDao {
    @Query("SELECT * FROM vehicle_specs WHERE vehicleId = :vehicleId")
    suspend fun specs(vehicleId: Long): VehicleSpecsEntity?

    @Query("SELECT * FROM vehicle_specs WHERE vehicleId = :vehicleId")
    fun observeSpecs(vehicleId: Long): Flow<VehicleSpecsEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(specs: VehicleSpecsEntity)

    @Query("SELECT * FROM vehicles WHERE vin = :vin ORDER BY lastConnectionMs DESC LIMIT 1")
    suspend fun vehicleByVin(vin: String): VehicleEntity?

    @Query("DELETE FROM vehicle_specs WHERE vehicleId = :vehicleId")
    suspend fun deleteSpecs(vehicleId: Long)

    @Insert
    suspend fun insertTrip(trip: TripEntity): Long

    /** Writes or refreshes a running trip under the same id. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrip(trip: TripEntity): Long

    /** Trips left open when Android closed the app: keep them as they were last saved. */
    @Query("UPDATE trips SET inProgress = 0 WHERE inProgress = 1")
    suspend fun closeUnfinishedTrips(): Int

    @Query("SELECT * FROM trips WHERE inProgress = 0 ORDER BY startedAtMs DESC LIMIT :limit")
    fun observeTrips(limit: Int = 200): Flow<List<TripEntity>>

    @Query("SELECT * FROM trips WHERE id = :id")
    suspend fun trip(id: Long): TripEntity?

    @Query("UPDATE trips SET keep = :keep WHERE id = :id")
    suspend fun setTripKeep(id: Long, keep: Boolean)

    /** Finished trips of one car, oldest first: what comparisons and trends are built from. */
    @Query("SELECT * FROM trips WHERE inProgress = 0 AND vehicleId = :vehicleId ORDER BY startedAtMs ASC")
    suspend fun tripsOf(vehicleId: Long): List<TripEntity>

    @Query("SELECT * FROM gear_profiles WHERE vehicleId = :vehicleId")
    suspend fun gearProfile(vehicleId: Long): com.autopilot.obd.database.entities.GearProfileEntity?

    @androidx.room.Upsert
    suspend fun upsertGearProfile(profile: com.autopilot.obd.database.entities.GearProfileEntity)

    @Query("DELETE FROM gear_profiles WHERE vehicleId = :vehicleId")
    suspend fun deleteGearProfile(vehicleId: Long)

    @Query("DELETE FROM trips WHERE id = :id")
    suspend fun deleteTrip(id: Long)
}
