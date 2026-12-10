package dev.placeholder.running.welcome

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.placeholder.running.R
import dev.placeholder.running.settings.AppSettings

/** The answers to the first-start questions. */
data class FirstStartAnswers(val coach: Boolean = true, val games: Boolean = true) {
    /**
     * Applies them to the settings. "Goals and games" covers the weekly goal, streak and badges,
     * their sounds, and exploration (one question). Records stay either way.
     */
    fun applyTo(s: AppSettings): AppSettings = s.copy(
        coach = coach,
        gamification = games,
        gameCues = games,
        exploration = games,
    )

    companion object {
        /** Preselected: today's defaults, so "Continue" without a choice changes nothing. */
        fun of(s: AppSettings) = FirstStartAnswers(coach = s.coach, games = s.gamification && s.exploration)
    }
}

/**
 * Asked once per install, after the location permission and before the map: use the coach, use
 * goals and games? Both stay changeable in Settings. Never shown during a run (it comes before the
 * first one).
 */
@Composable
fun FirstStartScreen(initial: FirstStartAnswers, onDone: (FirstStartAnswers) -> Unit) {
    var coach by rememberSaveable { mutableStateOf(initial.coach) }
    var games by rememberSaveable { mutableStateOf(initial.games) }
    Surface(Modifier.fillMaxSize().testTag("first_start")) {
        Column(
            Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.first_start_title), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.first_start_intro), style = MaterialTheme.typography.bodyLarge)
            Question(
                stringResource(R.string.first_start_coach),
                stringResource(R.string.first_start_coach_hint),
                coach,
                "first_start_coach",
            ) { coach = it }
            Question(
                stringResource(R.string.first_start_games),
                stringResource(R.string.first_start_games_hint),
                games,
                "first_start_games",
            ) { games = it }
            Text(
                stringResource(R.string.first_start_later),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { onDone(FirstStartAnswers(coach, games)) },
                modifier = Modifier.fillMaxWidth().testTag("first_start_continue"),
            ) { Text(stringResource(R.string.first_start_continue)) }
        }
    }
}

@Composable
private fun Question(title: String, hint: String, value: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = value,
                    onClick = { onChange(true) },
                    shape = SegmentedButtonDefaults.itemShape(0, 2),
                    modifier = Modifier.testTag("${tag}_yes"),
                ) { Text(stringResource(R.string.first_start_yes)) }
                SegmentedButton(
                    selected = !value,
                    onClick = { onChange(false) },
                    shape = SegmentedButtonDefaults.itemShape(1, 2),
                    modifier = Modifier.testTag("${tag}_no"),
                ) { Text(stringResource(R.string.first_start_no)) }
            }
        }
    }
}
