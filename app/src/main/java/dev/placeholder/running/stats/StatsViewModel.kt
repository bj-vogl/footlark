package dev.placeholder.running.stats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.placeholder.running.coach.CoachData
import dev.placeholder.running.core.coach.CoachFacts
import dev.placeholder.running.core.coach.FactEngine
import dev.placeholder.running.core.coach.Feeling
import dev.placeholder.running.core.gamification.CappedGoal
import dev.placeholder.running.core.gamification.GoalPause
import dev.placeholder.running.core.gamification.GoalType
import dev.placeholder.running.core.gamification.PlanModes
import dev.placeholder.running.core.gamification.StreakStatus
import dev.placeholder.running.core.gamification.WeeklyGoal
import dev.placeholder.running.core.gamification.WeeklyGoals
import dev.placeholder.running.core.insight.InsightRequest
import dev.placeholder.running.core.insight.RuleNarrator
import dev.placeholder.running.core.stats.PeriodTotals
import dev.placeholder.running.core.stats.PersonalRecord
import dev.placeholder.running.core.stats.PersonalRecords
import dev.placeholder.running.core.stats.Stats
import dev.placeholder.running.core.stats.Totals
import dev.placeholder.running.data.Award
import dev.placeholder.running.data.GamificationRepository
import dev.placeholder.running.data.RunRepository
import dev.placeholder.running.data.db.RunEntity
import dev.placeholder.running.data.toFacts
import dev.placeholder.running.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

/** Small flags the statistics screen keeps across restarts (AppPrefs); an interface so tests need no Android. */
interface StatsPrefs {
    /** When the user confirmed medical clearance after reported symptoms (they pause coaching until then); null = never. */
    var medicalClearanceAtMillis: Long?

    /** The coach's first-run disclaimer was acknowledged (it shows once; About always shows it). */
    var coachDisclaimerSeen: Boolean

    /** Texts of dismissed tips; a tip with new numbers is a new text and shows again. */
    var dismissedInsights: Set<String>

    /** Keys of folded-up, opened and hidden sections ([StatsSection.key]). */
    var collapsedSections: Set<String>
    var expandedSections: Set<String>
    var hiddenSections: Set<String>
}

/** One coach tip with the facts behind it, for "Why?". */
data class InsightUi(val text: String, val why: List<Pair<String, Double?>>)

/** Weekly goal card: the goal, this week and the streak. [canSetGoal] is false while symptoms are open. */
data class GoalUi(
    val goal: WeeklyGoal?,
    val streak: StreakStatus?,
    val canSetGoal: Boolean,
    /** The coach's facts, to cap a new goal (WeeklyGoals.cap). */
    val facts: CoachFacts?,
    val pauses: List<GoalPause>,
)

data class StatsState(
    val thisWeek: Totals = Totals.EMPTY,
    val thisMonth: Totals = Totals.EMPTY,
    val thisYear: Totals = Totals.EMPTY,
    val allTime: Totals = Totals.EMPTY,
    val weekly: List<PeriodTotals> = emptyList(),
    val monthly: List<PeriodTotals> = emptyList(),
    val records: List<PersonalRecord> = emptyList(),
    val runs: List<RunEntity> = emptyList(),
    /** Symptoms reported after the last medical clearance: coaching paused. */
    val coachPaused: Boolean = false,
    /** Null when gamification is switched off. */
    val goal: GoalUi? = null,
    /** Null when gamification is switched off. */
    val awards: List<Award>? = null,
    /** Null when the coach is switched off or paused. */
    val insights: List<InsightUi>? = null,
    val showDisclaimer: Boolean = false,
)

private data class Inputs(
    val runs: List<RunEntity>,
    val clearedAt: Long?,
    val settings: AppSettings,
    val goals: List<WeeklyGoal>,
    val pauses: List<GoalPause>,
    val awards: List<Award>,
    val prefsVersion: Int,
)

