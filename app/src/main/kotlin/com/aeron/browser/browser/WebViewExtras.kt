package com.aeron.browser.browser

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Message
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

// Generic cosmetic filtering + popup guard (v0.6.3 PR2), split out of
// TabWebViewManager so the manager stays a thin WebView host:
//
//  - CosmeticInjector: injects a small collector script at page start. The
//    script gathers the class/id vocabulary of the live DOM (plus a
//    MutationObserver for late-added nodes) and hands it over a
//    @JavascriptInterface bridge (background JavaBridge thread) to Rust
//    `cosmetic_generic_css`, which answers with hide CSS for the generic
//    ##class / ##id rules that actually apply (the bulk of EasyList/ABPVN
//    cosmetic rules are generic class/id selectors). The CSS is applied
//    back on the main thread into <style id="aeron-cosmetic-generic">.
//    Skipped for whitelisted pages and when cosmetic filtering is off.
//
//  - PopupGuard: WebChromeClient.onCreateWindow backing logic. A throwaway
//    WebView is created for the popup window; its first started URL is
//    judged by the Rust popup decision (toggle + user gesture + $popup
//    rules). Blocked popups are destroyed and reported to the UI; allowed
//    ones navigate the parent tab (a deliberate simplification: popups do
//    not open separate tabs).
internal class CosmeticInjector(
    private val pageUrlOf: (String) -> String?,
    private val mainHandler: Handler,
) {
    private val webViews = ConcurrentHashMap<String, WebView>()

    private inner class Bridge(
        private val tabId: String,
    ) {
        @JavascriptInterface
        fun onClasses(
            classes: String,
            ids: String,
        ) {
            try {
                onPageClasses(tabId, classes, ids)
            } catch (t: Throwable) {
                Log.e(TAG, "cosmetic bridge failed", t)
            }
        }
    }

    fun bridge(tabId: String): Any = Bridge(tabId)

    /** Main-thread entry (WebViewClient.onPageStarted). */
    fun attach(
        tabId: String,
        wv: WebView,
    ) {
        try {
            webViews[tabId] = wv
            if (!AdblockManager.cosmeticEnabledNow()) return
            val url = pageUrlOf(tabId) ?: return
            if (AdblockManager.isWhitelisted(url)) return
            wv.evaluateJavascript(BOOTSTRAP) {}
        } catch (t: Throwable) {
            Log.e(TAG, "cosmetic attach failed", t)
        }
    }

    fun detach(tabId: String) {
        webViews.remove(tabId)
    }

    private fun onPageClasses(
        tabId: String,
        classes: String,
        ids: String,
    ) {
        // JavaBridge background thread: Rust + string work only; applying
        // the style is posted back to the main thread.
        try {
            val url = pageUrlOf(tabId) ?: return
            if (!AdblockManager.cosmeticEnabledNow() || AdblockManager.isWhitelisted(url)) return
            val cls = classes.split(' ').filter { it.length in 1..128 }.take(800)
            val idl = ids.split(' ').filter { it.length in 1..128 }.take(800)
            if (cls.isEmpty() && idl.isEmpty()) return
            val css = AdblockManager.cosmeticGenericCss(url, cls, idl)
            if (css.isEmpty()) return
            mainHandler.post {
                try {
                    webViews[tabId]?.evaluateJavascript(applyJs(css)) {}
                } catch (t: Throwable) {
                    Log.e(TAG, "cosmetic apply failed", t)
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "cosmetic collect failed", t)
        }
    }

    private fun applyJs(css: String): String =
        "(function(css){try{var el=document.getElementById('aeron-cosmetic-generic');" +
            "if(!el){el=document.createElement('style');el.id='aeron-cosmetic-generic';" +
            "(document.head||document.documentElement).appendChild(el);}" +
            "if(el.textContent!==css)el.textContent=css;}catch(e){}})(" + JSONObject.quote(css) + ")"

    private companion object {
        const val TAG = "CosmeticInjector"

        // Collector bootstrap: debounced (250 ms) DOM scans driven by a
        // MutationObserver, at most 24 rounds, vocabulary capped to match
        // the bridge-side limits. Reports via AERONCosmeticBridge.
        const val BOOTSTRAP =
            "(function(){if(window.__aeronCos)return;window.__aeronCos=1;var t=null,n=0,obs=null;" +
                "function collect(){try{var cs={},is={},els=document.querySelectorAll('[class],[id]');" +
                "for(var i=0;i<els.length&&i<4000;i++){var e=els[i];if(e.id)is[e.id]=1;" +
                "var c=e.className;if(typeof c==='string'){var p=c.split(/\\s+/);" +
                "for(var j=0;j<p.length;j++){if(p[j])cs[p[j]]=1;}}}" +
                "var b=window.AERONCosmeticBridge;if(b){b.onClasses(Object.keys(cs).slice(0,800).join(' ')," +
                "Object.keys(is).slice(0,800).join(' '));}}catch(e){}}" +
                "function schedule(){if(n>=24){if(obs)obs.disconnect();return;}clearTimeout(t);" +
                "t=setTimeout(function(){n++;collect();},250);}" +
                "try{obs=new MutationObserver(schedule);" +
                "if(document.documentElement)obs.observe(document.documentElement," +
                "{childList:true,subtree:true});}catch(e){}" +
                "document.addEventListener('DOMContentLoaded',function(){setTimeout(collect,50);});" +
                "setTimeout(collect,300);setTimeout(collect,900);setTimeout(collect,2200);})();"
    }
}

internal object PopupGuard {
    private const val TAG = "PopupGuard"
    private val allowOnceTabs = ConcurrentHashMap.newKeySet<String>()

    fun allowOnce(tabId: String) {
        allowOnceTabs.add(tabId)
    }

    /**
     * Backs WebChromeClient.onCreateWindow. Returns false (no window) on any
     * failure. The popup's first started URL decides: blocked popups are
     * destroyed and reported via [onBlocked]; allowed ones navigate the
     * parent tab to the target and the popup is destroyed.
     */
    fun handle(
        context: Context,
        tabId: String,
        parent: WebView,
        isUserGesture: Boolean,
        resultMsg: Message,
        onBlocked: (String) -> Unit,
    ): Boolean {
        return try {
            val popup = WebView(context)
            popup.settings.javaScriptEnabled = true
            popup.webViewClient =
                object : WebViewClient() {
                    override fun onPageStarted(
                        v: WebView,
                        url: String?,
                        favicon: Bitmap?,
                    ) {
                        val target = url ?: ""
                        try {
                            val allowedOnce = allowOnceTabs.remove(tabId)
                            val blocked =
                                !allowedOnce &&
                                    AdblockManager.shouldBlockPopup(target, parent.url ?: "", isUserGesture)
                            runCatching { v.destroy() }
                            if (blocked) {
                                onBlocked(target)
                            } else if (target.isNotBlank()) {
                                parent.loadUrl(target)
                            }
                        } catch (t: Throwable) {
                            Log.e(TAG, "popup start failed", t)
                            runCatching { v.destroy() }
                        }
                    }
                }
            val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
            transport.webView = popup
            resultMsg.sendToTarget()
            true
        } catch (t: Throwable) {
            Log.e(TAG, "onCreateWindow failed", t)
            false
        }
    }
}
