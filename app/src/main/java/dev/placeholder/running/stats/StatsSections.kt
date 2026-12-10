package dev.placeholder.running.stats

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.placeholder.running.R

/**
 * The statistics screen's sections, in their fixed order (grouped,
 * collapsible and hideable; no reordering). [key] is what the prefs store, so never rename it.
 */
enum class StatsSection(val key: String, val title: Int) {
    OVERVIEW("overview", R.string.stats_section_overview),
    TREND("trend", R.string.stats_section_trend),
    GOAL("goal", R.string.stats_section_goal),
    COACH("coach", R.string.stats_section_coach),
    EXPLORATION("exploration", R.string.stats_section_exploration),
    RECORDS("records", R.string.stats_section_records),
    BADGES("badges", R.string.stats_section_badges),
}

/**
 * Which sections are folded up, opened or hidden; kept across restarts (StatsPrefs). A section the
 * user never touched follows the default: only [OPEN_BY_DEFAULT] start open.
 */
data class SectionPrefs(
    val collapsed: Set<String> = emptySet(),
    val hidden: Set<String> = emptySet(),
    val expanded: Set<String> = emptySet(),
) {
    fun isCollapsed(s: StatsSection) = s.key in collapsed || (s.key !in expanded && s !in OPEN_BY_DEFAULT)
    fun isHidden(s: StatsSection) = s.key in hidden
    fun toggleCollapsed(s: StatsSection) =
        if (isCollapsed(s)) copy(collapsed = collapsed - s.key, expanded = expanded + s.key)
        else copy(collapsed = collapsed + s.key, expanded = expanded - s.key)
    fun setHidden(s: StatsSection, hide: Boolean) = copy(hidden = if (hide) hidden + s.key else hidden - s.key)

    /**
     * The sections to draw, in the fixed order: those that have content ([available]; e.g. no Coach
     * section with the coach switched off) and that the user has not hidden.
     */
    fun shown(available: Set<StatsSection>): List<StatsSection> =
        StatsSection.entries.filter { it in available && !isHidden(it) }

    companion object {
        val OPEN_BY_DEFAULT = setOf(StatsSection.OVERVIEW, StatsSection.TREND)
    }
}

/** A section's title row: a tap folds the section up or opens it again. */
@Composable
fun SectionHeader(title: String, collapsed: Boolean, onToggle: () -> Unit, tag: String) {
    val state = stringResource(if (collapsed) R.string.stats_section_collapsed else R.string.stats_section_expanded)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics { stateDescription = state }
            .testTag("section_$tag")
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        Chevron(Modifier.rotate(if (collapsed) 0f else 180f))
    }
}

/** Downward chevron drawn in code (no icon library); rotated by 180° when the section is open. */
@Composable
private fun Chevron(modifier: Modifier = Modifier) {
    val c = LocalContentColor.current
    Canvas(modifier.size(24.dp)) {
        val s = size.minDimension
        val w = 2.dp.toPx()
        drawLine(c, Offset(s * 0.28f, s * 0.4f), Offset(s * 0.5f, s * 0.62f), w, StrokeCap.Round)
        drawLine(c, Offset(s * 0.5f, s * 0.62f), Offset(s * 0.72f, s * 0.4f), w, StrokeCap.Round)
    }
}

/** "Sections" dialog: a tick per section shows or hides it; hidden sections come back here. */
@Composable
fun SectionsDialog(
    available: Set<StatsSection>,
    prefs: SectionPrefs,
    onSetHidden: (StatsSection, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.stats_sections)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
                Text(stringResource(R.string.stats_sections_hint), style = MaterialTheme.typography.bodyMedium)
                StatsSection.entries.filter { it in available }.forEach { s ->
                    val shown = !prefs.isHidden(s)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Checkbox) { onSetHidden(s, shown) }
                            .testTag("sections_${s.key}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = shown, onCheckedChange = null, modifier = Modifier.padding(12.dp))
                        Text(stringResource(s.title))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
    )
}
