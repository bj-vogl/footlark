package dev.placeholder.running.coach

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import dev.placeholder.running.R
import dev.placeholder.running.core.coach.Feeling
import dev.placeholder.running.core.coach.SafetyGuard

/**
 * "How hard was it?" (1–10) and "How do you feel?" after a run (effort feeds the training load; a reported symptom pauses coaching).
 * Both are optional; Skip never blocks anything (the run is already saved).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EffortDialog(
    initialEffort: Int?,
    initialFeeling: Feeling?,
    onSave: (Int?, Feeling?) -> Unit,
    onSkip: () -> Unit,
) {
    var effort by rememberSaveable { mutableStateOf(initialEffort) }
    var feeling by rememberSaveable { mutableStateOf(initialFeeling) }
    AlertDialog(
        onDismissRequest = onSkip,
        modifier = Modifier.testTag("effort_dialog"),
        title = { Text(stringResource(R.string.effort_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp())) {
                Text(stringResource(R.string.effort_scale_hint), style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp()), modifier = Modifier.fillMaxWidth()) {
                    for (v in 1..10) {
                        FilterChip(selected = effort == v, onClick = { effort = if (effort == v) null else v }, label = { Text("$v") })
                    }
                }
                Text(stringResource(R.string.feeling_title), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp()), modifier = Modifier.fillMaxWidth()) {
                    for (f in Feeling.entries) {
                        FilterChip(selected = feeling == f, onClick = { feeling = if (feeling == f) null else f }, label = { Text(stringResource(feelingLabel(f))) })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(effort, feeling) }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onSkip) { Text(stringResource(R.string.effort_skip)) } },
    )
}

private fun Int.dp() = androidx.compose.ui.unit.Dp(this.toFloat())

fun feelingLabel(f: Feeling): Int = when (f) {
    Feeling.GOOD -> R.string.feeling_good
    Feeling.TIRED -> R.string.feeling_tired
    Feeling.SORE -> R.string.feeling_sore
    Feeling.PAIN -> R.string.feeling_pain
    Feeling.UNWELL -> R.string.feeling_unwell
}

/** Shown right after the user reports a symptom: stop training and see a doctor first. */
@Composable
fun StopTrainingDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("stop_training_dialog"),
        title = { Text(stringResource(R.string.stop_training_title)) },
        text = { Text(SafetyGuard.STOP_MESSAGE) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.understood)) } },
    )
}
