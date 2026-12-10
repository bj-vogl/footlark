package dev.placeholder.running.core.signals

import dev.placeholder.running.core.recording.PauseReason
import dev.placeholder.running.core.recording.RecordingSnapshot
import dev.placeholder.running.core.recording.RunStatus

/**
 * Every signal the app can give during a run. Each has
 * its own sound and, where it matters, its own vibration, so no two meanings share a pattern.
 */
enum class Cue {
    RUN_STARTED,
    PAUSED,
    RESUMED,
    AUTO_PAUSED,
    AUTO_RESUMED,
    KM,
    FIVE_KM,
    /** Walk-run intervals: a run phase starts (2 rising beeps + 2 short vibrations). */
    INTERVAL_RUN,
    /** A walk phase starts (2 falling beeps + 1 long vibration). */
    INTERVAL_WALK,
    /** Pattern 2, "mode completed": the last walk-run round, or the weekly mission. */
    COMPLETED,
    /** Pattern 1, "target reached": a personal record or a mission's target square; a game cue. */
    REACHED,
    /** Pattern 5, warning: half the budget is used, head home. */
    HEAD_HOME,
    /** Heart rate above the chosen zone for a while: a hint to slow down (optional, off by default). */
    HEART_RATE_HIGH,
    /** No position for [GpsWatch.LOST_AFTER_MILLIS] while recording: 2 long falling tones + 3 long vibrations. */
    GPS_LOST,
    /** The first position after [GPS_LOST]: 2 long rising tones + a long and a short vibration. */
    GPS_BACK,
}

/** How often the progress signal plays. */
sealed interface ProgressInterval {
    data class Distance(val meters: Double) : ProgressInterval
    data class Time(val minutes: Int) : ProgressInterval
}

data class SignalSettings(
    val enabled: Set<Cue> = Cue.entries.toSet(),
    val progress: ProgressInterval = ProgressInterval.Distance(1_000.0),
    /** Zone beep limit in bpm; null = off. */
    val heartRateLimitBpm: Int? = null,
)

/**
 * Turns successive recording snapshots into signals: status changes and progress (every km, or
 * every N minutes of moving time). Pure; the tracking service feeds it once per tick.
 */
class CueScheduler(private val settings: SignalSettings) {
    private var lastStatus: RunStatus? = null
    private var lastReason: PauseReason? = null
    private var lastProgressStep = 0L
    private var lastFiveKmStep = 0L

    fun onSnapshot(s: RecordingSnapshot): List<Cue> {
        val cues = mutableListOf<Cue>()
        val previous = lastStatus
        when {
            previous == null && s.status == RunStatus.RECORDING -> cues += Cue.RUN_STARTED
            previous == RunStatus.RECORDING && s.status == RunStatus.PAUSED ->
                cues += if (s.pauseReason == PauseReason.AUTO) Cue.AUTO_PAUSED else Cue.PAUSED
            previous == RunStatus.PAUSED && s.status == RunStatus.RECORDING ->
                cues += if (lastReason == PauseReason.AUTO) Cue.AUTO_RESUMED else Cue.RESUMED
        }
        lastStatus = s.status
        lastReason = s.pauseReason

        val step = when (val p = settings.progress) {
            is ProgressInterval.Distance -> (s.distanceMeters / p.meters).toLong()
            is ProgressInterval.Time -> s.movingTimeMillis / (p.minutes * 60_000L)
        }
        if (step > lastProgressStep) {
            lastProgressStep = step
            // Every 5 km gets its own signal (distance progress only), so km 5, 10, 15 stand out.
            val fiveStep = (s.distanceMeters / 5_000.0).toLong()
            val fiveKm = settings.progress is ProgressInterval.Distance && fiveStep > lastFiveKmStep
            lastFiveKmStep = fiveStep
            cues += if (fiveKm) Cue.FIVE_KM else Cue.KM
        }
        return cues.filter { it in settings.enabled }
    }
}

/** Walk X / run Y × N rounds. Seconds, so 30-second steps work too. */
data class IntervalPlan(val walkSec: Int, val runSec: Int, val rounds: Int, val coolDownSec: Int = 0) {
    init {
        require(walkSec > 0 && runSec > 0 && rounds in 1..99 && coolDownSec >= 0)
    }

    val totalSec: Int get() = rounds * (walkSec + runSec) + coolDownSec

    /** Estimated distance for [runPaceSecPerKm], walking at about 5 km/h. */
    fun estimatedKm(runPaceSecPerKm: Double): Double = rounds * (runSec / runPaceSecPerKm + walkSec / WALK_SEC_PER_KM) + coolDownSec / WALK_SEC_PER_KM

    /** The most rounds that fit into [budgetKm]; at least 1. */
    fun roundsWithin(budgetKm: Double, runPaceSecPerKm: Double): Int {
        val perRound = runSec / runPaceSecPerKm + walkSec / WALK_SEC_PER_KM
        return (((budgetKm - coolDownSec / WALK_SEC_PER_KM) / perRound).toInt()).coerceIn(1, rounds)
    }

    companion object {
        const val WALK_SEC_PER_KM = 720.0 // 5 km/h
        val DEFAULT = IntervalPlan(walkSec = 60, runSec = 60, rounds = 8)
    }
}

enum class Phase { WALK, RUN, COOL_DOWN, DONE }

/** A walk-run plan as chosen on "Plan my run", with its options. */
data class IntervalOptions(val plan: IntervalPlan, val holdWhileStopped: Boolean = false)

/** For the live screen: where the session is now. [round] counts from 1. */
data class IntervalStatus(val phase: Phase, val round: Int, val rounds: Int, val millisLeft: Long)

