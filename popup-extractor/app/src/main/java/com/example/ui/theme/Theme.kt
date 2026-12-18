package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val HudDarkColorScheme = darkColorScheme(
    primary = SignalEmerald,
    onPrimary = OnSignalEmerald,
    primaryContainer = EmeraldContainer,
    onPrimaryContainer = OnEmeraldContainer,
    secondary = TelemetryCyan,
    onSecondary = OnTelemetryCyan,
    secondaryContainer = CyanContainer,
    onSecondaryContainer = OnCyanContainer,
    tertiary = WarningAmber,
    onTertiary = OnSignalEmerald,
    tertiaryContainer = WarningContainer,
    onTertiaryContainer = OnWarningContainer,
    error = AlertCrimson,
    onError = OnAlertCrimson,
    errorContainer = AlertContainer,
    onErrorContainer = OnAlertContainer,
    background = HudBackground,
    onBackground = HudTextPrimary,
    surface = HudSurface,
    onSurface = HudTextPrimary,
    surfaceVariant = HudSurfaceElevated,
    onSurfaceVariant = HudTextSecondary,
    surfaceContainerLowest = HudBackground,
    surfaceContainerLow = HudSurface,
    surfaceContainer = HudSurfaceElevated,
    surfaceContainerHigh = HudSurfaceHighest,
    outline = HudOutline,
    outlineVariant = HudOutlineSubtle
)

val HudShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp)
)

@Composable
fun MyApplicationTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = HudDarkColorScheme,
        typography = Typography,
        shapes = HudShapes,
        content = content
    )
}
