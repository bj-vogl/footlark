package dev.placeholder.running.stats

import androidx.compose.foundation.Canvas
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.placeholder.running.R
import dev.placeholder.running.core.Format
import dev.placeholder.running.core.stats.PeriodTotals
import dev.placeholder.running.core.stats.PersonalRecord
import dev.placeholder.running.core.stats.RecordType
import dev.placeholder.running.core.stats.Totals
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatsScreen(
    viewModel: StatsViewModel,
    listState: LazyListState,
    /** 0 = weeks, 1 = months; owned by the caller so it survives opening a run. */
    period: Int,
    onPeriodChange: (Int) -> Unit,
    onOpenRun: (Long) -> Unit,
    onExportJson: () -> Unit,
    /** Exploration, shown after the weekly goal; null when switched off. */
    explorationCard: (@Composable () -> Unit)? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val sections by viewModel.sections.collectAsStateWithLifecycle()
    var menuOpen by remember { mutableStateOf(false) }
    var choosingSections by rememberSaveable { mutableStateOf(false) }
    // Sections with something to show; the others are left out of the list and the dialog.
    val available = buildSet {
        add(StatsSection.OVERVIEW)
        add(StatsSection.TREND)
        if (state.goal != null) add(StatsSection.GOAL)
        if (state.insights != null) add(StatsSection.COACH)
        if (explorationCard != null) add(StatsSection.EXPLORATION)
        add(StatsSection.RECORDS)
        if (state.awards != null) add(StatsSection.BADGES)
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tab_stats)) },
                actions = {
                    val moreDescription = stringResource(R.string.stats_more)
                    IconButton(
                        onClick = { menuOpen = true },
                        modifier = Modifier.testTag("stats_menu").semantics { contentDescription = moreDescription },
                    ) { MoreIcon() }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.stats_sections)) },
                            onClick = { menuOpen = false; choosingSections = true },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.stats_export)) },
                            enabled = state.runs.isNotEmpty(),
                            onClick = { menuOpen = false; onExportJson() },
                        )
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).testTag("stats"),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Safety first (symptoms pause coaching): never in a section, so it can't be folded up or hidden.
            if (state.coachPaused) {
                item(key = "coach_paused") {
                    Card(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("coach_paused"),
                        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            Text(stringResource(R.string.coach_paused_title), style = MaterialTheme.typography.titleSmall)
                            Text(stringResource(R.string.coach_paused_text), style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = viewModel::confirmMedicalClearance, modifier = Modifier.align(Alignment.End)) {
                                Text(stringResource(R.string.coach_cleared))
                            }
                        }
                    }
                }
            }
            sections.shown(available).forEach { section ->
                item(key = section.key) {
                    val collapsed = sections.isCollapsed(section)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val awards = state.awards
                        val title = if (section == StatsSection.BADGES && awards != null) {
                            stringResource(R.string.badges_title, awards.map { it.badge }.toSet().size, dev.placeholder.running.core.gamification.Badge.entries.size)
                        } else {
                            stringResource(section.title)
                        }
                        SectionHeader(title, collapsed, onToggle = { viewModel.toggleSection(section) }, tag = section.key)
                        if (!collapsed) SectionContent(section, state, period, onPeriodChange, onOpenRun, viewModel, explorationCard)
                    }
                }
            }
            item { Text("") }
        }
    }
    if (choosingSections) {
        SectionsDialog(available, sections, onSetHidden = viewModel::setSectionHidden, onDismiss = { choosingSections = false })
    }
}

@Composable
private fun SectionContent(
    section: StatsSection,
    state: StatsState,
    period: Int,
    onPeriodChange: (Int) -> Unit,
    onOpenRun: (Long) -> Unit,
    viewModel: StatsViewModel,
    explorationCard: (@Composable () -> Unit)?,
) {
    when (section) {
        StatsSection.OVERVIEW -> Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TotalsTile(stringResource(R.string.stats_this_week), state.thisWeek, Modifier.weight(1f))
                TotalsTile(stringResource(R.string.stats_this_month), state.thisMonth, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TotalsTile(stringResource(R.string.stats_this_year), state.thisYear, Modifier.weight(1f))
                TotalsTile(stringResource(R.string.stats_all_time), state.allTime, Modifier.weight(1f))
            }
        }
        StatsSection.TREND -> Column(Modifier.padding(horizontal = 16.dp)) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf(R.string.stats_weeks, R.string.stats_months).forEachIndexed { i, label ->
                    SegmentedButton(
                        selected = period == i,
                        onClick = { onPeriodChange(i) },
                        shape = SegmentedButtonDefaults.itemShape(i, 2),
                    ) { Text(stringResource(label)) }
                }
            }
            val bars = if (period == 0) state.weekly else state.monthly
            DistanceBars(bars, weeks = period == 0, modifier = Modifier.padding(top = 12.dp))
        }
        StatsSection.GOAL -> state.goal?.let { goal ->
            GoalCard(goal, onSetGoal = viewModel::setGoal, onPause = viewModel::startPause, onEndPause = viewModel::endPause)
        }
        StatsSection.COACH -> state.insights?.let { insights ->
            InsightsCard(insights, state.showDisclaimer, onDismiss = viewModel::dismissInsight, onAcknowledge = viewModel::acknowledgeDisclaimer)
        }
        StatsSection.EXPLORATION -> explorationCard?.invoke()
        StatsSection.RECORDS -> Column {
            if (state.records.isEmpty()) {
                Text(stringResource(R.string.stats_no_records), modifier = Modifier.padding(horizontal = 16.dp))
            }
            state.records.forEach { record -> RecordRow(record, onClick = { onOpenRun(record.runId) }) }
        }
        StatsSection.BADGES -> state.awards?.let { BadgesSection(it) }
    }
}

