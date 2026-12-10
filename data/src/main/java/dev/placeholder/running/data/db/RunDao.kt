package dev.placeholder.running.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface RunDao {
    @Insert
    suspend fun insertRun(run: RunEntity): Long

    /** Re-inserting the same (runId, seq) is ignored, so a retried batch cannot duplicate points. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPoints(points: List<TrackPointEntity>)

    @Query(
        "UPDATE run SET distanceM = :distanceM, movingTimeMs = :movingTimeMs, avgPaceSecPerKm = :avgPaceSecPerKm, avgCadenceSpm = :avgCadenceSpm WHERE id = :id",
    )
    suspend fun updateTotals(id: Long, distanceM: Double, movingTimeMs: Long, avgPaceSecPerKm: Double?, avgCadenceSpm: Double?)

    @Query("UPDATE run SET steps = :steps WHERE id = :id")
    suspend fun updateSteps(id: Long, steps: Int?)

    @Query(
        """UPDATE run SET status = :status, distanceM = :distanceM, movingTimeMs = :movingTimeMs,
           elapsedTimeMs = :elapsedTimeMs, avgPaceSecPerKm = :avgPaceSecPerKm, droppedPoints = :droppedPoints,
           updatedAt = :updatedAt WHERE id = :id""",
    )
    suspend fun updateProgress(
        id: Long,
        status: String,
        distanceM: Double,
        movingTimeMs: Long,
        elapsedTimeMs: Long,
        avgPaceSecPerKm: Double?,
        droppedPoints: Int,
        updatedAt: Long,
    )

    @Query("UPDATE run SET effortRpe = :effortRpe, feeling = :feeling WHERE id = :id")
    suspend fun updateEffortAndFeeling(id: Long, effortRpe: Int?, feeling: String?)

    @Query("UPDATE run SET qualityConfirmed = 1 WHERE id = :id")
    suspend fun confirmQuality(id: Long)

    @Query("UPDATE run SET dataQuality = :quality, qualityReasons = :reasons WHERE id = :id")
    suspend fun updateQuality(id: Long, quality: String, reasons: String?)

    @Query("UPDATE run SET intervalPlan = :intervalPlan, planMode = :planMode WHERE id = :id")
    suspend fun updatePlan(id: Long, intervalPlan: String?, planMode: String?)

    @Query("UPDATE run SET avgHeartRate = :bpm WHERE id = :id")
    suspend fun updateAvgHeartRate(id: Long, bpm: Double?)

    @Query("UPDATE run SET endedAt = :endedAt WHERE id = :id")
    suspend fun setEndedAt(id: Long, endedAt: Long)

    @Query("UPDATE run SET title = :title, note = :note WHERE id = :id")
    suspend fun updateTitleAndNote(id: Long, title: String?, note: String?)

    /** Summary values derived from the points (see RunAnalysis); recomputable at any time. */
    @Query(
        """UPDATE run SET elevGainM = :elevGainM, elevLossM = :elevLossM, bestKmPaceSecPerKm = :bestKmPaceSecPerKm,
           best5kMs = :best5kMs, best10kMs = :best10kMs, bestHalfMs = :bestHalfMs, bestMarathonMs = :bestMarathonMs,
           polylineEncoded = :polyline, schemaVersion = :summaryVersion WHERE id = :id""",
    )
    suspend fun updateDerived(
        id: Long,
        elevGainM: Double?,
        elevLossM: Double?,
        bestKmPaceSecPerKm: Double?,
        best5kMs: Long?,
        best10kMs: Long?,
        bestHalfMs: Long?,
        bestMarathonMs: Long?,
        polyline: String?,
        summaryVersion: Int,
    )

    /** Finished runs whose derived values come from an older algorithm (or none). */
    @Query("SELECT id FROM run WHERE status = 'FINISHED' AND schemaVersion < :summaryVersion")
    suspend fun outdatedRunIds(summaryVersion: Int): List<Long>

    @Query("SELECT * FROM run WHERE id = :id")
    suspend fun getRun(id: Long): RunEntity?

    @Query("SELECT * FROM run WHERE id = :id")
    fun observeRun(id: Long): Flow<RunEntity?>

    /** The newest run that was never finished, e.g. because the process died. */
    @Query("SELECT * FROM run WHERE status IN ('RECORDING', 'PAUSED') ORDER BY startedAt DESC LIMIT 1")
    suspend fun findUnfinished(): RunEntity?

    @Query("SELECT * FROM run WHERE status = 'FINISHED' ORDER BY startedAt DESC")
    fun observeFinished(): Flow<List<RunEntity>>

    /** Finished runs, oldest first (backup). */
    @Query("SELECT * FROM run WHERE status = 'FINISHED' ORDER BY startedAt")
    suspend fun finishedRuns(): List<RunEntity>

    /** A finished run that started at exactly [startedAt] (restoring a backup skips runs already there). */
    @Query("SELECT id FROM run WHERE status = 'FINISHED' AND startedAt = :startedAt LIMIT 1")
    suspend fun finishedRunStartedAt(startedAt: Long): Long?

    @Query("SELECT * FROM track_point WHERE runId = :runId ORDER BY seq")
    suspend fun points(runId: Long): List<TrackPointEntity>

    @Query("SELECT COUNT(*) FROM track_point WHERE runId = :runId")
    suspend fun pointCount(runId: Long): Int

    /** Deletes all runs whose title starts with [prefix] (debug test data); points go with them. */
    @Query("DELETE FROM run WHERE title LIKE :prefix || '%'")
    suspend fun deleteByTitlePrefix(prefix: String): Int

    /** Deletes the run; its points go with it (foreign key cascade). */
    @Query("DELETE FROM run WHERE id = :id")
    suspend fun deleteRun(id: Long)
}
