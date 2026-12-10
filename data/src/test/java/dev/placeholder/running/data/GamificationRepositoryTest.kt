package dev.placeholder.running.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.placeholder.running.core.gamification.Badge
import dev.placeholder.running.core.gamification.GoalType
import dev.placeholder.running.data.db.GoalPauseEntity
import dev.placeholder.running.data.db.RunEntity
import dev.placeholder.running.data.db.RunningDatabase
import dev.placeholder.running.data.db.WeeklyGoalEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class GamificationRepositoryTest {
    private lateinit var db: RunningDatabase
    private lateinit var repo: GamificationRepository
    private val zone = ZoneId.of("Europe/Berlin")
    private val wed = LocalDate.parse("2026-11-25")

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, RunningDatabase::class.java).allowMainThreadQueries().build()
        repo = GamificationRepository(db) { 1_000L }
    }

    @After
    fun tearDown() = db.close()

    private suspend fun finishedRun(day: LocalDate, km: Double): RunEntity {
        val start = day.atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
        val id = db.runDao().insertRun(
            RunEntity(startedAt = start, endedAt = start + 1, status = "FINISHED", distanceM = km * 1000, movingTimeMs = 1_800_000, elapsedTimeMs = 1_800_000, updatedAt = start),
        )
        return db.runDao().getRun(id)!!
    }

    @Test
    fun goalSetTwiceInOneWeekKeepsTheNewestFromMonday() = runTest {
        repo.setGoal(GoalType.RUNS, 2.0, wed)
        repo.setGoal(GoalType.KM, 10.0, wed.plusDays(1))
        val goals = repo.goals.first()
        assertEquals(1, goals.size)
        assertEquals(GoalType.KM, goals.single().type)
        assertEquals(LocalDate.parse("2026-11-23"), goals.single().validFrom) // Monday
    }

    @Test
    fun pauseCoversWholeWeeksAndEndingItKeepsThisWeek() = runTest {
        repo.startPause(2, wed)
        assertEquals(LocalDate.parse("2026-12-06"), repo.pauses.first().single().toInclusive) // Sunday of week 2
        repo.endPause(wed.plusDays(2))
        assertEquals(wed.plusDays(1), repo.pauses.first().single().toInclusive)
    }

    @Test
    fun badgesAreStoredOnceAndGoWithTheirRun() = runTest {
        val first = finishedRun(wed.minusDays(2), 5.5)
        val new = repo.refreshBadges(listOf(first), wed, zone)
        assertEquals(setOf(Badge.FIRST_RUN, Badge.FIRST_5K), new.map { it.badge }.toSet())
        assertTrue("nothing new the second time", repo.refreshBadges(listOf(first), wed, zone).isEmpty())

        val second = finishedRun(wed.minusDays(1), 3.0)
        db.runDao().deleteRun(first.id)
        assertTrue(repo.awards.first().isEmpty()) // deleted with their run
        val again = repo.refreshBadges(listOf(second), wed, zone)
        assertEquals(listOf(Badge.FIRST_RUN), again.map { it.badge })
        assertEquals(second.id, again.single().runId)
    }

    /**
     * S-01: rows stored before restore checked them (or by an older version) must not break
     * Statistics. A date LocalDate cannot hold made the pauses flow throw; a goal centuries back
     * made the streak history walk every week since then (millions of years ran out of memory).
     */
    @Test
    fun impossibleRowsAlreadyStoredAreIgnoredWhenRead() = runTest {
        val dao = db.gamificationDao()
        dao.insertGoal(WeeklyGoalEntity(type = "KM", target = 10.0, validFromEpochDay = LocalDate.parse("1500-01-05").toEpochDay(), createdAt = 0))
        dao.insertGoal(WeeklyGoalEntity(type = "RUNS", target = 2.0, validFromEpochDay = LocalDate.parse("2026-11-23").toEpochDay(), createdAt = 0))
        dao.insertPause(GoalPauseEntity(fromEpochDay = 999_999_999_999_999, toEpochDay = 999_999_999_999_999, createdAt = 0))
        dao.insertPause(GoalPauseEntity(fromEpochDay = LocalDate.parse("2026-11-30").toEpochDay(), toEpochDay = LocalDate.parse("2026-12-06").toEpochDay(), createdAt = 0))

        assertEquals(listOf(LocalDate.parse("2026-11-23")), repo.goals.first().map { it.validFrom })
        assertEquals(listOf(LocalDate.parse("2026-11-30")), repo.pauses.first().map { it.from })
        repo.refreshBadges(listOf(finishedRun(wed, 5.0)), wed, zone) // reads both lists; must not throw
    }
}
