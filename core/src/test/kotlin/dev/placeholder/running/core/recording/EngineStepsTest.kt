package dev.placeholder.running.core.recording

import dev.placeholder.running.core.location.LocationFix
import dev.placeholder.running.core.steps.StepReading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Steps and cadence in the recording engine. */
class EngineStepsTest {
    private val clock = FakeClock()
    private var counter = 40_000L

    private fun fix(metersNorth: Double, speed: Float = 3f) = LocationFix(52.47 + metersNorth / 111_195.0, 13.40, 5f, clock.now, speedMetersPerSecond = speed)

    /** One second: a fix 3 m further and, every 2 s, a step reading at 180 steps per minute. */
    private fun RecordingEngine.second(pos: Double, steps: Boolean = true): List<TrackPoint> {
        clock.now += 1000
        if (steps && (clock.now / 1000) % 2 == 0L) {
            counter += 6
            onSteps(StepReading(counter, clock.now))
        }
        return onFix(fix(pos))
    }

    @Test
    fun withoutAStepSensorThereAreNoSteps() {
        val engine = RecordingEngine(clock)
        engine.onFix(fix(0.0))
        repeat(60) { engine.second(3.0 * (it + 1), steps = false) }
        assertNull(engine.snapshot().steps)
        assertNull(engine.snapshot().cadenceSpm)
    }

    @Test
    fun pointsCarryTheCadenceAndTheSnapshotTheSteps() {
        val engine = RecordingEngine(clock)
        engine.onFix(fix(0.0))
        val points = (1..120).flatMap { engine.second(3.0 * it) }
        val s = engine.snapshot()
        assertEquals(360.0, s.steps!!.toDouble(), 8.0) // 2 min at 180 spm
        assertEquals(180f, s.cadenceSpm!!, 5f)
        assertEquals(180f, points.last().cadenceSpm!!, 5f)
        assertNull("the first seconds have no cadence yet", points.first().cadenceSpm)
    }

    @Test
    fun stepsWhilePausedDoNotCount() {
        val engine = RecordingEngine(clock)
        engine.onFix(fix(0.0))
        repeat(60) { engine.second(3.0 * (it + 1)) }
        val before = engine.snapshot().steps!!
        engine.pause()
        repeat(60) { // walking around while paused
            clock.now += 1000
            counter += 3
            engine.onSteps(StepReading(counter, clock.now))
        }
        assertEquals(before, engine.snapshot().steps)
        assertNull(engine.snapshot().cadenceSpm)
        engine.resume()
        repeat(30) { engine.second(180.0 + 3.0 * (it + 1)) }
        assertEquals(before + 90.0, engine.snapshot().steps!!.toDouble(), 10.0)
    }

    /** A 100-step test on a phone counted only 90: the first steps fell into the auto-pause at the start. */
    @Test
    fun stepsDuringAnAutoPauseCount() {
        val engine = RecordingEngine(clock)
        engine.onFix(fix(0.0))
        repeat(60) { engine.second(3.0 * (it + 1)) }
        val before = engine.snapshot().steps!!
        repeat(20) { // the GPS says standing (auto-pause), but the step counter keeps counting
            clock.now += 1000
            counter += 2
            engine.onSteps(StepReading(counter, clock.now))
            engine.onFix(fix(180.0, speed = 0f))
        }
        assertEquals(PauseReason.AUTO, engine.snapshot().pauseReason)
        assertEquals(before + 40, engine.snapshot().steps)
    }

    @Test
    fun stepsReportedLateButTakenBeforeStopCount() {
        val engine = RecordingEngine(clock)
        engine.onFix(fix(0.0))
        repeat(60) { engine.second(3.0 * (it + 1)) }
        val stoppedAt = clock.now
        val before = engine.finish().steps!!
        clock.now += 800 // the flush on Stop delivers what the sensor still held
        counter += 5
        engine.onSteps(StepReading(counter, stoppedAt - 1_000))
        assertEquals(before + 5, engine.snapshot().steps)
        counter += 7
        engine.onSteps(StepReading(counter, stoppedAt + 2_000)) // walking away after Stop
        assertEquals(before + 5, engine.snapshot().steps)
    }

    @Test
    fun aRestoredRunKeepsItsSteps() {
        val engine = RecordingEngine(clock, restored = RestoredRun(clock.now - 600_000, 500_000, emptyList(), steps = 1_400))
        assertEquals(1_400, engine.snapshot().steps)
        engine.resume()
        engine.onFix(fix(0.0))
        repeat(20) { engine.second(3.0 * (it + 1)) }
        assertEquals(1_460.0, engine.snapshot().steps!!.toDouble(), 8.0)
    }
}
