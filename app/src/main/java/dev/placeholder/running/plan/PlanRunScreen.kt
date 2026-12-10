package dev.placeholder.running.plan

import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import dev.placeholder.running.exploration.ExplorationUi
import dev.placeholder.running.exploration.missionText
import kotlin.math.roundToInt
import dev.placeholder.running.core.gamification.GoalType
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.placeholder.running.R
import dev.placeholder.running.core.Format
import dev.placeholder.running.core.coach.SafetyGuard
import dev.placeholder.running.core.signals.Cue
import dev.placeholder.running.core.signals.IntervalOptions
import dev.placeholder.running.core.signals.IntervalPlan
import dev.placeholder.running.ui.BackTopBar
import java.util.Locale

/** Built-in walk-run plans (beginner-friendly; the last own plan is remembered too). */
private val PRESETS = listOf(
    IntervalPlan(walkSec = 90, runSec = 60, rounds = 8),
    IntervalPlan(walkSec = 60, runSec = 60, rounds = 8),
    IntervalPlan(walkSec = 60, runSec = 120, rounds = 6),
    IntervalPlan(walkSec = 60, runSec = 240, rounds = 5),
)

/**
 * "Plan my run": today's budget, "Just run"
 * or walk-run intervals, sound preview, weekly status. Starting locks the plan; nothing needs the
 * screen during the run.
 */
@Composable
fun PlanRunScreen(
    viewModel: PlanRunViewModel,
    onBack: () -> Unit,
    onStart: (IntervalOptions?, Boolean) -> Unit,
    onPreview: (Cue) -> Unit,
    /** This week's contract; null when exploration is off. */
    exploration: ExplorationUi? = null,
) {
    LaunchedEffect(Unit) { viewModel.refresh() }
    val facts by viewModel.facts.collectAsStateWithLifecycle()
    val last = viewModel.lastIntervals
    var intervals by rememberSaveable { mutableStateOf(false) }
    var walkSec by rememberSaveable { mutableStateOf(last.plan.walkSec) }
    var runSec by rememberSaveable { mutableStateOf(last.plan.runSec) }
    var rounds by rememberSaveable { mutableStateOf(last.plan.rounds) }
    var coolDown by rememberSaveable { mutableStateOf(last.plan.coolDownSec > 0) }
    var hold by rememberSaveable { mutableStateOf(last.holdWhileStopped) }
    var playContract by rememberSaveable { mutableStateOf(true) }
    val symptoms = facts?.symptoms == true
    // Only with a kept, open mission and a budget today; never while symptoms are open (§5.6).
    val contractMission = exploration?.takeIf { it.canPlay && !symptoms && facts?.budget?.maxKm != 0.0 }?.contract?.chosen
    val plan = IntervalPlan(walkSec, runSec, rounds, if (coolDown) COOL_DOWN_SEC else 0)

    Scaffold(
        topBar = { BackTopBar(stringResource(R.string.plan_title), onBack) },
        bottomBar = {
            Button(
                onClick = {
                    val options = if (intervals && !symptoms) IntervalOptions(plan, hold) else null
                    options?.let(viewModel::remember)
                    onStart(options, contractMission != null && playContract)
                },
                shape = RoundedCornerShape(50),
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp).height(64.dp).testTag("plan_start"),
            ) {
                Text(stringResource(R.string.run_start), style = MaterialTheme.typography.titleLarge)
            }
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            facts?.let { BudgetCard(it) }

            contractMission?.let { m ->
                SwitchRow(
                    stringResource(R.string.contract_play) + ": " + missionText(m, null),
                    playContract,
                    stringResource(R.string.contract_play_hint),
                ) { playContract = it }
            }

            if (!symptoms) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(!intervals, { intervals = false }, SegmentedButtonDefaults.itemShape(0, 2)) {
                        Text(stringResource(R.string.plan_just_run))
                    }
                    SegmentedButton(intervals, { intervals = true }, SegmentedButtonDefaults.itemShape(1, 2), Modifier.testTag("mode_intervals")) {
                        Text(stringResource(R.string.plan_intervals))
                    }
                }
            }

            if (intervals && !symptoms) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    PRESETS.forEach { p ->
                        FilterChip(
                            selected = p.walkSec == walkSec && p.runSec == runSec && p.rounds == rounds,
                            onClick = { walkSec = p.walkSec; runSec = p.runSec; rounds = p.rounds },
                            label = { Text("${minutes(p.walkSec)}/${minutes(p.runSec)}×${p.rounds}") },
                        )
                    }
                }
                Stepper(stringResource(R.string.plan_walk), minutesLabel(walkSec), { walkSec = (walkSec - STEP_SEC).coerceAtLeast(STEP_SEC) }, { walkSec = (walkSec + STEP_SEC).coerceAtMost(MAX_PHASE_SEC) })
                Stepper(stringResource(R.string.plan_run), minutesLabel(runSec), { runSec = (runSec - STEP_SEC).coerceAtLeast(STEP_SEC) }, { runSec = (runSec + STEP_SEC).coerceAtMost(MAX_PHASE_SEC) })
                Stepper(stringResource(R.string.plan_rounds), rounds.toString(), { rounds = (rounds - 1).coerceAtLeast(1) }, { rounds = (rounds + 1).coerceAtMost(MAX_ROUNDS) }, Modifier.testTag("rounds"))
                PlanCheck(plan, facts, onUseRounds = { rounds = it })
                SwitchRow(stringResource(R.string.plan_cool_down), coolDown) { coolDown = it }
                SwitchRow(stringResource(R.string.plan_hold_while_stopped), hold, stringResource(R.string.plan_hold_while_stopped_hint)) { hold = it }

                Text(stringResource(R.string.plan_sounds), style = MaterialTheme.typography.titleMedium)
                val preview = buildList {
                    add(Cue.INTERVAL_WALK to R.string.cue_interval_walk)
                    add(Cue.INTERVAL_RUN to R.string.cue_interval_run)
                    add(Cue.COMPLETED to R.string.cue_intervals_done)
                }
                preview.forEach { (cue, label) -> PreviewRow(stringResource(label), onPlay = { onPreview(cue) }) }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/**
 * "Today" and "This week" as two tiles like the statistics screen (the old card
 * was mostly empty). With symptoms, only the stop message.
 */
