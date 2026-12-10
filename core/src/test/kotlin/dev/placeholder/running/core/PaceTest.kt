package dev.placeholder.running.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PaceTest {
    @Test
    fun fiveKmInTwentySevenAndAHalfMinutesIsFiveThirty() {
        val pace = paceSecondsPerKm(distanceMeters = 5000.0, durationSeconds = 1650)
        assertEquals(330.0, pace!!, 1e-9)
        assertEquals("5:30", formatPace(pace))
    }

    @Test
    fun noDistanceMeansNoPace() {
        assertNull(paceSecondsPerKm(distanceMeters = 0.0, durationSeconds = 60))
    }

    @Test
    fun formatRoundsToWholeSeconds() {
        assertEquals("4:00", formatPace(239.6))
        assertEquals("10:05", formatPace(605.0))
    }

    @Test(expected = IllegalArgumentException::class)
    fun negativeDurationIsRejected() {
        paceSecondsPerKm(distanceMeters = 100.0, durationSeconds = -1)
    }
}
