package dev.placeholder.running.core.stats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class StatsTest {
    private val berlin = ZoneId.of("Europe/Berlin")

    private fun run(id: Long, at: String, km: Double, minutes: Long, efforts: Map<Int, Long> = emptyMap()) = RunFacts(
        id = id,
        startedAtMillis = ZonedDateTime.parse(at).toInstant().toEpochMilli(),
        distanceMeters = km * 1000,
        movingTimeMillis = minutes * 60_000,
        bestEffortsMillis = efforts,
    )

    @Test
    fun weeksStartOnMondayInTheLocalTimeZone() {
        // Sunday 23:30 in Berlin is still the old week, although it is Sunday 22:30 UTC.
        val sundayNight = run(1, "2026-11-22T23:30+01:00[Europe/Berlin]", 5.0, 30)
        val mondayMorning = run(2, "2026-11-23T06:00+01:00[Europe/Berlin]", 10.0, 55)
        val weeks = Stats.weekly(listOf(sundayNight, mondayMorning), today = LocalDate.of(2026, 11, 24), zone = berlin, count = 2)
        assertEquals(LocalDate.of(2026, 11, 16), weeks[0].start)
        assertEquals(1, weeks[0].totals.runs)
        assertEquals(LocalDate.of(2026, 11, 23), weeks[1].start)
        assertEquals(10_000.0, weeks[1].totals.distanceMeters, 0.0)
    }

    @Test
    fun emptyPeriodsAreIncluded() {
        val weeks = Stats.weekly(emptyList(), today = LocalDate.of(2026, 11, 24), zone = berlin)
        assertEquals(12, weeks.size)
        assertTrue(weeks.all { it.totals.runs == 0 })
        assertNull(weeks.last().totals.averagePaceSecPerKm)
    }

    @Test
    fun monthsAcrossTheYearBoundary() {
        val runs = listOf(run(1, "2025-12-31T18:00+01:00[Europe/Berlin]", 8.0, 45), run(2, "2026-01-02T08:00+01:00[Europe/Berlin]", 6.0, 33))
        val months = Stats.monthly(runs, today = LocalDate.of(2026, 1, 15), zone = berlin, count = 2)
        assertEquals(LocalDate.of(2025, 12, 1), months[0].start)
        assertEquals(8_000.0, months[0].totals.distanceMeters, 0.0)
        assertEquals(6_000.0, months[1].totals.distanceMeters, 0.0)
    }

    @Test
    fun totalsAndAveragePace() {
        val t = Totals.of(listOf(run(1, "2026-11-20T08:00Z", 5.0, 30), run(2, "2026-11-21T08:00Z", 5.0, 25)))
        assertEquals(2, t.runs)
        assertEquals(330.0, t.averagePaceSecPerKm!!, 0.01) // 55 min / 10 km = 5:30
    }

    /** Records update when a run is added or deleted. */
    @Test
    fun recordsFollowAddedAndDeletedRuns() {
        val a = run(1, "2026-11-01T08:00Z", 5.2, 28, efforts = mapOf(1_000 to 300_000L, 5_000 to 1_560_000L))
        val b = run(2, "2026-11-10T08:00Z", 10.5, 60, efforts = mapOf(1_000 to 290_000L, 5_000 to 1_600_000L, 10_000 to 3_400_000L))
        val withBoth = PersonalRecords.of(listOf(a, b)).associateBy { it.type }
        assertEquals(2L, withBoth.getValue(RecordType.FASTEST_1K).runId)
        assertEquals(1L, withBoth.getValue(RecordType.FASTEST_5K).runId)
        assertEquals(2L, withBoth.getValue(RecordType.FASTEST_10K).runId)
        assertEquals(2L, withBoth.getValue(RecordType.LONGEST_RUN).runId)
        assertTrue(RecordType.FASTEST_HALF !in withBoth)

        val afterDeletingB = PersonalRecords.of(listOf(a)).associateBy { it.type }
        assertEquals(1L, afterDeletingB.getValue(RecordType.FASTEST_1K).runId)
        assertTrue(RecordType.FASTEST_10K !in afterDeletingB)
        assertTrue(PersonalRecords.of(emptyList()).isEmpty())
        assertEquals(2L, withBoth.getValue(RecordType.BIGGEST_WEEK).runId) // 10.5 km week beats 5.2 km
        assertEquals(10_500.0, withBoth.getValue(RecordType.BIGGEST_WEEK).value, 1e-6)
    }

    @Test
    fun tiesGoToTheEarlierRun() {
        val first = run(1, "2026-11-01T08:00Z", 5.0, 30, efforts = mapOf(1_000 to 300_000L))
        val second = run(2, "2026-11-02T08:00Z", 5.0, 30, efforts = mapOf(1_000 to 300_000L))
        assertEquals(1L, PersonalRecords.of(listOf(second, first)).first { it.type == RecordType.FASTEST_1K }.runId)
    }
}
