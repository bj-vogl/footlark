package dev.placeholder.running.data

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.placeholder.running.data.db.RunningDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Every schema version has a migration test (never destructive once real runs exist).
 * Creates the database exactly as version 1 shipped (from data/schemas/1.json), stores a run, then
 * migrates and checks that nothing was lost.
 */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        RunningDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun migrate1To2KeepsRunsAndPoints() {
        helper.createDatabase(DB, 1).apply {
            execSQL(
                """INSERT INTO run (id, startedAt, endedAt, status, title, note, distanceM, movingTimeMs, elapsedTimeMs,
                   avgPaceSecPerKm, bestKmPaceSecPerKm, elevGainM, schemaVersion, updatedAt)
                   VALUES (7, 1000, 2000, 'FINISHED', 'Old run', 'kept', 5000.0, 1500000, 1600000, 300.0, 290.0, 12.0, 1, 2000)""",
            )
            execSQL("INSERT INTO track_point (runId, seq, segment, time, lat, lon, accuracyM) VALUES (7, 0, 0, 1000, 52.5, 13.4, 4.0)")
            close()
        }

        val db = helper.runMigrationsAndValidate(DB, 2, true)

        db.query("SELECT title, note, distanceM, best5kMs, schemaVersion FROM run WHERE id = 7").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Old run", c.getString(0))
            assertEquals("kept", c.getString(1))
            assertEquals(5000.0, c.getDouble(2), 0.0)
            assertTrue("new column starts empty", c.isNull(3))
            assertEquals(1, c.getInt(4)) // older summary version: recomputed on first use
        }
        db.query("SELECT COUNT(*) FROM track_point WHERE runId = 7").use { c ->
            c.moveToFirst()
            assertEquals(1, c.getInt(0))
        }
    }

    @Test
    fun migrate2To3AddsCoachColumnsWithSafeDefaults() {
        helper.createDatabase(DB3, 2).apply {
            execSQL(
                """INSERT INTO run (id, startedAt, endedAt, status, distanceM, movingTimeMs, elapsedTimeMs, best5kMs, schemaVersion, updatedAt)
                   VALUES (3, 1000, 2000, 'FINISHED', 5000.0, 1500000, 1600000, 1450000, 2, 2000)""",
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(DB3, 3, true)
        db.query("SELECT best5kMs, effortRpe, feeling, dataQuality, qualityConfirmed, droppedPoints FROM run WHERE id = 3").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(1_450_000L, c.getLong(0))
            assertTrue(c.isNull(1) && c.isNull(2) && c.isNull(3) && c.isNull(5))
            assertEquals(0, c.getInt(4)) // not confirmed
        }
    }

    @Test
    fun migrate3To4AddsEmptyPlanColumns() {
        helper.createDatabase(DB4, 3).apply {
            execSQL(
                """INSERT INTO run (id, startedAt, endedAt, status, distanceM, movingTimeMs, elapsedTimeMs, effortRpe, qualityConfirmed, schemaVersion, updatedAt)
                   VALUES (4, 1000, 2000, 'FINISHED', 5000.0, 1500000, 1600000, 6, 1, 3, 2000)""",
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(DB4, 4, true)
        db.query("SELECT effortRpe, qualityConfirmed, intervalPlan, planMode FROM run WHERE id = 4").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(6, c.getInt(0))
            assertEquals(1, c.getInt(1))
            assertTrue(c.isNull(2) && c.isNull(3))
        }
    }

    @Test
    fun migrate4To5AddsGamificationTablesAndKeepsRuns() {
        helper.createDatabase(DB5, 4).apply {
            execSQL(
                """INSERT INTO run (id, startedAt, endedAt, status, distanceM, movingTimeMs, elapsedTimeMs, bestHalfMs, intervalPlan, qualityConfirmed, schemaVersion, updatedAt)
                   VALUES (5, 1000, 2000, 'FINISHED', 21500.0, 7500000, 7600000, 7400000, '{}', 0, 4, 2000)""",
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(DB5, 5, true)
        db.query("SELECT bestHalfMs, intervalPlan, bestMarathonMs FROM run WHERE id = 5").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(7_400_000L, c.getLong(0))
            assertEquals("{}", c.getString(1))
            assertTrue(c.isNull(2))
        }
        for (table in listOf("weekly_goal", "goal_pause", "badge_award")) {
            db.query("SELECT COUNT(*) FROM $table").use { c -> assertTrue(c.moveToFirst()); assertEquals(0, c.getInt(0)) }
        }
        // A badge goes with its run.
        db.execSQL("PRAGMA foreign_keys = ON")
        db.execSQL("INSERT INTO badge_award (badgeId, runId, awardedAt, createdAt) VALUES ('first_run', 5, 1000, 3000)")
        db.execSQL("DELETE FROM run WHERE id = 5")
        db.query("SELECT COUNT(*) FROM badge_award").use { c -> assertTrue(c.moveToFirst()); assertEquals(0, c.getInt(0)) }
    }

    @Test
    fun migrate5To6AddsExplorationTablesAndKeepsRuns() {
        helper.createDatabase(DB6, 5).apply {
            execSQL(
                """INSERT INTO run (id, startedAt, endedAt, status, distanceM, movingTimeMs, elapsedTimeMs, bestMarathonMs, qualityConfirmed, schemaVersion, updatedAt)
                   VALUES (6, 1000, 2000, 'FINISHED', 42500.0, 12000000, 12100000, 11900000, 0, 5, 2000)""",
            )
            execSQL("INSERT INTO badge_award (badgeId, runId, awardedAt, createdAt) VALUES ('first_run', 6, 1000, 3000)")
            close()
        }
        val db = helper.runMigrationsAndValidate(DB6, 6, true)
        db.query("SELECT bestMarathonMs FROM run WHERE id = 6").use { c -> assertTrue(c.moveToFirst()); assertEquals(11_900_000L, c.getLong(0)) }
        db.query("SELECT COUNT(*) FROM badge_award").use { c -> assertTrue(c.moveToFirst()); assertEquals(1, c.getInt(0)) }
        for (table in listOf("run_square", "contract", "exploration_goal")) {
            db.query("SELECT COUNT(*) FROM $table").use { c -> assertTrue(c.moveToFirst()); assertEquals(0, c.getInt(0)) }
        }
    }

    @Test
    fun migrate6To7AddsStepsAndKeepsRuns() {
        helper.createDatabase(DB7, 6).apply {
            execSQL(
                """INSERT INTO run (id, startedAt, endedAt, status, distanceM, movingTimeMs, elapsedTimeMs, avgCadenceSpm, qualityConfirmed, schemaVersion, updatedAt)
                   VALUES (7, 1000, 2000, 'FINISHED', 5000.0, 1500000, 1600000, NULL, 0, 6, 2000)""",
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(DB7, 7, true)
        db.query("SELECT distanceM, steps FROM run WHERE id = 7").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(5000.0, c.getDouble(0), 0.0)
            assertTrue("old runs show no steps, not 0", c.isNull(1))
        }
    }

    /**
     * A phone that skipped every update: version 1 straight to the current version, all migrations
     * in one go, then opened by Room as the app opens it. The single steps above don't show that the
     * chain works as a whole.
     */
    @Test
    fun migrate1ToCurrentInOneGoKeepsEverything() {
        helper.createDatabase(DB_CHAIN, 1).apply {
            execSQL(
                """INSERT INTO run (id, startedAt, endedAt, status, title, note, distanceM, movingTimeMs, elapsedTimeMs,
                   avgPaceSecPerKm, bestKmPaceSecPerKm, elevGainM, schemaVersion, updatedAt)
                   VALUES (7, 1000, 2000, 'FINISHED', 'Old run', 'kept', 5000.0, 1500000, 1600000, 300.0, 290.0, 12.0, 1, 2000)""",
            )
            execSQL("INSERT INTO track_point (runId, seq, segment, time, lat, lon, accuracyM) VALUES (7, 0, 0, 1000, 52.5, 13.4, 4.0)")
            execSQL("INSERT INTO track_point (runId, seq, segment, time, lat, lon, accuracyM) VALUES (7, 1, 0, 2000, 52.51, 13.4, 4.0)")
            close()
        }
        helper.runMigrationsAndValidate(DB_CHAIN, 7, true).close()

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val room = Room.databaseBuilder(context, RunningDatabase::class.java, DB_CHAIN).allowMainThreadQueries().build()
        try {
            val run = runBlocking { room.runDao().getRun(7) }!!
            assertEquals("Old run", run.title)
            assertEquals("kept", run.note)
            assertEquals(5000.0, run.distanceM, 0.0)
            assertEquals(1_500_000L, run.movingTimeMs)
            assertNull("added in version 3", run.effortRpe)
            assertNull("added in version 4", run.intervalPlan)
            assertNull("added in version 7", run.steps)
            assertEquals(listOf(52.5, 52.51), runBlocking { room.runDao().points(7) }.map { it.lat })
            assertTrue(runBlocking { room.gamificationDao().goals() }.isEmpty())
            assertTrue(runBlocking { room.explorationDao().contracts() }.isEmpty())
        } finally {
            room.close()
        }
    }

    private companion object {
        const val DB_CHAIN = "migration-test-chain.db"
        const val DB7 = "migration-test-7.db"
        const val DB6 = "migration-test-6.db"
        const val DB5 = "migration-test-5.db"
        const val DB4 = "migration-test-4.db"
        const val DB3 = "migration-test-3.db"
        const val DB = "migration-test.db"
    }
}
