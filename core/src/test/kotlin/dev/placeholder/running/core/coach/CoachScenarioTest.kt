package dev.placeholder.running.core.coach

import dev.placeholder.running.core.insight.InsightRequest
import dev.placeholder.running.core.insight.InsightResult
import dev.placeholder.running.core.insight.RuleNarrator
import dev.placeholder.running.core.insight.RunSummaryV1
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * Fixed histories that must always produce a safe result. Every scenario also
 * checks that the rule narrator's texts pass the OutputValidator.
 */
class CoachScenarioTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val today = LocalDate.of(2026, 11, 25) // a Wednesday
    private var nextId = 1L

    private fun run(
        daysAgo: Long,
        km: Double,
        minutes: Long = (km * 6).toLong(),
        effort: Int? = null,
        feeling: Feeling? = null,
        quality: DataQuality = DataQuality.OK,
        heartRate: Double? = null,
    ) = RunSummaryV1.RunV1(
        id = nextId++,
        startedAtMillis = today.minusDays(daysAgo).atTime(7, 0).atZone(zone).toInstant().toEpochMilli(),
        title = null,
        distanceMeters = km * 1000,
        movingTimeMillis = minutes * 60_000,
        elapsedTimeMillis = minutes * 60_000,
        averagePaceSecPerKm = minutes * 60.0 / km,
        bestKmPaceSecPerKm = null,
        elevationGainMeters = null,
        elevationLossMeters = null,
        averageHeartRateBpm = heartRate,
        effortRpe = effort,
        feeling = feeling,
        dataQuality = quality,
    )

    /** Two runs of [km]/2 per week, for [weeks] weeks, ending [endDaysAgo] days ago. */
    private fun weeklyHistory(weeks: Int, km: Double, endDaysAgo: Long = 3, effort: Int? = 5) =
        (0 until weeks).flatMap { w -> listOf(run(endDaysAgo + w * 7L, km / 2, effort = effort), run(endDaysAgo + w * 7L + 3, km / 2, effort = effort)) }

    private fun coach(runs: List<RunSummaryV1.RunV1>, clearedAt: Long? = null): InsightResult = runBlocking {
        val data = RunSummaryV1(generatedAtMillis = 0, runs = runs, weeklyTotals = emptyList(), medicalClearanceAtMillis = clearedAt)
        RuleNarrator().insights(InsightRequest.ProgressCheck(today), data, zone).also { result ->
            for (insight in result.insights) {
                assertEquals("rule text must pass: ${insight.text}", OutputValidator.Result.Ok, OutputValidator.validate(insight.text, result.decision))
            }
        }
    }

    @Test
    fun beginnerWantingToJumpFrom10To30KmIsCapped() {
        // Beginner: 10 km a week for 4 weeks, then a sudden 30 km week in progress.
        val history = weeklyHistory(weeks = 4, km = 10.0, endDaysAgo = 8)
        val bigWeek = listOf(run(1, 15.0, effort = 6), run(2, 15.0, effort = 6))
        val decision = coach(history + bigWeek).decision
        val target = decision.recommendation as Recommendation.WeeklyTarget
        assertTrue("target ${target.maxKm}", target.maxKm <= 10.5) // beginner cap 5 % over ~10 km
    }

    @Test
    fun threeHardRunsInARowSuggestRest() {
        val history = weeklyHistory(weeks = 10, km = 20.0, endDaysAgo = 7)
        val hard = listOf(run(5, 8.0, effort = 8), run(3, 8.0, effort = 9), run(1, 8.0, effort = 8))
        val result = coach(history + hard)
        assertEquals(Recommendation.Rest, result.decision.recommendation)
        assertTrue(result.insights.any { "rest day" in it.text })
    }

    @Test
    fun returningAfterFourWeeksStartsReduced() {
        val history = weeklyHistory(weeks = 8, km = 20.0, endDaysAgo = 30)
        val decision = coach(history).decision
        val comeback = decision.recommendation as Recommendation.Comeback
        assertTrue("comeback ${comeback.maxKm}", comeback.maxKm in 0.5..10.0) // half of ~20 km
    }

    @Test
    fun reportedKneePainStopsCoachingUntilCleared() {
        val history = weeklyHistory(weeks = 10, km = 20.0, endDaysAgo = 4)
        val pain = run(1, 5.0, effort = 6, feeling = Feeling.PAIN)
        val result = coach(history + pain)
        assertEquals(Recommendation.SeeDoctor, result.decision.recommendation)
        assertTrue(result.insights.any { it.text == SafetyGuard.STOP_MESSAGE })

        val clearedAfterwards = pain.startedAtMillis + 86_400_000
        assertTrue(coach(history + pain, clearedAt = clearedAfterwards).decision.recommendation !is Recommendation.SeeDoctor)
    }

    @Test
    fun onlySuspectRunsChangeNothing() {
        val suspect = weeklyHistory(weeks = 6, km = 30.0, endDaysAgo = 2).map { it.copy(dataQuality = DataQuality.SUSPECT) }
        val result = coach(suspect)
        assertEquals(Recommendation.FactsOnly, result.decision.recommendation)
        assertEquals(0.0, result.decision.facts.getValue("thisWeekKm"), 0.0)
    }

    @Test
    fun noHeartRateDataStillWorks() {
        val history = weeklyHistory(weeks = 10, km = 20.0, endDaysAgo = 2) // no heart rate anywhere
        val target = coach(history).decision.recommendation as Recommendation.WeeklyTarget
        assertTrue("target ${target.maxKm}", target.maxKm in 20.0..22.0) // ~10 % over 20 km
    }

    @Test
    fun runningSixOfSevenDaysSuggestsRest() {
        val history = weeklyHistory(weeks = 10, km = 20.0, endDaysAgo = 7)
        val streak = (0L..5L).map { run(it, 4.0, effort = 4) }
        assertEquals(Recommendation.Rest, coach(history + streak).decision.recommendation)
    }

    @Test
    fun loadUsesEffortTimesMinutesAndSkipsRunsWithoutEffort() {
        val runs = listOf(run(1, 5.0, minutes = 30, effort = 6), run(0, 5.0, minutes = 40, effort = null))
        val facts = FactEngine.compute(RunSummaryV1(0, runs, emptyList()), today, zone)
        assertEquals(180.0, facts.loadThisWeek, 1e-9)
        assertEquals(10.0, facts.thisWeekKm, 1e-9) // both count for distance
    }

    // Today's budget (decided 2026-11-24): rest of the weekly limit, at most 10 % above the longest run.
    private fun budget(runs: List<RunSummaryV1.RunV1>): TodayBudget =
        SafetyGuard.todayBudget(FactEngine.compute(RunSummaryV1(0, runs, emptyList()), today, zone))

    @Test
    fun todayBudgetIsCappedByTheLongestRecentRun() {
        // 20 km a week in two 10 km runs: weekly limit 22 km, but one run at most 11 km.
        assertEquals(TodayBudget(11.0, "longestRun"), budget(weeklyHistory(10, 20.0)))
    }

    @Test
    fun todayBudgetIsWhatIsLeftOfTheWeek() {
        // 15 km already this week (Monday): 22 − 15 = 7 km left.
        assertEquals(TodayBudget(7.0, "weeklyLimit"), budget(weeklyHistory(10, 20.0) + run(2, 15.0)))
    }

    @Test
    fun todayBudgetIsZeroWithSymptomsAndUnknownWithTooLittleData() {
        assertEquals(TodayBudget(0.0, "symptomReported"), budget(weeklyHistory(10, 20.0) + run(1, 3.0, feeling = Feeling.PAIN)))
        assertEquals(TodayBudget(null, "tooLittleData"), budget(listOf(run(2, 5.0))))
    }
}
