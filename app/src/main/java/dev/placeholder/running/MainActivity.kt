package dev.placeholder.running

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.placeholder.running.core.Format
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import dev.placeholder.running.debug.TestData
import dev.placeholder.running.history.HistoryScreen
import dev.placeholder.running.history.TestDataActions
import dev.placeholder.running.history.HistoryViewModel
import dev.placeholder.running.map.MapScreen
import dev.placeholder.running.map.MapViewModel
import dev.placeholder.running.nav.Tab
import dev.placeholder.running.nav.TabIcon
import dev.placeholder.running.share.Sharing
import dev.placeholder.running.stats.StatsScreen
import dev.placeholder.running.stats.StatsViewModel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import dev.placeholder.running.run.LiveRunPanel
import dev.placeholder.running.run.RecoverRunDialog
import dev.placeholder.running.summary.SummaryScreen
import dev.placeholder.running.summary.SummaryViewModel
import dev.placeholder.running.summary.SummaryGamification
import dev.placeholder.running.exploration.ExplorationCard
import dev.placeholder.running.exploration.ExplorationUi
import dev.placeholder.running.exploration.ExplorationViewModel
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import dev.placeholder.running.run.RunViewModel
import dev.placeholder.running.run.StartRunButton
import dev.placeholder.running.tracking.service.Tracking
import dev.placeholder.running.tracking.service.TrackingState
import dev.placeholder.running.permissions.LocationPermissionScreen
import dev.placeholder.running.permissions.LocationPermissionStep
import dev.placeholder.running.permissions.locationPermissionStep
import dev.placeholder.running.ui.theme.RunningTheme
import androidx.compose.runtime.CompositionLocalProvider
import dev.placeholder.running.map.LocalCustomMapStyle
import dev.placeholder.running.plan.PlanRunScreen
import dev.placeholder.running.plan.PlanRunViewModel
import dev.placeholder.running.settings.AboutScreen
import dev.placeholder.running.settings.SettingsScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val container = (application as RunningApp).container
        setContent {
            val settings by container.settings.settings.collectAsStateWithLifecycle()
            RunningTheme {
                CompositionLocalProvider(LocalCustomMapStyle provides settings.mapStyleUrl) {
                    AppRoot(container)
                }
            }
        }
    }
}

