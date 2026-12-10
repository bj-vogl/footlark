package dev.placeholder.running.share

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.placeholder.running.data.RunRepository
import dev.placeholder.running.data.db.RunEntity
import dev.placeholder.running.data.db.RunningDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.io.File

/** Sharing a run as GPX: errors, file names and the export folder (S-05, code quality). */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class SharingTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var db: RunningDatabase
    private lateinit var repository: RunRepository
    private val exports = File(app.cacheDir, "exports")

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(app, RunningDatabase::class.java).allowMainThreadQueries().build()
        repository = RunRepository(db)
        exports.deleteRecursively()
        // FileProvider keeps its folders in a static cache, but every Robolectric test has its own data folder.
        FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.let { (it.get(null) as MutableMap<*, *>).clear() }
    }

    @After
    fun tearDown() {
        db.close()
        exports.deleteRecursively()
    }

    private fun run(startedAt: Long = 1_765_267_200_000L) = runBlocking {
        db.runDao().insertRun(RunEntity(startedAt = startedAt, endedAt = startedAt + 1_800_000, status = "FINISHED", updatedAt = startedAt))
    }

    /** The file the share sheet got. */
    private fun sharedFile(): String {
        val chooser = shadowOf(app).nextStartedActivity!!
        @Suppress("DEPRECATION")
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        @Suppress("DEPRECATION")
        return send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!.lastPathSegment!!
    }

    /** Before: the exception went to the screen's scope and crashed the app (a full disk, for example). */
    @Test
    fun aFailedGpxExportShowsAMessageInsteadOfCrashing() {
        val id = run()
        exports.parentFile!!.mkdirs()
        exports.writeText("a file where the folder should be") // writing the GPX now fails
        runBlocking { Sharing.shareRunAsGpx(app, repository, id) }
        assertTrue(ShadowToast.getTextOfLatestToast().toString(), ShadowToast.getTextOfLatestToast().toString().startsWith("Could not share:"))
    }

    /** Before: two runs started in the same minute got the same file name, so one share could send the other run. */
    @Test
    fun theFileNameCarriesTheRunId() {
        val a = run()
        val b = run(startedAt = 1_765_267_200_000L + 20_000) // same minute
        runBlocking { Sharing.shareRunAsGpx(app, repository, a) }
        val first = sharedFile()
        runBlocking { Sharing.shareRunAsGpx(app, repository, b) }
        val second = sharedFile()
        assertTrue(first, first.endsWith("-$a.gpx"))
        assertTrue(second, second.endsWith("-$b.gpx"))
        assertTrue(File(exports, first).exists() && File(exports, second).exists())
    }

    /** Before: nothing ever deleted the shared files, so every route shared stayed in the cache. */
    @Test
    fun exportsOlderThanADayAreDeletedWhenTheNextOneIsWritten() {
        exports.mkdirs()
        val now = System.currentTimeMillis()
        val old = File(exports, "run-old.gpx").apply { writeText("old"); setLastModified(now - 25 * 3_600_000L) }
        val recent = File(exports, "run-recent.gpx").apply { writeText("recent"); setLastModified(now - 23 * 3_600_000L) }
        val id = run()
        runBlocking { Sharing.shareRunAsGpx(app, repository, id) }
        assertFalse("a day-old export is still there", old.exists())
        assertTrue("an export of today was deleted", recent.exists())
        assertEquals(2, exports.listFiles()!!.size)
    }
}
