package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.FrameAudio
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
    private var muted = false
    /** The front page's video, width to height, as last seen. */
    val shape get() = width to height
    private var shownPlaying = false
    private var shownShape = 16 to 9
    var onChromeVisible: (Boolean) -> Unit = {}
    private var stretched = false

    /** Called a few times a second from the chrome's ticker. */
    fun tick() {
        val tab = model.current ?: run { state.videoPlaying = false; return }
        if (tab.isSleeping) return
        // Next or previous loads another page or player while floating: its video is fitted to the window like the first.
        if (state.inPip && stretched && state.videoPlaying) fit(tab)
        tab.evaluate(MediaScript.PROBE) { r ->
            val a = try { if (r == null || r == "null") null else JSONArray(r) } catch (_: Exception) { null }
            val framed = tab.isFrameVideoPlaying // an embedded player (another site's), which the probe cannot see
            state.videoPlaying = framed || a != null && a.optInt(0) == 1
            muted = !framed && a != null && a.optInt(3) == 1
            if (framed) { val size = tab.frameVideoSize ?: (16 to 9); width = size.first; height = size.second }
            if (a != null && a.optInt(1) > 0 && a.optInt(2) > 0) { width = a.optInt(1); height = a.optInt(2) }
            // The floating window takes the video's shape, also when the next video has another one.
            if (state.inPip && (shownPlaying != state.videoPlaying || shownShape != width to height)) {
                shownPlaying = state.videoPlaying; shownShape = width to height
                host.updatePictureInPicture(width, height, shownPlaying)
            }
        }
    }

    fun setFullscreenVideo(on: Boolean) { state.fullscreenVideo = on }

    val canEnterPip get() = state.canEnter

    /** The PiP command (menu, Ctrl+Alt+P, the button on the full-screen video). */
    fun enterPip(): Boolean {
        if (!state.canEnter) { signals.toast(signals.words(R.string.play_video_first)); return false }
        return float().also { if (!it) signals.toast(signals.words(R.string.pip_unavailable)) }
    }

    /**
     * While the whole screen is shared a floating window would be in the picture, so none opens. While a single other app
     * is shared, Android captures only that app, so the meeting floats for the user and viewers never see it.
     */
    var sharingScreen: () -> Boolean = { false }
    var sharingOneApp: () -> Boolean = { false }

    fun floatOverSharedApp() { float() }

    /** The video just brought back from the miniplayer, which no probe has seen yet. */
    fun floatFor(): Boolean { if (sharingScreen()) return false; state.videoPlaying = true; return float() }

    private fun float(): Boolean { shownPlaying = state.videoPlaying; shownShape = width to height; return host.enterPictureInPicture(width, height, shownPlaying) }

    /** A button on the floating window: one of [PIP_BACK], [PIP_PLAY_PAUSE], [PIP_FORWARD]. */
    fun onPipAction(action: Int) {
        val tab = model.current ?: return
        tab.runScript(when (action) { PIP_BACK -> MediaScript.seek(-10); PIP_FORWARD -> MediaScript.seek(10); else -> MediaScript.TOGGLE })
        tab.frameCommand(when (action) { PIP_BACK -> FrameAudio.SEEK + -10; PIP_FORWARD -> FrameAudio.SEEK + 10; else -> FrameAudio.TOGGLE })
    }

    /** Activity.onUserLeaveHint: Home or app switch while a video plays. */
    fun onUserLeaveHint(): Boolean {
        // A muted video playing inline is an advert or a preview, not something to take along.
        val wanted = if (sharingScreen()) sharingOneApp() else (state.shouldAutoEnter && !muted) || (state.fullscreenVideo && state.videoPlaying)
        return wanted && float()
    }

    private fun fit(tab: io.github.mackweb.browser.engine.EngineTab) {
        if (tab.isFrameVideoPlaying) { tab.runScript(MediaScript.STRETCH_FRAME); tab.frameCommand(FrameAudio.FLOAT) } else tab.runScript(MediaScript.STRETCH)
    }

    /** The miniplayer: [tab]'s video alone, playing or paused, fills its small view. */
    fun shrink(tab: io.github.mackweb.browser.engine.EngineTab) {
        tab.runScript(if (tab.isFrameVideoPlaying) MediaScript.STRETCH_FRAME else MediaScript.STRETCH_ANY)
        // An embedded player that is paused or muted is not reported as playing: it is asked to fill its frame all the same.
        tab.frameCommand(FrameAudio.FLOAT)
    }

    fun unshrink(tab: io.github.mackweb.browser.engine.EngineTab) {
        tab.runScript(MediaScript.RESTORE)
        tab.frameCommand(FrameAudio.UNFLOAT)
        for (wait in longArrayOf(700, 1600)) later.postDelayed({ tab.frameCommand(FrameAudio.UNFLOAT) }, wait)
    }

    private val later = android.os.Handler(android.os.Looper.getMainLooper())

    fun onPipChanged(on: Boolean) {
        state.onPipChanged(on)
        val tab = model.current
        if (on && !state.fullscreenVideo && tab != null) {
            stretched = true
            fit(tab)
        } else if (!on && stretched) {
            stretched = false
            tab?.runScript(MediaScript.RESTORE)
            tab?.frameCommand(FrameAudio.UNFLOAT)
            // An embedded player lays out again on each of these; it has no timer of its own to do it once the window is full size.
            for (wait in longArrayOf(700, 1600)) later.postDelayed({ if (!state.inPip) tab?.frameCommand(FrameAudio.UNFLOAT) }, wait)
        }
        onChromeVisible(!on)
    }
}

