package dev.placeholder.running.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.placeholder.running.core.recording.RecordingConfig
import dev.placeholder.running.core.signals.Cue
import dev.placeholder.running.core.signals.IntervalOptions
import dev.placeholder.running.core.signals.IntervalPlan
import dev.placeholder.running.core.signals.ProgressInterval
import dev.placeholder.running.core.signals.SignalSettings
import dev.placeholder.running.tracking.signals.PlayerSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Everything on the Settings screen, plus the last walk-run plan. */
data class AppSettings(
    val sound: Boolean = true,
    val volume: Float = 1f,
    val vibration: Boolean = true,
    val progressSignal: Boolean = true,
    /** 0 = every km, otherwise every N minutes of moving time. */
    val progressEveryMinutes: Int = 0,
    /** Run started, pause, going on, auto-pause: off by default (fewer sounds). */
    val pauseSignals: Boolean = false,
    /** Off by default: unreliable when walking slowly. */
    val autoPause: Boolean = false,
    /** Custom map style URL; null = OpenFreeMap (light or dark with the system theme). */
    val mapStyleUrl: String? = null,
    val lastIntervals: IntervalOptions = IntervalOptions(IntervalPlan.DEFAULT),
    /** Weekly goal, streak and badges (every game feature can be switched off). Records stay. */
    val gamification: Boolean = true,
    /** Game cues during a run, e.g. the record chime. */
    val gameCues: Boolean = true,
    /** The coach's Insights card (the app works fully without it); today's budget on "Plan my run" is safety and stays. */
    val coach: Boolean = true,
    /** Exploration squares, monthly square goal and weekly contract; no downloads either way. */
    val exploration: Boolean = true,
    /** The paired heart-rate strap or watch; null = none. */
    val heartRateAddress: String? = null,
    val heartRateName: String? = null,
    /** Debug builds only: a simulated strap for the emulator. */
    val simulatedHeartRate: Boolean = false,
    /** For the zones; the user sets it, the app never guesses from age. */
    val maxHeartRate: Int = dev.placeholder.running.core.heartrate.HeartRateZones.DEFAULT_MAX_HR,
    /** Zone beep: 0 = off (default), otherwise beep above this zone (3 or 4). */
    val heartRateAlertZone: Int = 0,
    /** Steps and cadence from the phone's step counter; needs ACTIVITY_RECOGNITION on Android 10+. */
    val countSteps: Boolean = true,
    /** Debug builds only: a simulated step sensor for the emulator. */
    val simulatedSteps: Boolean = false,
) {
    val player: PlayerSettings get() = PlayerSettings(sound, volume, vibration)

    val signals: SignalSettings
        get() = SignalSettings(
            enabled = Cue.entries.filterTo(mutableSetOf()) { cue ->
                when (cue) {
                    Cue.KM, Cue.FIVE_KM -> progressSignal
                    Cue.RUN_STARTED, Cue.PAUSED, Cue.RESUMED, Cue.AUTO_PAUSED, Cue.AUTO_RESUMED -> pauseSignals
                    else -> true
                }
            },
            progress = if (progressEveryMinutes > 0) ProgressInterval.Time(progressEveryMinutes) else ProgressInterval.Distance(1_000.0),
            heartRateLimitBpm = heartRateAlertZone.takeIf { it > 0 }?.let { dev.placeholder.running.core.heartrate.HeartRateAlert.limitAboveZone(it, maxHeartRate) },
        )

    val recordingConfig: RecordingConfig get() = RecordingConfig(autoPauseEnabled = autoPause)
}

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/**
 * Settings in Preferences DataStore. One instance per process (DataStore rule: never two for the
 * same file), held by AppContainer. [settings] is loaded at app start, so the tracking service can
 * read the current value synchronously.
 */
class SettingsRepository(context: Context, scope: CoroutineScope) {
    private val store = context.applicationContext.settingsStore

