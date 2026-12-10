package dev.placeholder.running.stats

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.placeholder.running.R
import dev.placeholder.running.core.Format
import dev.placeholder.running.core.gamification.Badge
import dev.placeholder.running.core.gamification.CapReason
import dev.placeholder.running.core.gamification.CappedGoal
import dev.placeholder.running.core.gamification.GoalType
import dev.placeholder.running.core.gamification.WeeklyGoal
import dev.placeholder.running.core.gamification.WeeklyGoals
import dev.placeholder.running.data.Award
import dev.placeholder.running.gamification.BadgeMedal
import dev.placeholder.running.gamification.howTo
import dev.placeholder.running.gamification.title
import dev.placeholder.running.plan.Stepper
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val dateFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

/** "2 of 3 runs" / "7.5 of 10 km". */
@Composable
private fun progressText(goal: WeeklyGoal, runs: Int, km: Double): String = when (goal.type) {
    GoalType.RUNS -> pluralStringResource(R.plurals.goal_runs_progress, goal.target.roundToInt(), runs, goal.target.roundToInt())
    GoalType.KM -> stringResource(R.string.goal_km_progress, "%.1f".format(Locale.ENGLISH, km), formatKm(goal.target))
}

private fun formatKm(km: Double) = if (km % 1.0 == 0.0) "${km.toInt()}" else "%.1f".format(Locale.ENGLISH, km)

