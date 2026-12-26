package com.aeron.browser.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Light theme — used when the user picks "Sáng" or the system is light.
private val LightColorScheme =
    lightColorScheme(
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
        outline = LightOutline,
        error = AERONDanger,
    )

// "Dark" — near-black surfaces (the soft OLED-friendly default for non-AMOLED screens).
private val DarkColorScheme =
    darkColorScheme(
        primary = AERONAccent,
        onPrimary = AERONBlack,
        primaryContainer = AERONAccentContainer,
        onPrimaryContainer = AERONAccent,
        background = AERONBackground,
        onBackground = AERONOnSurface,
        surface = AERONBackground,
        onSurface = AERONOnSurface,
        surfaceVariant = AERONSurfaceVariant,
        onSurfaceVariant = AERONOnSurfaceMuted,
        outline = AERONOutline,
        error = AERONDanger,
    )

// True AMOLED — pure-black background for maximum contrast and battery savings.
private val AMOLEDColorScheme =
    darkColorScheme(
        primary = AERONAccent,
        onPrimary = AERONBlack,
        primaryContainer = AERONAccentContainer,
        onPrimaryContainer = AERONAccent,
        background = AERONBlack,
        onBackground = AERONOnSurface,
        surface = AERONBlack,
        onSurface = AERONOnSurface,
        surfaceVariant = AERONAmoledSurfaceVariant,
        onSurfaceVariant = AERONOnSurfaceMuted,
        outline = AERONOutline,
        error = AERONDanger,
    )

// Material 3 shape scale bound to the AERON radius tokens so component
// defaults (buttons, fields, dialogs, sheets) follow the same geometry
// as the hand-built cards and pills.
private val AERONShapes =
    Shapes(
        extraSmall = RoundedCornerShape(AERONRadius.Small),
        small = RoundedCornerShape(AERONRadius.Medium),
        medium = RoundedCornerShape(AERONRadius.Large),
        large = RoundedCornerShape(AERONRadius.XL),
        extraLarge = RoundedCornerShape(AERONRadius.XL),
    )

/**
 * AERON theme.
 *
 * @param darkTheme whether to present a dark (vs light) colour scheme.
 * @param amoled when [darkTheme] is true, force a pure-black AMOLED background
 *   instead of the near-black "Dark" surface.
 */
@Composable
fun AERONTheme(darkTheme: Boolean = isSystemInDarkTheme(), amoled: Boolean = false, content: @Composable () -> Unit) {
    val colorScheme =
        when {
            !darkTheme -> LightColorScheme
            amoled -> AMOLEDColorScheme
            else -> DarkColorScheme
        }
    MaterialTheme(
        colorScheme = colorScheme,
        typography = AERONTypography,
        shapes = AERONShapes,
        content = content,
    )
}
