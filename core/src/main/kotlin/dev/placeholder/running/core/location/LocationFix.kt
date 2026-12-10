package dev.placeholder.running.core.location

/** One position from the GPS, independent of Android's `Location` class. */
data class LocationFix(
    val latitude: Double,
    val longitude: Double,
    /** Horizontal accuracy radius in metres (68 % confidence), or null if unknown. */
    val accuracyMeters: Float?,
    /** Wall-clock time of the fix in milliseconds since the epoch. */
    val timeMillis: Long,
    val altitudeMeters: Double? = null,
    val speedMetersPerSecond: Float? = null,
    val bearingDegrees: Float? = null,
)

/** Satellites the GPS chip currently sees and how many of them it used for the last fix. */
data class SatelliteStatus(
    val visible: Int,
    val usedInFix: Int,
)
