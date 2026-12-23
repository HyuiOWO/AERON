package com.aeron.browser.ui

/** Navigation destinations used by the Jetpack Compose NavHost. */
sealed class Screen(
    val route: String,
) {
    object Browser : Screen("browser")

    object Tabs : Screen("tabs")

    object History : Screen("history")

    object Bookmarks : Screen("bookmarks")

    object Settings : Screen("settings")

    object Adblock : Screen("adblock")

    object Whitelist : Screen("whitelist")

    object Downloads : Screen("downloads")

    object About : Screen("about")

    object Cache : Screen("cache")
}
