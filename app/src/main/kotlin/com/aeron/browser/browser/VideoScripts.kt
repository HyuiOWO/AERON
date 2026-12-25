package com.aeron.browser.browser

// JavaScript snippets shared by the probe loop and the fullscreen
// gesture overlay (extracted from TabWebViewManager in v0.7.2 PR2).
// All snippets are exception-swallowing IIFEs: a page without a
// <video> must never break the host app.
internal object VideoScripts {
    // Picks the page's main <video>: the largest currently playing one,
    // else the largest overall. A JS expression, JS-evaluated (no
    // <video> -> null).
    const val PICK_VIDEO_JS =
        "(function(){var vs=document.querySelectorAll('video');" +
            "var best=null,barea=-1,pbest=null,parea=-1;" +
            "for(var i=0;i<vs.length;i++){var v=vs[i];" +
            "var a=(v.videoWidth||0)*(v.videoHeight||0);" +
            "if(a>barea){barea=a;best=v;}" +
            "if(!v.paused&&!v.ended&&a>parea){parea=a;pbest=v;}}" +
            "return pbest||best;})()"

    // Probes the main <video> while fullscreen: returns
    // 'playing|videoWidth|videoHeight' ('' when there is no video).
    const val VIDEO_PROBE_JS =
        "(function(){try{var v=" + PICK_VIDEO_JS + ";if(!v)return '';" +
            "return (!v.paused&&!v.ended)+'|'+v.videoWidth+'|'+v.videoHeight;}catch(e){return '';}})()"

    // Seek the main <video> by [deltaSeconds] (clamped at 0), no-op-safe.
    fun seekJs(deltaSeconds: Int): String {
        val delta = if (deltaSeconds >= 0) "+$deltaSeconds" else "$deltaSeconds"
        return "(function(){try{var v=" + PICK_VIDEO_JS +
            ";if(v){v.currentTime=Math.max(0,v.currentTime" + delta +
            ");}}catch(e){}})()"
    }
}
