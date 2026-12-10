package dev.placeholder.running.core.coach

import dev.placeholder.running.core.insight.RunSummaryV1
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlin.math.floor

/** "How do you feel?" after a run. PAIN and UNWELL are symptoms that stop coaching. */
enum class Feeling {
    GOOD, TIRED, SORE, PAIN, UNWELL;

    val isSymptom: Boolean get() = this == PAIN || this == UNWELL
}

/** What the rule-based coach may recommend (decided 2026-11-24); nothing else. */
sealed interface Recommendation {
    /** Symptoms reported: stop and see a doctor; plan suggestions pause until cleared. */
    data object SeeDoctor : Recommendation

    /** Too many hard runs or running days in a row. */
    data object Rest : Recommendation

    /** Back after a break: an easy week of at most [maxKm]. */
    data class Comeback(val maxKm: Double) : Recommendation

    /** This week, at most [maxKm]. */
    data class WeeklyTarget(val maxKm: Double) : Recommendation

    /** Too little data for a suggestion: facts and encouragement only. */
    data object FactsOnly : Recommendation
}

/**
 * The decision the coach is based on: rules decide, a narrator only words it. [facts] holds every number a text may
 * mention, by name; OutputValidator rejects any other number. [safetyMessage], when set, must
 * appear word for word in whatever text is shown.
 */
data class CoachDecision(
    val recommendation: Recommendation,
    /** Names of the facts that led to the recommendation, for the "Why?" view. */
    val reasons: List<String>,
    val facts: Map<String, Double>,
    val safetyMessage: String? = null,
)

/** Numbers the coach works with, computed from valid (non-suspect) runs only. */
data class CoachFacts(
    val today: LocalDate,
    val thisWeekKm: Double,
    val lastWeekKm: Double,
    /** Average of the last 4 completed weeks (this week not included). */
    val avgWeeklyKm: Double,
    val runsThisWeek: Int,
    val runDaysLast7: Int,
    /** Runs in a row (newest first) with effort 8 or more. */
    val hardRunsInARow: Int,
    val daysSinceLastRun: Int?,
    val validRunsLast4Weeks: Int,
    /** Whole weeks since the first valid run; few weeks = beginner. */
    val weeksOfHistory: Int,
    /** Average weekly km in the 4 weeks before the last run, for the comeback rule. */
    val avgWeeklyKmBeforeLastRun: Double,
    /** Session-RPE load (effort × minutes) this week and last week; runs without effort count 0. */
    val loadThisWeek: Double,
    val loadLastWeek: Double,
    val symptomActive: Boolean,
    /** Longest valid run of the last 4 weeks in km (for today's budget); 0 if none. */
    val longestRunKmLast4Weeks: Double = 0.0,
    /** Average pace of valid runs in the last 4 weeks (s/km), for estimating planned distances; null if none. */
    val recentPaceSecPerKm: Double? = null,
)

/** Today's safe distance (from the SafetyGuard; plans and game targets stay inside it); null = no limit known yet. */
data class TodayBudget(val maxKm: Double?, val reason: String)

/** Computes [CoachFacts] from the data contract; deterministic, no Android. */
object FactEngine {
    const val HARD_EFFORT = 8

    fun compute(data: RunSummaryV1, today: LocalDate, zone: ZoneId): CoachFacts {
        fun dateOf(r: RunSummaryV1.RunV1) = Instant.ofEpochMilli(r.startedAtMillis).atZone(zone).toLocalDate()
        val clearedAt = data.medicalClearanceAtMillis ?: Long.MIN_VALUE
        val symptomActive = data.runs.any { it.feeling?.isSymptom == true && it.startedAtMillis > clearedAt }

        val valid = data.runs.filter { it.dataQuality == DataQuality.OK && !dateOf(it).isAfter(today) }.sortedBy { it.startedAtMillis }
        val weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        fun kmBetween(from: LocalDate, until: LocalDate) =
            valid.filter { val d = dateOf(it); !d.isBefore(from) && d.isBefore(until) }.sumOf { it.distanceMeters } / 1000
        fun loadBetween(from: LocalDate, until: LocalDate) = valid
            .filter { val d = dateOf(it); !d.isBefore(from) && d.isBefore(until) }
            .sumOf { r -> (r.effortRpe ?: 0) * r.movingTimeMillis / 60_000.0 }

        val last = valid.lastOrNull()
        val lastDate = last?.let(::dateOf)
        val lastWeekStart = lastDate?.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        return CoachFacts(
            today = today,
            thisWeekKm = kmBetween(weekStart, weekStart.plusWeeks(1)),
            lastWeekKm = kmBetween(weekStart.minusWeeks(1), weekStart),
            avgWeeklyKm = kmBetween(weekStart.minusWeeks(4), weekStart) / 4,
            runsThisWeek = valid.count { !dateOf(it).isBefore(weekStart) },
            runDaysLast7 = valid.map(::dateOf).filter { it.isAfter(today.minusDays(7)) }.toSet().size,
            hardRunsInARow = valid.reversed().takeWhile { (it.effortRpe ?: 0) >= HARD_EFFORT }.size,
            daysSinceLastRun = lastDate?.let { ChronoUnit.DAYS.between(it, today).toInt() },
            validRunsLast4Weeks = valid.count { dateOf(it).isAfter(today.minusWeeks(4)) },
            weeksOfHistory = valid.firstOrNull()?.let { ChronoUnit.WEEKS.between(dateOf(it), today).toInt() } ?: 0,
            avgWeeklyKmBeforeLastRun = lastWeekStart?.let { kmBetween(it.minusWeeks(4), it) / 4 } ?: 0.0,
            loadThisWeek = loadBetween(weekStart, weekStart.plusWeeks(1)),
            loadLastWeek = loadBetween(weekStart.minusWeeks(1), weekStart),
            symptomActive = symptomActive,
            longestRunKmLast4Weeks = valid.filter { dateOf(it).isAfter(today.minusWeeks(4)) }.maxOfOrNull { it.distanceMeters / 1000 } ?: 0.0,
            recentPaceSecPerKm = valid.filter { dateOf(it).isAfter(today.minusWeeks(4)) }.let { recent ->
                val km = recent.sumOf { it.distanceMeters } / 1000
                if (km > 0) recent.sumOf { it.movingTimeMillis } / 1000.0 / km else null
            },
        )
    }
}

