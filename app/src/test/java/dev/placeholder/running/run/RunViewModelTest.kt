package dev.placeholder.running.run

import android.app.Application
import android.os.Looper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.placeholder.running.core.location.Clock
import dev.placeholder.running.core.location.LocationFix
import dev.placeholder.running.core.recording.RecordingConfig
import dev.placeholder.running.core.recording.RecordingEngine
import dev.placeholder.running.core.recording.RunStatus
import dev.placeholder.running.core.recording.TrackPoint
import dev.placeholder.running.data.RunRepository
import dev.placeholder.running.data.db.RunningDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Recovery choices for a run left unfinished. Plain Application: no MapLibre native code in JVM tests. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class RunViewModelTest {
    private lateinit var db: RunningDatabase
    private lateinit var repo: RunRepository
    private var now = 1_700_000_000_000L
    private val clock = Clock { now }
    private var runId = 0L
    private var lastPointTime = 0L

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), RunningDatabase::class.java).build()
        repo = RunRepository(db)
        // A 60 s run at 3 m/s whose process then died (status stays RECORDING).
        val engine = RecordingEngine(clock)
        val points = mutableListOf<TrackPoint>()
        runBlocking {
            runId = repo.createRun(now)
            points += engine.onFix(LocationFix(52.47, 13.40, 5f, now))
            for (i in 1..60) {
                now += 1000
                points += engine.onFix(LocationFix(52.47 + i * 3.0 / 111_195.0, 13.40, 5f, now))
            }
            lastPointTime = now
            repo.saveProgress(runId, points, engine.snapshot(), now)
        }
        now += 3_600_000 // the app is opened again an hour later
    }

    @After
    fun tearDown() = db.close()

    private fun viewModel() = RunViewModel(repo, clock, RecordingConfig())

    /** Runs the main looper and waits for Room's IO threads until [condition] holds. */
    private fun awaitUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        }
        throw AssertionError("timed out")
    }

    @Test
    fun findsTheUnfinishedRunWithItsDistance() {
        val vm = viewModel()
        vm.checkForUnfinishedRun()
        awaitUntil { vm.recoverable.value != null }
        val found = vm.recoverable.value!!
        assertEquals(runId, found.runId)
        assertEquals(180.0, found.distanceMeters, 0.5)
    }

    /** "Save" ends the run at its last point, not an hour later when the app was reopened. */
    @Test
    fun saveFinishesRunAtItsLastPoint() {
        val vm = viewModel()
        vm.checkForUnfinishedRun()
        awaitUntil { vm.recoverable.value != null }
        vm.saveUnfinished()
        awaitUntil { runBlocking { repo.getRun(runId) }?.status == RunStatus.FINISHED.name }
        val run = runBlocking { repo.getRun(runId) }!!
        assertEquals(lastPointTime, run.endedAt)
        assertEquals(180.0, run.distanceM, 0.5)
        assertEquals(60_000L, run.elapsedTimeMs)
        assertNull(vm.recoverable.value)
    }

    @Test
    fun discardDeletesTheRun() {
        val vm = viewModel()
        vm.checkForUnfinishedRun()
        awaitUntil { vm.recoverable.value != null }
        vm.discardUnfinished()
        awaitUntil { runBlocking { repo.getRun(runId) } == null }
        assertNull(runBlocking { repo.findUnfinishedRun() })
    }

    @Test
    fun noDialogWithoutUnfinishedRun() {
        runBlocking { repo.deleteRun(runId) }
        val vm = viewModel()
        val check = vm.checkForUnfinishedRun()!!
        awaitUntil { check.isCompleted }
        assertNull(vm.recoverable.value)
        assertNotNull(vm) // and nothing crashed
    }
}