@Composable
private fun BudgetCard(f: PlanFacts) {
    if (f.symptoms) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer), modifier = Modifier.fillMaxWidth()) {
            Text(SafetyGuard.STOP_MESSAGE, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp))
        }
        return
    }
    val max = f.budget.maxKm
    val km = stringResource(R.string.unit_km)
    val (value, unit, hint) = when {
        max == null -> Triple(stringResource(R.string.plan_budget_open), null, stringResource(R.string.plan_budget_unknown))
        f.budget.reason == "restDay" -> Triple(stringResource(R.string.plan_budget_rest_short), null, stringResource(R.string.plan_budget_rest))
        max <= 0.0 -> Triple(stringResource(R.string.plan_budget_max, "0"), km, stringResource(R.string.plan_budget_week_done))
        else -> Triple(stringResource(R.string.plan_budget_max, Format.distanceKm(max * 1000)), km, stringResource(R.string.plan_budget_hint_km))
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.height(IntrinsicSize.Min)) {
            Tile(stringResource(R.string.plan_budget_title), value, unit, highlight = true, modifier = Modifier.weight(1f).fillMaxHeight())
            val goalWeek = f.goalWeek
            val goal = goalWeek?.goal
            when {
                // Weekly goal status: "2 / 3 runs" or "7.5 / 10 km".
                goalWeek != null && goal != null && goal.type == GoalType.RUNS -> Tile(
                    stringResource(R.string.plan_week_goal_title),
                    "${goalWeek.runs} / ${goal.target.roundToInt()}",
                    pluralStringResource(R.plurals.plan_week_runs, goal.target.roundToInt()),
                    modifier = Modifier.weight(1f).fillMaxHeight().testTag("plan_goal"),
                )
                goalWeek != null && goal != null -> Tile(
                    stringResource(R.string.plan_week_goal_title),
                    "${"%.1f".format(Locale.ENGLISH, goalWeek.km)} / ${if (goal.target % 1.0 == 0.0) goal.target.toInt() else goal.target}",
                    km,
                    modifier = Modifier.weight(1f).fillMaxHeight().testTag("plan_goal"),
                )
                else -> Tile(
                    stringResource(R.string.plan_week_title),
                    f.runsThisWeek.toString(),
                    pluralStringResource(R.plurals.plan_week_runs, f.runsThisWeek),
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
        }
        Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Tile(label: String, value: String, unit: String?, modifier: Modifier = Modifier, highlight: Boolean = false) {
    val colors = if (highlight) {
        CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    } else {
        CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    }
    Card(colors = colors, modifier = modifier) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            ValueWithUnit(value, unit)
        }
    }
}

