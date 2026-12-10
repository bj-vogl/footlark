package dev.placeholder.running.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.placeholder.running.core.location.Clock
import dev.placeholder.running.core.location.LocationFix
import dev.placeholder.running.core.recording.RecordingEngine
import dev.placeholder.running.core.recording.RunStatus
import dev.placeholder.running.core.recording.TrackPoint
import dev.placeholder.running.core.coach.Feeling
import dev.placeholder.running.core.signals.IntervalPlan
import dev.placeholder.running.core.signals.IntervalRecord
import dev.placeholder.running.core.signals.Phase
import dev.placeholder.running.core.signals.PhaseMark
import dev.placeholder.running.data.db.RunningDatabase
import dev.placeholder.running.data.db.effectiveQuality
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Room on an in-memory database, run on the JVM with Robolectric (so it also runs in CI). */
@RunWith(AndroidJUnit4::class)
class RunRepositoryTest {
    private lateinit var db: RunningDatabase
    private lateinit var repo: RunRepository
    private var now = 1_700_000_000_000L
    private val clock = Clock { now }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, RunningDatabase::class.java).allowMainThreadQueries().build()
        repo = RunRepository(db)
    }

    @After
    fun tearDown() = db.close()

    private fun fix(metersNorth: Double) = LocationFix(52.47 + metersNorth / 111_195.0, 13.40, 5f, now)

    @Test
    fun recordedRunCanBeRecoveredAndFinished() = runTest {
        val engine = RecordingEngine(clock)
        val runId = repo.createRun(engine.snapshot().startedAtMillis)
        val batch = mutableListOf<TrackPoint>()
        batch += engine.onFix(fix(0.0))
        for (i in 1..30) {
            now += 1000
            batch += engine.onFix(fix(i * 3.0))
        }
        repo.saveProgress(runId, batch, engine.snapshot(), now)

        // The process dies here; on the next start the run is found and rebuilt.
        val unfinished = repo.findUnfinishedRun()
        assertNotNull(unfinished)
        assertEquals(runId, unfinished!!.run.id)
        assertEquals(28, unfinished.restored.points.size) // start phase: 3, 6 and 9 m are not stored
        val restored = RecordingEngine(clock, restored = unfinished.restored)
        assertEquals(engine.snapshot().distanceMeters, restored.snapshot().distanceMeters, 1e-6)

        val done = restored.finish()
        repo.finishRun(runId, emptyList(), done, now)
        assertNull(repo.findUnfinishedRun())
        val stored = repo.getRun(runId)!!
        assertEquals(RunStatus.FINISHED.name, stored.status)
        assertEquals(90.0, stored.distanceM, 0.5)
        assertEquals(now, stored.endedAt)
    }

    /** Code review, 2026-11-27: the heart-rate plausibility check was never given the readings. */
    @Test
    fun implausibleHeartRatesMakeTheRunSuspect() = runTest {
        fun track(bpm: (Int) -> Int) = (0..300).map { s ->
            TrackPoint(s, 0, LocationFix(52.47 + s * 3.0 / 111_195.0, 13.40, 5f, now + s * 1000L), heartRateBpm = bpm(s))
        }
        val good = repo.importRun("Good strap", track { 150 })
        val broken = repo.importRun("Broken strap", track { if (it % 5 == 0) 245 else 150 }) // 20 % above 230
        assertEquals("OK", repo.getRun(good)!!.dataQuality)
        assertEquals("SUSPECT", repo.getRun(broken)!!.dataQuality)
        assertTrue(repo.getRun(broken)!!.qualityReasons!!.contains("HEART_RATE_IMPLAUSIBLE"))
    }

    @Test
    fun savingTheSameBatchTwiceDoesNotDuplicatePoints() = runTest {
        val engine = RecordingEngine(clock)
        val runId = repo.createRun(now)
        engine.onFix(fix(0.0))
        now += 1000
        val points = engine.onFix(fix(3.0).copy(speedMetersPerSecond = 3f)) // moving: start point + this one
        repo.saveProgress(runId, points, engine.snapshot(), now)
        repo.saveProgress(runId, points, engine.snapshot(), now)
        assertEquals(2, repo.points(runId).size)
    }

    @Test
    fun deletingARunDeletesItsPoints() = runTest {
        val engine = RecordingEngine(clock)
        val runId = repo.createRun(now)
        engine.onFix(fix(0.0))
        now += 1000
        repo.saveProgress(runId, engine.onFix(fix(3.0).copy(speedMetersPerSecond = 3f)), engine.snapshot(), now)
        assertEquals(2, db.runDao().pointCount(runId))
        repo.deleteRun(runId)
        assertNull(repo.getRun(runId))
        assertEquals(0, db.runDao().pointCount(runId))
    }

    /** Emulator, 2026-11-27: 2:27 moving time on the summary, 2:42 in the only split. */
    @Test
    fun finishedTotalsMatchTheSplitsAfterStandingAtTheStart() = runTest {
        val engine = RecordingEngine(clock)
        val runId = repo.createRun(now)
        val batch = mutableListOf<TrackPoint>()
        batch += engine.onFix(fix(0.0))
        repeat(30) { // standing at the start: auto-pause, no moving time
            now += 1000
            batch += engine.onFix(fix(0.0))
        }
        for (i in 1..400) { // then 1.2 km at 3 m/s
            now += 1000
            batch += engine.onFix(fix(i * 3.0))
        }
        repo.finishRun(runId, batch, engine.finish(), now)
        val run = repo.getRun(runId)!!
        val analysis = dev.placeholder.running.core.analysis.RunAnalysis.of(repo.points(runId))
        assertEquals(analysis.movingTimeMillis, run.movingTimeMs)
        assertEquals(analysis.splits.sumOf { it.durationMillis }.toDouble(), run.movingTimeMs.toDouble(), 2.0)
        assertEquals(analysis.distanceMeters, run.distanceM, 0.01)
        // The 30 s at the start are not moving time: 400 s of running, give or take the resume check.
        assertEquals(400.0, run.movingTimeMs / 1000.0, 5.0)
    }

    @Test
    fun stepsAndCadenceAreStoredAndSurviveARestore() = runTest {
        val engine = RecordingEngine(clock)
        val runId = repo.createRun(now)
        val batch = mutableListOf<TrackPoint>()
        var counter = 9_000L
        batch += engine.onFix(fix(0.0))
        for (i in 1..300) { // 5 min at 3 m/s and 180 steps per minute
            now += 1000
            if (i % 2 == 0) { counter += 6; engine.onSteps(dev.placeholder.running.core.steps.StepReading(counter, now)) }
            batch += engine.onFix(fix(i * 3.0))
            if (i == 150) { repo.saveProgress(runId, batch.toList(), engine.snapshot(), now); batch.clear() }
        }
        // Halfway the steps are saved with the progress, so a restored run continues from them.
        assertEquals(engine.snapshot().steps!!.toDouble(), 900.0, 10.0)
        repo.finishRun(runId, batch, engine.finish(), now)
        val run = repo.getRun(runId)!!
        assertEquals(900.0, run.steps!!.toDouble(), 10.0)
        assertEquals(180.0, run.avgCadenceSpm!!, 4.0)
        assertTrue(repo.points(runId).count { it.cadenceSpm != null } > 250)
    }

    @Test
    fun finishingStoresDerivedValuesAndTitleCanBeEdited() = runTest {
        val engine = RecordingEngine(clock)
        val runId = repo.createRun(now)
        val batch = mutableListOf<TrackPoint>()
        batch += engine.onFix(fix(0.0).copy(altitudeMeters = 40.0))
        for (i in 1..400) { // 1.2 km, climbing 20 m
            now += 1000
            batch += engine.onFix(fix(i * 3.0).copy(altitudeMeters = 40.0 + i * 0.05))
        }
        repo.finishRun(runId, batch, engine.finish(), now)
        val run = repo.getRun(runId)!!
        assertNull("no elevation from GPS altitude: too unreliable on phones", run.elevGainM)
        assertNull(run.elevLossM)
        assertEquals(333.3, run.bestKmPaceSecPerKm!!, 1.0)

        repo.updateTitleAndNote(runId, "  Morning loop ", "   ")
        assertEquals("Morning loop", repo.getRun(runId)!!.title)
        assertNull(repo.getRun(runId)!!.note)
    }

    @Test
    fun importedRunIsFinishedWithDerivedValuesAndOutdatedRunsAreRefreshed() = runTest {
        val points = (0..2000).map { i -> // 6 km at 3 m/s
            TrackPoint(i, segment = if (i < 1000) 0 else 1, fix = LocationFix(52.47 + i * 3.0 / 111_195.0, 13.40, 4f, now + i * 1000L, altitudeMeters = 40.0))
        }
        val id = repo.importRun("  Imported  ", points)
        val run = repo.getRun(id)!!
        assertEquals("FINISHED", run.status)
        assertEquals("Imported", run.title)
        assertEquals(6_000.0, run.distanceM, 5.0) // the pause gap (one 3 m step) is not counted
        assertNotNull(run.best5kMs)
        assertNull(run.best10kMs)
        assertNotNull(run.polylineEncoded)
        assertEquals(2001, repo.points(id).size)

        db.openHelper.writableDatabase.execSQL("UPDATE run SET schemaVersion = 1, best5kMs = NULL WHERE id = $id")
        assertEquals(1, repo.refreshOutdated())
        assertNotNull(repo.getRun(id)!!.best5kMs)
        assertEquals(0, repo.refreshOutdated())
    }

    @Test
    fun effortFeelingQualityAndConfirmation() = runTest {
        val points = (0..600).map { i -> TrackPoint(i, 0, LocationFix(52.47 + i * 3.0 / 111_195.0, 13.40, 4f, now + i * 1000L)) }
        val ok = repo.importRun("Steady", points)
        assertEquals("OK", repo.getRun(ok)!!.dataQuality)

        // A GPS jump: 1 km "run" in 60 s somewhere in the middle.
        val glitch = (0..600).map { i ->
            val meters = if (i < 300) i * 3.0 else if (i < 360) 900 + (i - 300) * 17.0 else 1920 + (i - 360) * 3.0
            TrackPoint(i, 0, LocationFix(52.47 + meters / 111_195.0, 13.40, 4f, now + i * 1000L))
        }
        val suspect = repo.importRun("Glitch", glitch)
        val run = repo.getRun(suspect)!!
        assertEquals("SUSPECT", run.dataQuality)
        assertEquals("SUSPECT", run.effectiveQuality)
        repo.confirmQuality(suspect)
        assertEquals("OK", repo.getRun(suspect)!!.effectiveQuality)

        repo.updateEffortAndFeeling(ok, 7, Feeling.SORE)
        assertEquals(7, repo.getRun(ok)!!.effortRpe)
        assertEquals("SORE", repo.getRun(ok)!!.feeling)
    }

    @Test
    fun pointsKeepAllFields() = runTest {
        val runId = repo.createRun(now)
        val original = TrackPoint(
            seq = 0,
            segment = 2,
            fix = LocationFix(52.1, 13.2, 4.5f, now, altitudeMeters = 41.0, speedMetersPerSecond = 3.1f, bearingDegrees = 90f),
        )
        repo.saveProgress(runId, listOf(original), RecordingEngine(clock).snapshot(), now)
        assertEquals(original, repo.points(runId).single())
    }

    @Test
    fun intervalSessionIsStoredWithTheRunAndReadBack() = runTest {
        val engine = RecordingEngine(clock)
        val id = repo.createRun(now)
        val record = IntervalRecord(
            IntervalPlan(walkSec = 120, runSec = 60, rounds = 3), roundsCompleted = 2,
            phases = listOf(PhaseMark(now, Phase.WALK), PhaseMark(now + 120_000, Phase.RUN)),
            endedAtMillis = now + 200_000,
        )
        repo.finishRun(id, emptyList(), engine.finish(), now + 200_000, record)
        val run = repo.getRun(id)!!
        assertEquals("INTERVALS", run.planMode)
        assertEquals(record, run.intervalRecord)
        // A plain run has none; broken JSON reads as none instead of crashing.
        assertNull(repo.getRun(repo.createRun(now))!!.intervalRecord)
        assertNull(IntervalRecordJson.read("{\"walkSec\": \"x\"}"))
        assertNull(IntervalRecordJson.read("not json"))
    }
}
