package dev.placeholder.running.summary

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import dev.placeholder.running.core.analysis.LatLon
import dev.placeholder.running.core.analysis.PaceScale
import dev.placeholder.running.core.analysis.RunAnalysis
import dev.placeholder.running.core.analysis.coloredStretches
import dev.placeholder.running.map.DarkStyleTweaks
import dev.placeholder.running.map.MapConfig
import dev.placeholder.running.map.rememberMapViewWithLifecycle
import org.maplibre.android.camera.CameraUpdateFactory
import dev.placeholder.running.core.location.Geo
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import dev.placeholder.running.map.setStyleOrFallback
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/**
 * The run's route on a still map: one short line piece per pair of points, coloured by pace,
 * on top of a casing line per segment (so pauses leave a gap), with start, finish and km markers.
 * In the scrolling summary the map is still ([interactive] false); the full-screen map
 * can be zoomed and moved, and [fitRequests] brings the whole route back.
 */
@Composable
fun RouteMap(
    analysis: RunAnalysis,
    paceScale: PaceScale?,
    darkTheme: Boolean,
    modifier: Modifier = Modifier,
    interactive: Boolean = false,
    fitRequests: Int = 0,
    /** The map, once ready: the summary drives it with its own two-finger gestures. */
    onReady: (MapLibreMap) -> Unit = {},
) {
    val mapView = rememberMapViewWithLifecycle()
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    // Until the style and route are drawn, a spinner shows the map is coming (without it
    // there was no way to tell whether it was still loading).
    var loaded by remember { mutableStateOf(false) }
    val customStyle = dev.placeholder.running.map.LocalCustomMapStyle.current

    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            m.uiSettings.apply {
                setAllGesturesEnabled(false)
                if (interactive) {
                    // Zoom and move only: no rotation or tilt, so north stays up and no compass is needed.
                    isZoomGesturesEnabled = true
                    isScrollGesturesEnabled = true
                    isDoubleTapGesturesEnabled = true
                }
                isAttributionEnabled = false // the screen shows the credits (MapConfig.attributions)
                isLogoEnabled = false
                isCompassEnabled = false
            }
            map = m
            onReady(m)
        }
    }

    LaunchedEffect(map, analysis, darkTheme, customStyle) {
        val m = map ?: return@LaunchedEffect
        val styleUrl = MapConfig.styleUrl(darkTheme, customStyle)
        m.setStyleOrFallback(mapView, styleUrl, darkTheme) { style, fallback ->
            if (!fallback && styleUrl == MapConfig.STYLE_URL_DARK) DarkStyleTweaks.applyTo(style)
            addRoute(style, analysis, paceScale, darkTheme)
            routeBounds(analysis)?.let { m.moveCamera(CameraUpdateFactory.newLatLngBounds(it, ROUTE_PADDING_PX)) }
            loaded = true
        }
    }

    LaunchedEffect(fitRequests) {
        if (fitRequests == 0) return@LaunchedEffect
        val m = map ?: return@LaunchedEffect
        routeBounds(analysis)?.let { m.animateCamera(CameraUpdateFactory.newLatLngBounds(it, ROUTE_PADDING_PX)) }
    }

    Box(modifier) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())
        if (!loaded) CircularProgressIndicator(Modifier.align(Alignment.Center).testTag("route_map_loading"))
    }
}

/**
 * Two-finger pinch and move, for a map inside a scrolling page: with one finger nothing is
 * consumed, so the page scrolls as usual; with two, the gesture belongs to the map. [onGesture]
 * gets the centroid (px), the move (px) and the zoom factor since the last event.
 */
suspend fun PointerInputScope.detectTwoFingerTransform(onGesture: (centroid: Offset, pan: Offset, zoom: Float) -> Unit) =
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        do {
            val event = awaitPointerEvent()
            if (event.changes.count { it.pressed } >= 2) {
                val zoom = event.calculateZoom()
                val pan = event.calculatePan()
                if (zoom != 1f || pan != Offset.Zero) onGesture(event.calculateCentroid(useCurrent = true), pan, zoom)
                event.changes.forEach { if (it.positionChanged()) it.consume() }
            }
        } while (event.changes.any { it.pressed })
    }

private const val ROUTE_PADDING_PX = 80

/**
 * Null for a route the map cannot show: a run imported before GPX import checked coordinates can
 * hold a point like latitude 95, and LatLng throws for it (the summary crashed every time).
 */
