package io.github.mackdex.browser.engine

/**
 * Data Saver / Fast Browse (default OFF). What it does, and only this:
 * - sends `Save-Data: on` with main-frame navigations (WebView cannot add a header to sub-resources),
 * - makes `navigator.connection.saveData` true so sites that check it in script serve lighter pages,
 * - sets `loading="lazy"` on images, `preload="none"` on video/audio and stops autoplay that no tap asked for.
 * It never blocks a request, so CAPTCHAs, icons and layouts keep working.
 */
object DataSaver {
    const val DEFAULT_ON = false
    const val HEADER = "Save-Data"

    /** Extra request headers for a main-frame navigation. Empty when the mode is off. */
    fun headers(on: Boolean): Map<String, String> = if (on) mapOf(HEADER to "on") else emptyMap()

    /** A link tap that the page started should be re-issued with [HEADER]: GET to http(s), not a redirect step, not already tagged. */
    fun shouldTag(on: Boolean, url: String, method: String?, isRedirect: Boolean, requestHeaders: Map<String, String>): Boolean {
        if (!on || isRedirect) return false
        if (!method.equals("GET", true)) return false
        if (!(url.startsWith("https://", true) || url.startsWith("http://", true))) return false
        return requestHeaders.none { it.key.equals(HEADER, true) }
    }

    /** Document-start script. Empty string when off, so nothing is injected into any page. */
    fun script(on: Boolean): String = if (on) SCRIPT else ""

    private const val SCRIPT = "try{(function(){" +
        "try{var P=(window.NetworkInformation&&NetworkInformation.prototype)||(navigator.connection&&Object.getPrototypeOf(navigator.connection));" +
        "if(P)Object.defineProperty(P,'saveData',{get:function(){return true},configurable:true})}catch(e){}" +
        "function ua(){try{return navigator.userActivation&&navigator.userActivation.hasBeenActive}catch(e){return false}}" +
        "function fix(n){if(!n||n.nodeType!==1)return;var t=n.tagName;" +
        "if(t==='IMG'){if(!n.hasAttribute('loading')&&n.getAttribute('fetchpriority')!=='high')n.setAttribute('loading','lazy')}" +
        "else if(t==='VIDEO'||t==='AUDIO'){if(!ua()){n.setAttribute('preload','none');n.removeAttribute('autoplay');n.autoplay=false}}" +
        "if(n.querySelectorAll){var l=n.querySelectorAll('img:not([loading]),video,audio');for(var i=0;i<l.length;i++)fix(l[i])}}" +
        "var mo=new MutationObserver(function(ms){for(var i=0;i<ms.length;i++){var a=ms[i].addedNodes;for(var j=0;j<a.length;j++)fix(a[j])}});" +
        "mo.observe(document,{childList:true,subtree:true});" +
        "document.addEventListener('play',function(e){var m=e.target;if(m&&(m.tagName==='VIDEO'||m.tagName==='AUDIO')&&!ua()){try{m.pause()}catch(x){}}},true);" +
        "})()}catch(e){}"
}
