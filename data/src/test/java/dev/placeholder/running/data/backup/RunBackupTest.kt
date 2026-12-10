package dev.placeholder.running.data.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.placeholder.running.core.coach.Feeling
import dev.placeholder.running.core.location.LocationFix
import dev.placeholder.running.core.recording.TrackPoint
import dev.placeholder.running.data.RunRepository
import dev.placeholder.running.data.db.BadgeAwardEntity
import dev.placeholder.running.data.db.ContractEntity
import dev.placeholder.running.data.db.ExplorationGoalEntity
import dev.placeholder.running.data.db.GoalPauseEntity
import dev.placeholder.running.data.db.RunEntity
import dev.placeholder.running.data.db.RunningDatabase
import dev.placeholder.running.data.db.WeeklyGoalEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Back up all runs and restore them on a "new phone" (a second in-memory database). */
@RunWith(AndroidJUnit4::class)
class RunBackupTest {
    private lateinit var old: RunningDatabase
    private lateinit var new: RunningDatabase
    private val t0 = 1_700_000_000_000L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        old = Room.inMemoryDatabaseBuilder(context, RunningDatabase::class.java).allowMainThreadQueries().build()
        new = Room.inMemoryDatabaseBuilder(context, RunningDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        old.close()
        new.close()
    }

    /** A 300 m run north, one point per second, starting [startMillis]; heart rate and cadence on every point. */
    private fun track(startMillis: Long) = (0..100).map { s ->
        TrackPoint(
            seq = s, segment = if (s < 50) 0 else 1,
            fix = LocationFix(52.47 + s * 3.0 / 111_195.0, 13.40, 4.1f, startMillis + s * 1000L, altitudeMeters = 40.5 + s, speedMetersPerSecond = 3.2f),
            cadenceSpm = 168.5f, heartRateBpm = 150 + s % 7,
        )
    }

    private suspend fun seedOldPhone(): List<Long> {
        val repo = RunRepository(old)
        val a = repo.importRun("Morning loop", track(t0))
        val b = repo.importRun(null, track(t0 + 86_400_000))
        repo.updateEffortAndFeeling(a, 7, Feeling.TIRED)
        repo.updateTitleAndNote(a, "Morning loop", "Windy, \"felt\" heavy\nsecond line ✓")
        old.runDao().updateSteps(a, 412)
        old.runDao().updatePlan(b, """{"walkSec":60}""", "INTERVALS")
        old.runDao().confirmQuality(b)
        old.gamificationDao().insertAwards(listOf(BadgeAwardEntity("first_run", a, t0, t0 + 5), BadgeAwardEntity("streak_4", null, t0 + 9, t0 + 9)))
        old.gamificationDao().insertGoal(WeeklyGoalEntity(type = "KM", target = 15.0, validFromEpochDay = 19_675, createdAt = t0))
        old.gamificationDao().insertPause(GoalPauseEntity(fromEpochDay = 19_682, toEpochDay = 19_688, createdAt = t0))
        old.explorationDao().saveContract(ContractEntity(19_675, "A|B|C", chosenIndex = 1, redraws = 1, startLat = 52.47, startLon = 13.40))
        old.explorationDao().saveGoal(ExplorationGoalEntity(202611, 40))
        return listOf(a, b)
    }

    private suspend fun backup(db: RunningDatabase): ByteArray {
        val out = ByteArrayOutputStream()
        RunBackup(db).export(out, now = t0, appVersion = "test")
        return out.toByteArray()
    }

    /** Fields that must survive the move; ids and the derived thumbnail may differ. */
    private fun RunEntity.comparable() = copy(id = 0, polylineEncoded = null, updatedAt = 0)

