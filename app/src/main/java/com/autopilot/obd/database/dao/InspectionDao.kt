package com.autopilot.obd.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.autopilot.obd.database.entities.InspectionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface InspectionDao {
    @Insert suspend fun insert(i: InspectionEntity): Long
    @Update suspend fun update(i: InspectionEntity)
    @Query("SELECT * FROM inspections ORDER BY updatedAtMs DESC") fun observeAll(): Flow<List<InspectionEntity>>
    @Query("SELECT * FROM inspections WHERE id = :id") suspend fun find(id: Long): InspectionEntity?
    @Query("DELETE FROM inspections WHERE id = :id") suspend fun delete(id: Long)
}
