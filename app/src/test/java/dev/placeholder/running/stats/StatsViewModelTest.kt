package dev.placeholder.running.stats

import android.app.Application
import android.os.Looper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.placeholder.running.data.GamificationRepository
import dev.placeholder.running.data.RunRepository
import dev.placeholder.running.data.db.RunEntity
import dev.placeholder.running.data.db.RunningDatabase
import dev.placeholder.running.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class StatsViewModelTest {
    private lateinit var db: RunningDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), RunningDatabase::class.java).build()
    }

    @After
    fun tearDown() = db.close()

    private class Prefs : StatsPrefs {
        override var medicalClearanceAtMillis: Long? = null
        override var coachDisclaimerSeen = false
        override var dismissedInsights = emptySet<String>()
        override var collapsedSections = emptySet<String>()
        override var expandedSections = emptySet<String>()
        override var hiddenSections = emptySet<String>()
    }

    /**
     * R-02: the statistics (records, streak history, coach facts over the whole history) are
     * computed off the main thread, as History already is. Before, they ran on Main: with a long
     * history the screen stalled, and so did the recording loop, which also runs there.
     */
    @Test
    fun statisticsAreComputedOffTheMainThread() {
        val zone = ZoneId.of("Europe/Berlin")
        val day = LocalDate.parse("2026-12-09")
        runBlocking {
            val start = day.atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
            db.runDao().insertRun(RunEntity(startedAt = start, endedAt = start + 1_800_000, status = "FINISHED", distanceM = 5_000.0, movingTimeMs = 1_800_000, elapsedTimeMs = 1_800_000, updatedAt = start))
        }
        val computedOn = mutableListOf<Thread>()
        val vm = StatsViewModel(
            RunRepository(db), GamificationRepository(db), MutableStateFlow(AppSettings()), Prefs(), zone,
            today = { synchronized(computedOn) { computedOn += Thread.currentThread() }; day },
        )
        val scope = CoroutineScope(Dispatchers.Main)
        var runs = 0
        scope.launch { vm.state.collect { runs = it.runs.size } }
        val deadline = System.currentTimeMillis() + 5_000
        while (runs == 0 && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        scope.cancel()
        assertEquals(1, runs)
        val main = Looper.getMainLooper().thread
        synchronized(computedOn) {
            assert(computedOn.isNotEmpty())
            computedOn.forEach { assertNotEquals("computed on the main thread", main, it) }
        }
    }
}