/** Weekly goal and streak. Streaks count weeks; rest days never break anything. */
@Composable
fun GoalCard(goal: GoalUi, onSetGoal: (GoalType, CappedGoal) -> Unit, onPause: (Int) -> Unit, onEndPause: () -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var pausing by rememberSaveable { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("goal_card")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val g = goal.goal
            val streak = goal.streak
            if (g == null || streak == null) {
                Text(stringResource(R.string.goal_none), style = MaterialTheme.typography.bodyMedium)
            } else {
                val week = streak.thisWeek
                Text(progressText(g, week.runs, week.km), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                val fraction = when (g.type) {
                    GoalType.RUNS -> week.runs / g.target
                    GoalType.KM -> week.km / g.target
                }.coerceIn(0.0, 1.0).toFloat()
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                Text(
                    when {
                        streak.pausedNow -> stringResource(R.string.goal_paused)
                        else -> pluralStringResource(R.plurals.goal_streak, streak.weeks, streak.weeks)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (!goal.canSetGoal) Text(stringResource(R.string.goal_symptoms), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (g != null) {
                    if (streak?.pausedNow == true) {
                        TextButton(onClick = onEndPause) { Text(stringResource(R.string.goal_end_pause)) }
                    } else {
                        TextButton(onClick = { pausing = true }, modifier = Modifier.testTag("goal_pause")) { Text(stringResource(R.string.goal_pause)) }
                    }
                }
                TextButton(onClick = { editing = true }, enabled = goal.canSetGoal, modifier = Modifier.testTag("goal_set")) {
                    Text(stringResource(if (g == null) R.string.goal_set else R.string.goal_change))
                }
            }
        }
    }
    if (editing) GoalDialog(goal, onDismiss = { editing = false }, onSave = { type, capped -> editing = false; onSetGoal(type, capped) })
    if (pausing) PauseDialog(onDismiss = { pausing = false }, onPause = { weeks -> pausing = false; onPause(weeks) })
}

@Composable
private fun GoalDialog(goal: GoalUi, onDismiss: () -> Unit, onSave: (GoalType, CappedGoal) -> Unit) {
    val current = goal.goal
    var type by rememberSaveable { mutableStateOf(current?.type ?: GoalType.RUNS) }
    var runs by rememberSaveable { mutableStateOf(if (current?.type == GoalType.RUNS) current.target.roundToInt() else 2) }
    var km by rememberSaveable { mutableStateOf(if (current?.type == GoalType.KM) current.target else 10.0) }
    val target = if (type == GoalType.RUNS) runs.toDouble() else km
    val capped = goal.facts?.let { WeeklyGoals.cap(type, target, it) } ?: CappedGoal(target, null)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.goal_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    GoalType.entries.forEachIndexed { i, t ->
                        SegmentedButton(type == t, { type = t }, SegmentedButtonDefaults.itemShape(i, 2)) {
                            Text(stringResource(if (t == GoalType.RUNS) R.string.goal_type_runs else R.string.goal_type_km))
                        }
                    }
                }
                if (type == GoalType.RUNS) {
                    Stepper(stringResource(R.string.goal_runs_per_week), "$runs", { runs = (runs - 1).coerceAtLeast(1) }, { runs = (runs + 1).coerceAtMost(7) })
                } else {
                    Stepper(stringResource(R.string.goal_km_per_week), "${formatKm(km)} km", { km = (km - 1.0).coerceAtLeast(1.0) }, { km = (km + 1.0).coerceAtMost(200.0) })
                }
                capped.reason?.let { reason ->
                    // A goal above the safe weekly cap is lowered to the cap, with a one-line explanation.
                    val value = if (type == GoalType.RUNS) "${capped.target.roundToInt()}" else "${formatKm(capped.target)} km"
                    Text(
                        stringResource(
                            when (reason) {
                                CapReason.WEEKLY_GROWTH -> R.string.goal_capped_growth
                                CapReason.COMEBACK -> R.string.goal_capped_comeback
                                CapReason.REST_DAYS -> R.string.goal_capped_rest
                            },
                            value,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.testTag("goal_capped"),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(type, capped) }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun PauseDialog(onDismiss: () -> Unit, onPause: (Int) -> Unit) {
    var weeks by rememberSaveable { mutableStateOf(1) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.goal_pause_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.goal_pause_text), style = MaterialTheme.typography.bodyMedium)
                Stepper(
                    stringResource(R.string.goal_pause_weeks),
                    pluralStringResource(R.plurals.weeks, weeks, weeks),
                    { weeks = (weeks - 1).coerceAtLeast(WeeklyGoals.MIN_PAUSE_WEEKS) },
                    { weeks = (weeks + 1).coerceAtMost(WeeklyGoals.MAX_PAUSE_WEEKS) },
                )
            }
        },
        confirmButton = { TextButton(onClick = { onPause(weeks) }) { Text(stringResource(R.string.goal_pause)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** All badges: earned ones in colour with the date, the others as outlines with how to earn them. */
@Composable
fun BadgesSection(awards: List<Award>) {
    val byBadge = awards.associateBy { it.badge }
    var shown by remember { mutableStateOf<Badge?>(null) }
    Column(Modifier.padding(horizontal = 16.dp).testTag("badges"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Earned first, then the rest in their fixed order.
        val ordered = Badge.entries.sortedBy { if (it in byBadge) 0 else 1 }
        ordered.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { badge ->
                    val name = stringResource(badge.title)
                    Column(
                        Modifier.weight(1f).clickable { shown = badge }.padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        BadgeMedal(badge, earned = badge in byBadge, description = name)
                        Text(name, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, maxLines = 2, modifier = Modifier.padding(top = 4.dp))
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
    shown?.let { badge ->
        val award = byBadge[badge]
        AlertDialog(
            onDismissRequest = { shown = null },
            icon = { BadgeMedal(badge, earned = award != null, description = stringResource(badge.title)) },
            title = { Text(stringResource(badge.title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(badge.howTo))
                    award?.let {
                        val date = Instant.ofEpochMilli(it.awardedAtMillis).atZone(ZoneId.systemDefault()).format(dateFormat)
                        Text(stringResource(R.string.badge_earned_on, date), style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { shown = null }) { Text(stringResource(R.string.ok)) } },
        )
    }
}

/**
 * The coach's tips: each with "Why?" (the facts it used) and "Dismiss";
 * the disclaimer shows first, once.
 */
@Composable
fun InsightsCard(insights: List<InsightUi>, showDisclaimer: Boolean, onDismiss: (String) -> Unit, onAcknowledge: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("insights"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (showDisclaimer) {
                Text(stringResource(R.string.coach_disclaimer), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("coach_disclaimer"))
                TextButton(onClick = onAcknowledge, modifier = Modifier.align(Alignment.End)) { Text(stringResource(R.string.ok)) }
                return@Column
            }
            if (insights.isEmpty()) Text(stringResource(R.string.insights_none), style = MaterialTheme.typography.bodyMedium)
            insights.forEach { insight -> InsightRow(insight, onDismiss) }
        }
    }
}

@Composable
private fun InsightRow(insight: InsightUi, onDismiss: (String) -> Unit) {
    var why by rememberSaveable(insight.text) { mutableStateOf(false) }
    Column(Modifier.testTag("insight")) {
        Text(insight.text, style = MaterialTheme.typography.bodyLarge)
        if (why) {
            Column(Modifier.padding(top = 4.dp, start = 8.dp)) {
                insight.why.forEach { (name, value) ->
                    Text(
                        stringResource(factLabel(name)) + (value?.let { ": " + formatFact(name, it) } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { why = !why }) { Text(stringResource(if (why) R.string.insight_hide_why else R.string.insight_why)) }
            Spacer(Modifier.width(4.dp))
            TextButton(onClick = { onDismiss(insight.text) }) { Text(stringResource(R.string.insight_dismiss)) }
        }
    }
}

/** Human names for the coach's fact names (CoachDecision.reasons). */
private fun factLabel(name: String): Int = when (name) {
    "avgWeeklyKm" -> R.string.fact_avg_weekly_km
    "growthCap" -> R.string.fact_growth_cap
    "validRunsLast4Weeks" -> R.string.fact_valid_runs
    "hardRunsInARow" -> R.string.fact_hard_runs
    "runDaysLast7" -> R.string.fact_run_days
    "daysSinceLastRun" -> R.string.fact_days_since
    "avgWeeklyKmBeforeBreak" -> R.string.fact_avg_before_break
    "symptomReported" -> R.string.fact_symptom
    else -> R.string.fact_other
}

private fun formatFact(name: String, value: Double): String = when (name) {
    "avgWeeklyKm", "avgWeeklyKmBeforeBreak" -> "${Format.distanceKm(value * 1000)} km"
    else -> if (value % 1.0 == 0.0) "${value.toInt()}" else "%.1f".format(Locale.ENGLISH, value)
}
