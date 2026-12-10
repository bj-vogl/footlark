package dev.placeholder.running.summary

import dev.placeholder.running.ui.BackTopBar
import dev.placeholder.running.core.signals.Phase
import dev.placeholder.running.core.signals.PhaseStat
import dev.placeholder.running.gamification.BadgeMedal
import dev.placeholder.running.gamification.howTo
import dev.placeholder.running.gamification.title
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.placeholder.running.core.stats.Figure
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import dev.placeholder.running.core.stats.Trend
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.placeholder.running.R
import dev.placeholder.running.core.Format
import dev.placeholder.running.core.analysis.Split
import dev.placeholder.running.coach.CoachData
import dev.placeholder.running.coach.EffortDialog
import dev.placeholder.running.coach.StopTrainingDialog
import dev.placeholder.running.coach.feelingLabel
import dev.placeholder.running.core.coach.DataQuality
import dev.placeholder.running.core.coach.DataQualityCheck
import dev.placeholder.running.data.db.RunEntity
import dev.placeholder.running.data.db.effectiveQuality
import dev.placeholder.running.map.MapAttribution
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** Everything about one finished run. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SummaryScreen(
    viewModel: SummaryViewModel,
    onBack: () -> Unit,
    onShare: () -> Unit,
    /** True right after "Stop": the effort question opens once by itself. */
    askEffortOnOpen: Boolean = false,
    onEffortAsked: () -> Unit = {},
    /** For time in zones. */
    maxHeartRate: Int = dev.placeholder.running.core.heartrate.HeartRateZones.DEFAULT_MAX_HR,
) {
    val run by viewModel.run.collectAsStateWithLifecycle()
    val data by viewModel.data.collectAsStateWithLifecycle()
    val deleted by viewModel.deleted.collectAsStateWithLifecycle()
    val achievements by viewModel.achievements.collectAsStateWithLifecycle()
    val trends by viewModel.trends.collectAsStateWithLifecycle()
    var editing by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var askEffort by rememberSaveable { mutableStateOf(askEffortOnOpen) }
    var showStop by rememberSaveable { mutableStateOf(false) }
    var mapFullScreen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(deleted) { if (deleted) onBack() }
    LaunchedEffect(Unit) { if (askEffortOnOpen) onEffortAsked() }

    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
    Scaffold(
        topBar = {
            BackTopBar(title = run?.let { titleOf(it) } ?: "", onBack = onBack) {
                TextButton(onClick = onShare, enabled = run != null) { Text(stringResource(R.string.summary_share)) }
                TextButton(onClick = { editing = true }, enabled = run != null) { Text(stringResource(R.string.summary_edit)) }
                TextButton(onClick = { confirmDelete = true }, enabled = run != null) { Text(stringResource(R.string.summary_delete)) }
            }
        },
    ) { padding ->
        val r = run
        val d = data
        if (r == null || d == null) {
            Column(Modifier.fillMaxSize().padding(padding), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }
        val analysis = d.analysis
        LazyColumn(
            contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize().testTag("summary"),
        ) {
            if (analysis.bounds == null) {
                // No points (stopped before moving, or GPS never found): no world map, just say so.
                item { NoRouteCard() }
            } else item {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    // Two fingers zoom and move the map right here, one finger scrolls the page, a
                    // double tap zooms in. The button opens it full screen.
                    var smallMap by remember { mutableStateOf<org.maplibre.android.maps.MapLibreMap?>(null) }
                    var zoomedIn by rememberSaveable { mutableStateOf(false) }
                    var fitSmall by remember { mutableIntStateOf(0) }
                    androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().height(320.dp).clip(RoundedCornerShape(16.dp))) {
                        RouteMap(
                            analysis = analysis,
                            paceScale = d.paceScale,
                            darkTheme = isSystemInDarkTheme(),
                            modifier = Modifier.fillMaxSize().testTag("route_map"),
                            fitRequests = fitSmall,
                            onReady = { smallMap = it },
                        )
                        androidx.compose.foundation.layout.Box(
                            Modifier
                                .matchParentSize()
                                .testTag("route_map_gestures")
                                .pointerInput(Unit) {
                                    detectTwoFingerTransform { centroid, pan, zoom ->
                                        val m = smallMap ?: return@detectTwoFingerTransform
                                        m.cancelTransitions()
                                        if (pan != androidx.compose.ui.geometry.Offset.Zero) m.scrollBy(pan.x, pan.y)
                                        if (zoom != 1f) {
                                            val focus = android.graphics.Point(centroid.x.toInt(), centroid.y.toInt())
                                            m.moveCamera(org.maplibre.android.camera.CameraUpdateFactory.zoomBy(kotlin.math.ln(zoom.toDouble()) / kotlin.math.ln(2.0), focus))
                                        }
                                        zoomedIn = true
                                    }
                                }
                                .pointerInput(Unit) {
                                    detectTapGestures(onDoubleTap = { p ->
                                        val focus = android.graphics.Point(p.x.toInt(), p.y.toInt())
                                        smallMap?.animateCamera(org.maplibre.android.camera.CameraUpdateFactory.zoomBy(1.0, focus))
                                        zoomedIn = true
                                    })
                                },
                        )
                        if (zoomedIn) {
                            androidx.compose.material3.SmallFloatingActionButton(
                                onClick = { fitSmall++; zoomedIn = false },
                                containerColor = MaterialTheme.colorScheme.surface,
                                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).testTag("route_map_fit_small"),
                            ) {
                                Text(stringResource(R.string.summary_map_whole), modifier = Modifier.padding(horizontal = 16.dp))
                            }
                        }
                        // 48 dp with a ripple, so a tap clearly lands (a smaller target was easy to miss).
                        val openDescription = stringResource(R.string.summary_map_open)
                        androidx.compose.material3.FilledTonalIconButton(
                            onClick = { mapFullScreen = true },
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(8.dp)
                                .size(48.dp)
                                .semantics { contentDescription = openDescription }
                                .testTag("route_map_open"),
                        ) { ExpandIcon() }
                    }
                    MapAttribution(Modifier.padding(top = 4.dp))
                    d.paceScale?.let { scale ->
                        PaceLegend(
                            slowLabel = stringResource(R.string.summary_legend_slow, Format.pace(scale.slowest)),
                            fastLabel = stringResource(R.string.summary_legend_fast, Format.pace(scale.fastest)),
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }
            if (r.effectiveQuality == DataQuality.SUSPECT.name) {
                item { QualityCard(r.qualityReasons, onConfirm = viewModel::confirmQuality) }
            }
            item { StatsGrid(r, analysis.bestKmPaceSecPerKm, analysis.averageHeartRateBpm, trends) }
            achievements?.takeUnless { it.isEmpty }?.let { a -> item(key = "achievements") { AchievementsCard(a) } }
            item { EffortRow(r, onChange = { askEffort = true }) }
            d.intervals?.let { iv ->
                item { SectionTitle(stringResource(R.string.summary_intervals)) }
                item { IntervalOverview(iv) }
                val rounds = iv.phases.filter { it.phase != Phase.COOL_DOWN }.groupBy { it.round }.toSortedMap()
                items(rounds.entries.toList(), key = { "round-${it.key}" }) { (round, phases) -> IntervalRoundRow(round, phases) }
            }
            r.note?.let { note ->
                item { Text(note, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 16.dp)) }
            }
            if (analysis.splits.isNotEmpty()) {
                item { SectionTitle(stringResource(R.string.summary_splits)) }
                item { SplitsHeader() }
                items(analysis.splits, key = { it.index }) { SplitRow(it, fastest = analysis.splits.minOfOrNull { s -> s.paceSecPerKm ?: Double.MAX_VALUE }) }
            }
            if (analysis.pace.size >= 2) {
                item { SectionTitle(stringResource(R.string.summary_pace_chart)) }
                item {
                    LineChart(
                        points = analysis.pace,
                        color = MaterialTheme.colorScheme.primary,
                        formatY = { "${Format.pace(it)} min/km" },
                        description = stringResource(R.string.summary_pace_chart),
                        invert = true,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }
            if (analysis.cadence.size >= 2) {
                item { SectionTitle(stringResource(R.string.summary_cadence_chart)) }
                item {
                    LineChart(
                        points = analysis.cadence,
                        color = MaterialTheme.colorScheme.tertiary,
                        formatY = { "${it.roundToInt()} spm" },
                        description = stringResource(R.string.summary_cadence_chart),
                        // The counter reports whole steps every few seconds: ±3 spm wobble is not a change.
                        minSpan = 40.0,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }
            if (analysis.heartRate.size >= 2) {
                item { SectionTitle(stringResource(R.string.summary_hr_chart)) }
                item {
                    LineChart(
                        points = analysis.heartRate,
                        color = MaterialTheme.colorScheme.error,
                        formatY = { "${it.roundToInt()} bpm" },
                        description = stringResource(R.string.summary_hr_chart),
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
                item { SectionTitle(stringResource(R.string.summary_hr_zones)) }
                item { ZonesTable(dev.placeholder.running.core.heartrate.HeartRateZones.timeInZones(analysis.heartRateByTime, maxHeartRate), maxHeartRate) }
            }
            item { Text("") } // breathing room above the navigation bar
        }
    }
    val full = data
    if (mapFullScreen && full != null && full.analysis.bounds != null) {
        FullRouteMap(full.analysis, full.paceScale, onClose = { mapFullScreen = false })
    }
    }

    val r = run
    if (askEffort && r != null) {
        EffortDialog(
            initialEffort = r.effortRpe,
            initialFeeling = CoachData.feelingOf(r),
            onSave = { effort, feeling ->
                viewModel.saveEffortAndFeeling(effort, feeling)
                askEffort = false
                if (feeling?.isSymptom == true) showStop = true
            },
            onSkip = { askEffort = false },
        )
    }
    if (showStop) StopTrainingDialog(onDismiss = { showStop = false })
    if (editing && r != null) EditDialog(r, onSave = { t, n -> viewModel.saveTitleAndNote(t, n); editing = false }, onDismiss = { editing = false })
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.summary_delete_title)) },
            text = { Text(stringResource(R.string.summary_delete_text)) },
            confirmButton = { TextButton(onClick = { confirmDelete = false; viewModel.delete() }) { Text(stringResource(R.string.summary_delete)) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun titleOf(run: RunEntity): String = run.title ?: stringResource(
    R.string.summary_default_title,
    Instant.ofEpochMilli(run.startedAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH)),
)

private fun dateTime(millis: Long): String =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm", Locale.ENGLISH))

@Composable
private fun StatsGrid(run: RunEntity, bestKm: Double?, avgHeartRate: Double?, trends: Map<Figure, Trend>) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (run.title != null) Text(dateTime(run.startedAt), style = MaterialTheme.typography.labelLarge)
            Row {
                BigStat(stringResource(R.string.run_distance_km), Format.distanceKm(run.distanceM), Modifier.weight(1f), trends[Figure.DISTANCE])
                BigStat(stringResource(R.string.summary_moving_time), Format.duration(run.movingTimeMs), Modifier.weight(1f), trends[Figure.MOVING_TIME])
            }
            Row {
                BigStat(stringResource(R.string.run_average_pace), Format.pace(run.avgPaceSecPerKm), Modifier.weight(1f), trends[Figure.AVG_PACE])
                BigStat(stringResource(R.string.summary_best_km), Format.pace(bestKm), Modifier.weight(1f), trends[Figure.FASTEST_1K])
            }
            // Fastest 5 and 10 km only when the run reached them; never for walk-run sessions (no pace records).
            val five = run.best5kMs.takeIf { run.intervalPlan == null }
            val ten = run.best10kMs.takeIf { run.intervalPlan == null }
            if (five != null) {
                Row {
                    BigStat(stringResource(R.string.record_5k), Format.duration(five), Modifier.weight(1f), trends[Figure.FASTEST_5K])
                    if (ten != null) {
                        BigStat(stringResource(R.string.record_10k), Format.duration(ten), Modifier.weight(1f), trends[Figure.FASTEST_10K])
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
            // Steps when the step counter recorded them: steps, average cadence, step length.
            run.steps?.takeIf { it > 0 }?.let { steps ->
                Row {
                    BigStat(stringResource(R.string.summary_steps), "%,d".format(java.util.Locale.ENGLISH, steps), Modifier.weight(1f))
                    BigStat(
                        stringResource(R.string.summary_cadence),
                        dev.placeholder.running.core.steps.StepStats.averageCadence(steps, run.movingTimeMs)?.let { "${it.roundToInt()}" } ?: "–",
                        Modifier.weight(1f),
                    )
                    BigStat(
                        stringResource(R.string.summary_step_length),
                        dev.placeholder.running.core.steps.StepStats.stepLength(run.distanceM, steps)?.let { "%.2f".format(java.util.Locale.ENGLISH, it) } ?: "–",
                        Modifier.weight(1f),
                    )
                }
            }
            // No elevation: GPS heights are too unreliable (RunAnalysis); heart rate when a device recorded it.
            Row {
                BigStat(stringResource(R.string.summary_elapsed_time), Format.duration(run.elapsedTimeMs), Modifier.weight(1f))
                avgHeartRate?.let { BigStat(stringResource(R.string.summary_avg_hr), "${it.roundToInt()} bpm", Modifier.weight(1f)) }
            }
        }
    }
}

/**
 * One figure; [trend] adds a small arrow: up = better (longer or faster), in the accent
 * colour; down is muted, never red, so a slower day doesn't read as a failure.
 */
@Composable
private fun BigStat(label: String, value: String, modifier: Modifier = Modifier, trend: Trend? = null) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            if (trend != null) TrendArrow(trend, Modifier.padding(start = 6.dp))
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (trend == Trend.RECORD) {
            Text(
                stringResource(R.string.trend_record),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun TrendArrow(trend: Trend, modifier: Modifier = Modifier) {
    val up = trend != Trend.WORSE
    val color = if (up) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
    val description = stringResource(
        when (trend) {
            Trend.RECORD -> R.string.trend_record
            Trend.BETTER -> R.string.trend_better
            Trend.WORSE -> R.string.trend_worse
        },
    )
    androidx.compose.foundation.Canvas(
        modifier
            .size(12.dp)
            .semantics { contentDescription = description }
            .testTag("trend_${trend.name.lowercase()}"),
    ) {
        val w = size.width
        val h = size.height
        val path = androidx.compose.ui.graphics.Path().apply {
            if (up) {
                moveTo(w / 2, 0f); lineTo(w, h); lineTo(0f, h)
            } else {
                moveTo(0f, 0f); lineTo(w, 0f); lineTo(w / 2, h)
            }
            close()
        }
        drawPath(path, color)
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp))
}

@Composable
private fun SplitsHeader() {
    Column(Modifier.padding(horizontal = 16.dp)) {
        Row {
            Text(stringResource(R.string.summary_split_km), style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.summary_split_time), style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
            Text(stringResource(R.string.summary_split_pace), style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
        }
        HorizontalDivider(Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun SplitRow(split: Split, fastest: Double?) {
    val isFastest = fastest != null && split.paceSecPerKm == fastest && split.distanceMeters >= 999.0
    val weight = if (isFastest) FontWeight.Bold else FontWeight.Normal
    // Last, shorter split: show the total distance, rounded down like everywhere else.
    val km = if (split.distanceMeters >= 999.0) "${split.index + 1}" else Format.distanceKm(split.index * 1000 + split.distanceMeters)
    Row(Modifier.padding(horizontal = 16.dp).testTag("split_row")) {
        Text(km, fontWeight = weight, modifier = Modifier.weight(1f))
        Text(Format.duration(split.durationMillis), fontWeight = weight, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
        Text(Format.pace(split.paceSecPerKm), fontWeight = weight, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
    }
}

@Composable
private fun EditDialog(run: RunEntity, onSave: (String, String) -> Unit, onDismiss: () -> Unit) {
    var title by remember { mutableStateOf(run.title ?: "") }
    var note by remember { mutableStateOf(run.note ?: "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.summary_edit_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text(stringResource(R.string.summary_field_title)) }, singleLine = true)
                OutlinedTextField(note, { note = it }, label = { Text(stringResource(R.string.summary_field_note)) }, minLines = 3)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(title, note) }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun EffortRow(run: RunEntity, onChange: () -> Unit) {
    val feeling = CoachData.feelingOf(run)?.let { stringResource(feelingLabel(it)) }
    val effort = run.effortRpe?.let { "$it/10" } ?: stringResource(R.string.effort_none)
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("effort_row"), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.effort_row, effort, feeling ?: "–"),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onChange) { Text(stringResource(R.string.effort_change)) }
    }
}

@Composable
private fun IntervalOverview(iv: IntervalSummary) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("interval_summary")) {
        Text(
            stringResource(R.string.summary_intervals_rounds, iv.record.roundsCompleted, iv.record.plan.rounds),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            stringResource(R.string.summary_intervals_distances, Format.shortDistance(iv.runMeters), Format.shortDistance(iv.walkMeters)),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun IntervalRoundRow(round: Int, phases: List<PhaseStat>) {
    val run = phases.firstOrNull { it.phase == Phase.RUN }
    val walk = phases.firstOrNull { it.phase == Phase.WALK }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)) {
        Text(stringResource(R.string.summary_round, round), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.summary_round_walk, walk?.let { Format.shortDistance(it.distanceMeters) } ?: "–"), Modifier.weight(1.2f), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.summary_round_run, run?.let { Format.shortDistance(it.distanceMeters) } ?: "–"), Modifier.weight(1.2f), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun NoRouteCard() {
    androidx.compose.material3.Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("no_route"),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.summary_no_route), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.summary_no_route_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** Why a run is SUSPECT, and the way to confirm it. */
@Composable
private fun QualityCard(reasons: String?, onConfirm: () -> Unit) {
    val text = reasons.orEmpty().split(',').filter { it.isNotBlank() }.map { reason ->
        stringResource(
            when (reason) {
                DataQualityCheck.Reason.FASTER_THAN_WORLD_RECORD.name -> R.string.quality_reason_record
                DataQualityCheck.Reason.HEART_RATE_IMPLAUSIBLE.name -> R.string.quality_reason_heart_rate
                else -> R.string.quality_reason_dropped
            },
        )
    }.joinToString(" ")
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("quality_card"),
        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.quality_title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.quality_text, text), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
            TextButton(onClick = onConfirm, modifier = Modifier.align(Alignment.End)) { Text(stringResource(R.string.quality_confirm)) }
        }
    }
}

/** Records this run took over and badges it earned. */
@Composable
private fun AchievementsCard(a: Achievements) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("achievements"),
        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.summary_achievements), style = MaterialTheme.typography.titleMedium)
            if (a.missionDone) Text(stringResource(R.string.summary_mission_done), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            if (a.newSquares > 0) {
                Text(androidx.compose.ui.res.pluralStringResource(R.plurals.summary_new_squares, a.newSquares, a.newSquares), style = MaterialTheme.typography.bodyLarge)
            }
            a.records.forEach { type ->
                Text(stringResource(R.string.summary_new_record, stringResource(dev.placeholder.running.stats.recordLabel(type))), style = MaterialTheme.typography.bodyLarge)
            }
            a.badges.forEach { badge ->
                val name = stringResource(badge.title)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    BadgeMedal(badge, earned = true, description = name, size = 40.dp)
                    Column {
                        Text(name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                        Text(stringResource(badge.howTo), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

/** Time in each heart-rate zone, with the zone's lower bound. */
@Composable
private fun ZonesTable(millis: LongArray, maxHeartRate: Int) {
    val bounds = dev.placeholder.running.core.heartrate.HeartRateZones.bounds(maxHeartRate)
    val total = millis.sum().coerceAtLeast(1)
    Column(Modifier.padding(horizontal = 16.dp).testTag("hr_zones"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (zone in 5 downTo 0) {
            if (zone == 0 && millis[0] == 0L) continue
            Row(verticalAlignment = Alignment.CenterVertically) {
                val label = if (zone == 0) stringResource(R.string.summary_zone_below) else stringResource(R.string.summary_zone, zone) + " (${bounds[zone - 1]}+)"
                Text(label, Modifier.weight(1.4f), style = MaterialTheme.typography.bodyMedium)
                androidx.compose.material3.LinearProgressIndicator(
                    progress = { millis[zone].toFloat() / total },
                    modifier = Modifier.weight(1.6f).padding(horizontal = 8.dp),
                )
                Text(Format.duration(millis[zone]), Modifier.weight(0.8f), textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
