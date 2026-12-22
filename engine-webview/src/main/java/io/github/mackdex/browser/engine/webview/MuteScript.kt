package io.github.mackdex.browser.engine.webview

/**
 * Per-tab mute without a WebView API for it: a small page script that mutes every <audio> and <video> element (including ones created later
 * and `new Audio()`), remembers each element's own muted state to restore on unmute, and counts what is really playing. Idempotent.
 * Limit: sound produced only through the Web Audio API is not covered.
 */
internal object MuteScript {
    fun js(muted: Boolean): String = "(function(){var M=$muted;var A=window.__mdxAudio;if(!A){A=window.__mdxAudio={muted:false,els:new Set()};" +
        "function tr(m){A.els.add(m);if(A.muted&&!m.__mdxm){m.__mdxm=1;m.__mdxo=m.muted;m.muted=true}}" +
        "function scan(){document.querySelectorAll('audio,video').forEach(tr)}" +
        "A.set=function(v){A.muted=v;scan();A.els.forEach(function(m){if(v){if(!m.__mdxm){m.__mdxm=1;m.__mdxo=m.muted;m.muted=true}}else if(m.__mdxm){m.muted=m.__mdxo;m.__mdxm=0}})};" +
        "A.n=function(){var c=0;A.els.forEach(function(m){if(!m.paused&&!m.ended&&m.readyState>2&&!m.muted&&m.volume>0)c++});return c};" +
        "document.addEventListener('play',function(e){if(e.target&&e.target.tagName)tr(e.target)},true);" +
        "try{new MutationObserver(scan).observe(document.documentElement,{childList:true,subtree:true})}catch(e){}" +
        "var P=HTMLMediaElement.prototype.play;HTMLMediaElement.prototype.play=function(){tr(this);return P.apply(this,arguments)};scan()}" +
        "A.set(M)})()"
}
