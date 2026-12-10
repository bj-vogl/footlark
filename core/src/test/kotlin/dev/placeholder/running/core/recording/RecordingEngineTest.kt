package dev.placeholder.running.core.recording

import dev.placeholder.running.core.gpx.GpxReader
import dev.placeholder.running.core.location.Clock
import dev.placeholder.running.core.location.Geo
import dev.placeholder.running.core.location.LocationFix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class FakeClock(var now: Long = 1_700_000_000_000L) : Clock {
    override fun nowMillis() = now
}

class RecordingEngineTest {
    private val clock = FakeClock()

    /** A point [metersNorth] north of a base position, at the clock's current time. */
    private fun fix(metersNorth: Double, accuracy: Float? = 5f, speed: Float? = null) = LocationFix(
        latitude = 52.47 + metersNorth / 111_195.0,
        longitude = 13.40,
        accuracyMeters = accuracy,
        timeMillis = clock.now,
        speedMetersPerSecond = speed,
    )

    /** Runs north at [mps] for [seconds], one fix per second, starting at [fromMeters]. */
    private fun RecordingEngine.run(seconds: Int, mps: Double, fromMeters: Double = 0.0): Double {
        var pos = fromMeters
        repeat(seconds) {
            clock.now += 1000
            pos += mps
            onFix(fix(pos))
        }
        return pos
    }

    @Test
    fun straightRunCountsDistanceAndTime() {
        val engine = RecordingEngine(clock)
        engine.onFix(fix(0.0))
        engine.run(seconds = 100, mps = 3.0)
        val s = engine.snapshot()
        assertEquals(300.0, s.distanceMeters, 0.5)
        assertEquals(100_000L, s.movingTimeMillis)
        assertEquals(333.3, s.averagePaceSecPerKm!!, 0.5) // 3 m/s = 5:33 min/km
        assertEquals(333.3, s.currentPaceSecPerKm!!, 0.5)
        // Start phase: the fixes at 3, 6 and 9 m are within 10 m of the start point, so they are
        // not stored; the distance to 12 m counts as a straight line.
        assertEquals(98, s.pointCount)
    }

    /** Android's last known position can be old and far away; it must not start the track. */
    @Test
    fun staleLastKnownPositionIsNotPartOfTheRun() {
        val engine = RecordingEngine(clock)
        val stale = fix(-20_000.0).copy(timeMillis = clock.now - 3_600_000) // an hour old, 20 km away
        assertTrue(engine.onFix(stale).isEmpty())
        // Even a second old is too old: the GPS may still be settling (Phone 2a, 2026-11-24).
        engine.onFix(fix(-20.0).copy(timeMillis = clock.now - 1_000))
        engine.onFix(fix(0.0))
        engine.run(10, 3.0)
        assertEquals(30.0, engine.snapshot().distanceMeters, 0.5)
        assertEquals(0, engine.snapshot().droppedPointCount)
    }

    @Test
    fun inaccurateFixesAreIgnored() {
        val engine = RecordingEngine(clock)
        engine.onFix(fix(0.0))
        val at = engine.run(5, 3.0) // past the start phase
        clock.now += 1000
        assertTrue(engine.onFix(fix(at + 3.0, accuracy = 35f)).isEmpty())
        clock.now += 1000
        assertEquals(1, engine.onFix(fix(at + 6.0)).size)
        assertEquals(at + 6.0, engine.snapshot().distanceMeters, 0.1)
        assertEquals(1, engine.snapshot().droppedPointCount)
    }

    @Test
    fun singleOutlierIsDroppedWithoutAddingDistance() {
        val engine = RecordingEngine(clock)
        var pos = engine.run(10, 3.0)
        clock.now += 1000
        assertTrue(engine.onFix(fix(pos + 500.0)).isEmpty()) // 500 m in 1 s
        pos = engine.run(10, 3.0, fromMeters = pos + 3.0)
        assertEquals(pos - 3.0, engine.snapshot().distanceMeters, 1.0)
    }

    @Test
    fun badReferencePointIsReplacedAfterRepeatedJumps() {
        val engine = RecordingEngine(clock)
        engine.onFix(fix(5_000.0)) // wrong first fix, 5 km away
        engine.run(20, 3.0) // the real track
        val s = engine.snapshot()
        // The jump from the wrong point is not counted; the real track is.
        assertTrue("distance ${s.distanceMeters}", s.distanceMeters in 30.0..60.0)
    }

