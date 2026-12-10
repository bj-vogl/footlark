package dev.placeholder.running.core.insight

import java.time.Instant
import java.time.LocalDate

/**
 * The data contract for the coach. Version 1 is extended until the first F-Droid
 * release and frozen from then on; later changes only by adding RunSummaryV2.
 *
 * Deliberately no GPS coordinates: positions reveal where the runner lives and runs.
 */
data class RunSummaryV1(
    val generatedAtMillis: Long,
    val runs: List<RunV1>,
    val weeklyTotals: List<WeekV1>,
    val goals: List<GoalV1> = emptyList(), // goal setup comes later
    /** When the user last confirmed medical clearance after reported symptoms. */
    val medicalClearanceAtMillis: Long? = null,
) {
    data class RunV1(
        val id: Long,
        val startedAtMillis: Long,
        val title: String?,
        val distanceMeters: Double,
        val movingTimeMillis: Long,
        val elapsedTimeMillis: Long,
        val averagePaceSecPerKm: Double?,
        val bestKmPaceSecPerKm: Double?,
        val elevationGainMeters: Double?,
        val elevationLossMeters: Double?,
        val averageHeartRateBpm: Double? = null, // with a heart-rate device
        /** Moving time in zones 0 (below 1) to 5, from the user's max heart rate; null without heart rate. */
        val timeInZonesMillis: List<Long>? = null,
        /** Heart-rate drift in percent (HeartRateDrift); null for short runs or without heart rate. */
        val heartRateDriftPercent: Double? = null,
        /** Average steps per minute over the moving time; null without a step counter. */
        val averageCadenceSpm: Double? = null,
        /** Steps while recording; null without a step counter. */
        val steps: Int? = null,
        val splits: List<SplitV1> = emptyList(),
        /** "How hard was it?", 1 to 10 (session RPE); null if skipped. */
        val effortRpe: Int? = null,
        /** "How do you feel?"; null if skipped. */
        val feeling: dev.placeholder.running.core.coach.Feeling? = null,
        /** After the user's confirmation: a confirmed run counts as OK. */
        val dataQuality: dev.placeholder.running.core.coach.DataQuality = dev.placeholder.running.core.coach.DataQuality.OK,
    )

    /** [elevationGainMeters] stays null until the app has a trustworthy elevation source (RunAnalysis). */
    data class SplitV1(val km: Int, val distanceMeters: Double, val durationMillis: Long, val elevationGainMeters: Double? = null)

    data class WeekV1(val weekStart: LocalDate, val runs: Int, val distanceMeters: Double, val movingTimeMillis: Long)

    data class GoalV1(val period: String, val metric: String, val target: Double, val startsOn: LocalDate)

    fun toJson(): String = Json.obj(
        "schema" to "RunSummaryV1",
        "generatedAt" to Instant.ofEpochMilli(generatedAtMillis).toString(),
        "runs" to runs.map { r ->
            Json.obj(
                "id" to r.id,
                "startedAt" to Instant.ofEpochMilli(r.startedAtMillis).toString(),
                "title" to r.title,
                "distanceM" to r.distanceMeters,
                "movingTimeMs" to r.movingTimeMillis,
                "elapsedTimeMs" to r.elapsedTimeMillis,
                "avgPaceSecPerKm" to r.averagePaceSecPerKm,
                "bestKmPaceSecPerKm" to r.bestKmPaceSecPerKm,
                "elevGainM" to r.elevationGainMeters,
                "elevLossM" to r.elevationLossMeters,
                "avgHeartRate" to r.averageHeartRateBpm,
                "timeInZonesMs" to r.timeInZonesMillis,
                "heartRateDriftPercent" to r.heartRateDriftPercent,
                "avgCadenceSpm" to r.averageCadenceSpm,
                "steps" to r.steps,
                "effortRpe" to r.effortRpe,
                "feeling" to r.feeling?.name,
                "dataQuality" to r.dataQuality.name,
                "splits" to r.splits.map { s ->
                    Json.obj("km" to s.km, "distanceM" to s.distanceMeters, "durationMs" to s.durationMillis, "elevGainM" to s.elevationGainMeters)
                },
            )
        },
        "weeklyTotals" to weeklyTotals.map { w ->
            Json.obj("weekStart" to w.weekStart.toString(), "runs" to w.runs, "distanceM" to w.distanceMeters, "movingTimeMs" to w.movingTimeMillis)
        },
        "medicalClearanceAt" to medicalClearanceAtMillis?.let { Instant.ofEpochMilli(it).toString() },
        "goals" to goals.map { g ->
            Json.obj("period" to g.period, "metric" to g.metric, "target" to g.target, "startsOn" to g.startsOn.toString())
        },
    ).toString()
}

/** A tiny JSON writer (objects, arrays, strings, numbers, booleans, null), enough for the export. */
internal object Json {
    class Obj(val entries: List<Pair<String, Any?>>) {
        override fun toString(): String = buildString { write(this, this@Obj) }
    }

    fun obj(vararg entries: Pair<String, Any?>) = Obj(entries.toList())

    private fun write(sb: StringBuilder, value: Any?) {
        when (value) {
            null -> sb.append("null")
            is Obj -> {
                sb.append('{')
                value.entries.forEachIndexed { i, (k, v) ->
                    if (i > 0) sb.append(',')
                    string(sb, k)
                    sb.append(':')
                    write(sb, v)
                }
                sb.append('}')
            }
            is List<*> -> {
                sb.append('[')
                value.forEachIndexed { i, v ->
                    if (i > 0) sb.append(',')
                    write(sb, v)
                }
                sb.append(']')
            }
            is String -> string(sb, value)
            is Boolean, is Int, is Long -> sb.append(value.toString())
            is Double -> sb.append(if (value.isFinite()) "%.3f".format(java.util.Locale.ROOT, value).trimEnd('0').trimEnd('.') else "null")
            is Float -> write(sb, value.toDouble())
            else -> string(sb, value.toString())
        }
    }

    private fun string(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) {
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c < ' ' -> sb.append("\\u%04x".format(c.code))
                else -> sb.append(c)
            }
        }
        sb.append('"')
    }
}
