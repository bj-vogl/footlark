package dev.placeholder.running.summary

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb

/**
 * Colour ramp for pace on the route and in the legend, from slow to fast. Based on the "plasma"
 * scale: ordered by lightness, so it also reads for colour-blind people and in greyscale.
 * On the map a casing line (dark on the light map, light on the dark map) keeps every colour visible.
 */
object PaceColors {
    val stops = listOf(
        Color(0xFF0D0887), // slow
        Color(0xFF7E03A8),
        Color(0xFFCC4778),
        Color(0xFFF89540),
        Color(0xFFF0F921), // fast
    )

    val unknown = Color(0xFF9E9E9E)

    /** [fraction]: 0 = this run's slowest, 1 = fastest (see PaceScale). */
    fun color(fraction: Double?): Color {
        fraction ?: return unknown
        val scaled = fraction.coerceIn(0.0, 1.0) * (stops.size - 1)
        val i = scaled.toInt().coerceAtMost(stops.size - 2)
        return lerp(stops[i], stops[i + 1], (scaled - i).toFloat())
    }

    fun hex(color: Color): String = "#%06X".format(color.toArgb() and 0xFFFFFF)

    fun casing(darkMap: Boolean): String = if (darkMap) "#E6E6E6" else "#202020"
}
