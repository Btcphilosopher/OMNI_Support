package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val DarkColorScheme = darkColorScheme(
    primary = MinimalistDarkPrimary,
    onPrimary = MinimalistDarkOnPrimary,
    primaryContainer = MinimalistDarkPrimaryContainer,
    onPrimaryContainer = MinimalistDarkOnPrimaryContainer,
    secondary = MinimalistSecondary,
    onSecondary = MinimalistOnSecondary,
    background = MinimalistDarkBg,
    surface = MinimalistDarkSurface,
    surfaceVariant = MinimalistDarkSurfaceVariant,
    outline = MinimalistDarkBorder
)

private val LightColorScheme = lightColorScheme(
    primary = MinimalistPrimary,
    onPrimary = MinimalistOnPrimary,
    primaryContainer = MinimalistPrimaryContainer,
    onPrimaryContainer = MinimalistOnPrimaryContainer,
    secondary = MinimalistSecondary,
    onSecondary = MinimalistOnSecondary,
    background = MinimalistBg,
    surface = MinimalistSurface,
    surfaceVariant = MinimalistSurfaceVariant,
    outline = MinimalistBorder
)

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
