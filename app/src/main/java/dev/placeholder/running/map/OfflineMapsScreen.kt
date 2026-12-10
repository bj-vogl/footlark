package dev.placeholder.running.map

import android.graphics.PointF
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.placeholder.running.R
import dev.placeholder.running.core.maps.GeoBox
import dev.placeholder.running.core.maps.OfflineArea
import dev.placeholder.running.ui.BackTopBar
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

fun megabytes(bytes: Long): String = "%.1f MB".format(Locale.ENGLISH, bytes / 1_000_000.0)

/**
 * Settings → Offline maps: saved areas with their size, and saving a new
 * one. Nothing downloads without a tap.
 */
@Composable
fun OfflineMapsScreen(
    styleUrl: String,
    /** Where the user has run, newest last, for the proposed area. */
    loadPlaces: suspend () -> List<dev.placeholder.running.core.analysis.LatLon>,
    onBack: () -> Unit,
    nowMillis: () -> Long = System::currentTimeMillis,
) {
    val context = LocalContext.current
    val maps = remember { OfflineMaps(context) }
    val scope = rememberCoroutineScope()
    val areas = remember { mutableStateListOf<SavedArea>() }
    var picking by remember { mutableStateOf(false) }
    var proposed by remember { mutableStateOf<GeoBox?>(null) }
    // The current map data version, when online; areas saved with an older one are offered an update.
    var currentVersion by remember { mutableStateOf<String?>(null) }
    var updating by remember { mutableStateOf<Long?>(null) }
    var updateProgress by remember { mutableStateOf<DownloadProgress?>(null) }
    suspend fun reload() {
        areas.clear()
        areas += maps.list().sortedByDescending { it.savedAtMillis }
    }
    LaunchedEffect(Unit) {
        reload()
        proposed = OfflineArea.proposed(loadPlaces())
        currentVersion = TileVersion.current(dev.placeholder.running.RunningApp.httpClient)
    }

    if (picking) {
        AreaPicker(
            styleUrl = styleUrl,
            proposed = proposed,
            maps = maps,
            nowMillis = nowMillis,
            onDone = {
                picking = false
                scope.launch { reload() }
            },
        )
        return
    }

    Scaffold(topBar = { BackTopBar(stringResource(R.string.offline_title), onBack) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.offline_explain), style = MaterialTheme.typography.bodyMedium)
            Button(onClick = { picking = true }, modifier = Modifier.fillMaxWidth().testTag("offline_save")) {
                Text(stringResource(R.string.offline_save_area))
            }
            if (areas.isEmpty()) Text(stringResource(R.string.offline_none), style = MaterialTheme.typography.bodyMedium)
            val fmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
            areas.forEach { a ->
                Card(Modifier.fillMaxWidth().testTag("offline_area")) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(a.name.ifBlank { stringResource(R.string.offline_unnamed) }, style = MaterialTheme.typography.titleMedium)
                            Text(
                                stringResource(
                                    if (a.complete) R.string.offline_area_line else R.string.offline_area_incomplete,
                                    "%.0f × %.0f km".format(Locale.ENGLISH, a.box.widthKm, a.box.heightKm),
                                    megabytes(a.bytes),
                                    Instant.ofEpochMilli(a.savedAtMillis).atZone(ZoneId.systemDefault()).format(fmt),
                                ),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            val outdated = currentVersion != null && a.tilesVersion != null && a.tilesVersion != currentVersion
                            if (outdated && updating == null) {
                                // User-started only (OpenFreeMap ToS): the same area again, then the old one goes.
                                TextButton(onClick = {
                                    updating = a.id
                                    scope.launch {
                                        maps.download(a.box, a.styleUrl, a.name, context.resources.displayMetrics.density, nowMillis(), currentVersion)
                                            .collect { updateProgress = it }
                                        if (updateProgress?.complete == true) maps.delete(a.id)
                                        updating = null
                                        updateProgress = null
                                        reload()
                                    }
                                }, modifier = Modifier.testTag("offline_update")) { Text(stringResource(R.string.offline_update)) }
                            }
                            TextButton(onClick = { scope.launch { maps.delete(a.id); reload() } }, enabled = updating == null) { Text(stringResource(R.string.offline_delete)) }
                        }
                    }
                    if (currentVersion != null && a.tilesVersion != null && a.tilesVersion != currentVersion) {
                        Text(
                            if (updating == a.id) {
                                updateProgress?.let { stringResource(R.string.offline_progress, it.done, it.required, megabytes(it.bytes)) } ?: stringResource(R.string.offline_updating)
                            } else {
                                stringResource(R.string.offline_outdated)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                        )
                    }
                }
            }
        }
    }
}

