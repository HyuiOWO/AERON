package com.aeron.browser.browser

// JavaScript snippets shared by the probe loop, PiP controller and the
// fullscreen gesture overlay (extracted from TabWebViewManager in
// v0.7.2 PR2; behavior unchanged). All snippets are exception-swallowing
// IIFEs: a page without a <video> must never break the host app.
internal object VideoScripts {
    // Picks the page's main <video>: the largest currently playing one, else
    // the largest overall (inline players, PiP fallback and controls all use
    // the same choice, v0.7.2). A JS expression, JS-evaluated (no <video> ->
    // null).
    const val PICK_VIDEO_JS =
        "(function(){var vs=document.querySelectorAll('video');" +
            "var best=null,barea=-1,pbest=null,parea=-1;" +
            "for(var i=0;i<vs.length;i++){var v=vs[i];" +
            "var a=(v.videoWidth||0)*(v.videoHeight||0);" +
            "if(a>barea){barea=a;best=v;}" +
            "if(!v.paused&&!v.ended&&a>parea){parea=a;pbest=v;}}" +
            "return pbest||best;})()"

    // Probes the main <video> while fullscreen or inline-pip-armed: returns
    // 'playing|videoWidth|videoHeight' ('' when there is no video).
    const val VIDEO_PROBE_JS =
        "(function(){try{var v=" + PICK_VIDEO_JS + ";if(!v)return '';" +
            "return (!v.paused&&!v.ended)+'|'+v.videoWidth+'|'+v.videoHeight;}catch(e){return '';}})()"

    // Pause every <video> on the page (PiP closed).
    const val PAUSE_VIDEO_JS =
        "(function(){try{document.querySelectorAll('video').forEach(function(v){v.pause();});}catch(e){}})()"

    // Toggle the main <video>; returns 'playing' | 'paused' | '' (no video).
    const val TOGGLE_VIDEO_JS =
        "(function(){try{var v=" + PICK_VIDEO_JS + ";if(!v)return '';" +
            "if(v.paused){var p=v.play();if(p&&p.catch)p.catch(function(){});}else{v.pause();}" +
            "return v.paused?'paused':'playing';}catch(e){return '';}})()"

    // Video-only PiP presentation (v0.7.2 fallback): the main <video> fills the
    // viewport over a black page; the element's previous inline style is kept
    // in data-aeron-orig so exit can restore it exactly.
    const val VIDEO_ONLY_PIP_JS =
        "(function(){try{var v=" + PICK_VIDEO_JS + ";if(!v)return 'none';" +
            "if(document.getElementById('aeron-pip-style'))return 'ok';" +
            "v.dataset.aeronOrig=v.style.cssText;" +
            "v.setAttribute('data-aeron-pip','1');" +
            "var st=document.createElement('style');st.id='aeron-pip-style';" +
            "st.textContent='html,body{background:#000!important;margin:0!important;" +
            "padding:0!important}body *{visibility:hidden}" +
            "video[data-aeron-pip=\"1\"]{visibility:visible!important;position:fixed!important;" +
            "left:0!important;top:0!important;width:100vw!important;height:100vh!important;" +
            "object-fit:contain!important;background:#000!important;z-index:2147483647!important}';" +
            "(document.head||document.documentElement).appendChild(st);return 'ok';" +
            "}catch(e){return 'err';}})()"

    // Undo VIDEO_ONLY_PIP_JS: drop the style sheet, restore inline styles.
    const val VIDEO_ONLY_RESTORE_JS =
        "(function(){try{" +
            "var st=document.getElementById('aeron-pip-style');if(st)st.remove();" +
            "var vs=document.querySelectorAll('video[data-aeron-pip]');" +
            "vs.forEach(function(v){if(v.dataset.aeronOrig!==undefined){v.style.cssText=v.dataset.aeronOrig;}" +
            "v.removeAttribute('data-aeron-pip');});}catch(e){}})()"

    // Seek the main <video> by [deltaSeconds] (clamped at 0), no-op-safe.
    fun seekJs(deltaSeconds: Int): String {
        val delta = if (deltaSeconds >= 0) "+$deltaSeconds" else "$deltaSeconds"
        return "(function(){try{var v=" + PICK_VIDEO_JS +
            ";if(v){v.currentTime=Math.max(0,v.currentTime" + delta +
            ");}}catch(e){}})()"
    }
}
