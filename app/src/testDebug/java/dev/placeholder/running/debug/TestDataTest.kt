package dev.placeholder.running.debug

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.placeholder.running.core.location.LocationFix
import dev.placeholder.running.core.recording.TrackPoint
import dev.placeholder.running.data.RunRepository
import dev.placeholder.running.data.db.RunningDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class TestDataTest {
    @Test
    fun addsTestRunsAndRemovesOnlyThem() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), RunningDatabase::class.java).build()
        val repo = RunRepository(db)
        val real = repo.importRun("Morning run", (0..100).map { TrackPoint(it, 0, LocationFix(52.5 + it * 3 / 111_195.0, 13.4, 4f, 1_700_000_000_000 + it * 1000L)) })

        var progress = 0
        TestData.addRuns(repo, count = 5) { progress = it }
        assertEquals(5, progress)
        val runs = repo.observeFinishedRuns().first()
        assertEquals(6, runs.size)
        assertTrue(runs.filter { it.id != real }.all { it.title!!.startsWith("Test run") && it.polylineEncoded != null && it.distanceM > 2_000 })

        assertEquals(5, TestData.removeRuns(repo))
        assertEquals(listOf(real), repo.observeFinishedRuns().first().map { it.id })
        db.close()
    }
}