    /**
     * The GPS jumps 600 m and stays there (emulator, 2026-11-25): the jump is not counted live, and
     * the stored points must say the same, or the summary's splits add it back (0.29 vs 0.89 km).
     */
    @Test
    fun acceptedJumpStartsANewSegmentSoRecomputedDistanceMatches() {
        val engine = RecordingEngine(clock)
        val points = mutableListOf<TrackPoint>()
        var pos = 0.0
        repeat(40) { clock.now += 1000; pos += 3.0; points += engine.onFix(fix(pos)) }
        pos += 600.0
        repeat(40) { clock.now += 1000; pos += 3.0; points += engine.onFix(fix(pos)) }

        val live = engine.snapshot().distanceMeters
        assertTrue("jump not counted live: $live", live < 300.0)
        assertEquals(2, points.map { it.segment }.distinct().size)
        val recomputed = dev.placeholder.running.core.analysis.RunAnalysis.of(points)
        assertEquals(live, recomputed.distanceMeters, 0.5)
        // Recovery after process death recomputes the distance from the points, too.
        assertEquals(live, RecordingEngine(clock, restored = RestoredRun(0, 0, points)).snapshot().distanceMeters, 0.5)
    }

    /** A wrong first fix left behind as a single point never moves the start marker or the map frame. */
    @Test
    fun loneWrongStartPointIsNotDrawn() {
        val engine = RecordingEngine(clock)
        val points = mutableListOf<TrackPoint>()
        clock.now += 1000
        points += engine.onFix(fix(5_000.0)) // wrong first fix, 5 km away
        var pos = 0.0
        repeat(40) { clock.now += 1000; pos += 3.0; points += engine.onFix(fix(pos)) }
        val a = dev.placeholder.running.core.analysis.RunAnalysis.of(points)
        assertEquals(engine.snapshot().distanceMeters, a.distanceMeters, 0.5)
        assertTrue("start marker on the real track: ${a.start}", abs(a.start!!.latitude - points.last().fix.latitude) * 111_195.0 < 200.0)
        assertTrue("map frame without the wrong point", (a.bounds!!.north - a.bounds!!.south) * 111_195.0 < 200.0)
    }

    @Test
    fun manualPauseStopsTimeAndStartsNewSegment() {
        val engine = RecordingEngine(clock)
        engine.onFix(fix(0.0))
        var pos = engine.run(60, 3.0)
        engine.pause()
        clock.now += 120_000 // two minutes standing
        assertTrue(engine.onFix(fix(pos)).isEmpty())
        engine.resume()
        clock.now += 1000
        val first = engine.onFix(fix(pos + 50.0)) // walked 50 m during the pause: not counted
        assertEquals(1, first.single().segment)
        pos = engine.run(60, 3.0, fromMeters = pos + 50.0)

        val s = engine.snapshot()
        assertEquals(360.0, s.distanceMeters, 1.0)
        assertEquals(121_000L, s.movingTimeMillis)
        assertEquals(241_000L, s.elapsedTimeMillis) // first fix to last fix, pause included
        assertNull(engine.snapshot().pauseReason)
    }

    @Test
    fun autoPauseAfterStandingStillAndAutoResume() {
        val engine = RecordingEngine(clock)
        engine.onFix(fix(0.0))
        val pos = engine.run(30, 3.0)
        repeat(10) { // standing at a traffic light
            clock.now += 1000
            engine.onFix(fix(pos, speed = 0f))
        }
        val paused = engine.snapshot()
        assertEquals(RunStatus.PAUSED, paused.status)
        assertEquals(PauseReason.AUTO, paused.pauseReason)
        // Moving time stops when the runner became slow, not 5 s later. The movement window still
        // sees the last running seconds, so slowness is noticed up to 2 s late (31-33 s).
        assertTrue("moving ${paused.movingTimeMillis}", paused.movingTimeMillis in 31_000L..33_000L)

        clock.now += 1000
        engine.onFix(fix(pos + 3.0, speed = 3f))
        val resumed = engine.snapshot()
        assertEquals(RunStatus.RECORDING, resumed.status)
        assertEquals(1, resumed.segment)
    }

    /** The Android emulator reports 0 m/s for every fix, even while the position moves (2026-11-24). */
    @Test
    fun reportedZeroSpeedWhileClearlyMovingDoesNotPause() {
        val engine = RecordingEngine(clock)
        var pos = 0.0
        engine.onFix(fix(pos, speed = 0f))
        repeat(60) {
            clock.now += 1000
            pos += 3.0
            engine.onFix(fix(pos, speed = 0f))
        }
        val s = engine.snapshot()
        assertEquals(RunStatus.RECORDING, s.status)
        assertEquals(180.0, s.distanceMeters, 0.5)
    }