/** "More options" (three dots), drawn in code like the other icons. */
@Composable
private fun MoreIcon() {
    val c = androidx.compose.material3.LocalContentColor.current
    Canvas(Modifier.size(24.dp)) {
        val s = size.minDimension
        for (y in listOf(0.25f, 0.5f, 0.75f)) drawCircle(c, s * 0.08f, Offset(s * 0.5f, s * y))
    }
}

/**
 * One period: the distance as the hero number, then runs and time, then the average pace.
 * All four tiles look the same: a coloured "This week" looked like a button.
 */
@Composable
private fun TotalsTile(label: String, totals: Totals, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Card(
        modifier = modifier.testTag("totals_tile"),
        colors = androidx.compose.material3.CardDefaults.cardColors(
            containerColor = colors.surfaceContainerHigh,
            contentColor = colors.onSurface,
        ),
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(Format.distanceKm(totals.distanceMeters), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(" km", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(bottom = 4.dp))
            }
            Text(
                "${pluralRuns(totals.runs)} · ${Format.totalDuration(totals.movingTimeMillis)}",
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
            )
            Text(
                stringResource(R.string.stats_avg_pace, Format.pace(totals.averagePaceSecPerKm)),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
            )
            // Steps only once some run has them; older runs and phones without the sensor show nothing.
            if (totals.steps > 0) {
                Text(
                    stringResource(R.string.stats_steps, "%,d".format(java.util.Locale.ENGLISH, totals.steps)),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun pluralRuns(n: Int) = androidx.compose.ui.res.pluralStringResource(R.plurals.stats_runs, n, n)

/**
 * Distance per week or month, newest on the right; the current period is emphasised. Y axis with
 * round steps and quiet grid lines; a date under every bar (month names where a month starts).
 * Tapping a bar shows its numbers in the line above; by default that line shows the current period.
 */
@Composable
private fun DistanceBars(periods: List<PeriodTotals>, weeks: Boolean, modifier: Modifier = Modifier) {
    if (periods.isEmpty()) return
    var selected by rememberSaveable(weeks) { mutableIntStateOf(periods.lastIndex) }
    val sel = periods[selected.coerceIn(0, periods.lastIndex)]
    val maxKm = periods.maxOf { it.totals.distanceMeters } / 1000
    val step = niceStep(maxKm)
    val top = (kotlin.math.ceil(maxKm / step).coerceAtLeast(1.0) * step)
    val colors = MaterialTheme.colorScheme
    val bar = colors.primary
    val barQuiet = colors.primary.copy(alpha = 0.45f)
    val grid = colors.outlineVariant
    val ink = colors.onSurfaceVariant
    val measurer = rememberTextMeasurer()
    val axisStyle = MaterialTheme.typography.labelSmall.copy(color = ink)
    val monthFmt = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)
    val periodName = if (weeks) {
        stringResource(R.string.stats_week_of, sel.start.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)))
    } else {
        sel.start.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH))
    }
    val description = periods.joinToString { "${it.start}: ${Format.distanceKm(it.totals.distanceMeters)} km" }

    Column(modifier) {
        Text(
            "$periodName · ${Format.distanceKm(sel.totals.distanceMeters)} km · ${pluralRuns(sel.totals.runs)}",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(bottom = 8.dp).testTag("bars_selection"),
        )
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(190.dp)
                .semantics { contentDescription = description }
                .testTag("distance_bars")
                .pointerInput(periods) {
                    detectTapGestures { pos ->
                        val axisW = 40.dp.toPx()
                        val slot = (size.width - axisW) / periods.size
                        selected = ((pos.x - axisW) / slot).toInt().coerceIn(0, periods.lastIndex)
                    }
                },
        ) {
            val axisW = 40.dp.toPx()
            val labelH = 30.dp.toPx()
            val plotH = size.height - labelH
            val plotW = size.width - axisW
            // Y axis: round steps, quiet lines, labels on the left.
            var v = 0.0
            while (v <= top + 1e-9) {
                val y = plotH - (v / top * plotH).toFloat()
                drawLine(grid, Offset(axisW, y), Offset(size.width, y), strokeWidth = 1f)
                // Whole km normally; decimals only when the steps are below 1 km (tiny distances).
                val label = if (step >= 1.0) "${v.toInt()} km" else "%.2f km".format(Locale.ENGLISH, v)
                val t = measurer.measure(label, axisStyle)
                drawText(t, topLeft = Offset(axisW - t.size.width - 6.dp.toPx(), y - t.size.height / 2))
                v += step
            }
            val slot = plotW / periods.size
            val gap = 2.dp.toPx() // surface gap between bars
            val barW = (slot * 0.7f).coerceAtMost(slot - gap)
            val radius = 4.dp.toPx()
            periods.forEachIndexed { i, p ->
                val x = axisW + i * slot + (slot - barW) / 2
                val h = (p.totals.distanceMeters / 1000 / top * plotH).toFloat()
                if (h > 0) {
                    // Rounded top, square bottom anchored on the baseline.
                    val path = androidx.compose.ui.graphics.Path().apply {
                        addRoundRect(
                            androidx.compose.ui.geometry.RoundRect(
                                left = x, top = plotH - h, right = x + barW, bottom = plotH,
                                topLeftCornerRadius = CornerRadius(radius), topRightCornerRadius = CornerRadius(radius),
                                bottomLeftCornerRadius = CornerRadius.Zero, bottomRightCornerRadius = CornerRadius.Zero,
                            ),
                        )
                    }
                    drawPath(path, if (i == selected || i == periods.lastIndex) bar else barQuiet)
                }
                if (i == selected) drawLine(ink, Offset(x, plotH + 2.dp.toPx()), Offset(x + barW, plotH + 2.dp.toPx()), strokeWidth = 2.dp.toPx())
                // Labels: weeks show the Monday's day, plus the month where a month starts; months show the name.
                val first = if (weeks) p.start.dayOfMonth.toString() else p.start.format(monthFmt)
                val second = when {
                    weeks && (i == 0 || p.start.month != periods[i - 1].start.month) -> p.start.format(monthFmt)
                    !weeks && (i == 0 || p.start.year != periods[i - 1].start.year) -> p.start.year.toString()
                    else -> null
                }
                val t1 = measurer.measure(first, axisStyle)
                drawText(t1, topLeft = Offset(axisW + i * slot + (slot - t1.size.width) / 2, plotH + 5.dp.toPx()))
                second?.let {
                    val t2 = measurer.measure(it, axisStyle.copy(fontWeight = FontWeight.SemiBold))
                    drawText(t2, topLeft = Offset((axisW + i * slot + (slot - t2.size.width) / 2).coerceAtLeast(0f), plotH + 5.dp.toPx() + t1.size.height))
                }
            }
        }
    }
}