internal fun routeBounds(analysis: RunAnalysis): LatLngBounds? = analysis.bounds?.takeIf { b ->
    Geo.isValid(b.south, b.west) && Geo.isValid(b.north, b.east)
}?.let { b ->
    LatLngBounds.Builder()
        .include(LatLng(b.south, b.west))
        .include(LatLng(b.north, b.east))
        .build()
}

private fun LatLon.point(): Point = Point.fromLngLat(longitude, latitude)

private fun addRoute(style: Style, analysis: RunAnalysis, scale: PaceScale?, darkTheme: Boolean) {
    // Casing: one line per segment, so nothing is drawn across a pause.
    val casing = FeatureCollection.fromFeatures(
        analysis.segments.filter { it.size >= 2 }.map { seg -> Feature.fromGeometry(LineString.fromLngLats(seg.map { it.point() })) },
    )
    val bins = 12
    val pieces = FeatureCollection.fromFeatures(
        coloredStretches(analysis, scale, bins).map { stretch ->
            Feature.fromGeometry(LineString.fromLngLats(stretch.points.map { it.point() })).also {
                val color = stretch.bin?.let { b -> PaceColors.color((b + 0.5) / bins) } ?: PaceColors.unknown
                it.addStringProperty("c", PaceColors.hex(color))
            }
        },
    )
    val ends = FeatureCollection.fromFeatures(
        listOfNotNull(
            analysis.start?.let { Feature.fromGeometry(it.point()).also { f -> f.addStringProperty("c", START_COLOR) } },
            analysis.finish?.let { Feature.fromGeometry(it.point()).also { f -> f.addStringProperty("c", FINISH_COLOR) } },
        ),
    )
    val kms = FeatureCollection.fromFeatures(
        analysis.kmMarkers.map { m -> Feature.fromGeometry(m.position.point()).also { it.addStringProperty("km", m.km.toString()) } },
    )

    style.addSource(GeoJsonSource(SRC_CASING, casing))
    style.addSource(GeoJsonSource(SRC_PIECES, pieces))
    style.addSource(GeoJsonSource(SRC_ENDS, ends))
    style.addSource(GeoJsonSource(SRC_KMS, kms))

    style.addLayer(
        LineLayer(LAYER_CASING, SRC_CASING).withProperties(
            PropertyFactory.lineColor(PaceColors.casing(darkTheme)),
            PropertyFactory.lineWidth(7f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        ),
    )
    style.addLayer(
        LineLayer(LAYER_PIECES, SRC_PIECES).withProperties(
            PropertyFactory.lineColor(Expression.get("c")),
            PropertyFactory.lineWidth(4.5f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        ),
    )
    style.addLayer(
        CircleLayer(LAYER_KMS, SRC_KMS).withProperties(
            PropertyFactory.circleRadius(9f),
            PropertyFactory.circleColor("#FFFFFF"),
            PropertyFactory.circleStrokeColor("#202020"),
            PropertyFactory.circleStrokeWidth(1.5f),
        ),
    )
    style.addLayer(
        SymbolLayer(LAYER_KM_LABELS, SRC_KMS).withProperties(
            PropertyFactory.textField(Expression.get("km")),
            PropertyFactory.textFont(arrayOf("Noto Sans Regular")), // the only font both styles serve
            PropertyFactory.textSize(11f),
            PropertyFactory.textColor("#202020"),
            PropertyFactory.textAllowOverlap(true),
            PropertyFactory.textIgnorePlacement(true),
        ),
    )
    style.addLayer(
        CircleLayer(LAYER_ENDS, SRC_ENDS).withProperties(
            PropertyFactory.circleRadius(8f),
            PropertyFactory.circleColor(Expression.get("c")),
            PropertyFactory.circleStrokeColor("#FFFFFF"),
            PropertyFactory.circleStrokeWidth(2.5f),
        ),
    )
}

const val START_COLOR = "#2E7D32" // green
const val FINISH_COLOR = "#C62828" // red

private const val SRC_CASING = "route-casing"
private const val SRC_PIECES = "route-pieces"
private const val SRC_ENDS = "route-ends"
private const val SRC_KMS = "route-kms"
private const val LAYER_CASING = "route-casing"
private const val LAYER_PIECES = "route-pieces"
private const val LAYER_ENDS = "route-ends"
private const val LAYER_KMS = "route-kms"
private const val LAYER_KM_LABELS = "route-km-labels"