/** Everything recomputes from the runs (and goals, pauses, badges, settings) whenever one changes. */
@OptIn(ExperimentalCoroutinesApi::class)
class StatsViewModel(
    private val repository: RunRepository,
    private val gamification: GamificationRepository,
    settings: Flow<AppSettings>,
    private val prefs: StatsPrefs,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val today: () -> LocalDate = { LocalDate.now(zone) },
    private val now: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {
    private val clearedAt = MutableStateFlow(prefs.medicalClearanceAtMillis)

    /** Bumped when a pref changes (disclaimer, dismissed tips), so the state recomputes. */
    private val prefsVersion = MutableStateFlow(0)

    private val inputs: Flow<Inputs> = combine(
        combine(repository.observeFinishedRuns(), clearedAt, settings) { r, c, s -> Triple(r, c, s) },
        combine(gamification.goals, gamification.pauses, gamification.awards) { g, p, a -> Triple(g, p, a) },
        prefsVersion,
    ) { (runs, cleared, s), (goals, pauses, awards), v -> Inputs(runs, cleared, s, goals, pauses, awards, v) }

    // Off the main thread (R-02): with a long history this takes a while, and the recording loop
    // runs on Main too.
    val state: StateFlow<StatsState> = inputs.mapLatest(::compute).flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StatsState())

    private suspend fun compute(i: Inputs): StatsState {
        val facts = i.runs.map { it.toFacts() }
        val day = today()
        val weekStart = Stats.weekStart(day)
        val coachPaused = i.runs.any { r ->
            (r.feeling == Feeling.PAIN.name || r.feeling == Feeling.UNWELL.name) && r.startedAt > (i.clearedAt ?: Long.MIN_VALUE)
        }
        val needCoachFacts = i.settings.gamification || i.settings.coach
        val summary = if (needCoachFacts) CoachData.summary(repository, i.runs, i.clearedAt, zone, withSplits = false) else null
        val coachFacts = summary?.let { FactEngine.compute(it, day, zone) }

        val goal = if (!i.settings.gamification) null else {
            // Weeks and months that just ended can earn badges without a new run.
            gamification.refreshBadges(i.runs, day, zone)
            GoalUi(
                goal = WeeklyGoals.goalFor(weekStart, i.goals),
                streak = if (i.goals.isEmpty()) null else WeeklyGoals.streak(facts, i.goals, i.pauses, day, zone),
                canSetGoal = PlanModes.canSetGoal(coachPaused),
                facts = coachFacts,
                pauses = i.pauses,
            )
        }
        val insights = if (!i.settings.coach || coachPaused || summary == null) null else {
            val result = RuleNarrator().insights(InsightRequest.ProgressCheck(day), summary, zone)
            val dismissed = prefs.dismissedInsights
            result.insights.filter { it.text !in dismissed }.map { insight ->
                InsightUi(insight.text, result.decision.reasons.map { name -> name to (result.decision.facts[name] ?: result.decision.facts[name + "Percent"]) })
            }
        }
        return StatsState(
            thisWeek = Totals.of(Stats.inRange(facts, weekStart, weekStart.plusWeeks(1), zone)),
            thisMonth = Totals.of(Stats.inRange(facts, day.withDayOfMonth(1), day.withDayOfMonth(1).plusMonths(1), zone)),
            thisYear = Totals.of(Stats.inRange(facts, day.withDayOfYear(1), day.withDayOfYear(1).plusYears(1), zone)),
            allTime = Totals.of(facts),
            weekly = Stats.weekly(facts, day, zone),
            monthly = Stats.monthly(facts, day, zone),
            // Suspect runs never set records (a GPS glitch must not set a fake record): PersonalRecords skips them.
            records = PersonalRecords.of(facts, zone),
            runs = i.runs,
            coachPaused = coachPaused,
            goal = goal,
            awards = if (i.settings.gamification) i.awards else null,
            insights = insights,
            showDisclaimer = insights != null && !prefs.coachDisclaimerSeen,
        )
    }

    /** "A doctor has cleared me": coaching resumes for runs after this moment. */
    fun confirmMedicalClearance() {
        val t = now()
        prefs.medicalClearanceAtMillis = t
        clearedAt.value = t
    }

    /** Sets the goal from this week; [capped] comes from [WeeklyGoals.cap] (the screen shows why). */
    fun setGoal(type: GoalType, capped: CappedGoal) {
        viewModelScope.launch { gamification.setGoal(type, capped.target, today()) }
    }

    fun startPause(weeks: Int) {
        viewModelScope.launch { gamification.startPause(weeks.coerceIn(WeeklyGoals.MIN_PAUSE_WEEKS, WeeklyGoals.MAX_PAUSE_WEEKS), today()) }
    }

    fun endPause() {
        viewModelScope.launch { gamification.endPause(today()) }
    }

    fun dismissInsight(text: String) {
        prefs.dismissedInsights = prefs.dismissedInsights + text
        prefsVersion.value++
    }

    fun acknowledgeDisclaimer() {
        prefs.coachDisclaimerSeen = true
        prefsVersion.value++
    }

    /** Folded-up and hidden sections; separate from [state] so a tap needs no recomputation. */
    private val _sections = MutableStateFlow(SectionPrefs(prefs.collapsedSections, prefs.hiddenSections, prefs.expandedSections))
    val sections: StateFlow<SectionPrefs> = _sections

    fun toggleSection(section: StatsSection) = saveSections(_sections.value.toggleCollapsed(section))

    fun setSectionHidden(section: StatsSection, hidden: Boolean) = saveSections(_sections.value.setHidden(section, hidden))

    private fun saveSections(p: SectionPrefs) {
        _sections.value = p
        prefs.collapsedSections = p.collapsed
        prefs.expandedSections = p.expanded
        prefs.hiddenSections = p.hidden
    }
}
