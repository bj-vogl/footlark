package dev.placeholder.running.core.signals

import dev.placeholder.running.core.recording.PauseReason
import dev.placeholder.running.core.recording.RecordingSnapshot
import dev.placeholder.running.core.recording.RunStatus
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class CueSchedulerTest {
    private fun snap(status: RunStatus = RunStatus.RECORDING, reason: PauseReason? = null, m: Double = 0.0, movingMs: Long = 0) =
        RecordingSnapshot(
            status = status, pauseReason = reason, startedAtMillis = 0, distanceMeters = m, movingTimeMillis = movingMs,
            elapsedTimeMillis = movingMs, currentPaceSecPerKm = null, averagePaceSecPerKm = null, pointCount = 0, droppedPointCount = 0, segment = 0, lastFix = null,
        )

    @Test
    fun startPauseResumeAndAutoPauseHaveTheirOwnCues() {
        val s = CueScheduler(SignalSettings())
        assertEquals(listOf(Cue.RUN_STARTED), s.onSnapshot(snap()))
        assertEquals(emptyList<Cue>(), s.onSnapshot(snap(m = 100.0)))
        assertEquals(listOf(Cue.AUTO_PAUSED), s.onSnapshot(snap(RunStatus.PAUSED, PauseReason.AUTO, 100.0)))
        assertEquals(listOf(Cue.AUTO_RESUMED), s.onSnapshot(snap(m = 110.0)))
        assertEquals(listOf(Cue.PAUSED), s.onSnapshot(snap(RunStatus.PAUSED, PauseReason.MANUAL, 110.0)))
        assertEquals(listOf(Cue.RESUMED), s.onSnapshot(snap(m = 110.0)))
    }

    @Test
    fun everyKmOnceAndEveryFifthKmStandsOut() {
        val s = CueScheduler(SignalSettings())
        s.onSnapshot(snap())
        val cues = (1..110).flatMap { s.onSnapshot(snap(m = it * 100.0)) } // 0.1 to 11 km
        assertEquals(11, cues.size)
        assertEquals(listOf(Cue.FIVE_KM, Cue.FIVE_KM), cues.filter { it == Cue.FIVE_KM })
        assertEquals(Cue.FIVE_KM, cues[4])
        assertEquals(Cue.FIVE_KM, cues[9])
    }

    @Test
    fun noKmCueWhilePausedDistanceDoesNotGrowAndATimeIntervalUsesMovingTime() {
        val s = CueScheduler(SignalSettings(progress = ProgressInterval.Time(5)))
        s.onSnapshot(snap())
        assertEquals(emptyList<Cue>(), s.onSnapshot(snap(m = 3000.0, movingMs = 4 * 60_000L)))
        assertEquals(listOf(Cue.KM), s.onSnapshot(snap(m = 3100.0, movingMs = 5 * 60_000L)))
        // A long pause does not add moving time, so no cue.
        assertEquals(listOf(Cue.PAUSED), s.onSnapshot(snap(RunStatus.PAUSED, PauseReason.MANUAL, 3100.0, 5 * 60_000L + 1)))
    }

    @Test
    fun disabledCuesAreDropped() {
        val s = CueScheduler(SignalSettings(enabled = setOf(Cue.KM)))
        assertEquals(emptyList<Cue>(), s.onSnapshot(snap()))
        assertEquals(listOf(Cue.KM), s.onSnapshot(snap(m = 1000.0)))
    }
}

class IntervalSessionTest {
    private val start = 1_000_000L

    /** Runs the session second by second and records (second, cue). */
    private fun schedule(
        session: IntervalSession,
        seconds: Int,
        paused: (Int) -> Boolean = { false },
        standstill: (Int) -> Long = { 0 },
    ): List<Pair<Int, Cue>> =
        (0..seconds).flatMap { t -> session.update(start + t * 1000L, paused(t), standstill(t)).map { t to it } }

