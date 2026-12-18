package com.aeron.browser.ui

import androidx.navigation.NavHostController
import androidx.navigation.NavOptionsBuilder

/**
 * Navigation helpers shared by every screen.
 *
 * The Browser screen is the NavHost root (start destination). Popping it would
 * leave an empty NavHost and a black screen, so [safePop] only pops when there
 * is somewhere to go back to. [safeNavigate] always uses [launchSingleTop] so
 * rapid taps never stack duplicate screens on top of each other.
 */

/** @return true when the back stack actually had a previous entry to pop. */
fun NavHostController.performSafePop(): Boolean {
    if (previousBackStackEntry == null) return false
    return popBackStack()
}

/**
 * Navigate to [route] using [launchSingleTop] so repeated taps on the same
 * destination do not open stacked copies of the screen.
 */
fun NavHostController.safeNavigate(route: String, builder: NavOptionsBuilder.() -> Unit = {}) {
    navigate(route) {
        launchSingleTop = true
        builder()
    }
}
