package dev.placeholder.running.backup

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.placeholder.running.BuildConfig
import dev.placeholder.running.R
import dev.placeholder.running.data.backup.RunBackup
import java.time.LocalDate

/**
 * "Your data" in Settings: back up all runs to one file and restore it, e.g. on a
 * new phone. Android's own backup is off, so this is the only way runs move (besides GPX per run).
 * The file goes where the user chooses (system file picker): no storage permission. The work runs
 * in [BackupViewModel], so rotating the screen does not stop it.
 */
@Composable
fun BackupSection(backup: RunBackup) {
    val context = LocalContext.current
    val viewModel: BackupViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val app = context.applicationContext
                BackupViewModel(backup, PickedFiles(app.contentResolver), app.resources, System::currentTimeMillis, BuildConfig.VERSION_NAME)
            }
        },
    )
    val progress by viewModel.progress.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(RunBackup.MIME)) { uri ->
        uri?.let(viewModel::save)
    }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::restore)
    }

    Row(stringResource(R.string.backup_save), stringResource(R.string.backup_save_hint), "backup_save") {
        saveLauncher.launch(RunBackup.fileName(LocalDate.now()))
    }
    Row(stringResource(R.string.backup_restore), stringResource(R.string.backup_restore_hint), "backup_restore") {
        // Any type: file managers label .json.gz differently (gzip, x-gzip, octet-stream); the content decides.
        restoreLauncher.launch(arrayOf("*/*"))
    }

    progress?.let { p ->
        AlertDialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
            title = { Text(stringResource(if (p.saving) R.string.backup_saving else R.string.backup_restoring)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (p.total > 0) {
                        LinearProgressIndicator(progress = { p.done / p.total.toFloat() }, modifier = Modifier.fillMaxWidth())
                        Text(androidx.compose.ui.res.pluralStringResource(R.plurals.backup_progress, p.total, p.done, p.total))
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
            },
            confirmButton = {},
            modifier = Modifier.testTag("backup_progress"),
        )
    }
    message?.let { m ->
        AlertDialog(
            onDismissRequest = viewModel::dismissMessage,
            text = { Text(m) },
            confirmButton = { TextButton(onClick = viewModel::dismissMessage) { Text(stringResource(android.R.string.ok)) } },
            modifier = Modifier.testTag("backup_message"),
        )
    }
}

@Composable
private fun Row(title: String, hint: String, tag: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp).testTag(tag)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
