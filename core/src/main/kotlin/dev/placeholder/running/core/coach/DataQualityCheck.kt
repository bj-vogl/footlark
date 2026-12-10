package dev.placeholder.running.core.coach

/** Whether a run's data can be trusted for trends, load, coaching and records. */
enum class DataQuality { OK, SUSPECT }

/**
 * Plausibility checks per run. A SUSPECT run stays in the history with a
 * "check this run" hint, but is left out of records, trends, load and coaching until the user
 * confirms it.
 */
object DataQualityCheck {
    enum class Reason { FASTER_THAN_WORLD_RECORD, HEART_RATE_IMPLAUSIBLE, MANY_POINTS_DROPPED }

    data class Input(
        val distanceMeters: Double,
        val movingTimeMillis: Long,
        /** Best efforts within the run (metres → ms), see RunAnalysis.bestEffortsMillis. */
        val bestEffortsMillis: Map<Int, Long> = emptyMap(),
        val keptPoints: Int,
        /** Null when unknown (imported runs, runs recorded before the counter existed). */
        val droppedPoints: Int? = null,
        /** Heart rate of each track point that has one. */
        val heartRates: List<Int> = emptyList(),
    )

    data class Result(val quality: DataQuality, val reasons: List<Reason>)

    /**
     * Approximate men's world-record times in seconds (World Athletics records as known in 2026-11;
     * not re-verified). Used only as a plausibility bound: nobody runs a whole effort faster than this,
     * so a faster value means a GPS error.
     */
    private val worldRecordSeconds = sortedMapOf(
        1_000 to 131.96,
        5_000 to 755.36,
        10_000 to 1_571.0,
        21_097 to 3_450.0,
        42_195 to 7_235.0,
    )

    /** Plausible heart rate in bpm (roughly 30 to 230; *to verify*). */
    val heartRateRange = 30..230

    /** Share of out-of-range heart-rate samples that makes a run suspect. */
    const val MAX_IMPLAUSIBLE_HEART_RATE_SHARE = 0.05

    /** Share of filtered-out fixes that makes a run suspect (*starting value, tune on real runs*). */
    const val MAX_DROPPED_SHARE = 0.3

    /** Below this many fixes the dropped share says little (start-up, short tests). */
    const val MIN_FIXES_FOR_DROPPED_CHECK = 60

    fun check(input: Input): Result {
        val reasons = mutableListOf<Reason>()
        if (fasterThanWorldRecord(input)) reasons += Reason.FASTER_THAN_WORLD_RECORD
        if (input.heartRates.isNotEmpty()) {
            val bad = input.heartRates.count { it !in heartRateRange }
            if (bad.toDouble() / input.heartRates.size > MAX_IMPLAUSIBLE_HEART_RATE_SHARE) reasons += Reason.HEART_RATE_IMPLAUSIBLE
        }
        input.droppedPoints?.let { dropped ->
            val total = input.keptPoints + dropped
            if (total >= MIN_FIXES_FOR_DROPPED_CHECK && dropped.toDouble() / total > MAX_DROPPED_SHARE) reasons += Reason.MANY_POINTS_DROPPED
        }
        return Result(if (reasons.isEmpty()) DataQuality.OK else DataQuality.SUSPECT, reasons)
    }

    private fun fasterThanWorldRecord(input: Input): Boolean {
        // Each best effort against the record for exactly that distance.
        for ((meters, ms) in input.bestEffortsMillis) {
            val record = worldRecordSeconds[meters] ?: continue
            if (ms / 1000.0 < record) return true
        }
        // The whole run against the record speed of the longest standard distance it covered
        // (record speeds fall with distance, so this is the strictest fair bound).
        if (input.distanceMeters <= 0 || input.movingTimeMillis <= 0) return false
        val reference = worldRecordSeconds.entries.lastOrNull { it.key <= input.distanceMeters } ?: worldRecordSeconds.entries.first()
        val recordSpeed = reference.key / reference.value
        val speed = input.distanceMeters / (input.movingTimeMillis / 1000.0)
        return speed > recordSpeed
    }
}
