package com.aeron.browser.browser

import android.content.Intent
import android.graphics.Bitmap
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

// Chromium net error codes returned by WebResourceError.errorCode. These
// are not exposed as named constants on android.webkit.WebViewClient.
//   -3 = ERR_ABORTED        (navigation aborted / superseded by another request)
//   -2 = ERR_USER_CANCELLED (navigation cancelled, e.g. by the app)
private const val ERR_ABORTED = -3
private const val ERR_USER_CANCELLED = -2

// Per-tab WebViewClient (v0.6.2 adblock + cosmetic filtering, extracted
// in v0.7.2 PR2): the main frame is never intercepted; shouldIntercept
// runs on a BACKGROUND thread and must never touch the WebView — it reads
// the thread-safe pageUrls map the facade maintains on main.
class AeronWebViewClient(
    private val tabId: String,
    private val context: android.content.Context,
    private val pageUrls: ConcurrentHashMap<String, String>,
    private val events: () -> TabWebViewManager.BrowserEvents?,
    private val host: Host,
) : WebViewClient() {
    interface Host {
        // Attach the cosmetic-filtering bridge observer for this tab.
        fun attachCosmetic(tabId: String, view: WebView)

        // Drop a dead WebView (renderer gone) from the facade's map.
        fun removeWebView(tabId: String)
    }
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            // NOTE: WebView does not reliably expose the initiator/source URL or
            // resource type for sub-resource requests. We use the page's current
            // URL as the source and "other" as the type — this catches the vast
            // majority of third-party ad/tracker domains but is not perfect
            // (see README "Known limitations"). Service-worker fetches and some
            // preloaded requests are not observable here at all.
            //
            // The MAIN FRAME is never intercepted: blocking it would blank the
            // page, and the page itself always uses its own URL as the source.
            if (request.isForMainFrame) return null
            if (!AdblockManager.adblockEnabled) return null
            val url = request.url.toString()
            // IMPORTANT: shouldInterceptRequest runs on a background thread, so
            // we must NOT touch the WebView (view.url would throw
            // CalledFromWrongThreadException / crash the app). Use the
            // thread-safe page URL captured on the main thread instead.
            val source = pageUrls[tabId] ?: url
            val headers = request.requestHeaders
            val type =
                AdblockManager.guessType(
                    url,
                    headers.entries
                        .firstOrNull {
                            it.key.equals("Accept", true)
                        }?.value ?: "",
                    request.isForMainFrame,
                    headers.keys.any { it.equals("X-Requested-With", true) },
                )
            return if (AdblockManager.shouldBlock(url, source, type)) {
                WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
            } else {
                null
            }
        }

        // Cosmetic filtering (v0.6.2): Rust returns the hide-selector CSS for
        // the page; inject it as a managed <style> (idempotent per document).
        private fun injectCosmetic(view: WebView, url: String?) {
            val css =
                if (url.isNullOrBlank() ||
                    !url.startsWith("http") ||
                    !AdblockManager.adblockEnabled
                ) {
                    ""
                } else {
                    AdblockManager.cosmeticCss(url)
                }
            ; if (css.isEmpty()) return
            val esc =
                css
                    .replace("\\", "\\\\")
                    .replace("'", "\\'")
                    .replace("\n", "\\n")
                    .replace("\r", "")
            view.evaluateJavascript(
                "(function(){var s=document.getElementById('aeron-cosmetic');" +
                    "if(!s){s=document.createElement('style');s.id='aeron-cosmetic';" +
                    "(document.head||document.documentElement).appendChild(s);}" +
                    "s.textContent='$esc';})()",
                null,
            )
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            url?.let {
                pageUrls[tabId] = it
                events()?.onPageStarted(tabId, it)
                injectCosmetic(view, it)
                host.attachCosmetic(tabId, view)
            }
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
            // Fires when the URL changes WITHOUT a full reload (SPA history
            // pushes, fragment changes, etc.). Keep the address bar in sync.
            url?.let {
                pageUrls[tabId] = it
                events()?.onUrlChanged(tabId, it)
                injectCosmetic(view, it)
            }
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            // The renderer (a separate process) crashed or was killed. Returning
            // true tells WebView we handled it, so the host app is NOT torn down.
            // We drop the dead WebView from our maps; the UI recreates a fresh
            // one (see BrowserViewModel.onRenderProcessGone).
            host.removeWebView(tabId)
            pageUrls.remove(tabId)
            events()?.onRenderProcessGone(tabId)
            return true
        }

        override fun onPageFinished(view: WebView, url: String?) {
            url?.let {
                events()?.onPageFinished(tabId, it)
                injectCosmetic(view, it)
            }
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!request.isForMainFrame) return
            val code = error.errorCode
            // ERR_ABORTED (-3) / ERR_USER_CANCELLED (-2) are not real failures
            // (a navigation aborted or replaced by another). Do NOT show the
            // error overlay for them.
            if (code == ERR_ABORTED || code == ERR_USER_CANCELLED) return
            events()?.onError(tabId)
        }

        // NOTE: we intentionally do NOT override onReceivedSslError. The default
        // WebViewClient implementation cancels the load on any SSL error, which
        // is exactly the behaviour we want (never ignore invalid certificates).
        // The android.webkit.SslError type is not resolvable against the compile
        // SDK used here, so overriding the method (which references SslError)
        // would fail to compile.

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val uri = request.url
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            // http(s) navigations are handled by the WebView itself.
            if (scheme == "http" || scheme == "https") return false
            // External / app schemes (tel:, mailto:, sms:, intent:, market:, …):
            // hand the URL to another app if one can handle it.
            val intent =
                Intent(Intent.ACTION_VIEW, uri).apply {
                    // The manager only holds the application Context, so launching an
                    // activity from here requires this flag.
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            return try {
                if (intent.resolveActivity(context.packageManager) != null) {
                    context.startActivity(intent)
                }
                // Whether we launched it or it's an unknown scheme, we "handle"
                // it so the WebView never shows an error page for it.
                true
            } catch (_: Exception) {
                true
            }
        }
    }
