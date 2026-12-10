package dev.placeholder.running

import android.app.Application
import android.content.Context
import androidx.core.content.edit
import dev.placeholder.running.core.location.Clock
import android.os.SystemClock
import dev.placeholder.running.core.recording.RecordingConfig
import dev.placeholder.running.core.signals.SignalPlayer
import dev.placeholder.running.core.signals.SignalSettings
import dev.placeholder.running.settings.SettingsRepository
import dev.placeholder.running.tracking.signals.AndroidSignalPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import dev.placeholder.running.data.RunRepository
import dev.placeholder.running.data.GamificationRepository
import dev.placeholder.running.core.heartrate.FakeHeartRateSource
import dev.placeholder.running.core.heartrate.HeartRateSource
import dev.placeholder.running.tracking.heartrate.BleHeartRateSource
import dev.placeholder.running.tracking.heartrate.canConnectBluetooth
import dev.placeholder.running.data.ExplorationRepository
import dev.placeholder.running.coach.CoachData
import dev.placeholder.running.core.coach.FactEngine
import dev.placeholder.running.core.coach.SafetyGuard
import dev.placeholder.running.core.exploration.ContractDraw
import dev.placeholder.running.core.stats.Stats
import dev.placeholder.running.tracking.service.ActiveMission
import java.time.LocalDate
import java.time.ZoneId
import dev.placeholder.running.data.toFacts
import dev.placeholder.running.core.gamification.RecordTargets
import dev.placeholder.running.core.stats.PersonalRecords
import dev.placeholder.running.core.stats.RecordType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import dev.placeholder.running.data.db.RunningDatabase
import dev.placeholder.running.tracking.service.TrackingGraph
import dev.placeholder.running.tracking.service.TrackingGraphProvider
import dev.placeholder.running.tracking.location.AndroidGpsSwitch
import dev.placeholder.running.tracking.location.GnssSatelliteSource
import dev.placeholder.running.tracking.location.GpsLocationSource
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil

class RunningApp : Application(), TrackingGraphProvider {
    lateinit var container: AppContainer
        private set

    override val trackingGraph: TrackingGraph get() = container

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        initMapLibre()
    }

    private fun initMapLibre() {
        MapLibre.getInstance(this)
        // OpenFreeMap's ToS asks for "a unique User-Agent identifying your app". MapLibre sets
        // its own User-Agent on each request, so the interceptor replaces that header.
        // ... and "at most 4 parallel requests" for offline downloads; MapLibre queues its requests
        // through OkHttp's dispatcher (enqueue, checked in the 13.7.1 classes), whose default is 5.
        val client = OkHttpClient.Builder()
            .addInterceptor(UserAgentInterceptor(USER_AGENT))
            .dispatcher(okhttp3.Dispatcher().apply { maxRequestsPerHost = MAX_PARALLEL_REQUESTS })
            .build()
        HttpRequestUtil.setOkHttpClient(client)
        httpClient = client
    }

    companion object {
        /** The app's HTTP client (User-Agent, at most 4 parallel requests), also for TileVersion. */
        lateinit var httpClient: OkHttpClient
            private set
        const val MAX_PARALLEL_REQUESTS = 4
        val USER_AGENT = "Footlark/${BuildConfig.VERSION_NAME} (${BuildConfig.APPLICATION_ID}; Android)"
    }
}

/** Replaces the User-Agent of every request, including the one MapLibre sets itself. */
class UserAgentInterceptor(private val userAgent: String) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response =
        chain.proceed(chain.request().newBuilder().header("User-Agent", userAgent).build())
}

/** Plain constructor injection (no DI framework needed at this size): one place that creates the Android implementations. */
class AppContainer(context: Context) : TrackingGraph {
    private val appContext = context.applicationContext
    override val locationSource = GpsLocationSource(appContext)
    val satelliteSource = GnssSatelliteSource(appContext)
    val gpsSwitch = AndroidGpsSwitch(appContext)
    val prefs = AppPrefs(appContext)
    val database by lazy { RunningDatabase.create(appContext) }
    override val runRepository by lazy { RunRepository(database) }
    override val clock: Clock = object : Clock {
        override fun nowMillis() = System.currentTimeMillis()

        // Keeps counting in deep sleep (SystemClock docs, checked 2026-11-24): interval timer.
        override fun elapsedMillis() = SystemClock.elapsedRealtime()
    }

