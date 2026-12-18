package com.aeron.browser.util

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Unit tests for the system-Back decision (Group C / v0.4.1). This is the pure
 * navigation policy that the UI drives; keeping it Android-free lets it run on
 * the JVM as part of `testDebugUnitTest`.
 */
class NavigationPolicyTest {

    @Test
    fun `expanded address bar collapses first regardless of page state`() {
        // Whatever the web state, an open address bar must collapse before anything else.
        assertEquals(
            BackAction.COLLAPSE_ADDRESS_BAR,
            decideBackAction(addressBarExpanded = true, canGoBack = true, onHome = false),
        )
        assertEquals(
            BackAction.COLLAPSE_ADDRESS_BAR,
            decideBackAction(addressBarExpanded = true, canGoBack = false, onHome = true),
        )
    }

    @Test
    fun `on web page with history goes back`() {
        assertEquals(
            BackAction.GO_BACK,
            decideBackAction(addressBarExpanded = false, canGoBack = true, onHome = false),
        )
    }

    @Test
    fun `on web page at top of history goes home`() {
        // No back history but still a web page -> return to Home.
        assertEquals(
            BackAction.GO_HOME,
            decideBackAction(addressBarExpanded = false, canGoBack = false, onHome = false),
        )
    }

    @Test
    fun `on home minimises the app`() {
        // Already at Home with nothing to go back to -> minimise (no crash, no black screen).
        assertEquals(
            BackAction.MINIMIZE_APP,
            decideBackAction(addressBarExpanded = false, canGoBack = false, onHome = true),
        )
    }

    @Test
    fun `pressing back repeatedly from a web page ends on home then minimises`() {
        // Simulate a stack with one back entry, then exhaust it.
        assertEquals(
            BackAction.GO_BACK,
            decideBackAction(addressBarExpanded = false, canGoBack = true, onHome = false),
        )
        // After the last goBack the page is still a web page with no further history.
        assertEquals(
            BackAction.GO_HOME,
            decideBackAction(addressBarExpanded = false, canGoBack = false, onHome = false),
        )
        // Now on Home: any further Back press minimises instead of popping the
        // root destination (which previously caused the black screen).
        assertEquals(
            BackAction.MINIMIZE_APP,
            decideBackAction(addressBarExpanded = false, canGoBack = false, onHome = true),
        )
    }
}
