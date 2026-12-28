package io.github.mackweb.browser.screenshare

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityManager
import io.github.mackweb.browser.engine.CallBook
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.PageBridge
import io.github.mackweb.browser.engine.ShareAskGate
import io.github.mackweb.browser.engine.UrlPolicy
import java.net.URI

/**
 * Connects a page's `getDisplayMedia` (the [ScreenShareShim]) to Android's screen capture ([MediaProjectionFrameSource]).
 * One share at a time; the sharing page may ask again to swap what it shows. The user is asked in the browser's own UI before every request, and a banner stays up while sharing.
 * Only the tab in front, right after a press on it, gets to ask (see [ShareAskGate]).
 */
class ScreenShareController(private val context: Context, private val presenter: Presenter) {
    interface Presenter {
        /** Ask the user. [decision] must be called exactly once; false means "Not now". */
        fun askConsent(origin: String, decision: (Boolean) -> Unit)
        /** Close the consent dialog if it is open (the request it belonged to is over). */
        fun dismissConsent()
        fun showBanner(origin: String)
        fun hideBanner()
        fun notify(message: String)
        /** Launch Android's screen-capture consent screen; [result] gets its result code and data (cancel gives RESULT_CANCELED). */
        fun requestProjection(intent: android.content.Intent, result: (Int, android.content.Intent?) -> Unit)
        /** Whether the browser is the app in front. */
        fun isInFront(): Boolean = true
        /** Float the meeting over other apps. Only called when a single other app is shared, so viewers never see it. */
        fun floatWindow() {}
    }

    private class Session(val tab: EngineTab, val origin: String) {
        var source: FrameSource? = null
        var parser: AnnexBParser? = null
        var asking = true
    }

    private val main = Handler(Looper.getMainLooper())
    private val gate = ShareAskGate(SystemClock::elapsedRealtime)
    /** Set by the chrome: true for a tab the user is looking at. Until it is set, no page is asked for. */
    var isFront: (EngineTab) -> Boolean = { false }
    /** Set by the chrome: the user pressed on [tab]'s page. */
    fun onUserInput(tab: EngineTab) = gate.pressed(tab.id)
    private var session: Session? = null
    /** A second request from the sharing tab ("present something else"), until Android hands over the new capture. */
    private var next: Session? = null
    /**
     * True once the share is known to be one app and not the whole screen. Android reports no mode, so it is learnt from
     * the browser being left as the capture starts (the picked app was opened), or from the captured app going out of view.
     */
    var sharesOneApp = false
        private set
    /** The tabs in a call. */
    private val calls = CallBook<EngineTab>()

    private fun onCapture(tab: EngineTab, message: String) { if (calls.report(tab, message)) updateCall(tab) }

    /** The chrome let [tab]'s page use the camera or microphone: without this a frame's report does not count. */
    fun onMediaGranted(tab: EngineTab, camera: Boolean, mic: Boolean) = calls.granted(tab, camera, mic)

    private fun updateCall(tab: EngineTab) {
        CaptureService.onEndCall = if (calls.isEmpty) null else ({ endCalls() })
        CaptureService.update(context, calls.camera, calls.mic)
        keepAwake(tab)
    }

    /** A tab in a call or a share keeps running behind other apps. */
    private fun keepAwake(tab: EngineTab) { tab.setSharing(keepsRunning(tab)); onLiveChanged() }

    /** True while [tab] is in a call (camera or microphone) or is the tab sharing the screen: its page must not be hidden or paused. */
    fun keepsRunning(tab: EngineTab): Boolean = tab in calls || session?.tab === tab || next?.tab === tab
    /** True from the user's "Share screen" until the share ends: the screen is being shown to others, or is about to be. */
    val isLive: Boolean get() = session?.asking == false
    /** A call or a share began or ended. Set by the chrome, which redraws what depends on [keepsRunning] and [isLive]. */
    var onLiveChanged: () -> Unit = {}

    private fun endCall(tab: EngineTab) { if (calls.forget(tab)) updateCall(tab) }

    /** True while [tab] holds the camera or microphone. */
    fun inCall(tab: EngineTab): Boolean = tab in calls
    /** Set by the chrome: true for a tab under the private-tab lock. */
    var isLocked: (EngineTab) -> Boolean = { false }

    /**
     * "End call", from the lock screen or the notification. The page is not asked to hang up, it is taken away: a locked tab is
     * unloaded, so that nothing of it runs or loads until it is unlocked; any other is reloaded. Its screen share ends with it.
     */
    fun endCalls(which: (EngineTab) -> Boolean = { true }) {
        for (tab in calls.tabs.filter(which)) {
            if (session?.tab === tab) end(notifyPage = true)
            calls.forget(tab)
            updateCall(tab) // first: a tab still marked as sharing refuses to sleep
            if (isLocked(tab)) tab.sleep() else tab.reload()
        }
    }

