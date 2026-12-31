package io.github.mackweb.browser.engine

/**
 * Sound in embedded frames. The page's own media is counted and paused by script the browser runs in the top page, which cannot
 * reach into a frame of another site. So a small script runs in every frame and says "heard" about once a second while something in
 * it is audible, "quiet" when that ends, and pauses or resumes when asked. Media elements drive it by their own events; sound made
 * with the Web Audio API has no events while it plays, so a timer runs, but only while such a context is running ([WebAudioScript]).
 * A page can claim to be playing; the worst that does is a speaker mark and a tab that is kept awake.
 */
object FrameAudio {
    const val HEARD = "1"
    const val QUIET = "0"
    /** Heard, and what is heard has a picture: the tab can be floated for it. */
    const val HEARD_VIDEO = "2"
    /** The shape of a frame's video, heard or not: "shape:WxH". It also makes the frame known, so it can be told to fill itself. */
    const val SHAPE = "shape"
    const val PAUSE = "pause"
    const val PLAY = "play"
    /** The floating window's and the notification's buttons, for a player in a frame. [SEEK] is followed by the seconds. */
    const val TOGGLE = "toggle"
    const val SEEK = "seek:"
    const val NEXT = "nexttrack"
    const val PREVIOUS = "previoustrack"
    /** Fill the frame with its video, and put it back. */
    const val FLOAT = "float"
    const val UNFLOAT = "unfloat"
    /** A frame counts as audible this long after it last said so. */
    const val HOLD_MS = 3_000L
    /** Frames remembered per tab. A page full of frames cannot grow this without end. */
    const val MAX_FRAMES = 32

    /**
     * A name for something put into pages, made up for each WebView so that no page can tell Mack by it. The port's name is also
     * taken away again before any script of the page runs ([script]), so a frame cannot use it to know the tab again on another site.
     */
    fun newName(): String = "_" + WarningLinks.newToken()

    /**
     * Runs at document start in every frame. [port] is the object a frame talks through; [name] is where the top page keeps what
     * the browser's own script asks it about ([WebAudioScript], and the rest that the mute script adds). Both are [newName]s.
     */
    fun script(port: String, name: String): String = "(function(){try{var p=window['$port'];try{delete window['$port']}catch(e){}" +
        "var top=window.top===window;if(!p&&!top)return;var W=${WebAudioScript.TRACKER};" +
        // What the player would do for "next" and "previous", as it tells the system's media controls.
        "var H={};try{var S=window.MediaSession&&window.MediaSession.prototype;if(S){var O=S.setActionHandler;" +
        "S.setActionHandler=function(a,f){H[a]=f;return O.apply(this,arguments)}}}catch(e){}" +
        "if(top){try{Object.defineProperty(window,'$name',{value:{wa:W,h:H},writable:true,configurable:true})}catch(e){}return}" +
        "var E=['play','playing','timeupdate','pause','ended','volumechange','emptied'],live=new Set(),held=[],sent=0,T=0;" +
        "function say(t){try{p.postMessage(t)}catch(e){}}" +
        "var last=null,F=null,S='';" +
        "function form(m){if(m&&m.tagName==='VIDEO'&&m.videoWidth>0){var s=m.videoWidth+'x'+m.videoHeight;if(s!==S){S=s;say('$SHAPE:'+s)}}}" +
        "function beat(){var a=false,v=false,vw=0,vh=0;live.forEach(function(m){if(m.paused||m.ended)live.delete(m);else if(!m.muted&&m.volume>0&&m.readyState>0){a=true;last=m;if(m.videoWidth>0){v=true;vw=m.videoWidth;vh=m.videoHeight}}});" +
        "if(!a&&W.n()>0)a=true;" +
        "if(a){var n=Date.now();if(n-sent>=1000){sent=n;say(v?'$HEARD_VIDEO:'+vw+'x'+vh:'$HEARD')}}else if(sent){sent=0;say('$QUIET')}}" +
        "function halt(m){HTMLMediaElement.prototype.pause.call(m)}" +
        "function cur(){var l=Array.from(live).concat(Array.from(document.querySelectorAll('video,audio')));" +
        "return l.filter(function(m){return !m.paused&&!m.ended})[0]||last}" +
        // The video alone fills the frame, as in the top page; the player may not pause it while it floats.
        "function fill(){if(F&&!F.v.isConnected)unfill();var m=F?F.v:cur()||document.querySelector('video');form(m);if(F||!m||m.tagName!=='VIDEO'||!m.isConnected)return;var s=new CSSStyleSheet();" +
        "s.replaceSync('*{visibility:hidden!important}html,body{background:#000!important;overflow:hidden!important}" +
        "[data$name-up]{transform:none!important;filter:none!important;perspective:none!important;contain:none!important;clip-path:none!important;opacity:1!important;z-index:2147483647!important}" +
        "[data$name]{visibility:visible!important;position:fixed!important;left:0!important;top:0!important;width:100vw!important;height:100vh!important;max-width:none!important;max-height:none!important;margin:0!important;transform:none!important;opacity:1!important;z-index:2147483647!important;background:#000!important;object-fit:contain!important}');" +
        "var up=[];for(var p=m.parentElement;p;p=p.parentElement){p.setAttribute('data$name-up','');up.push(p)}" +
        "F={v:m,up:up,s:s,c:m.controls};m.setAttribute('data$name','');m.controls=false;m.pause=function(){};" +
        "document.adoptedStyleSheets=Array.from(document.adoptedStyleSheets).concat(s)}" +
        "function unfill(){if(!F)return;var o=F;F=null;o.v.removeAttribute('data$name');delete o.v.pause;o.v.controls=o.c;o.v.dispatchEvent(new Event(o.v.paused?'pause':'playing'));" +
        "o.up.forEach(function(e){e.removeAttribute('data$name-up')});" +
        "document.adoptedStyleSheets=Array.from(document.adoptedStyleSheets).filter(function(x){return x!==o.s})}" +
        // Web Audio says nothing while it plays: asked once a second, and only while a context that reaches the speaker is running.
        "W.cb=function(){if(W.live()>0){if(!T)T=setInterval(beat,1000)}else if(T){clearInterval(T);T=0}beat()};" +
        // Elements that are not in the document (new Audio()) send no events to it: each is listened to itself.
        "function track(m){if(live.has(m))return;live.add(m);E.forEach(function(e){m.addEventListener(e,see)})}" +
        "function see(ev){var m=ev.target;if(m instanceof HTMLMediaElement){track(m);form(m);beat()}}" +
        "E.forEach(function(e){document.addEventListener(e,see,true)});" +
        "var P=HTMLMediaElement.prototype.play;HTMLMediaElement.prototype.play=function(){try{track(this)}catch(e){}return P.apply(this,arguments)};" +
        "p.onmessage=function(ev){var d=String(ev.data),m;" +
        "if(d==='$TOGGLE'){m=cur();if(m){if(m.paused){var q=m.play();if(q&&q.catch)q.catch(function(){})}else halt(m)}}" +
        "else if(d.indexOf('$SEEK')===0){m=cur();if(m)m.currentTime+=Number(d.slice(${SEEK.length}))||0}" +
        "else if(d==='$NEXT'||d==='$PREVIOUS'){if(H[d])H[d]({action:d})}" +
        "else if(d==='$FLOAT')fill();else if(d==='$UNFLOAT'){unfill();W.dispatchEvent(new Event('resize'))}" +
        "else if(ev.data==='$PAUSE'){var l=new Set(live);document.querySelectorAll('audio,video').forEach(function(m){l.add(m)});" +
        "var on=Array.from(l).filter(function(m){return !m.paused&&!m.ended});if(on.length)held=on;on.forEach(halt);W.pause()}" +
        "else if(ev.data==='$PLAY'){held.forEach(function(m){var r=m.play();if(r&&r.catch)r.catch(function(){})});held=[];W.play()}}" +
        "}catch(e){}})();"
}

