package io.github.mackweb.browser.screenshare

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Log
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.PageBridge
import io.github.mackweb.browser.engine.UrlPolicy
import java.io.InputStream
import java.net.URI

/**
 * Connects a page's `getDisplayMedia` (the [ScreenShareShim]) to Android's screen capture ([MediaProjectionFrameSource]).
 * One share at a time; the sharing page may ask again to swap what it shows. The user is asked in the browser's own UI before every request, and a banner stays up while sharing.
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
    }

    private class Session(val tab: EngineTab, val origin: String) {
        var source: FrameSource? = null
        var pipe: ParcelFileDescriptor? = null
        var reader: Reader? = null
        var asking = true
    }

    private val main = Handler(Looper.getMainLooper())
    private var session: Session? = null
    /** A second request from the sharing tab ("present something else"), until Android hands over the new capture. */
    private var next: Session? = null

    val isSharing: Boolean get() = session != null
    val sharingTab: EngineTab? get() = session?.tab

    /** Page -> native: `request`, `stop`, `stats:...`. */
    fun onPageMessage(tab: EngineTab, origin: String, message: String) {
        when {
            message == "request" -> request(tab, origin)
            message == "stop" -> if (session?.tab === tab) pageStopped()
            message.startsWith("stats:") || message.startsWith("log:") -> Log.i(TAG, "page ${message.take(200)}")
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
    fun onTabGone(tab: EngineTab) { if (session?.tab === tab) end(notifyPage = false) }
    fun onTabNavigated(tab: EngineTab) { if (session?.tab === tab) { Log.i(TAG, "page navigated: ending share"); end(notifyPage = true) } }

    /** The banner's Stop button. */
    fun stop() = end(notifyPage = true)

    /** Called when a page asks to share its screen, before the consent dialog (the chrome can offer the desktop site). */
    var onRequested: () -> Unit = {}

    private fun request(tab: EngineTab, origin: String) {
        Log.i(TAG, "request from $origin")
        onRequested()
        val old = session
        if (old != null && (old.tab !== tab || old.asking || next != null)) { reply(tab, "denied:$DENY_BUSY"); return }
        val s = Session(tab, origin)
        if (old == null) session = s else next = s
        presenter.askConsent(origin) { ok ->
            Log.i(TAG, "consent=${ok}")
            if (session !== s && next !== s) { reply(tab, "denied:0"); return@askConsent } // the request was ended meanwhile: always answer the page
            s.asking = false
            if (!ok) { forget(s); reply(tab, "denied:0"); return@askConsent }
            tab.setSharing(true) // before Android's prompt: picking another app sends this one to the background at once
            val src = MediaProjectionFrameSource(context, presenter::requestProjection, Events(s))
            s.source = src
            src.open()
        }
    }

    private inner class Events(private val s: Session) : FrameSource.Listener {
        override fun onOpened(pipe: ParcelFileDescriptor, width: Int, height: Int) {
            if (next === s) { // the service already swapped captures: retire the old reader and pipe only
                val old = session
                next = null
                session = s
                if (old != null) drop(old, taken = true)
            }
            if (session !== s) { try { pipe.close() } catch (_: Exception) {}; return }
            s.pipe = pipe
            Log.i(TAG, "opened ${width}x$height from ${s.origin}")
            s.reader = Reader(s, ParcelFileDescriptor.AutoCloseInputStream(pipe)).also { it.start() }
            presenter.showBanner(s.origin)
            reply(s.tab, "opened:$width:$height")
        }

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
        if (session == null) { s.tab.setSharing(false); presenter.hideBanner() }
    }

    /** Releases what [s] holds. [taken]: a newer source runs the capture service now, so leave it running. */
    private fun drop(s: Session, taken: Boolean) {
        if (taken) s.source?.detach() else s.source?.close()
        s.reader?.stop()
        try { s.pipe?.close() } catch (_: Exception) {}
        s.pipe = null
    }

    private fun reply(tab: EngineTab, text: String) = tab.postToPage(BRIDGE, text)

    /** Reads the pipe on its own thread, cuts it into frames and forwards them to the page in order. */
    private inner class Reader(private val s: Session, private val input: InputStream) {
        private val lock = Any()
        @Volatile private var running = true
        @Volatile private var lastReadNs = System.nanoTime()
        private var frames = 0L
        private var bytes = 0L
        private var lastLogNs = System.nanoTime()
        private val parser = AnnexBParser(
            onConfig = { codec -> main.post { if (session === s) s.tab.postToPage(BRIDGE, "config:$codec") } },
            onAccessUnit = { au ->
                frames++
                val out = ByteArray(au.data.size + 1)
                out[0] = if (au.isKey) 1 else 0
                System.arraycopy(au.data, 0, out, 1, au.data.size)
                main.post { if (session === s) s.tab.postToPage(BRIDGE, out) }
            },
        )

        fun start() {
            Thread({ readLoop() }, "mdx-frames").apply { isDaemon = true }.start()
            Thread({ idleLoop() }, "mdx-frames-idle").apply { isDaemon = true }.start()
        }

        fun stop() { running = false }

        private fun readLoop() {
            val chunk = ByteArray(32 * 1024)
            try {
                while (running) {
                    val n = input.read(chunk)
                    if (n < 0) break
                    lastReadNs = System.nanoTime()
                    bytes += n
                    synchronized(lock) { parser.feed(chunk, 0, n) }
                    val now = System.nanoTime()
                    if (now - lastLogNs > 5_000_000_000L) {
                        val secs = (now - lastLogNs) / 1e9
                        Log.i(TAG, "stream %.1f frames/s %.0f kB/s".format(frames / secs, bytes / 1024 / secs))
                        frames = 0; bytes = 0; lastLogNs = now
                    }
                }
            } catch (_: Exception) {
            }
            running = false
            // Normally onEnded arrives first; if it never does, do not leave the banner up forever.
            main.postDelayed({ if (session === s) end(notifyPage = true) }, 1500)
        }

        /** A static screen sends nothing, so a finished frame must not wait for the next one to be released. */
        private fun idleLoop() {
            while (running) {
                try { Thread.sleep(20) } catch (_: InterruptedException) { return }
                if (System.nanoTime() - lastReadNs > 120_000_000L) synchronized(lock) { if (parser.hasBufferedData) parser.flushIdle() }
            }
        }
    }

    companion object {
        private const val TAG = "MackShare"
        private const val DENY_BUSY = 4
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
            acceptOrigin = ::originAllowed,
        )
    }
}
