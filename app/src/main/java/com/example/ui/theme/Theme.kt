package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val WarmLightColorScheme = lightColorScheme(
    primary = AccentCoral,
    onPrimary = Color.White,
    primaryContainer = AccentCoralContainer,
    onPrimaryContainer = OnAccentCoralContainer,
    secondary = AccentSage,
    onSecondary = Color.White,
    secondaryContainer = AccentSageContainer,
    onSecondaryContainer = OnAccentSageContainer,
    background = WarmLightBg,
    onBackground = WarmOnLightText,
    surface = WarmLightSurface,
    onSurface = WarmOnLightText,
    surfaceVariant = WarmLightCard,
    onSurfaceVariant = WarmOnLightSubtext,
    outlineVariant = WarmOutline,
    error = WarmError,
    onError = Color.White,
    errorContainer = WarmErrorContainer,
    onErrorContainer = OnWarmErrorContainer
)

@Composable
fun NoSignalTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = WarmLightColorScheme,
        typography = Typography,
        content = content
    )
}
