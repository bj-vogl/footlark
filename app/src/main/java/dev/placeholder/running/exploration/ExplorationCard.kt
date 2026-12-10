package dev.placeholder.running.exploration

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.placeholder.running.R
import dev.placeholder.running.core.exploration.Mission
import dev.placeholder.running.plan.Stepper
import java.util.Locale

/** One line describing a mission, e.g. "Reach 3 unclaimed squares (about 4.2 km)". */
@Composable
fun missionText(m: Mission, km: Double?): String = when (m) {
    is Mission.ReachSquares -> pluralStringResource(R.plurals.mission_reach, m.squares.size, m.squares.size) +
        (km?.let { " " + stringResource(R.string.mission_about_km, "%.1f".format(Locale.ENGLISH, it)) } ?: "")
    is Mission.NewSquares -> pluralStringResource(R.plurals.mission_new, m.count, m.count)
}

/** Squares, monthly goal and this week's contract on the statistics screen. */
@Composable
fun ExplorationCard(ui: ExplorationUi, onKeep: (Int) -> Unit, onRedraw: () -> Unit, onSetGoal: (Int) -> Unit) {
    var editingGoal by rememberSaveable { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("exploration")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth()) {
                Count(ui.stats.total, stringResource(R.string.exploration_total), Modifier.weight(1f))
                Count(ui.stats.thisMonth, stringResource(R.string.exploration_month), Modifier.weight(1f))
                Count(ui.stats.largestCluster, stringResource(R.string.exploration_cluster), Modifier.weight(1f))
            }
            val goal = ui.monthGoal
            if (goal != null) {
                Text(stringResource(R.string.exploration_goal_progress, ui.monthNew, goal), style = MaterialTheme.typography.bodyLarge)
                LinearProgressIndicator(progress = { (ui.monthNew.toFloat() / goal).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            }
            TextButton(onClick = { editingGoal = true }, modifier = Modifier.align(Alignment.End).testTag("exploration_goal")) {
                Text(stringResource(if (goal == null) R.string.exploration_goal_set else R.string.goal_change))
            }

            ui.contract?.let { c ->
                HorizontalDivider()
                Text(stringResource(R.string.contract_title), style = MaterialTheme.typography.titleSmall)
                val chosen = c.chosen
                if (chosen != null) {
                    Text(missionText(chosen, ui.offerKm.getOrNull(c.offers.indexOf(chosen))), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        stringResource(if (ui.contractDone) R.string.contract_done else R.string.contract_open),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (ui.contractDone) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(stringResource(R.string.contract_pick), style = MaterialTheme.typography.bodySmall)
                    c.offers.forEachIndexed { i, m ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("contract_offer")) {
                            Text(missionText(m, ui.offerKm.getOrNull(i)), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = { onKeep(i) }) { Text(stringResource(R.string.contract_keep)) }
                        }
                    }
                }
                if (!ui.contractDone && c.canRedraw) {
                    TextButton(onClick = onRedraw, modifier = Modifier.align(Alignment.End)) { Text(stringResource(R.string.contract_redraw)) }
                }
            }
        }
    }
    if (editingGoal) {
        var target by rememberSaveable { mutableIntStateOf(ui.monthGoal ?: 10) }
        AlertDialog(
            onDismissRequest = { editingGoal = false },
            title = { Text(stringResource(R.string.exploration_goal_title)) },
            text = {
                Stepper(stringResource(R.string.exploration_goal_label), "$target", { target = (target - 1).coerceAtLeast(1) }, { target = (target + 1).coerceAtMost(500) })
            },
            confirmButton = { TextButton(onClick = { editingGoal = false; onSetGoal(target) }) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton(onClick = { editingGoal = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun Count(value: Int, label: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("$value", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