    @Test
    fun autoPauseResumesWhenMovedAwayEvenWithZeroReportedSpeed() {
        val engine = RecordingEngine(clock)
        engine.onFix(fix(0.0, speed = 0f))
        repeat(8) { // standing at the start: auto-pause
            clock.now += 1000
            engine.onFix(fix(0.0, speed = 0f))
        }
        assertEquals(PauseReason.AUTO, engine.snapshot().pauseReason)
        clock.now += 1000
        engine.onFix(fix(4.0, speed = 0f)) // jitter-sized step: still paused
        assertEquals(RunStatus.PAUSED, engine.snapshot().status)
        clock.now += 1000
        engine.onFix(fix(12.0, speed = 0f)) // 12 m from the pause spot: running again
        assertEquals(RunStatus.RECORDING, engine.snapshot().status)
    }

    @Test
    fun autoPauseCanBeDisabled() {
        val engine = RecordingEngine(clock, RecordingConfig(autoPauseEnabled = false))
        engine.onFix(fix(0.0))
        repeat(20) {
            clock.now += 1000
            engine.onFix(fix(0.0, speed = 0f))
        }
        assertEquals(RunStatus.RECORDING, engine.snapshot().status)
    }

    @Test
    fun manualPauseIsNotEndedByMovement() {
        val engine = RecordingEngine(clock)
        engine.onFix(fix(0.0))
        engine.pause()
        clock.now += 1000
        engine.onFix(fix(5.0, speed = 3f))
        assertEquals(RunStatus.PAUSED, engine.snapshot().status)
    }

    @Test
    fun finishFreezesTotals() {
        val engine = RecordingEngine(clock)
        engine.onFix(fix(0.0))
        engine.run(10, 3.0)
        val done = engine.finish()
        clock.now += 60_000
        assertEquals(RunStatus.FINISHED, done.status)
        assertEquals(10_000L, engine.snapshot().movingTimeMillis)
        clock.now += 1000
        assertTrue(engine.onFix(fix(100.0)).isEmpty())
    }

    @Test
    fun restoredRunContinuesPausedWithSameTotals() {
        val original = RecordingEngine(clock)
        val stored = mutableListOf<TrackPoint>()
        stored += original.onFix(fix(0.0))
        var pos = 0.0
        repeat(50) {
            clock.now += 1000
            pos += 3.0
            stored += original.onFix(fix(pos))
        }
        val before = original.snapshot()

        clock.now += 300_000 // the process was dead for 5 minutes
        val restored = RecordingEngine(clock, restored = RestoredRun(before.startedAtMillis, before.movingTimeMillis, stored))
        val after = restored.snapshot()
        assertEquals(RunStatus.PAUSED, after.status)
        assertEquals(before.distanceMeters, after.distanceMeters, 1e-6)
        assertEquals(before.movingTimeMillis, after.movingTimeMillis)

        restored.resume()
        clock.now += 1000
        val next = restored.onFix(fix(pos + 3.0)).single()
        assertEquals(stored.size, next.seq)
        assertEquals(1, next.segment)
    }

    /** Distance of a played-back GPX route within 1 % of the file's own distance. */
    @Test
    fun gpxReplayDistanceWithinOnePercent() {
        val points = javaClass.getResourceAsStream("/gpx/synthetic-loop-2km.gpx")!!.use { GpxReader.readTrackPoints(it) }
        val fixes = GpxReader.toFixes(points, startMillis = clock.now)
        val reference = fixes.zipWithNext { a, b -> Geo.distanceMeters(a, b) }.sum()

        val engine = RecordingEngine(clock)
        for (f in fixes) {
            clock.now = f.timeMillis
            engine.onFix(f)
        }
        val measured = engine.finish().distanceMeters
        val error = abs(measured - reference) / reference
        assertTrue("measured $measured vs $reference (${error * 100} %)", error < 0.01)
    }

    /**
     * Same route with GPS-like error: an offset that drifts slowly (random walk, at most ±3 m),
     * as real receivers smooth their output, plus a bad fix every 50 points.
     */
    @Test
    fun noisyGpxReplayStaysClose() {
        val points = javaClass.getResourceAsStream("/gpx/synthetic-loop-2km.gpx")!!.use { GpxReader.readTrackPoints(it) }
        val clean = GpxReader.toFixes(points, startMillis = clock.now)
        val reference = clean.zipWithNext { a, b -> Geo.distanceMeters(a, b) }.sum()
        val random = Random(42)
        var north = 0.0
        var east = 0.0
        val metersPerDegree = 111_195.0
        val noisy = clean.mapIndexed { i, f ->
            north = (north + (random.nextDouble() - 0.5) * 0.6).coerceIn(-3.0, 3.0)
            east = (east + (random.nextDouble() - 0.5) * 0.6).coerceIn(-3.0, 3.0)
            val badFix = i % 50 == 25
            val outlier = if (badFix) 200.0 else 0.0
            f.copy(
                latitude = f.latitude + (north + outlier) / metersPerDegree,
                longitude = f.longitude + east / (metersPerDegree * Math.cos(Math.toRadians(f.latitude))),
                accuracyMeters = if (badFix) 60f else 4f,
            )
        }
        val engine = RecordingEngine(clock)
        for (f in noisy) {
            clock.now = f.timeMillis
            engine.onFix(f)
        }
        val measured = engine.finish().distanceMeters
        // Drift adds a little distance; the real-world target is 2 %.
        val error = abs(measured - reference) / reference
        assertTrue("measured $measured vs $reference (${error * 100} %)", error < 0.02)
    }

