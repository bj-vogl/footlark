package dev.placeholder.running.heartrate

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.placeholder.running.BuildConfig
import dev.placeholder.running.R
import dev.placeholder.running.core.heartrate.HeartRateZones
import dev.placeholder.running.plan.Stepper
import dev.placeholder.running.plan.SwitchRow
import dev.placeholder.running.settings.SettingsRepository
import dev.placeholder.running.tracking.heartrate.FoundDevice
import dev.placeholder.running.tracking.heartrate.bluetoothOn
import dev.placeholder.running.tracking.heartrate.canScan
import dev.placeholder.running.tracking.heartrate.scanHeartRateDevices
import dev.placeholder.running.tracking.heartrate.scanPermissions
import dev.placeholder.running.ui.BackTopBar
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val SCAN_MILLIS = 15_000L
private const val GADGETBRIDGE_DEVICES = "https://gadgetbridge.org/basics/integrations/sports/"

/**
 * Pairing a strap or watch with the standard Heart Rate service (no brand-specific code). Bluetooth
 * permissions are asked here and only here; scanning runs only while this screen is visible.
 */
@Composable
fun HeartRateScreen(settings: SettingsRepository, onBack: () -> Unit) {
    val context = LocalContext.current
    val s by settings.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val found = remember { mutableStateListOf<FoundDevice>() }
    var scanning by remember { mutableStateOf(false) }
    var scanJob by remember { mutableStateOf<Job?>(null) }
    var problem by remember { mutableStateOf<Int?>(null) }

    fun update(transform: (dev.placeholder.running.settings.AppSettings) -> dev.placeholder.running.settings.AppSettings) {
        scope.launch { settings.update(transform) }
    }

    fun startScan() {
        if (!bluetoothOn(context)) {
            problem = R.string.hr_bluetooth_off
            return
        }
        problem = null
        found.clear()
        scanning = true
        scanJob?.cancel()
        scanJob = scope.launch {
            runCatching {
                withTimeoutOrNull(SCAN_MILLIS) {
                    scanHeartRateDevices(context).collect { d ->
                        val i = found.indexOfFirst { it.address == d.address }
                        if (i >= 0) found[i] = d else found += d
                    }
                }
            }.onFailure { problem = R.string.hr_scan_failed }
            scanning = false
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.all { it }) startScan() else problem = R.string.hr_permission_denied
    }

    Scaffold(topBar = { BackTopBar(stringResource(R.string.hr_title), onBack) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val name = s.heartRateName ?: s.heartRateAddress
                    Text(stringResource(R.string.hr_paired), style = MaterialTheme.typography.labelLarge)
                    Text(name ?: stringResource(R.string.hr_none), style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("hr_paired"))
                    if (name != null) {
                        Text(stringResource(R.string.hr_paired_hint), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { update { it.copy(heartRateAddress = null, heartRateName = null) } }, modifier = Modifier.align(Alignment.End)) {
                            Text(stringResource(R.string.hr_forget))
                        }
                    }
                }
            }

            Button(
                onClick = { if (canScan(context)) startScan() else permissionLauncher.launch(scanPermissions()) },
                enabled = !scanning,
                modifier = Modifier.fillMaxWidth().testTag("hr_search"),
            ) { Text(stringResource(R.string.hr_search)) }
            problem?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            if (scanning) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.padding(4.dp))
                    Text(stringResource(R.string.hr_searching))
                }
            }
            if (!scanning && scanJob != null && found.isEmpty() && problem == null) Text(stringResource(R.string.hr_nothing_found))
            found.sortedByDescending { it.rssi }.forEach { d ->
                OutlinedButton(
                    onClick = {
                        scanJob?.cancel()
                        scanning = false
                        update { it.copy(heartRateAddress = d.address, heartRateName = d.name, simulatedHeartRate = false) }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        Text(d.name ?: stringResource(R.string.hr_unnamed), style = MaterialTheme.typography.bodyLarge)
                        Text(d.address, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            Text(stringResource(R.string.hr_zones_title), style = MaterialTheme.typography.titleMedium)
            Stepper(
                stringResource(R.string.hr_max),
                "${s.maxHeartRate} bpm",
                { update { it.copy(maxHeartRate = (it.maxHeartRate - 1).coerceAtLeast(120)) } },
                { update { it.copy(maxHeartRate = (it.maxHeartRate + 1).coerceAtMost(230)) } },
            )
            Text(
                stringResource(R.string.hr_zones_hint, HeartRateZones.bounds(s.maxHeartRate).joinToString(" / ")),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Text(stringResource(R.string.hr_alert_title), style = MaterialTheme.typography.titleMedium)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf(0, 3, 4).forEachIndexed { i, zone ->
                    SegmentedButton(
                        selected = s.heartRateAlertZone == zone,
                        onClick = { update { it.copy(heartRateAlertZone = zone) } },
                        shape = SegmentedButtonDefaults.itemShape(i, 3),
                    ) { Text(if (zone == 0) stringResource(R.string.hr_alert_off) else stringResource(R.string.hr_alert_above, zone)) }
                }
            }
            Text(stringResource(R.string.hr_alert_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Text(stringResource(R.string.hr_watch_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.hr_watch_help), style = MaterialTheme.typography.bodyMedium)
            val uri = LocalUriHandler.current
            Text(
                stringResource(R.string.hr_gadgetbridge_link),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable { uri.openUri(GADGETBRIDGE_DEVICES) },
            )

            if (BuildConfig.DEBUG) {
                SwitchRow(stringResource(R.string.hr_simulated), s.simulatedHeartRate, stringResource(R.string.hr_simulated_hint)) { v ->
                    update { it.copy(simulatedHeartRate = v) }
                }
            }
        }
    }
}