/**
 * The interval timer: its own clock (elapsed real time), separate from the run's moving time, so
 * auto-pause never freezes it (two separate clocks). A manual pause holds
 * it (decided 2026-11-24); so does a standstill of over [HOLD_AFTER_STANDSTILL_MILLIS] when
 * [holdWhileStopped] is on. Resuming announces the current phase again.
 */
class IntervalSession(
    val plan: IntervalPlan,
    private val startElapsedMillis: Long,
    private val holdWhileStopped: Boolean = false,
) {
    private var heldMillis = 0L
    private var holdStartedAt: Long? = null
    private var announcedPhaseIndex = -1
    private var finished = false

    /** Phases in order: (phase, length s). Starts with walking (warm-up). */
    private val phases: List<Pair<Phase, Int>> = buildList {
        repeat(plan.rounds) {
            add(Phase.WALK to plan.walkSec)
            add(Phase.RUN to plan.runSec)
        }
        if (plan.coolDownSec > 0) add(Phase.COOL_DOWN to plan.coolDownSec)
    }

    var roundsCompleted = 0
        private set

    val isFinished: Boolean get() = finished

    private fun activeMillis(now: Long): Long = now - startElapsedMillis - heldMillis - (holdStartedAt?.let { now - it } ?: 0L)

    /** Index of the phase at [now] (phases.size when done) and the milliseconds left in it. */
    private fun locate(now: Long): Pair<Int, Long> {
        var t = activeMillis(now)
        for ((i, p) in phases.withIndex()) {
            val len = p.second * 1000L
            if (t < len) return i to (len - t)
            t -= len
        }
        return phases.size to 0L
    }

    /** Phase and milliseconds left in it at [now], or DONE. */
    fun phaseAt(now: Long): Pair<Phase, Long> {
        val (i, left) = locate(now)
        return (phases.getOrNull(i)?.first ?: Phase.DONE) to left
    }

    fun status(now: Long): IntervalStatus {
        val (i, left) = locate(now)
        val phase = if (finished) Phase.DONE else phases.getOrNull(i)?.first ?: Phase.DONE
        return IntervalStatus(phase, (i / 2 + 1).coerceAtMost(plan.rounds), plan.rounds, left)
    }

    /**
     * Call on every tick. [manuallyPaused]: the user pressed Pause. [standstillMillis]: how long the
     * runner has been standing (0 when moving), from the recording engine's auto-pause state.
     */
    fun update(now: Long, manuallyPaused: Boolean, standstillMillis: Long = 0): List<Cue> {
        if (finished) return emptyList()
        val shouldHold = manuallyPaused || (holdWhileStopped && standstillMillis > HOLD_AFTER_STANDSTILL_MILLIS)
        val cues = mutableListOf<Cue>()
        if (shouldHold && holdStartedAt == null) {
            holdStartedAt = now
        } else if (!shouldHold && holdStartedAt != null) {
            heldMillis += now - holdStartedAt!!
            holdStartedAt = null
            announcedPhaseIndex = -1 // announce the current phase again when going on
        }
        if (holdStartedAt != null) return cues

        val (index, _) = locate(now)
        roundsCompleted = (minOf(index, plan.rounds * 2) / 2)
        if (index >= phases.size) {
            finished = true
            roundsCompleted = plan.rounds
            return cues + Cue.COMPLETED
        }
        if (index != announcedPhaseIndex) {
            announcedPhaseIndex = index
            cues += when (phases[index].first) {
                Phase.RUN -> Cue.INTERVAL_RUN
                else -> Cue.INTERVAL_WALK
            }
        }
        return cues
    }

    companion object {
        const val HOLD_AFTER_STANDSTILL_MILLIS = 60_000L
    }
}

/** When a phase began (wall clock), as announced to the runner. */
data class PhaseMark(val atMillis: Long, val phase: Phase)

/** What a walk-run session did; stored with the run (`run.intervalPlan`). */
data class IntervalRecord(
    val plan: IntervalPlan,
    val roundsCompleted: Int,
    val phases: List<PhaseMark>,
    val endedAtMillis: Long,
)

/** Distance and moving time of one phase, for the summary (pace per run and walk phase). */
data class PhaseStat(val phase: Phase, val round: Int, val distanceMeters: Double, val movingTimeMillis: Long) {
    val paceSecPerKm: Double? get() = dev.placeholder.running.core.recording.RecordingEngine.pace(distanceMeters, movingTimeMillis)
}

object IntervalStats {
    /**
     * Splits the track into the recorded phases. Only steps between two points of the same segment
     * count (pauses are never bridged); a step belongs to the phase containing its midpoint.
     */
    fun of(record: IntervalRecord, points: List<dev.placeholder.running.core.recording.TrackPoint>): List<PhaseStat> {
        val marks = record.phases.sortedBy { it.atMillis }
        if (marks.isEmpty()) return emptyList()
        val dist = DoubleArray(marks.size)
        val time = LongArray(marks.size)
        for ((a, b) in points.zipWithNext()) {
            if (a.segment != b.segment) continue
            val t = (a.fix.timeMillis + b.fix.timeMillis) / 2
            if (t < marks.first().atMillis || t > record.endedAtMillis) continue
            val i = marks.indexOfLast { it.atMillis <= t }
            dist[i] += dev.placeholder.running.core.location.Geo.distanceMeters(a.fix, b.fix)
            time[i] += b.fix.timeMillis - a.fix.timeMillis
        }
        var round = 0
        return marks.mapIndexed { i, m ->
            if (m.phase == Phase.WALK) round++
            PhaseStat(m.phase, if (m.phase == Phase.COOL_DOWN) round else round.coerceAtLeast(1), dist[i], time[i])
        }
    }
}
