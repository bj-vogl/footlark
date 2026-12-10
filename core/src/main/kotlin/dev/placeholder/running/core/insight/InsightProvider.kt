package dev.placeholder.running.core.insight

import dev.placeholder.running.core.Format
import dev.placeholder.running.core.coach.CoachDecision
import dev.placeholder.running.core.coach.DataQuality
import dev.placeholder.running.core.coach.FactEngine
import dev.placeholder.running.core.coach.Recommendation
import dev.placeholder.running.core.coach.SafetyGuard
import dev.placeholder.running.core.recording.RecordingEngine
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** What the runner asks for. Goal tips come with goal setup (later). */
sealed interface InsightRequest {
    /** How is the week containing [today] going, and what next? */
    data class ProgressCheck(val today: LocalDate) : InsightRequest

    /** Look at one run in the context of the recent ones. */
    data class RunReview(val runId: Long) : InsightRequest
}

/** One statement shown to the user. */
data class Insight(val text: String, val suggestions: List<String> = emptyList())

/** Texts plus the [CoachDecision] they are based on (for "Why?" and for validating AI wording). */
data class InsightResult(val insights: List<Insight>, val decision: CoachDecision)

/**
 * The seam for the coach: the rule-based narrator now, an LLM narrator later that
 * may only reword [InsightResult.decision]. Providers see only [RunSummaryV1], never raw tracks.
 */
fun interface InsightProvider {
    suspend fun insights(request: InsightRequest, data: RunSummaryV1, zone: ZoneId): InsightResult
}

/**
 * Default narrator: fixed templates, no AI, no network. Every number it writes comes from the
 * decision's facts, so its texts always pass OutputValidator (tested).
 */
class RuleNarrator : InsightProvider {
    private companion object {
        /** Below this, drift is normal day-to-day variation (*heuristic*). */
        const val DRIFT_NOTE_PERCENT = 5.0

        /** Within this many steps per minute of the recent runs, cadence counts as unchanged (*heuristic*). */
        const val CADENCE_SAME_SPM = 3

        /** Fewer earlier runs with cadence than this: no comparison, just the figure. */
        const val CADENCE_MIN_COMPARED = 2
    }

    override suspend fun insights(request: InsightRequest, data: RunSummaryV1, zone: ZoneId): InsightResult = when (request) {
        is InsightRequest.ProgressCheck -> progress(request.today, data, zone)
        is InsightRequest.RunReview -> review(request.runId, data)
    }

    private fun km(v: Double) = "%.1f".format(Locale.ENGLISH, v)

    private fun progress(today: LocalDate, data: RunSummaryV1, zone: ZoneId): InsightResult {
        val facts = FactEngine.compute(data, today, zone)
        val decision = SafetyGuard.decide(facts)
        val f = decision.facts
        // Symptoms reported: only the safety message, nothing that could distract from it (§5.5).
        if (decision.recommendation == Recommendation.SeeDoctor) return InsightResult(listOf(Insight(SafetyGuard.STOP_MESSAGE)), decision)
        val out = mutableListOf<Insight>()

        // What happened (facts only).
        val runs = f.getValue("runsThisWeek").toInt()
        out += Insight(
            when (runs) {
                0 -> "No runs yet this week; last week ${km(f.getValue("lastWeekKm"))} km."
                1 -> "1 run this week, ${km(f.getValue("thisWeekKm"))} km; last week ${km(f.getValue("lastWeekKm"))} km."
                else -> "$runs runs this week, ${km(f.getValue("thisWeekKm"))} km; last week ${km(f.getValue("lastWeekKm"))} km."
            },
        )

        // What next (exactly what the SafetyGuard decided, nothing more).
        out += when (val r = decision.recommendation) {
            Recommendation.SeeDoctor -> Insight(SafetyGuard.STOP_MESSAGE) // handled above; kept for exhaustiveness
            Recommendation.Rest -> if ("hardRunsInARow" in decision.reasons) {
                Insight("Your last ${f.getValue("hardRunsInARow").toInt()} runs were hard. Take a rest day before the next one.")
            } else {
                Insight("You ran on ${f.getValue("runDaysLast7").toInt()} of the last seven days. Take a rest day.")
            }
            is Recommendation.Comeback -> Insight(
                "Welcome back after ${f.getValue("daysSinceLastRun").toInt()} days. Keep this week easy: at most ${km(r.maxKm)} km.",
            )
            is Recommendation.WeeklyTarget -> Insight(
                "This week, aim for at most ${km(r.maxKm)} km, about ${f.getValue("growthCapPercent").roundToInt()} % above your recent weekly average.",
            )
            Recommendation.FactsOnly -> Insight("Keep it up. After a few more runs the coach can suggest a weekly target.")
        }
        return InsightResult(out, decision)
    }

