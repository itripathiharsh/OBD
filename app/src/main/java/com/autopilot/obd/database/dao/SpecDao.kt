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

    @Query("SELECT * FROM trips ORDER BY startedAtMs DESC LIMIT :limit")
    fun observeTrips(limit: Int = 200): Flow<List<TripEntity>>

    @Query("SELECT * FROM trips WHERE id = :id")
    suspend fun trip(id: Long): TripEntity?

    @Query("DELETE FROM trips WHERE id = :id")
    suspend fun deleteTrip(id: Long)
}
