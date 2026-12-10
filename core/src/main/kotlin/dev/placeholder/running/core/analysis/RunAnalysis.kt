package dev.placeholder.running.core.analysis

import dev.placeholder.running.core.location.Geo
import dev.placeholder.running.core.recording.RecordingEngine
import dev.placeholder.running.core.recording.TrackPoint
import kotlin.math.abs

data class LatLon(val latitude: Double, val longitude: Double)

/**
 * One km of the run. The last one may be shorter, or up to [RunAnalysis.MIN_LAST_SPLIT_METERS] longer
 * when a tiny rest was folded into it. Times are moving time: pauses do not count.
 */
data class Split(
    val index: Int,
    val distanceMeters: Double,
    val durationMillis: Long,
) {
    val paceSecPerKm: Double? get() = RecordingEngine.pace(distanceMeters, durationMillis)
}

/** Where the runner passed a full kilometre. */
data class KmMarker(val km: Int, val position: LatLon)

/** A value along the run, for charts: [distanceMeters] from the start, moving distance only. */
data class ChartPoint(val distanceMeters: Double, val value: Double)

/** A short piece of the route with its pace, for the pace-coloured line. */
data class RoutePiece(val from: LatLon, val to: LatLon, val paceSecPerKm: Double?)

data class Bounds(val south: Double, val west: Double, val north: Double, val east: Double)

/**
 * Everything the summary screen shows, derived from the stored track points (the source of
 * truth). Pure function of the points, so it can be recomputed whenever the
 * algorithms improve.
 *
 * No elevation: phone GPS altitude swings by tens of metres on flat ground (on a test phone:
 * 120 → 50 → 122 m in 3.5 min), so gain and loss would be invented. The raw altitude stays in
 * the track points; elevation returns with a trustworthy source.
 */
data class RunAnalysis(
    val distanceMeters: Double,
    val movingTimeMillis: Long,
    val splits: List<Split>,
    val kmMarkers: List<KmMarker>,
    /** One list per segment of at least 2 points; no line is drawn between segments (pauses, GPS jumps). */
    val segments: List<List<LatLon>>,
    val pieces: List<RoutePiece>,
    val pace: List<ChartPoint>,
    /** Heart rate over distance; empty without a device. */
    val heartRate: List<ChartPoint> = emptyList(),
    /** (moving time ms, bpm) for time in zones. */
    val heartRateByTime: List<Pair<Long, Int>> = emptyList(),
    /** Steps per minute over distance; empty without a step counter. */
    val cadence: List<ChartPoint> = emptyList(),
    /** Heart-rate drift in percent (HeartRateDrift); null for short runs or without heart rate. */
    val heartRateDriftPercent: Double? = null,
    val bestKmPaceSecPerKm: Double?,
    /** Fastest continuous stretch per distance in [BEST_EFFORT_DISTANCES], in ms; only distances the run covered. */
    val bestEffortsMillis: Map<Int, Long>,
    val bounds: Bounds?,
) {
    /** Time-weighted average over moving time; null without heart-rate data. */
    val averageHeartRateBpm: Double?
        get() {
            var weighted = 0.0
            var total = 0L
            for ((a, b) in heartRateByTime.zipWithNext()) {
                val dt = b.first - a.first
                if (dt in 1..dev.placeholder.running.core.heartrate.HeartRateZones.MAX_GAP_MILLIS) {
                    weighted += a.second * dt.toDouble()
                    total += dt
                }
            }
            return if (total > 0) weighted / total else heartRateByTime.singleOrNull()?.second?.toDouble()
        }

    val start: LatLon? get() = segments.firstOrNull()?.firstOrNull()
    val finish: LatLon? get() = segments.lastOrNull()?.lastOrNull()
    val averagePaceSecPerKm: Double? get() = RecordingEngine.pace(distanceMeters, movingTimeMillis)

    companion object {
        /** Pace for colouring and the chart is measured over at least this distance, to calm GPS noise. */
        const val PACE_WINDOW_METERS = 50.0

        /** A shorter last split is folded into the km before it (runs under 1 km keep theirs). */
        const val MIN_LAST_SPLIT_METERS = 20.0

        /** 1 km, 5 km, 10 km, half marathon and marathon, in metres (personal records). */
        val BEST_EFFORT_DISTANCES = listOf(1_000, 5_000, 10_000, 21_097, 42_195)

        fun of(points: List<TrackPoint>): RunAnalysis = Analyzer(points.sortedBy { it.seq }).run()
    }
}

/** Walks the points once, in order; [cumDist]/[cumTime] are moving distance and time. */
private class Analyzer(private val points: List<TrackPoint>) {
    private val n = points.size
    private val cumDist = DoubleArray(n)
    private val cumTime = LongArray(n)

