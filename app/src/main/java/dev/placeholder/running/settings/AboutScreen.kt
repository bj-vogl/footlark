package dev.placeholder.running.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import dev.placeholder.running.BuildConfig
import dev.placeholder.running.R
import dev.placeholder.running.map.MapConfig
import dev.placeholder.running.ui.BackTopBar

/** Shipped libraries and their licences (DEPENDENCIES.md is the full, checked list). */
private val LIBRARIES = listOf(
    "Kotlin, kotlinx.coroutines, kotlinx.serialization, atomicfu" to "Apache-2.0",
    "AndroidX (Compose, Room, DataStore, Lifecycle, Core)" to "Apache-2.0",
    "Protocol Buffers (inside AndroidX DataStore)" to "BSD-3-Clause",
    "MapLibre Native for Android" to "BSD-2-Clause",
    "MapLibre GeoJSON, Turf" to "MIT",
    "MapLibre gestures" to "BSD-2-Clause",
    "OkHttp, Okio" to "Apache-2.0",
    "Timber" to "Apache-2.0",
    "Gson" to "Apache-2.0",
)

const val SOURCE_URL = "https://github.com/bj-vogl/footlark"
private const val LICENSE_URL = "https://www.gnu.org/licenses/gpl-3.0.html"

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val link = TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline))
    Scaffold(topBar = { BackTopBar(stringResource(R.string.about_title), onBack) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.about_version, BuildConfig.VERSION_NAME), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.about_privacy))
            // The coach's disclaimer, shown once on first use and always here.
            Text(stringResource(R.string.coach_disclaimer), style = MaterialTheme.typography.bodyMedium)
            Text(
                buildAnnotatedString {
                    append(stringResource(R.string.about_licence))
                    append(" ")
                    withLink(LinkAnnotation.Url(LICENSE_URL, link)) { append("GPL-3.0") }
                    append("\n")
                    withLink(LinkAnnotation.Url(SOURCE_URL, link)) { append(stringResource(R.string.about_source)) }
                },
            )

            Text(stringResource(R.string.about_map_data), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
            Text(
                buildAnnotatedString {
                    MapConfig.attributions.forEachIndexed { i, a ->
                        if (i > 0) append("\n")
                        withLink(LinkAnnotation.Url(a.url, link)) { append(a.text) }
                    }
                },
            )
            Text(stringResource(R.string.about_map_licence), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // Design credits of the two styles (CC BY; "reasonably accessible", checked 2026-11-27, ASSETS.md).
            Text(stringResource(R.string.about_map_styles), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Text(stringResource(R.string.about_libraries), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
            LIBRARIES.forEach { (name, licence) ->
                Text("$name · $licence", style = MaterialTheme.typography.bodyMedium)
            }
            Text(stringResource(R.string.about_sounds), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.about_badges), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