    @Test
    fun everythingTheUserEnteredMovesToTheNewPhone() = runTest {
        seedOldPhone()
        val bytes = backup(old)
        val result = RunBackup(new).restore(ByteArrayInputStream(bytes))
        assertEquals(RunBackup.RestoreResult(added = 2, alreadyThere = 0), result)

        val before = old.runDao().finishedRuns()
        val after = new.runDao().finishedRuns()
        assertEquals(before.map { it.comparable() }, after.map { it.comparable() })
        val moved = after.first()
        assertEquals(7, moved.effortRpe)
        assertEquals("TIRED", moved.feeling)
        assertEquals("Windy, \"felt\" heavy\nsecond line ✓", moved.note)
        assertEquals(412, moved.steps)
        assertTrue(after[1].qualityConfirmed)
        assertEquals("INTERVALS", after[1].planMode)

        // Every point with every field (float values exact, not 4.099999...).
        for ((o, n) in before.zip(after)) {
            assertEquals(old.runDao().points(o.id).map { it.copy(runId = 0) }, new.runDao().points(n.id).map { it.copy(runId = 0) })
        }
        // Squares are recomputed from the points.
        assertEquals(old.explorationDao().squares().map { it.x to it.y }.toSet(), new.explorationDao().squares().map { it.x to it.y }.toSet())

        val awards = new.gamificationDao().awards()
        assertEquals(listOf("first_run", "streak_4"), awards.map { it.badgeId })
        assertEquals(after.first().id, awards[0].runId) // points at the run's new id
        assertEquals(t0 + 5, awards[0].createdAt) // not shown again as "new"
        assertEquals(null, awards[1].runId)
        assertEquals(listOf(15.0), new.gamificationDao().goals().map { it.target })
        assertEquals(listOf(19_682L), new.gamificationDao().pauses().map { it.fromEpochDay })
        assertEquals(1, new.explorationDao().contracts().single().chosenIndex)
        assertEquals(40, new.explorationDao().explorationGoals().single().target)
    }

    @Test
    fun restoringTwiceAddsNothingAndChangesNothing() = runTest {
        seedOldPhone()
        val bytes = backup(old)
        RunBackup(new).restore(ByteArrayInputStream(bytes))
        RunRepository(new).updateTitleAndNote(new.runDao().finishedRuns().first().id, "Renamed here", null)
        val second = RunBackup(new).restore(ByteArrayInputStream(bytes))
        assertEquals(RunBackup.RestoreResult(added = 0, alreadyThere = 2), second)
        assertEquals(2, new.runDao().finishedRuns().size)
        assertEquals("Renamed here", new.runDao().finishedRuns().first().title)
        assertEquals(1, new.gamificationDao().goals().size)
        assertEquals(1, new.gamificationDao().pauses().size)
    }

    @Test
    fun runsAlreadyOnTheNewPhoneStayAndTheOthersAreAdded() = runTest {
        seedOldPhone()
        val bytes = backup(old)
        RunRepository(new).importRun("Recorded here", track(t0 + 86_400_000)) // same start as the second run
        new.gamificationDao().insertGoal(WeeklyGoalEntity(type = "RUNS", target = 3.0, validFromEpochDay = 19_700, createdAt = t0))
        val result = RunBackup(new).restore(ByteArrayInputStream(bytes))
        assertEquals(RunBackup.RestoreResult(added = 1, alreadyThere = 1), result)
        assertEquals(listOf("Morning loop", "Recorded here"), new.runDao().finishedRuns().map { it.title })
        // The new phone's own goal timeline is kept as it is.
        assertEquals(listOf("RUNS"), new.gamificationDao().goals().map { it.type })
    }

    @Test
    fun fileIsCompressedJsonWithFormatFirst() = runTest {
        seedOldPhone()
        val json = GZIPInputStream(ByteArrayInputStream(backup(old))).bufferedReader().readText()
        assertTrue(json, json.startsWith("""{"format":"footlark-backup","version":1,"""))
        assertTrue(json.contains("[0,0,$t0,52.47,13.4,40.5,4.1,3.2,null,null,168.5,150]"))
    }

    @Test
    fun anEmptyAppGivesAnEmptyBackupThatRestores() = runTest {
        val result = RunBackup(new).restore(ByteArrayInputStream(backup(old)))
        assertEquals(RunBackup.RestoreResult(0, 0), result)
    }

    @Test
    fun otherFilesAreRefused() = runTest {
        suspend fun refused(bytes: ByteArray, reason: String) {
            try {
                RunBackup(new).restore(ByteArrayInputStream(bytes))
                fail("accepted")
            } catch (e: RunBackup.BadBackup) {
                assertEquals(reason, e.message)
            }
        }
        refused("<gpx></gpx>".toByteArray(), "not a backup")
        refused("""{"schema":"RunSummaryV1","runs":[]}""".toByteArray(), "not a backup")
        refused("""{"format":"footlark-backup","version":2,"runs":[]}""".toByteArray(), "made by a newer version of the app")
        refused("""{"format":"open-run-tracker-backup","version":2,"runs":[]}""".toByteArray(), "made by a newer version of the app")
        refused("""{"format":"some-other-backup","version":1,"runs":[]}""".toByteArray(), "not a backup")
        seedOldPhone()
        val full = GZIPInputStream(ByteArrayInputStream(backup(old))).readBytes()
        refused(full.copyOf(full.size / 2), "the file is damaged")
    }

