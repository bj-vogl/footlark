package dev.placeholder.running.core.recording

import dev.placeholder.running.core.location.Clock
import dev.placeholder.running.core.location.Geo
import dev.placeholder.running.core.location.LocationFix

/** Life cycle of a run: recording ⇄ paused → finished (or discarded). Stored in the `run` row as the status. */
enum class RunStatus { RECORDING, PAUSED, FINISHED, DISCARDED }

enum class PauseReason { MANUAL, AUTO }

/** One kept GPS point of a run. [segment] increases after every pause and accepted GPS jump, so no line is drawn across either. */
data class TrackPoint(
    val seq: Int,
    val segment: Int,
    val fix: LocationFix,
    /** Heart rate at this point: the latest reading if at most [RecordingEngine.HEART_RATE_MAX_AGE_MILLIS] old. */
    val heartRateBpm: Int? = null,
    /** Steps per minute at this point, from the step counter; null without one. */
    val cadenceSpm: Float? = null,
)

/** Everything the live screen and the notification show. */
data class RecordingSnapshot(
    val status: RunStatus,
    val pauseReason: PauseReason?,
    val startedAtMillis: Long,
    val distanceMeters: Double,
    /** Time spent recording, without pauses. */
    val movingTimeMillis: Long,
    /** Wall-clock time since the start, including pauses. */
    val elapsedTimeMillis: Long,
    val currentPaceSecPerKm: Double?,
    val averagePaceSecPerKm: Double?,
    val pointCount: Int,
    /** Fixes the filter dropped (too inaccurate or an impossible jump); feeds the data-quality check. */
    val droppedPointCount: Int,
    val segment: Int,
    val lastFix: LocationFix?,
    /** Current heart rate, null without a device or after a dropout. */
    val heartRateBpm: Int? = null,
    /** Steps while recording; null when no step reading ever arrived (no sensor or permission). */
    val steps: Int? = null,
    /** Current steps per minute, null while unknown. */
    val cadenceSpm: Float? = null,
)

/** State needed to continue a run after the process died (read back from the database). */
data class RestoredRun(
    val startedAtMillis: Long,
    val movingTimeMillis: Long,
    val points: List<TrackPoint>,
    val droppedPointCount: Int = 0,
    /** Steps counted before the process died. */
    val steps: Int = 0,
)

/**
 * The recording state machine: Recording ⇄ Paused (manual or auto) → Finished or Discarded.
 *
 * Pure Kotlin and single-threaded: the tracking service calls it from one coroutine, tests call it
 * directly with a fake [Clock]. All durations use [clock]; fix timestamps are only used for the
 * point filter.
 */