/** A round axis step (1, 2, 5, 10, 20, 50 ...) giving about 3-5 grid lines. */
private fun niceStep(max: Double): Double {
    if (max <= 0) return 5.0
    val raw = max / 4
    val mag = Math.pow(10.0, kotlin.math.floor(kotlin.math.log10(raw)))
    return listOf(1.0, 2.0, 5.0, 10.0).map { it * mag }.first { it >= raw }
}

@Composable
private fun RecordRow(record: PersonalRecord, onClick: () -> Unit) {
    val label = recordLabel(record.type)
    val value = when (record.type) {
        RecordType.LONGEST_RUN, RecordType.BIGGEST_WEEK -> "${Format.distanceKm(record.value)} km"
        else -> Format.duration(record.value.toLong())
    }
    val formatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    // The biggest week is shown by its Monday ("week of 2 Nov 2026"); it opens the week's last run.
    val date = record.weekStart?.let { stringResource(R.string.record_week_of, it.format(formatter)) }
        ?: Instant.ofEpochMilli(record.achievedAtMillis).atZone(ZoneId.systemDefault()).format(formatter)
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp).testTag("record_row"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(label), modifier = Modifier.weight(1f))
        Column(horizontalAlignment = Alignment.End) {
            Text(value, fontWeight = FontWeight.SemiBold)
            Text(date, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@androidx.annotation.StringRes
fun recordLabel(type: RecordType): Int = when (type) {
    RecordType.FASTEST_1K -> R.string.record_1k
    RecordType.FASTEST_5K -> R.string.record_5k
    RecordType.FASTEST_10K -> R.string.record_10k
    RecordType.FASTEST_HALF -> R.string.record_half
    RecordType.FASTEST_MARATHON -> R.string.record_marathon
    RecordType.LONGEST_RUN -> R.string.record_longest
    RecordType.BIGGEST_WEEK -> R.string.record_biggest_week
}
