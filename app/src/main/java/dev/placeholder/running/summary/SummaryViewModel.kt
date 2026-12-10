package dev.placeholder.running.summary

import dev.placeholder.running.core.signals.IntervalRecord
import dev.placeholder.running.core.signals.IntervalStats
import dev.placeholder.running.core.signals.Phase
import dev.placeholder.running.core.signals.PhaseStat
import dev.placeholder.running.data.intervalRecord
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.placeholder.running.core.analysis.PaceScale
import dev.placeholder.running.core.analysis.RunAnalysis
import dev.placeholder.running.core.coach.Feeling
import dev.placeholder.running.data.RunRepository
import dev.placeholder.running.data.GamificationRepository
import dev.placeholder.running.data.ExplorationRepository
import dev.placeholder.running.data.toFacts
import dev.placeholder.running.core.gamification.Badge
import dev.placeholder.running.core.stats.PersonalRecords
import dev.placeholder.running.core.stats.RecordType
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.ZoneId
import dev.placeholder.running.data.db.RunEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SummaryData(val analysis: RunAnalysis, val paceScale: PaceScale?, val intervals: IntervalSummary? = null)

/**
 * What this run achieved: records it took over from an earlier run (a first run only gets
 * badges, not a list of "records"), and the badges it earned.
 */
data class Achievements(
    val records: List<RecordType>,
    val badges: List<Badge>,
    /** Squares never claimed before this run; 0 with exploration off. */
    val newSquares: Int = 0,
    /** This run completed the week's kept mission. */
    val missionDone: Boolean = false,
) {
    val isEmpty: Boolean get() = records.isEmpty() && badges.isEmpty() && newSquares == 0 && !missionDone
}

/** The gamification side of the summary; [justFinished] = opened right after Stop. */
class SummaryGamification(
    val repository: GamificationRepository,
    val gamificationOn: Boolean,
    val cuesOn: Boolean,
    val justFinished: Boolean,
    /** Exploration; null when switched off. */
    val exploration: ExplorationRepository? = null,
    /** Plays the record chime (pattern 1). */
    val celebrate: () -> Unit,
)

/**
 * A walk-run session's result: rounds done and the distance of each phase.
 * Distance, not pace: a 1-minute phase's pace ("Run 11:23") read like a time and told the runner
 * nothing (outdoor test).
 */
data class IntervalSummary(val record: IntervalRecord, val phases: List<PhaseStat>) {
    private fun distance(phase: Phase) = phases.filter { it.phase == phase }.sumOf { it.distanceMeters }

    val runMeters: Double get() = distance(Phase.RUN)
    val walkMeters: Double get() = distance(Phase.WALK)
}

