package io.github.mackweb.browser.engine

/**
 * Sound in embedded frames. The page's own media is counted and paused by script the browser runs in the top page, which cannot
 * reach into a frame of another site. So a small script runs in every frame and says "heard" about once a second while something in
 * it is audible (driven by the media's own events: no timer), "quiet" when that ends, and pauses or resumes when asked.
 * Limit: sound made only with the Web Audio API is not seen. A page can claim to be playing; the worst that does is a speaker mark
 * and a tab that is kept awake.
 */
object FrameAudio {
    const val HEARD = "1"
    const val QUIET = "0"
    const val PAUSE = "pause"
    const val PLAY = "play"
    /** A frame counts as audible this long after it last said so. */
    const val HOLD_MS = 3_000L
    /** Frames remembered per tab. A page full of frames cannot grow this without end. */
    const val MAX_FRAMES = 32
    /**
     * The name of the object a frame talks through. Every site can read it, so it is one fixed name for every install and tab: a
     * name made up per tab would let sites recognise the tab again. Nothing rests on it being secret.
     */
    const val PORT = "__mdxfa"

    /** [port] is the object the frame talks through ([PORT]). In the top page the script does nothing. */
    fun script(port: String = PORT): String = "(function(){try{var p=window['$port'];if(!p||window.top===window)return;" +
        "var E=['play','playing','timeupdate','pause','ended','volumechange','emptied'],live=new Set(),held=[],sent=0;" +
        "function say(t){try{p.postMessage(t)}catch(e){}}" +
        "function beat(){var a=false;live.forEach(function(m){if(m.paused||m.ended)live.delete(m);else if(!m.muted&&m.volume>0&&m.readyState>2)a=true});" +
        "if(a){var n=Date.now();if(n-sent>=1000){sent=n;say('$HEARD')}}else if(sent){sent=0;say('$QUIET')}}" +
        // Elements that are not in the document (new Audio()) send no events to it: each is listened to itself.
        "function track(m){if(live.has(m))return;live.add(m);E.forEach(function(e){m.addEventListener(e,see)})}" +
        "function see(ev){var m=ev.target;if(m instanceof HTMLMediaElement){track(m);beat()}}" +
        "E.forEach(function(e){document.addEventListener(e,see,true)});" +
        "var P=HTMLMediaElement.prototype.play;HTMLMediaElement.prototype.play=function(){try{track(this)}catch(e){}return P.apply(this,arguments)};" +
        "p.onmessage=function(ev){if(ev.data==='$PAUSE'){var l=new Set(live);document.querySelectorAll('audio,video').forEach(function(m){l.add(m)});" +
        "var on=Array.from(l).filter(function(m){return !m.paused&&!m.ended});if(on.length)held=on;on.forEach(function(m){m.pause()})}" +
        "else if(ev.data==='$PLAY'){held.forEach(function(m){var r=m.play();if(r&&r.catch)r.catch(function(){})});held=[]}}" +
        "}catch(e){}})();"
}

/** Which frames of a tab were heard of, and when. [K] is whatever a frame is answered through. Used on one thread. */
class FrameBeats<K : Any> {
    private val last = LinkedHashMap<K, Long>()

    /** A message from [frame]. Anything but the two known words is ignored. */
    fun message(frame: K, data: String, now: Long) {
        val at = when (data) { FrameAudio.HEARD -> now; FrameAudio.QUIET -> 0L; else -> return }
        if (frame !in last && last.size >= FrameAudio.MAX_FRAMES) last.entries.minByOrNull { it.value }?.key?.let { last.remove(it) }
        last[frame] = at
    }

    fun audible(now: Long) = last.values.any { it > 0 && now - it < FrameAudio.HOLD_MS }
    /** Every frame heard of, to pause or resume it: a paused one says nothing but must still be reachable. */
    fun frames(): List<K> = last.keys.toList()
    /** Just paused: none of them is playing until it says so again. */
    fun silence() { for (k in frames()) last[k] = 0L }
    fun clear() = last.clear()
}
