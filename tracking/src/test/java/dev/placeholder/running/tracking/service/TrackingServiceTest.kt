package dev.placeholder.running.tracking.service

import android.Manifest
import android.app.Application
import android.content.Intent
import android.os.Looper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.placeholder.running.core.gpx.GpxReader
import dev.placeholder.running.core.location.Clock
import dev.placeholder.running.core.location.Geo
import dev.placeholder.running.core.location.LocationFix
import dev.placeholder.running.core.location.LocationSource
import dev.placeholder.running.core.recording.RecordingConfig
import dev.placeholder.running.core.recording.RunStatus
import dev.placeholder.running.core.gamification.RecordTargets
import dev.placeholder.running.core.heartrate.FakeHeartRateSource
import dev.placeholder.running.core.heartrate.HeartRateSource
import dev.placeholder.running.core.exploration.Mission
import dev.placeholder.running.core.exploration.Square
import dev.placeholder.running.core.signals.Cue
import dev.placeholder.running.core.signals.SignalSettings
import dev.placeholder.running.core.signals.IntervalOptions
import dev.placeholder.running.core.signals.IntervalPlan
import dev.placeholder.running.core.signals.Phase
import dev.placeholder.running.core.signals.SignalPlayer
import dev.placeholder.running.data.RunRepository
import dev.placeholder.running.data.intervalRecord
import dev.placeholder.running.data.db.RunningDatabase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.abs

/** Test application that hands the service fakes instead of the real GPS. */
class TestApp : Application(), TrackingGraphProvider {
    lateinit var graph: TrackingGraph
    override val trackingGraph: TrackingGraph get() = graph
}

class FakeGraph(db: RunningDatabase, private val time: () -> Long) : TrackingGraph {
    val fixes = MutableSharedFlow<LocationFix>(extraBufferCapacity = 64)
    override val locationSource = object : LocationSource {
        override val fixes = this@FakeGraph.fixes
    }
    override val runRepository = RunRepository(db)
    override val clock = Clock { time() }
    override val recordingConfig = RecordingConfig()

    /** What [recordTargets] hands out; set by a test before Start. */
    var targets: RecordTargets = RecordTargets.NONE

    /** If set, the next [recordTargets] call waits for it (a slow start). */
    var targetsGate: CompletableDeferred<Unit>? = null
    override suspend fun recordTargets(walkRun: Boolean): RecordTargets {
        targetsGate?.let { gate ->
            targetsGate = null
            gate.await()
        }
        return targets
    }

    var heartRate: HeartRateSource = HeartRateSource.None
    var signals = SignalSettings()
    override val signalSettings get() = signals
    override val heartRateSource get() = heartRate

    var mission: ActiveMission? = null
    override suspend fun activeMission() = mission

    /** Every cue played, with the virtual time it played at. */
    val played = mutableListOf<Pair<Long, Cue>>()
    override val signalPlayer = object : SignalPlayer {
        override fun play(cue: Cue) {
            played += time() to cue
        }
    }
}

