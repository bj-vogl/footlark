package dev.placeholder.running.tracking.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.widget.Toast
import androidx.core.app.ServiceCompat
import dev.placeholder.running.core.analysis.LatLon
import dev.placeholder.running.core.exploration.HeadHome
import dev.placeholder.running.core.exploration.MissionTracker
import dev.placeholder.running.core.gamification.LiveRecords
import dev.placeholder.running.core.recording.RecordingEngine
import dev.placeholder.running.core.recording.RecordingSnapshot
import dev.placeholder.running.core.recording.PauseReason
import dev.placeholder.running.core.recording.RunStatus
import dev.placeholder.running.core.recording.TrackPoint
import dev.placeholder.running.core.signals.Cue
import dev.placeholder.running.core.signals.CuePatterns
import dev.placeholder.running.core.signals.CueScheduler
import dev.placeholder.running.core.signals.GpsWatch
import dev.placeholder.running.core.signals.IntervalOptions
import dev.placeholder.running.core.signals.IntervalPlan
import dev.placeholder.running.core.signals.IntervalRecord
import dev.placeholder.running.core.signals.IntervalSession
import dev.placeholder.running.core.signals.Phase
import dev.placeholder.running.core.signals.PhaseMark
import dev.placeholder.running.tracking.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Records one run: a foreground service of type "location", started from the visible app, so no background-location permission is needed.
 *
 * All engine access happens on the main thread, so the engine needs no locking. Points are kept
 * in memory and written to the database every [FLUSH_INTERVAL_MILLIS], so a crash loses at most
 * a few seconds; the totals are written with them, which is what recovery reads back.
 *
 * START_NOT_STICKY: the Android docs do not say whether a service restarted by the system after
 * process death keeps location access, so the service does not restart itself; instead the app
 * offers to recover the run the next time it is opened.
 */
class TrackingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var notification: TrackingNotification
    private val graph by lazy { (application as TrackingGraphProvider).trackingGraph }

    private var engine: RecordingEngine? = null
    private var runId: Long? = null
    private val pending = mutableListOf<TrackPoint>()
    private val track = mutableListOf<TrackPoint>() // every point of this run, for the live map line
    private var recordingJob: Job? = null
    private var collectorJob: Job? = null // GPS fixes into the engine
    private var heartRateJob: Job? = null // strap readings into the engine
    private var stepJob: Job? = null // step-counter readings into the engine
    private var stopping = false
    private var startAfterStop = false // "Start" arrived while the previous run was still being saved
    private var nextIntervals: IntervalOptions? = null // plan for the run "Start" asked for
    private var lastStartId = 0 // newest command; stopSelf(lastStartId) never stops a service that just got a new one

    // Signals: built per run.
    private var cues: CueScheduler? = null
    private var intervals: IntervalSession? = null
    private var liveRecords: LiveRecords? = null // record chime; none for recovered runs
    private var heartRateAlert: dev.placeholder.running.core.heartrate.HeartRateAlert? = null // zone beep
    private var nextContract = false // "Start" asked to play this week's contract
    private var mission: MissionTracker? = null
    private var missionCues = false
    private var headHome: HeadHome? = null
    private var headHomeBudget: Double? = null
    private val pendingCues = mutableListOf<Cue>() // from GPS points, played with the next tick
    private val phaseMarks = mutableListOf<PhaseMark>()
    private var standstillSince: Long? = null // elapsed time when the current auto-pause standstill began
    private var cueJob: Job? = null
    private var gpsWatch: GpsWatch? = null // "GPS lost" and "back" (decision 6)

    /** All database writes go through this lock, in order, so an older batch can never overwrite a newer state. */
    private val writeLock = Mutex()

    /**
     * TRACK-01: onDestroy cannot wait for [writeLock], whose holder needs the main thread that
     * onDestroy blocks. So the database calls of periodic saves and of onDestroy also take this
     * lock, which is taken and released on the IO thread, and a save older than one already
     * written is skipped: onDestroy's save holds its points ([unsaved]).
     */
    private val ioLock = Mutex()
    private var saveVersion = 0L // main thread: the newest save handed out
    private var writtenVersion = 0L // guarded by ioLock: the newest save written
    private val unsaved = linkedMapOf<Long, List<TrackPoint>>() // main thread: batches of saves not finished yet, oldest first

    override fun onCreate() {
        super.onCreate()
        notification = TrackingNotification(this).also { it.createChannel() }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        when (intent?.action) {
            ACTION_START -> when {
                !goForeground() -> Unit
                stopping -> {
                    startAfterStop = true
                    nextIntervals = readIntervals(intent)
                    nextContract = intent.getBooleanExtra(EXTRA_CONTRACT, false)
                }
                engine == null && recordingJob == null -> {
                    nextIntervals = readIntervals(intent)
                    nextContract = intent.getBooleanExtra(EXTRA_CONTRACT, false)
                    startNewRun()
                }
            }
            ACTION_RECOVER -> if (goForeground() && engine == null && recordingJob == null) recoverRun()
            ACTION_PAUSE -> engine?.let { it.pause(); onStateChanged(flushNow = true) }
            ACTION_RESUME -> engine?.let { it.resume(); onStateChanged(flushNow = true) }
            ACTION_STOP -> stopRun()
            ACTION_DISCARD -> discardRun()
            else -> if (engine == null) stopSelf() // unknown or null intent: nothing to do
        }
        return START_NOT_STICKY
    }

    /** Returns false if Android refused (e.g. location permission missing); the service then stops. */
    private fun goForeground(): Boolean {
        // Must happen within a few seconds of startForegroundService, before any database work.
        // connectedDevice only with a paired strap and the Bluetooth permission: otherwise Android 14+
        // would refuse to start the service, and the run would not record at all.
        val withStrap = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && graph.usesHeartRateDevice
        val type = when {
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q -> 0
            withStrap -> ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            else -> ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        }
        return try {
            ServiceCompat.startForeground(this, TrackingNotification.NOTIFICATION_ID, notification.build(engine?.snapshot()), type)
            true
        } catch (e: RuntimeException) { // SecurityException, ForegroundServiceStartNotAllowedException
            Log.e(TAG, "Could not start the foreground service", e)
            Tracking.publish(TrackingState.Idle)
            stopSelf()
            false
        }
    }

    private fun startNewRun() {
        val options = nextIntervals
        val contract = nextContract
        nextIntervals = null
        nextContract = false
        // During walk-run sessions auto-pause only on a real standstill, never on slow walking:
        // below about 1 km/h for at least 10 s.
        val config = graph.recordingConfig.let {
            if (options != null) it.copy(autoPauseAfterMillis = maxOf(it.autoPauseAfterMillis, INTERVAL_AUTO_PAUSE_MILLIS)) else it
        }
        val newEngine = RecordingEngine(graph.clock, config)
        engine = newEngine
        resetTrack()
        setUpSignals(options)
        Tracking.publish(TrackingState.Active(runId = null, snapshot = newEngine.snapshot()))
        recordingJob = scope.launch {
            val created = writeLock.withLock {
                // Assigned inside the lock: on Dispatchers.Main.immediate, a waiting Stop resumes
                // during unlock, before code after withLock would run (found by TrackingServiceTest).
                val id = try {
                    withContext(Dispatchers.IO) { graph.runRepository.createRun(newEngine.snapshot().startedAtMillis) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) { // e.g. storage full: tell the runner instead of crashing
                    Log.e(TAG, "Could not create the run", e)
                    null
                }
                runId = id
                id != null
            }
            if (!created) {
                // A Stop waiting for the lock ends the run itself (it finds no id).
                if (!stopping) {
                    Toast.makeText(this@TrackingService, R.string.tracking_could_not_start, Toast.LENGTH_LONG).show()
                    Tracking.publish(TrackingState.Idle)
                    afterRunEnded()
                }
                return@launch
            }
            liveRecords = orNull("No live records") { LiveRecords(graph.recordTargets(walkRun = options != null)) }
            if (contract) {
                orNull("No mission") { graph.activeMission() }?.let { m ->
                    mission = MissionTracker(m.mission, m.claimedBefore)
                    missionCues = m.cues
                    headHomeBudget = m.budgetMeters
                }
            }
            // Stopped (and maybe started again) while this was loading: this run is over, attach nothing
            // to it (code review, 2026-11-27: a second GPS listener stayed on).
            ensureActive()
            if (engine !== newEngine) return@launch
            record(newEngine)
        }
    }

    /** Like runCatching, but a cancelled job stays cancelled. */
    private suspend fun <T> orNull(what: String, block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, what, e)
        null
    }

    private fun recoverRun() {
        recordingJob = scope.launch {
            val unfinished = withContext(Dispatchers.IO) { graph.runRepository.findUnfinishedRun() }
            if (unfinished == null) {
                Log.w(TAG, "Nothing to recover")
                shutDown()
                return@launch
            }
            val restored = RecordingEngine(graph.clock, graph.recordingConfig, unfinished.restored)
            engine = restored
            runId = unfinished.run.id
            resetTrack(unfinished.restored.points)
            // The interval plan lived only in memory: a recovered run goes on without it. Prime the
            // scheduler, so the restored distance does not trigger a km signal.
            setUpSignals(null)
            cues?.onSnapshot(restored.snapshot())
            onStateChanged(flushNow = true)
            record(restored)
        }
    }

    /** Collects GPS fixes and ticks once per second until the run ends. */
    private suspend fun record(engine: RecordingEngine) {
        collectorJob = scope.launch {
            graph.locationSource.fixes.collect { fix ->
                gpsWatch?.onFix(graph.clock.elapsedMillis())
                val kept = engine.onFix(fix)
                if (kept.isNotEmpty()) {
                    pending += kept
                    track += kept
                    Tracking.publishTrack(LiveTrack(track.toList()))
                    followMission(kept, engine)
                }
            }
        }
        heartRateJob?.cancel()
        heartRateJob = scope.launch {
            runCatching { graph.heartRateSource.samples.collect { engine.onHeartRate(it) } }
                .onFailure { if (it !is kotlinx.coroutines.CancellationException) Log.w(TAG, "Heart rate stopped", it) }
        }
        stepJob?.cancel()
        stepJob = scope.launch {
            runCatching { graph.stepSource.readings.collect { engine.onSteps(it) } }
                .onFailure { if (it !is kotlinx.coroutines.CancellationException) Log.w(TAG, "Step counter stopped", it) }
        }
        var lastFlush = graph.clock.nowMillis()
        while (scope.isActive && engine.isActive) {
            val now = graph.clock.nowMillis()
            val flush = now - lastFlush >= FLUSH_INTERVAL_MILLIS
            onStateChanged(flushNow = flush)
            if (flush) lastFlush = now
            delay(TICK_MILLIS)
        }
    }

    /** Mission and head-home cues from new points; played with the next tick. */
    private fun followMission(kept: List<TrackPoint>, engine: RecordingEngine) {
        val tracker = mission ?: return
        for (p in kept) {
            val at = LatLon(p.fix.latitude, p.fix.longitude)
            for (e in tracker.onPoint(at, p.segment)) {
                if (missionCues) pendingCues += if (e == MissionTracker.Event.MISSION_DONE) Cue.COMPLETED else Cue.REACHED
            }
            val budget = headHomeBudget ?: continue
            val warner = headHome ?: HeadHome(budget, at).also { headHome = it }
            if (warner.onPoint(at, engine.snapshot().distanceMeters)) pendingCues += Cue.HEAD_HOME
        }
    }

    private fun resetTrack(points: List<TrackPoint> = emptyList()) {
        track.clear()
        track += points
        Tracking.publishTrack(if (points.isEmpty()) LiveTrack.EMPTY else LiveTrack(points.toList()))
    }

    private fun setUpSignals(options: IntervalOptions?) {
        liveRecords = null
        heartRateAlert = graph.signalSettings.heartRateLimitBpm?.let { dev.placeholder.running.core.heartrate.HeartRateAlert(it) }
        mission = null
        headHome = null
        headHomeBudget = null
        pendingCues.clear()
        cues = CueScheduler(graph.signalSettings)
        gpsWatch = GpsWatch()
        phaseMarks.clear()
        standstillSince = null
        intervals = options?.let { IntervalSession(it.plan, graph.clock.elapsedMillis(), it.holdWhileStopped) }
    }

    /** Works out the cues for this moment and plays them one after the other. */
    private fun signal(snapshot: RecordingSnapshot) {
        val elapsed = graph.clock.elapsedMillis()
        val out = cues?.onSnapshot(snapshot).orEmpty().toMutableList()
        if (snapshot.status == RunStatus.RECORDING) liveRecords?.let { out += it.onSnapshot(snapshot) }
        if (snapshot.status == RunStatus.RECORDING && heartRateAlert?.onSample(snapshot.heartRateBpm, snapshot.movingTimeMillis) == true) {
            out += Cue.HEART_RATE_HIGH
        }
        // The warnings first: safety beats the game.
        out.addAll(0, pendingCues.filter { it == Cue.HEAD_HOME })
        val counting = snapshot.status == RunStatus.RECORDING || snapshot.pauseReason == PauseReason.AUTO
        gpsWatch?.onTick(elapsed, counting)?.takeIf { it in graph.signalSettings.enabled }?.let { out.add(0, it) }
        out += pendingCues.filter { it != Cue.HEAD_HOME }
        pendingCues.clear()
        intervals?.let { session ->
            val autoPaused = snapshot.status == RunStatus.PAUSED && snapshot.pauseReason == PauseReason.AUTO
            standstillSince = if (autoPaused) standstillSince ?: (elapsed - (engine?.config?.autoPauseAfterMillis ?: 0)) else null
            val manual = snapshot.status == RunStatus.PAUSED && snapshot.pauseReason == PauseReason.MANUAL
            val intervalCues = session.update(elapsed, manual, standstillSince?.let { elapsed - it } ?: 0)
            for (c in intervalCues) {
                val phase = when (c) {
                    Cue.INTERVAL_RUN -> Phase.RUN
                    Cue.INTERVAL_WALK -> session.phaseAt(elapsed).first.takeIf { it == Phase.COOL_DOWN } ?: Phase.WALK
                    else -> null
                }
                if (phase != null && phaseMarks.lastOrNull()?.phase != phase) phaseMarks += PhaseMark(graph.clock.nowMillis(), phase)
            }
            // The first walk signal marks the start; no separate start beep on top of it.
            if (intervalCues.isNotEmpty()) out.remove(Cue.RUN_STARTED)
            out += intervalCues
        }
        if (out.isEmpty()) return
        val player = graph.signalPlayer
        val previous = cueJob
        cueJob = scope.launch {
            previous?.join() // never overlap: cues of the last tick finish first
            out.forEachIndexed { i, cue ->
                if (i > 0) delay(CuePatterns.of(out[i - 1]).durationMs + CUE_GAP_MILLIS)
                player.play(cue)
            }
        }
    }

    /** Publishes the state, updates the notification and, if asked, writes pending points. */
    private fun onStateChanged(flushNow: Boolean) {
        val engine = engine ?: return
        val snapshot = engine.snapshot()
        if (engine.isActive) signal(snapshot)
        Tracking.publish(TrackingState.Active(runId, snapshot, intervals?.status(graph.clock.elapsedMillis())))
        notification.update(snapshot, gpsLost = gpsWatch?.isLost == true)
        if (flushNow) flush(snapshot)
    }

    private fun flush(snapshot: RecordingSnapshot) {
        val id = runId ?: return
        val batch = pending.toList()
        pending.clear()
        val now = graph.clock.nowMillis()
        val version = ++saveVersion
        unsaved[version] = batch
        scope.launch {
            writeLock.withLock {
                val result = withContext(Dispatchers.IO) {
                    runCatching { writeInOrder(version) { graph.runRepository.saveProgress(id, batch, snapshot, now) } }
                }
                // Back on the main thread, where `pending` lives: keep the batch for the next try.
                unsaved.remove(version)
                result.onFailure {
                    Log.e(TAG, "Saving ${batch.size} points failed; retrying with the next batch", it)
                    pending.addAll(0, batch)
                }
            }
        }
    }

    /** Runs [save] unless a newer save is already written (see [ioLock]). */
    private suspend fun writeInOrder(version: Long, save: suspend () -> Unit) = ioLock.withLock {
        if (version < writtenVersion) return@withLock
        save()
        writtenVersion = version
    }

    private fun stopRun() {
        val engine = engine ?: return shutDown()
        if (stopping) return
        stopping = true
        val snapshot = engine.finish()
        resetTrack()
        val intervalRecord = intervals?.let { IntervalRecord(it.plan, it.roundsCompleted, phaseMarks.toList(), graph.clock.nowMillis()) }
        intervals = null
        cues = null
        scope.launch {
            // Steps the sensor counted before Stop but had not reported yet (it may lag): fetch them,
            // let the collector hand them to the engine, then save the count.
            if (graph.stepSource.flush()) kotlinx.coroutines.delay(STEP_HANDOFF_MILLIS)
            val saved = snapshot.copy(steps = engine.snapshot().steps)
            // If the run row is still being created, its insert holds the lock: wait for it, then the id is known.
            val id = runId ?: writeLock.withLock { runId }
            if (id != null) {
                val finished = writeLock.withLock {
                    // Taken inside the lock: a periodic save that failed meanwhile has put its points
                    // back by now (code review, 2026-11-27: they were lost).
                    val batch = pending.toList()
                    pending.clear()
                    withContext(Dispatchers.IO + NonCancellable) { finishOrKeepForRecovery(id, batch, saved, intervalRecord) }
                }
                if (finished) {
                    Tracking.publish(TrackingState.Finished(id, saved))
                } else {
                    Toast.makeText(this@TrackingService, R.string.tracking_could_not_finish, Toast.LENGTH_LONG).show()
                    Tracking.publish(TrackingState.Idle)
                }
            } else {
                Tracking.publish(TrackingState.Idle)
            }
            afterRunEnded()
        }
    }

    /**
     * Finishes the run; false if that failed (R-03: before, the exception crashed the app and
     * [batch] was lost). The run then stays unfinished, paused, with [batch] stored if at all
     * possible, so the next start offers to recover it with every point. finishRun is one
     * transaction, so a failure leaves nothing half-finished.
     */
    private suspend fun finishOrKeepForRecovery(id: Long, batch: List<TrackPoint>, saved: RecordingSnapshot, intervalRecord: IntervalRecord?): Boolean {
        try {
            graph.runRepository.finishRun(id, batch, saved, graph.clock.nowMillis(), intervalRecord)
            return true
        } catch (e: Exception) {
            Log.e(TAG, "Could not finish the run; it stays for recovery", e)
        }
        try {
            graph.runRepository.saveProgress(id, batch, saved.copy(status = RunStatus.PAUSED), graph.clock.nowMillis())
        } catch (e: Exception) {
            Log.e(TAG, "Could not keep the last ${batch.size} points either", e)
        }
        return false
    }

    /** Ends the run and deletes it with all its points. */
    private fun discardRun() {
        val engine = engine ?: return shutDown()
        if (stopping) return
        stopping = true
        engine.discard()
        resetTrack()
        intervals = null
        cues = null
        scope.launch {
            val id = runId ?: writeLock.withLock { runId }
            pending.clear()
            if (id != null) {
                writeLock.withLock {
                    withContext(Dispatchers.IO + NonCancellable) { graph.runRepository.deleteRun(id) }
                }
            }
            Tracking.publish(TrackingState.Idle)
            afterRunEnded()
        }
    }

    /**
     * The run is saved or deleted: forget it completely, then start the run a "Start" asked for
     * while saving, or stop. Forgetting it also lets a "Start" that arrives after this point begin
     * a new run; before, `stopping` stayed set and such a Start was lost (CI run #7, reproduced in
     * TrackingServiceTest.startAfterTheSaveFinishedBeginsANewRun).
     */
    private fun afterRunEnded() {
        heartRateJob?.cancel()
        heartRateJob = null
        stepJob?.cancel()
        stepJob = null
        collectorJob?.cancel()
        recordingJob?.cancel()
        collectorJob = null
        recordingJob = null
        engine = null
        runId = null
        liveRecords = null
        mission = null
        headHome = null
        pendingCues.clear()
        pending.clear()
        unsaved.clear()
        stopping = false
        if (startAfterStop) {
            startAfterStop = false
            startNewRun()
        } else {
            shutDown()
        }
    }

    private fun shutDown() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        // Only if no newer command arrived meanwhile (a Start queued behind this Stop keeps the service).
        stopSelf(lastStartId)
    }

    override fun onDestroy() {
        // Killed or stopped without "Stop": save what is in memory so recovery finds it.
        val engine = engine
        val id = runId
        if (!stopping && engine != null && id != null && engine.isActive) {
            // Also the batches of saves that have not finished: one waiting for its turn is cancelled
            // below (TRACK-01). Points already stored are ignored by their (runId, seq).
            val batch = unsaved.values.flatten() + pending
            val snapshot = engine.snapshot()
            val version = ++saveVersion
            runBlocking(Dispatchers.IO) {
                withTimeoutOrNull(2_000) { writeInOrder(version) { graph.runRepository.saveProgress(id, batch, snapshot, graph.clock.nowMillis()) } }
            }
            Tracking.publish(TrackingState.Idle)
        }
        resetTrack()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "TrackingService"
        const val ACTION_START = "dev.placeholder.running.tracking.START"
        const val ACTION_RECOVER = "dev.placeholder.running.tracking.RECOVER"
        const val ACTION_PAUSE = "dev.placeholder.running.tracking.PAUSE"
        const val ACTION_RESUME = "dev.placeholder.running.tracking.RESUME"
        /** After the step sensor's flush: time for the collector to hand the last readings to the engine. */
        const val STEP_HANDOFF_MILLIS = 50L
        const val ACTION_STOP = "dev.placeholder.running.tracking.STOP"
        const val ACTION_DISCARD = "dev.placeholder.running.tracking.DISCARD"

        const val TICK_MILLIS = 1_000L
        const val FLUSH_INTERVAL_MILLIS = 5_000L
        const val INTERVAL_AUTO_PAUSE_MILLIS = 10_000L
        private const val CUE_GAP_MILLIS = 120L

        private const val EXTRA_WALK = "walkSec"
        private const val EXTRA_RUN = "runSec"
        private const val EXTRA_ROUNDS = "rounds"
        private const val EXTRA_COOL_DOWN = "coolDownSec"
        private const val EXTRA_HOLD = "holdWhileStopped"
        internal const val EXTRA_CONTRACT = "playContract"

        internal fun intent(context: Context, action: String) =
            Intent(context, TrackingService::class.java).setAction(action)

        internal fun putIntervals(intent: Intent, o: IntervalOptions) {
            intent.putExtra(EXTRA_WALK, o.plan.walkSec).putExtra(EXTRA_RUN, o.plan.runSec).putExtra(EXTRA_ROUNDS, o.plan.rounds)
                .putExtra(EXTRA_COOL_DOWN, o.plan.coolDownSec).putExtra(EXTRA_HOLD, o.holdWhileStopped)
        }

        internal fun readIntervals(intent: Intent): IntervalOptions? {
            if (!intent.hasExtra(EXTRA_ROUNDS)) return null
            return runCatching {
                IntervalOptions(
                    IntervalPlan(intent.getIntExtra(EXTRA_WALK, 0), intent.getIntExtra(EXTRA_RUN, 0), intent.getIntExtra(EXTRA_ROUNDS, 0), intent.getIntExtra(EXTRA_COOL_DOWN, 0)),
                    intent.getBooleanExtra(EXTRA_HOLD, false),
                )
            }.getOrNull()
        }
    }
}
