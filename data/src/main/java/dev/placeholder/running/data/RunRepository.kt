package dev.placeholder.running.data

import androidx.room.withTransaction
import dev.placeholder.running.core.analysis.RoutePolyline
import dev.placeholder.running.core.coach.DataQualityCheck
import dev.placeholder.running.core.coach.Feeling
import dev.placeholder.running.core.analysis.RunAnalysis
import dev.placeholder.running.core.location.LocationFix
import dev.placeholder.running.core.recording.RecordingSnapshot
import dev.placeholder.running.core.recording.RestoredRun
import dev.placeholder.running.core.recording.RunStatus
import dev.placeholder.running.core.recording.TrackPoint
import dev.placeholder.running.core.signals.IntervalPlan
import dev.placeholder.running.core.signals.IntervalRecord
import dev.placeholder.running.core.signals.Phase
import dev.placeholder.running.core.signals.PhaseMark
import dev.placeholder.running.data.db.RunEntity
import dev.placeholder.running.data.db.RunSquareEntity
import dev.placeholder.running.core.exploration.Squares
import dev.placeholder.running.data.db.RunningDatabase
import dev.placeholder.running.data.db.TrackPointEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Storage for runs, in the app's own terms (core types in, core types out). */
class RunRepository(private val db: RunningDatabase) {
    private val dao = db.runDao()

    suspend fun createRun(startedAt: Long): Long =
        dao.insertRun(RunEntity(startedAt = startedAt, status = RunStatus.RECORDING.name, updatedAt = startedAt))

    /** Stores a batch of new points and the current totals in one transaction. */
    suspend fun saveProgress(runId: Long, points: List<TrackPoint>, snapshot: RecordingSnapshot, now: Long) {
        db.withTransaction {
            if (points.isNotEmpty()) dao.insertPoints(points.map { it.toEntity(runId) })
            dao.updateProgress(
                id = runId,
                status = snapshot.status.name,
                distanceM = snapshot.distanceMeters,
                movingTimeMs = snapshot.movingTimeMillis,
                elapsedTimeMs = snapshot.elapsedTimeMillis,
                avgPaceSecPerKm = snapshot.averagePaceSecPerKm,
                droppedPoints = snapshot.droppedPointCount,
                updatedAt = now,
            )
            if (snapshot.steps != null) dao.updateSteps(runId, snapshot.steps)
        }
    }

    /**
     * Stores the last points, marks the run FINISHED and stores the derived summary values.
     * Distance, moving time and pace come from the stored points (the source of truth),
     * so the summary and its splits always agree; they may differ from the last live value by
     * the few seconds auto-pause needs to notice a stop.
     */
    suspend fun finishRun(runId: Long, points: List<TrackPoint>, snapshot: RecordingSnapshot, now: Long, intervals: IntervalRecord? = null) {
        db.withTransaction {
            saveProgress(runId, points, snapshot, now)
            dao.setEndedAt(runId, now)
            if (intervals != null) dao.updatePlan(runId, IntervalRecordJson.write(intervals), PLAN_MODE_INTERVALS)
            val analysis = refreshDerived(runId)
            if (analysis.movingTimeMillis > 0) {
                val cadence = dev.placeholder.running.core.steps.StepStats.averageCadence(snapshot.steps, analysis.movingTimeMillis)
                dao.updateTotals(runId, analysis.distanceMeters, analysis.movingTimeMillis, analysis.averagePaceSecPerKm, cadence)
            }
        }
    }