    fun run(): RunAnalysis {
        if (n == 0) return empty()
        for (i in 1 until n) {
            val a = points[i - 1]
            val b = points[i]
            if (a.segment == b.segment) {
                cumDist[i] = cumDist[i - 1] + Geo.distanceMeters(a.fix, b.fix)
                cumTime[i] = cumTime[i - 1] + (b.fix.timeMillis - a.fix.timeMillis).coerceAtLeast(0)
            } else { // pause: neither distance nor time
                cumDist[i] = cumDist[i - 1]
                cumTime[i] = cumTime[i - 1]
            }
        }
        val (splits, markers) = splitsAndMarkers()
        val paces = paceAtPoints()

        return RunAnalysis(
            distanceMeters = cumDist[n - 1],
            movingTimeMillis = cumTime[n - 1],
            splits = splits,
            kmMarkers = markers,
            segments = drawnSegments().map { seg -> seg.map { it.latLon() } },
            pieces = (1 until n).filter { points[it - 1].segment == points[it].segment }
                .map { RoutePiece(points[it - 1].latLon(), points[it].latLon(), paces[it]) },
            pace = (0 until n).mapNotNull { i -> paces[i]?.let { ChartPoint(cumDist[i], it) } },
            heartRate = (0 until n).mapNotNull { i -> points[i].heartRateBpm?.let { ChartPoint(cumDist[i], it.toDouble()) } },
            heartRateByTime = (0 until n).mapNotNull { i -> points[i].heartRateBpm?.let { cumTime[i] to it } },
            cadence = (0 until n).mapNotNull { i -> points[i].cadenceSpm?.let { ChartPoint(cumDist[i], it.toDouble()) } },
            heartRateDriftPercent = dev.placeholder.running.core.heartrate.HeartRateDrift.percent(
                (0 until n).mapNotNull { i -> points[i].heartRateBpm?.let { Triple(cumTime[i], cumDist[i], it) } },
                cumTime[n - 1],
            ),
            bestKmPaceSecPerKm = bestEffortSeconds(1_000.0),
            bestEffortsMillis = RunAnalysis.BEST_EFFORT_DISTANCES
                .mapNotNull { d -> bestEffortSeconds(d.toDouble())?.let { d to Math.round(it * 1000) } }
                .toMap(),
            bounds = bounds(),
        )
    }

    private fun empty() = RunAnalysis(0.0, 0, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), bestKmPaceSecPerKm = null, bestEffortsMillis = emptyMap(), bounds = null)

    private fun TrackPoint.latLon() = LatLon(fix.latitude, fix.longitude)

    private fun splitsAndMarkers(): Pair<List<Split>, List<KmMarker>> {
        val splits = mutableListOf<Split>()
        val markers = mutableListOf<KmMarker>()
        var nextKm = 1
        var splitStartTime = 0.0
        for (i in 1 until n) {
            if (points[i - 1].segment != points[i].segment) continue
            while (cumDist[i] >= nextKm * 1000.0) {
                // Interpolate where and when exactly the km boundary was passed.
                val stepDist = cumDist[i] - cumDist[i - 1]
                val f = if (stepDist > 0) (nextKm * 1000.0 - cumDist[i - 1]) / stepDist else 1.0
                val t = cumTime[i - 1] + f * (cumTime[i] - cumTime[i - 1])
                val a = points[i - 1].fix
                val b = points[i].fix
                markers += KmMarker(nextKm, LatLon(a.latitude + f * (b.latitude - a.latitude), a.longitude + f * (b.longitude - a.longitude)))
                splits += Split(nextKm - 1, 1000.0, Math.round(t - splitStartTime))
                splitStartTime = t
                nextKm++
            }
        }
        val rest = cumDist[n - 1] - (nextKm - 1) * 1000.0
        val restMillis = Math.round(cumTime[n - 1] - splitStartTime)
        if (rest < RunAnalysis.MIN_LAST_SPLIT_METERS && splits.isNotEmpty()) {
            // A few metres after the last km (standing before Stop): fold them into that km
            // rather than show a split like "1 m in 0:11".
            val last = splits.removeAt(splits.lastIndex)
            splits += last.copy(distanceMeters = last.distanceMeters + rest, durationMillis = last.durationMillis + restMillis)
        } else if (rest >= 1.0) {
            splits += Split(nextKm - 1, rest, restMillis)
        }
        return splits to markers
    }

    /** Pace at each point over the last [RunAnalysis.PACE_WINDOW_METERS] of the same segment. */
    private fun paceAtPoints(): Array<Double?> {
        val paces = arrayOfNulls<Double>(n)
        var start = 0
        for (i in 0 until n) {
            if (i > 0 && points[i].segment != points[i - 1].segment) start = i
            var j = i
            while (j > start && cumDist[i] - cumDist[j] < RunAnalysis.PACE_WINDOW_METERS) j--
            val d = cumDist[i] - cumDist[j]
            if (d >= RunAnalysis.PACE_WINDOW_METERS) paces[i] = RecordingEngine.pace(d, cumTime[i] - cumTime[j])
        }
        // The first metres of each segment have no window yet: give them the segment's first known pace.
        var segStart = 0
        for (i in 0..n) {
            if (i == n || (i > 0 && points[i].segment != points[i - 1].segment)) {
                val first = (segStart until i).firstOrNull { paces[it] != null }?.let { paces[it] }
                for (k in segStart until i) if (paces[k] == null) paces[k] = first
                segStart = i
            }
        }
        return paces
    }

    /** Seconds for the fastest continuous [meters] (any start point, interpolated), or null if the run is shorter. */
    private fun bestEffortSeconds(meters: Double): Double? {
        if (cumDist[n - 1] < meters) return null
        var best = Double.MAX_VALUE
        var j = 0
        for (i in 1 until n) {
            while (j + 1 < i && cumDist[i] - cumDist[j + 1] >= meters) j++
            if (cumDist[i] - cumDist[j] < meters) continue
            // Start exactly [meters] before point i, between j and j+1.
            val target = cumDist[i] - meters
            val stepDist = cumDist[j + 1] - cumDist[j]
            val f = if (stepDist > 0) (target - cumDist[j]) / stepDist else 0.0
            val startTime = cumTime[j] + f * (cumTime[j + 1] - cumTime[j])
            val seconds = (cumTime[i] - startTime) / 1000.0
            if (seconds > 0 && seconds < best) best = seconds
        }
        return if (best == Double.MAX_VALUE) null else best
    }

    /**
     * Segments with a line to draw. A one-point segment draws nothing and is usually the wrong
     * point left behind by a GPS jump (RecordingEngine), so it never sets the start marker or the
     * map frame.
     */
    private fun drawnSegments(): List<List<TrackPoint>> =
        points.groupBy { it.segment }.toSortedMap().values.filter { it.size >= 2 }

    private fun bounds(): Bounds {
        val shown = drawnSegments().flatten().ifEmpty { points }
        return Bounds(
            south = shown.minOf { it.fix.latitude },
            west = shown.minOf { it.fix.longitude },
            north = shown.maxOf { it.fix.latitude },
            east = shown.maxOf { it.fix.longitude },
        )
    }
}

