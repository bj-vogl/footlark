package dev.placeholder.running.core.gamification

import dev.placeholder.running.core.recording.RecordingSnapshot
import dev.placeholder.running.core.recording.RunStatus
import dev.placeholder.running.core.signals.Cue
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveRecordsTest {
    private fun snap(meters: Double, millis: Long) = RecordingSnapshot(
        status = RunStatus.RECORDING, pauseReason = null, startedAtMillis = 0, distanceMeters = meters,
        movingTimeMillis = millis, elapsedTimeMillis = millis, currentPaceSecPerKm = null, averagePaceSecPerKm = null,
        pointCount = 0, droppedPointCount = 0, segment = 0, lastFix = null,
    )

    /** Feeds a steady run at [secPerKm] for [seconds]; returns the second of every cue. */
    private fun cues(live: LiveRecords, secPerKm: Double, seconds: Int): List<Int> =
        (0..seconds).filter { t -> live.onSnapshot(snap(t * 1000.0 / secPerKm, t * 1000L)).contains(Cue.REACHED) }

    @Test
    fun longestRunCuesOnceWhenPassed() {
        val live = LiveRecords(RecordTargets(longestRunMeters = 1_000.0))
        assertEquals(listOf(301), cues(live, 300.0, 600)) // 1000 m after 300 s at 5:00 min/km
    }

    @Test
    fun fastestKmCuesWhenAFasterStretchIsDone() {
        val live = LiveRecords(RecordTargets(bestEffortsMillis = mapOf(1_000 to 310_000L)))
        assertEquals(listOf(300), cues(live, 300.0, 900)) // first km in 300 s beats 310 s
    }

    @Test
    fun slowerRunOrNoRecordsGiveNoCue() {
        assertEquals(emptyList<Int>(), cues(LiveRecords(RecordTargets(bestEffortsMillis = mapOf(1_000 to 290_000L))), 300.0, 900))
        assertEquals(emptyList<Int>(), cues(LiveRecords(RecordTargets.NONE), 300.0, 900)) // first run: nothing to beat
    }

    @Test
    fun walkRunSessionsOnlyCountDistance() {
        val live = LiveRecords(RecordTargets(longestRunMeters = 2_000.0, bestEffortsMillis = mapOf(1_000 to 400_000L), paceRecordsAllowed = false))
        assertEquals(listOf(601), cues(live, 300.0, 900))
    }

    @Test
    fun cuesAreRateLimited() {
        // Both records fall within a few seconds: one cue only.
        val live = LiveRecords(RecordTargets(longestRunMeters = 1_010.0, bestEffortsMillis = mapOf(1_000 to 310_000L)))
        assertEquals(listOf(300), cues(live, 300.0, 600))
    }
}