/** Which frames of a tab were heard of, and when. [K] is whatever a frame is answered through. Used on one thread. */
class FrameBeats<K : Any> {
    private val last = LinkedHashMap<K, Long>()
    /** The frames heard with a picture, and its width and height (zeros when the frame did not say). */
    private val pictured = HashMap<K, Pair<Int, Int>>()

    private val shapes = HashMap<K, Pair<Int, Int>>()
    /** The shape of the largest video a frame has told of (a page's small muted previews do not decide it), or null. */
    val shape: Pair<Int, Int>? get() = shapes.values.maxByOrNull { it.first.toLong() * it.second }

    /** A message from [frame]. Anything but the known words is ignored. */
    fun message(frame: K, data: String, now: Long) {
        val word = data.substringBefore(':')
        if (word == FrameAudio.SHAPE) {
            val size = pair(data) ?: return
            if (frame !in last) { if (last.size >= FrameAudio.MAX_FRAMES) return; last[frame] = 0L }
            shapes[frame] = size
            return
        }
        val at = when (word) { FrameAudio.HEARD, FrameAudio.HEARD_VIDEO -> now; FrameAudio.QUIET -> 0L; else -> return }
        if (frame !in last && last.size >= FrameAudio.MAX_FRAMES) last.entries.minByOrNull { it.value }?.key?.let { last.remove(it); shapes.remove(it) }
        last[frame] = at
        if (word == FrameAudio.HEARD_VIDEO) {
            pictured[frame] = pair(data) ?: (0 to 0)
        } else if (word == FrameAudio.HEARD) pictured.remove(frame)
    }

    private fun pair(data: String): Pair<Int, Int>? = data.substringAfter(':', "").split('x')
        .mapNotNull { it.toIntOrNull()?.takeIf { n -> n in 1..20_000 } }.takeIf { it.size == 2 }?.let { it[0] to it[1] }

    fun audible(now: Long) = last.values.any { it > 0 && now - it < FrameAudio.HOLD_MS }
    fun video(now: Long) = last.any { it.key in pictured && it.value > 0 && now - it.value < FrameAudio.HOLD_MS }
    /** The size of the latest heard picture, or null when there is none or it was not told. */
    fun videoSize(now: Long): Pair<Int, Int>? = last.entries.filter { it.key in pictured && it.value > 0 && now - it.value < FrameAudio.HOLD_MS }
        .maxByOrNull { it.value }?.let { pictured[it.key] }?.takeIf { it.first > 0 }
    /** Every frame heard of, to pause or resume it: a paused one says nothing but must still be reachable. */
    fun frames(): List<K> = last.keys.toList()
    /** Just paused: none of them is playing until it says so again. */
    fun silence() { for (k in frames()) last[k] = 0L }
    fun clear() { last.clear(); pictured.clear(); shapes.clear() }
}