    /** Recomputes best km, quality and the route thumbnail from the stored points (e.g. after an algorithm change). */
    suspend fun refreshDerived(runId: Long): RunAnalysis {
        val points = points(runId)
        val run = dao.getRun(runId)
        // CPU work off the caller's thread (callers may be on the main thread).
        val analysis = withContext(Dispatchers.Default) { RunAnalysis.of(points) }
        val quality = DataQualityCheck.check(
            DataQualityCheck.Input(
                distanceMeters = run?.distanceM ?: analysis.distanceMeters,
                movingTimeMillis = run?.movingTimeMs ?: analysis.movingTimeMillis,
                bestEffortsMillis = analysis.bestEffortsMillis,
                keptPoints = points.size,
                droppedPoints = run?.droppedPoints,
                // Was never passed, so a broken strap's values were never noticed (code review, 2026-11-27).
                heartRates = points.mapNotNull { it.heartRateBpm },
            ),
        )
        dao.updateQuality(runId, quality.quality.name, quality.reasons.joinToString(",") { it.name }.ifEmpty { null })
        dao.updateDerived(
            id = runId,
            // No elevation until there is a trustworthy source (RunAnalysis); clears older GPS values.
            elevGainM = null,
            elevLossM = null,
            bestKmPaceSecPerKm = analysis.bestKmPaceSecPerKm,
            best5kMs = analysis.bestEffortsMillis[5_000],
            best10kMs = analysis.bestEffortsMillis[10_000],
            bestHalfMs = analysis.bestEffortsMillis[21_097],
            bestMarathonMs = analysis.bestEffortsMillis[42_195],
            polyline = RoutePolyline.encode(analysis.segments).ifEmpty { null },
            summaryVersion = RunEntity.SUMMARY_VERSION,
        )
        dao.updateAvgHeartRate(runId, analysis.averageHeartRateBpm)
        // Exploration squares: derived from the points like everything above.
        val squares = withContext(Dispatchers.Default) { Squares.claimedBy(points) }
        db.explorationDao().replaceSquares(runId, squares.map { RunSquareEntity(runId, it.x, it.y) })
        return analysis
    }

    /** Brings all finished runs up to the current summary version (e.g. after an app update). */
    suspend fun refreshOutdated(): Int {
        val ids = dao.outdatedRunIds(RunEntity.SUMMARY_VERSION)
        for (id in ids) refreshDerived(id)
        return ids.size
    }

    /**
     * Stores a run from another source (GPX import) as FINISHED. Points are kept as they are, so an
     * exported and re-imported run matches the original (no filtering).
     */
    suspend fun importRun(title: String?, points: List<TrackPoint>): Long {
        require(points.isNotEmpty()) { "A run needs at least one point" }
        val sorted = points.sortedBy { it.seq }
        val analysis = withContext(Dispatchers.Default) { RunAnalysis.of(sorted) }
        val start = sorted.first().fix.timeMillis
        val end = sorted.last().fix.timeMillis
        return db.withTransaction {
            val id = dao.insertRun(
                RunEntity(
                    startedAt = start,
                    endedAt = end,
                    status = RunStatus.FINISHED.name,
                    title = title?.trim()?.takeIf { it.isNotEmpty() },
                    distanceM = analysis.distanceMeters,
                    movingTimeMs = analysis.movingTimeMillis,
                    elapsedTimeMs = end - start,
                    avgPaceSecPerKm = analysis.averagePaceSecPerKm,
                    schemaVersion = 0,
                    updatedAt = end,
                ),
            )
            dao.insertPoints(sorted.map { it.toEntity(id) })
            refreshDerived(id)
            id
        }
    }

    /** Effort tap and "How do you feel?"; null clears a value. */
    suspend fun updateEffortAndFeeling(runId: Long, effortRpe: Int?, feeling: Feeling?) {
        require(effortRpe == null || effortRpe in 1..10) { "Effort must be 1 to 10" }
        dao.updateEffortAndFeeling(runId, effortRpe, feeling?.name)
    }

    /** "Looks right": a suspect run counts again for records, trends and coaching. */
    suspend fun confirmQuality(runId: Long) = dao.confirmQuality(runId)

    /** Blank strings are stored as "no title" / "no note". */
    suspend fun updateTitleAndNote(runId: Long, title: String?, note: String?) =
        dao.updateTitleAndNote(runId, title?.trim()?.takeIf { it.isNotEmpty() }, note?.trim()?.takeIf { it.isNotEmpty() })

