package dev.placeholder.running.permissions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.placeholder.running.R

/**
 * Explains why the app needs precise location, for every step except [LocationPermissionStep.Granted].
 * Stateless, so each step can be tested and previewed on its own.
 */
@Composable
fun LocationPermissionScreen(
    step: LocationPermissionStep,
    onRequestPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
) {
    val (title, body) = when (step) {
        LocationPermissionStep.Explain ->
            stringResource(R.string.perm_explain_title) to stringResource(R.string.perm_explain_body)
        LocationPermissionStep.ApproximateOnly ->
            stringResource(R.string.perm_approximate_title) to stringResource(R.string.perm_approximate_body)
        LocationPermissionStep.DeniedCanAskAgain ->
            stringResource(R.string.perm_denied_title) to stringResource(R.string.perm_denied_body)
        LocationPermissionStep.DeniedPermanently ->
            stringResource(R.string.perm_denied_title) to stringResource(R.string.perm_denied_permanently_body)
        LocationPermissionStep.Granted -> return
    }

    Scaffold { innerPadding ->
        Column(
            verticalArrangement = Arrangement.spacedBy(16.dp, alignment = androidx.compose.ui.Alignment.CenterVertically),
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            Text(body, style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.perm_privacy_note), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

            when (step) {
                LocationPermissionStep.Explain, LocationPermissionStep.DeniedCanAskAgain ->
                    Button(onClick = onRequestPermission, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.perm_allow_location))
                    }
                LocationPermissionStep.ApproximateOnly -> {
                    Button(onClick = onRequestPermission, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.perm_allow_precise))
                    }
                    // If the user already refused the upgrade twice, Android shows no dialog any more.
                    OutlinedButton(onClick = onOpenAppSettings, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.open_app_settings))
                    }
                }
                LocationPermissionStep.DeniedPermanently ->
                    Button(onClick = onOpenAppSettings, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.open_app_settings))
                    }
                LocationPermissionStep.Granted -> Unit
            }
        }
    }
}
