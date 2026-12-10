package dev.placeholder.running.core.recording

import dev.placeholder.running.core.analysis.RunAnalysis
import dev.placeholder.running.core.location.LocationFix
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The live moving time (RecordingEngine) and the one recomputed from the stored points
 * (RunAnalysis: splits, summary, best efforts) must agree. Emulator, 2026-11-27: 2:27 moving
 * time on the summary, but 2:42 in the only split after standing at the start.
 */
class MovingTimeConsistencyTest {
    private val clock = FakeClock()
    private val points = mutableListOf<TrackPoint>()

    private fun fix(metersNorth: Double, speed: Float?) = LocationFix(
        latitude = 52.47 + metersNorth / 111_195.0,
        longitude = 13.40,
        accuracyMeters = 5f,
        timeMillis = clock.now,
        speedMetersPerSecond = speed,
    )

    /** [seconds] fixes, one per second, moving north at [mps]; [speed] is what the GPS reports. */
    private fun RecordingEngine.go(seconds: Int, mps: Double, from: Double, speed: (Double) -> Float?): Double {
        var pos = from
        repeat(seconds) {
            clock.now += 1000
            pos += mps
            points += onFix(fix(pos, speed(mps)))
        }
        return pos
    }

    /**
     * [toleranceSeconds]: an auto-pause mid-run needs a few seconds to notice the stop and the
     * restart, which the live clock and the points measure slightly differently. Finished runs store
     * the totals from the points (RunRepository.finishRun), so the summary and its splits agree exactly.
     */
    private fun assertSameMovingTime(engine: RecordingEngine, toleranceSeconds: Double = 1.0) {
        val live = engine.finish().movingTimeMillis
        val analysis = RunAnalysis.of(points)
        assertEquals("moving time", live / 1000.0, analysis.movingTimeMillis / 1000.0, toleranceSeconds)
        assertEquals("splits add up", analysis.movingTimeMillis / 1000.0, analysis.splits.sumOf { it.durationMillis } / 1000.0, 1.0)
    }

    private val emulatorSpeed: (Double) -> Float? = { 0f } // the emulator reports 0 m/s for every fix
    private val realSpeed: (Double) -> Float? = { it.toFloat() }

    @Test
    fun standingAtTheStartIsNotMovingTime_emulator() {
        val engine = RecordingEngine(clock)
        points += engine.onFix(fix(0.0, 0f))
        var at = engine.go(20, 0.0, 0.0, emulatorSpeed) // standing: auto-pause at the start
        at = engine.go(300, 3.0, at, emulatorSpeed)
        assertSameMovingTime(engine)
    }

    @Test
    fun standingAtTheStartIsNotMovingTime_realSpeeds() {
        val engine = RecordingEngine(clock)
        points += engine.onFix(fix(0.0, 0f))
        var at = engine.go(20, 0.0, 0.0, realSpeed)
        at = engine.go(300, 3.0, at, realSpeed)
        assertSameMovingTime(engine)
    }

    @Test
    fun autoPauseMidRunIsNotMovingTime_emulator() {
        val engine = RecordingEngine(clock)
        points += engine.onFix(fix(0.0, 0f))
        var at = engine.go(120, 3.0, 0.0, emulatorSpeed)
        at = engine.go(30, 0.0, at, emulatorSpeed) // traffic light
        at = engine.go(120, 3.0, at, emulatorSpeed)
        assertSameMovingTime(engine, toleranceSeconds = 6.0)
    }

    @Test
    fun autoPauseMidRunIsNotMovingTime_realSpeeds() {
        val engine = RecordingEngine(clock)
        points += engine.onFix(fix(0.0, 0f))
        var at = engine.go(120, 3.0, 0.0, realSpeed)
        at = engine.go(30, 0.0, at, realSpeed)
        at = engine.go(120, 3.0, at, realSpeed)
        assertSameMovingTime(engine, toleranceSeconds = 6.0)
    }

    /**
     * A phone test run: walking slowly, the Doppler speed dips below 1 km/h, the run
     * auto-pauses while the walker keeps going, and the way covered until the resume was lost.
     */
    @Test
    fun anAutoPauseWhileStillWalkingLosesNoDistance() {
        val engine = RecordingEngine(clock)
        points += engine.onFix(fix(0.0, 0.8f))
        var at = engine.go(120, 0.8, 0.0, realSpeed)
        at = engine.go(15, 0.8, at, { 0.1f }) // still walking, but the GPS says "standing": auto-pause
        assertEquals(RunStatus.PAUSED, engine.snapshot().status)
        at = engine.go(60, 0.8, at, realSpeed)
        assertEquals(RunStatus.RECORDING, engine.snapshot().status)
        val live = engine.snapshot().distanceMeters
        assertEquals("walked distance", 195 * 0.8, live, 2.0)
        assertEquals("stored = live", live, RunAnalysis.of(points).distanceMeters, 0.5)
        assertEquals("moving time", 195.0, engine.snapshot().movingTimeMillis / 1000.0, 10.0)
        assertSameMovingTime(engine, toleranceSeconds = 2.0)
    }

    @Test
    fun movingOffAfterStandingCountsFromTheMomentOfLeaving() {
        val engine = RecordingEngine(clock)
        points += engine.onFix(fix(0.0, 3f))
        var at = engine.go(120, 3.0, 0.0, realSpeed)
        at = engine.go(60, 0.0, at, { 0f }) // a minute at the traffic light
        at = engine.go(120, 3.0, at, realSpeed)
        assertEquals(240 * 3.0, engine.snapshot().distanceMeters, 4.0)
        assertEquals("the minute standing is not moving time", 240.0, engine.snapshot().movingTimeMillis / 1000.0, 8.0)
        assertSameMovingTime(engine, toleranceSeconds = 6.0)
    }

    /** Code review, 2026-11-27: GPS drift while standing kept every fix over 5 m from the pause spot. */
    @Test
    fun standingWithGpsDriftIsNotMovingTime() {
        val engine = RecordingEngine(clock)
        points += engine.onFix(fix(0.0, 3f))
        var at = engine.go(120, 3.0, 0.0, realSpeed)
        repeat(60) { i -> // a minute at the traffic light, the position wandering 8-10 m from where the runner stopped
            clock.now += 1000
            points += engine.onFix(fix(at + 8.0 + (i % 3), 0f))
        }
        at = engine.go(120, 3.0, at + 9.0, realSpeed)
        // Before the fix: 306 s (the whole minute counted). The sudden 8 m jump looks like movement for
        // a few seconds before the auto-pause notices, hence 10 s tolerance.
        assertEquals("the minute standing is not moving time", 240.0, engine.snapshot().movingTimeMillis / 1000.0, 10.0)
    }

    @Test
    fun straightRunAgrees() {
        val engine = RecordingEngine(clock)
        points += engine.onFix(fix(0.0, 3f))
        engine.go(300, 3.0, 0.0, realSpeed)
        assertSameMovingTime(engine)
    }
}
