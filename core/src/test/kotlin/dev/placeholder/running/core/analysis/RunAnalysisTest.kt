package dev.placeholder.running.core.analysis

import dev.placeholder.running.core.gpx.GpxReader
import dev.placeholder.running.core.location.LocationFix
import dev.placeholder.running.core.recording.TrackPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class RunAnalysisTest {
    private val t0 = 1_700_000_000_000L
    private val metersPerDegree = 111_195.0

    /** Points running north at [mps] for [seconds], starting [fromMeters] north, at [startSecond]. */
    private fun leg(
        seconds: Int,
        mps: Double,
        segment: Int = 0,
        fromMeters: Double = 0.0,
        startSecond: Long = 0,
        seqStart: Int = 0,
        altitude: (Int) -> Double? = { null },
    ) = (0..seconds).map { s ->
        TrackPoint(
            seq = seqStart + s,
            segment = segment,
            fix = LocationFix(52.47 + (fromMeters + s * mps) / metersPerDegree, 13.40, 4f, t0 + (startSecond + s) * 1000, altitudeMeters = altitude(s)),
        )
    }

    @Test
    fun splitsAreExactKilometresAndAddUp() {
        val a = RunAnalysis.of(leg(seconds = 1000, mps = 2.5)) // 2.5 km in 1000 s
        assertEquals(2_500.0, a.distanceMeters, 1.0)
        assertEquals(3, a.splits.size)
        assertEquals(1000.0, a.splits[0].distanceMeters, 0.0)
        assertEquals(400_000.0, a.splits[0].durationMillis.toDouble(), 500.0) // 6:40 /km
        assertEquals(400.0, a.splits[0].paceSecPerKm!!, 0.5)
        assertEquals(500.0, a.splits[2].distanceMeters, 1.0)
        // Splits add up to the total distance and time.
        assertEquals(a.distanceMeters, a.splits.sumOf { it.distanceMeters }, 1e-6)
        assertEquals(a.movingTimeMillis.toDouble(), a.splits.sumOf { it.durationMillis }.toDouble(), 2.0)
    }

    @Test
    fun aTinyLastSplitIsFoldedIntoTheKmBefore() {
        // 1 km at 2.5 m/s, then 11 s creeping 1 m/s (standing before Stop): 1011 m, no "11 m" split.
        val run = leg(seconds = 400, mps = 2.5)
        val creep = leg(seconds = 11, mps = 1.0, fromMeters = 1_000.0, startSecond = 400, seqStart = 401).drop(1)
        val a = RunAnalysis.of(run + creep)
        assertEquals(1, a.splits.size)
        assertEquals(1_011.0, a.splits[0].distanceMeters, 1.0)
        assertEquals(411_000.0, a.splits[0].durationMillis.toDouble(), 500.0)
        assertEquals(listOf(1), a.kmMarkers.map { it.km })
        assertEquals(a.distanceMeters, a.splits.sumOf { it.distanceMeters }, 1e-6)
        assertEquals(a.movingTimeMillis.toDouble(), a.splits.sumOf { it.durationMillis }.toDouble(), 2.0)
    }

    @Test
    fun aRunUnder20MetresKeepsItsOnlySplit() {
        val a = RunAnalysis.of(leg(seconds = 10, mps = 1.5))
        assertEquals(1, a.splits.size)
        assertEquals(15.0, a.splits[0].distanceMeters, 1.0)
    }

    @Test
    fun aLastSplitOf20MetresOrMoreStays() {
        val a = RunAnalysis.of(leg(seconds = 410, mps = 2.5)) // 1025 m
        assertEquals(2, a.splits.size)
        assertEquals(25.0, a.splits[1].distanceMeters, 1.0)
    }

    @Test
    fun kmMarkersSitAtTheKilometre() {
        val a = RunAnalysis.of(leg(seconds = 1000, mps = 2.5))
        assertEquals(listOf(1, 2), a.kmMarkers.map { it.km })
        val oneKmNorth = 52.47 + 1000.0 / metersPerDegree
        assertEquals(oneKmNorth, a.kmMarkers[0].position.latitude, 1e-6)
    }

    @Test
    fun pausesAddNeitherDistanceNorTimeAndSplitTheLine() {
        val first = leg(seconds = 200, mps = 3.0)
        // 10 minutes later, 300 m further on (walked during the pause): not counted.
        val second = leg(seconds = 200, mps = 3.0, segment = 1, fromMeters = 900.0, startSecond = 800, seqStart = 201)
        val a = RunAnalysis.of(first + second)
        assertEquals(1_200.0, a.distanceMeters, 1.0)
        assertEquals(400_000L, a.movingTimeMillis)
        assertEquals(2, a.segments.size)
        assertTrue("no piece across the pause", a.pieces.none { abs(it.to.latitude - it.from.latitude) * metersPerDegree > 10 })
        assertEquals(a.distanceMeters, a.splits.sumOf { it.distanceMeters }, 1e-6)
        assertEquals(a.movingTimeMillis.toDouble(), a.splits.sumOf { it.durationMillis }.toDouble(), 2.0)
    }

    @Test
    fun bestKmFindsTheFastestStretchAnywhere() {
        // 600 m slow (2 m/s), 1200 m fast (4 m/s = 4:10 /km), 600 m slow.
        val slow1 = leg(seconds = 300, mps = 2.0)
        val fast = leg(seconds = 300, mps = 4.0, fromMeters = 600.0, startSecond = 300, seqStart = 301).drop(1)
        val slow2 = leg(seconds = 300, mps = 2.0, fromMeters = 1_800.0, startSecond = 600, seqStart = 601).drop(1)
        val a = RunAnalysis.of(slow1 + fast + slow2)
        assertEquals(250.0, a.bestKmPaceSecPerKm!!, 1.0)
        assertEquals(250_000.0, a.bestEffortsMillis.getValue(1_000).toDouble(), 1_000.0)
        assertEquals(setOf(1_000), a.bestEffortsMillis.keys) // 2.4 km: no 5 km effort
        assertNull(RunAnalysis.of(leg(seconds = 100, mps = 3.0)).bestKmPaceSecPerKm)
    }

    @Test
    fun paceIsKnownAlongTheWholeRoute() {
        val a = RunAnalysis.of(leg(seconds = 300, mps = 3.0))
        assertTrue(a.pieces.all { it.paceSecPerKm != null })
        assertEquals(333.3, a.pace.last().value, 0.5)
    }

    @Test
    fun replayedLoopSplitsAddUp() {
        val pts = javaClass.getResourceAsStream("/gpx/synthetic-loop-2km.gpx")!!.use { GpxReader.readTrackPoints(it) }
        val fixes = GpxReader.toFixes(pts, startMillis = t0)
        val track = fixes.mapIndexed { i, f -> TrackPoint(i, segment = if (i < 300) 0 else 1, fix = f) }
        val a = RunAnalysis.of(track)
        assertEquals(a.distanceMeters, a.splits.sumOf { it.distanceMeters }, 1e-6)
        assertEquals(a.movingTimeMillis.toDouble(), a.splits.sumOf { it.durationMillis }.toDouble(), 3.0)
        // One marker per full km; the last split is either a shorter rest or has a tiny rest folded in.
        assertTrue(a.kmMarkers.size in a.splits.size - 1..a.splits.size)
    }

    @Test
    fun colouredStretchesMergeSamePaceAndNeverCrossAPause() {
        val first = leg(seconds = 200, mps = 3.0)
        val second = leg(seconds = 200, mps = 4.0, segment = 1, fromMeters = 900.0, startSecond = 800, seqStart = 201)
        val a = RunAnalysis.of(first + second)
        val stretches = coloredStretches(a, PaceScale.of(a.pace.map { it.value }))
        // Steady pace in each segment: a few long stretches, not hundreds of 3 m pieces.
        assertTrue("${stretches.size} stretches", stretches.size in 2..6)
        assertEquals(a.pieces.size, stretches.sumOf { it.points.size - 1 })
        // No stretch jumps the 300 m pause gap.
        assertTrue(stretches.all { s -> s.points.zipWithNext().all { (p, q) -> abs(q.latitude - p.latitude) * metersPerDegree < 10 } })
        // The slower first segment and the faster second one get different colours.
        assertTrue(stretches.first().bin != stretches.last().bin)
    }

    @Test
    fun emptyRunHasNothing() {
        val a = RunAnalysis.of(emptyList())
        assertEquals(0.0, a.distanceMeters, 0.0)
        assertTrue(a.splits.isEmpty())
        assertNull(a.bounds)
    }

    @Test
    fun paceScaleIgnoresOutliers() {
        val paces = List(98) { 300.0 + it } + listOf(60.0, 3_000.0) // two GPS outliers
        val scale = PaceScale.of(paces)!!
        assertTrue(scale.fastest > 290 && scale.slowest < 400)
        assertEquals(1.0, scale.fraction(60.0)!!, 0.0)
        assertEquals(0.0, scale.fraction(3_000.0)!!, 0.0)
        assertNull(scale.fraction(null))
    }
}
