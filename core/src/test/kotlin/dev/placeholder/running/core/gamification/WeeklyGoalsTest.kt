package dev.placeholder.running.core.gamification

import dev.placeholder.running.core.coach.CoachFacts
import dev.placeholder.running.core.stats.RunFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** Weekly goal, streak and pause. Weeks run Monday to Sunday. */
class WeeklyGoalsTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private var nextId = 1L

    private fun run(at: String, km: Double = 5.0, suspect: Boolean = false) = RunFacts(
        id = nextId++,
        startedAtMillis = ZonedDateTime.parse(at).toInstant().toEpochMilli(),
        distanceMeters = km * 1000,
        movingTimeMillis = (km * 360_000).toLong(),
        suspect = suspect,
    )

    private val mon = LocalDate.parse("2026-11-02") // a Monday
    private fun twoRunsGoal(from: LocalDate = mon) = WeeklyGoal(GoalType.RUNS, 2.0, from)

    /** Two runs in each of the given weeks after [mon] (0 = the week of [mon]). */
    private fun twoRunsIn(vararg weeks: Long) = weeks.flatMap { w ->
        val d = mon.plusWeeks(w)
        listOf(run("${d}T08:00+01:00[Europe/Berlin]"), run("${d.plusDays(3)}T08:00+01:00[Europe/Berlin]"))
    }

    @Test
    fun streakCountsConsecutiveMetWeeks() {
        val runs = twoRunsIn(0, 1, 2)
        val s = WeeklyGoals.streak(runs, listOf(twoRunsGoal()), emptyList(), mon.plusWeeks(2).plusDays(4), berlin)
        assertEquals(3, s.weeks)
        assertTrue(s.thisWeek.met)
    }

    @Test
    fun unfinishedCurrentWeekNeverBreaksTheStreak() {
        val runs = twoRunsIn(0, 1) + run("${mon.plusWeeks(2)}T08:00+01:00[Europe/Berlin]") // 1 of 2 so far
        val s = WeeklyGoals.streak(runs, listOf(twoRunsGoal()), emptyList(), mon.plusWeeks(2).plusDays(1), berlin)
        assertEquals(2, s.weeks)
        assertFalse(s.thisWeek.met)
    }

    @Test
    fun missedWeekEndsTheStreak() {
        val runs = twoRunsIn(0, 2, 3) // week 1 missed
        assertEquals(2, WeeklyGoals.streak(runs, listOf(twoRunsGoal()), emptyList(), mon.plusWeeks(3).plusDays(6), berlin).weeks)
    }

    /** §9.2: a rest week inside a pause keeps the streak intact. */
    @Test
    fun pausedWeekIsSkippedNotBroken() {
        val runs = twoRunsIn(0, 1, 3)
        val pause = GoalPause(mon.plusWeeks(2), mon.plusWeeks(2).plusDays(6))
        val s = WeeklyGoals.streak(runs, listOf(twoRunsGoal()), listOf(pause), mon.plusWeeks(3).plusDays(6), berlin)
        assertEquals(3, s.weeks)
    }

    @Test
    fun pauseCoversEveryWeekItTouches() {
        val p = GoalPause(LocalDate.parse("2026-11-05"), LocalDate.parse("2026-11-10")) // Thu to next Tue
        assertTrue(p.covers(mon))
        assertTrue(p.covers(mon.plusWeeks(1)))
        assertFalse(p.covers(mon.plusWeeks(2)))
        assertFalse(p.covers(mon.minusWeeks(1)))
    }

    /** Sunday 23:30 in Berlin belongs to that week, although it is already Sunday 22:30 UTC... and Monday elsewhere. */
    @Test
    fun weekBoundariesFollowTheLocalTimeZone() {
        val sundayNight = run("2026-11-08T23:30+01:00[Europe/Berlin]")
        val week = WeeklyGoals.week(mon, listOf(sundayNight), listOf(twoRunsGoal()), emptyList(), berlin)
        assertEquals(1, week.runs)
        val tokyo = WeeklyGoals.week(mon.plusWeeks(1), listOf(sundayNight), listOf(twoRunsGoal()), emptyList(), ZoneId.of("Asia/Tokyo"))
        assertEquals(1, tokyo.runs) // Monday morning in Tokyo
    }

    @Test
    fun kmGoalIgnoresSuspectRunsButRunsGoalCountsThem() {
        val runs = listOf(run("2026-11-03T08:00+01:00[Europe/Berlin]", 4.0), run("2026-11-05T08:00+01:00[Europe/Berlin]", 30.0, suspect = true))
        val km = WeeklyGoals.week(mon, runs, listOf(WeeklyGoal(GoalType.KM, 10.0, mon)), emptyList(), berlin)
        assertEquals(4.0, km.km, 1e-9)
        assertFalse(km.met)
        assertTrue(WeeklyGoals.week(mon, runs, listOf(twoRunsGoal()), emptyList(), berlin).met)
    }

    @Test
    fun newerGoalTakesOverFromItsWeekAndNoGoalMeansNoStreak() {
        val goals = listOf(twoRunsGoal(), WeeklyGoal(GoalType.RUNS, 3.0, mon.plusWeeks(2).plusDays(2)))
        assertEquals(2.0, WeeklyGoals.goalFor(mon.plusWeeks(1), goals)!!.target, 0.0)
        assertEquals(3.0, WeeklyGoals.goalFor(mon.plusWeeks(2), goals)!!.target, 0.0) // set mid-week: counts for that week
        assertNull(WeeklyGoals.goalFor(mon.minusWeeks(1), goals))
        assertEquals(0, WeeklyGoals.streak(twoRunsIn(0), emptyList(), emptyList(), mon.plusDays(5), berlin).weeks)
    }

    @Test
    fun deletedRunIsSimplyNotThere() {
        val runs = twoRunsIn(0, 1, 2)
        val without = runs.filterNot { it.id == runs[2].id } // one run of week 1 deleted
        assertEquals(1, WeeklyGoals.streak(without, listOf(twoRunsGoal()), emptyList(), mon.plusWeeks(2).plusDays(6), berlin).weeks)
    }

    private fun facts(avgWeeklyKm: Double, weeks: Int, daysSince: Int? = 2, before: Double = avgWeeklyKm) = CoachFacts(
        today = mon, thisWeekKm = 0.0, lastWeekKm = avgWeeklyKm, avgWeeklyKm = avgWeeklyKm, runsThisWeek = 0,
        runDaysLast7 = 2, hardRunsInARow = 0, daysSinceLastRun = daysSince, validRunsLast4Weeks = 8,
        weeksOfHistory = weeks, avgWeeklyKmBeforeLastRun = before, loadThisWeek = 0.0, loadLastWeek = 0.0, symptomActive = false,
    )

    @Test
    fun capsFollowTheSafetyGuard() {
        assertEquals(CappedGoal(11.0, CapReason.WEEKLY_GROWTH), WeeklyGoals.cap(GoalType.KM, 40.0, facts(10.0, weeks = 20)))
        assertEquals(CappedGoal(10.5, CapReason.WEEKLY_GROWTH), WeeklyGoals.cap(GoalType.KM, 40.0, facts(10.0, weeks = 3))) // beginner: 5 %
        assertEquals(CappedGoal(8.0, null), WeeklyGoals.cap(GoalType.KM, 8.0, facts(10.0, weeks = 20)))
        assertEquals(CappedGoal(5.0, CapReason.WEEKLY_GROWTH), WeeklyGoals.cap(GoalType.KM, 20.0, facts(0.0, weeks = 0))) // new runner: floor
        assertEquals(CappedGoal(10.0, CapReason.COMEBACK), WeeklyGoals.cap(GoalType.KM, 30.0, facts(0.0, weeks = 30, daysSince = 20, before = 20.0)))
        assertEquals(CappedGoal(5.0, CapReason.REST_DAYS), WeeklyGoals.cap(GoalType.RUNS, 7.0, facts(20.0, weeks = 30)))
        assertEquals(CappedGoal(3.0, CapReason.REST_DAYS), WeeklyGoals.cap(GoalType.RUNS, 4.0, facts(5.0, weeks = 2)))
    }
}