const val PIP_BACK = 1
const val PIP_PLAY_PAUSE = 2
const val PIP_FORWARD = 3

/** Page-side helpers for [MediaController]. Nothing here is exposed to the page: it is plain script run by the browser. */
object MediaScript {
    /**
     * YouTube's website leaves a playing Short's progress bar read only; its app lets a finger drag it. A sideways drag that
     * starts on or just above the bar seeks the video. A paused Short's bar works by itself and is left to the site.
     */
    const val SHORTS_SEEK = """(function(){if(window.__mdxSeek)return;window.__mdxSeek=1;var on=null;
        function seen(q,ok){return [].filter.call(document.querySelectorAll(q),function(e){var r=e.getBoundingClientRect();return r.width>0&&ok(r,e)})[0]}
        function end(e){if(on&&on.moved){e.preventDefault();e.stopPropagation();on.bar.style.transform=''}on=null}
        var how={capture:true,passive:false};
        addEventListener('touchstart',function(e){on=null;if(e.touches.length!==1||location.pathname.indexOf('/shorts')!==0)return;var t=e.touches[0],
            bar=seen('yt-progress-bar',function(r){return t.clientY>=r.top-24&&r.top<=innerHeight+4}),v=seen('video',function(r,v){return v.duration>0&&r.top<innerHeight/2&&r.bottom>innerHeight/2});
            if(bar&&v&&String(bar.className).indexOf('ReadOnly')>=0)on={bar:bar,v:v,r:bar.getBoundingClientRect(),x:t.clientX,y:t.clientY,moved:false}},how);
        addEventListener('touchmove',function(e){if(!on)return;var t=e.touches[0],dx=Math.abs(t.clientX-on.x),dy=Math.abs(t.clientY-on.y);
            if(!on.moved&&dy>dx&&dy>8){on=null;return}e.preventDefault();e.stopPropagation();if(!on.moved&&dx<8)return;
            if(!on.moved)e.target.dispatchEvent(new TouchEvent('touchcancel',{bubbles:true,changedTouches:[t]}));
            on.moved=true;on.bar.style.transform='scaleY(2.5)';on.v.currentTime=Math.min(1,Math.max(0,(t.clientX-on.r.left)/on.r.width))*on.v.duration},how);
        addEventListener('touchend',end,how);addEventListener('touchcancel',function(e){if(e.isTrusted)end(e)},how)})()"""

    /**
     * Full screen, pinched: [fill] grows the video until no bars are left, as the video apps do, or puts it back. The site's
     * controls keep their size. Answers "frame" for another site's player, whose video cannot be reached.
     */
    fun zoom(fill: Boolean) = """(function(){var e=document.fullscreenElement||document.webkitFullscreenElement;if(!e)return null;
        if(e.tagName==='IFRAME')return 'frame';var v=e.tagName==='VIDEO'?e:e.querySelector('video');if(!v||!v.videoWidth)return null;
        function fit(){if(!window.__mdxZoom)return;var a=v.videoWidth/v.videoHeight,w=Math.min(v.offsetWidth,v.offsetHeight*a);
            v.style.transform='scale('+Math.max(innerWidth/w,innerHeight*a/w)+')'}
        function off(){window.__mdxZoom=0;v.style.transform='';removeEventListener('resize',fit);document.removeEventListener('fullscreenchange',left)}
        function left(){if(!document.fullscreenElement)off()}
        v.style.transition='transform .2s ease-out';
        if($fill){window.__mdxZoom=1;addEventListener('resize',fit);document.addEventListener('fullscreenchange',left);fit()}else off();return 1})()"""