class RecordingEngine(
    private val clock: Clock,
    val config: RecordingConfig = RecordingConfig(),
    restored: RestoredRun? = null,
) {
    private val startedAt: Long
    private var status: RunStatus
    private var pauseReason: PauseReason?

    private var distance = 0.0
    private var movingTimeBefore = 0L // moving time up to the last pause
    private var recordingSince: Long? = null // start of the current recording stretch

    private var segment = 0
    private var nextSeq = 0
    private var pointCount = 0
    private var droppedPointCount = 0
    private var lastKept: LocationFix? = null // last kept point of the current segment
    private var lastFix: LocationFix? = null // last fix seen at all, for the map
    private var jumpRejectionsInARow = 0
    private var slowSince: Long? = null
    private var autoPausedAt: LocationFix? = null // position where the auto-pause began

    /**
     * Last time the runner was seen at [autoPausedAt] (within [STILL_RADIUS_METERS]; position only,
     * because a slow walk can report a Doppler speed of "standing"). On moving off, the way from the
     * pause spot counts from then. Errs towards more moving time (a slower pace, never a fake record) (a slow walk on a test phone lost ~13 % to auto-pauses).
     */
    private var stillAtSpotUntil: Long? = null

    /** When the run was finished, and whether steps counted then (for readings the sensor delivers late). */
    private var finishedAt: Long? = null
    private var stepsCountedAtFinish = false

    /**
     * Start phase of a new run: the GPS is still settling (positions jump by metres while the
     * runner stands, seen on the Phone 2a 2026-11-24). No point or distance is kept until real
     * movement is clear; meanwhile a clearly more accurate fix replaces the start point [anchor].
     */
    private var settling = false
    private var anchor: LocationFix? = null

    /** Start point kept while auto-paused at the start; it becomes the first point on moving. */
    private var pendingStart: LocationFix? = null

    /**
     * The source reports real (Doppler) speeds: some fix had a speed above 0. Then a reported speed
     * near 0 means standing, however far the position drifts (Phone 2a, 2026-11-24: ~10 m of drift
     * in 15 s while standing). The emulator reports exactly 0 for every fix, so there the position
     * decides, as before.
     */
    private var speedLooksReal = false

    /** Recent fixes while auto-paused, to tell steady movement from a GPS jump. */
    private val pausedWindow = ArrayDeque<LocationFix>()

    /** Recently kept fixes, to see whether the position really moves (see [RecordingConfig.clearlyMovingMps]). */
    private val movementWindow = ArrayDeque<LocationFix>()

    /** (time, total distance) of recent points, for the current pace. */
    private val paceWindow = ArrayDeque<Pair<Long, Double>>()

    init {
        val now = clock.nowMillis()
        if (restored == null) {
            startedAt = now
            status = RunStatus.RECORDING
            pauseReason = null
            recordingSince = now
            settling = true
        } else {
            // After process death the run continues paused: the runner decides when to go on.
            startedAt = restored.startedAtMillis
            status = RunStatus.PAUSED
            pauseReason = PauseReason.MANUAL
            movingTimeBefore = restored.movingTimeMillis
            droppedPointCount = restored.droppedPointCount
            restoreDistance(restored.points)
        }
    }

    private fun restoreDistance(points: List<TrackPoint>) {
        var previous: TrackPoint? = null
        for (p in points.sortedBy { it.seq }) {
            if (previous != null && previous.segment == p.segment) distance += Geo.distanceMeters(previous.fix, p.fix)
            previous = p
        }
        pointCount = points.size
        nextSeq = (points.maxOfOrNull { it.seq } ?: -1) + 1
        segment = points.maxOfOrNull { it.segment } ?: 0
        lastFix = previous?.fix
        lastKept = null // the next point starts a new segment anyway
    }

    val isActive: Boolean get() = status == RunStatus.RECORDING || status == RunStatus.PAUSED

    /**
     * Feeds one GPS fix. Returns the points to store (empty if the fix was filtered out or the run
     * is paused).
     */
    fun onFix(fix: LocationFix): List<TrackPoint> {
        if (!isActive) return emptyList()
        // Android hands out its last known position first; it may be hours old and far away
        // (seen in the emulator), or a second old and still settling (Phone 2a, 2026-11-24).
        // Positions from before the run never join the track.
        if (fix.timeMillis < startedAt) return emptyList()
        val previousSeen = lastFix
        lastFix = fix
        if ((fix.speedMetersPerSecond ?: 0f) > 0f) speedLooksReal = true
        return when (status) {
            RunStatus.RECORDING -> onFixWhileRecording(fix)
            RunStatus.PAUSED -> onFixWhilePaused(fix, previousSeen)
            else -> emptyList()
        }
    }

    /** See [settling]. Returns the start point and this fix once the runner clearly moves. */
    private fun onFixWhileSettling(fix: LocationFix): List<TrackPoint> {
        val accuracy = fix.accuracyMeters
        if (accuracy != null && accuracy > config.maxAccuracyMeters) {
            droppedPointCount++
            return emptyList()
        }
        val start = anchor
        if (start == null) {
            anchor = fix
            return emptyList()
        }
        if (fix.timeMillis <= start.timeMillis) return emptyList()
        val startAccuracy = start.accuracyMeters ?: Float.MAX_VALUE
        val better = (accuracy ?: Float.MAX_VALUE) <= startAccuracy - SETTLE_BETTER_BY_METERS
        val reportedMoving = (fix.speedMetersPerSecond ?: 0f) >= config.autoResumeSpeedMps
        val awayBy = maxOf(config.autoResumeDistanceMeters, ((start.accuracyMeters ?: 0f) + (accuracy ?: 0f)).toDouble())
        val farAway = !better && !reportsStanding(fix) && Geo.distanceMeters(start, fix) >= awayBy
        val timedOut = fix.timeMillis - startedAt >= SETTLE_MAX_MILLIS
        if (!reportedMoving && !farAway) {
            if (better) anchor = fix // the GPS improved: a better start point, no distance
            if (config.autoPauseEnabled && clock.nowMillis() - startedAt >= config.autoPauseAfterMillis) {
                // Standing at the start: auto-pause as usual, with no moving time at all.
                val keep = anchor
                pauseAt(startedAt, PauseReason.AUTO)
                pendingStart = keep
                autoPausedAt = keep
                return emptyList()
            }
            if (!timedOut) return emptyList()
        }
        settling = false
        anchor = null
        // The way from the start point to here counts as a straight line, so nothing is lost.
        return onFixWhileRecording(start) + onFixWhileRecording(fix)
    }

    private fun onFixWhileRecording(fix: LocationFix): List<TrackPoint> {
        if (settling) return onFixWhileSettling(fix)
        pendingStart?.let { start ->
            pendingStart = null
            if (start.timeMillis < fix.timeMillis) return onFixWhileRecording(start) + onFixWhileRecording(fix)
        }
        val previous = lastKept
        var countDistance = true
        when (rejectionOf(fix, previous, config)) {
            null -> jumpRejectionsInARow = 0
            Rejection.ImpossibleJump -> {
                // Several "impossible" jumps in a row mean the reference point was the outlier:
                // start over from the new position without counting the jump.
                if (++jumpRejectionsInARow < MAX_JUMP_REJECTIONS) {
                    droppedPointCount++
                    return emptyList()
                }
                jumpRejectionsInARow = 0
                countDistance = false
                // A new segment, so the stored track says the same as the live distance: nothing
                // recomputed from the points (summary, splits, map line, recovery) may bridge the
                // jump either (emulator, 2026-11-25: 0.29 km live, 0.89 km in the splits).
                segment++
                movementWindow.clear()
            }
            Rejection.InaccurateFix -> {
                droppedPointCount++
                return emptyList()
            }
            Rejection.NotNewer -> return emptyList() // a repeated fix, not a bad one
        }

        val now = clock.nowMillis()
        if (previous != null && reportsStanding(fix)) {
            // Standing: the position only wanders. No point, no distance; auto-pause still counts.
            movementWindow.addLast(fix)
            while (movementWindow.size > 1 && fix.timeMillis - movementWindow.first().timeMillis > config.movementWindowMillis) {
                movementWindow.removeFirst()
            }
            if (config.autoPauseEnabled) checkAutoPause(fix, previous, now)
            return emptyList()
        }
        if (previous != null && countDistance) distance += Geo.distanceMeters(previous, fix)
        lastKept = fix
        val point = TrackPoint(
            seq = nextSeq++,
            segment = segment,
            fix = fix,
            heartRateBpm = heartRateAt(fix.timeMillis),
            cadenceSpm = stepCounter.cadenceAt(fix.timeMillis),
        )
        pointCount++
        addToPaceWindow(now)

        movementWindow.addLast(fix)
        while (movementWindow.size > 1 && fix.timeMillis - movementWindow.first().timeMillis > config.movementWindowMillis) {
            movementWindow.removeFirst()
        }
        if (config.autoPauseEnabled) checkAutoPause(fix, previous, now)
        return listOf(point)
    }

    private fun onFixWhilePaused(fix: LocationFix, previousSeen: LocationFix?): List<TrackPoint> {
        if (pauseReason != PauseReason.AUTO) return emptyList()
        val accuracy = fix.accuracyMeters
        if (accuracy != null && accuracy > config.maxAccuracyMeters) return emptyList()
        // Still at the start and the GPS improved: move the start point, it is not movement.
        val reportedMoving = (fix.speedMetersPerSecond ?: 0f) >= config.autoResumeSpeedMps
        pendingStart?.takeIf { !reportedMoving }?.let { start ->
            if ((accuracy ?: Float.MAX_VALUE) <= (start.accuracyMeters ?: Float.MAX_VALUE) - SETTLE_BETTER_BY_METERS) {
                pendingStart = fix
                autoPausedAt = fix
                return emptyList()
            }
        }
        val reportedFast = reportedMoving
        autoPausedAt?.let { spot ->
            if (Geo.distanceMeters(spot, fix) <= STILL_RADIUS_METERS) stillAtSpotUntil = fix.timeMillis
        }
        pausedWindow.addLast(fix)
        while (pausedWindow.size > 1 && fix.timeMillis - pausedWindow.first().timeMillis > config.movementWindowMillis) {
            pausedWindow.removeFirst()
        }
        // Without real speeds (emulator): away from the pause spot and moving steadily, not one jump.
        val movedAway = !reportsStanding(fix) && steadilyMoving(fix) &&
            (autoPausedAt?.let { Geo.distanceMeters(it, fix) >= config.autoResumeDistanceMeters }
                ?: ((speedOf(fix, previousSeen) ?: 0.0) >= config.autoResumeSpeedMps))
        if (!reportedFast && !movedAway) return emptyList()
        pausedWindow.clear()
        // Moving off after standing at the start: the start point keeps its place but takes the time
        // the runner was last seen there, so nothing recomputed from the points (splits, summary)
        // counts the wait as moving time (emulator, 2026-11-27: 2:27 moving time, 2:42 in the split).
        pendingStart?.let { start ->
            val lastStill = previousSeen?.timeMillis ?: start.timeMillis
            if (lastStill > start.timeMillis && lastStill < fix.timeMillis) pendingStart = start.copy(timeMillis = lastStill)
        }
        // Moving off after an auto-pause mid-run: the runner walked from the pause spot to here, so
        // that stretch counts (distance and moving time), from the last moment seen still there.
        // A manual pause never gets here: what happens during it is the runner's own business.
        val walkedFrom = if (pendingStart == null) autoPausedAt else null
        // The runner left no earlier than the time the walked stretch takes at the current speed: GPS
        // drift while standing can keep every fix over STILL_RADIUS_METERS from the spot, and the wait
        // must not become moving time (code review, 2026-11-27).
        val leftAt = walkedFrom?.let { spot ->
            val speed = speedOf(fix, previousSeen)?.takeIf { it >= config.autoResumeSpeedMps }
            val earliest = speed?.let { fix.timeMillis - (Geo.distanceMeters(spot, fix) / it * 1000).toLong() }
                ?: previousSeen?.timeMillis ?: spot.timeMillis
            maxOf(stillAtSpotUntil ?: spot.timeMillis, earliest).coerceIn(spot.timeMillis, fix.timeMillis)
        }
        resumeRecording()
        if (walkedFrom != null && leftAt != null && leftAt < fix.timeMillis) {
            pendingStart = walkedFrom.copy(timeMillis = leftAt)
            // Live moving time counts from the same moment, so it agrees with the stored points.
            recordingSince = clock.nowMillis() - (fix.timeMillis - leftAt)
        }
        return onFixWhileRecording(fix)
    }

    /** The source has real speeds and this one says "standing". */
    private fun reportsStanding(fix: LocationFix): Boolean =
        speedLooksReal && (fix.speedMetersPerSecond ?: Float.MAX_VALUE) < config.autoPauseSpeedMps

    /** Over the paused window (at least 2 s), the position moved at walking speed or more. */
    private fun steadilyMoving(fix: LocationFix): Boolean {
        val oldest = pausedWindow.firstOrNull() ?: return false
        val dt = (fix.timeMillis - oldest.timeMillis) / 1000.0
        return dt >= 2.0 && Geo.distanceMeters(oldest, fix) / dt >= STEADY_MOVING_MPS
    }

    /** Speed reported by the GPS (Doppler, more precise), else derived from the previous fix. */
    private fun speedOf(fix: LocationFix, previous: LocationFix?): Double? =
        fix.speedMetersPerSecond?.toDouble()
            ?: previous?.let { p ->
                val dt = (fix.timeMillis - p.timeMillis) / 1000.0
                if (dt > 0) Geo.distanceMeters(p, fix) / dt else null
            }

    /** Speed of the position over the movement window, or null if the window is too short to tell. */
    private fun windowSpeed(fix: LocationFix): Double? {
        val oldest = movementWindow.firstOrNull() ?: return null
        val dt = (fix.timeMillis - oldest.timeMillis) / 1000.0
        if (dt < config.movementWindowMillis / 2000.0) return null
        return Geo.distanceMeters(oldest, fix) / dt
    }

    private fun checkAutoPause(fix: LocationFix, previous: LocationFix?, now: Long) {
        val speed = speedOf(fix, previous) ?: return
        // A reported speed of 0 while the position clearly moves is wrong (seen in the emulator).
        val clearlyMoving = (windowSpeed(fix) ?: 0.0) >= config.clearlyMovingMps
        if (speed >= config.autoPauseSpeedMps || clearlyMoving) {
            slowSince = null
            return
        }
        val since = slowSince ?: now.also { slowSince = it }
        if (now - since >= config.autoPauseAfterMillis) {
            // Moving time stops from when the runner became slow, not from when it was noticed.
            pauseAt(since, PauseReason.AUTO)
        }
    }

    fun pause() {
        if (status != RunStatus.RECORDING) return
        pauseAt(clock.nowMillis(), PauseReason.MANUAL)
    }

    private fun pauseAt(time: Long, reason: PauseReason) {
        // Paused before moving at all: the start point had no distance; after resuming, the run
        // simply continues from wherever the runner is then.
        settling = false
        anchor = null
        val since = recordingSince ?: time
        movingTimeBefore += (time - since).coerceAtLeast(0)
        recordingSince = null
        status = RunStatus.PAUSED
        pauseReason = reason
        stepCounter.onPause()
        autoPausedAt = if (reason == PauseReason.AUTO) lastKept else null
        stillAtSpotUntil = null
        slowSince = null
        paceWindow.clear()
        movementWindow.clear()
        pausedWindow.clear()
    }

    fun resume() {
        if (status != RunStatus.PAUSED) return
        resumeRecording()
    }

    private fun resumeRecording() {
        status = RunStatus.RECORDING
        pauseReason = null
        recordingSince = clock.nowMillis()
        segment++
        lastKept = null
        autoPausedAt = null
        stillAtSpotUntil = null
        jumpRejectionsInARow = 0
    }

    fun finish(): RecordingSnapshot {
        stepsCountedAtFinish = countsSteps
        if (isActive) finishedAt = clock.nowMillis()
        if (status == RunStatus.RECORDING) pauseAt(clock.nowMillis(), PauseReason.MANUAL)
        if (isActive) status = RunStatus.FINISHED
        pauseReason = null
        return snapshot()
    }

    fun discard() {
        status = RunStatus.DISCARDED
        pauseReason = null
        recordingSince = null
    }

    fun snapshot(): RecordingSnapshot {
        val now = clock.nowMillis()
        val moving = movingTimeBefore + (recordingSince?.let { now - it } ?: 0L)
        return RecordingSnapshot(
            status = status,
            pauseReason = pauseReason,
            startedAtMillis = startedAt,
            distanceMeters = distance,
            movingTimeMillis = moving,
            elapsedTimeMillis = now - startedAt,
            currentPaceSecPerKm = if (status == RunStatus.RECORDING) currentPace(now) else null,
            averagePaceSecPerKm = pace(distance, moving),
            pointCount = pointCount,
            droppedPointCount = droppedPointCount,
            segment = segment,
            lastFix = lastFix,
            heartRateBpm = lastHeartRate?.takeIf { now - it.timeMillis <= HEART_RATE_MAX_AGE_MILLIS }?.bpm,
            steps = stepCounter.steps.takeIf { stepCounter.hasReadings || it > 0 },
            cadenceSpm = if (status == RunStatus.RECORDING) stepCounter.cadenceAt(now) else null,
        )
    }

    private val stepCounter = dev.placeholder.running.core.steps.StepCounter(restored?.steps ?: 0)

    /** A step-counter reading: steps count only while recording. */
    fun onSteps(reading: dev.placeholder.running.core.steps.StepReading) {
        val end = finishedAt
        when {
            isActive -> stepCounter.onReading(reading, countsSteps)
            // The sensor reports up to 10 s late; steps taken before Stop still belong to the run.
            status == RunStatus.FINISHED && end != null && reading.timeMillis <= end -> stepCounter.onReading(reading, stepsCountedAtFinish)
        }
    }

    /**
     * Steps count while recording and during an auto-pause (the runner may already be moving off,
     * and standing adds no steps), not during a manual pause (a 100-step test once counted only 90).
     */
    private val countsSteps: Boolean
        get() = status == RunStatus.RECORDING || (status == RunStatus.PAUSED && pauseReason == PauseReason.AUTO)

    private var lastHeartRate: dev.placeholder.running.core.heartrate.HeartRateSample? = null

    /** A heart-rate reading; it joins the next kept points and the snapshot while fresh. */
    fun onHeartRate(sample: dev.placeholder.running.core.heartrate.HeartRateSample) {
        if (isActive) lastHeartRate = sample
    }

    private fun heartRateAt(timeMillis: Long): Int? =
        lastHeartRate?.takeIf { kotlin.math.abs(timeMillis - it.timeMillis) <= HEART_RATE_MAX_AGE_MILLIS }?.bpm

    private fun addToPaceWindow(now: Long) {
        paceWindow.addLast(now to distance)
        while (paceWindow.size > 1 && now - paceWindow.first().first > config.currentPaceWindowMillis) {
            paceWindow.removeFirst()
        }
    }

    private fun currentPace(now: Long): Double? {
        if (paceWindow.size < 2) return null
        // A window that ended long ago (GPS lost) says nothing about the current pace.
        if (now - paceWindow.last().first > config.currentPaceWindowMillis) return null
        val (t0, d0) = paceWindow.first()
        val (t1, d1) = paceWindow.last()
        val meters = d1 - d0
        if (meters < config.currentPaceMinMeters) return null
        return pace(meters, t1 - t0)
    }

    companion object {
        const val MAX_JUMP_REJECTIONS = 5

        /** A heart-rate reading older than this is a dropout, not the current value. */
        const val HEART_RATE_MAX_AGE_MILLIS = 5_000L

        /** A fix this much older than the start of the run is stale, not part of the run. */
        /** Walking pace, for telling steady movement from GPS drift without real speeds. */
        const val STEADY_MOVING_MPS = 1.0

        /** Within this distance of the auto-pause spot the runner counts as still there (see stillAtSpotUntil). */
        const val STILL_RADIUS_METERS = 5.0

        /** The start phase ends after this long, moving or not (then auto-pause takes over). */
        const val SETTLE_MAX_MILLIS = 20_000L

        /** A fix replaces the start point if its accuracy is at least this much better. */
        const val SETTLE_BETTER_BY_METERS = 0.5f

        /** Seconds per kilometre, or null if no distance has been covered. */
        fun pace(meters: Double, millis: Long): Double? =
            if (meters <= 0.0 || millis <= 0) null else (millis / 1000.0) / (meters / 1000.0)
    }
}
