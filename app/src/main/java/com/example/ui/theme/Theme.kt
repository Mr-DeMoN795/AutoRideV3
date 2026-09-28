package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val CustomColorScheme = darkColorScheme(
    primary = Color(0xFF8B6E45),
    onPrimary = Color.White,
    secondary = Color(0xFF8B6E45),
    onSecondary = Color.White,
    tertiary = Color(0xFFEF5858),
    onTertiary = Color.White,
    background = Color(0xFF17191A),
    onBackground = Color.White,
    surface = Color(0xFF1E2122), // slightly lighter shade of the main background for surface cards
    onSurface = Color.White,
    surfaceVariant = Color(0xFF1E2122),
    onSurfaceVariant = Color.White
)

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false, // Disable dynamic colors to keep our premium branding
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = CustomColorScheme,
        typography = Typography,
        content = content
    )
}
