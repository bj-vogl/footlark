package dev.placeholder.running.exploration

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.placeholder.running.core.analysis.LatLon
import dev.placeholder.running.core.exploration.ContractDraw
import dev.placeholder.running.core.exploration.Exploration
import dev.placeholder.running.core.exploration.ExplorationStats
import dev.placeholder.running.core.exploration.Mission
import dev.placeholder.running.core.exploration.Square
import dev.placeholder.running.core.stats.Stats
import dev.placeholder.running.data.ExplorationRepository
import dev.placeholder.running.data.RunRepository
import dev.placeholder.running.data.WeeklyContract
import dev.placeholder.running.settings.AppSettings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Everything exploration shows; null in the view model when switched off. */
data class ExplorationUi(
    val stats: ExplorationStats,
    val squares: List<Square>,
    val monthNew: Int,
    val monthGoal: Int?,
    /** This week's contract; null with no runs yet, or on a day with no budget (rest, symptoms). */
    val contract: WeeklyContract?,
    val contractDone: Boolean,
    /** Round trip in km for each offer with target squares (null for "claim N new squares"). */
    val offerKm: List<Double?>,
) {
    /** Target squares of the kept mission while it is open, for the map. */
    val targets: List<Square>
        get() = (contract?.chosen as? Mission.ReachSquares)?.squares?.takeIf { !contractDone }.orEmpty()

    /** "Play this week's contract" is possible: a mission is kept and not done yet. */
    val canPlay: Boolean get() = contract?.chosen != null && !contractDone
}

@OptIn(ExperimentalCoroutinesApi::class)
class ExplorationViewModel(
    private val repository: ExplorationRepository,
    private val runs: RunRepository,
    settings: Flow<AppSettings>,
    /** Today's SafetyGuard budget in km; null = too little data, 0 = rest or symptoms. */
    private val budgetKm: suspend () -> Double?,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val today: () -> LocalDate = { LocalDate.now(zone) },
) : ViewModel() {
    private val budget = MutableStateFlow<Double?>(null)
    private val week = Stats.weekStart(today())
    private val month = YearMonth.from(today())

    val state: StateFlow<ExplorationUi?> = settings.flatMapLatest { s ->
        if (!s.exploration) flowOf(null) else combine(repository.claims, repository.goal(month), repository.contract(week), budget) { claims, goal, contract, b ->
            Inputs(claims, goal, contract, b)
        }.mapLatest { i ->
            val visibleContract = i.contract?.takeIf { i.budget != 0.0 }
            ExplorationUi(
                stats = Exploration.stats(i.claims, month, zone),
                squares = i.claims.map { it.square },
                monthNew = Exploration.newInMonth(i.claims, month, zone),
                monthGoal = i.goal,
                contract = visibleContract,
                contractDone = visibleContract?.let { repository.isDone(it, zone) } ?: false,
                offerKm = visibleContract?.offers.orEmpty().map { m ->
                    (m as? Mission.ReachSquares)?.let { ContractDraw.tourMeters(visibleContract!!.start, it.squares) / 1000 }
                },
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private data class Inputs(val claims: List<dev.placeholder.running.core.exploration.Claim>, val goal: Int?, val contract: WeeklyContract?, val budget: Double?)

    /** On opening a screen: today's budget, and this week's offer if there is none yet. */
    fun refresh() {
        viewModelScope.launch {
            val b = budgetKm()
            budget.value = b
            if (b == 0.0) return@launch
            repository.offerFor(today(), latestStart(), b)
        }
    }

    fun keep(index: Int) {
        viewModelScope.launch { repository.choose(week, index) }
    }

    fun redraw() {
        viewModelScope.launch { repository.redraw(week, budget.value) }
    }

    fun setMonthGoal(target: Int) {
        viewModelScope.launch { repository.setGoal(month, target) }
    }

    /** Where the latest run started: the contract is drawn around the usual start, no GPS needed. */
    private suspend fun latestStart(): LatLon? {
        val latest = runs.observeFinishedRuns().first().maxByOrNull { it.startedAt } ?: return null
        return runs.points(latest.id).minByOrNull { it.seq }?.let { LatLon(it.fix.latitude, it.fix.longitude) }
    }
}
