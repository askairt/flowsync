package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// Dark-first: the Ink scheme is the app's native look. The light scheme is a
// calm counterpart of the same language (quiet paper surfaces, ink text, the
// same single accent), not a separate design.

/** Minimum corner is a squircle; the scale steps 8/12/18/26/34 like the shell. */
val FlowSyncShapes = Shapes(
    extraSmall = SmoothCornerShape(8.dp),
    small = SmoothCornerShape(12.dp),
    medium = SmoothCornerShape(18.dp),
    large = SmoothCornerShape(26.dp),
    extraLarge = SmoothCornerShape(34.dp)
)

private val FlowSyncInkColorScheme = darkColorScheme(
    primary = BitBlue,
    onPrimary = Ink,
    primaryContainer = BitBlueDim,
    onPrimaryContainer = CloudWhite,
    secondary = BitCyan,
    onSecondary = Ink,
    secondaryContainer = Color(0xFF103A42),
    onSecondaryContainer = CloudWhite,
    tertiary = BitViolet,
    onTertiary = Ink,
    background = Ink,
    onBackground = CloudWhite,
    surface = InkSurface,
    onSurface = CloudWhite,
    surfaceVariant = InkSurfaceVariant,
    onSurfaceVariant = CloudMuted,
    surfaceContainerLowest = Ink,
    surfaceContainerLow = InkSurface,
    surfaceContainer = InkSurfaceVariant,
    surfaceContainerHigh = Color(0xFF20242E),
    surfaceContainerHighest = Color(0xFF272C38),
    outline = InkOutline,
    outlineVariant = Color(0xFF21242E),
    error = BitMagenta,
    onError = Ink
)

private val FlowSyncDayColorScheme = lightColorScheme(
    primary = BitBlueDeep,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE6FF),
    onPrimaryContainer = Color(0xFF0E1B3A),
    secondary = Color(0xFF0E7490),
    onSecondary = Color.White,
    tertiary = Color(0xFF6D46D6),
    onTertiary = Color.White,
    background = DayCanvas,
    onBackground = DayText,
    surface = DaySurface,
    onSurface = DayText,
    surfaceVariant = DaySurfaceVariant,
    onSurfaceVariant = DayTextMuted,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF7F8FA),
    surfaceContainer = DaySurfaceVariant,
    surfaceContainerHigh = Color(0xFFE1E4EA),
    surfaceContainerHighest = Color(0xFFD8DCE4),
    outline = DayOutline,
    outlineVariant = Color(0xFFE7E9EF),
    error = Color(0xFFC0392B),
    onError = Color.White
)

val LocalFlowSyncDarkTheme = staticCompositionLocalOf { true }

@Composable
fun FlowSyncTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) FlowSyncInkColorScheme else FlowSyncDayColorScheme
    CompositionLocalProvider(LocalFlowSyncDarkTheme provides darkTheme) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = FlowSyncTypography,
            shapes = FlowSyncShapes,
            content = content
        )
    }
}