@Composable
fun AppRoot(container: AppContainer) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val prefs = container.prefs

    fun currentStep() = locationPermissionStep(
        fineGranted = context.isGranted(Manifest.permission.ACCESS_FINE_LOCATION),
        coarseGranted = context.isGranted(Manifest.permission.ACCESS_COARSE_LOCATION),
        shouldShowRationale = activity?.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION) == true,
        askedBefore = prefs.askedForLocation,
    )

    var step by remember { mutableStateOf(currentStep()) }
    // The user can change permissions in the system settings while the app is in the background.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { step = currentStep() }

    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        prefs.askedForLocation = true
        step = currentStep()
    }

    if (step != LocationPermissionStep.Granted) {
        LocationPermissionScreen(
            step = step,
            onRequestPermission = {
                locationLauncher.launch(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                )
            },
            onOpenAppSettings = { context.openAppSettings() },
        )
        return
    }

    // First-start questions: once per install, after the permission, before the map.
    var firstStartDone by remember { mutableStateOf(prefs.firstStartDone) }
    if (!firstStartDone) {
        val scope = rememberCoroutineScope()
        val current by container.settings.settings.collectAsStateWithLifecycle()
        dev.placeholder.running.welcome.FirstStartScreen(
            initial = dev.placeholder.running.welcome.FirstStartAnswers.of(current),
        ) { answers ->
            scope.launch {
                container.settings.update { answers.applyTo(it) }
                prefs.firstStartDone = true
                firstStartDone = true
            }
        }
        return
    }

    val mapViewModel: MapViewModel = viewModel(
        factory = viewModelFactory {
            initializer { MapViewModel(container.locationSource, container.satelliteSource, container.gpsSwitch) }
        },
    )
    val runViewModel: RunViewModel = viewModel(
        factory = viewModelFactory {
            initializer { RunViewModel(container.runRepository, container.clock, container.recordingConfig) }
        },
    )
    val explorationViewModel: ExplorationViewModel = viewModel(
        factory = viewModelFactory {
            initializer { ExplorationViewModel(container.explorationRepository, container.runRepository, container.settings.settings, container::todayBudgetKm) }
        },
    )
    val exploration by explorationViewModel.state.collectAsStateWithLifecycle()
    val tracking by runViewModel.tracking.collectAsStateWithLifecycle()
    val recoverable by runViewModel.recoverable.collectAsStateWithLifecycle()
    // Keeps the GPS on while the app is visible, on every screen (summary, history, settings), so
    // the map does not start searching again after a run (found in a phone test). It still
    // stops in the background: the collection follows the activity's lifecycle.
    mapViewModel.gps.collectAsStateWithLifecycle()

    // Simple navigation: the map, or the summary of one run. Survives rotation.
    var summaryRunId by rememberSaveable { mutableStateOf<Long?>(null) }
    // The run that was just stopped: its summary asks for effort once (never for imported runs).
    var askEffortForRunId by rememberSaveable { mutableStateOf<Long?>(null) }
    // Declared before the summary takes over the screen, so the tab and scroll positions survive
    // opening a run and coming back (they would be forgotten if declared further down).
    var tab by rememberSaveable { mutableStateOf(Tab.RUN) }
    var testDataProgress by remember { mutableStateOf<Int?>(null) }
    val historyListState = rememberLazyListState()
    val statsListState = rememberLazyListState()
    var statsPeriod by rememberSaveable { mutableIntStateOf(0) }
    // Full-screen pages on top of the tabs: Plan my run, Settings, About.
    var page by rememberSaveable { mutableStateOf<Page?>(null) }
    // After "Stop", go straight to the new run's summary.
    LaunchedEffect(tracking) {
        (tracking as? TrackingState.Finished)?.let {
            summaryRunId = it.runId
            askEffortForRunId = it.runId
            runViewModel.acknowledgeFinished()
        }
    }
    val scope = rememberCoroutineScope()
    // Once per app start: bring older runs up to the current analysis (thumbnails, best efforts).
    LaunchedEffect(Unit) { container.runRepository.refreshOutdated() }

    val appSettings by container.settings.settings.collectAsStateWithLifecycle()
    // Saved map areas: read again whenever a page closes (e.g. after saving or deleting one).
    var savedAreas by remember { mutableStateOf(emptyList<dev.placeholder.running.core.maps.GeoBox>()) }
    LaunchedEffect(page) { savedAreas = dev.placeholder.running.map.OfflineMaps(context).list().filter { it.complete }.map { it.box } }
    summaryRunId?.let { id ->
        val summaryViewModel: SummaryViewModel = viewModel(
            key = "summary-$id",
            factory = viewModelFactory {
                initializer {
                    val s = container.settings.settings.value
                    SummaryViewModel(
                        id,
                        container.runRepository,
                        SummaryGamification(
                            repository = container.gamificationRepository,
                            gamificationOn = s.gamification,
                            cuesOn = s.gamification && s.gameCues,
                            justFinished = askEffortForRunId == id,
                            exploration = container.explorationRepository.takeIf { s.exploration },
                            celebrate = { container.signalPlayer.play(dev.placeholder.running.core.signals.Cue.REACHED) },
                        ),
                    )
                }
            },
        )
        BackHandler { summaryRunId = null }
        SummaryScreen(
            summaryViewModel,
            onBack = { summaryRunId = null },
            onShare = { scope.launch { Sharing.shareRunAsGpx(context, container.runRepository, id) } },
            askEffortOnOpen = askEffortForRunId == id,
            onEffortAsked = { askEffortForRunId = null },
            maxHeartRate = appSettings.maxHeartRate,
        )
        return
    }
    when (page) {
        Page.PLAN -> {
            val planViewModel: PlanRunViewModel = viewModel(
                factory = viewModelFactory { initializer { PlanRunViewModel(container.runRepository, container.settings, { prefs.medicalClearanceAtMillis }, container.gamificationRepository) } },
            )
            BackHandler { page = null }
            LaunchedEffect(Unit) { explorationViewModel.refresh() }
            PlanRunScreen(
                planViewModel,
                onBack = { page = null },
                exploration = exploration,
                onStart = { options, playContract ->
                    page = null
                    tab = Tab.RUN
                    if (tracking !is TrackingState.Active) Tracking.start(context, options, playContract)
                },
                onPreview = container.signalPlayer::play,
            )
            return
        }
        Page.OFFLINE_MAPS -> {
            BackHandler { page = Page.SETTINGS }
            dev.placeholder.running.map.OfflineMapsScreen(
                styleUrl = dev.placeholder.running.map.MapConfig.styleUrl(androidx.compose.foundation.isSystemInDarkTheme(), appSettings.mapStyleUrl),
                loadPlaces = {
                    // Where the user has run; with no runs yet (first start), where the phone is now.
                    container.runRepository.observeFinishedRuns().first().sortedBy { it.startedAt }
                        .flatMap { r -> dev.placeholder.running.core.analysis.RoutePolyline.decode(r.polylineEncoded).flatten() }
                        .ifEmpty {
                            // No runs yet: around the current position (OfflineArea.proposed gives it its 20 km minimum).
                            listOfNotNull(mapViewModel.gps.value.lastFix?.let { dev.placeholder.running.core.analysis.LatLon(it.latitude, it.longitude) })
                        }
                },
                onBack = { page = Page.SETTINGS },
            )
            return
        }
        Page.HEART_RATE -> {
            BackHandler { page = Page.SETTINGS }
            dev.placeholder.running.heartrate.HeartRateScreen(container.settings, onBack = { page = Page.SETTINGS })
            return
        }
        Page.SETTINGS -> {
            BackHandler { page = null }
            SettingsScreen(container.settings, onBack = { page = null }, onAbout = { page = Page.ABOUT }, onPreview = container.signalPlayer::play, onHeartRate = { page = Page.HEART_RATE }, onOfflineMaps = { page = Page.OFFLINE_MAPS }) {
                dev.placeholder.running.backup.BackupSection(container.runBackup)
            }
            return
        }
        Page.ABOUT -> {
            BackHandler { page = Page.SETTINGS }
            AboutScreen(onBack = { page = Page.SETTINGS })
            return
        }
        null -> Unit
    }

    // Every time the app comes to the front: was a run left unfinished (process killed)?
    LifecycleEventEffect(Lifecycle.Event.ON_START) { runViewModel.checkForUnfinishedRun() }

    var notificationsGranted by remember { mutableStateOf(context.notificationsGranted()) }
    var notificationPromptDismissed by remember { mutableStateOf(prefs.notificationPromptDismissed) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { notificationsGranted = context.notificationsGranted() }
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notificationsGranted = granted
        // Asked once; the card does not come back. Android itself only asks a limited number of times.
        prefs.notificationPromptDismissed = true
        notificationPromptDismissed = true
    }


    // Steps: asked once on the Run tab, only where it makes sense (sensor present, permission missing).
    val settingsNow by container.settings.settings.collectAsStateWithLifecycle()
    var stepsPermitted by remember { mutableStateOf(dev.placeholder.running.tracking.steps.AndroidStepSource.canCountSteps(context)) }
    var stepsPromptDismissed by remember { mutableStateOf(prefs.stepsPromptDismissed) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { stepsPermitted = dev.placeholder.running.tracking.steps.AndroidStepSource.canCountSteps(context) }
    val hasStepSensor = remember { dev.placeholder.running.tracking.steps.AndroidStepSource.hasSensor(context) }
    val stepsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        stepsPermitted = granted
        prefs.stepsPromptDismissed = true
        stepsPromptDismissed = true
    }

    val resources = LocalResources.current
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val message = when (val result = Sharing.importGpx(context, container.runRepository, uri)) {
                is Sharing.ImportResult.Imported -> {
                    summaryRunId = result.runId
                    resources.getQuantityString(R.plurals.import_done, result.points, result.points)
                }
                Sharing.ImportResult.NoTimes -> resources.getString(R.string.import_no_times)
                Sharing.ImportResult.Empty -> resources.getString(R.string.import_empty)
                is Sharing.ImportResult.Failed -> resources.getString(R.string.import_failed, result.reason)
            }
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }

    Scaffold(
        // The map draws behind the status bar; only the navigation bar's height is reserved.
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            NavigationBar {
                for (t in Tab.entries) {
                    val label = stringResource(
                        when (t) {
                            Tab.RUN -> R.string.tab_run
                            Tab.HISTORY -> R.string.tab_history
                            Tab.STATS -> R.string.tab_stats
                        },
                    )
                    NavigationBarItem(selected = tab == t, onClick = { tab = t }, icon = { TabIcon(t) }, label = { Text(label) })
                }
            }
        },
    ) { innerPadding ->
        Box(Modifier.padding(innerPadding).consumeWindowInsets(innerPadding)) {
            when (tab) {
                Tab.RUN -> RunTab(
                    mapViewModel = mapViewModel,
                    runViewModel = runViewModel,
                    exploration = exploration,
                    onPlan = { page = Page.PLAN },
                    onOpenRun = { summaryRunId = it },
                    onOpenOfflineMaps = { page = Page.OFFLINE_MAPS },
                    savedAreas = savedAreas,
                    onOpenSettings = { page = Page.SETTINGS },
                    showNotificationPrompt = !notificationsGranted && !notificationPromptDismissed,
                    onAllowNotifications = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onDismissNotifications = {
                        prefs.notificationPromptDismissed = true
                        notificationPromptDismissed = true
                    },
                    showStepsPrompt = settingsNow.countSteps && hasStepSensor && !stepsPermitted && !stepsPromptDismissed,
                    onAllowSteps = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) stepsLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                    },
                    onDismissSteps = {
                        prefs.stepsPromptDismissed = true
                        stepsPromptDismissed = true
                    },
                )
                Tab.HISTORY -> {
                    val historyViewModel: HistoryViewModel = viewModel(
                        factory = viewModelFactory { initializer { HistoryViewModel(container.runRepository) } },
                    )
                    // GPX files come with many MIME types; the reader rejects anything that is not GPX.
                    HistoryScreen(
                        historyViewModel,
                        listState = historyListState,
                        onOpenRun = { summaryRunId = it },
                        onImport = { importLauncher.launch(arrayOf("*/*")) },
                        testData = if (TestData.AVAILABLE) {
                            TestDataActions(
                                add = {
                                    if (testDataProgress == null) {
                                        testDataProgress = 0
                                        scope.launch {
                                            TestData.addRuns(container.runRepository) { testDataProgress = it }
                                            testDataProgress = null
                                        }
                                    }
                                },
                                remove = { scope.launch { TestData.removeRuns(container.runRepository) } },
                                progress = { testDataProgress },
                            )
                        } else {
                            null
                        },
                    )
                }
                Tab.STATS -> {
                    val statsViewModel: StatsViewModel = viewModel(
                        factory = viewModelFactory {
                            initializer {
                                StatsViewModel(container.runRepository, container.gamificationRepository, container.settings.settings, prefs)
                            }
                        },
                    )
                    LaunchedEffect(Unit) { explorationViewModel.refresh() }
                    StatsScreen(
                        statsViewModel,
                        explorationCard = exploration?.let { ui ->
                            {
                                ExplorationCard(
                                    ui,
                                    onKeep = explorationViewModel::keep,
                                    onRedraw = explorationViewModel::redraw,
                                    onSetGoal = explorationViewModel::setMonthGoal,
                                )
                            }
                        },
                        listState = statsListState,
                        period = statsPeriod,
                        onPeriodChange = { statsPeriod = it },
                        onOpenRun = { summaryRunId = it },
                        onExportJson = {
                            scope.launch {
                                Sharing.shareSummaryJson(context, container.runRepository, statsViewModel.state.value.runs, prefs.medicalClearanceAtMillis)
                            }
                        },
                    )
                }
            }
        }
    }
    if (tab != Tab.RUN) BackHandler { tab = Tab.RUN }

    // Dialog on top of everything.
    recoverable?.let { run ->
        RecoverRunDialog(
            startedAt = formatStartTime(run.startedAtMillis),
            distanceKm = Format.distanceKm(run.distanceMeters),
            onContinue = {
                runViewModel.onContinueChosen()
                tab = Tab.RUN
                Tracking.recover(context)
            },
            onSave = runViewModel::saveUnfinished,
            onDiscard = runViewModel::discardUnfinished,
        )
    }
}

