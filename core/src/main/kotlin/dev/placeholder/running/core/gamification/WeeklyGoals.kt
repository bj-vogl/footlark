package dev.placeholder.running.core.gamification

import dev.placeholder.running.core.coach.CoachFacts
import dev.placeholder.running.core.coach.SafetyGuard
import dev.placeholder.running.core.stats.RunFacts
import dev.placeholder.running.core.stats.Stats
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.floor

/** Runs per week or km per week. */
enum class GoalType { RUNS, KM }

/** A weekly goal, in effect from the week of [validFrom] (a Monday) until a newer goal replaces it. */
data class WeeklyGoal(val type: GoalType, val target: Double, val validFrom: LocalDate) {
    init {
        require(target > 0)
    }
}

/** Illness or holiday: the weeks from [from] to [toInclusive] (Monday to Sunday) freeze the streak. */
data class GoalPause(val from: LocalDate, val toInclusive: LocalDate) {
    fun covers(weekStart: LocalDate): Boolean = !weekStart.plusDays(6).isBefore(from) && !weekStart.isAfter(toInclusive)
}

/** One calendar week measured against the goal in effect then; [goal] is null before the first goal. */
data class WeekResult(
    val weekStart: LocalDate,
    val goal: WeeklyGoal?,
    val runs: Int,
    val km: Double,
    val paused: Boolean,
) {
    val met: Boolean
        get() = goal != null && when (goal.type) {
            GoalType.RUNS -> runs >= goal.target
            GoalType.KM -> km >= goal.target - 1e-9
        }
}

/** [weeks]: consecutive weeks with the goal met, paused weeks skipped (neither counted nor breaking). */
data class StreakStatus(val weeks: Int, val thisWeek: WeekResult, val pausedNow: Boolean)

/** A goal after the safety cap; [reason] says why it was lowered (null if it was not). */
data class CappedGoal(val target: Double, val reason: CapReason?)

enum class CapReason {
    /** km per week above about 10 % (beginners 5 %) over the recent weekly average. */
    WEEKLY_GROWTH,

    /** Back after a break: at most half the earlier weekly distance. */
    COMEBACK,

    /** Runs per week: at least 2 rest days (4 for beginners). */
    REST_DAYS,
}

/**
 * Weekly goal and weekly streak. Goals are capped to a safe level. Streaks count weeks, never days,
 * so rest days never break anything. Pure and deterministic; the caller passes today and the zone.
 */
object WeeklyGoals {
    /** Runs per week; leaves at least 2 rest days (*heuristic*). */
    const val MAX_RUNS_PER_WEEK = 5

    /** Runs per week in the first [SafetyGuard.BEGINNER_WEEKS] weeks (*heuristic*). */
    const val BEGINNER_MAX_RUNS_PER_WEEK = 3

    /** The km cap never goes below this, so a new runner can set a first goal (*heuristic*). */
    const val MIN_KM_CAP = 5.0

    const val MIN_PAUSE_WEEKS = 1
    const val MAX_PAUSE_WEEKS = 4

    /** The highest goal the SafetyGuard allows this week. */
    fun capFor(type: GoalType, f: CoachFacts): Double = when (type) {
        GoalType.RUNS -> if (f.weeksOfHistory < SafetyGuard.BEGINNER_WEEKS) BEGINNER_MAX_RUNS_PER_WEEK.toDouble() else MAX_RUNS_PER_WEEK.toDouble()
        GoalType.KM -> maxOf(MIN_KM_CAP, weeklyKmLimit(f))
    }

    /** Lowers [target] to the cap with the reason, or keeps it. */
    fun cap(type: GoalType, target: Double, f: CoachFacts): CappedGoal {
        val cap = capFor(type, f)
        if (target <= cap) return CappedGoal(target, null)
        val reason = when {
            type == GoalType.RUNS -> CapReason.REST_DAYS
            isComeback(f) -> CapReason.COMEBACK
            else -> CapReason.WEEKLY_GROWTH
        }
        return CappedGoal(cap, reason)
    }

