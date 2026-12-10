package dev.placeholder.running.core.gamification

import dev.placeholder.running.core.recording.RecordingSnapshot
import dev.placeholder.running.core.signals.Cue

/**
 * The records a run can beat live, taken
 * from the stored records when the run starts. Only records that already exist count: a first run
 * beats nothing. The run's summary confirms or drops them afterwards (suspect runs never set records).
 */
data class RecordTargets(
    val longestRunMeters: Double? = null,
    /** Fastest time per distance (metres → ms), e.g. 1000 → 300_000. */
    val bestEffortsMillis: Map<Int, Long> = emptyMap(),
    /** Walk-run sessions never set pace records (walking mixes into the pace); only distance counts. */
    val paceRecordsAllowed: Boolean = true,
) {
    companion object {
        val NONE = RecordTargets()
    }
}

/**
 * Watches the live distance and moving time and plays [Cue.REACHED] once when the run beats a
 * record: the longest run, or the fastest 1 km / 5 km / … (a continuous stretch, like the summary).
 * At most one record cue per [MIN_GAP_MILLIS] of moving time, so it never becomes noise (§4).
 */
class LiveRecords(private val targets: RecordTargets) {
    private val beaten = mutableSetOf<String>()
    private var lastCueAt: Long? = null
    private var lastDistance = -1.0

    /** (distance m, moving time ms) at each new distance, oldest first. */
    private val samples = ArrayList<Pair<Double, Long>>()

    fun onSnapshot(s: RecordingSnapshot): List<Cue> {
        if (s.distanceMeters <= lastDistance) return emptyList()
        lastDistance = s.distanceMeters
        samples += s.distanceMeters to s.movingTimeMillis
        val newly = mutableListOf<String>()
        targets.longestRunMeters?.let { longest ->
            if (longest > 0 && s.distanceMeters > longest && beaten.add("longest")) newly += "longest"
        }
        if (targets.paceRecordsAllowed) {
            for ((meters, best) in targets.bestEffortsMillis) {
                val key = "best$meters"
                if (key in beaten) continue
                val t = timeForLast(meters.toDouble(), s.distanceMeters, s.movingTimeMillis) ?: continue
                if (t < best) {
                    beaten += key
                    newly += key
                }
            }
        }
        if (newly.isEmpty()) return emptyList()
        val last = lastCueAt
        if (last != null && s.movingTimeMillis - last < MIN_GAP_MILLIS) return emptyList()
        lastCueAt = s.movingTimeMillis
        return listOf(Cue.REACHED)
    }

    /** Moving time of the last [meters] up to now, interpolated; null before the run covered them. */
    private fun timeForLast(meters: Double, distance: Double, time: Long): Long? {
        val startAt = distance - meters
        if (startAt < 0) return null
        // Last sample at or before startAt (binary search on the increasing distances).
        var lo = 0
        var hi = samples.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (samples[mid].first <= startAt) lo = mid else hi = mid - 1
        }
        val (d0, t0) = samples[lo]
        if (d0 > startAt) return time // the run started past startAt: from the very beginning
        val next = samples.getOrNull(lo + 1) ?: return null
        val f = if (next.first > d0) (startAt - d0) / (next.first - d0) else 0.0
        val tStart = t0 + f * (next.second - t0)
        return Math.round(time - tStart)
    }

    companion object {
        const val MIN_GAP_MILLIS = 30_000L
    }
}