    suspend fun deleteRun(runId: Long) = dao.deleteRun(runId)

    /** Removes generated test runs (debug builds only create them). */
    suspend fun deleteRunsTitled(prefix: String): Int = dao.deleteByTitlePrefix(prefix)

    suspend fun getRun(runId: Long): RunEntity? = dao.getRun(runId)

    fun observeRun(runId: Long): Flow<RunEntity?> = dao.observeRun(runId)

    fun observeFinishedRuns(): Flow<List<RunEntity>> = dao.observeFinished()

    /** A run left RECORDING or PAUSED, e.g. after the process was killed, with everything needed to continue it. */
    suspend fun findUnfinishedRun(): UnfinishedRun? {
        val run = dao.findUnfinished() ?: return null
        val points = dao.points(run.id).map { it.toTrackPoint() }
        return UnfinishedRun(run, RestoredRun(run.startedAt, run.movingTimeMs, points, run.droppedPoints ?: 0, run.steps ?: 0))
    }

    suspend fun points(runId: Long): List<TrackPoint> = dao.points(runId).map { it.toTrackPoint() }

    data class UnfinishedRun(val run: RunEntity, val restored: RestoredRun)

    companion object {
        const val PLAN_MODE_INTERVALS = "INTERVALS"
    }
}

/** The run's walk-run session, if it had one (null for unreadable JSON, never a crash). */
val RunEntity.intervalRecord: IntervalRecord? get() = intervalPlan?.let(IntervalRecordJson::read)

/** `run.intervalPlan` JSON (walkSec, runSec, rounds, roundsCompleted; plus phases). */
object IntervalRecordJson {
    fun write(r: IntervalRecord): String = JSONObject()
        .put("walkSec", r.plan.walkSec)
        .put("runSec", r.plan.runSec)
        .put("rounds", r.plan.rounds)
        .put("coolDownSec", r.plan.coolDownSec)
        .put("roundsCompleted", r.roundsCompleted)
        .put("endedAt", r.endedAtMillis)
        .put("phases", JSONArray().apply { r.phases.forEach { put(JSONObject().put("at", it.atMillis).put("phase", it.phase.name)) } })
        .toString()

    fun read(json: String): IntervalRecord? = try {
        val o = JSONObject(json)
        val phases = o.optJSONArray("phases") ?: JSONArray()
        IntervalRecord(
            plan = IntervalPlan(o.getInt("walkSec"), o.getInt("runSec"), o.getInt("rounds"), o.optInt("coolDownSec", 0)),
            roundsCompleted = o.getInt("roundsCompleted"),
            phases = (0 until phases.length()).map { i ->
                val p = phases.getJSONObject(i)
                PhaseMark(p.getLong("at"), Phase.valueOf(p.getString("phase")))
            },
            endedAtMillis = o.optLong("endedAt", 0),
        )
    } catch (e: JSONException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }
}

internal fun TrackPoint.toEntity(runId: Long) = TrackPointEntity(
    runId = runId,
    seq = seq,
    segment = segment,
    time = fix.timeMillis,
    lat = fix.latitude,
    lon = fix.longitude,
    altitudeM = fix.altitudeMeters,
    accuracyM = fix.accuracyMeters,
    speedMps = fix.speedMetersPerSecond,
    bearing = fix.bearingDegrees,
    heartRateBpm = heartRateBpm,
    cadenceSpm = cadenceSpm,
)

internal fun TrackPointEntity.toTrackPoint() = TrackPoint(
    seq = seq,
    segment = segment,
    fix = LocationFix(
        latitude = lat,
        longitude = lon,
        accuracyMeters = accuracyM,
        timeMillis = time,
        altitudeMeters = altitudeM,
        speedMetersPerSecond = speedMps,
        bearingDegrees = bearing,
    ),
    heartRateBpm = heartRateBpm,
    cadenceSpm = cadenceSpm,
)
