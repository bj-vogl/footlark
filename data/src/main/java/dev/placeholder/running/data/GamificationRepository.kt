package dev.placeholder.running.data

import dev.placeholder.running.core.gamification.Badge
import dev.placeholder.running.core.gamification.BadgeRun
import dev.placeholder.running.core.gamification.Badges
import dev.placeholder.running.core.gamification.GoalPause
import dev.placeholder.running.core.gamification.GoalType
import dev.placeholder.running.core.gamification.WeeklyGoal
import dev.placeholder.running.core.stats.RunFacts
import dev.placeholder.running.core.stats.Stats
import dev.placeholder.running.data.db.BadgeAwardEntity
import dev.placeholder.running.data.db.GoalPauseEntity
import dev.placeholder.running.data.db.RunEntity
import dev.placeholder.running.data.db.RunningDatabase
import dev.placeholder.running.data.db.WeeklyGoalEntity
import dev.placeholder.running.data.db.effectiveQuality
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import java.time.ZoneId

/** A stored badge with its definition. */
data class Award(val badge: Badge, val runId: Long?, val awardedAtMillis: Long)

/** Weekly goal, pauses and badges. Records are not stored: they follow the runs. */
class GamificationRepository(private val db: RunningDatabase, private val now: () -> Long = System::currentTimeMillis) {
    private val dao = db.gamificationDao()

    val goals: Flow<List<WeeklyGoal>> = dao.observeGoals().map { list -> list.mapNotNull { it.toGoal() } }
    val pauses: Flow<List<GoalPause>> = dao.observePauses().map { list -> list.mapNotNull { it.toPause() } }
    val awards: Flow<List<Award>> = dao.observeAwards().map { list -> list.mapNotNull { it.toAward() } }

    /** Sets the goal from this week on; [target] must already be capped (WeeklyGoals.cap). */
    suspend fun setGoal(type: GoalType, target: Double, today: LocalDate) {
        val week = Stats.weekStart(today).toEpochDay()
        dao.deleteGoalsFrom(week)
        dao.insertGoal(WeeklyGoalEntity(type = type.name, target = target, validFromEpochDay = week, createdAt = now()))
    }

    /** Pauses the streak for [weeks] whole weeks from this week. */
    suspend fun startPause(weeks: Int, today: LocalDate) {
        val from = Stats.weekStart(today)
        dao.insertPause(GoalPauseEntity(fromEpochDay = from.toEpochDay(), toEpochDay = from.plusWeeks(weeks.toLong()).minusDays(1).toEpochDay(), createdAt = now()))
    }

    /** Ends a running pause early: it then covers up to yesterday (this week stays paused). */
    suspend fun endPause(today: LocalDate) {
        val day = today.toEpochDay()
        dao.pauses().filter { day in it.fromEpochDay..it.toEpochDay }.forEach { p ->
            dao.endPause(p.id, maxOf(p.fromEpochDay, day - 1))
        }
    }

    /**
     * Stores every badge the history has earned and returns the ones new now. Already stored
     * badges stay as they are; a badge whose run was deleted can be earned again by another run.
     */
    suspend fun refreshBadges(runs: List<RunEntity>, today: LocalDate, zone: ZoneId): List<Award> {
        val earned = Badges.earned(
            runs.filter { it.status == "FINISHED" }.map { it.toBadgeRun() },
            dao.goals().mapNotNull { it.toGoal() },
            dao.pauses().mapNotNull { it.toPause() },
            today,
            zone,
        )
        if (earned.isEmpty()) return emptyList()
        val t = now()
        val rows = earned.map { BadgeAwardEntity(it.badge.id, it.runId, it.atMillis, t) }
        val ids = dao.insertAwards(rows)
        return earned.filterIndexed { i, _ -> ids[i] != -1L }.map { Award(it.badge, it.runId, it.atMillis) }
    }

    /** Null for a row with an impossible date (S-01, see [Plausible]) or an unknown type. */
    private fun WeeklyGoalEntity.toGoal(): WeeklyGoal? = runCatching {
        if (!Plausible.day(validFromEpochDay)) return null
        WeeklyGoal(GoalType.valueOf(type), target, LocalDate.ofEpochDay(validFromEpochDay))
    }.getOrNull()

    private fun GoalPauseEntity.toPause(): GoalPause? =
        if (Plausible.day(fromEpochDay) && Plausible.day(toEpochDay)) GoalPause(LocalDate.ofEpochDay(fromEpochDay), LocalDate.ofEpochDay(toEpochDay)) else null

    private fun BadgeAwardEntity.toAward(): Award? = Badge.byId(badgeId)?.let { Award(it, runId, awardedAt) }
}

/** What statistics, records and goals need from a run row. */
fun RunEntity.toFacts() = RunFacts(
    id = id,
    startedAtMillis = startedAt,
    distanceMeters = distanceM,
    movingTimeMillis = movingTimeMs,
    // Walk-run sessions mix walking into every stretch: no pace records from them.
    bestEffortsMillis = if (intervalPlan != null) emptyMap() else buildMap {
        bestKmPaceSecPerKm?.let { put(1_000, Math.round(it * 1000)) }
        best5kMs?.let { put(5_000, it) }
        best10kMs?.let { put(10_000, it) }
        bestHalfMs?.let { put(21_097, it) }
        bestMarathonMs?.let { put(42_195, it) }
    },
    suspect = effectiveQuality == "SUSPECT",
    walkRun = intervalPlan != null,
    steps = steps,
)

fun RunEntity.toBadgeRun() = BadgeRun(
    facts = toFacts(),
    effortLogged = effortRpe != null,
    walkRunCompleted = intervalRecord?.let { it.roundsCompleted >= it.plan.rounds } ?: false,
)