    private fun isComeback(f: CoachFacts) = f.daysSinceLastRun != null && f.daysSinceLastRun >= SafetyGuard.COMEBACK_AFTER_DAYS

    /** Same limits as the coach's weekly target (SafetyGuard.decide), also when it recommends rest today. */
    private fun weeklyKmLimit(f: CoachFacts): Double {
        if (isComeback(f)) return roundDownHalf(f.avgWeeklyKmBeforeLastRun * SafetyGuard.COMEBACK_SHARE)
        val growth = if (f.weeksOfHistory < SafetyGuard.BEGINNER_WEEKS) SafetyGuard.BEGINNER_GROWTH_CAP else SafetyGuard.GROWTH_CAP
        return roundDownHalf(f.avgWeeklyKm * (1 + growth))
    }

    private fun roundDownHalf(km: Double) = floor(km * 2) / 2

    /** The goal in effect in the week starting [weekStart]: the newest one set in or before that week. */
    fun goalFor(weekStart: LocalDate, goals: List<WeeklyGoal>): WeeklyGoal? =
        goals.filter { !it.validFrom.isAfter(weekStart.plusDays(6)) }.maxByOrNull { it.validFrom }

    /**
     * The week starting [weekStart]. All finished runs count for a runs goal; for a km goal only
     * trusted ones, so a GPS jump cannot complete a week.
     */
    fun week(weekStart: LocalDate, runs: List<RunFacts>, goals: List<WeeklyGoal>, pauses: List<GoalPause>, zone: ZoneId): WeekResult {
        val inWeek = Stats.inRange(runs, weekStart, weekStart.plusWeeks(1), zone)
        return WeekResult(
            weekStart = weekStart,
            goal = goalFor(weekStart, goals),
            runs = inWeek.size,
            km = inWeek.filter { !it.suspect }.sumOf { it.distanceMeters } / 1000,
            paused = pauses.any { it.covers(weekStart) },
        )
    }

    /**
     * Counts back from this week. This week counts once met, but an unfinished week never breaks
     * the streak. Paused weeks are skipped; a missed week or a week without a goal ends it.
     */
    fun streak(runs: List<RunFacts>, goals: List<WeeklyGoal>, pauses: List<GoalPause>, today: LocalDate, zone: ZoneId): StreakStatus {
        val thisWeekStart = Stats.weekStart(today)
        val thisWeek = week(thisWeekStart, runs, goals, pauses, zone)
        val firstGoalWeek = goals.minOfOrNull { Stats.weekStart(it.validFrom) }
        var count = if (thisWeek.met && !thisWeek.paused) 1 else 0
        var w = thisWeekStart.minusWeeks(1)
        while (firstGoalWeek != null && !w.isBefore(firstGoalWeek)) {
            val r = week(w, runs, goals, pauses, zone)
            if (!r.paused) {
                if (!r.met) break
                count++
            }
            w = w.minusWeeks(1)
        }
        return StreakStatus(count, thisWeek, thisWeek.paused)
    }

    /** Streak length at the end of each week from the first goal week up to [lastWeekStart], oldest first. */
    fun streakHistory(runs: List<RunFacts>, goals: List<WeeklyGoal>, pauses: List<GoalPause>, lastWeekStart: LocalDate, zone: ZoneId): List<Pair<WeekResult, Int>> {
        val first = goals.minOfOrNull { Stats.weekStart(it.validFrom) } ?: return emptyList()
        val out = mutableListOf<Pair<WeekResult, Int>>()
        var streak = 0
        var w = first
        while (!w.isAfter(lastWeekStart)) {
            val r = week(w, runs, goals, pauses, zone)
            if (!r.paused) streak = if (r.met) streak + 1 else 0
            out += r to streak
            w = w.plusWeeks(1)
        }
        return out
    }
}
