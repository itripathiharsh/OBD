package com.autopilot.obd.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.autopilot.obd.database.entities.NewVehicleEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface NewVehicleDao {
    @Insert suspend fun insert(v: NewVehicleEntity): Long
    @Update suspend fun update(v: NewVehicleEntity)
    @Query("SELECT * FROM new_vehicle_checks ORDER BY updatedAtMs DESC") fun observeAll(): Flow<List<NewVehicleEntity>>
    @Query("SELECT * FROM new_vehicle_checks WHERE id = :id") suspend fun find(id: Long): NewVehicleEntity?
    @Query("DELETE FROM new_vehicle_checks WHERE id = :id") suspend fun delete(id: Long)
}
