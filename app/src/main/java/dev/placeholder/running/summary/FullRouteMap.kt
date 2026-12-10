package dev.placeholder.running.summary

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.placeholder.running.R
import dev.placeholder.running.core.Format
import dev.placeholder.running.core.analysis.PaceScale
import dev.placeholder.running.core.analysis.RunAnalysis
import dev.placeholder.running.map.MapAttribution
import dev.placeholder.running.nav.BackArrowIcon

/**
 * The run's route full-screen: pinch, double-tap and drag to zoom and move;
 * "Whole route" frames the run again; Back or the arrow closes it.
 */
@Composable
fun FullRouteMap(analysis: RunAnalysis, paceScale: PaceScale?, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    var fitRequests by remember { mutableIntStateOf(0) }
    Surface(Modifier.fillMaxSize().testTag("route_map_full")) {
        Box(Modifier.fillMaxSize()) {
            RouteMap(
                analysis = analysis,
                paceScale = paceScale,
                darkTheme = isSystemInDarkTheme(),
                modifier = Modifier.fillMaxSize(),
                interactive = true,
                fitRequests = fitRequests,
            )
            dev.placeholder.running.map.StatusBarScrim(Modifier.align(Alignment.TopCenter))
            Column(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(12.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    val closeDescription = stringResource(R.string.summary_map_close)
                    SmallFloatingActionButton(
                        onClick = onClose,
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.semantics { contentDescription = closeDescription },
                    ) { BackArrowIcon() }
                    Spacer(Modifier.weight(1f))
                    SmallFloatingActionButton(
                        onClick = { fitRequests++ },
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.testTag("route_map_fit"),
                    ) {
                        Text(stringResource(R.string.summary_map_whole), modifier = Modifier.padding(horizontal = 16.dp))
                    }
                }
                Spacer(Modifier.weight(1f))
                // Credits stay visible on every map (OpenStreetMap attribution); the legend explains the colours.
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                        paceScale?.let { scale ->
                            PaceLegend(
                                slowLabel = stringResource(R.string.summary_legend_slow, Format.pace(scale.slowest)),
                                fastLabel = stringResource(R.string.summary_legend_fast, Format.pace(scale.fastest)),
                                modifier = Modifier.padding(bottom = 6.dp),
                            )
                        }
                        MapAttribution()
                    }
                }
            }
        }
    }
}

/** Four corner arrows ("open full-screen"), drawn in code like the other icons. */
@Composable
fun ExpandIcon(modifier: Modifier = Modifier) {
    val c = LocalContentColor.current
    Canvas(modifier.size(20.dp)) {
        val s = size.minDimension
        val w = 2.dp.toPx()
        val a = s * 0.15f
        val b = s * 0.4f
        val z = s * 0.85f
        listOf(
            Triple(Offset(a, a), Offset(b, a), Offset(a, b)),
            Triple(Offset(z, a), Offset(s - b, a), Offset(z, b)),
            Triple(Offset(a, z), Offset(b, z), Offset(a, s - b)),
            Triple(Offset(z, z), Offset(s - b, z), Offset(z, s - b)),
        ).forEach { (corner, h, v) ->
            drawLine(c, corner, h, w, StrokeCap.Round)
            drawLine(c, corner, v, w, StrokeCap.Round)
        }
    }
}
