package dev.placeholder.running.core.maps

import dev.placeholder.running.core.analysis.LatLon
import dev.placeholder.running.core.location.Geo
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

/** A map area: south-west to north-east corner, in degrees. */
data class GeoBox(val south: Double, val west: Double, val north: Double, val east: Double) {
    init {
        require(south < north && west < east)
    }

    val center: LatLon get() = LatLon((south + north) / 2, (west + east) / 2)

    /** Width at the centre latitude and height, in km. */
    val widthKm: Double get() = Geo.distanceMeters(center.latitude, west, center.latitude, east) / 1000
    val heightKm: Double get() = Geo.distanceMeters(south, center.longitude, north, center.longitude) / 1000

    fun contains(p: LatLon): Boolean = p.latitude in south..north && p.longitude in west..east
}

/**
 * Offline map areas: a user-started download of one area of at
 * most [MAX_SIDE_KM] × [MAX_SIDE_KM], within OpenFreeMap's rule of at most [MAX_TILES] tiles and
 * 50 MB per download (ToS, checked 2026-11-24). Tiles up to [MAX_ZOOM]: OpenFreeMap's vector tiles
 * stop at zoom 14 and the map draws closer zooms from them.
 */
object OfflineArea {
    const val MAX_SIDE_KM = 70.0
    const val MAX_TILES = 3_000
    const val MAX_ZOOM = 14
    const val MIN_ZOOM = 0

    /** OpenFreeMap's size rule per download; [MAX_ESTIMATED_BYTES] keeps a margin, the download stops at the rule. */
    const val MAX_BYTES = 50_000_000L
    /** 12 samples vary: the margin under the 50 MB rule (a 42 km Berlin area measured 47 MB, stopped at 50). */
    const val MAX_ESTIMATED_BYTES = 44_000_000L

    /**
     * Measured in the emulator (2026-11-25): fonts, symbols, style and the world tiles up to zoom 9
     * cost about [FIXED_BYTES] whatever the area.
     */
    const val FIXED_BYTES = 13_000_000L

    /**
     * Map data density varies about tenfold (zoom-14 tiles: 90 KB in central Berlin, 28 KB averaged
     * over 68 km around it, far less in the countryside), so the size is measured before each
     * download: [SAMPLE_TILES] zoom-14 tiles spread over the area.
     */
    const val SAMPLE_TILES = 20

    /**
     * Tile sizes are skewed (a few very large tiles in a city centre carry the average), so a
     * sample mean comes out low: central Berlin sampled about 63 KB, the download averaged 81 KB.
     * The measured mean is raised by this factor (emulator, 2026-11-25).
     */
    const val SAMPLE_SAFETY = 1.3

    /** Used for the rough figure shown before measuring. */
    const val TYPICAL_Z14_BYTES = 40_000L

    /** Lower zooms relative to zoom 14, from central Berlin (z13 0.39, z12 0.52; z10-11 from the first measurement). */
    private val RELATIVE_TO_Z14 = mapOf(10 to 1.2, 11 to 0.7, 12 to 0.52, 13 to 0.39, 14 to 1.0)

    /** Estimated download size of [box] when a zoom-14 tile there averages [z14Bytes]. */
    fun estimatedBytes(box: GeoBox, z14Bytes: Long = TYPICAL_Z14_BYTES): Long =
        FIXED_BYTES + RELATIVE_TO_Z14.entries.sumOf { (z, f) -> (tileCount(box, z, z) * z14Bytes * f).toLong() }

    /** The zoom-14 size to plan with, from the mean of the samples. */
    fun plannedZ14Bytes(sampledMean: Long): Long = (sampledMean * SAMPLE_SAFETY).toLong()

    /** Zoom-14 tiles to measure, spread evenly over [box] (a 5 × 4 grid of positions); distinct. */
    fun sampleTiles(box: GeoBox): List<Pair<Int, Int>> {
        val n = 1 shl MAX_ZOOM
        return (0 until 5).flatMap { i -> (0 until 4).map { j -> i to j } }.map { (i, j) ->
            val lon = box.west + (i + 0.5) / 5 * (box.east - box.west)
            val lat = box.south + (j + 0.5) / 4 * (box.north - box.south)
            tileX(lon, n) to tileY(lat, n)
        }.distinct()
    }