    /** App-wide scope for things that live as long as the process (settings cache). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = SettingsRepository(appContext, appScope)

    // Read when a run starts, so a change in Settings applies to the next run.
    override val recordingConfig: RecordingConfig get() = settings.settings.value.recordingConfig
    override val signalSettings: SignalSettings get() = settings.settings.value.signals
    override val signalPlayer: SignalPlayer by lazy { AndroidSignalPlayer(appContext) { settings.settings.value.player } }
    val gamificationRepository by lazy { GamificationRepository(database) }
    val runBackup by lazy { dev.placeholder.running.data.backup.RunBackup(database, runRepository) }

    // Heart rate: read when a run starts, so pairing or unpairing applies to the next run.
    override val heartRateSource: HeartRateSource
        get() {
            val s = settings.settings.value
            return when {
                BuildConfig.DEBUG && s.simulatedHeartRate -> FakeHeartRateSource(clock)
                s.heartRateAddress != null -> BleHeartRateSource(appContext, s.heartRateAddress)
                else -> HeartRateSource.None
            }
        }

    // Step counter: read when a run starts, like the heart-rate source.
    override val stepSource: dev.placeholder.running.core.steps.StepSource
        get() {
            val s = settings.settings.value
            return when {
                BuildConfig.DEBUG && s.simulatedSteps -> dev.placeholder.running.core.steps.FakeStepSource(clock)
                s.countSteps -> dev.placeholder.running.tracking.steps.AndroidStepSource(appContext)
                else -> dev.placeholder.running.core.steps.StepSource.None
            }
        }

    override val usesHeartRateDevice: Boolean
        get() = settings.settings.value.heartRateAddress != null && canConnectBluetooth(appContext)
    val explorationRepository by lazy { ExplorationRepository(database) }

    /** Today's safe distance from the SafetyGuard (km); null = too little data to know. */
    suspend fun todayBudgetKm(): Double? = withContext(Dispatchers.IO) {
        val zone = ZoneId.systemDefault()
        val runs = runRepository.observeFinishedRuns().first()
        val summary = CoachData.summary(runRepository, runs, prefs.medicalClearanceAtMillis, zone, withSplits = false)
        SafetyGuard.todayBudget(FactEngine.compute(summary, LocalDate.now(zone), zone)).maxKm
    }

    override suspend fun activeMission(): ActiveMission? {
        val s = settings.settings.value
        if (!s.exploration) return null
        val zone = ZoneId.systemDefault()
        val contract = explorationRepository.contract(Stats.weekStart(LocalDate.now(zone))).first() ?: return null
        val mission = contract.chosen ?: return null
        if (explorationRepository.isDone(contract, zone)) return null
        val budget = todayBudgetKm() ?: ContractDraw.DEFAULT_BUDGET_KM
        return ActiveMission(mission, explorationRepository.claimedBefore(Long.MAX_VALUE), budget * 1000, cues = s.gamification && s.gameCues)
    }

    override suspend fun recordTargets(walkRun: Boolean): RecordTargets {
        val s = settings.settings.value
        if (!s.gamification || !s.gameCues) return RecordTargets.NONE
        val records = withContext(Dispatchers.IO) {
            PersonalRecords.of(runRepository.observeFinishedRuns().first().map { it.toFacts() })
        }.associateBy { it.type }
        return RecordTargets(
            longestRunMeters = records[RecordType.LONGEST_RUN]?.value,
            bestEffortsMillis = buildMap {
                records[RecordType.FASTEST_1K]?.let { put(1_000, it.value.toLong()) }
                records[RecordType.FASTEST_5K]?.let { put(5_000, it.value.toLong()) }
                records[RecordType.FASTEST_10K]?.let { put(10_000, it.value.toLong()) }
                records[RecordType.FASTEST_HALF]?.let { put(21_097, it.value.toLong()) }
                records[RecordType.FASTEST_MARATHON]?.let { put(42_195, it.value.toLong()) }
            },
            paceRecordsAllowed = !walkRun,
        )
    }
}

