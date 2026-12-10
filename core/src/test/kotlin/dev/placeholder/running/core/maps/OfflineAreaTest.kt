package dev.placeholder.running.core.maps

import dev.placeholder.running.core.analysis.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineAreaTest {
    private val berlin = LatLon(52.52, 13.40)

    @Test
    fun theEstimateMatchesBothBerlinMeasurementsAtTheirDensity() {
        // 68 × 68 km: 88.4 MB measured, zoom-14 tiles averaging 28 KB.
        val wide = OfflineArea.around(LatLon(52.47, 13.40), 68.0)
        assertEquals(88.4, OfflineArea.estimatedBytes(wide, 28_000) / 1e6, 8.0)
        // Central Berlin, 90 KB a tile: 32 × 32 km is far over 50 MB (that download stopped).
        assertTrue(OfflineArea.estimatedBytes(OfflineArea.around(LatLon(52.47, 13.40), 32.0), 90_000) > OfflineArea.MAX_BYTES)
    }

    @Test
    fun fitShrinksToTheMeasuredDensityAroundTheSameCentre() {
        val frame = OfflineArea.largestAround(berlin)
        assertTrue("frame ${frame.widthKm}", frame.widthKm > 60) // tile rule only before measuring
        val city = OfflineArea.fitTo(frame, 90_000)
        assertTrue(OfflineArea.estimatedBytes(city, 90_000) <= OfflineArea.MAX_ESTIMATED_BYTES)
        assertTrue("city ${city.widthKm}", city.widthKm in 20.0..30.0) // 26 km in central Berlin
        assertEquals(frame.center.latitude, city.center.latitude, 1e-9)
        val country = OfflineArea.fitTo(frame, 8_000)
        assertTrue("country ${country.widthKm}", country.widthKm > 55)
    }

    @Test
    fun samplesAreSpreadOverTheArea() {
        val s = OfflineArea.sampleTiles(OfflineArea.around(berlin, 30.0))
        assertEquals(20, s.size)
        assertTrue(s.map { it.first }.toSet().size >= 5 && s.map { it.second }.toSet().size >= 4)
        // Central Berlin sampled 63 KB but downloaded 81 KB: the planned size covers that.
        assertTrue(OfflineArea.plannedZ14Bytes(63_000) >= 81_000)
    }

    @Test
    fun proposedAreaCoversTheRunsOrFallsBackAroundTheNewest() {
        assertNull(OfflineArea.proposed(emptyList()))
        val local = listOf(berlin, LatLon(52.45, 13.30), LatLon(52.55, 13.50))
        val box = OfflineArea.proposed(local)!!
        assertTrue(local.all(box::contains))
        assertTrue("width ${box.widthKm}", box.widthKm in 19.5..30.0)
        // One run (or only the current position): at least 20 × 20 km around it.
        val single = OfflineArea.proposed(listOf(berlin))!!
        assertEquals(20.0, single.widthKm, 0.5)
        assertEquals(20.0, single.heightKm, 0.5)
        // A holiday run 500 km away: the area goes around the newest run, within the limit.
        val far = local + LatLon(48.14, 11.58)
        val fallback = OfflineArea.proposed(far)!!
        assertTrue(fallback.contains(LatLon(48.14, 11.58)))
        assertTrue(OfflineArea.allowed(fallback))
    }

    @Test
    fun farNorthTheAllowedSquareShrinks() {
        val box = OfflineArea.largestAround(LatLon(78.2, 15.6)) // Svalbard: tiles are tiny there
        assertTrue(OfflineArea.allowed(box))
        assertTrue(box.widthKm < 70)
    }
}