    /**
     * The largest square around [box]'s centre, no larger than [box], whose estimated size at the
     * measured density stays within [MAX_ESTIMATED_BYTES] (and all other limits).
     */
    fun fitTo(box: GeoBox, z14Bytes: Long): GeoBox {
        var side = minOf(box.widthKm, box.heightKm)
        while (side > 1) {
            val candidate = around(box.center, side)
            if (withinTileRules(candidate) && estimatedBytes(candidate, z14Bytes) <= MAX_ESTIMATED_BYTES) return candidate
            side -= 0.5
        }
        return around(box.center, 1.0)
    }

    /** Margin around the runs for the proposed area. */
    const val MARGIN_KM = 3.0

    /** The proposed area is at least this wide and high: a few runs close together still get their surroundings. */
    const val MIN_PROPOSED_SIDE_KM = 20.0

    /** Number of tiles from [minZoom] to [maxZoom] covering [box] (slippy-map tiles). */
    fun tileCount(box: GeoBox, minZoom: Int = MIN_ZOOM, maxZoom: Int = MAX_ZOOM): Long {
        var total = 0L
        for (z in minZoom..maxZoom) {
            val n = 1 shl z
            val x0 = tileX(box.west, n)
            val x1 = tileX(box.east, n)
            val y0 = tileY(box.north, n)
            val y1 = tileY(box.south, n)
            total += (x1 - x0 + 1).toLong() * (y1 - y0 + 1)
        }
        return total
    }

    /**
     * Within the side and tile limits (tiles counted with the [SAMPLE_TILES] measured ones). The size
     * is checked separately once measured ([fitTo]), so the frame may be larger than what fits.
     */
    fun allowed(box: GeoBox): Boolean = withinTileRules(box)

    private fun withinTileRules(box: GeoBox): Boolean =
        box.widthKm <= MAX_SIDE_KM + 0.5 && box.heightKm <= MAX_SIDE_KM + 0.5 && tileCount(box) + SAMPLE_TILES <= MAX_TILES

    /** A square of [sideKm] around [center]. */
    fun around(center: LatLon, sideKm: Double = MAX_SIDE_KM): GeoBox {
        val dLat = sideKm / 2 / 111.195
        val dLon = sideKm / 2 / (111.195 * cos(Math.toRadians(center.latitude)))
        return GeoBox(center.latitude - dLat, center.longitude - dLon, center.latitude + dLat, center.longitude + dLon)
    }

    /**
     * The proposed area: where the user has run (all [places], newest last) plus [MARGIN_KM]. If
     * that is larger than the limit, the largest allowed square around the newest place. Null
     * without any run.
     */
    fun proposed(places: List<LatLon>): GeoBox? {
        if (places.isEmpty()) return null
        val m = MARGIN_KM / 111.195
        var south = places.minOf { it.latitude } - m
        var north = places.maxOf { it.latitude } + m
        val midLat = (south + north) / 2
        val kmPerLon = 111.195 * cos(Math.toRadians(midLat))
        var west = places.minOf { it.longitude } - MARGIN_KM / kmPerLon
        var east = places.maxOf { it.longitude } + MARGIN_KM / kmPerLon
        // At least MIN_PROPOSED_SIDE_KM in each direction, around the same centre.
        val minLat = MIN_PROPOSED_SIDE_KM / 111.195
        if (north - south < minLat) ((south + north) / 2).let { c -> south = c - minLat / 2; north = c + minLat / 2 }
        val minLon = MIN_PROPOSED_SIDE_KM / kmPerLon
        if (east - west < minLon) ((west + east) / 2).let { c -> west = c - minLon / 2; east = c + minLon / 2 }
        val box = GeoBox(south, west, north, east)
        return if (allowed(box)) box else largestAround(places.last())
    }

    /** The largest square around [center] that keeps to both limits (smaller near the poles). */
    fun largestAround(center: LatLon): GeoBox {
        var side = MAX_SIDE_KM
        while (side > 1 && !allowed(around(center, side))) side -= 1
        return around(center, side)
    }

    private fun tileX(lon: Double, n: Int) = floor((lon + 180) / 360 * n).toInt().coerceIn(0, n - 1)

    private fun tileY(lat: Double, n: Int): Int {
        val r = Math.toRadians(lat.coerceIn(-85.05112878, 85.05112878))
        return floor((1 - ln(tan(r) + 1 / cos(r)) / PI) / 2 * n).toInt().coerceIn(0, n - 1)
    }
}
