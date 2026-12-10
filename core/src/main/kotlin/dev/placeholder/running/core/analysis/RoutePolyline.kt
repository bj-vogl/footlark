package dev.placeholder.running.core.analysis

import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * Compact route for list thumbnails (`run.polylineEncoded`): each segment simplified with
 * Douglas–Peucker, encoded with the widely used "encoded polyline" format (5 decimal places,
 * about 1 m), segments joined by ';' so a thumbnail can leave gaps at pauses.
 */
object RoutePolyline {
    /** Simplification tolerance: details below this disappear; plenty for a 60 dp thumbnail. */
    const val DEFAULT_TOLERANCE_METERS = 8.0

    fun encode(segments: List<List<LatLon>>, toleranceMeters: Double = DEFAULT_TOLERANCE_METERS): String =
        segments.filter { it.size >= 2 }.joinToString(";") { encodeLine(simplify(it, toleranceMeters)) }

    fun decode(encoded: String?): List<List<LatLon>> =
        encoded?.takeIf { it.isNotEmpty() }?.split(';')?.map { decodeLine(it) } ?: emptyList()

    /** Douglas–Peucker on a local flat projection (fine at run scale). Keeps first and last point. */
    fun simplify(points: List<LatLon>, toleranceMeters: Double): List<LatLon> {
        if (points.size < 3) return points
        val lat0 = Math.toRadians(points[0].latitude)
        val mx = 111_195.0 * cos(lat0)
        val my = 111_195.0
        val xs = DoubleArray(points.size) { points[it].longitude * mx }
        val ys = DoubleArray(points.size) { points[it].latitude * my }
        val keep = BooleanArray(points.size)
        keep[0] = true
        keep[points.size - 1] = true
        val stack = ArrayDeque<Pair<Int, Int>>().apply { addLast(0 to points.size - 1) }
        while (stack.isNotEmpty()) {
            val (a, b) = stack.removeLast()
            var maxD = -1.0
            var idx = -1
            for (i in a + 1 until b) {
                val d = distanceToSegment(xs[i], ys[i], xs[a], ys[a], xs[b], ys[b])
                if (d > maxD) {
                    maxD = d
                    idx = i
                }
            }
            if (idx >= 0 && maxD > toleranceMeters) {
                keep[idx] = true
                stack.addLast(a to idx)
                stack.addLast(idx to b)
            }
        }
        return points.filterIndexed { i, _ -> keep[i] }
    }

    private fun distanceToSegment(px: Double, py: Double, ax: Double, ay: Double, bx: Double, by: Double): Double {
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0.0) 0.0 else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0.0, 1.0)
        val cx = ax + t * dx - px
        val cy = ay + t * dy - py
        return sqrt(cx * cx + cy * cy)
    }

    private fun encodeLine(points: List<LatLon>): String {
        val sb = StringBuilder()
        var prevLat = 0L
        var prevLon = 0L
        for (p in points) {
            val lat = (p.latitude * 1e5).roundToLong()
            val lon = (p.longitude * 1e5).roundToLong()
            encodeValue(lat - prevLat, sb)
            encodeValue(lon - prevLon, sb)
            prevLat = lat
            prevLon = lon
        }
        return sb.toString()
    }

    private fun encodeValue(value: Long, sb: StringBuilder) {
        var v = if (value < 0) (value shl 1).inv() else value shl 1
        while (v >= 0x20) {
            sb.append(((0x20 or (v and 0x1f).toInt()) + 63).toChar())
            v = v shr 5
        }
        sb.append((v.toInt() + 63).toChar())
    }

    private fun decodeLine(s: String): List<LatLon> {
        val out = mutableListOf<LatLon>()
        var i = 0
        var lat = 0L
        var lon = 0L
        fun next(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                val b = s[i++].code - 63
                result = result or ((b and 0x1f).toLong() shl shift)
                shift += 5
                if (b < 0x20) break
            }
            return if (result and 1L != 0L) (result shr 1).inv() else result shr 1
        }
        while (i < s.length) {
            lat += next()
            lon += next()
            out += LatLon(lat / 1e5, lon / 1e5)
        }
        return out
    }
}