/**
 * Hard limits, checked in this order; the first that applies decides.
 * The numbers are conventional coaching heuristics, not medical guidance (*to review with real data*).
 */
object SafetyGuard {
    const val STOP_MESSAGE = "Stop training and talk to a doctor before running again."

    /** Weekly growth cap: about 10 %, lower for beginners. */
    const val GROWTH_CAP = 0.10
    const val BEGINNER_GROWTH_CAP = 0.05
    const val BEGINNER_WEEKS = 8

    /** After this many days without a run, restart at a reduced volume (§5.3). */
    const val COMEBACK_AFTER_DAYS = 14
    const val COMEBACK_SHARE = 0.5

    /** Fewer valid runs than this in 4 weeks: facts only (§5.4). */
    const val MIN_RUNS_FOR_PLAN = 3

    const val MAX_RUN_DAYS_IN_7 = 6
    const val HARD_RUNS_BEFORE_REST = 3

    fun decide(f: CoachFacts): CoachDecision {
        val facts = factMap(f)
        return when {
            f.symptomActive -> CoachDecision(Recommendation.SeeDoctor, listOf("symptomReported"), facts, STOP_MESSAGE)
            f.daysSinceLastRun != null && f.daysSinceLastRun >= COMEBACK_AFTER_DAYS -> {
                val km = roundDownHalf(f.avgWeeklyKmBeforeLastRun * COMEBACK_SHARE)
                if (km <= 0) {
                    CoachDecision(Recommendation.FactsOnly, listOf("daysSinceLastRun"), facts)
                } else {
                    CoachDecision(Recommendation.Comeback(km), listOf("daysSinceLastRun", "avgWeeklyKmBeforeBreak"), facts + ("targetKm" to km))
                }
            }
            f.validRunsLast4Weeks < MIN_RUNS_FOR_PLAN -> CoachDecision(Recommendation.FactsOnly, listOf("validRunsLast4Weeks"), facts)
            f.hardRunsInARow >= HARD_RUNS_BEFORE_REST -> CoachDecision(Recommendation.Rest, listOf("hardRunsInARow"), facts)
            f.runDaysLast7 >= MAX_RUN_DAYS_IN_7 -> CoachDecision(Recommendation.Rest, listOf("runDaysLast7"), facts)
            else -> {
                val cap = if (f.weeksOfHistory < BEGINNER_WEEKS) BEGINNER_GROWTH_CAP else GROWTH_CAP
                val km = roundDownHalf(f.avgWeeklyKm * (1 + cap))
                CoachDecision(Recommendation.WeeklyTarget(km), listOf("avgWeeklyKm", "growthCap"), facts + ("targetKm" to km) + ("growthCapPercent" to cap * 100))
            }
        }
    }

    /** A single run may be at most this much longer than the longest run of the last 4 weeks. */
    const val LONGEST_RUN_GROWTH = 0.10

    /**
     * Today's budget: at most what is left of this week's limit, and never more than 10 % above the
     * longest run of the last 4 weeks (decided 2026-11-24). Symptoms → 0; too little data → no limit
     * known (null), only general caution.
     */
    fun todayBudget(f: CoachFacts): TodayBudget {
        val decision = decide(f)
        val weekly = when (val r = decision.recommendation) {
            Recommendation.SeeDoctor -> return TodayBudget(0.0, "symptomReported")
            Recommendation.FactsOnly -> return TodayBudget(null, "tooLittleData")
            Recommendation.Rest -> return TodayBudget(0.0, "restDay")
            is Recommendation.Comeback -> r.maxKm
            is Recommendation.WeeklyTarget -> r.maxKm
        }
        val leftThisWeek = (weekly - f.thisWeekKm).coerceAtLeast(0.0)
        val longestCap = if (f.longestRunKmLast4Weeks > 0) f.longestRunKmLast4Weeks * (1 + LONGEST_RUN_GROWTH) else leftThisWeek
        val km = roundDownHalf(minOf(leftThisWeek, longestCap))
        return TodayBudget(km, if (km == roundDownHalf(leftThisWeek)) "weeklyLimit" else "longestRun")
    }

    private fun roundDownHalf(km: Double) = floor(km * 2) / 2

    private fun factMap(f: CoachFacts) = mapOf(
        "thisWeekKm" to f.thisWeekKm,
        "lastWeekKm" to f.lastWeekKm,
        "avgWeeklyKm" to f.avgWeeklyKm,
        "runsThisWeek" to f.runsThisWeek.toDouble(),
        "runDaysLast7" to f.runDaysLast7.toDouble(),
        "hardRunsInARow" to f.hardRunsInARow.toDouble(),
        "validRunsLast4Weeks" to f.validRunsLast4Weeks.toDouble(),
        "loadThisWeek" to f.loadThisWeek,
        "loadLastWeek" to f.loadLastWeek,
    ) + (f.daysSinceLastRun?.let { mapOf("daysSinceLastRun" to it.toDouble()) } ?: emptyMap()) +
        mapOf("avgWeeklyKmBeforeBreak" to f.avgWeeklyKmBeforeLastRun)
}
