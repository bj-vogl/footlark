package dev.placeholder.running.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One run. Raw track points are the source of truth; the totals here are a
 * cached summary that can always be recomputed. Times are UTC epoch milliseconds, distances metres.
 *
 * Columns for later milestones (elevation, cadence, heart rate, best km, route thumbnail) exist from
 * the start as nullable fields, so they need no migration once real runs are stored.
 */
@Entity(tableName = "run", indices = [Index("status"), Index("startedAt")])
data class RunEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startedAt: Long,
    val endedAt: Long? = null,
    /** [dev.placeholder.running.core.recording.RunStatus] name: RECORDING, PAUSED, FINISHED. */
    val status: String,
    val title: String? = null,
    val note: String? = null,
    val distanceM: Double = 0.0,
    val movingTimeMs: Long = 0,
    val elapsedTimeMs: Long = 0,
    val avgPaceSecPerKm: Double? = null,
    val bestKmPaceSecPerKm: Double? = null,
    val elevGainM: Double? = null,
    val elevLossM: Double? = null,
    val avgCadenceSpm: Double? = null,
    /** Steps while recording, from the phone's step counter (database version 7); null = no sensor or permission. */
    val steps: Int? = null,
    val avgHeartRate: Double? = null,
    val polylineEncoded: String? = null,
    /** Fastest 5 km, 10 km and half marathon within this run, in ms (added in database version 2). */
    val best5kMs: Long? = null,
    val best10kMs: Long? = null,
    val bestHalfMs: Long? = null,
    /** Fastest marathon within this run (database version 5). */
    val bestMarathonMs: Long? = null,
    /** "How hard was it?" 1–10 (session RPE); null if skipped. Database version 3. */
    val effortRpe: Int? = null,
    /** "How do you feel?" ([dev.placeholder.running.core.coach.Feeling] name); null if skipped. */
    val feeling: String? = null,
    /** OK or SUSPECT from the plausibility check; null until checked. */
    val dataQuality: String? = null,
    /** Why the check flagged the run, comma-separated [dev.placeholder.running.core.coach.DataQualityCheck.Reason] names. */
    val qualityReasons: String? = null,
    /** The user confirmed a SUSPECT run ("Looks right"): it counts as OK. */
    @ColumnInfo(defaultValue = "0") val qualityConfirmed: Boolean = false,
    /** Fixes the filter dropped while recording; null when unknown (imported or older runs). */
    val droppedPoints: Int? = null,
    /** Walk-run session ([dev.placeholder.running.core.signals.IntervalRecord] as JSON); null for a plain run. Database version 4. */
    val intervalPlan: String? = null,
    /** Which "Plan my run" mode the run used (INTERVALS, or a game mode); null = "Just run". */
    val planMode: String? = null,
    /** Version of the derived summary fields, so they can be recomputed when the algorithms change. */
    val schemaVersion: Int = SUMMARY_VERSION,
    /** Last time the row was written; lets recovery tell how fresh a RECORDING row is. */
    val updatedAt: Long,
) {
    companion object {
        /** 6: exploration squares (run_square). 5: one-point segments (left by GPS jumps) not drawn. 4: elevation cleared (GPS too noisy). 3: data-quality check. 2: best efforts and route polyline. Older runs are recomputed. */
        const val SUMMARY_VERSION = 6
    }
}

@Entity(
    tableName = "track_point",
    primaryKeys = ["runId", "seq"],
    foreignKeys = [
        ForeignKey(entity = RunEntity::class, parentColumns = ["id"], childColumns = ["runId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class TrackPointEntity(
    val runId: Long,
    val seq: Int,
    val segment: Int,
    val time: Long,
    val lat: Double,
    val lon: Double,
    val altitudeM: Double? = null,
    val accuracyM: Float? = null,
    val speedMps: Float? = null,
    val bearing: Float? = null,
    val pressureHpa: Float? = null,
    val cadenceSpm: Float? = null,
    @ColumnInfo(name = "heartRate") val heartRateBpm: Int? = null,
)

/** The quality that counts: a SUSPECT run the user confirmed is OK. Unchecked runs count as OK. */
val RunEntity.effectiveQuality: String
    get() = if (qualityConfirmed || dataQuality == null) "OK" else dataQuality

/** A weekly goal, in effect from the week of [validFromEpochDay] (a Monday). Database version 5. */
@Entity(tableName = "weekly_goal")
data class WeeklyGoalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** RUNS or KM. */
    val type: String,
    val target: Double,
    val validFromEpochDay: Long,
    val createdAt: Long,
)

/** A goal pause (illness, holiday): whole weeks, Monday to Sunday. Database version 5. */
@Entity(tableName = "goal_pause")
data class GoalPauseEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val fromEpochDay: Long,
    val toEpochDay: Long,
    val createdAt: Long,
)

/**
 * An earned badge: stays unless the run that earned it is deleted (CASCADE).
 * [badgeId] is Badge.id. Database version 5.
 */
@Entity(
    tableName = "badge_award",
    foreignKeys = [ForeignKey(entity = RunEntity::class, parentColumns = ["id"], childColumns = ["runId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("runId")],
)
data class BadgeAwardEntity(
    @PrimaryKey val badgeId: String,
    val runId: Long?,
    val awardedAt: Long,
    /** When the app noticed it; the summary of that moment's run shows it once. */
    val createdAt: Long,
)

/** A square a run passed through (zoom 17); deleted with its run, so claims always follow the runs. Database version 6. */
@Entity(
    tableName = "run_square",
    primaryKeys = ["runId", "x", "y"],
    foreignKeys = [ForeignKey(entity = RunEntity::class, parentColumns = ["id"], childColumns = ["runId"], onDelete = ForeignKey.CASCADE)],
)
data class RunSquareEntity(val runId: Long, val x: Int, val y: Int)

/**
 * This week's contract: the three offered missions ([offers], MissionCodec),
 * the kept one, and how often it was redrawn (at most once). Done or not is computed from the runs.
 * Database version 6.
 */
@Entity(tableName = "contract")
data class ContractEntity(
    @PrimaryKey val weekStartEpochDay: Long,
    val offers: String,
    val chosenIndex: Int? = null,
    val redraws: Int = 0,
    val startLat: Double,
    val startLon: Double,
)

/** Monthly exploration goal: new squares in [month] (yyyyMM). Database version 6. */
@Entity(tableName = "exploration_goal")
data class ExplorationGoalEntity(@PrimaryKey val month: Int, val target: Int)
