package dev.placeholder.running.map

import androidx.compose.material3.SmallFloatingActionButton
import dev.placeholder.running.nav.SettingsIcon
import dev.placeholder.running.nav.CompassIcon
import androidx.compose.ui.draw.rotate
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.foundation.background
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.placeholder.running.R
import dev.placeholder.running.core.location.GpsReadiness
import kotlin.math.roundToInt

@Composable
fun MapScreen(
    viewModel: MapViewModel,
    showNotificationPrompt: Boolean,
    onAllowNotifications: () -> Unit,
    onDismissNotifications: () -> Unit,
    onOpenLocationSettings: () -> Unit,
    /** Start button, or the live panel while a run is recorded. */
    runControls: @Composable () -> Unit = {},
    onOpenSettings: (() -> Unit)? = null,
    /** The run being recorded, drawn live on the map. */
    liveTrack: List<dev.placeholder.running.core.recording.TrackPoint> = emptyList(),
    /** Claimed squares and this week's targets; empty when exploration is off. */
    squares: List<dev.placeholder.running.core.exploration.Square> = emptyList(),
    targetSquares: List<dev.placeholder.running.core.exploration.Square> = emptyList(),
    /** Opens Settings → Offline maps. */
    onOpenOfflineMaps: () -> Unit = {},
    /** Complete saved map areas, for the "outside your saved areas" note. */
    savedAreas: List<dev.placeholder.running.core.maps.GeoBox> = emptyList(),
    /** "Count steps and cadence?", asked once; never together with the notification card. */
    showStepsPrompt: Boolean = false,
    onAllowSteps: () -> Unit = {},
    onDismissSteps: () -> Unit = {},
) {
    var baseMapMissing by remember { mutableStateOf(false) }
    val online = rememberNetworkAvailable()
    val gps by viewModel.gps.collectAsStateWithLifecycle()
    var recenterRequests by remember { mutableIntStateOf(0) }
    var northRequests by remember { mutableIntStateOf(0) }
    var bearing by remember { mutableDoubleStateOf(0.0) }

    Box(Modifier.fillMaxSize()) {
        // The map draws edge-to-edge behind the system bars; overlays stay inside safeDrawing.
        MapLibreMap(
            styleUrl = MapConfig.styleUrl(isSystemInDarkTheme(), LocalCustomMapStyle.current),
            fix = gps.lastFix,
            recenterRequests = recenterRequests,
            northRequests = northRequests,
            onBearingChanged = { bearing = it },
            modifier = Modifier.fillMaxSize(),
            track = liveTrack,
            trackColor = MaterialTheme.colorScheme.primary.toHex(),
            // A light outline on the light map, a dark one on the dark map: the line stands out on both.
            trackCasingColor = if (isSystemInDarkTheme()) "#202020" else "#FFFFFF",
            squares = squares,
            targetSquares = targetSquares,
            squareColor = MaterialTheme.colorScheme.primary.toHex(),
            targetColor = MaterialTheme.colorScheme.tertiary.toHex(),
            onBaseMapMissing = { baseMapMissing = it },
        )
        StatusBarScrim(Modifier.align(Alignment.TopCenter))

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(12.dp),
        ) {
            Box(Modifier.fillMaxWidth()) {
                GpsStatusChip(gps, Modifier.align(Alignment.Center))
                if (onOpenSettings != null) {
                    val settingsDescription = stringResource(R.string.settings_title)
                    SmallFloatingActionButton(
                        onClick = onOpenSettings,
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .testTag("open_settings")
                            .semantics { contentDescription = settingsDescription },
                    ) {
                        SettingsIcon()
                    }
                }
            }
            // Own compass below the top row (MapLibre's sat behind it).
            // Shown only while the map is turned, like MapLibre's; a tap turns it back to north.
            if (isRotated(bearing)) {
                Spacer(Modifier.size(8.dp))
                val compassDescription = stringResource(R.string.compass_north)
                SmallFloatingActionButton(
                    onClick = { northRequests++ },
                    containerColor = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .align(Alignment.End)
                        .testTag("compass")
                        .semantics { contentDescription = compassDescription },
                ) {
                    CompassIcon(Modifier.rotate(-bearing.toFloat()))
                }
            }
            if (gps.readiness == GpsReadiness.Off) {
                Spacer(Modifier.size(8.dp))
                InfoCard(
                    text = stringResource(R.string.gps_off_explanation),
                    actionLabel = stringResource(R.string.open_location_settings),
                    onAction = onOpenLocationSettings,
                )
            }
            if (gps.slow) {
                Spacer(Modifier.size(8.dp))
                Card(Modifier.fillMaxWidth().testTag("gps_slow_hint")) {
                    Text(
                        stringResource(R.string.gps_slow_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    )
                }
            }
            val fix = gps.lastFix
            val outsideSaved = !online && fix != null && savedAreas.isNotEmpty() &&
                savedAreas.none { it.contains(dev.placeholder.running.core.analysis.LatLon(fix.latitude, fix.longitude)) }
            if (baseMapMissing || outsideSaved) {
                Spacer(Modifier.size(8.dp))
                // Offline: say why the map is empty and what helps; the run itself works anyway.
                InfoCard(
                    text = stringResource(if (outsideSaved && !baseMapMissing) R.string.offline_outside else R.string.offline_no_map),
                    actionLabel = stringResource(R.string.offline_settings_row),
                    onAction = onOpenOfflineMaps,
                )
            }
            Spacer(Modifier.weight(1f))
            if (showNotificationPrompt) {
                InfoCard(
                    text = stringResource(R.string.notification_explanation),
                    actionLabel = stringResource(R.string.allow),
                    onAction = onAllowNotifications,
                    dismissLabel = stringResource(R.string.not_now),
                    onDismiss = onDismissNotifications,
                )
                Spacer(Modifier.size(8.dp))
            } else if (showStepsPrompt) {
                InfoCard(
                    text = stringResource(R.string.steps_prompt),
                    actionLabel = stringResource(R.string.allow),
                    onAction = onAllowSteps,
                    dismissLabel = stringResource(R.string.not_now),
                    onDismiss = onDismissSteps,
                )
                Spacer(Modifier.size(8.dp))
            }
            val recenterDescription = stringResource(R.string.centre_on_me)
            FloatingActionButton(
                onClick = { recenterRequests++ },
                modifier = Modifier
                    .align(Alignment.End)
                    .semantics { contentDescription = recenterDescription },
            ) {
                LocateIcon()
            }
            Spacer(Modifier.size(12.dp))
            runControls()
            Spacer(Modifier.size(8.dp))
            MapAttribution(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun GpsStatusChip(gps: GpsUiState, modifier: Modifier = Modifier) {
    val (label, color) = when (gps.readiness) {
        GpsReadiness.Off -> stringResource(R.string.gps_off) to Color(0xFF9E9E9E)
        GpsReadiness.Searching -> stringResource(R.string.gps_searching) to Color(0xFFE53935)
        GpsReadiness.Weak -> stringResource(R.string.gps_weak) to Color(0xFFFFB300)
        GpsReadiness.Ready -> stringResource(R.string.gps_ready) to Color(0xFF43A047)
    }
    val details = buildList {
        // Accuracy only describes a current fix, so it is hidden while searching or switched off.
        val hasCurrentFix = gps.readiness == GpsReadiness.Ready || gps.readiness == GpsReadiness.Weak
        gps.lastFix?.accuracyMeters?.takeIf { hasCurrentFix }?.let {
            add(stringResource(R.string.gps_accuracy, it.roundToInt()))
        }
        if (gps.satellites.visible > 0) {
            add(pluralStringResource(R.plurals.gps_satellites, gps.satellites.visible, gps.satellites.usedInFix, gps.satellites.visible))
        }
    }.joinToString(" · ")

    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        // Set explicitly: with a translucent colour, Material can't match the surface's content colour.
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 3.dp,
        modifier = modifier.testTag("gps_status"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(color))
            Text(label, style = MaterialTheme.typography.labelLarge)
            if (details.isNotEmpty()) {
                Text(details, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * Required credits for map data and style (see MapConfig.attributions and ASSETS.md):
 * one small line without a box; a soft halo in the background colour keeps it readable on the map.
 */
@Composable
fun MapAttribution(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val linkStyle = TextLinkStyles(SpanStyle(color = colors.onSurface, textDecoration = TextDecoration.Underline))
    val text = buildAnnotatedString {
        MapConfig.attributions.forEachIndexed { i, a ->
            if (i > 0) append("  ")
            withLink(LinkAnnotation.Url(a.url, linkStyle)) { append(a.text) }
        }
    }
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(
            fontSize = 10.sp,
            shadow = Shadow(color = colors.surface, blurRadius = 6f),
        ),
        color = colors.onSurface,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.testTag("map_attribution"),
    )
}

/** Fades the map out behind the status bar, so the clock and icons stay readable. */
@Composable
internal fun StatusBarScrim(modifier: Modifier = Modifier) {
    val surface = MaterialTheme.colorScheme.surface
    val height = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 12.dp
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .background(Brush.verticalGradient(listOf(surface.copy(alpha = 0.85f), surface.copy(alpha = 0f)))),
    )
}

@Composable
private fun InfoCard(
    text: String,
    actionLabel: String,
    onAction: () -> Unit,
    dismissLabel: String? = null,
    onDismiss: (() -> Unit)? = null,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 4.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 8.dp))
            Row(Modifier.align(Alignment.End)) {
                if (dismissLabel != null && onDismiss != null) TextButton(onClick = onDismiss) { Text(dismissLabel) }
                TextButton(onClick = onAction) { Text(actionLabel) }
            }
        }
    }
}

/** "#RRGGBB" for MapLibre's colour properties. */
private fun Color.toHex(): String = "#%06X".format(toArgb() and 0xFFFFFF)

/** True when the map is turned away from north by more than half a degree (either way). */
internal fun isRotated(bearing: Double): Boolean {
    val b = ((bearing % 360) + 360) % 360
    return b > 0.5 && b < 359.5
}
