package dev.placeholder.running.core.coach

import dev.placeholder.running.core.coach.DataQualityCheck.Reason
import org.junit.Assert.assertEquals
import org.junit.Test

class DataQualityCheckTest {
    private fun check(
        km: Double = 10.0,
        minutes: Double = 55.0,
        efforts: Map<Int, Long> = emptyMap(),
        kept: Int = 3_300,
        dropped: Int? = 10,
        hr: List<Int> = emptyList(),
    ) = DataQualityCheck.check(DataQualityCheck.Input(km * 1000, (minutes * 60_000).toLong(), efforts, kept, dropped, hr))

    @Test
    fun normalRunIsOk() {
        val r = check(efforts = mapOf(1_000 to 300_000L, 5_000 to 1_600_000L, 10_000 to 3_300_000L))
        assertEquals(DataQuality.OK, r.quality)
    }

    @Test
    fun fasterThanWorldRecordOnAverageIsSuspect() {
        // 10 km in 20 minutes (2:00 /km): faster than the 10 000 m record.
        assertEquals(listOf(Reason.FASTER_THAN_WORLD_RECORD), check(minutes = 20.0).reasons)
    }

    @Test
    fun aGpsJumpGivingAnImpossibleFastKmIsSuspect() {
        // Average pace fine, but one "kilometre" in 1:40 (a GPS jump).
        assertEquals(DataQuality.SUSPECT, check(efforts = mapOf(1_000 to 100_000L)).quality)
    }

    @Test
    fun manyDroppedPointsAreSuspectButFewFixesAreNotJudged() {
        assertEquals(listOf(Reason.MANY_POINTS_DROPPED), check(kept = 600, dropped = 400).reasons) // tunnel or tall buildings
        assertEquals(DataQuality.OK, check(km = 0.1, minutes = 0.5, kept = 20, dropped = 15).quality) // too few fixes to tell
        assertEquals(DataQuality.OK, check(dropped = null).quality) // unknown (imported run)
    }

    @Test
    fun implausibleHeartRateIsSuspect() {
        assertEquals(listOf(Reason.HEART_RATE_IMPLAUSIBLE), check(hr = List(90) { 150 } + List(10) { 250 }).reasons)
        assertEquals(DataQuality.OK, check(hr = List(99) { 150 } + listOf(250)).quality) // 1 % glitches are fine
    }

    @Test
    fun phoneLeftOnATableIsNotFlaggedAsFast() {
        // Auto-pause leaves almost nothing; a tiny distance at walking speed is plausible, not suspect.
        assertEquals(DataQuality.OK, check(km = 0.05, minutes = 1.0, kept = 70, dropped = 0).quality)
    }
}
