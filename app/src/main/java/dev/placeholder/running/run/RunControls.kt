package dev.placeholder.running.run

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.VerticalDivider
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import dev.placeholder.running.ui.theme.RunNumberStyle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.placeholder.running.R
import dev.placeholder.running.core.Format
import dev.placeholder.running.core.recording.PauseReason
import dev.placeholder.running.core.recording.RecordingSnapshot
import dev.placeholder.running.core.recording.RunStatus
import dev.placeholder.running.core.signals.IntervalStatus
import dev.placeholder.running.core.signals.Phase

/** "Today", "Yesterday", otherwise "Mon 24 Nov" (local time). */
@Composable
private fun dayLabel(millis: Long): String {
    val zone = java.time.ZoneId.systemDefault()
    val day = java.time.Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
    val today = java.time.LocalDate.now(zone)
    return when (day) {
        today -> stringResource(R.string.start_today)
        today.minusDays(1) -> stringResource(R.string.start_yesterday)
        else -> day.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.ENGLISH))
    }
}

/**
 * The start panel on the map while no run is recorded: this week's
 * kilometres and runs, the last run (tap to open), then "Plan my run" and a bigger "Start run".
 */
@Composable
fun StartRunButton(
    onStart: () -> Unit,
    onOpenLastRun: ((Long) -> Unit)?,
    modifier: Modifier = Modifier,
    onPlan: (() -> Unit)? = null,
    summary: StartSummary = StartSummary.Empty,
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 8.dp,
        modifier = modifier.fillMaxWidth().testTag("start_panel"),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.start_this_week).uppercase(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(Format.distanceKm(summary.weekMeters), style = RunNumberStyle.copy(fontSize = 34.sp, lineHeight = 38.sp))
                        Text(
                            " km",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                    }
                    Text(
                        if (summary.weekRuns == 0) stringResource(R.string.start_no_run_this_week)
                        else pluralStringResource(R.plurals.start_runs, summary.weekRuns, summary.weekRuns),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val lastId = summary.lastRunId
                val lastAt = summary.lastRunStartedAt
                if (lastId != null && lastAt != null && onOpenLastRun != null) {
                    Surface(
                        onClick = { onOpenLastRun(lastId) },
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.testTag("last_run"),
                    ) {
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                            Text(
                                stringResource(R.string.last_run).uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(dayLabel(lastAt), style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${Format.distanceKm(summary.lastRunMeters)} km  ›",
                                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
            // Planning is optional: "Start run" begins a plain run at once ("Just run").
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onPlan != null) {
                    FilledTonalButton(
                        onClick = onPlan,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.weight(1f).height(64.dp).testTag("plan_run"),
                    ) {
                        Text(stringResource(R.string.plan_title), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    }
                }
                Button(
                    onClick = onStart,
                    shape = RoundedCornerShape(50),
                    elevation = ButtonDefaults.buttonElevation(defaultElevation = 3.dp),
                    modifier = Modifier.weight(1.25f).height(64.dp).testTag("start_run"),
                ) {
                    PlayIcon(Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.run_start), style = MaterialTheme.typography.titleLarge, maxLines = 1)
                }
            }
        }
    }
}

/**
 * Live numbers and controls while a run is recorded or paused. Time
 * and distance big, readable at a glance while running; the rest smaller in tiles; round buttons.
 */
@Composable
fun LiveRunPanel(
    snapshot: RecordingSnapshot,
    interval: IntervalStatus? = null,
    /** A heart-rate device is set up: its tile stays in place, "–" during a dropout. */
    showHeartRate: Boolean = false,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    onDiscard: () -> Unit = {},
) {
    var confirmStop by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    val paused = snapshot.status == RunStatus.PAUSED

    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 8.dp,
        modifier = modifier.fillMaxWidth().testTag("live_run_panel"),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            StatusLine(paused, snapshot.pauseReason)
            interval?.let { IntervalBanner(it) }
            // No intrinsic height here: auto-sized text measures too small that way (font scale 1.3).
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Hero(Format.duration(snapshot.movingTimeMillis), stringResource(R.string.run_time), Modifier.weight(1f))
                VerticalDivider(Modifier.height(56.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Hero(Format.distanceKm(snapshot.distanceMeters), stringResource(R.string.run_distance_km), Modifier.weight(1f))
            }
            // Cadence once the step counter reports; "–" while it is still too early to tell.
            val tiles = buildList {
                add(stringResource(R.string.run_current_pace) to Format.pace(snapshot.currentPaceSecPerKm))
                add(stringResource(R.string.run_average_pace) to Format.pace(snapshot.averagePaceSecPerKm))
                if (showHeartRate) add(stringResource(R.string.run_heart_rate) to (snapshot.heartRateBpm?.toString() ?: "–"))
                if (snapshot.steps != null) {
                    add(stringResource(R.string.run_cadence) to (snapshot.cadenceSpm?.let { "%.0f".format(java.util.Locale.ENGLISH, it) } ?: "–"))
                }
            }
            // Four tiles in one row squeeze their labels (font scale 1.3): then two rows of two.
            tiles.chunked(if (tiles.size > 3) 2 else 3).forEach { row ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (label, value) -> Tile(label, value, Modifier.weight(1f).fillMaxHeight()) }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(32.dp, Alignment.CenterHorizontally)) {
                if (paused) {
                    RoundControl(
                        label = stringResource(R.string.run_resume),
                        container = MaterialTheme.colorScheme.primary,
                        content = MaterialTheme.colorScheme.onPrimary,
                        onClick = onResume,
                        tag = "run_resume",
                    ) { PlayIcon(Modifier.size(26.dp)) }
                } else {
                    RoundControl(
                        label = stringResource(R.string.run_pause),
                        container = MaterialTheme.colorScheme.secondaryContainer,
                        content = MaterialTheme.colorScheme.onSecondaryContainer,
                        onClick = onPause,
                        tag = "run_pause",
                    ) { PauseIcon(Modifier.size(26.dp)) }
                }
                RoundControl(
                    label = stringResource(R.string.run_stop),
                    container = MaterialTheme.colorScheme.error,
                    content = MaterialTheme.colorScheme.onError,
                    onClick = { confirmStop = true },
                    tag = "run_stop",
                ) { StopIcon(Modifier.size(22.dp)) }
            }
        }
    }

    if (confirmStop) {
        AlertDialog(
            onDismissRequest = { confirmStop = false },
            title = { Text(stringResource(R.string.run_stop_confirm_title)) },
            text = { Text(stringResource(R.string.run_stop_confirm_text)) },
            confirmButton = {
                TextButton(onClick = { confirmStop = false; onStop() }) { Text(stringResource(R.string.run_stop_confirm_yes)) }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = { confirmStop = false; confirmDiscard = true },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text(stringResource(R.string.run_discard)) }
                    TextButton(onClick = { confirmStop = false }) { Text(stringResource(R.string.run_stop_confirm_no)) }
                }
            },
        )
    }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(R.string.run_discard_confirm_title)) },
            text = { Text(stringResource(R.string.run_discard_confirm_text)) },
            confirmButton = {
                TextButton(
                    onClick = { confirmDiscard = false; onDiscard() },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.run_discard)) }
            },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(R.string.run_stop_confirm_no)) } },
        )
    }
}

