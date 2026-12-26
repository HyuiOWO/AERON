package com.aeron.browser

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Carries URLs/text launched from other apps (VIEW data, SEND text) from
 * [MainActivity] into the Compose tree. A StateFlow, not a one-shot var,
 * so warm intents arriving while the app is already running are observed
 * and dispatched exactly like cold-start ones (v0.7.2).
 */
object DeepLinkHandler {
    val pendingUrl = MutableStateFlow<String?>(null)

    /** True when a download-completion notification asked us to open the
     * in-app Downloads screen (v0.7.4 PR3). */
    val pendingDownloads = MutableStateFlow(false)
}
