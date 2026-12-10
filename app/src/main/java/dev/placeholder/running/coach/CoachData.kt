package dev.placeholder.running.coach

import dev.placeholder.running.core.analysis.RunAnalysis
import dev.placeholder.running.core.coach.DataQuality
import dev.placeholder.running.core.coach.Feeling
import dev.placeholder.running.core.insight.RunSummaryV1
import dev.placeholder.running.core.stats.RunFacts
import dev.placeholder.running.core.stats.Stats
import dev.placeholder.running.data.RunRepository
import dev.placeholder.running.data.db.RunEntity
import dev.placeholder.running.data.db.effectiveQuality
import java.time.LocalDate
import java.time.ZoneId

/**
 * Builds the coach's data contract from the database: summaries only, never the
 * GPS track or the route polyline. Used for the JSON export and for the coach's insights.
 */
object CoachData {
    fun feelingOf(run: RunEntity): Feeling? = run.feeling?.let { name -> Feeling.entries.firstOrNull { it.name == name } }

    fun qualityOf(run: RunEntity): DataQuality = if (run.effectiveQuality == DataQuality.SUSPECT.name) DataQuality.SUSPECT else DataQuality.OK

    /** [withSplits] reads each run's points; leave it off where only totals are needed. */
    suspend fun summary(
        repository: RunRepository,
        runs: List<RunEntity>,
        medicalClearanceAtMillis: Long?,
        zone: ZoneId = ZoneId.systemDefault(),
        withSplits: Boolean = true,
        /** For time in zones. */
        maxHeartRate: Int = dev.placeholder.running.core.heartrate.HeartRateZones.DEFAULT_MAX_HR,
    ): RunSummaryV1 = RunSummaryV1(
        generatedAtMillis = System.currentTimeMillis(),
        runs = runs.map { r ->
            val analysis = if (withSplits) RunAnalysis.of(repository.points(r.id)) else null
            val splits = analysis?.splits.orEmpty()
            RunSummaryV1.RunV1(
                id = r.id, startedAtMillis = r.startedAt, title = r.title, distanceMeters = r.distanceM,
                movingTimeMillis = r.movingTimeMs, elapsedTimeMillis = r.elapsedTimeMs, averagePaceSecPerKm = r.avgPaceSecPerKm,
                bestKmPaceSecPerKm = r.bestKmPaceSecPerKm, elevationGainMeters = r.elevGainM, elevationLossMeters = r.elevLossM,
                averageHeartRateBpm = r.avgHeartRate,
                timeInZonesMillis = analysis?.heartRateByTime?.takeIf { it.size >= 2 }
                    ?.let { dev.placeholder.running.core.heartrate.HeartRateZones.timeInZones(it, maxHeartRate).toList() },
                heartRateDriftPercent = analysis?.heartRateDriftPercent,
                averageCadenceSpm = r.avgCadenceSpm,
                steps = r.steps,
                splits = splits.map { RunSummaryV1.SplitV1(it.index + 1, it.distanceMeters, it.durationMillis) },
                effortRpe = r.effortRpe,
                feeling = feelingOf(r),
                dataQuality = qualityOf(r),
            )
        },
        weeklyTotals = Stats.weekly(
            runs.filter { qualityOf(it) == DataQuality.OK }.map { RunFacts(it.id, it.startedAt, it.distanceM, it.movingTimeMs) },
            LocalDate.now(zone), zone, count = 52,
        ).map { RunSummaryV1.WeekV1(it.start, it.totals.runs, it.totals.distanceMeters, it.totals.movingTimeMillis) },
        medicalClearanceAtMillis = medicalClearanceAtMillis,
    )
}