    /**
     * A pull upward on YouTube's half-height player takes it full screen, as in its app. Done by the page itself: only a touch
     * of its own may ask for full screen. A sideways or downward drag is left alone.
     */
    const val SWIPE_UP_FULL = """(function(){if(window.__mdxUp)return;window.__mdxUp=1;var on=null,how={capture:true,passive:false};
        addEventListener('touchstart',function(e){on=null;if(e.touches.length!==1||location.pathname!=='/watch'||document.fullscreenElement)return;
            var p=document.querySelector('#movie_player');if(!p)return;var t=e.touches[0],r=p.getBoundingClientRect();
            if(r.height&&t.clientY>=r.top&&t.clientY<=r.bottom)on={p:p,x:t.clientX,y:t.clientY,up:false,far:0}},how);
        addEventListener('touchmove',function(e){if(!on)return;if(e.touches.length!==1){on=null;return}
            var t=e.touches[0],dx=Math.abs(t.clientX-on.x),dy=on.y-t.clientY;
            if(!on.up){if(dy>8&&dy>dx*2)on.up=true;else{if(dx>8||dy<-8)on=null;return}}
            e.preventDefault();on.far=dy},how);
        addEventListener('touchend',function(e){if(on&&on.up&&on.far>60){e.preventDefault();on.p.requestFullscreen()}on=null},how);
        addEventListener('touchcancel',function(){on=null},how)})()"""

    /** [width, height] of the video that went full screen, "frame" for another site's player (the probe's shape then), else null. */
    const val FULLSCREEN_SHAPE = """(function(){var e=document.fullscreenElement||document.webkitFullscreenElement;if(!e)return null;
        if(e.tagName==='IFRAME')return 'frame';var v=e.tagName==='VIDEO'?e:e.querySelector('video');return v&&v.videoWidth?[v.videoWidth,v.videoHeight]:null})()"""

    /** [playing 0/1, videoWidth, videoHeight, muted 0/1] of the first playing video, or the first video; null without any. */
    const val PROBE = """(function(){var v=[].slice.call(document.querySelectorAll('video'));if(!v.length)return null;
        var p=v.filter(function(x){return !x.paused&&!x.ended&&x.readyState>2});var t=(p[0]||v[0]);return [p.length?1:0,t.videoWidth|0,t.videoHeight|0,(t.muted||t.volume===0)?1:0]})()"""

    /**
     * Shows the video alone: everything else is hidden, and whatever on its ancestors would keep a fixed element inside them
     * (players use transforms) is switched off. A constructed style sheet, so a page's content policy does not stop it, and
     * its `!important` wins over the sizes the player keeps writing on the element.
     *
     * The page may not pause the video while it floats: YouTube pauses any player this small, and again after every Play.
     * Mack's own pauses call the element's prototype, which this does not reach.
     */
    private const val PLAYING_VIDEO = """[].slice.call(document.querySelectorAll('video')).filter(function(x){return !x.paused})[0]"""
    /** The frame a player is embedded in: the largest one that may play or go full screen. Advert slots are smaller or may not. */
    private const val PLAYER_FRAME = """[].slice.call(document.querySelectorAll('iframe')).filter(function(f){var r=f.getBoundingClientRect();
        return r.width>=200&&r.height>=110&&(f.allowFullscreen||/autoplay|fullscreen/.test(f.getAttribute('allow')||''))})
        .sort(function(a,b){var p=a.getBoundingClientRect(),q=b.getBoundingClientRect();return q.width*q.height-p.width*p.height})[0]"""

    val STRETCH get() = stretch(PLAYING_VIDEO)
    /** As [STRETCH], but a paused video too: minimising must not depend on it playing. */
    val STRETCH_ANY get() = stretch("(" + PLAYING_VIDEO + "||document.querySelector('video')||" + PLAYER_FRAME + ")")
    val STRETCH_FRAME get() = stretch(PLAYER_FRAME)