/** Small flags that must survive restarts; user settings live in DataStore (SettingsRepository). */
class AppPrefs(context: Context) : dev.placeholder.running.stats.StatsPrefs {
    private val prefs = context.getSharedPreferences("app_flags", Context.MODE_PRIVATE)

    var askedForLocation: Boolean
        get() = prefs.getBoolean(KEY_ASKED_LOCATION, false)
        set(value) = prefs.edit { putBoolean(KEY_ASKED_LOCATION, value) }

    var notificationPromptDismissed: Boolean
        get() = prefs.getBoolean(KEY_NOTIFICATION_DISMISSED, false)
        set(value) = prefs.edit { putBoolean(KEY_NOTIFICATION_DISMISSED, value) }

    /** The "count steps?" card was answered; it never comes back, Settings has the switch. */
    var stepsPromptDismissed: Boolean
        get() = prefs.getBoolean(KEY_STEPS_DISMISSED, false)
        set(value) = prefs.edit { putBoolean(KEY_STEPS_DISMISSED, value) }

    /** When the user confirmed medical clearance after reported symptoms (they pause coaching until then); null = never. */
    override var medicalClearanceAtMillis: Long?
        get() = prefs.getLong(KEY_CLEARED_AT, -1).takeIf { it >= 0 }
        set(value) = prefs.edit { if (value == null) remove(KEY_CLEARED_AT) else putLong(KEY_CLEARED_AT, value) }

    override var coachDisclaimerSeen: Boolean
        get() = prefs.getBoolean(KEY_DISCLAIMER_SEEN, false)
        set(value) = prefs.edit { putBoolean(KEY_DISCLAIMER_SEEN, value) }

    override var dismissedInsights: Set<String>
        get() = prefs.getStringSet(KEY_DISMISSED_INSIGHTS, emptySet()).orEmpty().toSet()
        set(value) = prefs.edit { putStringSet(KEY_DISMISSED_INSIGHTS, value.toSet()) }

    override var collapsedSections: Set<String>
        get() = prefs.getStringSet(KEY_COLLAPSED_SECTIONS, emptySet()).orEmpty().toSet()
        set(value) = prefs.edit { putStringSet(KEY_COLLAPSED_SECTIONS, value.toSet()) }

    /**
     * The first-start questions (coach, goals and games) were answered. An install that had already
     * been started before they existed (location asked) is not asked (the questions are for new installs).
     */
    var firstStartDone: Boolean
        get() = prefs.getBoolean(KEY_FIRST_START_DONE, false)
        set(value) = prefs.edit { putBoolean(KEY_FIRST_START_DONE, value) }

    init {
        if (!prefs.contains(KEY_FIRST_START_DONE) && askedForLocation) firstStartDone = true
    }

    override var expandedSections: Set<String>
        get() = prefs.getStringSet(KEY_EXPANDED_SECTIONS, emptySet()).orEmpty().toSet()
        set(value) = prefs.edit { putStringSet(KEY_EXPANDED_SECTIONS, value.toSet()) }

    override var hiddenSections: Set<String>
        get() = prefs.getStringSet(KEY_HIDDEN_SECTIONS, emptySet()).orEmpty().toSet()
        set(value) = prefs.edit { putStringSet(KEY_HIDDEN_SECTIONS, value.toSet()) }

    private companion object {
        const val KEY_CLEARED_AT = "medical_clearance_at"
        const val KEY_DISCLAIMER_SEEN = "coach_disclaimer_seen"
        const val KEY_DISMISSED_INSIGHTS = "dismissed_insights"
        const val KEY_COLLAPSED_SECTIONS = "stats_collapsed_sections"
        const val KEY_HIDDEN_SECTIONS = "stats_hidden_sections"
        const val KEY_EXPANDED_SECTIONS = "stats_expanded_sections"
        const val KEY_FIRST_START_DONE = "first_start_done"
        const val KEY_ASKED_LOCATION = "asked_location"
        const val KEY_NOTIFICATION_DISMISSED = "notification_prompt_dismissed"
        const val KEY_STEPS_DISMISSED = "steps_prompt_dismissed"
    }
}
