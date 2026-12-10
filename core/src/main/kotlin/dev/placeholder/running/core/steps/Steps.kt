package dev.placeholder.running.core.steps

import dev.placeholder.running.core.location.Clock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * One reading of the phone's step counter: Android's TYPE_STEP_COUNTER reports the steps
 * since the last reboot, while the app is registered (verified 2026-11-27).
 */
data class StepReading(val totalSinceBoot: Long, val timeMillis: Long)

/** The step sensor (or the simulated one); emits while the run's service listens. */
interface StepSource {
    val readings: Flow<StepReading>

    /**
     * Asks the sensor for the steps it has counted but not reported yet, and returns once they were
     * emitted on [readings] (or after a short timeout). Called on Stop.
     * Returns false when there was nothing to flush (no sensor, not collecting, simulated).
     */
    suspend fun flush(): Boolean = false

    companion object {
        val None = object : StepSource {
            override val readings: Flow<StepReading> = kotlinx.coroutines.flow.emptyFlow()
        }
    }
}

/**
 * Steps and cadence of one run, from step-counter readings (pure, single-threaded like the engine).
 *
 * Only steps taken while recording count: a reading during a pause just moves the baseline. The
 * counter restarts at 0 after a reboot, so a smaller value is a new baseline, never negative steps;
 * an implausible jump (more than [MAX_STEPS_PER_SECOND] since the last reading) is dropped too.
 * Cadence is the counter's rise over the last [CADENCE_WINDOW_MILLIS]; the sensor reports with up
 * to 10 s delay, so it is null until enough readings exist and after [STALE_MILLIS] without one.
 */
class StepCounter(initialSteps: Int = 0) {
    var steps: Int = initialSteps
        private set

    /** True once any reading arrived: the phone has the sensor and the permission. */
    var hasReadings: Boolean = false
        private set

    private var lastTotal: Long? = null
    private var lastTime: Long? = null

    /** (reading time, counted steps) while recording, for the cadence. */
    private val window = ArrayDeque<Pair<Long, Int>>()

    fun onReading(reading: StepReading, recording: Boolean) {
        hasReadings = true
        val previousTotal = lastTotal
        val previousTime = lastTime
        lastTotal = reading.totalSinceBoot
        lastTime = reading.timeMillis
        if (!recording) {
            window.clear()
            return
        }
        if (previousTotal != null && previousTime != null) {
            val delta = reading.totalSinceBoot - previousTotal
            val seconds = ((reading.timeMillis - previousTime) / 1000.0).coerceAtLeast(1.0)
            if (delta in 1..(MAX_STEPS_PER_SECOND * seconds).toLong()) steps += delta.toInt()
        }
        window.addLast(reading.timeMillis to steps)
        while (window.size > 2 && reading.timeMillis - window[1].first >= CADENCE_WINDOW_MILLIS) window.removeFirst()
    }

    /** A pause started: the next reading only sets the baseline (see [onReading]). */
    fun onPause() = window.clear()

    /** Steps per minute at [timeMillis], or null if unknown. */
    fun cadenceAt(timeMillis: Long): Float? {
        if (window.size < 2) return null
        val (t0, s0) = window.first()
        val (t1, s1) = window.last()
        if (timeMillis - t1 > STALE_MILLIS) return null
        val span = t1 - t0
        if (span < MIN_SPAN_MILLIS) return null
        return ((s1 - s0) * 60_000.0 / span).toFloat()
    }

    companion object {
        const val CADENCE_WINDOW_MILLIS = 20_000L
        const val MIN_SPAN_MILLIS = 8_000L

        /** No reading for this long (counter latency is up to 10 s): the cadence is unknown. */
        const val STALE_MILLIS = 15_000L

        /** Faster than any runner (sprinters reach about 5); more is a broken reading. */
        const val MAX_STEPS_PER_SECOND = 6
    }
}

/** Run figures from the step count. */
object StepStats {
    /** Average steps per minute over the moving time; null without steps. */
    fun averageCadence(steps: Int?, movingTimeMillis: Long): Double? =
        if (steps == null || steps <= 0 || movingTimeMillis <= 0) null else steps * 60_000.0 / movingTimeMillis

    /** Average step length in metres; null without steps or distance. */
    fun stepLength(distanceMeters: Double, steps: Int?): Double? =
        if (steps == null || steps <= 0 || distanceMeters <= 0) null else distanceMeters / steps
}

/**
 * A simulated step sensor for the emulator (debug builds): about 170 steps per
 * minute, reported every [periodMillis] like a batching counter.
 */
class FakeStepSource(private val clock: Clock, private val periodMillis: Long = 2_000, private val stepsPerMinute: Double = 170.0) : StepSource {
    override val readings: Flow<StepReading> = flow {
        val start = clock.nowMillis()
        val bootOffset = 12_345L // a counter never starts at 0 for a run
        while (true) {
            val minutes = (clock.nowMillis() - start) / 60_000.0
            emit(StepReading(bootOffset + (minutes * stepsPerMinute).toLong(), clock.nowMillis()))
            delay(periodMillis)
        }
    }
}
