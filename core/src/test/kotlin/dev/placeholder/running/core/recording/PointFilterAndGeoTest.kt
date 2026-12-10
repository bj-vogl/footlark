package dev.placeholder.running.core.recording

import dev.placeholder.running.core.location.Geo
import dev.placeholder.running.core.location.LocationFix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PointFilterAndGeoTest {
    private val config = RecordingConfig()

    private fun fix(lat: Double, time: Long, accuracy: Float? = 5f) = LocationFix(lat, 13.4, accuracy, time)

    @Test
    fun haversineMatchesKnownDistances() {
        // One degree of latitude is about 111.2 km on the mean-radius sphere.
        assertEquals(111_195.0, Geo.distanceMeters(52.0, 13.0, 53.0, 13.0), 1.0)
        // Berlin TV tower to Brandenburg Gate, about 2.2 km.
        assertEquals(2_190.0, Geo.distanceMeters(52.520817, 13.409419, 52.516275, 13.377704), 30.0)
        assertEquals(0.0, Geo.distanceMeters(52.0, 13.0, 52.0, 13.0), 0.0)
    }

    @Test
    fun acceptsFirstFixAndUnknownAccuracy() {
        assertNull(rejectionOf(fix(52.0, 0), null, config))
        assertNull(rejectionOf(fix(52.0, 0, accuracy = null), null, config))
    }

    @Test
    fun rejectsInaccurateFix() {
        assertEquals(Rejection.InaccurateFix, rejectionOf(fix(52.0, 0, accuracy = 20.5f), null, config))
        assertNull(rejectionOf(fix(52.0, 0, accuracy = 20f), null, config))
    }

    @Test
    fun rejectsJumpFasterThan12MetresPerSecond() {
        val a = fix(52.0, 0)
        val ok = fix(52.0 + 11.0 / 111_195.0, 1000)
        val tooFast = fix(52.0 + 13.0 / 111_195.0, 1000)
        assertNull(rejectionOf(ok, a, config))
        assertEquals(Rejection.ImpossibleJump, rejectionOf(tooFast, a, config))
    }

    @Test
    fun rejectsFixThatIsNotNewer() {
        assertEquals(Rejection.NotNewer, rejectionOf(fix(52.0, 1000), fix(52.0, 1000), config))
    }
}