/** The map with a fixed frame: what is inside the frame is the area to save. */
@Composable
private fun AreaPicker(styleUrl: String, proposed: GeoBox?, maps: OfflineMaps, nowMillis: () -> Long, onDone: () -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val mapView = rememberMapViewWithLifecycle()
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var box by remember { mutableStateOf<GeoBox?>(null) }
    var progress by remember { mutableStateOf<DownloadProgress?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    // Measured detail (average zoom-14 tile) for the area it was measured on; null before measuring.
    var measuredFor by remember { mutableStateOf<GeoBox?>(null) }
    var measuredZ14 by remember { mutableStateOf<Long?>(null) }
    var measuring by remember { mutableStateOf(false) }
    var shrunk by remember { mutableStateOf<GeoBox?>(null) }
    val scope = rememberCoroutineScope()
    val inset = 32.dp
    val insetPx = with(density) { inset.toPx() }

    DisposableEffect(mapView) {
        mapView.getMapAsync { m ->
            m.uiSettings.isAttributionEnabled = false
            m.uiSettings.isLogoEnabled = false
            m.setStyle(Style.Builder().fromUri(styleUrl)) {
                proposed?.let { p ->
                    m.moveCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.from(p.north, p.east, p.south, p.west), insetPx.toInt()))
                    // The frame has the screen's shape: fitting a square shows more above and below.
                    // Zoom in until what the frame shows is within the limits.
                    repeat(40) {
                        val framed = frameBox(m, mapView.width.toFloat(), mapView.height.toFloat(), insetPx)
                        if (framed == null || OfflineArea.allowed(framed)) return@repeat
                        m.moveCamera(CameraUpdateFactory.zoomBy(0.05))
                    }
                }
            }
            m.addOnCameraIdleListener {
                val framed = frameBox(m, mapView.width.toFloat(), mapView.height.toFloat(), insetPx)
                // The map reports positions with tiny differences after moving it in code: compare loosely.
                if (framed == null || measuredFor?.let { sameArea(it, framed) } != true) {
                    shrunk = null
                    measuredFor = null
                }
                box = framed
            }
            map = m
        }
        onDispose { job?.cancel() }
    }

    Scaffold(topBar = { BackTopBar(stringResource(R.string.offline_pick_title), onDone) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())
                // A square frame, centred: areas are squares (about 70 × 70 km at most), whatever the screen's shape.
                Box(
                    Modifier.align(Alignment.Center).padding(inset).fillMaxWidth().aspectRatio(1f, matchHeightConstraintsFirst = true)
                        .border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp)),
                )
            }
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val b = box
                val tiles = b?.let { OfflineArea.tileCount(it) }
                val allowed = b != null && OfflineArea.allowed(b)
                val p = progress
                when {
                    p != null -> {
                        LinearProgressIndicator(
                            progress = { if (p.required > 0) (p.done.toFloat() / p.required).coerceIn(0f, 1f) else 0f },
                            modifier = Modifier.fillMaxWidth().height(6.dp),
                        )
                        Text(
                            when {
                                p.error != null -> stringResource(R.string.offline_failed, p.error)
                                p.complete -> stringResource(R.string.offline_done, megabytes(p.bytes))
                                else -> stringResource(R.string.offline_progress, p.done, p.required, megabytes(p.bytes))
                            },
                            modifier = Modifier.testTag("offline_progress"),
                        )
                    }
                    measuring -> Text(stringResource(R.string.offline_measuring), modifier = Modifier.testTag("offline_measuring"))
                    b == null -> Text(stringResource(R.string.offline_move_map))
                    shrunk != null && measuredZ14 != null -> Text(
                        stringResource(R.string.offline_shrunk, "%.0f × %.0f km".format(Locale.ENGLISH, b.widthKm, b.heightKm), megabytes(OfflineArea.estimatedBytes(b, measuredZ14!!))),
                        modifier = Modifier.testTag("offline_shrunk"),
                    )
                    !allowed -> Text(
                        stringResource(R.string.offline_too_large, "%.0f × %.0f km".format(Locale.ENGLISH, b.widthKm, b.heightKm)),
                        color = MaterialTheme.colorScheme.error,
                    )
                    else -> Text(
                        stringResource(R.string.offline_estimate, "%.0f × %.0f km".format(Locale.ENGLISH, b.widthKm, b.heightKm), tiles ?: 0, megabytes(OfflineArea.estimatedBytes(b))),
                        modifier = Modifier.testTag("offline_estimate"),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (p?.complete == true || p?.error != null) {
                        Button(onClick = onDone, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.offline_close)) }
                    } else {
                        androidx.compose.material3.OutlinedButton(
                            onClick = {
                                val m = map ?: return@OutlinedButton
                                val w = mapView.width.toFloat()
                                val h = mapView.height.toFloat()
                                // Zoom out while the framed area stays within the limits, then keep the last allowed step.
                                repeat(200) {
                                    m.moveCamera(CameraUpdateFactory.zoomBy(-0.02))
                                    val framed = frameBox(m, w, h, insetPx)
                                    if (framed == null || !OfflineArea.allowed(framed)) {
                                        m.moveCamera(CameraUpdateFactory.zoomBy(0.02))
                                        box = frameBox(m, w, h, insetPx)
                                        return@OutlinedButton
                                    }
                                }
                            },
                            enabled = p == null,
                            modifier = Modifier.weight(1f).testTag("offline_largest"),
                        ) { Text(stringResource(R.string.offline_largest)) }
                        Button(
                            onClick = {
                                val area = b ?: return@Button
                                job = scope.launch {
                                    val client = dev.placeholder.running.RunningApp.httpClient
                                    val version = if (styleUrl.startsWith("https://tiles.openfreemap.org/")) TileVersion.current(client) else null
                                    // Measure first, unless this very frame was measured and fits.
                                    var z14 = if (measuredFor?.let { sameArea(it, area) } == true) measuredZ14 else null
                                    var fitted: GeoBox? = null
                                    if (z14 == null && version != null) {
                                        // Measure, shrink, and measure the smaller area again: its mix of centre and
                                        // suburbs differs (Berlin: 68 km measured lighter than the 42 km it shrank to).
                                        measuring = true
                                        var target = area
                                        repeat(3) {
                                            val avg = TileSampler.averageZ14Bytes(client, version, OfflineArea.sampleTiles(target)) ?: return@repeat
                                            z14 = maxOf(OfflineArea.plannedZ14Bytes(avg), z14 ?: 0L)
                                            val next = OfflineArea.fitTo(target, z14!!)
                                            fitted = next
                                            if (next.widthKm >= minOf(target.widthKm, target.heightKm) - 0.5) return@repeat
                                            target = next
                                        }
                                        measuring = false
                                    } else {
                                        fitted = z14?.let { OfflineArea.fitTo(area, it) }
                                    }
                                    // Shrink once per measurement; a frame that was already fitted to it downloads as it is.
                                    val alreadyFitted = measuredFor?.let { sameArea(it, area) } == true
                                    val fit = fitted
                                    if (!alreadyFitted && fit != null && fit.widthKm < minOf(area.widthKm, area.heightKm) - 0.5) {
                                        // Too much detail for 50 MB: show the largest area that fits and ask again.
                                        val m = map ?: return@launch
                                        val w = mapView.width.toFloat()
                                        val h = mapView.height.toFloat()
                                        val side = minOf(w, h) - 2 * insetPx
                                        val padX = ((w - side) / 2).toInt()
                                        val padY = ((h - side) / 2).toInt()
                                        m.moveCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.from(fit.north, fit.east, fit.south, fit.west), padX, padY, padX, padY))
                                        val framed = frameBox(m, w, h, insetPx)
                                        box = framed
                                        measuredFor = framed
                                        measuredZ14 = z14
                                        shrunk = framed
                                        return@launch
                                    }
                                    shrunk = null
                                    maps.download(area, styleUrl, "%.2f, %.2f".format(Locale.ENGLISH, area.center.latitude, area.center.longitude), context.resources.displayMetrics.density, nowMillis(), version)
                                        .collect { progress = it }
                                }
                            },
                            enabled = allowed && p == null && !measuring,
                            modifier = Modifier.weight(1f).testTag("offline_download"),
                        ) { Text(stringResource(R.string.offline_download)) }
                    }
                }
            }
        }
    }
}

/** The area inside the square frame: centred in the [w] × [h] map, [inset] from its shorter sides. */
private fun frameBox(m: MapLibreMap, w: Float, h: Float, inset: Float): GeoBox? {
    val side = minOf(w, h) - 2 * inset
    if (side <= 0) return null
    val left = (w - side) / 2
    val top = (h - side) / 2
    val nw = m.projection.fromScreenLocation(PointF(left, top))
    val se = m.projection.fromScreenLocation(PointF(left + side, top + side))
    return runCatching { GeoBox(se.latitude, nw.longitude, nw.latitude, se.longitude) }.getOrNull()
}

/** The same area within 1 % of its size (the map's positions differ slightly after moving it in code). */
private fun sameArea(a: GeoBox, b: GeoBox): Boolean {
    val tol = 0.01 * maxOf(a.north - a.south, a.east - a.west)
    return kotlin.math.abs(a.north - b.north) < tol && kotlin.math.abs(a.south - b.south) < tol &&
        kotlin.math.abs(a.east - b.east) < tol && kotlin.math.abs(a.west - b.west) < tol
}
