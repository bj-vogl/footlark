package dev.placeholder.running.core.gpx

import dev.placeholder.running.core.analysis.RunAnalysis
import dev.placeholder.running.core.recording.TrackPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringWriter
import kotlin.math.abs

class GpxRoundTripTest {
    private fun fixture() = javaClass.getResourceAsStream("/gpx/synthetic-intervals-5km.gpx")!!.use { GpxReader.readTrackPoints(it) }

    private fun toTrack(points: List<GpxReader.GpxPoint>): List<TrackPoint> {
        val fixes = GpxReader.toFixes(points, startMillis = points.first().timeMillis!!)
        return points.indices.map { i -> TrackPoint(seq = i, segment = points[i].segment, fix = fixes[i]) }
    }

    @Test
    fun readerKeepsSegments() {
        val pts = fixture()
        assertEquals(setOf(0, 1), pts.map { it.segment }.toSet())
        assertEquals(1839, pts.size)
    }

    /** Export and re-import give the same distance (within 0.5 %) and point count. */
    @Test
    fun exportThenImportKeepsDistancePointsAndPauses() {
        val original = toTrack(fixture())
        val out = StringWriter()
        GpxWriter.write(out, "Intervals & hills <test>", original)
        val reimported = toTrack(GpxReader.readTrackPoints(out.toString().byteInputStream()))

        assertEquals(original.size, reimported.size)
        assertEquals(original.map { it.segment }, reimported.map { it.segment })
        val a = RunAnalysis.of(original)
        val b = RunAnalysis.of(reimported)
        assertTrue("${a.distanceMeters} vs ${b.distanceMeters}", abs(a.distanceMeters - b.distanceMeters) / a.distanceMeters < 0.005)
        assertEquals(a.movingTimeMillis, b.movingTimeMillis)
        assertTrue(out.toString().contains("<name>Intervals &amp; hills &lt;test&gt;</name>"))
    }
}
