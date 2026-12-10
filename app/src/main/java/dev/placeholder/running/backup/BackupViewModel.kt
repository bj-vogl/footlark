package dev.placeholder.running.backup

import android.content.ContentResolver
import android.content.res.Resources
import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.placeholder.running.R
import dev.placeholder.running.data.backup.RunBackup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Where a backup is written to and read from; a fake in tests. */
interface BackupFiles {
    fun openForWriting(uri: Uri): OutputStream

    fun openForReading(uri: Uri): InputStream

    /** Removes a backup that could not be written completely; may fail (it is only tidying up). */
    fun delete(uri: Uri)
}

/** The files the user picks in the system's file picker. */
class PickedFiles(private val resolver: ContentResolver) : BackupFiles {
    // "wt": truncate, so overwriting an older, larger backup leaves no old bytes at the end.
    override fun openForWriting(uri: Uri) = resolver.openOutputStream(uri, "wt") ?: throw IOException("cannot write the file")

    override fun openForReading(uri: Uri) = resolver.openInputStream(uri) ?: throw IOException("cannot open the file")

    override fun delete(uri: Uri) {
        if (uri.scheme == ContentResolver.SCHEME_FILE) File(uri.path!!).delete() else DocumentsContract.deleteDocument(resolver, uri)
    }
}

/**
 * Backup and restore for the "Your data" section (R-01). The work runs in this ViewModel, so it
 * survives the screen rotating; before, it ran in the screen's scope and rotating cancelled it.
 * Every way it can end gives a [message]: an error from the database too, not only a damaged
 * file. A backup that was not written completely is deleted, so no cut-short file is left.
 */
class BackupViewModel(
    private val backup: RunBackup,
    private val files: BackupFiles,
    private val resources: Resources,
    private val now: () -> Long,
    private val appVersion: String,
) : ViewModel() {
    data class Progress(val saving: Boolean, val done: Int, val total: Int)

    private val _progress = MutableStateFlow<Progress?>(null)
    val progress: StateFlow<Progress?> = _progress.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    fun dismissMessage() {
        _message.value = null
    }

    fun save(uri: Uri) = work(saving = true, onFailure = { runCatching { files.delete(uri) } }) { onProgress ->
        val result = backup.export(files.openForWriting(uri), now(), appVersion, onProgress)
        resources.getQuantityString(R.plurals.backup_saved, result.runs, result.runs)
    }

    fun restore(uri: Uri) = work(saving = false) { onProgress ->
        val result = backup.restore(files.openForReading(uri), onProgress)
        val added = resources.getQuantityString(R.plurals.backup_restored, result.added, result.added)
        if (result.alreadyThere == 0) added else added + " " + resources.getQuantityString(R.plurals.backup_already_there, result.alreadyThere, result.alreadyThere)
    }

    private fun work(saving: Boolean, onFailure: suspend () -> Unit = {}, block: suspend ((Int, Int) -> Unit) -> String) {
        if (_progress.value != null) return // one at a time
        _progress.value = Progress(saving, 0, 0)
        viewModelScope.launch {
            try {
                _message.value = block { done, total -> _progress.value = Progress(saving, done, total) }
            } catch (e: Exception) {
                withContext(NonCancellable + Dispatchers.IO) { onFailure() }
                // Cancelled for real only when the ViewModel is cleared (the app was closed): no one is
                // left to tell. A CancellationException from elsewhere (Room cancels its own scope when
                // the database closes) is an error like any other.
                if (e is CancellationException) ensureActive()
                _message.value = resources.getString(if (saving) R.string.backup_save_failed else R.string.backup_restore_failed, e.message ?: e.javaClass.simpleName)
            } finally {
                _progress.value = null
            }
        }
    }
}