    /** The browser is going: the share ends, and the calls' notification with it. */
    fun close() {
        stop()
        val none = calls.isEmpty
        calls.clear()
        if (none) return
        CaptureService.onEndCall = null
        CaptureService.update(context, false, false)
    }

    val isSharing: Boolean get() = session != null
    val sharingTab: EngineTab? get() = session?.tab

    /** Page -> native: `request`, `stop`, `stats:...`. */
    fun onPageMessage(tab: EngineTab, origin: String, message: String) {
        when {
            message == "request" -> request(tab, origin)
            message == "stop" -> if (session?.tab === tab) pageStopped()
            message == "keyframe" -> if (session?.tab === tab) session?.source?.requestKeyFrame()
            message.startsWith("live:") -> onCapture(tab, message)
            // A page can put anything in these, so only a debug build writes them to the log.
            message.startsWith("stats:") || message.startsWith("log:") -> if (debuggable) Log.d(TAG, "page ${message.take(200)}")
        }
    }

    /** The page stopped its track. If it is waiting for a replacement, only the old capture goes. */
    private fun pageStopped() {
        val s = session ?: return
        val n = next ?: return end(notifyPage = false)
        next = null
        session = n
        drop(s, taken = n.source?.started == true)
    }

    /** The tab was closed or navigated: the share cannot outlive its page. */
    fun onTabGone(tab: EngineTab) { if (session?.tab === tab) end(notifyPage = false); endCall(tab) }
    fun onTabNavigated(tab: EngineTab) {
        gate.navigated(tab.id)
        if (session?.tab === tab) { Log.i(TAG, "page navigated: ending share"); end(notifyPage = true) }
        endCall(tab)
    }

    /** The banner's Stop button. */
    fun stop() = end(notifyPage = true)

    /** Called when a page asks to share its screen, before the consent dialog (the chrome can offer the desktop site). */
    var onRequested: () -> Unit = {}

    private val debuggable get() = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    /** An accessibility service that reads the window can also click in it, and such a click is no touch. */
    private fun assisted(): Boolean = (context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager)?.let { am ->
        am.isTouchExplorationEnabled || am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { it.capabilities and AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT != 0 }
    } == true

    private fun request(tab: EngineTab, origin: String) {
        val old = session
        if (old != null && (old.tab !== tab || old.asking || next != null)) { reply(tab, "denied:$DENY_BUSY"); return }
        val answer = gate.ask(tab.id, origin, isFront(tab), assisted())
        if (answer != ShareAskGate.Answer.ASK) {
            Log.i(TAG, "request refused: $answer")
            // Said only when the user did press: otherwise a page could make messages appear by itself.
            if (answer == ShareAskGate.Answer.COOLING) presenter.notify("You just chose Not now. Try sharing again in a moment.")
            reply(tab, "denied:0")
            return
        }
        Log.i(TAG, "request")
        onRequested()
        val s = Session(tab, origin)
        if (old == null) session = s else next = s
        presenter.askConsent(origin) { ok ->
            Log.i(TAG, "consent=${ok}")
            if (session !== s && next !== s) { reply(tab, "denied:0"); return@askConsent } // the request was ended meanwhile: always answer the page
            s.asking = false
            if (!ok) { gate.declined(origin); forget(s); reply(tab, "denied:0"); return@askConsent }
            gate.accepted(origin)
            ProjectionService.onStopRequested = { stop() }
            tab.setSharing(true) // before Android's prompt: picking another app sends this one to the background at once
            onLiveChanged()
            val src = MediaProjectionFrameSource(context, presenter::requestProjection, Events(s))
            s.source = src
            // Teams drops a track it receives while another app is in front, as happens when one app is picked. So it gets the
            // track now, showing a placeholder, and Android's prompt follows. A swap keeps the running share until the new one.
            if (old == null && startsEarly(origin)) {
                val screen = context.resources.displayMetrics
                val (w, h) = ProjectionService.fit(screen.widthPixels, screen.heightPixels,
                    if (screen.heightPixels > screen.widthPixels) 800 else 1280, if (screen.heightPixels > screen.widthPixels) 1280 else 800)
                Log.i(TAG, "handing the page the track before Android's prompt")
                reply(tab, "granted:$w:$h")
                main.postDelayed({ if (session === s) src.open() }, EARLY_HANDOVER_MS)
            } else src.open()
        }
    }

