package com.aeron.browser

/**
 * Carries a URL launched via the Android VIEW intent (e.g. clicking a link in
 * another app) from [MainActivity] into the Compose tree.
 */
object DeepLinkHandler {
    var pendingUrl: String? = null
}
