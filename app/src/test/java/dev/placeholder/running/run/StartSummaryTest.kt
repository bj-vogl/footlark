package dev.placeholder.running.run

import dev.placeholder.running.data.db.RunEntity
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class StartSummaryTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val today = LocalDate.of(2026, 11, 27) // a Friday

    private fun run(id: Long, day: LocalDate, km: Double, quality: String? = null, status: String = "FINISHED") = RunEntity(
        id = id, startedAt = day.atTime(9, 0).atZone(zone).toInstant().toEpochMilli(), status = status,
        distanceM = km * 1000, dataQuality = quality, updatedAt = 0,
    )

    @Test
    fun weekStartsOnMondayAndTheLastRunIsTheNewest() {
        val s = StartSummary.of(
            listOf(
                run(1, LocalDate.of(2026, 11, 22), 10.0), // Sunday: last week
                run(2, LocalDate.of(2026, 11, 23), 5.0), // Monday
                run(3, LocalDate.of(2026, 11, 26), 7.5),
            ),
            today, zone,
        )
        assertEquals(2, s.weekRuns)
        assertEquals(12_500.0, s.weekMeters, 0.1)
        assertEquals(3L, s.lastRunId)
        assertEquals(7_500.0, s.lastRunMeters, 0.1)
    }

    @Test
    fun suspectRunsDoNotCountButCanStillBeOpened() {
        val s = StartSummary.of(listOf(run(1, today, 99.0, quality = "SUSPECT")), today, zone)
        assertEquals(0, s.weekRuns)
        assertEquals(1L, s.lastRunId)
    }

    @Test
    fun noRunsNothingToShow() {
        assertEquals(StartSummary.Empty, StartSummary.of(emptyList(), today, zone))
    }
}
