package dev.placeholder.running.map

import androidx.compose.runtime.staticCompositionLocalOf

/** The user's own map style URL from Settings; null = OpenFreeMap. Provided by AppRoot. */
val LocalCustomMapStyle = staticCompositionLocalOf<String?> { null }

/**
 * Map source settings. The style URL is a user setting (kept configurable so the
 * app is not tied to one service).
 */
object MapConfig {
    const val STYLE_URL_LIGHT = "https://tiles.openfreemap.org/styles/liberty"

    /**
     * OpenFreeMap "Dark" (fork of OpenMapTiles Dark Matter). Not on OpenFreeMap's Quick Start page
     * yet and still unmodified upstream work, so it may change (checked 2026-11-24).
     */
    const val STYLE_URL_DARK = "https://tiles.openfreemap.org/styles/dark"

    /** A custom style is used for light and dark alike; the dark tweaks only touch OpenFreeMap Dark. */
    fun styleUrl(darkTheme: Boolean, custom: String? = null) = custom ?: if (darkTheme) STYLE_URL_DARK else STYLE_URL_LIGHT

    /** Zoom used when the map centres on the runner: streets and paths are readable. */
    const val FOLLOW_ZOOM = 16.0

    /**
     * Neither style JSON carries attribution, so the app shows it itself.
     * Required by the OSM Liberty / OpenMapTiles licence and by OpenStreetMap's ODbL.
     */
    val attributions = listOf(
        Attribution("OpenFreeMap", "https://openfreemap.org"),
        Attribution("© OpenMapTiles", "https://www.openmaptiles.org/"),
        Attribution("© OpenStreetMap contributors", "https://www.openstreetmap.org/copyright"),
    )

    data class Attribution(val text: String, val url: String)
}