@Composable
private fun RunTab(
    mapViewModel: MapViewModel,
    runViewModel: RunViewModel,
    exploration: ExplorationUi?,
    onPlan: () -> Unit,
    onOpenRun: (Long) -> Unit = {},
    onOpenOfflineMaps: () -> Unit = {},
    savedAreas: List<dev.placeholder.running.core.maps.GeoBox> = emptyList(),
    onOpenSettings: () -> Unit,
    showNotificationPrompt: Boolean,
    onAllowNotifications: () -> Unit,
    onDismissNotifications: () -> Unit,
    showStepsPrompt: Boolean = false,
    onAllowSteps: () -> Unit = {},
    onDismissSteps: () -> Unit = {},
) {
    val context = LocalContext.current
    val liveTrack by runViewModel.liveTrack.collectAsStateWithLifecycle()
    MapScreen(
        viewModel = mapViewModel,
        liveTrack = liveTrack.points,
        squares = exploration?.squares.orEmpty(),
        targetSquares = exploration?.targets.orEmpty(),
        onOpenOfflineMaps = onOpenOfflineMaps,
        savedAreas = savedAreas,
        showNotificationPrompt = showNotificationPrompt,
        onAllowNotifications = onAllowNotifications,
        onDismissNotifications = onDismissNotifications,
        showStepsPrompt = showStepsPrompt,
        onAllowSteps = onAllowSteps,
        onDismissSteps = onDismissSteps,
        onOpenLocationSettings = {
            context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        },
        runControls = { RunControlsFor(runViewModel, onPlan, onOpenRun) },
        onOpenSettings = onOpenSettings,
    )
}