/** A coloured dot and the state: green and pulsing while recording, amber when paused. */
@Composable
private fun StatusLine(paused: Boolean, reason: PauseReason?) {
    val color = if (paused) Color(0xFFF29D0B) else Color(0xFF2E9E5B)
    val alpha = if (paused) {
        1f
    } else {
        val pulse = rememberInfiniteTransition(label = "recording")
        val a by pulse.animateFloat(
            initialValue = 1f,
            targetValue = 0.3f,
            animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
            label = "dot",
        )
        a
    }
    val text = when {
        !paused -> stringResource(R.string.run_recording)
        reason == PauseReason.AUTO -> stringResource(R.string.run_auto_paused)
        else -> stringResource(R.string.run_paused)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(10.dp).graphicsLayer { this.alpha = alpha }.clip(CircleShape).background(color))
        Text(text.uppercase(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** "Run · round 3 of 8 · 0:42" on the phase's colour (only a glance; the beeps carry the information). */
@Composable
private fun IntervalBanner(s: IntervalStatus) {
    val text = when (s.phase) {
        Phase.DONE -> stringResource(R.string.interval_done)
        else -> stringResource(
            R.string.interval_status,
            stringResource(
                when (s.phase) {
                    Phase.RUN -> R.string.interval_phase_run
                    Phase.COOL_DOWN -> R.string.interval_phase_cool_down
                    else -> R.string.interval_phase_walk
                },
            ),
            s.round, s.rounds, Format.duration(s.millisLeft + 999), // round up: "0:01" until the switch
        )
    }
    val running = s.phase == Phase.RUN
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (running) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = if (running) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onTertiaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp).testTag("interval_status"),
        )
    }
}

