package dev.placeholder.running.core.exploration

import dev.placeholder.running.core.analysis.LatLon
import dev.placeholder.running.core.location.Geo
import dev.placeholder.running.core.recording.TrackPoint
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sinh
import kotlin.math.tan

/**
 * One exploration square: a slippy-map tile at [ZOOM] (about 186 m wide at
 * 52.5° N, wider towards the equator). x grows to the east, y to the south.
 */
data class Square(val x: Int, val y: Int) {
    /** South-west and north-east corners. */
    fun bounds(): Pair<LatLon, LatLon> = Squares.corner(x, y + 1) to Squares.corner(x + 1, y)

    fun center(): LatLon = Squares.corner(x, y).let { nw ->
        val se = Squares.corner(x + 1, y + 1)
        LatLon((nw.latitude + se.latitude) / 2, (nw.longitude + se.longitude) / 2)
    }

    fun neighbours(): List<Square> = listOf(Square(x + 1, y), Square(x - 1, y), Square(x, y + 1), Square(x, y - 1))
}

object Squares {
    const val ZOOM = 17
    private const val N = 1 shl ZOOM

    /** Steps between two points are sampled at least this densely, so no square is skipped. */
    const val SAMPLE_METERS = 10.0

    /** Longer steps are not bridged: they are not a believable track (GPS jumps start a new segment anyway). */
    const val MAX_BRIDGE_METERS = 1_000.0

    fun of(latitude: Double, longitude: Double): Square {
        val lat = latitude.coerceIn(-85.05112878, 85.05112878)
        val x = floor((longitude + 180.0) / 360.0 * N).toInt().coerceIn(0, N - 1)
        val r = Math.toRadians(lat)
        val y = floor((1.0 - ln(tan(r) + 1.0 / cos(r)) / PI) / 2.0 * N).toInt().coerceIn(0, N - 1)
        return Square(x, y)
    }

    fun of(p: LatLon): Square = of(p.latitude, p.longitude)

    /** North-west corner of tile (x, y). */
    internal fun corner(x: Int, y: Int): LatLon {
        val lon = x.toDouble() / N * 360.0 - 180.0
        val lat = Math.toDegrees(atan(sinh(PI * (1.0 - 2.0 * y / N))))
        return LatLon(lat, lon)
    }

    /**
     * Every square the track passes through: each point's square, plus the squares crossed between
     * two points of the same segment (sampled every [SAMPLE_METERS]). Pauses are never bridged.
     */
    fun claimedBy(points: List<TrackPoint>): Set<Square> {
        val out = HashSet<Square>()
        val sorted = points.sortedBy { it.seq }
        for ((i, p) in sorted.withIndex()) {
            out += of(p.fix.latitude, p.fix.longitude)
            val prev = sorted.getOrNull(i - 1) ?: continue
            if (prev.segment != p.segment) continue
            out += between(LatLon(prev.fix.latitude, prev.fix.longitude), LatLon(p.fix.latitude, p.fix.longitude))
        }
        return out
    }

    /**
     * The outline of the claimed area: every square edge with a claimed square on one side and
     * none on the other (lines only, so the map keeps its colours). Edges between
     * two claimed squares are left out, so a run-through area shows as one region, not a grid.
     * Each edge is (start, end) in lat/lon.
     */
    fun outline(squares: Set<Square>): List<Pair<LatLon, LatLon>> {
        val out = ArrayList<Pair<LatLon, LatLon>>()
        for (s in squares) {
            val nw = corner(s.x, s.y)
            val ne = corner(s.x + 1, s.y)
            val sw = corner(s.x, s.y + 1)
            val se = corner(s.x + 1, s.y + 1)
            if (Square(s.x, s.y - 1) !in squares) out += nw to ne // north
            if (Square(s.x, s.y + 1) !in squares) out += sw to se // south
            if (Square(s.x - 1, s.y) !in squares) out += nw to sw // west
            if (Square(s.x + 1, s.y) !in squares) out += ne to se // east
        }
        return out
    }

    /** Squares on the straight line from [a] to [b] (both ends included), if the step is believable. */
    fun between(a: LatLon, b: LatLon): Set<Square> {
        val d = Geo.distanceMeters(a.latitude, a.longitude, b.latitude, b.longitude)
        if (d > MAX_BRIDGE_METERS) return setOf(of(a), of(b))
        val steps = ceil(d / SAMPLE_METERS).toInt().coerceAtLeast(1)
        return (0..steps).mapTo(HashSet()) { k ->
            val f = k.toDouble() / steps
            of(a.latitude + f * (b.latitude - a.latitude), a.longitude + f * (b.longitude - a.longitude))
        }
    }
}

/** A square and when it was first claimed (the earliest run through it). */
data class Claim(val square: Square, val firstRunId: Long, val firstAtMillis: Long)

/** Counts for the statistics screen (total, this month, largest cluster). */
data class ExplorationStats(val total: Int, val thisMonth: Int, val largestCluster: Int)

object Exploration {
    /** First claim per square, from (runId, startedAt, squares) of trusted runs. */
    fun claims(runs: List<Triple<Long, Long, Set<Square>>>): List<Claim> {
        val first = HashMap<Square, Claim>()
        for ((id, at, squares) in runs.sortedWith(compareBy({ it.second }, { it.first }))) {
            for (s in squares) first.getOrPut(s) { Claim(s, id, at) }
        }
        return first.values.toList()
    }

    fun stats(claims: List<Claim>, month: YearMonth, zone: ZoneId): ExplorationStats = ExplorationStats(
        total = claims.size,
        thisMonth = newInMonth(claims, month, zone),
        largestCluster = largestCluster(claims.mapTo(HashSet()) { it.square }),
    )

    /** Squares first claimed in [month] (local time). */
    fun newInMonth(claims: List<Claim>, month: YearMonth, zone: ZoneId): Int =
        claims.count { YearMonth.from(Instant.ofEpochMilli(it.firstAtMillis).atZone(zone)) == month }

    /** Size of the biggest group of squares connected by an edge (not just a corner). */
    fun largestCluster(squares: Set<Square>): Int {
        val seen = HashSet<Square>()
        var best = 0
        for (start in squares) {
            if (!seen.add(start)) continue
            var size = 0
            val queue = ArrayDeque(listOf(start))
            while (queue.isNotEmpty()) {
                val s = queue.removeFirst()
                size++
                for (n in s.neighbours()) if (n in squares && seen.add(n)) queue.addLast(n)
            }
            best = maxOf(best, size)
        }
        return best
    }
}