    @Test
    fun twoOneThreePlanGivesTheExactSchedule() {
        // walk 2 min, run 1 min, 3 rounds (the reference plan, also used in TrackingServiceTest).
        val s = IntervalSession(IntervalPlan(walkSec = 120, runSec = 60, rounds = 3), start)
        val cues = schedule(s, 600)
        assertEquals(
            listOf(
                0 to Cue.INTERVAL_WALK,
                120 to Cue.INTERVAL_RUN,
                180 to Cue.INTERVAL_WALK,
                300 to Cue.INTERVAL_RUN,
                360 to Cue.INTERVAL_WALK,
                480 to Cue.INTERVAL_RUN,
                540 to Cue.COMPLETED,
            ),
            cues,
        )
        assertTrue(s.isFinished)
        assertEquals(3, s.roundsCompleted)
    }

    @Test
    fun aGpsDropoutChangesNothingBecauseTheTimerOnlyUsesElapsedTime() {
        // Ticks stop for 40 s mid-phase (no fixes, no updates), then resume: the switch still comes at 120 s.
        val s = IntervalSession(IntervalPlan(120, 60, 1), start)
        val cues = (0..200).filterNot { it in 70..110 }.flatMap { t -> s.update(start + t * 1000L, false).map { t to it } }
        assertEquals(listOf(0 to Cue.INTERVAL_WALK, 120 to Cue.INTERVAL_RUN, 180 to Cue.COMPLETED), cues)
    }

    @Test
    fun autoPauseStandstillDoesNotHoldTheTimerByDefault() {
        val s = IntervalSession(IntervalPlan(60, 60, 1), start)
        val cues = schedule(s, 130, standstill = { t -> if (t in 10..100) (t - 10) * 1000L else 0 })
        assertEquals(listOf(0 to Cue.INTERVAL_WALK, 60 to Cue.INTERVAL_RUN, 120 to Cue.COMPLETED), cues)
    }

    @Test
    fun manualPauseHoldsTheTimerAndResumingRepeatsThePhaseSignal() {
        val s = IntervalSession(IntervalPlan(60, 60, 1), start)
        // Paused from 30 s to 90 s: 60 s are added to the session.
        val cues = schedule(s, 200, paused = { it in 30 until 90 })
        assertEquals(listOf(0 to Cue.INTERVAL_WALK, 90 to Cue.INTERVAL_WALK, 120 to Cue.INTERVAL_RUN, 180 to Cue.COMPLETED), cues)
    }

    @Test
    fun holdWhileStoppedHoldsOnlyAfterSixtySecondsOfStandstill() {
        val s = IntervalSession(IntervalPlan(60, 60, 1), start, holdWhileStopped = true)
        // Standing from 10 s to 110 s: the timer keeps going for the first 60 s (run starts at 60 s),
        // holds from 71 s (standstill > 60 s) and resumes at 110 s, announcing the run phase again.
        val cues = schedule(s, 200, standstill = { t -> if (t in 10 until 110) (t - 10) * 1000L else 0 })
        assertEquals(listOf(0 to Cue.INTERVAL_WALK, 60 to Cue.INTERVAL_RUN, 110 to Cue.INTERVAL_RUN, 120 + (110 - 71) to Cue.COMPLETED), cues)
    }

    @Test
    fun coolDownAndPlanMaths() {
        val plan = IntervalPlan(60, 120, 4, coolDownSec = 300)
        assertEquals(4 * 180 + 300, plan.totalSec)
        val s = IntervalSession(plan, start)
        val cues = schedule(s, 1100)
        assertEquals(Cue.INTERVAL_WALK, cues.single { it.first == 720 }.second) // cool-down starts with the walk signal
        assertEquals(1020 to Cue.COMPLETED, cues.last())
        // 6:00 min/km running, 12:00 walking: per round 1/3 km + 1/12 km.
        assertEquals(4 * (120 / 360.0 + 60 / 720.0) + 300 / 720.0, plan.estimatedKm(360.0), 1e-9)
        assertEquals(2, plan.roundsWithin(1.5, 360.0)) // 1.5 km − 0.42 km cool-down = 2.6 rounds
        assertEquals(1, plan.roundsWithin(0.1, 360.0))
    }
}

