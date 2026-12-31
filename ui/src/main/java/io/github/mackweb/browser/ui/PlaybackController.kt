package io.github.mackweb.browser.ui

import android.content.Context
import android.os.Handler
import android.os.SystemClock
import io.github.mackweb.browser.engine.BackgroundPlayback
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.FrameAudio
import io.github.mackweb.browser.engine.PrivateLock

/**
 * What goes on sounding after Mack is left, and the one notification for it ([MediaPlaybackService]): the article being read
 * aloud, or, with "Play in background" on, the tab that was in front. One at a time. The decisions are [BackgroundPlayback]'s.
 * All calls are on the main thread.
 */
class PlaybackController(private val context: Context, private val ui: Handler, private val reader: ReaderBar, private val switchOn: () -> Boolean) : PlaybackSource {
    var inCall: (EngineTab) -> Boolean = { false }
    var locked: (EngineTab) -> Boolean = { false }
    var lockOn: () -> Boolean = { false }
    var lockWhen: () -> PrivateLock.LockWhen = { PrivateLock.LockWhen.LEAVE }

    /** The tab kept running behind other apps. */
    private var held: EngineTab? = null
    private var heldPlaying = false
    private var pausedSince: Long? = null
    private var awaySince: Long? = null
    /** Reading has been paused too long with Mack in front: the place is kept, the notification is not. */
    private var readingQuiet = false

    private fun now() = SystemClock.elapsedRealtime()

    private val tick = object : Runnable {
        override fun run() {
            held?.let { it.refreshAudio(); setHeldPlaying(it.isAudible) }
            when (due()) {
                BackgroundPlayback.Due.LOCK -> stop()
                BackgroundPlayback.Due.PAUSED_TOO_LONG -> if (awaySince != null) stop() else readingQuiet = true
                BackgroundPlayback.Due.NOTHING -> {}
            }
            MediaPlaybackService.update(context)
            schedule()
        }
    }

    private fun due(): BackgroundPlayback.Due {
        val private = (held ?: reader.speakingTab)?.isPrivate == true
        return BackgroundPlayback.due(now(), pausedSince, awaySince, BackgroundPlayback.awayLimitMs(private, lockOn(), lockWhen()))
    }

    private fun schedule() {
        ui.removeCallbacks(tick)
        if (current() != null) ui.postDelayed(tick, POLL_MS)
    }

    private fun refresh() { MediaPlaybackService.update(context); schedule() }

    init { MediaHub.source = this }

    /** [tab] is the one heard behind other apps, or the one being read aloud. */
    fun uses(tab: EngineTab) = held === tab || reader.speakingTab === tab && reader.speechState != ReadAloud.State.IDLE

    /** Activity.onPause, before the page in front is paused. Not for Picture-in-Picture. */
    fun onLeaving(front: EngineTab?) {
        if (awaySince == null) awaySince = now()
        if (held != null || front == null || front.isSleeping || reader.speechState == ReadAloud.State.PLAYING) return
        if (!BackgroundPlayback.keeps(switchOn(), front.isAudible, inCall(front), locked(front))) return
        reader.stopSpeech() // a paused article gives way: one playback at a time
        held = front; heldPlaying = true; pausedSince = null
        front.setBackgroundPlay(true)
        refresh()
    }

    /** Activity.onStop: the lock's clock runs from here too when Mack was left through Picture-in-Picture. */
    fun onStop() { if (awaySince == null) awaySince = now() }

    /** Back in Mack: [front] needs no keeping. A tab that is no longer in front (a link opened another) is paused like any other. */
    /** A page that is on screen without being in front (the miniplayer's): coming back must not pause it. */
    var onScreen: () -> EngineTab? = { null }

    fun onReturn(front: EngineTab?) {
        awaySince = null
        release(pausePage = held !== front && held !== onScreen())
        refresh()
    }

    /** The private tabs are locking: a private tab's sound ends here. */
    fun onPrivateLock() {
        if (held?.isPrivate == true) stop()
        if (reader.speakingTab?.isPrivate == true) reader.stopSpeech()
    }

    /** A tab is closing. */
    fun drop(tab: EngineTab) { if (held === tab) { release(pausePage = false); refresh() } }

    fun speechChanged() {
        if (held != null) return
        when (reader.speechState) {
            ReadAloud.State.PAUSED -> if (pausedSince == null) pausedSince = now()
            else -> { pausedSince = null; readingQuiet = false }
        }
        refresh()
    }

    fun close() {
        stop()
        if (MediaHub.source === this) MediaHub.source = null
    }

    private fun setHeldPlaying(playing: Boolean) {
        heldPlaying = playing
        if (playing) pausedSince = null else if (pausedSince == null) pausedSince = now()
    }

    private fun release(pausePage: Boolean) {
        val tab = held ?: return
        held = null; pausedSince = null
        tab.setBackgroundPlay(false)
        if (pausePage) tab.onPause()
    }

    override fun current(): Playback? {
        held?.let { return Playback(context.said(BackgroundPlayback.title(false, it.isPrivate, it.title)), heldPlaying, seekable = true, tracks = true) }
        val tab = reader.speakingTab ?: return null
        val state = reader.speechState
        if (state == ReadAloud.State.IDLE || readingQuiet) return null
        return Playback(context.said(BackgroundPlayback.title(true, tab.isPrivate, tab.title)), state != ReadAloud.State.PAUSED)
    }

    override fun play() {
        // The device may have slept through the lock's time: a button pressed after it starts nothing.
        if (due() == BackgroundPlayback.Due.LOCK) { stop(); return }
        val tab = held
        if (tab == null) { reader.resumeSpeech(); return }
        tab.runScript(MediaScript.RESUME); tab.resumeMedia(); tab.refreshAudio(); setHeldPlaying(true); refresh()
    }

    override fun pause() {
        val tab = held
        if (tab == null) { reader.pauseSpeech(); return }
        tab.runScript(MediaScript.PAUSE); tab.pauseMedia(); tab.refreshAudio(); setHeldPlaying(false); refresh()
    }

    override fun skip(forward: Boolean) { held?.mediaTrack(forward, MediaScript.skip(forward)) }

    /** Only a page's video or music has a place to jump in; an article read aloud does not. */
    override fun seek(seconds: Int) { held?.let { it.runScript(MediaScript.seek(seconds)); it.frameCommand(FrameAudio.SEEK + seconds) } }

    override fun stop() {
        held?.let { it.runScript(MediaScript.PAUSE); it.pauseMedia() }
        release(pausePage = awaySince != null)
        reader.stopSpeech()
        refresh()
    }

    private companion object { const val POLL_MS = 2000L }
}
