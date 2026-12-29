package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.PipChrome
import org.json.JSONArray

/**
 * Video that leaves the page: full-screen (the engine hands over a custom view) and Picture-in-Picture. It polls the current page for a
 * playing video, keeps [PipChrome] (pure, tested) up to date, and tells the chrome to hide itself while the window is a PiP window.
 * Inline video has no full-screen view to float, so for PiP the page's own video is stretched to fill the viewport (and put back after).
 */
class MediaController(private val model: TabsModel, private val host: BrowserHost, private val signals: UiSignals) {
    val state = PipChrome()
    private var width = 16; private var height = 9
    var onChromeVisible: (Boolean) -> Unit = {}
    private var stretched = false

    /** Called a few times a second from the chrome's ticker. */
    fun tick() {
        val tab = model.current ?: run { state.videoPlaying = false; return }
        if (tab.isSleeping) return
        tab.evaluate(MediaScript.PROBE) { r ->
            val a = try { if (r == null || r == "null") null else JSONArray(r) } catch (_: Exception) { null }
            state.videoPlaying = a != null && a.optInt(0) == 1
            if (a != null && a.optInt(1) > 0 && a.optInt(2) > 0) { width = a.optInt(1); height = a.optInt(2) }
        }
    }

    fun setFullscreenVideo(on: Boolean) { state.fullscreenVideo = on }

    val canEnterPip get() = state.canEnter

    /** The PiP command (menu, Ctrl+Alt+P, the button on the full-screen video). */
    fun enterPip(): Boolean {
        if (!state.canEnter) { signals.toast(signals.words(R.string.play_video_first)); return false }
        return host.enterPictureInPicture(width, height).also { if (!it) signals.toast(signals.words(R.string.pip_unavailable)) }
    }

    /**
     * While the whole screen is shared a floating window would be in the picture, so none opens. While a single other app
     * is shared, Android captures only that app, so the meeting floats for the user and viewers never see it.
     */
    var sharingScreen: () -> Boolean = { false }
    var sharingOneApp: () -> Boolean = { false }

    fun floatOverSharedApp() { host.enterPictureInPicture(width, height) }

    /** Activity.onUserLeaveHint: Home or app switch while a video plays. */
    fun onUserLeaveHint() {
        val float = if (sharingScreen()) sharingOneApp() else state.shouldAutoEnter || (state.fullscreenVideo && state.videoPlaying)
        if (float) host.enterPictureInPicture(width, height)
    }

    fun onPipChanged(on: Boolean) {
        state.onPipChanged(on)
        val tab = model.current
        if (on && !state.fullscreenVideo && tab != null) { stretched = true; tab.runScript(MediaScript.STRETCH) }
        else if (!on && stretched) { stretched = false; tab?.runScript(MediaScript.RESTORE) }
        onChromeVisible(!on)
    }
}

/** Page-side helpers for [MediaController]. Nothing here is exposed to the page: it is plain script run by the browser. */
object MediaScript {
    /** [playing 0/1, videoWidth, videoHeight] of the biggest playing video, or the first video; null without any. */
    const val PROBE = """(function(){var v=[].slice.call(document.querySelectorAll('video'));if(!v.length)return null;
        var p=v.filter(function(x){return !x.paused&&!x.ended&&x.readyState>2});var t=(p[0]||v[0]);return [p.length?1:0,t.videoWidth|0,t.videoHeight|0]})()"""

    const val STRETCH = """(function(){var v=[].slice.call(document.querySelectorAll('video')).filter(function(x){return !x.paused})[0];if(!v||window.__mdxPip)return;
        var s=v.getAttribute('style');window.__mdxPip={v:v,s:s,c:v.controls};
        v.style.cssText=(s||'')+';position:fixed!important;left:0!important;top:0!important;width:100vw!important;height:100vh!important;max-width:none!important;max-height:none!important;z-index:2147483647!important;background:#000!important;object-fit:contain!important';
        window.__mdxPipBody=document.documentElement.style.overflow;document.documentElement.style.overflow='hidden'})()"""

    /**
     * The notification's Pause and Stop, and Play: only what Pause stopped is started again. This is the document's own elements;
     * the engine's pauseMedia, always called with it, takes the ones outside the document (new Audio()), Web Audio and frames.
     */
    const val PAUSE = """(function(){var l=Array.from(document.querySelectorAll('audio,video'));
        var p=l.filter(function(m){return !m.paused&&!m.ended});if(p.length)window.__mdxBg=p;p.forEach(function(m){m.pause()})})()"""

    const val RESUME = """(function(){(window.__mdxBg||[]).forEach(function(m){var r=m.play();if(r&&r.catch)r.catch(function(){})})})()"""

    const val RESTORE = """(function(){var p=window.__mdxPip;if(!p)return;if(p.s===null)p.v.removeAttribute('style');else p.v.setAttribute('style',p.s);
        document.documentElement.style.overflow=window.__mdxPipBody||'';window.__mdxPip=null})()"""
}