@Composable
private fun Hero(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        // Shrinks to fit: "1:23:45" after an hour, or a large system font, must stay on one line.
        androidx.compose.foundation.text.BasicText(
            value,
            style = RunNumberStyle.copy(color = LocalContentColor.current, textAlign = TextAlign.Center),
            maxLines = 1,
            autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 24.sp, maxFontSize = 48.sp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        )
        Text(label.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Tile(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = modifier) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, style = RunNumberStyle.copy(fontSize = 24.sp, lineHeight = 28.sp), maxLines = 1)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}

/** A 72 dp round button with its label underneath (big targets for running hands). */
@Composable
private fun RoundControl(label: String, container: Color, content: Color, onClick: () -> Unit, tag: String, icon: @Composable () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = container,
            contentColor = content,
            shadowElevation = 3.dp,
            modifier = Modifier.size(72.dp).semantics { contentDescription = label }.testTag(tag),
        ) {
            Box(contentAlignment = Alignment.Center) { icon() }
        }
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Icons drawn in code, like the app's others (no icon library). */
@Composable
private fun PlayIcon(modifier: Modifier = Modifier) {
    val color = LocalContentColor.current
    Canvas(modifier) {
        val path = Path().apply {
            moveTo(size.width * 0.15f, 0f)
            lineTo(size.width, size.height / 2)
            lineTo(size.width * 0.15f, size.height)
            close()
        }
        drawPath(path, color)
    }
}

@Composable
private fun PauseIcon(modifier: Modifier = Modifier) {
    val color = LocalContentColor.current
    Canvas(modifier) {
        val bar = size.width * 0.3f
        drawRoundRect(color, topLeft = Offset(size.width * 0.12f, 0f), size = Size(bar, size.height), cornerRadius = CornerRadius(bar / 4))
        drawRoundRect(color, topLeft = Offset(size.width * 0.58f, 0f), size = Size(bar, size.height), cornerRadius = CornerRadius(bar / 4))
    }
}

@Composable
private fun StopIcon(modifier: Modifier = Modifier) {
    val color = LocalContentColor.current
    Canvas(modifier) { drawRoundRect(color, cornerRadius = CornerRadius(size.width / 6)) }
}

/** Offered on app start when a run was left unfinished (process killed, phone restarted). */
@Composable
fun RecoverRunDialog(
    startedAt: String,
    distanceKm: String,
    onContinue: () -> Unit,
    onSave: () -> Unit,
    onDiscard: () -> Unit,
) {
    var confirmDiscard by remember { mutableStateOf(false) }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(R.string.recover_discard_confirm_title)) },
            text = { Text(stringResource(R.string.recover_discard_confirm_text)) },
            confirmButton = { TextButton(onClick = onDiscard) { Text(stringResource(R.string.recover_discard)) } },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(R.string.run_stop_confirm_no)) } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = { }, // a decision is needed; tapping outside does nothing
        title = { Text(stringResource(R.string.recover_title)) },
        text = { Text(stringResource(R.string.recover_text, startedAt, distanceKm)) },
        confirmButton = { TextButton(onClick = onContinue) { Text(stringResource(R.string.recover_continue)) } },
        dismissButton = {
            Row {
                TextButton(onClick = { confirmDiscard = true }) { Text(stringResource(R.string.recover_discard)) }
                TextButton(onClick = onSave) { Text(stringResource(R.string.recover_save)) }
            }
        },
    )
}
