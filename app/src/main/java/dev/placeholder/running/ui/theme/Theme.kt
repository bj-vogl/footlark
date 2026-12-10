package dev.placeholder.running.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/*
 * The app's own colours: an energetic orange with a warm
 * gold as its partner (teal clashed with the orange), on warm neutral surfaces. Fixed on every Android version: Material You took
 * its colours from the wallpaper, so the app looked like any other (blue-purple on the emulator).
 * Tertiary (gold) marks walking phases, target squares and badges; the pace ramp on maps is separate.
 */
private val LightColors = lightColorScheme(
    primary = Color(0xFFD9480F),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDBCB),
    onPrimaryContainer = Color(0xFF3A1000),
    secondary = Color(0xFF77574A),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFFFDBCF),
    onSecondaryContainer = Color(0xFF2C160D),
    // Warm gold as the partner colour, like dark mode (teal clashed with orange).
    tertiary = Color(0xFF7A5900),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFDF9C),
    onTertiaryContainer = Color(0xFF261A00),
    background = Color(0xFFFFF8F5),
    onBackground = Color(0xFF221A16),
    surface = Color(0xFFFFF8F5),
    onSurface = Color(0xFF221A16),
    surfaceVariant = Color(0xFFF4DED5),
    onSurfaceVariant = Color(0xFF53443D),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFF1EB),
    surfaceContainer = Color(0xFFFCEBE4),
    surfaceContainerHigh = Color(0xFFF6E5DE),
    surfaceContainerHighest = Color(0xFFF0DFD8),
    outline = Color(0xFF85736C),
    outlineVariant = Color(0xFFD8C2B9),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFFFB693),
    onPrimary = Color(0xFF561F00),
    primaryContainer = Color(0xFF7A2F06),
    onPrimaryContainer = Color(0xFFFFDBCB),
    secondary = Color(0xFFE7BEAE),
    onSecondary = Color(0xFF442A1F),
    secondaryContainer = Color(0xFF5D4034),
    onSecondaryContainer = Color(0xFFFFDBCF),
    // Warm gold instead of teal in the dark: next to the orange, teal did not fit.
    tertiary = Color(0xFFE9C16C),
    onTertiary = Color(0xFF3F2E00),
    tertiaryContainer = Color(0xFF5B4300),
    onTertiaryContainer = Color(0xFFFFDF9C),
    background = Color(0xFF1A120F),
    onBackground = Color(0xFFF0DFD8),
    surface = Color(0xFF1A120F),
    onSurface = Color(0xFFF0DFD8),
    surfaceVariant = Color(0xFF53443D),
    onSurfaceVariant = Color(0xFFD8C2B9),
    surfaceContainerLowest = Color(0xFF140C0A),
    surfaceContainerLow = Color(0xFF221A16),
    surfaceContainer = Color(0xFF271E1A),
    surfaceContainerHigh = Color(0xFF322824),
    surfaceContainerHighest = Color(0xFF3D332E),
    outline = Color(0xFFA08D85),
    outlineVariant = Color(0xFF53443D),
)

/**
 * Big figures during and after a run: bold, with figures of equal width ("tnum"), so a ticking
 * clock never jiggles. The system font (Roboto) has tabular figures; no font file is bundled.
 */
val RunNumberStyle = TextStyle(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum", letterSpacing = (-0.5).sp)

@Composable
fun RunningTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val base = Typography()
    // Headings a little bolder than Material's defaults: the app reads like a sports app, not a form.
    val typography = base.copy(
        headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    )
    MaterialTheme(colorScheme = if (darkTheme) DarkColors else LightColors, typography = typography, content = content)
}
