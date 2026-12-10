package dev.placeholder.running.map

import dev.placeholder.running.core.location.LocationFix
import dev.placeholder.running.core.recording.TrackPoint
import org.junit.Assert.assertEquals
import org.junit.Test
import org.maplibre.geojson.LineString

class LiveTrackLineTest {
    private fun point(seq: Int, segment: Int) =
        TrackPoint(seq, segment, LocationFix(52.47 + seq * 1e-4, 13.40, 4f, seq * 1000L))

    @Test
    fun oneLinePerSegmentSoNoLineCrossesAPause() {
        val track = (0..4).map { point(it, 0) } + point(5, 1) + (6..8).map { point(it, 2) }
        val lines = trackFeatures(track).features()!!.map { it.geometry() as LineString }
        // Segment 1 has a single point: nothing to draw yet.
        assertEquals(listOf(5, 3), lines.map { it.coordinates().size })
        // GeoJSON is longitude first.
        assertEquals(13.40, lines.first().coordinates().first().longitude(), 1e-9)
        assertEquals(52.47, lines.first().coordinates().first().latitude(), 1e-9)
    }

    @Test
    fun noPointsNoLine() {
        assertEquals(0, trackFeatures(emptyList()).features()!!.size)
    }
}