    private inner class Events(private val s: Session) : FrameSource.Listener {
        override fun onOpened(width: Int, height: Int) {
            if (next === s) { // the service already swapped captures: retire the old session only
                val old = session
                next = null
                session = s
                if (old != null) drop(old, taken = true)
            }
            if (session !== s) return
            Log.i(TAG, "opened ${width}x$height")
            presenter.showBanner(s.origin)
            reply(s.tab, "opened:$width:$height")
        }

        /** On the encoder's thread. */
        override fun onData(bytes: ByteArray) {
            val parser = s.parser ?: AnnexBParser(
                onConfig = { codec -> main.post { if (session === s) s.tab.postToPage(BRIDGE, "config:$codec") } },
                onAccessUnit = { au ->
                    val out = ByteArray(au.data.size + 1)
                    out[0] = if (au.isKey) 1 else 0
                    System.arraycopy(au.data, 0, out, 1, au.data.size)
                    main.post { if (session === s) s.tab.postToPage(BRIDGE, out) }
                },
            ).also { s.parser = it }
            parser.feed(bytes, 0, bytes.size)
            parser.flushIdle() // the encoder delivers whole frames
        }

        override fun onGranted() {
            sharesOneApp = false
            // Picking another app opens it at once; picking the whole screen leaves the browser in front.
            main.postDelayed({
                if ((session === s || next === s) && !presenter.isInFront()) {
                    Log.i(TAG, "one app shared: floating the meeting")
                    sharesOneApp = true
                    presenter.floatWindow()
                }
            }, APP_OPENS_MS)
        }

        override fun onContentHidden() { if (session === s && presenter.isInFront()) sharesOneApp = true }

        override fun onDenied() {
            if (session !== s && next !== s) return
            Log.i(TAG, "denied")
            presenter.notify("Screen sharing was cancelled.")
            reply(s.tab, "denied:0")
            forget(s)
        }

        override fun onEnded(reason: Int) {
            if (session !== s) return
            Log.i(TAG, "ended $reason")
            if (reason == FrameSource.END_CAPTURE_FAILED) presenter.notify("The screen capture stopped unexpectedly.")
            if (next != null) return end(notifyPage = true)
            reply(s.tab, "ended:$reason")
            forget(s)
        }

        override fun onUnavailable(reason: String) {
            if (session !== s && next !== s) return
            Log.i(TAG, "unavailable: $reason")
            presenter.notify(reason)
            if (next === s) return end(notifyPage = true) // the old capture was already let go for this one
            reply(s.tab, "denied:$DENY_UNAVAILABLE")
            forget(s)
        }
    }

    private fun end(notifyPage: Boolean) {
        val s = session ?: return
        val n = next
        if (s.asking || n?.asking == true) presenter.dismissConsent()
        next = null
        if (n != null) drop(n, taken = false)
        if (notifyPage) reply(s.tab, if (s.asking) "denied:0" else "stop")
        forget(s)
    }

    /** [s] is over. The banner and the page stay awake only while another share remains. */
    private fun forget(s: Session) {
        if (session === s) session = null
        if (next === s) next = null
        drop(s, taken = false)
        keepAwake(s.tab)
        if (session == null) { sharesOneApp = false; ProjectionService.onStopRequested = null; presenter.hideBanner() }
    }

    /** Releases what [s] holds. [taken]: a newer source runs the capture service now, so leave it running. */
    private fun drop(s: Session, taken: Boolean) {
        if (taken) s.source?.detach() else s.source?.close()
    }

    private fun reply(tab: EngineTab, text: String) = tab.postToPage(BRIDGE, text)

    companion object {
        private const val TAG = "MackShare"
        private const val DENY_BUSY = 4
        private const val EARLY_HANDOVER_MS = 1500L
        private const val APP_OPENS_MS = 450L

        /** Pages that must hold the track before Android's capture prompt opens. */
        fun startsEarly(origin: String): Boolean {
            val host = try { URI(origin).host.orEmpty().lowercase() } catch (_: Exception) { "" }
            return host == "teams.live.com" || host == "teams.microsoft.com" || host == "teams.cloud.microsoft"
        }
        private const val DENY_UNAVAILABLE = 9
        const val BRIDGE = ScreenShareShim.BRIDGE

        /** https pages, and plain http only on loopback (local test pages). Everything else is refused in native code. */
        fun originAllowed(origin: String): Boolean {
            if (UrlPolicy.isSecure(origin)) return true
            if (!origin.startsWith("http://", true)) return false
            val host = try { URI(origin).host.orEmpty() } catch (_: Exception) { "" }
            return UrlPolicy.isLoopback(host)
        }

        fun pageBridge(): PageBridge = PageBridge(
            name = BRIDGE,
            allowedOrigins = setOf("*"),
            documentStartScript = ScreenShareShim.SCRIPT + MediaPermissionShim.SCRIPT,
            acceptFromFrame = { CallBook.isFrameReport(it) },
            acceptOrigin = ::originAllowed,
        )
    }
}
