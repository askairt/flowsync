package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val FlowSyncCleanRoomColorScheme = lightColorScheme(
    primary = SignalVermilion,
    onPrimary = Color.White,
    primaryContainer = SignalVermilionTint,
    onPrimaryContainer = SignalVermilionInk,
    secondary = PrecisionSlate,
    onSecondary = Color.White,
    secondaryContainer = PrecisionSlateTint,
    onSecondaryContainer = PrecisionSlate,
    tertiary = ForestSage,
    onTertiary = Color.White,
    tertiaryContainer = ForestSageTint,
    onTertiaryContainer = Color(0xFF133B2A),
    background = AlabasterCanvas,
    onBackground = CarbonInk,
    surface = StudioPaper,
    onSurface = CarbonInk,
    surfaceVariant = LimestoneWell,
    onSurfaceVariant = GraphiteInk,
    surfaceContainerLowest = StudioPaper,
    surfaceContainerLow = AlabasterCanvas,
    surfaceContainer = LimestoneWell,
    surfaceContainerHigh = StoneContainer,
    surfaceContainerHighest = StoneContainerHigh,
    outline = StrongRule,
    outlineVariant = HairlineRule,
    error = DeepBrick,
    onError = Color.White,
    errorContainer = DeepBrickTint,
    onErrorContainer = Color(0xFF6B140E)
)

private val FlowSyncMatteDarkColorScheme = darkColorScheme(
    primary = CinemaSignalAccent,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF471E12),
    onPrimaryContainer = Color(0xFFFFD8CC),
    secondary = Color(0xFFB4BFC9),
    onSecondary = Color(0xFF182026),
    secondaryContainer = Color(0xFF262D34),
    onSecondaryContainer = Color(0xFFDCE3EA),
    tertiary = Color(0xFF72B596),
    onTertiary = Color(0xFF0E291C),
    tertiaryContainer = Color(0xFF1E3A2D),
    onTertiaryContainer = Color(0xFFC8EBD9),
    background = CharcoalCanvas,
    onBackground = CharcoalInk,
    surface = CharcoalSurface,
    onSurface = CharcoalInk,
    surfaceVariant = CharcoalWell,
    onSurfaceVariant = CharcoalMutedInk,
    surfaceContainerLowest = CharcoalCanvas,
    surfaceContainerLow = CharcoalSurface,
    surfaceContainer = CharcoalWell,
    surfaceContainerHigh = CharcoalContainerHigh,
    surfaceContainerHighest = Color(0xFF35342F),
    outline = Color(0xFF4A4842),
    outlineVariant = CharcoalRule,
    error = Color(0xFFE0665B),
    onError = Color(0xFF360B07),
    errorContainer = Color(0xFF4A1814),
    onErrorContainer = Color(0xFFFFD6D1)
)

val FlowSyncShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

val LocalFlowSyncDarkTheme = androidx.compose.runtime.staticCompositionLocalOf { false }

@Composable
fun FlowSyncTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) FlowSyncMatteDarkColorScheme else FlowSyncCleanRoomColorScheme
    androidx.compose.runtime.CompositionLocalProvider(
        LocalFlowSyncDarkTheme provides darkTheme
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = FlowSyncTypography,
            shapes = FlowSyncShapes,
            content = content
        )
    }
}
