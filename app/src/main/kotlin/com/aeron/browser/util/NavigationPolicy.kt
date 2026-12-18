package com.aeron.browser.util

/**
 * The single, well-defined decision for a system Back press. Kept free of any
 * Android types so it can be unit-tested on the JVM.
 *
 * Order (see task spec for v0.4.1, Group C):
 *   1. an expanded address bar collapses first;
 *   2. if on a web page AND the WebView can go back -> go back;
 *   3. if on a web page -> return to Home;
 *   4. if already on Home -> minimise the app.
 */
enum class BackAction {
    COLLAPSE_ADDRESS_BAR,
    GO_BACK,
    GO_HOME,
    MINIMIZE_APP,
}

fun decideBackAction(
    addressBarExpanded: Boolean,
    canGoBack: Boolean,
    onHome: Boolean,
): BackAction = when {
    addressBarExpanded -> BackAction.COLLAPSE_ADDRESS_BAR
    canGoBack -> BackAction.GO_BACK
    !onHome -> BackAction.GO_HOME
    else -> BackAction.MINIMIZE_APP
}
