package dev.placeholder.running.core

import kotlin.math.roundToLong

/** Display formats (metric units, English). Shared by the live screen and the notification. */
object Format {
    /** "27:31" below one hour, "1:02:05" above. Rounds down to whole seconds, like a stopwatch. */
    fun duration(millis: Long): String {
        val total = (millis.coerceAtLeast(0) / 1000)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    /** Long totals: "45 min", "3 h 05 min", "214 h 57 min" (no seconds; they don't matter at this scale). */
    fun totalDuration(millis: Long): String {
        val minutes = millis.coerceAtLeast(0) / 60_000
        val h = minutes / 60
        val m = minutes % 60
        return if (h == 0L) "$m min" else "$h h %02d min".format(m)
    }

    /** Kilometres with two decimals, rounded down so 4.999 km never shows as "5.00". */
    fun distanceKm(meters: Double): String {
        val hundredths = (meters.coerceAtLeast(0.0) / 10.0).toLong()
        return "%d.%02d".format(hundredths / 100, hundredths % 100)
    }

    /** Short stretches in whole metres ("85 m"), from 1 km on like [distanceKm] ("1.23 km"). */
    fun shortDistance(meters: Double): String =
        if (meters < 1_000.0) "${meters.coerceAtLeast(0.0).toLong()} m" else "${distanceKm(meters)} km"

    /** "5:30" (min per km), or "–:––" when unknown or absurdly slow (over 60 min/km). */
    fun pace(secondsPerKm: Double?): String {
        if (secondsPerKm == null || secondsPerKm.isNaN() || secondsPerKm > 3600) return "–:––"
        val total = secondsPerKm.roundToLong()
        return "%d:%02d".format(total / 60, total % 60)
    }
}
