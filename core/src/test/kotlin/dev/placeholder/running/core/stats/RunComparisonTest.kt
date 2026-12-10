package dev.placeholder.running.core.stats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RunComparisonTest {
    private val day = 24L * 60 * 60 * 1000
    private val now = 1_800_000_000_000L

    /** A run [daysAgo] days before [now]; [kmMs] = fastest km in ms. */
    private fun run(
        id: Long,
        daysAgo: Int,
        km: Double,
        minutes: Long,
        kmMs: Long? = null,
        fiveMs: Long? = null,
        suspect: Boolean = false,
        walkRun: Boolean = false,
    ) = RunFacts(
        id = id,
        startedAtMillis = now - daysAgo * day,
        distanceMeters = km * 1000,
        movingTimeMillis = minutes * 60_000,
        bestEffortsMillis = buildMap {
            kmMs?.let { put(1_000, it) }
            fiveMs?.let { put(5_000, it) }
        },
        suspect = suspect,
        walkRun = walkRun,
    )

    @Test
    fun firstRunGetsNoArrows() {
        val first = run(1, 0, 5.0, 30, kmMs = 300_000)
        assertEquals(emptyMap<Figure, Trend>(), RunComparison.of(first, listOf(first)))
    }

    @Test
    fun beatingTheBestIsANewRecord() {
        val old = run(1, 100, 10.0, 60, kmMs = 300_000) // outside the 4 weeks, still counts for records
        val now = run(2, 0, 12.0, 70, kmMs = 290_000)
        val t = RunComparison.of(now, listOf(old, now))
        assertEquals(Trend.RECORD, t[Figure.DISTANCE])
        assertEquals(Trend.RECORD, t[Figure.FASTEST_1K])
        // Moving time and average pace are no record types, and nothing ran in the last 4 weeks.
        assertNull(t[Figure.MOVING_TIME])
        assertNull(t[Figure.AVG_PACE])
    }

    @Test
    fun equallingTheBestIsNoRecord() {
        val old = run(1, 10, 10.0, 60, kmMs = 300_000)
        val now = run(2, 0, 10.0, 60, kmMs = 300_000)
        val t = RunComparison.of(now, listOf(old, now))
        assertNull(t[Figure.DISTANCE]) // equal to the average too: no arrow
        assertNull(t[Figure.FASTEST_1K])
    }

    @Test
    fun otherwiseUpOrDownAgainstTheLastFourWeeks() {
        val best = run(1, 200, 21.0, 120, kmMs = 240_000)
        val a = run(2, 20, 6.0, 36, kmMs = 330_000) // 6:00 /km
        val b = run(3, 10, 8.0, 48, kmMs = 330_000) // 6:00 /km
        val today = run(4, 0, 5.0, 25, kmMs = 300_000) // shorter, but faster (5:00 /km)
        val t = RunComparison.of(today, listOf(best, a, b, today))
        assertEquals(Trend.WORSE, t[Figure.DISTANCE]) // 5 km < 7 km average
        assertEquals(Trend.WORSE, t[Figure.MOVING_TIME]) // 25 < 42 min
        assertEquals(Trend.BETTER, t[Figure.AVG_PACE]) // faster: up
        assertEquals(Trend.BETTER, t[Figure.FASTEST_1K])
    }

    @Test
    fun withinTwoPercentOfTheAverageNoArrow() {
        val a = run(1, 5, 10.0, 60)
        val b = run(2, 200, 30.0, 180) // keeps "today" from being a distance record
        val today = run(3, 0, 10.1, 60)
        val t = RunComparison.of(today, listOf(a, b, today))
        assertNull(t[Figure.DISTANCE])
        assertNull(t[Figure.MOVING_TIME])
    }

    @Test
    fun runsOlderThanFourWeeksDoNotCountForTheAverage() {
        val old = run(1, 29, 20.0, 120)
        val today = run(2, 0, 5.0, 30)
        val t = RunComparison.of(today, listOf(old, today))
        assertTrue(t.isEmpty())
    }

    @Test
    fun laterRunsAreIgnoredWhenLookingAtAnOldRun() {
        val then = run(1, 30, 10.0, 60)
        val later = run(2, 0, 20.0, 120)
        val earlier = run(3, 40, 8.0, 48)
        // Looking back at run 1: it was a distance record at the time, whatever came after.
        assertEquals(Trend.RECORD, RunComparison.of(then, listOf(then, later, earlier))[Figure.DISTANCE])
    }

    @Test
    fun suspectRunsGetNoArrowsAndCountForNothing() {
        val fake = run(1, 5, 50.0, 60, kmMs = 60_000, suspect = true)
        val normal = run(2, 10, 8.0, 48, kmMs = 330_000)
        val today = run(3, 0, 10.0, 60, kmMs = 320_000)
        val t = RunComparison.of(today, listOf(fake, normal, today))
        assertEquals(Trend.RECORD, t[Figure.DISTANCE]) // the suspect 50 km does not count
        assertEquals(Trend.RECORD, t[Figure.FASTEST_1K])
        assertTrue(RunComparison.of(fake, listOf(fake, normal, today)).isEmpty())
    }

    @Test
    fun walkRunSessionsGetDistanceAndTimeButNoPace() {
        val a = run(1, 7, 4.0, 40)
        val walkRun = run(2, 0, 6.0, 60, walkRun = true)
        val t = RunComparison.of(walkRun, listOf(a, walkRun))
        assertEquals(Trend.RECORD, t[Figure.DISTANCE])
        assertEquals(Trend.BETTER, t[Figure.MOVING_TIME])
        assertNull(t[Figure.AVG_PACE])
        assertNull(t[Figure.FASTEST_1K])
    }

    @Test
    fun walkRunPaceIsNotPartOfTheAverage() {
        val slowWalkRun = run(1, 3, 5.0, 60, walkRun = true) // 12:00 /km
        val other = run(2, 6, 5.0, 30) // 6:00 /km
        val today = run(3, 0, 5.0, 30)
        assertNull(RunComparison.of(today, listOf(slowWalkRun, other, today))[Figure.AVG_PACE])
    }

    @Test
    fun fastest5kOnlyWhenReached() {
        val a = run(1, 3, 6.0, 36, fiveMs = 1_500_000)
        val today = run(2, 0, 4.0, 20)
        assertNull(RunComparison.of(today, listOf(a, today))[Figure.FASTEST_5K])
        val fast = run(3, 0, 5.0, 24, fiveMs = 1_440_000)
        assertEquals(Trend.RECORD, RunComparison.of(fast, listOf(a, fast))[Figure.FASTEST_5K])
    }
}
