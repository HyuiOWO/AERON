package com.aeron.browser.ui.theme

import androidx.compose.ui.unit.dp

/*
 * Shared, non-colour design tokens for AERON.
 *
 * Corner radii and spacing are kept in one place so every screen uses the same
 * visual rhythm. The values follow the brand's compact, rounded, card-based
 * geometry (the same rounding language used by the adaptive launcher icon).
 */

object AERONRadius {
    val Small = 8.dp
    val Medium = 12.dp
    val Large = 16.dp
    val XL = 24.dp
    val Full = 999.dp
}

/**
 * Shared motion durations (ms). Screens pick a tier instead of magic
 * numbers; reduced-motion callers pass 0 / snap() instead.
 */
object AERONMotion {
    const val DurationShort = 150
    const val DurationMedium = 250
    const val DurationLong = 350
}

object AERONSpace {
    val XS = 4.dp
    val S = 8.dp
    val M = 12.dp
    val L = 16.dp
    val XL = 24.dp
    val XXL = 32.dp
}
