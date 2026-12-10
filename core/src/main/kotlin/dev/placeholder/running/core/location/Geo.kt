package dev.placeholder.running.core.location

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object Geo {
    /** Mean Earth radius in metres (IUGG), the usual value for haversine distances. */
    const val EARTH_RADIUS_M = 6_371_008.8

    /** Great-circle distance in metres between two WGS84 positions (haversine formula). */
    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dPhi = Math.toRadians(lat2 - lat1)
        val dLambda = Math.toRadians(lon2 - lon1)
        val a = sin(dPhi / 2).let { it * it } + cos(phi1) * cos(phi2) * sin(dLambda / 2).let { it * it }
        return 2 * EARTH_RADIUS_M * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    fun distanceMeters(a: LocationFix, b: LocationFix): Double =
        distanceMeters(a.latitude, a.longitude, b.latitude, b.longitude)

    /**
     * A position on Earth: latitude within ±90°, longitude within ±180°. NaN fails both. The map
     * (MapLibre's LatLng) throws for anything else, so imported files are checked with this (S-04).
     */
    fun isValid(lat: Double, lon: Double): Boolean = lat in -90.0..90.0 && lon in -180.0..180.0
}