    val settings: StateFlow<AppSettings> = store.data.map(::read).stateIn(scope, SharingStarted.Eagerly, AppSettings())

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        store.edit { prefs -> write(prefs, transform(read(prefs))) }
    }

    private fun read(p: Preferences): AppSettings {
        val d = AppSettings()
        val plan = runCatching {
            IntervalPlan(
                p[WALK] ?: d.lastIntervals.plan.walkSec,
                p[RUN] ?: d.lastIntervals.plan.runSec,
                p[ROUNDS] ?: d.lastIntervals.plan.rounds,
                p[COOL_DOWN] ?: 0,
            )
        }.getOrDefault(IntervalPlan.DEFAULT)
        return AppSettings(
            sound = p[SOUND] ?: d.sound,
            volume = (p[VOLUME] ?: d.volume).coerceIn(0f, 1f),
            vibration = p[VIBRATION] ?: d.vibration,
            progressSignal = p[PROGRESS] ?: d.progressSignal,
            progressEveryMinutes = (p[PROGRESS_MINUTES] ?: 0).coerceAtLeast(0),
            pauseSignals = p[PAUSE_SIGNALS] ?: d.pauseSignals,
            autoPause = p[AUTO_PAUSE] ?: d.autoPause,
            mapStyleUrl = p[MAP_STYLE]?.takeIf { it.isNotBlank() },
            lastIntervals = IntervalOptions(plan, p[HOLD] ?: false),
            gamification = p[GAMIFICATION] ?: d.gamification,
            gameCues = p[GAME_CUES] ?: d.gameCues,
            coach = p[COACH] ?: d.coach,
            exploration = p[EXPLORATION] ?: d.exploration,
            heartRateAddress = p[HR_ADDRESS]?.takeIf { it.isNotBlank() },
            heartRateName = p[HR_NAME]?.takeIf { it.isNotBlank() },
            simulatedHeartRate = p[HR_SIMULATED] ?: false,
            maxHeartRate = (p[MAX_HR] ?: d.maxHeartRate).coerceIn(120, 230),
            heartRateAlertZone = (p[HR_ALERT_ZONE] ?: 0).takeIf { it in setOf(0, 3, 4) } ?: 0,
            countSteps = p[COUNT_STEPS] ?: d.countSteps,
            simulatedSteps = p[STEPS_SIMULATED] ?: false,
        )
    }

    private fun write(p: androidx.datastore.preferences.core.MutablePreferences, s: AppSettings) {
        p[SOUND] = s.sound
        p[VOLUME] = s.volume
        p[VIBRATION] = s.vibration
        p[PROGRESS] = s.progressSignal
        p[PROGRESS_MINUTES] = s.progressEveryMinutes
        p[PAUSE_SIGNALS] = s.pauseSignals
        p[AUTO_PAUSE] = s.autoPause
        if (s.mapStyleUrl.isNullOrBlank()) p.remove(MAP_STYLE) else p[MAP_STYLE] = s.mapStyleUrl.trim()
        p[WALK] = s.lastIntervals.plan.walkSec
        p[RUN] = s.lastIntervals.plan.runSec
        p[ROUNDS] = s.lastIntervals.plan.rounds
        p[COOL_DOWN] = s.lastIntervals.plan.coolDownSec
        p[HOLD] = s.lastIntervals.holdWhileStopped
        p.remove(SOON) // the 5 s warning beep was removed
        p[GAMIFICATION] = s.gamification
        p[GAME_CUES] = s.gameCues
        p[COACH] = s.coach
        p[EXPLORATION] = s.exploration
        if (s.heartRateAddress == null) p.remove(HR_ADDRESS) else p[HR_ADDRESS] = s.heartRateAddress
        if (s.heartRateName == null) p.remove(HR_NAME) else p[HR_NAME] = s.heartRateName
        p[HR_SIMULATED] = s.simulatedHeartRate
        p[MAX_HR] = s.maxHeartRate
        p[HR_ALERT_ZONE] = s.heartRateAlertZone
        p[COUNT_STEPS] = s.countSteps
        p[STEPS_SIMULATED] = s.simulatedSteps
    }

    private companion object {
        val SOUND = booleanPreferencesKey("sound")
        val VOLUME = floatPreferencesKey("volume")
        val VIBRATION = booleanPreferencesKey("vibration")
        val PROGRESS = booleanPreferencesKey("progress_signal")
        val PROGRESS_MINUTES = intPreferencesKey("progress_every_minutes")
        // New key: the old one ("pause_signals") was saved as on with every settings change.
        val PAUSE_SIGNALS = booleanPreferencesKey("start_pause_signals")
        val AUTO_PAUSE = booleanPreferencesKey("auto_pause")
        val MAP_STYLE = stringPreferencesKey("map_style_url")
        val WALK = intPreferencesKey("interval_walk_sec")
        val RUN = intPreferencesKey("interval_run_sec")
        val ROUNDS = intPreferencesKey("interval_rounds")
        val COOL_DOWN = intPreferencesKey("interval_cool_down_sec")
        val HOLD = booleanPreferencesKey("interval_hold_while_stopped")
        /** No longer used; removed from the store on the next settings write. */
        val SOON = booleanPreferencesKey("interval_soon_warning")
        val GAMIFICATION = booleanPreferencesKey("gamification")
        val GAME_CUES = booleanPreferencesKey("game_cues")
        val COACH = booleanPreferencesKey("coach")
        val EXPLORATION = booleanPreferencesKey("exploration")
        val HR_ADDRESS = stringPreferencesKey("heart_rate_address")
        val HR_NAME = stringPreferencesKey("heart_rate_name")
        val HR_SIMULATED = booleanPreferencesKey("heart_rate_simulated")
        val MAX_HR = intPreferencesKey("max_heart_rate")
        val HR_ALERT_ZONE = intPreferencesKey("heart_rate_alert_zone")
        val COUNT_STEPS = booleanPreferencesKey("count_steps")
        val STEPS_SIMULATED = booleanPreferencesKey("steps_simulated")
    }
}