/**
 * Duration and estimated distance in their own box, apart from the settings;
 * suggests fewer rounds when the plan is over today's budget.
 */
@Composable
private fun PlanCheck(plan: IntervalPlan, facts: PlanFacts?, onUseRounds: (Int) -> Unit) {
    val pace = facts?.paceSecPerKm ?: DEFAULT_PACE_SEC_PER_KM
    val km = plan.estimatedKm(pace)
    val max = facts?.budget?.maxKm
    val over = max != null && km > max
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (over) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer,
        ),
        modifier = Modifier.fillMaxWidth().testTag("plan_check"),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.plan_duration), style = MaterialTheme.typography.labelLarge)
                    // "16:00 min"; from an hour on "1:05:00" speaks for itself.
                    ValueWithUnit(Format.duration(plan.totalSec * 1000L), stringResource(R.string.unit_min).takeIf { plan.totalSec < 3600 })
                }
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.plan_distance), style = MaterialTheme.typography.labelLarge)
                    ValueWithUnit("≈ " + Format.distanceKm(km * 1000), stringResource(R.string.unit_km))
                }
            }
            if (over) {
                val fits = plan.roundsWithin(max, pace)
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.plan_over_budget), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    if (fits < plan.rounds) {
                        TextButton(onClick = { onUseRounds(fits) }) { Text(pluralStringResource(R.plurals.plan_use_rounds, fits, fits)) }
                    }
                }
            }
        }
    }
}

/** Big number, small unit, on one line (no wrapping on narrow screens or wide fonts). */
@Composable
private fun ValueWithUnit(value: String, unit: String?) {
    Row(verticalAlignment = Alignment.Bottom) {
        Text(value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
        if (unit != null) {
            Text(
                " $unit",
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(bottom = 3.dp),
            )
        }
    }
}

@Composable
internal fun Stepper(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        OutlinedButton(onClick = onMinus) { Text("−", style = MaterialTheme.typography.titleLarge) }
        Text(value, Modifier.width(88.dp), style = MaterialTheme.typography.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        OutlinedButton(onClick = onPlus) { Text("+", style = MaterialTheme.typography.titleLarge) }
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, hint: String? = null, onChange: (Boolean) -> Unit) {
    // The whole row toggles (label and hint too), one touch target for TalkBack (found in the emulator, 2026-11-25).
    Row(
        Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
fun PreviewRow(meaning: String, onPlay: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(meaning, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = onPlay) { Text(stringResource(R.string.play)) }
    }
}

/** "1", "1.5" (minutes). */
private fun minutes(sec: Int): String = if (sec % 60 == 0) "${sec / 60}" else String.format(Locale.ENGLISH, "%.1f", sec / 60.0)

@Composable
private fun minutesLabel(sec: Int) = stringResource(R.string.plan_minutes, minutes(sec))

private const val STEP_SEC = 30
private const val MAX_PHASE_SEC = 30 * 60
private const val MAX_ROUNDS = 30
private const val COOL_DOWN_SEC = 5 * 60

/** For the estimate without recent runs: 7:30 min/km, a slow beginner pace. */
private const val DEFAULT_PACE_SEC_PER_KM = 450.0
