package dev.placeholder.running.core.location

import dev.placeholder.running.core.location.GpsReadinessRules.readiness
import org.junit.Assert.assertEquals
import org.junit.Test

class GpsReadinessTest {
    private val now = 1_000_000L

    private fun fix(ageMillis: Long, accuracy: Float?) =
        LocationFix(latitude = 52.47, longitude = 13.40, accuracyMeters = accuracy, timeMillis = now - ageMillis)

    @Test
    fun gpsSwitchedOffWinsOverEverything() {
        assertEquals(GpsReadiness.Off, readiness(gpsEnabled = false, lastFix = fix(0, 3f), nowMillis = now))
    }

    @Test
    fun noFixMeansSearching() {
        assertEquals(GpsReadiness.Searching, readiness(true, null, now))
    }

    @Test
    fun freshAccurateFixIsReady() {
        assertEquals(GpsReadiness.Ready, readiness(true, fix(ageMillis = 900, accuracy = 6f), now))
    }

    @Test
    fun accuracyExactlyAtThresholdIsReady() {
        assertEquals(GpsReadiness.Ready, readiness(true, fix(0, GpsReadinessRules.MAX_READY_ACCURACY_METERS), now))
    }

    @Test
    fun inaccurateFixIsWeak() {
        assertEquals(GpsReadiness.Weak, readiness(true, fix(0, 20.1f), now))
    }

    @Test
    fun unknownAccuracyIsWeak() {
        assertEquals(GpsReadiness.Weak, readiness(true, fix(0, null), now))
    }

    @Test
    fun fixAtMaxAgeStillCountsButOlderIsLost() {
        assertEquals(GpsReadiness.Ready, readiness(true, fix(GpsReadinessRules.MAX_FIX_AGE_MILLIS, 5f), now))
        assertEquals(GpsReadiness.Searching, readiness(true, fix(GpsReadinessRules.MAX_FIX_AGE_MILLIS + 1, 5f), now))
    }

    @Test
    fun fixWithFutureTimestampCountsAsFresh() {
        assertEquals(GpsReadiness.Ready, readiness(true, fix(ageMillis = -2_000, accuracy = 5f), now))
    }
}
