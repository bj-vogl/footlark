package dev.placeholder.running.core.stats

import dev.placeholder.running.core.recording.RecordingEngine
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** What statistics and records need from a finished run (one row of the `run` table). */
data class RunFacts(
    val id: Long,
    val startedAtMillis: Long,
    val distanceMeters: Double,
    val movingTimeMillis: Long,
    /** Fastest continuous stretch per distance (metres → ms), see RunAnalysis.bestEffortsMillis. */
    val bestEffortsMillis: Map<Int, Long> = emptyMap(),
    /** Data-quality check said SUSPECT and the user did not confirm it: no records, no badges. */
    val suspect: Boolean = false,
    /** A walk-run session: its pace mixes in walking, so it is never compared on pace. */
    val walkRun: Boolean = false,
    /** Steps from the step counter; null when the run has none. */
    val steps: Int? = null,
)

data class Totals(val runs: Int, val distanceMeters: Double, val movingTimeMillis: Long, val steps: Long = 0) {
    val averagePaceSecPerKm: Double? get() = RecordingEngine.pace(distanceMeters, movingTimeMillis)

    companion object {
        val EMPTY = Totals(0, 0.0, 0)
        fun of(runs: List<RunFacts>) = Totals(runs.size, runs.sumOf { it.distanceMeters }, runs.sumOf { it.movingTimeMillis }, runs.sumOf { (it.steps ?: 0).toLong() })
    }
}

/** Totals for one calendar week (Monday–Sunday) or month, in the phone's time zone. */
data class PeriodTotals(val start: LocalDate, val totals: Totals)

object Stats {
    fun localDate(run: RunFacts, zone: ZoneId): LocalDate = Instant.ofEpochMilli(run.startedAtMillis).atZone(zone).toLocalDate()

    fun weekStart(date: LocalDate): LocalDate = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    /** The last [count] weeks up to and including the week of [today], oldest first; empty weeks included. */
    fun weekly(runs: List<RunFacts>, today: LocalDate, zone: ZoneId, count: Int = 12): List<PeriodTotals> {
        val thisWeek = weekStart(today)
        val byWeek = runs.groupBy { weekStart(localDate(it, zone)) }
        return (count - 1 downTo 0).map { k ->
            val start = thisWeek.minusWeeks(k.toLong())
            PeriodTotals(start, Totals.of(byWeek[start].orEmpty()))
        }
    }

    /** The last [count] months up to and including the month of [today], oldest first. */
    fun monthly(runs: List<RunFacts>, today: LocalDate, zone: ZoneId, count: Int = 12): List<PeriodTotals> {
        val thisMonth = YearMonth.from(today)
        val byMonth = runs.groupBy { YearMonth.from(localDate(it, zone)) }
        return (count - 1 downTo 0).map { k ->
            val month = thisMonth.minusMonths(k.toLong())
            PeriodTotals(month.atDay(1), Totals.of(byMonth[month].orEmpty()))
        }
    }

    fun inRange(runs: List<RunFacts>, from: LocalDate, toExclusive: LocalDate, zone: ZoneId): List<RunFacts> =
        runs.filter { localDate(it, zone).let { d -> !d.isBefore(from) && d.isBefore(toExclusive) } }
}

/** Personal record types; not stored, computed from the runs so they are never out of date. */
enum class RecordType { FASTEST_1K, FASTEST_5K, FASTEST_10K, FASTEST_HALF, FASTEST_MARATHON, LONGEST_RUN, BIGGEST_WEEK }

/**
 * [value]: milliseconds for the FASTEST_* types, metres for LONGEST_RUN and BIGGEST_WEEK.
 * [runId] is the run that set it; for BIGGEST_WEEK the week's last run, and [weekStart] its Monday.
 */
data class PersonalRecord(
    val type: RecordType,
    val runId: Long,
    val value: Double,
    val achievedAtMillis: Long,
    val weekStart: LocalDate? = null,
)

/**
 * Records computed from the runs themselves, not stored separately: adding or deleting a run
 * changes them automatically. Ties go to the earlier run.
 */
object PersonalRecords {
    private val effortTypes = mapOf(
        RecordType.FASTEST_1K to 1_000,
        RecordType.FASTEST_5K to 5_000,
        RecordType.FASTEST_10K to 10_000,
        RecordType.FASTEST_HALF to 21_097,
        RecordType.FASTEST_MARATHON to 42_195,
    )

    /** Records from [runs]; suspect runs never count. [zone] decides which week a run belongs to. */
    fun of(runs: List<RunFacts>, zone: ZoneId = ZoneId.systemDefault()): List<PersonalRecord> {
        val ordered = runs.filter { !it.suspect }.sortedBy { it.startedAtMillis }
        val records = mutableListOf<PersonalRecord>()
        for ((type, meters) in effortTypes) {
            ordered.mapNotNull { r -> r.bestEffortsMillis[meters]?.let { r to it } }
                .minByOrNull { it.second }
                ?.let { (r, ms) -> records += PersonalRecord(type, r.id, ms.toDouble(), r.startedAtMillis) }
        }
        ordered.filter { it.distanceMeters > 0 }.maxByOrNull { it.distanceMeters }
            ?.let { records += PersonalRecord(RecordType.LONGEST_RUN, it.id, it.distanceMeters, it.startedAtMillis) }
        // Biggest week: Monday to Sunday in the phone's time zone; ties go to the earlier week.
        ordered.groupBy { Stats.weekStart(Stats.localDate(it, zone)) }
            .map { (week, rs) -> Triple(week, rs.sumOf { it.distanceMeters }, rs.last()) }
            .filter { it.second > 0 }
            .maxWithOrNull(compareBy<Triple<LocalDate, Double, RunFacts>> { it.second }.thenByDescending { it.first })
            ?.let { (week, meters, last) -> records += PersonalRecord(RecordType.BIGGEST_WEEK, last.id, meters, last.startedAtMillis, week) }
        return records
    }
}
