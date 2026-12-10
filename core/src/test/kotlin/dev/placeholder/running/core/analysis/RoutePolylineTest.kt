package dev.placeholder.running.core.analysis

import dev.placeholder.running.core.gpx.GpxReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutePolylineTest {
    @Test
    fun knownEncodingFromTheFormatDescription() {
        // Reference example of the encoded polyline format.
        val line = listOf(LatLon(38.5, -120.2), LatLon(40.7, -120.95), LatLon(43.252, -126.453))
        assertEquals("_p~iF~ps|U_ulLnnqC_mqNvxq`@", RoutePolyline.encode(listOf(line), toleranceMeters = 0.0))
        val decoded = RoutePolyline.decode("_p~iF~ps|U_ulLnnqC_mqNvxq`@").single()
        assertEquals(43.252, decoded[2].latitude, 1e-9)
        assertEquals(-126.453, decoded[2].longitude, 1e-9)
    }

    @Test
    fun simplifiedRouteIsSmallAndKeepsSegments() {
        val pts = javaClass.getResourceAsStream("/gpx/synthetic-intervals-5km.gpx")!!.use { GpxReader.readTrackPoints(it) }
        val segments = pts.groupBy { it.segment }.toSortedMap().values.map { s -> s.map { LatLon(it.latitude, it.longitude) } }
        val encoded = RoutePolyline.encode(segments)
        val decoded = RoutePolyline.decode(encoded)
        assertEquals(2, decoded.size)
        assertTrue("${encoded.length} chars", encoded.length < 1_500) // 1839 points -> a few hundred chars
        assertEquals(segments[0].first().latitude, decoded[0].first().latitude, 1e-5)
        assertEquals(segments[1].last().longitude, decoded[1].last().longitude, 1e-5)
    }

    @Test
    fun emptyInputs() {
        assertEquals("", RoutePolyline.encode(emptyList()))
        assertTrue(RoutePolyline.decode(null).isEmpty())
        assertTrue(RoutePolyline.decode("").isEmpty())
    }
}
