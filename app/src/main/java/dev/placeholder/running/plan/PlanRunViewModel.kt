package dev.placeholder.running.plan

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.placeholder.running.coach.CoachData
import dev.placeholder.running.core.coach.FactEngine
import dev.placeholder.running.core.coach.SafetyGuard
import dev.placeholder.running.core.coach.TodayBudget
import dev.placeholder.running.core.signals.IntervalOptions
import dev.placeholder.running.data.RunRepository
import dev.placeholder.running.data.GamificationRepository
import dev.placeholder.running.data.toFacts
import dev.placeholder.running.core.gamification.WeekResult
import dev.placeholder.running.core.gamification.WeeklyGoals
import dev.placeholder.running.core.stats.Stats
import dev.placeholder.running.settings.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

/** What "Plan my run" shows above the choices. */
data class PlanFacts(
    val budget: TodayBudget,
    val runsThisWeek: Int,
    /** Recent average pace, for estimating a plan's distance; null without recent runs. */
    val paceSecPerKm: Double?,
    /** Symptoms reported and not cleared: only "Just run", with the stop message (§5.6). */
    val symptoms: Boolean,
    /** This week against the weekly goal (§3 "weekly goal status"); null without a goal or with gamification off. */
    val goalWeek: WeekResult? = null,
)

class PlanRunViewModel(
    private val repository: RunRepository,
    private val settings: SettingsRepository,
    private val clearedAt: () -> Long?,
    private val gamification: GamificationRepository? = null,
) : ViewModel() {
    private val mutableFacts = MutableStateFlow<PlanFacts?>(null)
    val facts: StateFlow<PlanFacts?> = mutableFacts.asStateFlow()

    /** The last plan, so the screen opens with it. */
    val lastIntervals: IntervalOptions get() = settings.settings.value.lastIntervals

    /**
     * Recomputed every time the screen opens: the view model lives
     * as long as the activity, so computing once kept an old "symptom" after the run's feeling was
     * changed to "Good". Medical clearance is a preference, not a database row, so the screen asks
     * again on opening instead of observing the database.
     */
    fun refresh() {
        viewModelScope.launch {
            val zone = ZoneId.systemDefault()
            val runs = repository.observeFinishedRuns().first()
            val summary = CoachData.summary(repository, runs, clearedAt(), zone, withSplits = false)
            val f = FactEngine.compute(summary, LocalDate.now(zone), zone)
            val today = LocalDate.now(zone)
            val goalWeek = gamification?.takeIf { settings.settings.value.gamification }?.let { g ->
                val goals = g.goals.first()
                WeeklyGoals.week(Stats.weekStart(today), runs.map { it.toFacts() }, goals, g.pauses.first(), zone).takeIf { it.goal != null }
            }
            mutableFacts.value = PlanFacts(SafetyGuard.todayBudget(f), f.runsThisWeek, f.recentPaceSecPerKm, f.symptomActive, goalWeek)
        }
    }

    fun remember(options: IntervalOptions) {
        viewModelScope.launch { settings.update { it.copy(lastIntervals = options) } }
    }
}
