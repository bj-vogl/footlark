package dev.placeholder.running.core.signals

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Decision 6 / TRACK-02 (2026-12-10): when GPS goes quiet during a run (location switched off,
 * no sky), the runner hears it once, and again when positions come back. Before, the run went on
 * silently without points.
 */
class GpsWatchTest {
    /** Ticks once per second from [from] to [to] s; [fixes] are the seconds with a position. */
    private fun GpsWatch.run(from: Int, to: Int, fixes: Set<Int> = emptySet(), counting: (Int) -> Boolean = { true }): Map<Int, Cue> {
        val cues = mutableMapOf<Int, Cue>()
        for (s in from..to) {
            if (s in fixes) onFix(s * 1000L)
            onTick(s * 1000L, counting(s))?.let { cues[s] = it }
        }
        return cues
    }

    @Test
    fun fifteenSecondsWithoutAPositionAreAnnouncedOnce() {
        val watch = GpsWatch()
        assertEquals(mapOf(25 to Cue.GPS_LOST), watch.run(0, 120, fixes = (0..10).toSet()))
        assertTrue(watch.isLost)
    }

    @Test
    fun theFirstPositionAfterThatIsAnnouncedOnceAndTheWatchStartsAgain() {
        val watch = GpsWatch()
        val cues = watch.run(0, 100, fixes = (0..10).toSet() + (40..50).toSet())
        assertEquals(mapOf(25 to Cue.GPS_LOST, 40 to Cue.GPS_BACK, 65 to Cue.GPS_LOST), cues)
    }

    @Test
    fun aRunWithoutAnyPositionCountsFromItsStart() {
        assertEquals(mapOf(15 to Cue.GPS_LOST), GpsWatch().run(0, 60))
    }

    @Test
    fun aManualPauseIsNotSilenceAndTheWaitStartsAgainOnResume() {
        val watch = GpsWatch()
        // Paused by hand from 5 to 99 s without positions: nothing; recording again from 100 s.
        val cues = watch.run(0, 130, fixes = (0..5).toSet(), counting = { it !in 6..99 })
        assertEquals(mapOf(115 to Cue.GPS_LOST), cues)
    }

    @Test
    fun positionsBackDuringAPauseAreStillAnnounced() {
        val watch = GpsWatch()
        val cues = watch.run(0, 60, fixes = (0..10).toSet() + setOf(50), counting = { it < 30 })
        assertEquals(mapOf(25 to Cue.GPS_LOST, 50 to Cue.GPS_BACK), cues)
        assertFalse(watch.isLost)
    }
}
