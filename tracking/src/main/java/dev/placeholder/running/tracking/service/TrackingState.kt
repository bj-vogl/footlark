package dev.placeholder.running.tracking.service

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import dev.placeholder.running.core.location.Clock
import dev.placeholder.running.core.location.LocationSource
import dev.placeholder.running.core.recording.RecordingConfig
import dev.placeholder.running.core.exploration.Mission
import dev.placeholder.running.core.exploration.Square
import dev.placeholder.running.core.gamification.RecordTargets
import dev.placeholder.running.core.heartrate.HeartRateSource
import dev.placeholder.running.core.recording.RecordingSnapshot
import dev.placeholder.running.core.recording.TrackPoint
import dev.placeholder.running.core.signals.IntervalOptions
import dev.placeholder.running.core.signals.IntervalStatus
import dev.placeholder.running.core.signals.SignalPlayer
import dev.placeholder.running.core.signals.SignalSettings
import dev.placeholder.running.data.RunRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the tracking service is doing; the live screen and the notification read this. */
sealed interface TrackingState {
    /** No service running. */
    data object Idle : TrackingState

    /** A run is being recorded or is paused. [runId] is null for the first moment, until the row exists. */
    data class Active(val runId: Long?, val snapshot: RecordingSnapshot, val interval: IntervalStatus? = null) : TrackingState

    /** The run was stopped and saved; the app shows a short summary, then calls [Tracking.acknowledgeFinished]. */
    data class Finished(val runId: Long, val snapshot: RecordingSnapshot) : TrackingState
}

/**
 * The points kept so far in the current run, for the live line on the map.
 * A plain class: every change is a new instance, so StateFlow never compares the whole list.
 */
class LiveTrack(val points: List<TrackPoint>) {
    companion object {
        val EMPTY = LiveTrack(emptyList())
    }
}

/** What the service needs from the app (plain constructor injection, see AppContainer in :app). */
interface TrackingGraph {
    val locationSource: LocationSource
    val runRepository: RunRepository
    val clock: Clock
    val recordingConfig: RecordingConfig

    /** Plays beeps and vibration; silent by default (tests). */
    val signalPlayer: SignalPlayer get() = SignalPlayer.None

    /** Which cues play and how often; read when a run starts. */
    val signalSettings: SignalSettings get() = SignalSettings()

    /**
     * The records this run can beat live, read when it starts; [RecordTargets.NONE] when the
     * record chime is off. [walkRun]: walk-run sessions only count distance.
     */
    suspend fun recordTargets(walkRun: Boolean): RecordTargets = RecordTargets.NONE

    /** The paired strap or watch; [HeartRateSource.None] when none is paired. Read when a run starts. */
    val heartRateSource: HeartRateSource get() = HeartRateSource.None

    /**
     * A heart-rate device is paired and Bluetooth may be used: the service then also runs as type
     * connectedDevice (Android 14+), whose prerequisite is that permission.
     */
    val usesHeartRateDevice: Boolean get() = false

    /** The phone's step counter; [StepSource.None] when switched off or not allowed. Read when a run starts. */
    val stepSource: dev.placeholder.running.core.steps.StepSource get() = dev.placeholder.running.core.steps.StepSource.None

    /** This week's kept mission for a run started with "play the contract"; null = none. */
    suspend fun activeMission(): ActiveMission? = null
}

/** A mission to follow during the run, with what it needs. */
data class ActiveMission(
    val mission: Mission,
    /** Squares claimed before this run, for [Mission.NewSquares]. */
    val claimedBefore: Set<Square>,
    /** Today's budget in metres for the head-home warning; null = no warning. */
    val budgetMeters: Double?,
    /** Whether game cues may play (Settings); the warning plays regardless, safety beats the game. */
    val cues: Boolean,
)

/** Implemented by the Application, so the service can find its dependencies. */
interface TrackingGraphProvider {
    val trackingGraph: TrackingGraph
}

/** Entry point for the app: commands to the service and its state. */
object Tracking {
    private val mutableState = MutableStateFlow<TrackingState>(TrackingState.Idle)
    val state: StateFlow<TrackingState> = mutableState.asStateFlow()

    internal fun publish(state: TrackingState) {
        mutableState.value = state
    }

    private val mutableTrack = MutableStateFlow(LiveTrack.EMPTY)

    /** The current run's points; empty when no run is recorded. */
    val liveTrack: StateFlow<LiveTrack> = mutableTrack.asStateFlow()

    internal fun publishTrack(track: LiveTrack) {
        mutableTrack.value = track
    }

    /**
     * Starts a new run. Must be called while the app is visible: a location foreground service
     * cannot be started from the background without ACCESS_BACKGROUND_LOCATION, which this app
     * never requests.
     */
    fun start(context: Context, intervals: IntervalOptions? = null, playContract: Boolean = false) {
        val intent = TrackingService.intent(context, TrackingService.ACTION_START)
        if (intervals != null) TrackingService.putIntervals(intent, intervals)
        if (playContract) intent.putExtra(TrackingService.EXTRA_CONTRACT, true)
        ContextCompat.startForegroundService(context, intent)
    }

    /** Continues the unfinished run found after the process died; it comes back paused. */
    fun recover(context: Context) = startForegroundService(context, TrackingService.ACTION_RECOVER)

    fun pause(context: Context) = send(context, TrackingService.ACTION_PAUSE)
    fun resume(context: Context) = send(context, TrackingService.ACTION_RESUME)
    fun stop(context: Context) = send(context, TrackingService.ACTION_STOP)

    /** Ends the run without keeping it. */
    fun discard(context: Context) = send(context, TrackingService.ACTION_DISCARD)

    /** The summary was shown; back to idle. */
    fun acknowledgeFinished() {
        if (mutableState.value is TrackingState.Finished) mutableState.value = TrackingState.Idle
    }

    private fun startForegroundService(context: Context, action: String) {
        ContextCompat.startForegroundService(context, TrackingService.intent(context, action))
    }

    private fun send(context: Context, action: String) {
        if (mutableState.value !is TrackingState.Active) return
        context.startService(TrackingService.intent(context, action))
    }

    internal fun intentFor(context: Context, action: String): Intent = TrackingService.intent(context, action)
}
