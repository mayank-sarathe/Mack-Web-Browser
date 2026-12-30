package io.github.mackweb.browser.engine.webview

/**
 * Per-tab mute without a WebView API for it: a small page script that mutes every <audio> and <video> element (including ones created later
 * and `new Audio()`), remembers each element's own muted state to restore on unmute, and counts what is really playing. Idempotent.
 * What it keeps is under a name made up for the WebView ([io.github.mackweb.browser.engine.FrameAudio.newName]) and nothing is
 * written on the elements, so a page cannot tell Mack by a fixed name. Sound made with the Web Audio API is counted, suspended and
 * resumed through `wa`, which the document-start script put there ([io.github.mackweb.browser.engine.WebAudioScript]); a WebView
 * too old for document-start scripts has none, and there such sound is not covered.
 */
internal object MuteScript {
    /** [webAudio]: also suspend Web Audio while muted. Not wanted where the WebView's own mute already silences it. */
    fun js(muted: Boolean, name: String, webAudio: Boolean): String = "(function(){var M=$muted,S=$webAudio,N='$name',A=window[N];if(!A||!A.set){" +
        "if(!A){A={};try{Object.defineProperty(window,N,{value:A,writable:true,configurable:true})}catch(e){window[N]=A}}" +
        "A.muted=false;A.els=new Set();A.own=new WeakMap();A.held=[];" +
        "function hush(m){if(A.muted&&!A.own.has(m)){A.own.set(m,m.muted);m.muted=true}}" +
        "function tr(m){A.els.add(m);hush(m)}" +
        "function scan(){document.querySelectorAll('audio,video').forEach(tr)}" +
        "A.set=function(v,s){A.muted=v;scan();A.els.forEach(function(m){if(v)hush(m);else if(A.own.has(m)){m.muted=A.own.get(m);A.own.delete(m)}});" +
        "try{A.wa&&A.wa.mute(v&&s)}catch(e){}};" +
        // Buffering counts: a video that stalls for a moment as the screen locks must still be kept.
        "A.n=function(){var c=0;A.els.forEach(function(m){if(!m.paused&&!m.ended&&m.readyState>0&&!m.muted&&m.volume>0)c++});" +
        "try{if(A.wa)c+=A.wa.n()}catch(e){}return c};" +
        // What the notification's Pause stopped, and nothing else, is what its Play starts again.
        "A.pause=function(){var on=[];A.els.forEach(function(m){if(!m.paused&&!m.ended)on.push(m)});if(on.length)A.held=on;on.forEach(function(m){m.pause()});" +
        "try{A.wa&&A.wa.pause()}catch(e){}};" +
        "A.play=function(){A.held.forEach(function(m){var r=m.play();if(r&&r.catch)r.catch(function(){})});A.held=[];try{A.wa&&A.wa.play()}catch(e){}};" +
        "document.addEventListener('play',function(e){if(e.target&&e.target.tagName)tr(e.target)},true);" +
        "try{new MutationObserver(scan).observe(document.documentElement,{childList:true,subtree:true})}catch(e){}" +
        "var P=HTMLMediaElement.prototype.play;HTMLMediaElement.prototype.play=function(){tr(this);return P.apply(this,arguments)};scan()}" +
        "A.set(M,S)})()"

    /** How many things of the top page are audible now. Before [js] has run there, only Web Audio is known. */
    fun count(name: String): String = "(function(){try{var A=window['$name'];return A?(A.n?A.n():A.wa?A.wa.n():0)|0:0}catch(e){return 0}})()"

    /** Pauses what is playing in the top page that the page's own list of elements does not reach, and Web Audio. */
    fun pause(name: String): String = ask(name, "pause")
    fun resume(name: String): String = ask(name, "play")

    private fun ask(name: String, what: String) = "(function(){try{var A=window['$name'];if(!A)return;if(A.$what)A.$what();else if(A.wa)A.wa.$what()}catch(e){}})()"
}