/**
 * The real TrackingService on Robolectric: commands, batching, stop and the start/stop races.
 * Room runs on real IO threads, so the tests poll until the database shows the expected state.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class TrackingServiceTest {
    private lateinit var app: TestApp
    private lateinit var db: RunningDatabase
    private lateinit var graph: FakeGraph
    private var now = 1_700_000_000_000L
    private lateinit var controller: ServiceController<TrackingService>

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.FOREGROUND_SERVICE,
            Manifest.permission.FOREGROUND_SERVICE_LOCATION,
        )
        db = Room.inMemoryDatabaseBuilder(app, RunningDatabase::class.java).build()
        graph = FakeGraph(db) { now }
        app.graph = graph
        Tracking.publish(TrackingState.Idle)
        controller = Robolectric.buildService(TrackingService::class.java).create()
    }

    @After
    fun tearDown() {
        runCatching { controller.destroy() }
        db.close()
        Tracking.publish(TrackingState.Idle)
        Tracking.publishTrack(LiveTrack.EMPTY)
    }

    private fun command(action: String) {
        controller.get().onStartCommand(Intent(app, TrackingService::class.java).setAction(action), 0, 1)
    }

    /** Runs the main looper and waits for IO until [condition] holds (max 5 s). */
    private fun awaitUntil(message: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        }
        throw AssertionError("Timed out: $message")
    }

    private fun sendFix(metersNorth: Double) {
        graph.fixes.tryEmit(LocationFix(52.47 + metersNorth / 111_195.0, 13.40, 5f, now))
        shadowOf(Looper.getMainLooper()).idle()
    }


    @Test
    fun startRecordStopSavesFinishedRunWithPoints() {
        command(TrackingService.ACTION_START)
        awaitUntil("run row created") { (Tracking.state.value as? TrackingState.Active)?.runId != null }
        for (i in 0..20) {
            now += 1000
            sendFix(i * 3.0)
        }
        // The live map line has every kept point, in order, before anything is saved.
        assertEquals((0 until 18).toList(), Tracking.liveTrack.value.points.map { it.seq })
        command(TrackingService.ACTION_STOP)
        awaitUntil("finished") { Tracking.state.value is TrackingState.Finished }
        assertTrue("line cleared after Stop", Tracking.liveTrack.value.points.isEmpty())

        val finished = Tracking.state.value as TrackingState.Finished
        val run = runBlocking { db.runDao().getRun(finished.runId) }!!
        assertEquals(RunStatus.FINISHED.name, run.status)
        assertEquals(60.0, run.distanceM, 0.5)
        // Start phase: the fixes at 3, 6 and 9 m are within 10 m of the start point and not stored.
        assertEquals(18, runBlocking { db.runDao().pointCount(finished.runId) })
        assertNull(runBlocking { db.runDao().findUnfinished() })
    }

    /** Stop arriving before the run row exists must not leave an "unfinished" run behind. */
    @Test
    fun stopImmediatelyAfterStartLeavesNoUnfinishedRun() {
        command(TrackingService.ACTION_START)
        command(TrackingService.ACTION_STOP) // no looper idle in between
        // The service stops itself only after the run row, if one was created, was saved or deleted.
        awaitUntil("service done") { shadowOf(controller.get()).isStoppedBySelf }
        assertTrue(Tracking.state.value !is TrackingState.Active)
        assertNull(runBlocking { db.runDao().findUnfinished() })
    }

    /** Start arriving while the previous run is still being saved starts a new run instead of being lost. */
    @Test
    fun startDuringStopBeginsANewRun() {
        command(TrackingService.ACTION_START)
        awaitUntil("first run created") { (Tracking.state.value as? TrackingState.Active)?.runId != null }
        val firstId = (Tracking.state.value as TrackingState.Active).runId
        command(TrackingService.ACTION_STOP)
        command(TrackingService.ACTION_START) // before the save finished
        awaitUntil("second run active") {
            val s = Tracking.state.value
            s is TrackingState.Active && s.runId != null && s.runId != firstId
        }
        assertEquals(RunStatus.FINISHED.name, runBlocking { db.runDao().getRun(firstId!!) }!!.status)
        assertTrue(runBlocking { db.runDao().findUnfinished() } != null)
    }

    /**
     * CI run #7's flake, made deterministic: Start arriving just after the save finished (the service
     * has not been destroyed yet) was lost, because the service still counted as "stopping".
     */
    @Test
    fun startAfterTheSaveFinishedBeginsANewRun() {
        command(TrackingService.ACTION_START)
        awaitUntil("first run created") { (Tracking.state.value as? TrackingState.Active)?.runId != null }
        val firstId = (Tracking.state.value as TrackingState.Active).runId
        command(TrackingService.ACTION_STOP)
        awaitUntil("first run saved") { Tracking.state.value is TrackingState.Finished }
        command(TrackingService.ACTION_START)
        awaitUntil("second run active") {
            val s = Tracking.state.value
            s is TrackingState.Active && s.runId != null && s.runId != firstId
        }
        assertEquals(RunStatus.FINISHED.name, runBlocking { db.runDao().getRun(firstId!!) }!!.status)
    }

    /**
     * Recording acceptance test, on a virtual clock: a 60-minute GPX playback (5 laps of the 2 km loop,
     * one fix per second) through the real service records a continuous track with no gap over
     * 10 s, stores every point, and measures the distance within 1 %. Takes seconds instead of an hour.
     * (Real-time survival with the screen off is checked on the phone, where Android can kill apps.)
     */
    @Test
    fun sixtyMinuteReplayIsContinuousAndAccurate() {
        val lap = javaClass.getResourceAsStream("/gpx/synthetic-loop-2km.gpx")!!.use { GpxReader.readTrackPoints(it) }
        val route = List(5) { lap }.flatten()
        val reference = route.zipWithNext { a, b -> Geo.distanceMeters(a.latitude, a.longitude, b.latitude, b.longitude) }.sum()

        command(TrackingService.ACTION_START)
        awaitUntil("run row created") { (Tracking.state.value as? TrackingState.Active)?.runId != null }
        val id = (Tracking.state.value as TrackingState.Active).runId!!
        val looper = shadowOf(Looper.getMainLooper())
        for (p in route) {
            now += 1000
            graph.fixes.tryEmit(LocationFix(p.latitude, p.longitude, 4f, now, altitudeMeters = p.elevationMeters))
            looper.idleFor(Duration.ofSeconds(1)) // lets the service's 1 s tick run, which flushes every 5 s
        }
        command(TrackingService.ACTION_STOP)
        awaitUntil("finished") { Tracking.state.value is TrackingState.Finished }

        val run = runBlocking { db.runDao().getRun(id) }!!
        val points = runBlocking { db.runDao().points(id) }
        assertEquals(RunStatus.FINISHED.name, run.status)
        // All points except the few within 10 m of the start (start phase, RecordingEngine.settling).
        assertTrue("${points.size} of ${route.size}", points.size in route.size - 10..route.size - 1)
        val maxGap = points.zipWithNext { a, b -> b.time - a.time }.max()
        assertTrue("max gap $maxGap ms", maxGap <= 10_000)
        assertEquals((0 until points.size).toList(), points.map { it.seq })
        val error = abs(run.distanceM - reference) / reference
        assertTrue("distance ${run.distanceM} vs $reference", error < 0.01)
        assertTrue("moving ${run.movingTimeMs}", run.movingTimeMs in 3_550_000L..3_570_000L)
    }

    @Test
    fun pauseAndResumeAreStored() {
        command(TrackingService.ACTION_START)
        awaitUntil("run row created") { (Tracking.state.value as? TrackingState.Active)?.runId != null }
        val id = (Tracking.state.value as TrackingState.Active).runId!!
        command(TrackingService.ACTION_PAUSE)
        awaitUntil("paused stored") { runBlocking { db.runDao().getRun(id) }?.status == RunStatus.PAUSED.name }
        command(TrackingService.ACTION_RESUME)
        awaitUntil("recording stored") { runBlocking { db.runDao().getRun(id) }?.status == RunStatus.RECORDING.name }
    }

    /**
     * Walk-run acceptance test, on the virtual clock: a 2/1/3 walk-run plan with the screen off (no
     * UI at all) plays exactly the expected switch signals, also across a 40 s GPS dropout in the
     * middle of a phase; the session is saved with the run.
     */
    @Test
    fun walkRunPlanPlaysTheExactScheduleAcrossAGpsDropout() {
        val start = now
        val intent = Intent(app, TrackingService::class.java).setAction(TrackingService.ACTION_START)
        TrackingService.putIntervals(intent, IntervalOptions(IntervalPlan(walkSec = 120, runSec = 60, rounds = 3)))
        controller.get().onStartCommand(intent, 0, 1)
        awaitUntil("run row created") { (Tracking.state.value as? TrackingState.Active)?.runId != null }
        val id = (Tracking.state.value as TrackingState.Active).runId!!
        val looper = shadowOf(Looper.getMainLooper())
        for (t in 1..560) {
            now += 1000
            if (t !in 150..190) graph.fixes.tryEmit(LocationFix(52.47 + t * 3.0 / 111_195.0, 13.40, 4f, now)) // 3 m/s
            looper.idleFor(Duration.ofSeconds(1))
        }
        val status = (Tracking.state.value as TrackingState.Active).interval!!
        assertEquals(Phase.DONE, status.phase)
        command(TrackingService.ACTION_STOP)
        awaitUntil("finished") { Tracking.state.value is TrackingState.Finished }

        val intervalCues = setOf(Cue.INTERVAL_WALK, Cue.INTERVAL_RUN, Cue.COMPLETED)
        assertEquals(
            listOf(
                0L to Cue.INTERVAL_WALK, 120L to Cue.INTERVAL_RUN,
                180L to Cue.INTERVAL_WALK, 300L to Cue.INTERVAL_RUN,
                360L to Cue.INTERVAL_WALK, 480L to Cue.INTERVAL_RUN, 540L to Cue.COMPLETED,
            ),
            graph.played.filter { it.second in intervalCues }.map { (at, cue) -> (at - start) / 1000 to cue },
        )
        assertTrue("no separate start beep", graph.played.none { it.second == Cue.RUN_STARTED })
        assertEquals(1, graph.played.count { it.second == Cue.KM }) // 1.68 km in 560 s

        val run = runBlocking { db.runDao().getRun(id) }!!
        assertEquals("INTERVALS", run.planMode)
        val record = run.intervalRecord!!
        assertEquals(3, record.roundsCompleted)
        assertEquals(List(3) { listOf(Phase.WALK, Phase.RUN) }.flatten(), record.phases.map { it.phase })
        assertEquals(listOf(0L, 120L, 180L, 300L, 360L, 480L), record.phases.map { (it.atMillis - start) / 1000 })
    }

    @Test
    fun plainRunBeepsAtStartPauseResumeAndKm() {
        val start = now
        command(TrackingService.ACTION_START)
        awaitUntil("run row created") { (Tracking.state.value as? TrackingState.Active)?.runId != null }
        val looper = shadowOf(Looper.getMainLooper())
        for (t in 1..400) {
            now += 1000
            graph.fixes.tryEmit(LocationFix(52.47 + t * 3.0 / 111_195.0, 13.40, 4f, now))
            looper.idleFor(Duration.ofSeconds(1))
            if (t == 100) command(TrackingService.ACTION_PAUSE)
            if (t == 110) command(TrackingService.ACTION_RESUME)
        }
        assertEquals(listOf(Cue.RUN_STARTED, Cue.PAUSED, Cue.RESUMED, Cue.KM), graph.played.map { it.second })
        assertEquals(0L, (graph.played.first().first - start) / 1000)
    }

    @Test
    fun discardDeletesTheRunAndItsPoints() {
        command(TrackingService.ACTION_START)
        awaitUntil("run row created") { (Tracking.state.value as? TrackingState.Active)?.runId != null }
        val id = (Tracking.state.value as TrackingState.Active).runId!!
        val looper = shadowOf(Looper.getMainLooper())
        for (t in 1..20) {
            now += 1000
            graph.fixes.tryEmit(LocationFix(52.47 + t * 3.0 / 111_195.0, 13.40, 4f, now))
            looper.idleFor(Duration.ofSeconds(1)) // flushes points to the database
        }
        awaitUntil("points stored") { runBlocking { db.runDao().pointCount(id) } > 0 }
        command(TrackingService.ACTION_DISCARD)
        awaitUntil("idle") { Tracking.state.value == TrackingState.Idle }
        awaitUntil("deleted") { runBlocking { db.runDao().getRun(id) } == null }
        assertEquals(0, runBlocking { db.runDao().pointCount(id) })
        assertNull(runBlocking { db.runDao().findUnfinished() })
    }

    /** The record chime plays once when the run passes the stored longest run, without any UI. */
    @Test
    fun recordChimePlaysOnceWhenTheLongestRunIsPassed() {
        graph.targets = RecordTargets(longestRunMeters = 500.0)
        command(TrackingService.ACTION_START)
        awaitUntil("run row created") { (Tracking.state.value as? TrackingState.Active)?.runId != null }
        val looper = shadowOf(Looper.getMainLooper())
        for (t in 1..300) { // 3 m/s: 500 m after about 170 s
            now += 1000
            graph.fixes.tryEmit(LocationFix(52.47 + t * 3.0 / 111_195.0, 13.40, 4f, now))
            looper.idleFor(Duration.ofSeconds(1))
        }
        assertEquals(1, graph.played.count { it.second == Cue.REACHED })
    }

    @Test
    fun noRecordsNoChime() {
        command(TrackingService.ACTION_START)
        awaitUntil("run row created") { (Tracking.state.value as? TrackingState.Active)?.runId != null }
        val looper = shadowOf(Looper.getMainLooper())
        for (t in 1..300) {
            now += 1000
            graph.fixes.tryEmit(LocationFix(52.47 + t * 3.0 / 111_195.0, 13.40, 4f, now))
            looper.idleFor(Duration.ofSeconds(1))
        }
        assertTrue(graph.played.none { it.second == Cue.REACHED })
    }

    /** A contract run, screen off: pattern 1 at the first target, pattern 2 when done, the warning at half the budget. */
    @Test
    fun contractRunPlaysTargetDoneAndHeadHomeCues() {
        val start = now
        val home = dev.placeholder.running.core.exploration.Squares.of(52.47, 13.40)
        // Targets 2 and 4 squares north (squares are about 186 m tall here).
        val targets = listOf(Square(home.x, home.y - 2), Square(home.x, home.y - 4))
        graph.mission = ActiveMission(Mission.ReachSquares(targets), emptySet(), budgetMeters = 800.0, cues = true)
        val intent = Intent(app, TrackingService::class.java).setAction(TrackingService.ACTION_START).putExtra(TrackingService.EXTRA_CONTRACT, true)
        controller.get().onStartCommand(intent, 0, 1)
        awaitUntil("run row created") { (Tracking.state.value as? TrackingState.Active)?.runId != null }
        val looper = shadowOf(Looper.getMainLooper())
        for (t in 1..400) { // north at 3 m/s: 1200 m
            now += 1000
            graph.fixes.tryEmit(LocationFix(52.47 + t * 3.0 / 111_195.0, 13.40, 4f, now))
            looper.idleFor(Duration.ofSeconds(1))
        }
        val played = graph.played.filter { it.second in setOf(Cue.REACHED, Cue.COMPLETED, Cue.HEAD_HOME) }
        val cues = played.map { it.second }
        assertEquals(1, cues.count { it == Cue.REACHED })
        assertEquals(1, cues.count { it == Cue.COMPLETED })
        assertTrue("target before the first warning: $cues", cues.indexOf(Cue.REACHED) < cues.indexOf(Cue.HEAD_HOME))
        // Warnings at 400 m (half the budget), then every 300 m farther away: 400, 700, 1000 m.
        assertEquals(3, cues.count { it == Cue.HEAD_HOME })
        val firstWarningSecond = (played.first { it.second == Cue.HEAD_HOME }.first - start) / 1000
        assertTrue("first warning at ${firstWarningSecond}s", firstWarningSecond in 133L..140L)
    }

    @Test
    fun withoutTheContractFlagNoMissionIsFollowed() {
        val home = dev.placeholder.running.core.exploration.Squares.of(52.47, 13.40)
        graph.mission = ActiveMission(Mission.ReachSquares(listOf(Square(home.x, home.y - 2))), emptySet(), 500.0, cues = true)
        command(TrackingService.ACTION_START)
        awaitUntil("run row created") { (Tracking.state.value as? TrackingState.Active)?.runId != null }
        val looper = shadowOf(Looper.getMainLooper())
        for (t in 1..300) {
            now += 1000
            graph.fixes.tryEmit(LocationFix(52.47 + t * 3.0 / 111_195.0, 13.40, 4f, now))
            looper.idleFor(Duration.ofSeconds(1))
        }
        assertTrue(graph.played.none { it.second in setOf(Cue.REACHED, Cue.COMPLETED, Cue.HEAD_HOME) })
    }

    /** In the emulator setup, a simulated strap shows live and is saved with every point. */
    @Test
    fun simulatedStrapIsShownLiveAndSavedWithEveryPoint() {
        graph.heartRate = FakeHeartRateSource(graph.clock)
        command(TrackingService.ACTION_START)
        awaitUntil("run row created") { (Tracking.state.value as? TrackingState.Active)?.runId != null }
        val id = (Tracking.state.value as TrackingState.Active).runId!!
        val looper = shadowOf(Looper.getMainLooper())
        for (t in 1..120) {
            now += 1000
            graph.fixes.tryEmit(LocationFix(52.47 + t * 3.0 / 111_195.0, 13.40, 4f, now))
            looper.idleFor(Duration.ofSeconds(1))
        }
        assertTrue("live: ${(Tracking.state.value as TrackingState.Active).snapshot.heartRateBpm}", (Tracking.state.value as TrackingState.Active).snapshot.heartRateBpm in 90..170)
        command(TrackingService.ACTION_STOP)
        awaitUntil("finished") { Tracking.state.value is TrackingState.Finished }
        val points = runBlocking { db.runDao().points(id) }
        assertTrue(points.isNotEmpty())
        assertTrue("every point has a heart rate", points.all { it.heartRateBpm != null })
        assertTrue(runBlocking { db.runDao().getRun(id) }!!.avgHeartRate!! in 90.0..170.0)
    }

    /** Zone beep: the simulated strap passes 130 bpm after about a minute; one beep, no screen. */
    @Test
    fun zoneBeepPlaysWhenTheHeartRateStaysHigh() {
        graph.heartRate = FakeHeartRateSource(graph.clock)
        graph.signals = SignalSettings(heartRateLimitBpm = 130)
        command(TrackingService.ACTION_START)
        awaitUntil("run row created") { (Tracking.state.value as? TrackingState.Active)?.runId != null }
        val looper = shadowOf(Looper.getMainLooper())
        for (t in 1..200) {
            now += 1000
            graph.fixes.tryEmit(LocationFix(52.47 + t * 3.0 / 111_195.0, 13.40, 4f, now))
            looper.idleFor(Duration.ofSeconds(1))
        }
        assertEquals(1, graph.played.count { it.second == Cue.HEART_RATE_HIGH })
    }

    /** Code review, 2026-11-27: Stop during a slow start let the old start go on and attach a second GPS listener. */
    @Test
    fun stopWhileStartingAttachesNothingToTheOldRun() {
        graph.targetsGate = CompletableDeferred() // the start waits here, after the run row exists
        command(TrackingService.ACTION_START)
        awaitUntil("run row created") { runBlocking { db.runDao().findUnfinished() } != null }
        val firstId = runBlocking { db.runDao().findUnfinished() }!!.id
        command(TrackingService.ACTION_STOP)
        awaitUntil("finished") { Tracking.state.value is TrackingState.Finished }
        command(TrackingService.ACTION_START)
        awaitUntil("second run active") {
            val s = Tracking.state.value
            s is TrackingState.Active && s.runId != null && s.runId != firstId
        }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertEquals("GPS listeners", 1, graph.fixes.subscriptionCount.value)
        command(TrackingService.ACTION_STOP)
        awaitUntil("second finished") { Tracking.state.value is TrackingState.Finished }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("GPS off after Stop", 0, graph.fixes.subscriptionCount.value)
    }

    /** Code review, 2026-11-27: a full disk at Start crashed the app. */
    @Test
    fun aRunThatCannotBeSavedDoesNotStartAndSaysWhy() {
        db.openHelper.writableDatabase.execSQL("CREATE TRIGGER test_full BEFORE INSERT ON run BEGIN SELECT RAISE(ABORT, 'disk full'); END")
        command(TrackingService.ACTION_START)
        awaitUntil("back to idle") { Tracking.state.value is TrackingState.Idle && ShadowToast.getTextOfLatestToast() != null }
        assertTrue(ShadowToast.getTextOfLatestToast().toString().contains("could not start"))
        assertEquals("GPS off", 0, graph.fixes.subscriptionCount.value)
    }

    /**
     * Code review, 2026-11-27: a periodic save failing while Stop waited put its points back after
     * Stop had taken its copy, so they were lost. The database's thread is held to make the race exact.
     */
    @Test
    fun pointsOfASaveThatFailsDuringStopAreStillStored() {
        val dbThread = ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, LinkedBlockingQueue())
        controller.destroy()
        db.close()
        db = Room.inMemoryDatabaseBuilder(app, RunningDatabase::class.java)
            .setQueryExecutor(dbThread).setTransactionExecutor(dbThread).build()
        graph = FakeGraph(db) { now }
        app.graph = graph
        controller = Robolectric.buildService(TrackingService::class.java).create()
        val sql = db.openHelper.writableDatabase
        sql.execSQL("CREATE TABLE test_fail (on_ INTEGER)")
        sql.execSQL("INSERT INTO test_fail VALUES (0)")
        sql.execSQL("CREATE TRIGGER test_full BEFORE INSERT ON track_point WHEN (SELECT on_ FROM test_fail) = 1 BEGIN SELECT RAISE(ABORT, 'disk full'); END")

        command(TrackingService.ACTION_START)
        awaitUntil("run row created") { (Tracking.state.value as? TrackingState.Active)?.runId != null }
        val id = (Tracking.state.value as TrackingState.Active).runId!!
        for (i in 0..20) {
            now += 1000
            sendFix(i * 3.0)
        }
        val kept = Tracking.liveTrack.value.points.size
        sql.execSQL("UPDATE test_fail SET on_ = 1")
        val hold = CountDownLatch(1)
        dbThread.execute { hold.await() }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1)) // the tick starts a save; it waits for the database
        awaitUntil("save queued") { dbThread.queue.isNotEmpty() }
        command(TrackingService.ACTION_STOP) // waits for the save
        hold.countDown()
        val saved = CountDownLatch(1)
        dbThread.execute { saved.countDown() }
        assertTrue(saved.await(5, TimeUnit.SECONDS)) // the save has failed by now
        sql.execSQL("UPDATE test_fail SET on_ = 0")
        awaitUntil("finished") { Tracking.state.value is TrackingState.Finished }
        assertEquals(kept, runBlocking { db.runDao().pointCount(id) })
        dbThread.shutdown()
    }

    /**
     * TRACK-01 (external review 2, 2026-12-10): the service is destroyed while one save waits for
     * the database and the next one waits for its turn. Before, onDestroy saved only the points not
     * yet handed to a save; the waiting save needs the main thread, which onDestroy blocks, and was
     * then cancelled, so its points (up to 5 s) were lost. Now onDestroy also writes every batch
     * whose save has not finished, after the running save and with the newest state.
     */
    @Test
    fun pointsOfSavesStillWaitingWhenTheServiceIsDestroyedAreStored() {
        val dbThread = ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, LinkedBlockingQueue())
        controller.destroy()
        db.close()
        db = Room.inMemoryDatabaseBuilder(app, RunningDatabase::class.java)
            .setQueryExecutor(dbThread).setTransactionExecutor(dbThread).build()
        graph = FakeGraph(db) { now }
        app.graph = graph
        controller = Robolectric.buildService(TrackingService::class.java).create()

        command(TrackingService.ACTION_START)
        awaitUntil("run row created") { (Tracking.state.value as? TrackingState.Active)?.runId != null }
        val id = (Tracking.state.value as TrackingState.Active).runId!!
        val hold = CountDownLatch(1)
        dbThread.execute { hold.await() }
        var meters = 0.0
        fun runFor(seconds: Int) = repeat(seconds) {
            now += 1000
            meters += 3.0
            sendFix(meters)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        }
        runFor(20) // the first save waits for the database
        awaitUntil("save waiting for the database") { dbThread.queue.isNotEmpty() }
        runFor(10) // the next save waits for the first one
        val kept = Tracking.liveTrack.value.points.size
        val elapsed = ((Tracking.state.value as TrackingState.Active).snapshot).elapsedTimeMillis

        thread { Thread.sleep(300); hold.countDown() } // while onDestroy waits
        controller.destroy()

        awaitUntil("all $kept points stored") { runBlocking { db.runDao().pointCount(id) } == kept }
        assertEquals("newest state stored", elapsed, runBlocking { db.runDao().getRun(id) }!!.elapsedTimeMs)
        dbThread.shutdown()
    }

    /**
     * R-03: finishing the run fails (here the end time cannot be written, as with a full disk at
     * that moment). Before, the exception crashed the app and the last batch of points was lost.
     * Now the run stays unfinished with every point, so the next start offers to recover it, and
     * the runner is told.
     */
    @Test
    fun aRunThatCannotBeFinishedStaysForRecoveryWithAllItsPoints() {
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER test_full BEFORE UPDATE OF endedAt ON run WHEN NEW.endedAt IS NOT NULL BEGIN SELECT RAISE(ABORT, 'disk full'); END",
        )
        command(TrackingService.ACTION_START)
        awaitUntil("run row created") { (Tracking.state.value as? TrackingState.Active)?.runId != null }
        val id = (Tracking.state.value as TrackingState.Active).runId!!
        for (i in 0..20) {
            now += 1000
            sendFix(i * 3.0)
        }
        val kept = Tracking.liveTrack.value.points.size
        command(TrackingService.ACTION_STOP)
        awaitUntil("back to idle, runner told") { Tracking.state.value is TrackingState.Idle && ShadowToast.getTextOfLatestToast() != null }
        assertTrue(ShadowToast.getTextOfLatestToast().toString().contains("could not be saved"))

        val unfinished = runBlocking { graph.runRepository.findUnfinishedRun() }!!
        assertEquals(id, unfinished.run.id)
        assertEquals(kept, unfinished.restored.points.size)
        assertEquals(RunStatus.PAUSED.name, unfinished.run.status)
    }


    /**
     * Decision 6 / TRACK-02 (2026-12-10): GPS goes quiet during a run. Before, the run went on
     * silently without points. Now the runner hears it once after 15 s, the notification says so,
     * and the first position back is announced too.
     */
    @Test
    fun gpsGoingQuietIsAnnouncedAndShownAndSoIsItsReturn() {
        command(TrackingService.ACTION_START)
        awaitUntil("run row created") { (Tracking.state.value as? TrackingState.Active)?.runId != null }
        var meters = 0.0
        fun second(withFix: Boolean) {
            now += 1000
            if (withFix) {
                meters += 3.0
                sendFix(meters)
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        }
        fun title() = shadowOf(app.getSystemService(android.app.NotificationManager::class.java))
            .getNotification(TrackingNotification.NOTIFICATION_ID)?.extras?.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString()
        repeat(10) { second(withFix = true) }
        assertTrue(graph.played.none { it.second == Cue.GPS_LOST })
        repeat(20) { second(withFix = false) }
        assertEquals(1, graph.played.count { it.second == Cue.GPS_LOST })
        assertEquals("GPS lost", title())
        repeat(3) { second(withFix = true) }
        assertEquals(1, graph.played.count { it.second == Cue.GPS_BACK })
        assertEquals("Recording run", title())
    }
}