    /** Phone 2a, 2026-11-24: standing at the start, the position wandered ~20 m while settling. */
    @Test
    fun settlingGpsAtTheStartAddsNoDistance() {
        val engine = RecordingEngine(clock, RecordingConfig(autoPauseAfterMillis = 10_000))
        // Accuracy improves from 7.4 to 2.7 m while the position jumps 1–6 m (the real run's pattern).
        val jitter = listOf(0.0 to 7.4f, 4.4 to 6.8f, 3.1 to 6.1f, 3.3 to 5.7f, 3.3 to 4.5f, 3.3 to 4.1f, 3.3 to 3.8f,
            3.3 to 3.6f, -2.7 to 3.4f, -2.0 to 3.3f, -2.0 to 3.2f, 1.4 to 2.9f)
        for ((m, acc) in jitter) {
            engine.onFix(fix(m, accuracy = acc, speed = 0f))
            clock.now += 1000
        }
        assertEquals(0.0, engine.snapshot().distanceMeters, 0.0)
        assertEquals(0, engine.snapshot().pointCount)
        assertEquals(PauseReason.AUTO, engine.snapshot().pauseReason) // standing: no moving time
        assertEquals(0L, engine.snapshot().movingTimeMillis)
        // Off it goes, with a reported speed: the start point and this fix are stored.
        assertEquals(2, engine.onFix(fix(4.0, accuracy = 2.8f, speed = 3f)).size)
        engine.run(10, 3.0, fromMeters = 4.0)
        assertEquals(34.0 + 2.0, engine.snapshot().distanceMeters, 0.5) // from the start point at −2 m (accuracy 3.3 m)
    }

    @Test
    fun runningOffImmediatelyLosesNoDistance() {
        val engine = RecordingEngine(clock)
        engine.onFix(fix(0.0, speed = 3f))
        clock.now += 1000
        assertEquals(2, engine.onFix(fix(3.0, speed = 3f)).size) // reported speed ends the start phase at once
        engine.run(10, 3.0, fromMeters = 3.0)
        assertEquals(33.0, engine.snapshot().distanceMeters, 0.5)
    }

    /**
     * Phone 2a, 2026-11-24 (run 505): standing indoors, Doppler speed 0, the position drifted ~10 m
     * in 15 s and jittered 1–3 m per second. With real speeds that is standing: no resume, no distance.
     */
    @Test
    fun withRealSpeedsDriftWhileStandingIsNotMovement() {
        val engine = RecordingEngine(clock)
        engine.onFix(fix(0.0, accuracy = 3.4f, speed = 0.075f)) // a real, tiny Doppler speed
        var pos = 0.0
        repeat(40) {
            clock.now += 1000
            pos += 0.7 // slow drift
            engine.onFix(fix(pos + (if (it % 2 == 0) 1.5 else -1.5), accuracy = 2.8f, speed = 0f))
        }
        val s = engine.snapshot()
        assertEquals(0.0, s.distanceMeters, 0.0)
        assertEquals(RunStatus.PAUSED, s.status)
        assertEquals(PauseReason.AUTO, s.pauseReason)
        // Then walking off: the reported speed resumes at once.
        clock.now += 1000
        engine.onFix(fix(pos + 2.0, accuracy = 2.8f, speed = 1.4f))
        engine.run(10, 1.4, fromMeters = pos + 2.0)
        assertEquals(RunStatus.RECORDING, engine.snapshot().status)
        assertTrue(engine.snapshot().distanceMeters > 10.0)
    }

    @Test
    fun withRealSpeedsJitterWhileRecordingAddsNoDistance() {
        val engine = RecordingEngine(clock, RecordingConfig(autoPauseAfterMillis = 10_000))
        engine.onFix(fix(0.0, speed = 3f))
        val at = engine.run(10, 3.0)
        val before = engine.snapshot().distanceMeters
        repeat(8) { // stop at a crossing: speed 0, position jumps around
            clock.now += 1000
            engine.onFix(fix(at + (if (it % 2 == 0) 2.0 else -2.0), speed = 0f))
        }
        assertEquals(before, engine.snapshot().distanceMeters, 0.01)
    }
}