/**
 * Maps a pace to 0..1 for the colour ramp: 0 = this run's slowest, 1 = fastest. Uses the 5th and
 * 95th percentile so a few GPS outliers do not squeeze all colours together.
 */
class PaceScale private constructor(val fastest: Double, val slowest: Double) {
    fun fraction(paceSecPerKm: Double?): Double? {
        paceSecPerKm ?: return null
        if (abs(slowest - fastest) < 1e-9) return 0.5
        return ((slowest - paceSecPerKm) / (slowest - fastest)).coerceIn(0.0, 1.0)
    }

    companion object {
        fun of(paces: List<Double>): PaceScale? {
            if (paces.isEmpty()) return null
            val sorted = paces.sorted()
            fun percentile(p: Double) = sorted[((sorted.size - 1) * p).toInt()]
            return PaceScale(fastest = percentile(0.05), slowest = percentile(0.95))
        }
    }
}

/** A stretch of the route drawn in one colour: [bin] 0 = slowest .. bins-1 = fastest, null = pace unknown. */
data class ColoredStretch(val bin: Int?, val points: List<LatLon>)

/**
 * Joins the per-second route pieces into longer stretches of the same colour level. Single pieces
 * are only a few metres long; zoomed out, map renderers drop lines shorter than a pixel, so the
 * coloured route vanished (seen in the emulator, 2026-11-24). Stretches never cross a pause,
 * because [RunAnalysis.pieces] never do.
 */
fun coloredStretches(analysis: RunAnalysis, scale: PaceScale?, bins: Int = 12): List<ColoredStretch> {
    fun binOf(pace: Double?): Int? = scale?.fraction(pace)?.let { (it * bins).toInt().coerceAtMost(bins - 1) }
    val result = mutableListOf<ColoredStretch>()
    var bin: Int? = null
    var current = mutableListOf<LatLon>()
    for (piece in analysis.pieces) {
        val b = binOf(piece.paceSecPerKm)
        val continues = current.isNotEmpty() && current.last() == piece.from && b == bin
        if (!continues) {
            if (current.size >= 2) result += ColoredStretch(bin, current)
            // Start the new stretch at the shared point, so stretches join without a gap.
            current = mutableListOf(piece.from)
            bin = b
        }
        current += piece.to
    }
    if (current.size >= 2) result += ColoredStretch(bin, current)
    return result
}
