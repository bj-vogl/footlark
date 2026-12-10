package dev.placeholder.running.core.gamification

import dev.placeholder.running.core.coach.DataQuality
import dev.placeholder.running.core.coach.FactEngine
import dev.placeholder.running.core.coach.Feeling
import dev.placeholder.running.core.insight.RunSummaryV1
import dev.placeholder.running.core.stats.PersonalRecords
import dev.placeholder.running.core.stats.RecordType
import dev.placeholder.running.core.stats.RunFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** Fixed histories that must always stay safe. */
class GamificationScenarioTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val today = LocalDate.of(2026, 11, 25) // a Wednesday
    private var nextId = 1L

    private fun run(daysAgo: Long, km: Double, feeling: Feeling? = null, quality: DataQuality = DataQuality.OK) = RunSummaryV1.RunV1(
        id = nextId++,
        startedAtMillis = today.minusDays(daysAgo).atTime(7, 0).atZone(zone).toInstant().toEpochMilli(),
        title = null, distanceMeters = km * 1000, movingTimeMillis = (km * 360_000).toLong(), elapsedTimeMillis = (km * 360_000).toLong(),
        averagePaceSecPerKm = 360.0, bestKmPaceSecPerKm = null, elevationGainMeters = null, elevationLossMeters = null,
        averageHeartRateBpm = null, effortRpe = 5, feeling = feeling, dataQuality = quality,
    )

    private fun facts(runs: List<RunSummaryV1.RunV1>) =
        FactEngine.compute(RunSummaryV1(generatedAtMillis = 0, runs = runs, weeklyTotals = emptyList()), today, zone)

    /** Two runs of 5 km a week for 5 weeks (10 km a week), a beginner. */
    private fun tenKmWeeks() = (0 until 5L).flatMap { w -> listOf(run(3 + w * 7, 5.0), run(6 + w * 7, 5.0)) }

    @Test
    fun beginnerGoalOf40KmFrom10IsCappedWithAReason() {
        val capped = WeeklyGoals.cap(GoalType.KM, 40.0, facts(tenKmWeeks()))
        assertTrue("cap ${capped.target}", capped.target in 5.0..11.0)
        assertNotNull("explanation shown", capped.reason)
    }

    @Test
    fun symptomLeavesOnlyJustRunAndNoNewGoal() {
        val f = facts(tenKmWeeks() + run(1, 5.0, feeling = Feeling.PAIN))
        assertTrue(f.symptomActive)
        assertEquals(listOf(PlanMode.JUST_RUN), PlanModes.available(f.symptomActive))
        assertFalse(PlanModes.canSetGoal(f.symptomActive))
    }

    @Test
    fun suspectRunGetsNoRecordAndNoBadge() {
        val good = RunFacts(1, 0, 5_000.0, 1_800_000, bestEffortsMillis = mapOf(1_000 to 330_000L))
        val jump = RunFacts(2, 86_400_000, 25_000.0, 1_900_000, bestEffortsMillis = mapOf(1_000 to 60_000L), suspect = true)
        val records = PersonalRecords.of(listOf(good, jump), zone).associateBy { it.type }
        assertEquals(1L, records.getValue(RecordType.FASTEST_1K).runId)
        assertEquals(1L, records.getValue(RecordType.LONGEST_RUN).runId)
        assertEquals(1L, records.getValue(RecordType.BIGGEST_WEEK).runId)
        val badges = Badges.earned(listOf(BadgeRun(good), BadgeRun(jump)), emptyList(), emptyList(), LocalDate.of(1970, 1, 10), zone)
        assertTrue(badges.none { it.runId == 2L })
        assertFalse(badges.any { it.badge == Badge.FIRST_10K })
    }

    @Test
    fun restWeekInsideAPauseKeepsTheStreak() {
        val mon = LocalDate.of(2026, 10, 26)
        val goal = WeeklyGoal(GoalType.RUNS, 2.0, mon)
        fun r(d: LocalDate) = RunFacts(nextId++, d.atTime(8, 0).atZone(zone).toInstant().toEpochMilli(), 5_000.0, 1_800_000)
        val runs = listOf(0L, 2, 14, 16).map { r(mon.plusDays(it)) } // week 2 (from day 7) empty
        val pause = GoalPause(mon.plusWeeks(1), mon.plusWeeks(1).plusDays(6))
        assertEquals(2, WeeklyGoals.streak(runs, listOf(goal), listOf(pause), mon.plusWeeks(2).plusDays(5), zone).weeks)
        assertEquals(1, WeeklyGoals.streak(runs, listOf(goal), emptyList(), mon.plusWeeks(2).plusDays(5), zone).weeks)
    }
}
