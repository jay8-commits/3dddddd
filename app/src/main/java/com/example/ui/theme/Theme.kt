package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val LightStudioScheme = lightColorScheme(
    primary = IndigoPrimary,
    onPrimary = Color.White,
    primaryContainer = IndigoContainerLight,
    onPrimaryContainer = IndigoPrimary,
    secondary = CoralAccent,
    onSecondary = Color.White,
    secondaryContainer = CoralContainerLight,
    onSecondaryContainer = Color(0xFFB3260E),
    tertiary = MintSuccess,
    onTertiary = Color.White,
    tertiaryContainer = MintContainerLight,
    onTertiaryContainer = Color(0xFF065F46),
    background = StudioLightBg,
    onBackground = LightTextPrimary,
    surface = StudioLightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = StudioLightSurfaceAlt,
    onSurfaceVariant = LightTextSecondary,
    surfaceContainerLowest = StudioLightSurface,
    surfaceContainerLow = StudioLightSurfaceAlt,
    surfaceContainer = StudioLightSurface,
    surfaceContainerHigh = StudioLightSurfaceHigh,
    outline = StudioLightBorder,
    outlineVariant = StudioLightBorder
)

private val DarkStudioScheme = darkColorScheme(
    primary = IndigoPrimaryDark,
    onPrimary = Color(0xFF0E1028),
    primaryContainer = IndigoContainerDark,
    onPrimaryContainer = Color(0xFFE0E7FF),
    secondary = CoralAccentDark,
    onSecondary = Color(0xFF280904),
    secondaryContainer = CoralContainerDark,
    onSecondaryContainer = Color(0xFFFFDAD2),
    tertiary = MintSuccessDark,
    onTertiary = Color(0xFF04261B),
    tertiaryContainer = MintContainerDark,
    onTertiaryContainer = Color(0xFFA7F3D0),
    background = StudioDarkBg,
    onBackground = DarkTextPrimary,
    surface = StudioDarkSurface,
    onSurface = DarkTextPrimary,
    surfaceVariant = StudioDarkSurfaceAlt,
    onSurfaceVariant = DarkTextSecondary,
    surfaceContainerLowest = StudioDarkBg,
    surfaceContainerLow = StudioDarkSurface,
    surfaceContainer = StudioDarkSurfaceAlt,
    surfaceContainerHigh = StudioDarkSurfaceHigh,
    outline = StudioDarkBorder,
    outlineVariant = StudioDarkBorder
)

val RigForgeShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun RigForgeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val scheme = if (darkTheme) DarkStudioScheme else LightStudioScheme
    MaterialTheme(
        colorScheme = scheme,
        typography = Typography,
        shapes = RigForgeShapes,
        content = content
    )
}
