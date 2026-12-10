package dev.placeholder.running

import android.content.Context
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.placeholder.running.backup.BackupSection
import dev.placeholder.running.data.backup.RunBackup
import dev.placeholder.running.data.db.RunEntity
import dev.placeholder.running.data.db.RunningDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/**
 * R-01: backup and restore end with a message, whatever happens on the way: the screen rotating
 * during the work, or the database failing. The file pickers are answered by [PickedFile].
 */
@RunWith(AndroidJUnit4::class)
class BackupSectionTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val file = File(context.cacheDir, "backup-section-test.json.gz").also { it.delete() }
    private val databases = mutableListOf<RunningDatabase>()

    @After
    fun tearDown() {
        databases.forEach { it.close() }
        file.delete()
    }

    /** Answers every file picker at once with [uri], as if the user had chosen that file. */
    private class PickedFile(private val uri: Uri) : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                dispatchResult(requestCode, uri)
            }
        }
    }

    /** Puts the section on the current activity (again after a rotation). */
    private fun show(backup: RunBackup) {
        rule.activityRule.scenario.onActivity { activity ->
            activity.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides PickedFile(Uri.fromFile(file))) {
                    Column { BackupSection(backup) }
                }
            }
        }
    }

    /** Lets the database's queries through only after [open], so the test can act in between. */
    private class Gate : Executor {
        private val pool = Executors.newCachedThreadPool()
        val entered = CountDownLatch(1)
        private val opened = CountDownLatch(1)

        @Volatile
        var armed = false

        override fun execute(command: Runnable) = pool.execute {
            if (armed) {
                entered.countDown()
                opened.await()
            }
            command.run()
        }

        fun open() = opened.countDown()
    }

    private fun database(executor: Executor? = null): RunningDatabase =
        Room.inMemoryDatabaseBuilder(context, RunningDatabase::class.java)
            .apply { if (executor != null) setQueryExecutor(executor).setTransactionExecutor(executor) }
            .build().also { databases += it }

    /** Waits until the message dialog shows [text]; fails after 10 s. */
    private fun awaitMessage(text: String) {
        rule.waitUntil(10_000) { rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("backup_message").assertExists()
    }

    /** Before: the work ran in the screen's scope, so rotating cancelled it; the file was cut short and no message came. */
    @Test
    fun rotatingDuringAnExportStillSavesTheWholeFileWithAMessage() {
        val gate = Gate()
        val db = database(gate)
        runBlocking { db.runDao().insertRun(RunEntity(startedAt = 1_700_000_000_000, endedAt = 1_700_000_100_000, status = "FINISHED", updatedAt = 0)) }
        val backup = RunBackup(db)
        show(backup)
        gate.armed = true
        rule.onNodeWithTag("backup_save").performClick()
        assertTrue("the export never reached the database", gate.entered.await(5, TimeUnit.SECONDS))

        rule.activityRule.scenario.recreate()
        show(backup)
        gate.armed = false
        gate.open()

        awaitMessage("Backup saved (1 run).")
        val json = GZIPInputStream(file.inputStream()).bufferedReader().readText()
        assertTrue(json, json.startsWith("""{"format":"footlark-backup"""") && json.endsWith("}"))
    }

    /** Before: only BadBackup and IOException were caught; the database's own error crashed the app. */
    @Test
    fun aDatabaseErrorDuringRestoreShowsAMessage() {
        file.writeText("""{"format":"footlark-backup","version":1,"runs":[]}""")
        val db = database()
        db.close() // every query now fails with IllegalStateException
        show(RunBackup(db))
        rule.onNodeWithTag("backup_restore").performClick()
        awaitMessage("Not restored:")
    }

    /** Before: the app crashed and left an empty or cut-short file behind. */
    @Test
    fun aFailedExportShowsAMessageAndLeavesNoFile() {
        val db = database()
        db.close()
        show(RunBackup(db))
        rule.onNodeWithTag("backup_save").performClick()
        awaitMessage("Backup not saved:")
        assertFalse("the half-written file is still there", file.exists())
    }

    /** Closing the app (not rotating) does stop the export; the half-written file is then deleted. */
    @Test
    fun closingTheAppDuringAnExportLeavesNoFile() {
        val gate = Gate()
        val db = database(gate)
        runBlocking { db.runDao().insertRun(RunEntity(startedAt = 1_700_000_000_000, endedAt = 1_700_000_100_000, status = "FINISHED", updatedAt = 0)) }
        show(RunBackup(db))
        gate.armed = true
        rule.onNodeWithTag("backup_save").performClick()
        assertTrue("the export never reached the database", gate.entered.await(5, TimeUnit.SECONDS))
        assertTrue("the file was not opened", file.exists())

        rule.activityRule.scenario.onActivity { it.finish() }
        rule.waitUntil(5_000) { rule.activityRule.scenario.state == androidx.lifecycle.Lifecycle.State.DESTROYED }
        gate.armed = false
        gate.open()
        val deadline = System.currentTimeMillis() + 5_000
        while (file.exists() && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertFalse("the half-written file is still there", file.exists())
    }
}
