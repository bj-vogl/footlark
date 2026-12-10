package dev.placeholder.running.nav

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** Small tab icons drawn in code (original; no icon library). */
enum class Tab { RUN, HISTORY, STATS }

@Composable
fun TabIcon(tab: Tab, modifier: Modifier = Modifier) {
    val c = LocalContentColor.current
    Canvas(modifier.size(24.dp)) {
        val s = size.minDimension
        val w = 2.dp.toPx()
        when (tab) {
            Tab.RUN -> { // the route mark from the launcher icon
                val path = Path().apply {
                    moveTo(s * 0.3f, s * 0.8f)
                    cubicTo(s * 0.3f, s * 0.55f, s * 0.72f, s * 0.66f, s * 0.72f, s * 0.44f)
                    cubicTo(s * 0.72f, s * 0.3f, s * 0.5f, s * 0.32f, s * 0.5f, s * 0.2f)
                }
                drawPath(path, c, style = Stroke(w, cap = StrokeCap.Round))
                drawCircle(c, s * 0.1f, Offset(s * 0.3f, s * 0.8f))
                drawCircle(c, s * 0.07f, Offset(s * 0.5f, s * 0.2f))
            }
            Tab.HISTORY -> for (k in 0..2) { // three list rows
                val y = s * (0.27f + k * 0.23f)
                drawCircle(c, s * 0.05f, Offset(s * 0.2f, y))
                drawLine(c, Offset(s * 0.35f, y), Offset(s * 0.85f, y), w, StrokeCap.Round)
            }
            Tab.STATS -> listOf(0.45f, 0.7f, 0.3f, 0.55f).forEachIndexed { k, h -> // bars
                val x = s * (0.2f + k * 0.2f)
                drawLine(c, Offset(x, s * 0.85f), Offset(x, s * (0.85f - h * 0.75f)), w * 1.6f, StrokeCap.Round)
            }
        }
    }
}

/** Menu ("burger") icon that opens Settings, drawn in code like the tab icons. */
@Composable
fun SettingsIcon(modifier: Modifier = Modifier) {
    val c = LocalContentColor.current
    Canvas(modifier.size(24.dp)) {
        val s = size.minDimension
        val w = 2.dp.toPx()
        for (y in listOf(0.28f, 0.5f, 0.72f)) {
            drawLine(c, Offset(s * 0.2f, s * y), Offset(s * 0.8f, s * y), w, StrokeCap.Round)
        }
    }
}

/** Arrow pointing left, for "Back" in screen headers. */
@Composable
fun BackArrowIcon(modifier: Modifier = Modifier) {
    val c = LocalContentColor.current
    Canvas(modifier.size(24.dp)) {
        val s = size.minDimension
        val w = 2.dp.toPx()
        drawLine(c, Offset(s * 0.2f, s * 0.5f), Offset(s * 0.82f, s * 0.5f), w, StrokeCap.Round)
        drawLine(c, Offset(s * 0.2f, s * 0.5f), Offset(s * 0.45f, s * 0.25f), w, StrokeCap.Round)
        drawLine(c, Offset(s * 0.2f, s * 0.5f), Offset(s * 0.45f, s * 0.75f), w, StrokeCap.Round)
    }
}

/**
 * Compass needle, drawn in code: the red half points north. The caller rotates it by the
 * negative map bearing, so it always points to the real north on screen.
 */
@Composable
fun CompassIcon(modifier: Modifier = Modifier) {
    val c = LocalContentColor.current
    Canvas(modifier.size(24.dp)) {
        val s = size.minDimension
        val north = Path().apply {
            moveTo(s * 0.5f, s * 0.08f); lineTo(s * 0.66f, s * 0.5f); lineTo(s * 0.34f, s * 0.5f); close()
        }
        val south = Path().apply {
            moveTo(s * 0.5f, s * 0.92f); lineTo(s * 0.66f, s * 0.5f); lineTo(s * 0.34f, s * 0.5f); close()
        }
        drawPath(north, androidx.compose.ui.graphics.Color(0xFFE53935))
        drawPath(south, c.copy(alpha = 0.6f))
    }
}
