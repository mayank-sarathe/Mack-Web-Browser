package io.github.mackweb.browser.engine

import java.net.URI

/**
 * Google Meet asks the page for Chrome's on-device speech recognition (captions). Android System WebView has no binder for that
 * Mojo interface, so the browser process kills the renderer ("bad Mojo message ... OnDeviceSpeechRecognition") a couple of
 * seconds after the page loads, again and again. The shim below removes the Web Speech API from Meet pages only, so Meet never
 * asks for the missing service; every other site keeps `SpeechRecognition` exactly as the WebView provides it.
 */
object MeetSpeechShim {
    /** The one origin the document-start script is registered for. The WebView matches origins exactly, so iframes of this origin are covered too. */
    const val ORIGIN = "https://meet.google.com"
    val ORIGIN_RULES: Set<String> = setOf(ORIGIN)

    /**
     * Deletes `SpeechRecognition` and `webkitSpeechRecognition` from `window`, so `'SpeechRecognition' in window` and
     * `window.SpeechRecognition` are both false. Only when a property cannot be deleted does it fall back to defining it as undefined.
     */
    const val JS = "(function(){['SpeechRecognition','webkitSpeechRecognition'].forEach(function(k){" +
        "try{delete window[k]}catch(_){}" +
        "try{if(k in window)Object.defineProperty(window,k,{value:undefined,configurable:true,writable:true})}catch(_){}" +
        "})})();"

    /** True for `https://meet.google.com/...` (and the same origin on its default port) and nothing else: not zoom.us, Teams, Jitsi, Webex, lookalikes or other schemes. */
    fun appliesTo(url: String?): Boolean {
        val u = try { URI(url ?: return false) } catch (_: Exception) { return false }
        return u.scheme.equals("https", true) && u.host.equals("meet.google.com", true) && (u.port == -1 || u.port == 443)
    }
}

/**
 * What a tab shows after its renderer died. The dead WebView cannot be reused, so the browser opens a fresh tab in this state at the
 * same place and never reloads on its own: a page that crashes every time would otherwise reload forever and look swallowed.
 */
object CrashRecovery {
    const val HEADING = "This page stopped unexpectedly"
    /** Link scheme of the "Open in another app" button; the tab only honours it for the very URL that crashed. */
    const val EXTERNAL_SCHEME = "mdxext"

    private fun esc(v: String) = v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** Meet is the page known to crash this way, so it gets the hand-off to another app (Google Meet, another browser). */
    fun offersExternal(url: String?): Boolean = url != null && UrlPolicy.isNavigable(url) && MeetSpeechShim.appliesTo(url)

    fun html(url: String?): String {
        val ok = url != null && UrlPolicy.isNavigable(url) && url != UrlPolicy.BLANK
        val reload = if (ok) """<p><a class="b" href="${esc(url!!)}">Reload</a></p>""" else ""
        val external = if (offersExternal(url)) """<p><a class="b s" href="$EXTERNAL_SCHEME:${esc(java.net.URLEncoder.encode(url!!, "UTF-8"))}">Open in another app</a></p>""" else ""
        return """<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
            <title>${esc(HEADING)}</title><body style="font-family:sans-serif;margin:12vh 8vw;color:#1f2430;background:#f6f7fb">
            <style>.b{display:inline-block;padding:10px 22px;border-radius:8px;background:#2563eb;color:#fff;text-decoration:none}.s{background:#e5e7eb;color:#1f2430}</style>
            <h2>${esc(HEADING)}</h2><p>The page's process was stopped. It was not reloaded automatically.</p>$reload$external<p style="color:#666;word-break:break-all">${esc(url ?: "")}</p></body>"""
    }
}
