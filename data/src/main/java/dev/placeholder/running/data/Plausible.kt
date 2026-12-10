package dev.placeholder.running.data

import dev.placeholder.running.core.gamification.GoalType
import dev.placeholder.running.core.gamification.WeeklyGoals
import dev.placeholder.running.data.db.ContractEntity
import dev.placeholder.running.data.db.GoalPauseEntity
import dev.placeholder.running.data.db.WeeklyGoalEntity
import java.time.LocalDate

/**
 * Rows the app itself can write. A damaged or hand-made backup can hold others, such as a date
 * that LocalDate cannot hold or a goal set millions of years ago, which would crash or hang
 * Statistics (S-01). Restore drops such rows; reading skips stored rows with impossible dates.
 */
internal object Plausible {
    private val FIRST_DAY = LocalDate.of(2000, 1, 1).toEpochDay()
    private val LAST_DAY = LocalDate.of(2100, 12, 31).toEpochDay()

    fun day(epochDay: Long) = epochDay in FIRST_DAY..LAST_DAY

    /**
     * Fixed limits for a goal's target. The app's own cap depends on the runner's history, so a
     * backup cannot be checked against it; these are above anything it could allow: one run a
     * day (it allows [WeeklyGoals.MAX_RUNS_PER_WEEK]), and 1,000 km a week.
     */
    private const val MAX_RUNS_TARGET = 7.0
    private const val MAX_KM_TARGET = 1_000.0

    fun goal(g: WeeklyGoalEntity): Boolean {
        val max = when (g.type) {
            GoalType.RUNS.name -> MAX_RUNS_TARGET
            GoalType.KM.name -> MAX_KM_TARGET
            else -> return false
        }
        return day(g.validFromEpochDay) && g.target > 0 && g.target <= max
    }

    /** At most [WeeklyGoals.MAX_PAUSE_WEEKS] whole weeks; ending one early only shortens it. */
    fun pause(p: GoalPauseEntity) =
        day(p.fromEpochDay) && day(p.toEpochDay) && p.toEpochDay >= p.fromEpochDay && p.toEpochDay - p.fromEpochDay < WeeklyGoals.MAX_PAUSE_WEEKS * 7L

    fun contract(c: ContractEntity) = day(c.weekStartEpochDay)
}
