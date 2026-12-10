package dev.placeholder.running.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.placeholder.running.R
import dev.placeholder.running.core.signals.Cue
import dev.placeholder.running.plan.SwitchRow
import dev.placeholder.running.ui.BackTopBar
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(repository: SettingsRepository, onBack: () -> Unit, onAbout: () -> Unit, onPreview: (Cue) -> Unit, onHeartRate: () -> Unit = {}, onOfflineMaps: () -> Unit = {}, dataSection: @Composable () -> Unit = {}) {
    val s by repository.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    fun update(t: (AppSettings) -> AppSettings) = scope.launch { repository.update(t) }

    Scaffold(topBar = { BackTopBar(stringResource(R.string.settings_title), onBack) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Section(stringResource(R.string.settings_signals))
            SwitchRow(stringResource(R.string.settings_sound), s.sound) { v -> update { it.copy(sound = v) } }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.settings_volume), style = MaterialTheme.typography.bodyLarge)
                // Saved when the finger lifts; then the km signal plays at the new volume.
                val volume = remember(s.volume) { SliderState(value = s.volume) }
                Slider(
                    state = volume,
                    onValueChange = { volume.value = it },
                    enabled = s.sound,
                    onValueChangeFinished = {
                        val v = volume.value
                        scope.launch {
                            repository.update { it.copy(volume = v) }
                            onPreview(Cue.KM)
                        }
                    },
                    modifier = Modifier.weight(1f).padding(start = 16.dp).testTag("volume"),
                )
            }
            SwitchRow(stringResource(R.string.settings_vibration), s.vibration, stringResource(R.string.settings_vibration_hint)) { v -> update { it.copy(vibration = v) } }
            SwitchRow(stringResource(R.string.settings_progress), s.progressSignal) { v -> update { it.copy(progressSignal = v) } }
            if (s.progressSignal) {
                val options = listOf(0, 5, 10)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    options.forEachIndexed { i, minutes ->
                        SegmentedButton(
                            selected = s.progressEveryMinutes == minutes,
                            onClick = { update { it.copy(progressEveryMinutes = minutes) } },
                            shape = SegmentedButtonDefaults.itemShape(i, options.size),
                        ) {
                            Text(if (minutes == 0) stringResource(R.string.settings_every_km) else stringResource(R.string.settings_every_minutes, minutes))
                        }
                    }
                }
            }
            SwitchRow(stringResource(R.string.settings_pause_signals), s.pauseSignals, stringResource(R.string.settings_pause_signals_hint)) { v -> update { it.copy(pauseSignals = v) } }

            Section(stringResource(R.string.settings_goals))
            SwitchRow(stringResource(R.string.settings_gamification), s.gamification, stringResource(R.string.settings_gamification_hint)) { v -> update { it.copy(gamification = v) } }
            SwitchRow(stringResource(R.string.settings_game_cues), s.gameCues && s.gamification, stringResource(R.string.settings_game_cues_hint)) { v ->
                update { it.copy(gameCues = v, gamification = it.gamification || v) }
            }
            SwitchRow(stringResource(R.string.settings_exploration), s.exploration, stringResource(R.string.settings_exploration_hint)) { v -> update { it.copy(exploration = v) } }

            Section(stringResource(R.string.settings_coach))
            SwitchRow(stringResource(R.string.settings_coach_switch), s.coach, stringResource(R.string.settings_coach_hint)) { v -> update { it.copy(coach = v) } }

            Section(stringResource(R.string.hr_title))
            androidx.compose.foundation.layout.Column(
                androidx.compose.ui.Modifier.fillMaxWidth().clickable(onClick = onHeartRate).padding(vertical = 8.dp).testTag("settings_heart_rate"),
            ) {
                Text(stringResource(R.string.hr_settings_row), style = MaterialTheme.typography.bodyLarge)
                Text(
                    s.heartRateName ?: s.heartRateAddress ?: if (s.simulatedHeartRate) stringResource(R.string.hr_simulated) else stringResource(R.string.hr_settings_none),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Section(stringResource(R.string.settings_recording))
            SwitchRow(stringResource(R.string.settings_auto_pause), s.autoPause, stringResource(R.string.settings_auto_pause_hint)) { v -> update { it.copy(autoPause = v) } }
            StepsRow(s.countSteps) { v -> update { it.copy(countSteps = v) } }
            if (dev.placeholder.running.BuildConfig.DEBUG) {
                SwitchRow(stringResource(R.string.steps_simulated), s.simulatedSteps, stringResource(R.string.steps_simulated_hint)) { v ->
                    update { it.copy(simulatedSteps = v) }
                }
            }

            Section(stringResource(R.string.settings_map))
            Text(
                stringResource(R.string.offline_settings_row),
                style = MaterialTheme.typography.bodyLarge,
                modifier = androidx.compose.ui.Modifier.fillMaxWidth().clickable(onClick = onOfflineMaps).padding(vertical = 8.dp).testTag("settings_offline"),
            )
            MapStyleField(s.mapStyleUrl) { url -> update { it.copy(mapStyleUrl = url) } }

            Section(stringResource(R.string.settings_data))
            dataSection()

            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onAbout).padding(vertical = 12.dp).testTag("about"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.about_title), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text("›", style = MaterialTheme.typography.titleLarge)
            }
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
}

/** Only https URLs; empty = the default OpenFreeMap styles (light and dark). */
@Composable
private fun MapStyleField(current: String?, onSave: (String?) -> Unit) {
    var text by remember(current) { mutableStateOf(current.orEmpty()) }
    val valid = text.isBlank() || text.trim().startsWith("https://")
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        label = { Text(stringResource(R.string.settings_map_style)) },
        placeholder = { Text(stringResource(R.string.settings_map_style_default)) },
        supportingText = { Text(stringResource(if (valid) R.string.settings_map_style_hint else R.string.settings_map_style_https)) },
        isError = !valid,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        modifier = Modifier.fillMaxWidth(),
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        if (current != null) TextButton(onClick = { text = ""; onSave(null) }) { Text(stringResource(R.string.settings_map_style_reset)) }
        TextButton(onClick = { onSave(text.trim().ifEmpty { null }) }, enabled = valid && text.trim() != current.orEmpty()) {
            Text(stringResource(R.string.save))
        }
    }
}

/**
 * Steps and cadence. Switching it on asks for ACTIVITY_RECOGNITION if Android 10+ still needs
 * it; the hint says what the phone can do (no sensor, permission missing, or counting).
 */
@Composable
private fun StepsRow(on: Boolean, onChange: (Boolean) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var permitted by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(dev.placeholder.running.tracking.steps.AndroidStepSource.canCountSteps(context))
    }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        permitted = dev.placeholder.running.tracking.steps.AndroidStepSource.canCountSteps(context)
    }
    val hasSensor = androidx.compose.runtime.remember { dev.placeholder.running.tracking.steps.AndroidStepSource.hasSensor(context) }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted -> permitted = granted }
    val hint = stringResource(
        when {
            !hasSensor -> R.string.steps_hint_no_sensor
            on && !permitted -> R.string.steps_hint_no_permission
            else -> R.string.steps_hint
        },
    )
    SwitchRow(stringResource(R.string.steps_setting), on, hint) { v ->
        onChange(v)
        if (v && hasSensor && !permitted && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            launcher.launch(android.Manifest.permission.ACTIVITY_RECOGNITION)
        }
    }
}
