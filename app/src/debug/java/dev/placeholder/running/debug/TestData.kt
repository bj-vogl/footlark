package dev.placeholder.running.debug

import dev.placeholder.running.core.location.LocationFix
import dev.placeholder.running.core.recording.TrackPoint
import dev.placeholder.running.data.RunRepository
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Debug builds only (src/debug): generated runs for testing the history, statistics and records
 * with lots of data. All are titled "Test run …" so they can be removed again without touching real
 * runs. Release builds use the empty stub in src/release.
 */
object TestData {
    const val AVAILABLE = true
    const val TITLE_PREFIX = "Test run"

    /** Adds [count] runs spread over the last two years; [onProgress] gets the number done so far. */
    suspend fun addRuns(repository: RunRepository, count: Int = 500, onProgress: (Int) -> Unit = {}) {
        val rnd = Random(7)
        val now = System.currentTimeMillis()
        val lat0 = 52.4870
        val lon0 = 13.4250
        val metersPerDegree = 111_195.0
        repeat(count) { k ->
            val start = now - (rnd.nextDouble(0.0, 730.0) * 86_400_000).toLong()
            val km = listOf(3.0, 5.0, 5.0, 6.0, 8.0, 10.0, 12.0, 15.0, 21.1).random(rnd) * rnd.nextDouble(0.9, 1.1)
            val speed = 1000 / rnd.nextDouble(270.0, 420.0) // 4:30 to 7:00 per km
            val dtSeconds = 10 // one point every 10 s keeps the database small
            val n = (km * 1000 / speed / dtSeconds).toInt()
            val radius = km * 1000 / (2 * PI)
            val phase = rnd.nextDouble(0.0, 2 * PI)
            val cx = rnd.nextDouble(-3000.0, 3000.0)
            val cy = rnd.nextDouble(-3000.0, 3000.0)
            val points = (0..n).map { i ->
                val a = phase + 2 * PI * i / n
                val r = radius * (1 + 0.25 * sin(3 * a + phase))
                TrackPoint(
                    seq = i,
                    segment = 0,
                    fix = LocationFix(
                        latitude = lat0 + (cy + r * sin(a)) / metersPerDegree,
                        longitude = lon0 + (cx + r * cos(a)) / (metersPerDegree * cos(Math.toRadians(lat0))),
                        accuracyMeters = 5f,
                        timeMillis = start + i * dtSeconds * 1000L,
                        altitudeMeters = 40 + 15 * sin(2 * a),
                    ),
                )
            }
            repository.importRun("$TITLE_PREFIX ${k + 1}", points)
            onProgress(k + 1)
        }
    }

    suspend fun removeRuns(repository: RunRepository): Int = repository.deleteRunsTitled(TITLE_PREFIX)
}
