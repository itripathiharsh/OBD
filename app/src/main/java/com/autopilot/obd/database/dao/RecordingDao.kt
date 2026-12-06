package com.autopilot.obd.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.autopilot.obd.database.entities.RecordingSampleEntity
import com.autopilot.obd.database.entities.RecordingSessionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface RecordingDao {
    @Insert
    suspend fun insertSession(session: RecordingSessionEntity): Long

    @Insert
    suspend fun insertSamples(samples: List<RecordingSampleEntity>)

    @Query(
        """
        UPDATE recording_sessions SET endedAtMs = :endedAt, sampleCount = :samples, distanceKm = :distanceKm,
        fuelUsedL = :fuelUsedL, findingCount = :findings WHERE id = :id
        """,
    )
    suspend fun finish(id: Long, endedAt: Long, samples: Int, distanceKm: Double?, fuelUsedL: Double?, findings: Int)

    @Query("SELECT * FROM recording_sessions ORDER BY startedAtMs DESC")
    fun observeSessions(): Flow<List<RecordingSessionEntity>>

    @Query("SELECT * FROM recording_sessions WHERE id = :id")
    suspend fun session(id: Long): RecordingSessionEntity?

    @Query("SELECT * FROM recording_samples WHERE sessionId = :id ORDER BY timestampMs ASC, id ASC")
    suspend fun samples(id: Long): List<RecordingSampleEntity>

    @Query("SELECT COUNT(*) FROM recording_samples WHERE sessionId = :id")
    suspend fun sampleCount(id: Long): Int

    @Query("DELETE FROM recording_samples WHERE sessionId = :id")
    suspend fun deleteSamples(id: Long)

    @Query("DELETE FROM recording_sessions WHERE id = :id")
    suspend fun deleteSession(id: Long)

    /** Sessions left open by a crash or a killed process get closed at their last sample. */
    @Query(
        """
        UPDATE recording_sessions SET endedAtMs = COALESCE((SELECT MAX(timestampMs) FROM recording_samples
        WHERE sessionId = recording_sessions.id), startedAtMs),
        sampleCount = (SELECT COUNT(*) FROM recording_samples WHERE sessionId = recording_sessions.id)
        WHERE endedAtMs IS NULL
        """,
    )
    suspend fun closeDangling()
}
