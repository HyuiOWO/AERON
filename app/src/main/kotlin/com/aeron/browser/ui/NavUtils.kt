package com.aeron.browser.ui

import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import androidx.navigation.NavOptionsBuilder

/**
 * Navigation helpers shared by every screen.
 *
 * The Browser screen is the NavHost root (start destination). Popping it would
 * leave an empty NavHost and a black screen, so [safePop] only pops when there
 * is somewhere to go back to. [safeNavigate] always uses [launchSingleTop] so
 * rapid taps never stack duplicate screens on top of each other.
 *
 * @return true when the back stack actually had a previous entry to pop.
 */
fun NavHostController.performSafePop(): Boolean {
    if (previousBackStackEntry == null) return false
    return popBackStack()
}

/**
 * Navigate to [route] using [launchSingleTop] so repeated taps on the same
 * destination do not open stacked copies of the screen.
 */
fun NavHostController.safeNavigate(
    route: String,
    builder: NavOptionsBuilder.() -> Unit = {},
) {
    navigate(route) {
        launchSingleTop = true
        builder()
    }
}

/**
 * True when the user enabled the system "remove animations" / reduced-motion
 * setting (animator duration scale = 0, as in Developer options or
 * Accessibility settings). Compose animations should then run instantly
 * (duration 0) instead of 200–300 ms.
 */
@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    }
}