@Composable
private fun RunControlsFor(runViewModel: RunViewModel, onPlan: () -> Unit, onOpenRun: (Long) -> Unit) {
    val context = LocalContext.current
    val tracking by runViewModel.tracking.collectAsStateWithLifecycle()
    val settings by (LocalContext.current.applicationContext as RunningApp).container.settings.settings.collectAsStateWithLifecycle()
    when (val state = tracking) {
        is TrackingState.Active -> LiveRunPanel(
            snapshot = state.snapshot,
            interval = state.interval,
            showHeartRate = settings.heartRateAddress != null || settings.simulatedHeartRate,
            onPause = { Tracking.pause(context) },
            onResume = { Tracking.resume(context) },
            onStop = { Tracking.stop(context) },
            onDiscard = { Tracking.discard(context) },
        )
        else -> {
            val summary by runViewModel.startSummary.collectAsStateWithLifecycle()
            StartRunButton(onStart = { Tracking.start(context) }, onOpenLastRun = onOpenRun, onPlan = onPlan, summary = summary)
        }
    }
}

private enum class Page { PLAN, SETTINGS, ABOUT, HEART_RATE, OFFLINE_MAPS }

/** "14:05" today, otherwise "24 Nov, 14:05" (local time zone). */
private fun formatStartTime(millis: Long): String {
    val zone = java.time.ZoneId.systemDefault()
    val start = java.time.Instant.ofEpochMilli(millis).atZone(zone)
    val today = java.time.LocalDate.now(zone)
    val pattern = if (start.toLocalDate() == today) "HH:mm" else "d MMM, HH:mm"
    return start.format(java.time.format.DateTimeFormatter.ofPattern(pattern, java.util.Locale.ENGLISH))
}

private fun Context.isGranted(permission: String) =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

/** POST_NOTIFICATIONS is a runtime permission only on Android 13+; before that it is always granted. */
private fun Context.notificationsGranted() =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || isGranted(Manifest.permission.POST_NOTIFICATIONS)

private fun Context.openAppSettings() {
    startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}
