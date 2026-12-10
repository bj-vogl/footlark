package dev.placeholder.running.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.placeholder.running.core.analysis.LatLon
import dev.placeholder.running.core.exploration.Mission
import dev.placeholder.running.core.exploration.Square
import dev.placeholder.running.core.exploration.Squares
import dev.placeholder.running.core.location.Clock
import dev.placeholder.running.core.location.LocationFix
import dev.placeholder.running.core.recording.RecordingEngine
import dev.placeholder.running.core.recording.TrackPoint
import dev.placeholder.running.data.db.RunningDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random

@RunWith(AndroidJUnit4::class)
class ExplorationRepositoryTest {
    private lateinit var db: RunningDatabase
    private lateinit var runs: RunRepository
    private lateinit var repo: ExplorationRepository
    private val zone = ZoneId.of("Europe/Berlin")
    private val wed = LocalDate.parse("2026-11-25")
    private var now = wed.atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
    private val clock = Clock { now }
    private val home = LatLon(52.47, 13.40)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, RunningDatabase::class.java).allowMainThreadQueries().build()
        runs = RunRepository(db)
        repo = ExplorationRepository(db) { Random(7) }
    }

    @After
    fun tearDown() = db.close()

    /** A finished run going [meters] east from [home], 3 m/s. */
    private suspend fun runEast(meters: Int): Long {
        val engine = RecordingEngine(clock)
        val id = runs.createRun(now)
        val batch = mutableListOf<TrackPoint>()
        for (i in 0..meters / 3) {
            now += 1000
            batch += engine.onFix(LocationFix(home.latitude, home.longitude + i * 3.0 / 67_800, 4f, now))
        }
        runs.finishRun(id, batch, engine.finish(), now)
        return id
    }

    @Test
    fun squaresFollowFinishedAndDeletedRuns() = runTest {
        val first = runEast(600)
        val claims = repo.claims.first()
        assertTrue("claims ${claims.size}", claims.size in 3..5)
        assertTrue(claims.all { it.firstRunId == first })
        val second = runEast(900)
        assertEquals(first, repo.claims.first().first { it.square == Squares.of(home) }.firstRunId)
        runs.deleteRun(first)
        val after = repo.claims.first()
        assertTrue(after.all { it.firstRunId == second })
        assertTrue(after.size > claims.size)
    }

    @Test
    fun contractIsDrawnOncePerWeekAndRedrawnAtMostOnce() = runTest {
        assertNull("no start, no contract", repo.offerFor(wed, null, 5.0))
        val offer = repo.offerFor(wed, home, 5.0)!!
        assertEquals(3, offer.offers.size)
        assertEquals(offer.offers, repo.offerFor(wed.plusDays(2), home, 5.0)!!.offers) // same week: same offer
        repo.choose(offer.weekStart, 2)
        assertEquals(offer.offers[2], repo.contract(offer.weekStart).first()!!.chosen)
        repo.redraw(offer.weekStart, 5.0)
        val redrawn = repo.contract(offer.weekStart).first()!!
        assertNull(redrawn.chosen)
        assertFalse(redrawn.canRedraw)
        repo.redraw(offer.weekStart, 5.0)
        assertEquals(redrawn.offers, repo.contract(offer.weekStart).first()!!.offers)
        assertNotNull("next week: a new offer", repo.offerFor(wed.plusWeeks(1), home, 5.0))
    }

    @Test
    fun missionDoneIsComputedFromTheWeeksRuns() = runTest {
        val target = Square(Squares.of(home).x + 2, Squares.of(home).y)
        val contract = WeeklyContract(LocalDate.parse("2026-11-23"), listOf(Mission.ReachSquares(listOf(target))), Mission.ReachSquares(listOf(target)), true, home)
        assertFalse(repo.isDone(contract, zone))
        runEast(600)
        assertTrue(repo.isDone(contract, zone))
    }

    @Test
    fun missionsSurviveTheDatabaseText() {
        val missions = listOf(Mission.ReachSquares(listOf(Square(70_000, 42_000), Square(70_001, 42_002))), Mission.NewSquares(6))
        assertEquals(missions, MissionCodec.read(MissionCodec.write(missions)))
        assertTrue(MissionCodec.read("garbage|N:x").isEmpty())
    }
}