    private fun stretch(pick: String) = """(function(){var v=""" + pick + """;var o=window.__mdxPip;if(o&&!o.v.isConnected){o.up.forEach(function(e){e.removeAttribute('data-mdxpip-up')});
        document.adoptedStyleSheets=Array.from(document.adoptedStyleSheets).filter(function(x){return x!==o.s});window.__mdxPip=null}
        if(!v||window.__mdxPip)return;
        var s=new CSSStyleSheet();s.replaceSync('*{visibility:hidden!important}html,body{background:#000!important;overflow:hidden!important}'+
        '[data-mdxpip-up]{transform:none!important;translate:none!important;scale:none!important;rotate:none!important;filter:none!important;backdrop-filter:none!important;perspective:none!important;contain:none!important;container-type:normal!important;content-visibility:visible!important;will-change:auto!important;clip-path:none!important;opacity:1!important;animation:none!important;z-index:2147483647!important}'+
        '[data-mdxpip]{visibility:visible!important;position:fixed!important;left:0!important;top:0!important;width:100vw!important;height:100vh!important;min-width:0!important;min-height:0!important;max-width:none!important;max-height:none!important;margin:0!important;transform:none!important;opacity:1!important;z-index:2147483647!important;background:#000!important;object-fit:contain!important}');
        var up=[];for(var p=v.parentElement;p;p=p.parentElement){p.setAttribute('data-mdxpip-up','');up.push(p)}
        window.__mdxPip={v:v,up:up,s:s,c:v.controls};v.setAttribute('data-mdxpip','');v.controls=false;
        v.pause=function(){};
        document.adoptedStyleSheets=Array.from(document.adoptedStyleSheets).concat(s)})()"""

    /**
     * YouTube's button can show Play over a running video when a pause it asked for never happened. Seen twice in a row, the
     * video is really paused and started again, which the player hears. Not while the video is small or still growing back.
     */
    const val HONEST = """(function(){var p=document.getElementById('movie_player'),v=p&&p.querySelector('video');if(!v||window.__mdxPip||window.__mdxGrow)return;
        var off=!v.paused&&!v.ended&&v.readyState>2&&(p.classList.contains('paused-mode')||!!p.getPlayerState&&p.getPlayerState()===2);
        if(off&&window.__mdxOff){delete v.pause;HTMLMediaElement.prototype.pause.call(v);var r=v.play();if(r&&r.catch)r.catch(function(){})}window.__mdxOff=off})()"""

    /** [time, duration, paused 0/1, width, height] of the video shown small; null without one in this document. */
    const val STATE = """(function(){var v=document.querySelector('video[data-mdxpip]')||document.querySelector('video');if(!v)return null;
        return [v.currentTime||0,isFinite(v.duration)?v.duration:0,v.paused?1:0,v.videoWidth|0,v.videoHeight|0]})()"""

    /**
     * On a video site's home page, tapping its Home button or logo again loads the page afresh from the top, as in the site's
     * app. Their websites only scroll, or do nothing. Elsewhere the tap is the site's own, and takes the user home.
     */
    const val HOME_REFRESH = """(function(){if(window.__mdxHome)return;window.__mdxHome=1;document.addEventListener('click',function(e){
        if(!/^\/([a-z]{2}\/?)?${'$'}/.test(location.pathname)||!e.target.closest)return;
        if(e.target.closest('.pivot-w2w,ytm-home-logo,header a[data-testid="logo"]')){window.scrollTo(0,0);location.reload()}},true)})()"""

    /** YouTube is asked through its own player, so that its button follows; the element is paused too, held or not. */
    const val TOGGLE = """(function(){var v=document.querySelector('video[data-mdxpip]')||document.querySelector('video');if(!v)return;
        var p=document.getElementById('movie_player');if(!p||!p.playVideo||!p.contains(v))p=null;
        if(v.paused){if(p)p.playVideo();var r=v.play();if(r&&r.catch)r.catch(function(){})}else{if(p)p.pauseVideo();HTMLMediaElement.prototype.pause.call(v)}})()"""

