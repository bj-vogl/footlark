package dev.placeholder.running.map

import android.annotation.SuppressLint
import android.location.Location
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.placeholder.running.core.location.LocationFix
import dev.placeholder.running.core.recording.TrackPoint
import dev.placeholder.running.core.exploration.Square
import dev.placeholder.running.core.exploration.Squares
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.LocationComponentConstants
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.MultiLineString
import org.maplibre.geojson.Polygon

/**
 * MapLibre's [MapView] wrapped for Compose (AndroidView, not the pre-1.0 MapLibre Compose library, which still expects breaking changes).
 *
 * The blue dot is fed from the app's own GPS source with `forceLocationUpdate`;
 * MapLibre's built-in location engine stays off.
 *
 * @param styleUrl map style; changing it swaps the style and keeps the camera and blue dot
 * @param recenterRequests increments each time the user taps "centre on me"
 * @param northRequests increments each time the user taps the compass: the map turns to north
 *   and keeps following the position if it did before
 * @param onBearingChanged the map's rotation in degrees (0 = north up), after every camera move
 * @param track the run being recorded, drawn as a line under the blue dot (one line per segment)
 * @param trackColor, trackCasingColor the line and its outline, as "#RRGGBB"
 */
@Composable
fun MapLibreMap(
    styleUrl: String,
    fix: LocationFix?,
    recenterRequests: Int,
    modifier: Modifier = Modifier,
    track: List<TrackPoint> = emptyList(),
    trackColor: String = "#1A73E8",
    trackCasingColor: String = "#FFFFFF",
    /** Claimed exploration squares, drawn as a light fill under everything else. */
    squares: List<Square> = emptyList(),
    /** This week's target squares, outlined. */
    targetSquares: List<Square> = emptyList(),
    squareColor: String = "#1A73E8",
    targetColor: String = "#E8711A",
    /** True while only the built-in plain background shows (no connection, no saved area). */
    onBaseMapMissing: (Boolean) -> Unit = {},
    northRequests: Int = 0,
    onBearingChanged: (Double) -> Unit = {},
) {
    val currentOnBearingChanged by rememberUpdatedState(onBearingChanged)
    val currentTrack by rememberUpdatedState(track)
    val currentSquares by rememberUpdatedState(squares)
    val currentTargets by rememberUpdatedState(targetSquares)
    val context = LocalContext.current
    val mapView = rememberMapViewWithLifecycle()
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var styleLoaded by remember { mutableStateOf(false) }
    var centredOnce by remember { mutableStateOf(false) }

    DisposableEffect(mapView) {
        mapView.getMapAsync { maplibreMap ->
            maplibreMap.uiSettings.apply {
                // The style has no attribution text, so MapLibre's "i" button would be empty;
                // the screen draws the required credits itself (see MapConfig.attributions).
                isAttributionEnabled = false
                isLogoEnabled = false
                // MapLibre's compass sat under the screen's top row;
                // the screen draws its own compass button below that row instead.
                isCompassEnabled = false
            }
            maplibreMap.addOnCameraMoveListener { currentOnBearingChanged(maplibreMap.cameraPosition.bearing) }
            map = maplibreMap
        }
        onDispose { }
    }

    val online = rememberNetworkAvailable()
    var usingFallback by remember { mutableStateOf(false) }
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    // Reloads when the connection comes back while only the fallback shows.
    LaunchedEffect(map, styleUrl, online && usingFallback) {
        val m = map ?: return@LaunchedEffect
        m.setStyleOrFallback(mapView, styleUrl, dark) { style, fallback ->
            usingFallback = fallback
            onBaseMapMissing(fallback)
            // Activated once; MapLibre re-adds the dot's layers itself after later style changes.
            if (!fallback && styleUrl == MapConfig.STYLE_URL_DARK) DarkStyleTweaks.applyTo(style)
            addSquareLayers(style, squareColor, targetColor)
            style.getSourceAs<GeoJsonSource>(SRC_SQUARES)?.setGeoJson(outlineFeatures(currentSquares))
            style.getSourceAs<GeoJsonSource>(SRC_TARGETS)?.setGeoJson(squareFeatures(currentTargets))
            addTrackLayers(style, trackColor, trackCasingColor)
            style.getSourceAs<GeoJsonSource>(SRC_TRACK)?.setGeoJson(trackFeatures(currentTrack))
            if (!m.locationComponent.isLocationComponentActivated) enableLocationDot(context, m, style)
            styleLoaded = true
        }
    }

    LaunchedEffect(map, styleLoaded, fix) {
        val m = map ?: return@LaunchedEffect
        val f = fix ?: return@LaunchedEffect
        if (!styleLoaded) return@LaunchedEffect
        m.locationComponent.forceLocationUpdate(f.toAndroidLocation())
        if (!centredOnce) {
            m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(f.latitude, f.longitude), MapConfig.FOLLOW_ZOOM))
            m.locationComponent.cameraMode = CameraMode.TRACKING
            centredOnce = true
        }
    }

    LaunchedEffect(map, styleLoaded, track) {
        val style = map?.style ?: return@LaunchedEffect
        if (!styleLoaded || !style.isFullyLoaded) return@LaunchedEffect // the style callback sets it
        style.getSourceAs<GeoJsonSource>(SRC_TRACK)?.setGeoJson(trackFeatures(track))
    }

    LaunchedEffect(map, styleLoaded, squares, targetSquares) {
        val style = map?.style ?: return@LaunchedEffect
        if (!styleLoaded || !style.isFullyLoaded) return@LaunchedEffect
        // Built off the main thread: 10,000 squares are 10,000 polygons (it must stay smooth).
        val (all, targets) = withContext(Dispatchers.Default) { outlineFeatures(squares) to squareFeatures(targetSquares) }
        style.getSourceAs<GeoJsonSource>(SRC_SQUARES)?.setGeoJson(all)
        style.getSourceAs<GeoJsonSource>(SRC_TARGETS)?.setGeoJson(targets)
    }

    LaunchedEffect(recenterRequests) {
        if (recenterRequests == 0) return@LaunchedEffect
        val m = map ?: return@LaunchedEffect
        val f = fix ?: return@LaunchedEffect
        if (!styleLoaded) return@LaunchedEffect
        m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(f.latitude, f.longitude), MapConfig.FOLLOW_ZOOM))
        m.locationComponent.cameraMode = CameraMode.TRACKING
    }

    LaunchedEffect(northRequests) {
        if (northRequests == 0) return@LaunchedEffect
        val m = map ?: return@LaunchedEffect
        // Every programmatic camera move switches position-following off (MapLibre 13.7.1:
        // notifyDeveloperAnimationListeners -> setCameraMode(NONE)), so the mode is restored afterwards.
        val mode = if (m.locationComponent.isLocationComponentActivated) m.locationComponent.cameraMode else null
        m.animateCamera(CameraUpdateFactory.bearingTo(0.0), NORTH_ANIMATION_MS, object : MapLibreMap.CancelableCallback {
            override fun onFinish() {
                if (mode != null && mode != CameraMode.NONE) m.locationComponent.cameraMode = mode
            }
            // Cancelled by the user's own gesture: they took over the camera, so following stays off.
            override fun onCancel() {}
        })
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

private const val NORTH_ANIMATION_MS = 400

private const val SRC_SQUARES = "squares"
private const val SRC_TARGETS = "target-squares"
private const val LAYER_SQUARES = "squares-outline"
private const val LAYER_TARGETS = "target-squares-line"

/**
 * Square outlines above the map (thin lines hide nothing; under the map's labels they were covered
 * by roads and buildings, emulator 2026-11-25), below the track and the blue dot: added before them.
 */
private fun addSquareLayers(style: Style, color: String, targetColor: String) {
    if (style.getSource(SRC_SQUARES) == null) style.addSource(GeoJsonSource(SRC_SQUARES))
    if (style.getSource(SRC_TARGETS) == null) style.addSource(GeoJsonSource(SRC_TARGETS))
    val below = listOf(LocationComponentConstants.ACCURACY_LAYER, LocationComponentConstants.SHADOW_LAYER).firstOrNull { style.getLayer(it) != null }
    val layers = listOf(
        // Lines only, no fill: the map keeps its colours.
        LineLayer(LAYER_SQUARES, SRC_SQUARES).withProperties(
            PropertyFactory.lineColor(color),
            PropertyFactory.lineWidth(2f),
            PropertyFactory.lineOpacity(0.8f),
        ),
        LineLayer(LAYER_TARGETS, SRC_TARGETS).withProperties(
            PropertyFactory.lineColor(targetColor),
            PropertyFactory.lineWidth(3f),
            PropertyFactory.lineDasharray(arrayOf(2f, 1.5f)),
        ),
    )
    for (layer in layers) {
        if (style.getLayer(layer.id) != null) continue
        if (below != null) style.addLayerBelow(layer, below) else style.addLayer(layer)
    }
}

/** The claimed area's outline as one multi-line feature (Squares.outline). */
internal fun outlineFeatures(squares: List<Square>): FeatureCollection = FeatureCollection.fromFeatures(
    listOf(
        Feature.fromGeometry(
            MultiLineString.fromLngLats(
                Squares.outline(squares.toSet()).map { (a, b) ->
                    listOf(Point.fromLngLat(a.longitude, a.latitude), Point.fromLngLat(b.longitude, b.latitude))
                },
            ),
        ),
    ),
)

/** One polygon per square. */
internal fun squareFeatures(squares: List<Square>): FeatureCollection = FeatureCollection.fromFeatures(
    squares.map { s ->
        val (sw, ne) = s.bounds()
        val ring = listOf(
            Point.fromLngLat(sw.longitude, sw.latitude),
            Point.fromLngLat(ne.longitude, sw.latitude),
            Point.fromLngLat(ne.longitude, ne.latitude),
            Point.fromLngLat(sw.longitude, ne.latitude),
            Point.fromLngLat(sw.longitude, sw.latitude),
        )
        Feature.fromGeometry(Polygon.fromLngLats(listOf(ring)))
    },
)

private const val SRC_TRACK = "live-track"
private const val LAYER_TRACK = "live-track-line"
private const val LAYER_TRACK_CASING = "live-track-casing"

/** Adds the live line's source and layers, below the blue dot if it is already there. */
private fun addTrackLayers(style: Style, color: String, casing: String) {
    if (style.getSource(SRC_TRACK) == null) style.addSource(GeoJsonSource(SRC_TRACK))
    val below = listOf(LocationComponentConstants.ACCURACY_LAYER, LocationComponentConstants.SHADOW_LAYER)
        .firstOrNull { style.getLayer(it) != null }
    val layers = listOf(
        LineLayer(LAYER_TRACK_CASING, SRC_TRACK).withProperties(
            PropertyFactory.lineColor(casing),
            PropertyFactory.lineWidth(8f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        ),
        LineLayer(LAYER_TRACK, SRC_TRACK).withProperties(
            PropertyFactory.lineColor(color),
            PropertyFactory.lineWidth(5f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        ),
    )
    for (layer in layers) {
        if (style.getLayer(layer.id) != null) continue
        if (below != null) style.addLayerBelow(layer, below) else style.addLayer(layer)
    }
}

/** One line per segment, so no line is drawn across a pause; segments of one point are skipped. */
internal fun trackFeatures(track: List<TrackPoint>): FeatureCollection = FeatureCollection.fromFeatures(
    track.groupBy { it.segment }.values
        .filter { it.size >= 2 }
        .map { seg -> Feature.fromGeometry(LineString.fromLngLats(seg.map { Point.fromLngLat(it.fix.longitude, it.fix.latitude) })) },
)

// The map screen is only shown once precise location is granted (see LocationPermissionStep).
@SuppressLint("MissingPermission")
private fun enableLocationDot(context: android.content.Context, map: MapLibreMap, style: Style) {
    val options = LocationComponentActivationOptions.Builder(context, style)
        .useDefaultLocationEngine(false)
        .build()
    map.locationComponent.apply {
        activateLocationComponent(options)
        isLocationComponentEnabled = true
        renderMode = RenderMode.NORMAL
    }
}

private fun LocationFix.toAndroidLocation(): Location = Location("gps").also { l ->
    l.latitude = latitude
    l.longitude = longitude
    l.time = timeMillis
    accuracyMeters?.let { l.accuracy = it }
    altitudeMeters?.let { l.altitude = it }
    speedMetersPerSecond?.let { l.speed = it }
    bearingDegrees?.let { l.bearing = it }
}

/** A MapView that follows the screen's lifecycle (start, resume, pause, stop, destroy). */
@Composable
fun rememberMapViewWithLifecycle(): MapView {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember { MapView(context).apply { onCreate(null) } }
    DisposableEffect(lifecycle, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            val state = lifecycle.currentState
            if (state.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
            if (state.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
            mapView.onDestroy()
        }
    }
    return mapView
}