class SummaryViewModel(
    private val runId: Long,
    private val repository: RunRepository,
    private val gamification: SummaryGamification? = null,
    private val zone: ZoneId = ZoneId.systemDefault(),
) : ViewModel() {
    /** The run row; follows edits of title and note. Null once deleted. */
    val run: StateFlow<RunEntity?> = repository.observeRun(runId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val mutableData = MutableStateFlow<SummaryData?>(null)
    val data: StateFlow<SummaryData?> = mutableData.asStateFlow()

    private val mutableAchievements = MutableStateFlow<Achievements?>(null)
    val achievements: StateFlow<Achievements?> = mutableAchievements.asStateFlow()

    /** Arrows on the summary's figures: records, or up/down against the last 4 weeks. */
    private val mutableTrends = MutableStateFlow<Map<dev.placeholder.running.core.stats.Figure, dev.placeholder.running.core.stats.Trend>>(emptyMap())
    val trends: StateFlow<Map<dev.placeholder.running.core.stats.Figure, dev.placeholder.running.core.stats.Trend>> = mutableTrends.asStateFlow()

    private val mutableDeleted = MutableStateFlow(false)
    val deleted: StateFlow<Boolean> = mutableDeleted.asStateFlow()

    init {
        viewModelScope.launch {
            val stored = repository.getRun(runId)
            val points = repository.points(runId)
            val analysis = if (stored != null && stored.schemaVersion < RunEntity.SUMMARY_VERSION) {
                // Derived values missing or from an older algorithm (e.g. imported or seeded runs):
                // recompute and store them, so statistics and records can read them.
                repository.refreshDerived(runId)
            } else {
                withContext(Dispatchers.Default) { RunAnalysis.of(points) }
            }
            val intervals = stored?.intervalRecord?.let { record ->
                IntervalSummary(record, withContext(Dispatchers.Default) { IntervalStats.of(record, points) })
            }
            mutableData.value = SummaryData(analysis, PaceScale.of(analysis.pace.map { it.value }), intervals)
            // Not runCatching: leaving the screen must cancel, not show "no achievements" (code review, 2026-11-27).
            mutableAchievements.value = orNull { achievements() }
            mutableTrends.value = orNull { trends() } ?: emptyMap()
        }
    }

    private suspend fun achievements(): Achievements {
        val all = repository.observeFinishedRuns().first()
        val facts = all.map { it.toFacts() }
        val records = withContext(Dispatchers.Default) {
            val before = PersonalRecords.of(facts.filter { it.id != runId }, zone).map { it.type }.toSet()
            PersonalRecords.of(facts, zone).filter { it.runId == runId && it.type in before }.map { it.type }
        }
        val g = gamification
        val (newSquares, missionDone) = explorationOf(g?.exploration)
        if (g == null || !g.gamificationOn) return Achievements(records, emptyList(), newSquares, missionDone)
        // Right after Stop: store what this run earned (weeks and months are checked on every opening of Statistics too).
        val fresh = if (g.justFinished) g.repository.refreshBadges(all, LocalDate.now(zone), zone) else emptyList()
        val badges = (g.repository.awards.first().filter { it.runId == runId } + fresh.filter { it.runId == null })
            .map { it.badge }.distinct()
        val result = Achievements(records, badges, newSquares, missionDone)
        if (g.justFinished && g.cuesOn && (records.isNotEmpty() || fresh.isNotEmpty() || missionDone)) g.celebrate()
        return result
    }

    /** Statistics, not a game: shown with gamification off too. */
    private suspend fun trends(): Map<dev.placeholder.running.core.stats.Figure, dev.placeholder.running.core.stats.Trend> {
        // Fresh from the database: refreshDerived above may just have filled in this run's best efforts.
        val run = repository.getRun(runId)?.toFacts() ?: return emptyMap()
        val all = repository.observeFinishedRuns().first().map { it.toFacts() }
        return withContext(Dispatchers.Default) { dev.placeholder.running.core.stats.RunComparison.of(run, all) }
    }

    /** New squares of this run, and whether it did this week's kept mission (computed, never stored). */
    private suspend fun explorationOf(repo: ExplorationRepository?): Pair<Int, Boolean> {
        if (repo == null) return 0 to false
        val run = repository.getRun(runId) ?: return 0 to false
        val own = repo.squaresOf(runId)
        val before = repo.claimedBefore(run.startedAt)
        val week = dev.placeholder.running.core.stats.Stats.weekStart(java.time.Instant.ofEpochMilli(run.startedAt).atZone(zone).toLocalDate())
        val mission = repo.contract(week).first()?.chosen
        val done = mission != null && dev.placeholder.running.core.exploration.MissionTracker.isDone(mission, own, before)
        return own.count { it !in before } to done
    }

    fun saveEffortAndFeeling(effort: Int?, feeling: Feeling?) {
        viewModelScope.launch { repository.updateEffortAndFeeling(runId, effort, feeling) }
    }

    fun confirmQuality() {
        viewModelScope.launch { repository.confirmQuality(runId) }
    }

    fun saveTitleAndNote(title: String, note: String) {
        viewModelScope.launch { repository.updateTitleAndNote(runId, title, note) }
    }

    fun delete() {
        viewModelScope.launch {
            repository.deleteRun(runId)
            mutableDeleted.value = true
        }
    }
}

private suspend fun <T> orNull(block: suspend () -> T): T? = try {
    block()
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e
} catch (e: Exception) {
    android.util.Log.w("SummaryViewModel", "Could not load", e)
    null
}
