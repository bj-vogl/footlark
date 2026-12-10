package dev.placeholder.running.map

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style

/**
 * A plain background with no map data, built into the app. Used when the map style cannot load
 * (no connection and no saved area here), so the blue dot, the track and the route still show
 * (first-run test without network, emulator 2026-11-25: without it the screen stayed empty).
 */
fun fallbackStyle(dark: Boolean): Style.Builder = Style.Builder().fromJson(
    """{"version":8,"name":"offline-fallback","sources":{},"layers":[{"id":"background","type":"background","paint":{"background-color":"${if (dark) "#1c1c1e" else "#efe9e1"}"}}]}""",
)

/** A style from the network or from a saved area loads well within this; offline, MapLibre just waits. */
const val STYLE_TIMEOUT_MILLIS = 4_000L

/**
 * Loads [url]; if MapLibre reports a failure, or the style has not loaded after
 * [STYLE_TIMEOUT_MILLIS] (offline, MapLibre waits for the network instead of failing; found in
 * the emulator, 2026-11-25), loads [fallbackStyle]. [onLoaded] gets the style and whether it is
 * the fallback.
 */
fun MapLibreMap.setStyleOrFallback(mapView: MapView, url: String, dark: Boolean, onLoaded: (Style, Boolean) -> Unit) {
    var done = false
    val handler = android.os.Handler(android.os.Looper.getMainLooper())
    lateinit var listener: MapView.OnDidFailLoadingMapListener
    fun fallBack() {
        mapView.removeOnDidFailLoadingMapListener(listener)
        handler.removeCallbacksAndMessages(null)
        if (!done) {
            done = true
            setStyle(fallbackStyle(dark)) { onLoaded(it, true) }
        }
    }
    listener = MapView.OnDidFailLoadingMapListener { fallBack() }
    mapView.addOnDidFailLoadingMapListener(listener)
    handler.postDelayed({ fallBack() }, STYLE_TIMEOUT_MILLIS)
    setStyle(Style.Builder().fromUri(url)) { style ->
        mapView.removeOnDidFailLoadingMapListener(listener)
        handler.removeCallbacksAndMessages(null)
        if (!done) {
            done = true
            onLoaded(style, false)
        }
    }
}

/** True while the phone has a network; changes when it comes and goes (ACCESS_NETWORK_STATE). */
@Composable
fun rememberNetworkAvailable(): Boolean {
    val context = LocalContext.current
    val cm = remember { context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager }
    var available by remember { mutableStateOf(cm.activeNetwork != null) }
    DisposableEffect(cm) {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { available = true }
            override fun onLost(network: Network) { available = cm.activeNetwork != null && cm.activeNetwork != network }
        }
        cm.registerDefaultNetworkCallback(callback)
        onDispose { cm.unregisterNetworkCallback(callback) }
    }
    return available
}