class CuePatternsTest {
    @Test
    fun everyCueSoundsDifferentAndNoTwoVibrationsMeanDifferentThings() {
        val patterns = Cue.entries.associateWith(CuePatterns::of)
        val sounds = patterns.values.map { p -> p.tones.map { it.hz to it.ms } }
        assertEquals("each cue has its own sound", sounds.size, sounds.toSet().size)
        val vibrations = patterns.filterValues { it.vibration.isNotEmpty() }
        assertEquals(setOf(Cue.INTERVAL_RUN, Cue.INTERVAL_WALK, Cue.COMPLETED, Cue.REACHED, Cue.HEAD_HOME, Cue.GPS_LOST, Cue.GPS_BACK), vibrations.keys)
        assertEquals("each vibration has one meaning", vibrations.size, vibrations.values.map { it.vibration }.toSet().size)
    }

    @Test
    fun runSignalRisesWalkSignalFallsBothWithTwoBeeps() {
        val run = CuePatterns.of(Cue.INTERVAL_RUN).tones
        val walk = CuePatterns.of(Cue.INTERVAL_WALK).tones
        assertEquals(2, run.size)
        assertEquals(2, walk.size)
        assertTrue(run[1].hz > run[0].hz)
        assertTrue(walk[1].hz < walk[0].hz)
        assertEquals(listOf(0L, 120, 120, 120), CuePatterns.of(Cue.INTERVAL_RUN).vibration) // 2 short
        assertEquals(listOf(0L, 600), CuePatterns.of(Cue.INTERVAL_WALK).vibration) // 1 long
    }

    /**
     * Decision 6 (owner, 2026-12-10): the GPS cues must sound unlike the normal beeps: two long
     * tones each, which no other cue has, falling when GPS is lost and rising when it is back.
     */
    @Test
    fun gpsCuesAreTwoLongTonesUnlikeAnyOtherCue() {
        fun longTones(cue: Cue) = CuePatterns.of(cue).tones.count { it.ms >= 400 }
        val lost = CuePatterns.of(Cue.GPS_LOST).tones
        val back = CuePatterns.of(Cue.GPS_BACK).tones
        assertEquals(2, longTones(Cue.GPS_LOST))
        assertEquals(2, longTones(Cue.GPS_BACK))
        assertTrue(lost[1].hz < lost[0].hz)
        assertTrue(back[1].hz > back[0].hz)
        for (cue in Cue.entries - setOf(Cue.GPS_LOST, Cue.GPS_BACK)) assertTrue("$cue", longTones(cue) <= 1)
    }

    @Test
    fun cuesAreShortEnoughNotToOverlapTheNextTick() {
        for (cue in Cue.entries) assertTrue("$cue too long", CuePatterns.of(cue).durationMs < 1_000)
    }
}

class IntervalStatsTest {
    @Test
    fun paceIsSplitByPhaseAndPausesAreNotBridged() {
        // Moving east at 0.0001° lon per second (about 7 m/s at the equator is too fast; use small steps):
        // walk 0–60 s at 1.5 m/s, run 60–120 s at 3 m/s. Point every 10 s.
        val start = 1_000_000L
        val points = mutableListOf<dev.placeholder.running.core.recording.TrackPoint>()
        var lon = 0.0
        var seq = 0
        for (t in 0..120 step 10) {
            if (t > 0) lon += (if (t <= 60) 15.0 else 30.0) / 111_320.0
            points += dev.placeholder.running.core.recording.TrackPoint(seq++, 0, dev.placeholder.running.core.location.LocationFix(0.0, lon, 5f, start + t * 1000L))
        }
        val record = IntervalRecord(
            IntervalPlan(60, 60, 1), 1,
            listOf(PhaseMark(start, Phase.WALK), PhaseMark(start + 60_000, Phase.RUN)),
            start + 120_000,
        )
        val stats = IntervalStats.of(record, points)
        assertEquals(listOf(Phase.WALK, Phase.RUN), stats.map { it.phase })
        assertEquals(listOf(1, 1), stats.map { it.round })
        assertEquals(90.0, stats[0].distanceMeters, 0.5)
        assertEquals(180.0, stats[1].distanceMeters, 1.0)
        assertEquals(666.7, stats[0].paceSecPerKm!!, 5.0) // 1.5 m/s = 11:07 min/km
        assertEquals(333.3, stats[1].paceSecPerKm!!, 3.0) // 3 m/s = 5:33 min/km
    }
}
