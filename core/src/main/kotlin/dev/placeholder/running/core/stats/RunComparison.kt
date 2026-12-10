package dev.placeholder.running.core.stats

import dev.placeholder.running.core.recording.RecordingEngine
import kotlin.math.abs

/** The run summary's figures that can carry an arrow. */
enum class Figure { DISTANCE, MOVING_TIME, AVG_PACE, FASTEST_1K, FASTEST_5K, FASTEST_10K }

/** [RECORD]: beats every earlier run; [BETTER]/[WORSE]: against the 4 weeks before the run. */
enum class Trend { RECORD, BETTER, WORSE }

/**
 * Arrows on the run summary: a figure that beats the best
 * of all earlier runs is a new record; otherwise it goes up or down against the average of the
 * [WINDOW_DAYS] days before the run. "Up" always means better: longer, or faster.
 *
 * A figure gets no arrow when there is nothing to compare with (first run, no runs in the window),
 * or when it is within [SAME_BAND] of the average. Suspect runs get none, and are never compared
 * against (like [PersonalRecords]); walk-run sessions get no pace arrows and set no pace records.
 * Only figures that are records in [PersonalRecords] can be a [Trend.RECORD], with the same
 * tie rule (an equal value stays the earlier run's record).
 */
object RunComparison {
    const val WINDOW_DAYS = 28
    const val SAME_BAND = 0.02
    private const val DAY_MS = 24L * 60 * 60 * 1000

    fun of(run: RunFacts, all: List<RunFacts>): Map<Figure, Trend> {
        if (run.suspect) return emptyMap()
        val earlier = all.filter { it.id != run.id && !it.suspect && it.startedAtMillis < run.startedAtMillis }
        val recent = earlier.filter { it.startedAtMillis >= run.startedAtMillis - WINDOW_DAYS * DAY_MS }
        val out = linkedMapOf<Figure, Trend>()

        fun judge(figure: Figure, higherIsBetter: Boolean, isRecordType: Boolean, valueOf: (RunFacts) -> Double?) {
            val value = valueOf(run)?.takeIf { it > 0 } ?: return
            fun better(a: Double, b: Double) = if (higherIsBetter) a > b else a < b
            if (isRecordType) {
                val values = earlier.mapNotNull { valueOf(it)?.takeIf { v -> v > 0 } }
                val best = if (higherIsBetter) values.maxOrNull() else values.minOrNull()
                if (best != null && better(value, best)) {
                    out[figure] = Trend.RECORD
                    return
                }
            }
            val average = recent.mapNotNull { valueOf(it)?.takeIf { v -> v > 0 } }.takeIf { it.isNotEmpty() }?.average() ?: return
            if (abs(value - average) / average < SAME_BAND) return
            out[figure] = if (better(value, average)) Trend.BETTER else Trend.WORSE
        }

        judge(Figure.DISTANCE, higherIsBetter = true, isRecordType = true) { it.distanceMeters }
        judge(Figure.MOVING_TIME, higherIsBetter = true, isRecordType = false) { it.movingTimeMillis.toDouble() }
        if (!run.walkRun) {
            // Walk-run sessions have no best efforts (toFacts), so they drop out of these by themselves.
            judge(Figure.AVG_PACE, higherIsBetter = false, isRecordType = false) { r ->
                if (r.walkRun) null else RecordingEngine.pace(r.distanceMeters, r.movingTimeMillis)
            }
            judge(Figure.FASTEST_1K, higherIsBetter = false, isRecordType = true) { it.bestEffortsMillis[1_000]?.toDouble() }
            judge(Figure.FASTEST_5K, higherIsBetter = false, isRecordType = true) { it.bestEffortsMillis[5_000]?.toDouble() }
            judge(Figure.FASTEST_10K, higherIsBetter = false, isRecordType = true) { it.bestEffortsMillis[10_000]?.toDouble() }
        }
        return out
    }
}
