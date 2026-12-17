package com.aeron.browser.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColorScheme = darkColorScheme(
    primary = AERONAccent,
    onPrimary = AERONBlack,
    primaryContainer = AERONAccentContainer,
    onPrimaryContainer = AERONAccent,
    background = AERONBlack,
    onBackground = AERONOnSurface,
    surface = AERONSurface,
    onSurface = AERONOnSurface,
    surfaceVariant = AERONSurfaceVariant,
    onSurfaceVariant = AERONOnSurfaceMuted,
    outline = AERONSurfaceElevated,
    error = AERONDanger,
)

private val LightColorScheme = lightColorScheme(
    primary = LightAccent,
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = AERONAccentContainer,
    onPrimaryContainer = LightAccent,
    background = LightBackground,
    onBackground = LightOnSurface,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceMuted,
    outline = LightSurfaceVariant,
    error = AERONDanger,
)

/**
 * AERON theme. Defaults to a dark / AMOLED presentation; the dark flag is
 * supplied by the settings (SYSTEM / LIGHT / DARK) at the call site.
 */
@Composable
fun AERONTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
        typography = AERONTypography,
        content = content,
    )
}
