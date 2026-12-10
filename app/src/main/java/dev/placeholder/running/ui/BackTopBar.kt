package dev.placeholder.running.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import dev.placeholder.running.R
import dev.placeholder.running.nav.BackArrowIcon

/** Back arrow button for screen headers (drawn in code; no icon library). */
@Composable
fun BackButton(onBack: () -> Unit) {
    val description = stringResource(R.string.back)
    IconButton(onClick = onBack, modifier = Modifier.testTag("back").semantics { contentDescription = description }) {
        BackArrowIcon()
    }
}

/** Header colours: a tinted bar, so it stands apart from the content below. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun headerColors(): TopAppBarColors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)

/** Screen header: back arrow, title, optional actions, and a line below. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackTopBar(title: String, onBack: () -> Unit, modifier: Modifier = Modifier, actions: @Composable () -> Unit = {}) {
    Column(modifier) {
        TopAppBar(
            title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { BackButton(onBack) },
            actions = { actions() },
            colors = headerColors(),
        )
        HorizontalDivider()
    }
}
