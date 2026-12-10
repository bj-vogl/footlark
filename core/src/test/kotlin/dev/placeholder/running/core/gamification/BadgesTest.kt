package dev.placeholder.running.core.gamification

import dev.placeholder.running.core.stats.RunFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class BadgesTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val mon = LocalDate.parse("2026-11-02")
    private var nextId = 1L

    private fun run(day: LocalDate, km: Double = 3.0, suspect: Boolean = false, effort: Boolean = false, walkRun: Boolean = false) = BadgeRun(
        RunFacts(nextId++, day.atTime(8, 0).atZone(zone).toInstant().toEpochMilli(), km * 1000, (km * 360_000).toLong(), suspect = suspect),
        effortLogged = effort,
        walkRunCompleted = walkRun,
    )

    private fun earned(runs: List<BadgeRun>, today: LocalDate, goals: List<WeeklyGoal> = emptyList(), pauses: List<GoalPause> = emptyList()) =
        Badges.earned(runs, goals, pauses, today, zone).associateBy { it.badge }

    @Test
    fun milestonesGoToTheRunThatEarnedThem() {
        val runs = listOf(run(mon, 3.0), run(mon.plusDays(2), 5.2), run(mon.plusDays(4), 10.1, walkRun = true))
        val e = earned(runs, mon.plusDays(5))
        assertEquals(runs[0].facts.id, e.getValue(Badge.FIRST_RUN).runId)
        assertEquals(runs[1].facts.id, e.getValue(Badge.FIRST_5K).runId)
        assertEquals(runs[2].facts.id, e.getValue(Badge.FIRST_10K).runId)
        assertEquals(runs[2].facts.id, e.getValue(Badge.WALK_RUN_DONE).runId)
        assertFalse(Badge.FIRST_HALF in e)
    }

    @Test
    fun totalsAndCountsPassTheirMarkOnce() {
        val runs = (0 until 12).map { run(mon.plusDays(it * 2L), 5.0) } // 60 km in 12 runs
        val e = earned(runs, mon.plusWeeks(4))
        assertEquals(runs[9].facts.id, e.getValue(Badge.TOTAL_50_KM).runId)
        assertEquals(runs[9].facts.id, e.getValue(Badge.RUNS_10).runId)
        assertFalse(Badge.TOTAL_100_KM in e)
    }

    /** §9.2: a suspect run earns nothing. */
    @Test
    fun suspectRunsEarnNoBadge() {
        val e = earned(listOf(run(mon, 25.0, suspect = true)), mon.plusDays(1))
        assertTrue(e.isEmpty())
        val withGood = earned(listOf(run(mon, 25.0, suspect = true), run(mon.plusDays(2), 3.0)), mon.plusDays(3))
        assertEquals(setOf(Badge.FIRST_RUN), withGood.keys)
    }

    @Test
    fun goalAndStreakBadgesOnlyForFinishedWeeks() {
        val goal = WeeklyGoal(GoalType.RUNS, 1.0, mon)
        val runs = (0 until 4L).map { run(mon.plusWeeks(it).plusDays(1)) }
        val during = earned(runs, mon.plusWeeks(3).plusDays(2), listOf(goal)) // 4th week not over yet
        assertEquals(runs[0].facts.id, during.getValue(Badge.FIRST_GOAL_WEEK).runId)
        assertFalse(Badge.STREAK_4 in during)
        val after = earned(runs, mon.plusWeeks(4), listOf(goal))
        assertEquals(runs[3].facts.id, after.getValue(Badge.STREAK_4).runId)
    }

    @Test
    fun restDaysBadgeNeedsFourWeeksWithRunsAndRest() {
        // 3 runs per week for 4 weeks: 4 rest days each week.
        val runs = (0 until 4L).flatMap { w -> listOf(0L, 2, 4).map { d -> run(mon.plusWeeks(w).plusDays(d)) } }
        val e = earned(runs, mon.plusWeeks(4))
        assertNull(e.getValue(Badge.REST_DAYS_4_WEEKS).runId)
        assertEquals(mon.plusWeeks(4).atStartOfDay(zone).toInstant().toEpochMilli(), e.getValue(Badge.REST_DAYS_4_WEEKS).atMillis)
        // Six run days in week 2: no rest-days badge yet.
        val busy = runs + (1L..3L).map { d -> run(mon.plusWeeks(1).plusDays(d * 2 - 1)) }
        assertFalse(Badge.REST_DAYS_4_WEEKS in earned(busy, mon.plusWeeks(4)))
    }

    @Test
    fun effortMonthNeedsEveryRunLoggedInAFinishedMonth() {
        val nov = (1..4).map { run(LocalDate.of(2026, 11, it * 5), effort = true) }
        assertFalse(Badge.EFFORT_MONTH in earned(nov, LocalDate.of(2026, 11, 28))) // month not over
        assertTrue(Badge.EFFORT_MONTH in earned(nov, LocalDate.of(2026, 12, 1)))
        val oneMissing = nov + run(LocalDate.of(2026, 11, 25), effort = false)
        assertFalse(Badge.EFFORT_MONTH in earned(oneMissing, LocalDate.of(2026, 12, 1)))
    }

    @Test
    fun pauseBadgeNeedsAFinishedPauseAndARunAfterIt() {
        val pause = GoalPause(mon.plusWeeks(1), mon.plusWeeks(2).minusDays(1))
        val before = run(mon)
        assertFalse(Badge.PAUSE_USED in earned(listOf(before), mon.plusWeeks(3), pauses = listOf(pause)))
        val after = run(mon.plusWeeks(2).plusDays(1))
        assertEquals(after.facts.id, earned(listOf(before, after), mon.plusWeeks(3), pauses = listOf(pause)).getValue(Badge.PAUSE_USED).runId)
    }

    @Test
    fun idsAreUniqueAndThereAreFifteenToTwenty() {
        assertEquals(Badge.entries.size, Badge.entries.map { it.id }.toSet().size)
        assertTrue(Badge.entries.size in 15..20)
        assertEquals(Badge.STREAK_4, Badge.byId("streak_4"))
    }
}
