package dev.placeholder.running.core.gamification

import dev.placeholder.running.core.stats.RunFacts
import dev.placeholder.running.core.stats.Stats
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * The badges: milestones and safe habits, none for unsafe behaviour
 * (no consecutive days, no marathon distance, nothing for ignoring warnings). [id] is stored in
 * the database, so it never changes; the text lives in the app's strings.
 */
enum class Badge(val id: String) {
    FIRST_RUN("first_run"),
    FIRST_5K("first_5k"),
    FIRST_10K("first_10k"),
    FIRST_HALF("first_half"),
    TOTAL_50_KM("total_50km"),
    TOTAL_100_KM("total_100km"),
    TOTAL_500_KM("total_500km"),
    TOTAL_1000_KM("total_1000km"),
    RUNS_10("runs_10"),
    RUNS_50("runs_50"),
    RUNS_100("runs_100"),
    WALK_RUN_DONE("walk_run_done"),
    FIRST_GOAL_WEEK("first_goal_week"),
    STREAK_4("streak_4"),
    STREAK_12("streak_12"),
    /** Safe habit: 4 weeks in a row with runs and at least 2 rest days each. */
    REST_DAYS_4_WEEKS("rest_days_4_weeks"),
    /** Safe habit: a calendar month with at least 4 runs, every one with its effort logged. */
    EFFORT_MONTH("effort_month"),
    /** Safe habit: a goal pause taken and a run after it. */
    PAUSE_USED("pause_used"),
    ;

    companion object {
        fun byId(id: String): Badge? = entries.firstOrNull { it.id == id }
    }
}

/** What badges need from a finished run, beyond [RunFacts]. */
data class BadgeRun(
    val facts: RunFacts,
    val effortLogged: Boolean = false,
    /** A walk-run session with every planned round done. */
    val walkRunCompleted: Boolean = false,
)

/** [runId] is the run that earned it, if a single run did; [atMillis] when it was earned. */
data class EarnedBadge(val badge: Badge, val runId: Long?, val atMillis: Long)

object Badges {
    const val REST_WEEKS = 4
    const val MIN_REST_DAYS_PER_WEEK = 2
    const val EFFORT_MONTH_MIN_RUNS = 4

    /**
     * Every badge the history earns, each once, with the run or moment that first earned it.
     * Suspect runs never count. Weeks and months only count once they are
     * over, so a badge never has to be taken back.
     */
    fun earned(
        runs: List<BadgeRun>,
        goals: List<WeeklyGoal>,
        pauses: List<GoalPause>,
        today: LocalDate,
        zone: ZoneId,
    ): List<EarnedBadge> {
        val trusted = runs.filter { !it.facts.suspect }.sortedBy { it.facts.startedAtMillis }
        val out = mutableListOf<EarnedBadge>()
        fun award(b: Badge, run: BadgeRun?) = run?.let { out += EarnedBadge(b, it.facts.id, it.facts.startedAtMillis) }

        award(Badge.FIRST_RUN, trusted.firstOrNull())
        award(Badge.FIRST_5K, trusted.firstOrNull { it.facts.distanceMeters >= 5_000 })
        award(Badge.FIRST_10K, trusted.firstOrNull { it.facts.distanceMeters >= 10_000 })
        award(Badge.FIRST_HALF, trusted.firstOrNull { it.facts.distanceMeters >= 21_097.5 })
        award(Badge.WALK_RUN_DONE, trusted.firstOrNull { it.walkRunCompleted })

        // Totals: the run that passed the mark.
        var meters = 0.0
        val totalMarks = mapOf(Badge.TOTAL_50_KM to 50_000.0, Badge.TOTAL_100_KM to 100_000.0, Badge.TOTAL_500_KM to 500_000.0, Badge.TOTAL_1000_KM to 1_000_000.0)
        val countMarks = mapOf(Badge.RUNS_10 to 10, Badge.RUNS_50 to 50, Badge.RUNS_100 to 100)
        trusted.forEachIndexed { i, r ->
            val before = meters
            meters += r.facts.distanceMeters
            totalMarks.forEach { (b, mark) -> if (before < mark && meters >= mark) award(b, r) }
            countMarks.forEach { (b, n) -> if (i + 1 == n) award(b, r) }
        }

        // Goal weeks and streaks: only finished weeks; the week's last run earns it.
        val facts = trusted.map { it.facts }
        val lastFinishedWeek = Stats.weekStart(today).minusWeeks(1)
        fun lastRunOf(week: LocalDate) = trusted.lastOrNull { Stats.weekStart(Stats.localDate(it.facts, zone)) == week }
        val history = WeeklyGoals.streakHistory(facts, goals, pauses, lastFinishedWeek, zone)
        history.firstOrNull { it.first.met && !it.first.paused }?.let { award(Badge.FIRST_GOAL_WEEK, lastRunOf(it.first.weekStart)) }
        history.firstOrNull { it.second >= 4 && it.first.met }?.let { award(Badge.STREAK_4, lastRunOf(it.first.weekStart)) }
        history.firstOrNull { it.second >= 12 && it.first.met }?.let { award(Badge.STREAK_12, lastRunOf(it.first.weekStart)) }

        restDaysBadge(facts, lastFinishedWeek, zone)?.let { out += EarnedBadge(Badge.REST_DAYS_4_WEEKS, null, it) }
        effortMonthBadge(trusted, today, zone)?.let { out += EarnedBadge(Badge.EFFORT_MONTH, null, it) }

        // Pause used: a pause that is over, and the first run after it.
        pauses.filter { it.toInclusive.isBefore(today) }.sortedBy { it.toInclusive }.firstNotNullOfOrNull { p ->
            trusted.firstOrNull { Stats.localDate(it.facts, zone).isAfter(p.toInclusive) }
        }?.let { award(Badge.PAUSE_USED, it) }
        return out
    }

    /** End (next Monday, start of day) of the first run of [REST_WEEKS] finished weeks with runs and enough rest days. */
    private fun restDaysBadge(runs: List<RunFacts>, lastFinishedWeek: LocalDate, zone: ZoneId): Long? {
        val first = runs.firstOrNull() ?: return null
        var w = Stats.weekStart(Stats.localDate(first, zone))
        var inARow = 0
        while (!w.isAfter(lastFinishedWeek)) {
            val days = Stats.inRange(runs, w, w.plusWeeks(1), zone).map { Stats.localDate(it, zone) }.toSet().size
            inARow = if (days >= 1 && 7 - days >= MIN_REST_DAYS_PER_WEEK) inARow + 1 else 0
            if (inARow == REST_WEEKS) return w.plusWeeks(1).atStartOfDay(zone).toInstant().toEpochMilli()
            w = w.plusWeeks(1)
        }
        return null
    }

    /** Start of the month after the first finished month with enough runs, all with effort logged. */
    private fun effortMonthBadge(runs: List<BadgeRun>, today: LocalDate, zone: ZoneId): Long? {
        val thisMonth = YearMonth.from(today)
        return runs.groupBy { YearMonth.from(Stats.localDate(it.facts, zone)) }
            .filterKeys { it.isBefore(thisMonth) }
            .toSortedMap()
            .entries
            .firstOrNull { (_, rs) -> rs.size >= EFFORT_MONTH_MIN_RUNS && rs.all { it.effortLogged } }
            ?.key?.plusMonths(1)?.atDay(1)?.atStartOfDay(zone)?.toInstant()?.toEpochMilli()
    }
}
