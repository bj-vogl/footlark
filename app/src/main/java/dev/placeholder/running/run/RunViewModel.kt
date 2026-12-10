package dev.placeholder.running.run

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.placeholder.running.core.location.Clock
import dev.placeholder.running.core.recording.RecordingConfig
import dev.placeholder.running.core.recording.RecordingEngine
import dev.placeholder.running.data.RunRepository
import dev.placeholder.running.tracking.service.LiveTrack
import dev.placeholder.running.tracking.service.Tracking
import dev.placeholder.running.tracking.service.TrackingState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import dev.placeholder.running.data.db.effectiveQuality
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** "This week" and the last run, for the start panel. */
data class StartSummary(val weekRuns: Int, val weekMeters: Double, val lastRunId: Long?, val lastRunStartedAt: Long?, val lastRunMeters: Double) {
    companion object {
        val Empty = StartSummary(0, 0.0, null, null, 0.0)

        /** Week from Monday, local time; runs flagged as suspect count nowhere, like on the statistics screen. */
        fun of(runs: List<dev.placeholder.running.data.db.RunEntity>, today: java.time.LocalDate, zone: java.time.ZoneId): StartSummary {
            val counted = runs.filter { it.status == "FINISHED" && it.effectiveQuality == "OK" }
            val weekStart = today.with(java.time.DayOfWeek.MONDAY).atStartOfDay(zone).toInstant().toEpochMilli()
            val week = counted.filter { it.startedAt >= weekStart }
            val last = runs.filter { it.status == "FINISHED" }.maxByOrNull { it.startedAt }
            return StartSummary(week.size, week.sumOf { it.distanceM }, last?.id, last?.startedAt, last?.distanceM ?: 0.0)
        }
    }
}

/** An unfinished run offered for recovery. */
data class RecoverableRun(val runId: Long, val startedAtMillis: Long, val distanceMeters: Double)

class RunViewModel(
    private val repository: RunRepository,
    private val clock: Clock,
    private val config: RecordingConfig,
) : ViewModel() {
    val tracking: StateFlow<TrackingState> = Tracking.state

    /** The current run's points, for the live line on the map. */
    val liveTrack: StateFlow<LiveTrack> = Tracking.liveTrack

    /** For the start panel; recomputed whenever a run is saved, edited or deleted. */
    val startSummary: StateFlow<StartSummary> = repository.observeFinishedRuns()
        .map { StartSummary.of(it, java.time.LocalDate.now(), java.time.ZoneId.systemDefault()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StartSummary.Empty)

    private val mutableRecoverable = MutableStateFlow<RecoverableRun?>(null)
    val recoverable: StateFlow<RecoverableRun?> = mutableRecoverable.asStateFlow()

    /** Looks for a run the service could not finish. Only when no service is recording. The job lets tests wait for the answer. */
    fun checkForUnfinishedRun(): Job? {
        if (Tracking.state.value !is TrackingState.Idle) return null
        return viewModelScope.launch {
            val unfinished = repository.findUnfinishedRun() ?: return@launch
            if (Tracking.state.value !is TrackingState.Idle) return@launch
            val distance = RecordingEngine(clock, config, unfinished.restored).snapshot().distanceMeters
            mutableRecoverable.value = RecoverableRun(unfinished.run.id, unfinished.run.startedAt, distance)
        }
    }

    /** The service continues the run itself; this only hides the dialog. */
    fun onContinueChosen() {
        mutableRecoverable.value = null
    }

    /** Saves the unfinished run as it is, ending at its last stored point. */
    fun saveUnfinished() {
        val run = mutableRecoverable.value ?: return
        mutableRecoverable.value = null
        viewModelScope.launch {
            val unfinished = repository.findUnfinishedRun() ?: return@launch
            if (unfinished.run.id != run.runId) return@launch
            val lastPointTime = unfinished.restored.points.maxOfOrNull { it.fix.timeMillis } ?: unfinished.run.updatedAt
            val endClock = Clock { maxOf(lastPointTime, unfinished.run.startedAt) }
            val snapshot = RecordingEngine(endClock, config, unfinished.restored).finish()
            repository.finishRun(run.runId, emptyList(), snapshot, endClock.nowMillis())
        }
    }

    fun discardUnfinished() {
        val run = mutableRecoverable.value ?: return
        mutableRecoverable.value = null
        viewModelScope.launch { repository.deleteRun(run.runId) }
    }

    fun acknowledgeFinished() = Tracking.acknowledgeFinished()
}
