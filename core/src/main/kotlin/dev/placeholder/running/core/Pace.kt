package dev.placeholder.running.core

/**
 * Pace in seconds per kilometre for [distanceMeters] covered in [durationSeconds].
 * Returns null when no distance has been covered yet, because pace is undefined then.
 */
fun paceSecondsPerKm(distanceMeters: Double, durationSeconds: Long): Double? {
    require(durationSeconds >= 0) { "durationSeconds must not be negative" }
    if (distanceMeters <= 0.0) return null
    return durationSeconds / (distanceMeters / 1000.0)
}

/** Formats a pace in seconds per kilometre as `m:ss`, e.g. 330.0 → "5:30". */
fun formatPace(secondsPerKm: Double): String {
    val total = Math.round(secondsPerKm)
    return "%d:%02d".format(total / 60, total % 60)
}