    @Test
    fun aDamagedFileKeepsTheRunsReadBeforeTheDamage() = runTest {
        seedOldPhone()
        val full = GZIPInputStream(ByteArrayInputStream(backup(old))).readBytes()
        val text = String(full)
        val cut = text.indexOf("\"id\"", text.indexOf("\"id\"") + 1) + 30 // inside the second run
        try {
            RunBackup(new).restore(ByteArrayInputStream(full.copyOf(cut)))
            fail("accepted")
        } catch (e: RunBackup.BadBackup) {
            assertEquals("the file is damaged", e.message)
        }
        // The first run came in whole; nothing half-written.
        assertEquals(1, new.runDao().finishedRuns().size)
        assertEquals(101, new.runDao().points(new.runDao().finishedRuns().single().id).size)
    }

    /**
     * A gzip bomb: a small file whose first run has a note of [noteBytes] letters. Written in
     * chunks, so the test never holds the unpacked text.
     */
    private fun bomb(noteBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { z ->
            z.write("""{"format":"footlark-backup","version":1,"runs":[{"startedAt":1,"note":"""".toByteArray())
            val chunk = ByteArray(64 * 1024) { 'a'.code.toByte() }
            repeat(noteBytes / chunk.size) { z.write(chunk) }
            z.write(""""}]}""".toByteArray())
        }
        return out.toByteArray()
    }

    private suspend fun refusedAsTooLarge(backup: RunBackup, bytes: ByteArray) {
        try {
            backup.restore(ByteArrayInputStream(bytes))
            fail("accepted")
        } catch (e: RunBackup.BadBackup) {
            assertEquals("the file is too large to be a backup from this app", e.message)
        }
        assertEquals(0, new.runDao().finishedRuns().size)
    }

    /** The unpacked size is capped: a bomb stops with BadBackup instead of filling memory or storage. */
    @Test
    fun aGzipBombStopsAtTheTotalLimit() = runTest {
        val bytes = bomb(noteBytes = 16 * 1024 * 1024)
        assertTrue("the bomb is small on disk", bytes.size < 100_000)
        refusedAsTooLarge(RunBackup(new, maxRestoreBytes = 1024 * 1024), bytes)
    }

    /** One value can never grow past the per-item limit, even when the total is allowed. */
    @Test
    fun oneHugeValueStopsAtTheItemLimit() = runTest {
        refusedAsTooLarge(RunBackup(new, maxItemBytes = 1024 * 1024), bomb(noteBytes = 16 * 1024 * 1024))
    }

    @Test
    fun aRunWithTooManyPointsIsRefused() = runTest {
        seedOldPhone() // 101 points per run
        refusedAsTooLarge(RunBackup(new, maxPointsPerRun = 100), backup(old))
        RunBackup(new, maxPointsPerRun = 101).restore(ByteArrayInputStream(backup(old)))
        assertEquals(2, new.runDao().finishedRuns().size)
    }

    /** A backup whose list [name] holds [count] copies of [item], gzipped; built in a stream. */
    private fun backupWithList(name: String, count: Int, item: (Int) -> String): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).bufferedWriter().use { w ->
            w.write("""{"format":"footlark-backup","version":1,"runs":[],"$name":[""")
            repeat(count) { i ->
                if (i > 0) w.write(",")
                w.write(item(i))
            }
            w.write("]}")
        }
        return out.toByteArray()
    }

    /**
     * S-03: every item of a list waits in memory until the end of the restore, so each list is
     * capped at 10,000 items (a century of weekly goals is about 5,300). Before, 300,000 badges in
     * a 776 KB file were all accepted, and the 4 GiB limit allowed about 78 million.
     */
    @Test
    fun aListWithMoreThan10000ItemsIsRefused() = runTest {
        val badge = { i: Int -> """{"badgeId":"b$i","runId":null,"awardedAt":0,"createdAt":0}""" }
        refusedAsTooLarge(RunBackup(new), backupWithList("badges", 10_001, badge))
        assertEquals(0, new.gamificationDao().awards().size)

        val others = mapOf(
            "weeklyGoals" to { i: Int -> """{"type":"KM","target":10.0,"validFromEpochDay":${19_675 + i % 1000},"createdAt":0}""" },
            "goalPauses" to { i: Int -> """{"fromEpochDay":${19_675 + i % 1000},"toEpochDay":${19_675 + i % 1000},"createdAt":0}""" },
            "contracts" to { i: Int -> """{"weekStartEpochDay":${19_675 + i},"offers":"A","chosenIndex":null,"redraws":0,"startLat":0,"startLon":0}""" },
            "explorationGoals" to { i: Int -> """{"month":$i,"target":1}""" },
        )
        for ((name, item) in others) refusedAsTooLarge(RunBackup(new), backupWithList(name, 10_001, item))

        RunBackup(new).restore(ByteArrayInputStream(backupWithList("badges", 10_000, badge)))
        assertEquals(10_000, new.gamificationDao().awards().size)
    }

    @Test
    fun theDefaultLimitsLeaveRoomForAVeryLongHistory() {
        assertEquals(4L * 1024 * 1024 * 1024, RunBackup.MAX_RESTORE_BYTES)
        assertEquals(32L * 1024 * 1024, RunBackup.MAX_ITEM_BYTES)
        // 10,000 one-hour runs at one point per second, about 100 bytes per point, fit in the total.
        assertTrue(10_000L * 3_600 * 100 < RunBackup.MAX_RESTORE_BYTES)
        // A 24-hour run fits in one item and in the point limit.
        assertTrue(24L * 3_600 * 107 < RunBackup.MAX_ITEM_BYTES)
        assertTrue(24 * 3_600 < RunBackup.MAX_POINTS_PER_RUN)
        // A century of weekly goals, pauses or contracts (one per week) fits in each list.
        assertTrue(101 * 53 < RunBackup.MAX_LIST_ITEMS)
    }

    /**
     * S-01: goals, pauses and contracts the app could never have written (impossible dates, a
     * pause ending before it starts or longer than 4 weeks, a goal of 0 or less) are dropped; the
     * good ones and everything else are restored.
     */
    @Test
    fun impossibleGoalsPausesAndContractsAreDroppedAndTheRestIsRestored() = runTest {
        val farFuture = 999_999_999_999_999L
        val year1500 = java.time.LocalDate.of(1500, 1, 5).toEpochDay()
        val json = """{"format":"footlark-backup","version":1,"runs":[],
            "badges":[{"badgeId":"streak_4","runId":null,"awardedAt":1,"createdAt":1}],
            "weeklyGoals":[
              {"type":"KM","target":15.0,"validFromEpochDay":19675,"createdAt":0},
              {"type":"KM","target":15.0,"validFromEpochDay":$farFuture,"createdAt":0},
              {"type":"KM","target":15.0,"validFromEpochDay":$year1500,"createdAt":0},
              {"type":"RUNS","target":0.0,"validFromEpochDay":19682,"createdAt":0},
              {"type":"RUNS","target":-3.0,"validFromEpochDay":19689,"createdAt":0}],
            "goalPauses":[
              {"fromEpochDay":19682,"toEpochDay":19688,"createdAt":0},
              {"fromEpochDay":$farFuture,"toEpochDay":$farFuture,"createdAt":0},
              {"fromEpochDay":19700,"toEpochDay":19699,"createdAt":0},
              {"fromEpochDay":19710,"toEpochDay":19750,"createdAt":0}],
            "contracts":[
              {"weekStartEpochDay":19675,"offers":"A|B|C","chosenIndex":1,"redraws":0,"startLat":52.47,"startLon":13.4},
              {"weekStartEpochDay":$farFuture,"offers":"A|B|C","chosenIndex":1,"redraws":0,"startLat":52.47,"startLon":13.4}],
            "explorationGoals":[{"month":202611,"target":40}]}"""
        RunBackup(new).restore(ByteArrayInputStream(json.toByteArray()))
        assertEquals(listOf(19_675L), new.gamificationDao().goals().map { it.validFromEpochDay })
        assertEquals(listOf(19_682L to 19_688L), new.gamificationDao().pauses().map { it.fromEpochDay to it.toEpochDay })
        assertEquals(listOf(19_675L), new.explorationDao().contracts().map { it.weekStartEpochDay })
        assertEquals(listOf("streak_4"), new.gamificationDao().awards().map { it.badgeId })
        assertEquals(40, new.explorationDao().explorationGoals().single().target)
    }

    /**
     * Review follow-up: export closes the stream it was given also when it fails before writing
     * (here: reading the runs fails because the database is closed). Before, a failing
     * finishedRuns() left the file open while the caller deleted it.
     */
    @Test
    fun exportClosesTheStreamWhenReadingTheRunsFails() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val closed = Room.inMemoryDatabaseBuilder(context, RunningDatabase::class.java).allowMainThreadQueries().build()
        closed.close()
        var isClosed = false
        val out = object : ByteArrayOutputStream() {
            override fun close() {
                isClosed = true
            }
        }
        val failed = runCatching { RunBackup(closed).export(out, now = t0, appVersion = "test") }
        assertTrue("export should fail", failed.isFailure)
        assertTrue("the stream should be closed", isClosed)
    }

    /**
     * Review follow-up to S-01: a goal target the app could never have written (more than 7 runs
     * or 1,000 km a week, or a type it does not know) is dropped too. Before, only a target of 0
     * or less was, so "rows the app itself can write" did not hold for targets.
     */
    @Test
    fun goalsAboveTheFixedLimitsOrOfUnknownTypeAreDropped() = runTest {
        val json = """{"format":"footlark-backup","version":1,"runs":[],
            "weeklyGoals":[
              {"type":"RUNS","target":7.0,"validFromEpochDay":19675,"createdAt":0},
              {"type":"KM","target":1000.0,"validFromEpochDay":19682,"createdAt":0},
              {"type":"RUNS","target":8.0,"validFromEpochDay":19689,"createdAt":0},
              {"type":"KM","target":1000.5,"validFromEpochDay":19696,"createdAt":0},
              {"type":"KM","target":1.0E300,"validFromEpochDay":19703,"createdAt":0},
              {"type":"STEPS","target":5.0,"validFromEpochDay":19710,"createdAt":0}]}"""
        RunBackup(new).restore(ByteArrayInputStream(json.toByteArray()))
        assertEquals(listOf(19_675L, 19_682L), new.gamificationDao().goals().map { it.validFromEpochDay }.sorted())
    }

    /**
     * S-04: a point with impossible coordinates (latitude 95, NaN as a string) makes the file
     * "damaged"; the runs read before it stay, as with any damage. Before, the run was restored
     * and its summary crashed every time it opened.
     */
    @Test
    fun aPointWithImpossibleCoordinatesIsDamage() = runTest {
        fun file(lat: String) = """{"format":"footlark-backup","version":1,"runs":[
            {"id":1,"startedAt":1000,"points":[[0,0,1000,52.5,13.4,null,null,null,null,null,null,null]]},
            {"id":2,"startedAt":2000,"points":[[0,0,2000,52.5,13.4,null,null,null,null,null,null,null],[1,0,3000,$lat,13.4,null,null,null,null,null,null,null]]}]}""".toByteArray()
        for (lat in listOf("95.0", "-91", "\"NaN\"")) {
            new.clearAllTables()
            try {
                RunBackup(new).restore(ByteArrayInputStream(file(lat)))
                fail("accepted lat $lat")
            } catch (e: RunBackup.BadBackup) {
                assertEquals("the file is damaged", e.message)
            }
            assertEquals("lat $lat", listOf(1000L), new.runDao().finishedRuns().map { it.startedAt })
        }
        RunBackup(new).restore(ByteArrayInputStream(file("90")))
        assertEquals(listOf(1000L, 2000L), new.runDao().finishedRuns().map { it.startedAt })
    }

    /** A backup made before the rename (format "open-run-tracker-backup") still restores in full. */
    @Test
    fun aBackupWithTheOldFormatIdStillRestores() = runTest {
        seedOldPhone()
        val json = GZIPInputStream(ByteArrayInputStream(backup(old))).bufferedReader().readText()
        val oldFile = json.replaceFirst(""""format":"footlark-backup"""", """"format":"open-run-tracker-backup"""")
        assertTrue(oldFile.startsWith("""{"format":"open-run-tracker-backup","""))
        val result = RunBackup(new).restore(ByteArrayInputStream(oldFile.toByteArray()))
        assertEquals(RunBackup.RestoreResult(2, 0), result)
        assertEquals(2, new.runDao().finishedRuns().size)
    }

    /** Only the name the save dialog suggests; restore decides by the file's content, not its name. */
    @Test
    fun suggestedFileNameCarriesTheAppNameAndDate() {
        assertEquals("footlark-backup-2026-12-09.json.gz", RunBackup.fileName(java.time.LocalDate.of(2026, 12, 9)))
    }
}