    private fun review(runId: Long, data: RunSummaryV1): InsightResult {
        val run = data.runs.firstOrNull { it.id == runId }
        val earlier = data.runs
            .filter { run != null && it.startedAtMillis < run.startedAtMillis && it.dataQuality == DataQuality.OK }
            .sortedByDescending { it.startedAtMillis }
            .take(5)
        val facts = mutableMapOf<String, Double>()
        val out = mutableListOf<Insight>()
        if (run != null) {
            val pace = run.averagePaceSecPerKm
            val recentPace = RecordingEngine.pace(earlier.sumOf { it.distanceMeters }, earlier.sumOf { it.movingTimeMillis })
            if (pace != null && recentPace != null) {
                val diff = (recentPace - pace).roundToInt()
                facts["pace"] = pace
                facts["paceDifference"] = abs(diff).toDouble()
                facts["comparedRuns"] = earlier.size.toDouble()
                out += when {
                    abs(diff) <= 5 -> Insight("Average pace ${Format.pace(pace)} min/km, close to your recent runs.")
                    diff > 0 -> Insight("Average pace ${Format.pace(pace)} min/km, $diff s/km faster than your last ${earlier.size} runs.")
                    else -> Insight("Average pace ${Format.pace(pace)} min/km, ${-diff} s/km slower than your last ${earlier.size} runs.")
                }
            }
            if (earlier.isNotEmpty() && run.distanceMeters > earlier.maxOf { it.distanceMeters }) {
                facts["runsCompared"] = earlier.size + 1.0
                out += Insight("Your longest run of the last ${earlier.size + 1}.")
            }
            // Heart-rate drift: only ever a reason to take it easier, never a target.
            run.heartRateDriftPercent?.takeIf { it >= DRIFT_NOTE_PERCENT }?.let { drift ->
                val d = drift.roundToInt()
                facts["heartRateDriftPercent"] = d.toDouble()
                out += Insight("Your heart rate rose by about $d % relative to your pace in the second half: often fatigue, heat or too little to drink. Take the next run easy.")
            }
            cadence(run, earlier, facts)?.let { out += it }
            val splits = run.splits.filter { it.distanceMeters >= 999.0 }
            if (splits.size >= 2) {
                val half = splits.size / 2
                val first = splits.take(half).sumOf { it.durationMillis }.toDouble() / half
                val second = splits.drop(half).sumOf { it.durationMillis }.toDouble() / (splits.size - half)
                if (second < first - 2_000) out += Insight("Negative split: the second half was faster than the first.")
            }
        }
        return InsightResult(out, CoachDecision(Recommendation.FactsOnly, listOf("runReview"), facts))
    }

    /**
     * Cadence: facts only, never a target. A "right" cadence depends on the runner's height,
     * speed and terrain, and the coach may not recommend a technique change.
     */
    private fun cadence(run: RunSummaryV1.RunV1, earlier: List<RunSummaryV1.RunV1>, facts: MutableMap<String, Double>): Insight? {
        val spm = run.averageCadenceSpm ?: return null
        val cadence = spm.roundToInt()
        facts["cadence"] = cadence.toDouble()
        val recent = earlier.mapNotNull { it.averageCadenceSpm }
        val text = StringBuilder("Cadence $cadence steps/min")
        if (recent.size >= CADENCE_MIN_COMPARED) {
            val diff = (spm - recent.average()).roundToInt()
            facts["cadenceDifference"] = abs(diff).toDouble()
            facts["cadenceComparedRuns"] = recent.size.toDouble()
            text.append(
                when {
                    abs(diff) <= CADENCE_SAME_SPM -> ", close to your last ${recent.size} runs"
                    diff > 0 -> ", $diff higher than your last ${recent.size} runs"
                    else -> ", ${-diff} lower than your last ${recent.size} runs"
                },
            )
        }
        text.append('.')
        dev.placeholder.running.core.steps.StepStats.stepLength(run.distanceMeters, run.steps)?.let { length ->
            val m = Math.round(length * 100) / 100.0
            facts["stepLength"] = m
            text.append(" Average step length ${"%.2f".format(Locale.ENGLISH, m)} m.")
        }
        return Insight(text.toString())
    }
}
