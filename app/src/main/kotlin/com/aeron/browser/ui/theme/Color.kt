package com.aeron.browser.ui.theme

import androidx.compose.ui.graphics.Color

/*
 * AERON shared colour palette.
 *
 * The brand logo is monochrome: a pure-black canvas with a white / grey mark.
 * The palette extracted from it is therefore a neutral black / white / grey
 * scale. The teal accent is kept as a *functional* highlight (primary actions,
 * links, the blocked-ads shield badge) and is intentionally NOT derived from the
 * logo — it is the one hue that tells the eye "this is interactive".
 */

// --- Accent (functional highlight, not from the logo) ---
val AERONAccent = Color(0xFF19E3C2)        // mint / teal
val AERONAccentDark = Color(0xFF0FA890)
val AERONAccentContainer = Color(0xFF103B36)
val AERONDanger = Color(0xFFE5534B)
val AERONWarning = Color(0xFFE5A53B)

// --- Neutral dark / AMOLED scale (greys extracted from the logo) ---
val AERONBlack = Color(0xFF000000)         // pure black — AMOLED background
val AERONBackground = Color(0xFF0B0B0D)    // near-black — "Dark" background & surface
val AERONSurfaceVariant = Color(0xFF16181D)
val AERONSurfaceElevated = Color(0xFF1F2228)
val AERONOnSurface = Color(0xFFE6E8EC)
val AERONOnSurfaceMuted = Color(0xFF9AA0A8)
val AERONOutline = Color(0xFF2A2E36)

// A surface that still reads against a pure-black AMOLED background (cards, sheets).
val AERONAmoledSurfaceVariant = Color(0xFF101216)

// --- Light scale ---
val LightBackground = Color(0xFFF7F8FA)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceVariant = Color(0xFFEDEFF2)
val LightOnSurface = Color(0xFF1A1C1F)
val LightOnSurfaceMuted = Color(0xFF5A6068)
val LightOutline = Color(0xFFD7DBE0)
val LightAccent = Color(0xFF0C9C86)
