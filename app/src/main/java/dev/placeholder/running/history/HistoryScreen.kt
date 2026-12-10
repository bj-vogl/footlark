package dev.placeholder.running.history

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.placeholder.running.R
import dev.placeholder.running.core.Format
import java.time.Month
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
    viewModel: HistoryViewModel,
    listState: LazyListState,
    onOpenRun: (Long) -> Unit,
    onImport: () -> Unit,
    /** Debug builds only: add or remove generated test runs. Null hides the button. */
    testData: TestDataActions? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var showTestData by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tab_history)) },
                actions = {
                    if (testData != null) TextButton(onClick = { showTestData = true }) { Text(stringResource(R.string.debug_test_data)) }
                    TextButton(onClick = onImport) { Text(stringResource(R.string.history_import_gpx)) }
                },
            )
        },
    ) { padding ->
        if (showTestData && testData != null) TestDataDialog(testData, onDismiss = { showTestData = false })
        LazyColumn(Modifier.fillMaxSize().padding(padding).testTag("history_list"), state = listState) {
            if (state.years.size > 1 || state.filter.year != null) {
                item(key = "years") {
                    ChipRow(
                        labels = listOf(stringResource(R.string.history_all)) + state.years.map { it.toString() },
                        selected = state.filter.year?.let { state.years.indexOf(it) + 1 } ?: 0,
                        onSelect = { i -> viewModel.selectYear(if (i == 0) null else state.years[i - 1]) },
                    )
                }
            }
            if (state.monthsOfYear.isNotEmpty()) {
                item(key = "months") {
                    ChipRow(
                        labels = listOf(stringResource(R.string.history_all_months)) +
                            state.monthsOfYear.map { Month.of(it).getDisplayName(TextStyle.SHORT, Locale.ENGLISH) },
                        selected = state.filter.month?.let { state.monthsOfYear.indexOf(it) + 1 } ?: 0,
                        onSelect = { i -> viewModel.selectMonth(if (i == 0) null else state.monthsOfYear[i - 1]) },
                    )
                }
            }
            if (state.loaded && state.groups.isEmpty()) {
                item(key = "empty") {
                    Text(
                        stringResource(R.string.history_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(24.dp),
                    )
                }
            }
            for (group in state.groups) {
                item(key = "m${group.month}") {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
                        Text(
                            group.month.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            stringResource(R.string.history_month_totals, group.totals.runs, Format.distanceKm(group.totals.distanceMeters)),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(group.runs, key = { it.id }) { run -> RunRow(run, onClick = { onOpenRun(run.id) }) }
            }
        }
    }
}

/** Add/remove generated runs (debug builds). [progress] is non-null while adding. */
class TestDataActions(val add: () -> Unit, val remove: () -> Unit, val progress: () -> Int?)

@Composable
private fun TestDataDialog(actions: TestDataActions, onDismiss: () -> Unit) {
    val progress = actions.progress()
    AlertDialog(
        onDismissRequest = { if (progress == null) onDismiss() },
        title = { Text(stringResource(R.string.debug_test_data)) },
        text = {
            Text(
                if (progress != null) stringResource(R.string.debug_adding, progress)
                else stringResource(R.string.debug_test_data_text),
            )
        },
        confirmButton = {
            TextButton(onClick = actions.add, enabled = progress == null) { Text(stringResource(R.string.debug_add_runs)) }
        },
        dismissButton = {
            TextButton(onClick = { actions.remove(); onDismiss() }, enabled = progress == null) { Text(stringResource(R.string.debug_remove_runs)) }
        },
    )
}

@Composable
private fun ChipRow(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 4.dp),
    ) {
        items(labels.size) { i -> FilterChip(selected = i == selected, onClick = { onSelect(i) }, label = { Text(labels[i]) }) }
    }
}

@Composable
private fun RunRow(run: RunRowData, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("history_row"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        RouteThumbnail(run.shape, Modifier.size(64.dp))
        Column(Modifier.weight(1f)) {
            Text(run.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            run.subtitle?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Text(run.stats, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            if (run.suspect) {
                Text(
                    stringResource(R.string.history_check_run),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.testTag("check_run_hint"),
                )
            }
        }
    }
}
