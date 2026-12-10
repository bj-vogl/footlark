package dev.placeholder.running.core.steps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StepCounterTest {
    private val t0 = 1_800_000_000_000L

    /** Readings every [everyMs] at [spm] steps per minute, from [fromMs] for [seconds]. */
    private fun StepCounter.feed(startTotal: Long, fromMs: Long, seconds: Int, spm: Double, recording: Boolean = true, everyMs: Long = 2_000): Long {
        var total = startTotal
        var t = fromMs
        val end = fromMs + seconds * 1000L
        while (t <= end) {
            onReading(StepReading(total, t), recording)
            t += everyMs
            total += Math.round(spm * everyMs / 60_000.0)
        }
        return total
    }

    @Test
    fun countsOnlyTheStepsOfTheRunNotTheCounterSinceBoot() {
        val c = StepCounter()
        assertFalse(c.hasReadings)
        c.feed(startTotal = 50_000, fromMs = t0, seconds = 60, spm = 180.0)
        assertTrue(c.hasReadings)
        assertEquals(180.0, c.steps.toDouble(), 6.0)
    }

    @Test
    fun cadenceFromTheLastTwentySeconds() {
        val c = StepCounter()
        val total = c.feed(10_000, t0, 60, spm = 150.0)
        c.feed(total, t0 + 62_000, 40, spm = 180.0)
        assertEquals(180.0, c.cadenceAt(t0 + 102_000)!!.toDouble(), 6.0)
    }

    @Test
    fun noCadenceUntilEnoughReadingsOrWhenStale() {
        val c = StepCounter()
        c.onReading(StepReading(100, t0), true)
        c.onReading(StepReading(110, t0 + 4_000), true)
        assertNull("4 s are too short", c.cadenceAt(t0 + 4_000))
        c.onReading(StepReading(130, t0 + 10_000), true)
        assertEquals(180f, c.cadenceAt(t0 + 10_000)!!, 1f)
        assertNull("no reading for 16 s", c.cadenceAt(t0 + 26_000))
    }

    @Test
    fun stepsDuringAPauseDoNotCount() {
        val c = StepCounter()
        var total = c.feed(1_000, t0, 30, spm = 180.0)
        val before = c.steps
        c.onPause()
        total = c.feed(total, t0 + 32_000, 60, spm = 100.0, recording = false) // walking to the car
        assertEquals(before, c.steps)
        assertNull(c.cadenceAt(t0 + 92_000))
        c.feed(total, t0 + 94_000, 30, spm = 180.0)
        assertEquals(before + 90.0, c.steps.toDouble(), 6.0)
    }

    @Test
    fun aRebootResetOrABrokenJumpIsNoSteps() {
        val c = StepCounter()
        c.onReading(StepReading(20_000, t0), true)
        c.onReading(StepReading(20_006, t0 + 2_000), true)
        c.onReading(StepReading(3, t0 + 4_000), true) // counter restarted
        c.onReading(StepReading(9, t0 + 6_000), true)
        c.onReading(StepReading(90_000, t0 + 8_000), true) // impossible: 90,000 steps in 2 s
        assertEquals(12, c.steps)
    }

    @Test
    fun restoredRunKeepsItsSteps() {
        val c = StepCounter(initialSteps = 500)
        c.feed(77_000, t0, 10, spm = 180.0)
        assertEquals(530.0, c.steps.toDouble(), 3.0)
    }

    @Test
    fun averageCadenceAndStepLength() {
        assertEquals(170.0, StepStats.averageCadence(1_700, 600_000)!!, 0.01)
        assertEquals(1.1, StepStats.stepLength(1_870.0, 1_700)!!, 0.001)
        assertNull(StepStats.averageCadence(null, 600_000))
        assertNull(StepStats.averageCadence(0, 600_000))
        assertNull(StepStats.stepLength(0.0, 1_700))
    }
}
