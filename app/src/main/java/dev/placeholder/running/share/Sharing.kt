package dev.placeholder.running.share

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import android.widget.Toast
import androidx.core.content.FileProvider
import dev.placeholder.running.R
import dev.placeholder.running.core.gpx.GpxReader
import dev.placeholder.running.core.gpx.GpxRejectedException
import dev.placeholder.running.core.gpx.GpxWriter
import dev.placeholder.running.coach.CoachData
import dev.placeholder.running.data.RunRepository
import dev.placeholder.running.data.db.RunEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** GPX and JSON export through Android's share sheet, and GPX import (GPX 1.1, so the data is never locked in). */
object Sharing {
    private const val TAG = "Sharing"

    private fun authority(context: Context) = "${context.packageName}.files"

    /**
     * The folder the share sheet reads from. Files older than [EXPORT_MAX_AGE_MILLIS] are deleted
     * first (S-05: before, every shared route stayed in the cache); a younger file may still be
     * read by the app it was shared to.
     */
    private fun exportDir(context: Context) = File(context.cacheDir, "exports").apply {
        mkdirs()
        val cutoff = System.currentTimeMillis() - EXPORT_MAX_AGE_MILLIS
        listFiles()?.filter { it.isFile && it.lastModified() < cutoff }?.forEach { it.delete() }
    }

    private const val EXPORT_MAX_AGE_MILLIS = 24 * 3_600_000L

    /** Writes the run as GPX and opens the share sheet; a failure (full disk, say) is shown, not thrown. */
    suspend fun shareRunAsGpx(context: Context, repository: RunRepository, runId: Long) = reportingFailure(context) {
        val file = withContext(Dispatchers.IO) {
            val run = repository.getRun(runId) ?: return@withContext null
            val points = repository.points(runId)
            val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmm").format(Instant.ofEpochMilli(run.startedAt).atZone(ZoneId.systemDefault()))
            // The run's id too: two runs can start in the same minute (S-05).
            File(exportDir(context), "run-$stamp-$runId.gpx").also { f ->
                f.bufferedWriter().use { GpxWriter.write(it, run.title ?: "Run $stamp", points) }
            }
        } ?: return@reportingFailure
        share(context, file, "application/gpx+xml")
    }

    /** Writes RunSummaryV1 (summaries, splits, effort, quality; no coordinates) and shares it. */
    suspend fun shareSummaryJson(context: Context, repository: RunRepository, runs: List<RunEntity>, medicalClearanceAtMillis: Long?) = reportingFailure(context) {
        val file = withContext(Dispatchers.IO) {
            val data = CoachData.summary(repository, runs, medicalClearanceAtMillis)
            File(exportDir(context), "footlark-summary-v1.json").also { it.writeText(data.toJson()) }
        }
        share(context, file, "application/json")
    }

    /** Runs [block] on the caller's (main) thread; an error becomes a toast instead of crashing the app. */
    private suspend fun reportingFailure(context: Context, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Sharing failed", e)
            Toast.makeText(context, context.getString(R.string.share_failed, e.message ?: e.javaClass.simpleName), Toast.LENGTH_LONG).show()
        }
    }

    private fun share(context: Context, file: File, mime: String) {
        val uri = FileProvider.getUriForFile(context, authority(context), file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(mime)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    sealed interface ImportResult {
        data class Imported(val runId: Long, val points: Int) : ImportResult
        data object NoTimes : ImportResult
        data object Empty : ImportResult
        data class Failed(val reason: String) : ImportResult
    }

    /** Reads a GPX chosen by the user (Storage Access Framework) and stores it as a finished run. */
    suspend fun importGpx(context: Context, repository: RunRepository, uri: Uri): ImportResult = withContext(Dispatchers.IO) {
        try {
            val gpxPoints = context.contentResolver.openInputStream(uri)?.use { GpxReader.readTrackPoints(it) }
                ?: return@withContext ImportResult.Failed("could not open the file")
            if (gpxPoints.isEmpty()) return@withContext ImportResult.Empty
            val track = GpxReader.toTrackPoints(gpxPoints) ?: return@withContext ImportResult.NoTimes
            val id = repository.importRun(displayName(context, uri)?.substringBeforeLast('.'), track)
            ImportResult.Imported(id, track.size)
        } catch (e: Exception) { // malformed XML, unreadable file, too large, or a DTD (GpxRejectedException)
            // The parser may wrap the stream's exception; show the rejection's own message then.
            val shown = generateSequence<Throwable>(e) { it.cause }.firstOrNull { it is GpxRejectedException } ?: e
            ImportResult.Failed(shown.message ?: shown.javaClass.simpleName)
        }
    }

    private fun displayName(context: Context, uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
}