    /**
     * YouTube's own player: next is what it would play next; previous is the playlist's, else the page watched before. A site whose
     * videos are pages under /video/ (Dailymotion) tells no next one, so the first other video its page offers is opened.
     * In YouTube Shorts the player's own calls do nothing; the feed has two hidden buttons, previous then next, named by class
     * because their labels are in the page's language. The desktop site (a tablet held sideways) has two of its own, up and down.
     */
    fun skip(forward: Boolean) = "(function(){if(location.pathname.indexOf('/shorts')===0){" +
        "var s=document.querySelectorAll('button.ytShortsCarouselShortsA11yNavButton');if(s.length===2){s[${if (forward) 1 else 0}].click();return}" +
        "var d=document.querySelector('#navigation-button-${if (forward) "down" else "up"} button');if(d){d.click();return}}" +
        "var p=document.getElementById('movie_player');" + if (forward)
        "if(p&&p.nextVideo){p.nextVideo();return}var here=location.pathname;if(here.indexOf('/video/')!==0)return;" +
        "var n=[].slice.call(document.querySelectorAll('a[href]')).filter(function(a){return a.origin===location.origin&&" +
        "a.pathname.indexOf('/video/')===0&&a.pathname!==here})[0];if(n)n.click()})()" else
        "if(p&&p.previousVideo&&p.getPlaylistIndex&&p.getPlaylistIndex()>0)p.previousVideo();else if(history.length>1)history.back()})()"

    /** Video or sound: what is playing, else the first there is. */
    fun seek(seconds: Int) = "(function(){var l=[].slice.call(document.querySelectorAll('video,audio'));var v=document.querySelector('video[data-mdxpip]')||" +
        "l.filter(function(m){return !m.paused&&!m.ended})[0]||l[0];if(v)v.currentTime+=($seconds)})()"

    /**
     * The notification's Pause and Stop, and Play: only what Pause stopped is started again. This is the document's own elements;
     * the engine's pauseMedia, always called with it, takes the ones outside the document (new Audio()), Web Audio and frames.
     */
    const val PAUSE = """(function(){var l=Array.from(document.querySelectorAll('audio,video'));
        var p=l.filter(function(m){return !m.paused&&!m.ended});if(p.length)window.__mdxBg=p;p.forEach(function(m){HTMLMediaElement.prototype.pause.call(m)})})()"""

    const val RESUME = """(function(){(window.__mdxBg||[]).forEach(function(m){var r=m.play();if(r&&r.catch)r.catch(function(){})})})()"""

    /*
     * A player that was laid out while floating keeps the small window's size on its video (YouTube writes it inline). The window
     * is back to full size by the time these go out, so each makes it lay out again; several, as the expanding takes a while.
     * A pause the player asked for while small was swallowed, so its button may say Play over a running video, the opposite of
     * the small window's. Once it has its size back it is made to agree: a real pause and play, which it hears. Until then
     * only a finger on the page can pause.
     */
    const val RESTORE = """(function(){var p=window.__mdxPip;if(!p)return;p.v.removeAttribute('data-mdxpip');p.v.controls=p.c;
        var v=p.v,tapped=0,tap=function(e){if(e.isTrusted)tapped=1};
        addEventListener('pointerdown',tap,true);addEventListener('touchstart',tap,true);
        window.__mdxGrow=(window.__mdxGrow||0)+1;
        v.pause=function(){if(tapped)HTMLMediaElement.prototype.pause.call(v)};
        var agree=function(){if(window.__mdxPip)return;var m=document.getElementById('movie_player');if(!m||!m.getPlayerState||!m.contains(v))m=null;
            var says=m&&(m.getPlayerState()===2||m.classList.contains('paused-mode'));
            if(!v.paused&&says){HTMLMediaElement.prototype.pause.call(v);var r=v.play();if(r&&r.catch)r.catch(function(){})}
            else if(v.paused&&m&&!says&&m.getPlayerState()===1)m.pauseVideo();
            else if(!m)v.dispatchEvent(new Event(v.paused?'pause':'playing'))};
        setTimeout(function(){delete v.pause;agree()},600);
        setTimeout(function(){removeEventListener('pointerdown',tap,true);removeEventListener('touchstart',tap,true);window.__mdxGrow--;agree()},1800);
        p.up.forEach(function(e){e.removeAttribute('data-mdxpip-up')});
        document.adoptedStyleSheets=Array.from(document.adoptedStyleSheets).filter(function(x){return x!==p.s});window.__mdxPip=null;
        [150,700,1600].forEach(function(t){setTimeout(function(){window.dispatchEvent(new Event('resize'))},t)})})()"""
}
