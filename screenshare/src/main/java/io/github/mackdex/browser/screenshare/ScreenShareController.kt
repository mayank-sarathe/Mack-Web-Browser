package io.github.mackdex.browser.screenshare

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Log
import io.github.mackdex.browser.engine.EngineTab
import io.github.mackdex.browser.engine.PageBridge
import io.github.mackdex.browser.engine.UrlPolicy
import java.io.InputStream
import java.net.URI

/**
 * Connects a page's `getDisplayMedia` (the [ScreenShareShim]) to MackDex's frame service ([FrameClient]).
 * One share at a time. The user is asked in the browser's own UI before every request, and a banner stays up while sharing.
 */
class ScreenShareController(private val context: Context, private val presenter: Presenter) : FrameSource.Listener {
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
        val flow = ShareFlow()
        var pipe: ParcelFileDescriptor? = null
        var reader: Reader? = null
        var asking = true
    }

    private val main = Handler(Looper.getMainLooper())
    private var session: Session? = null

    val isSharing: Boolean get() = session != null
    val sharingTab: EngineTab? get() = session?.tab

    /** Page -> native: `request`, `stop`, `stats:...`. */
    fun onPageMessage(tab: EngineTab, origin: String, message: String) {
        when {
            message == "request" -> request(tab, origin)
            message == "stop" -> if (session?.tab === tab) end(notifyPage = false)
            message.startsWith("stats:") || message.startsWith("log:") -> Log.i(TAG, "page ${message.take(200)}")
        }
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
        if (session != null) { reply(tab, "denied:${FrameClient.DENY_BUSY}"); return }
        val s = Session(tab, origin)
        s.flow.asked()
        session = s
        presenter.askConsent(origin) { ok ->
            Log.i(TAG, "consent=${ok}")
            if (session !== s) { reply(tab, "denied:0"); return@askConsent } // the request was ended meanwhile: always answer the page
            s.asking = false
            if (!ok) { s.flow.declined(); session = null; reply(tab, "denied:0"); return@askConsent }
            startSource(s, s.flow.consented(FrameClient.isMackDexInstalled(context), FrameClient.isMackDexTrusted(context)))
        }
    }

    /** MackDex when it is installed and trusted; otherwise (or when it refuses) Android's own screen capture. */
    private fun startSource(s: Session, kind: SourceKind) {
        Log.i(TAG, "source=$kind")
        val src: FrameSource = when (kind) {
            SourceKind.MACKDEX -> FrameClient(context, this)
            SourceKind.STANDALONE -> MediaProjectionFrameSource(context, presenter::requestProjection, this)
        }
        s.source = src
        src.open()
    }

    private fun fallBack(s: Session, why: String) {
        s.source?.close()
        presenter.notify("$why Using Android's screen capture instead.")
        startSource(s, SourceKind.STANDALONE)
    }

    override fun onOpened(pipe: ParcelFileDescriptor, width: Int, height: Int) {
        val s = session
        if (s == null) { try { pipe.close() } catch (_: Exception) {} ; return }
        s.pipe = pipe
        s.flow.opened()
        Log.i(TAG, "opened ${width}x$height from ${s.origin}")
        s.reader = Reader(s, ParcelFileDescriptor.AutoCloseInputStream(pipe)).also { it.start() }
        presenter.showBanner(s.origin)
        reply(s.tab, "opened:$width:$height")
    }

    override fun onDenied(reason: Int) {
        val s = session ?: return
        Log.i(TAG, "denied $reason")
        if (s.flow.onDenied(reason) == ShareFlow.Next.FALLBACK) { fallBack(s, denyText(reason)); return }
        presenter.notify(denyText(reason))
        reply(s.tab, "denied:$reason")
        cleanup(s)
    }

    override fun onEnded(reason: Int) {
        val s = session ?: return
        Log.i(TAG, "ended $reason")
        if (reason == FrameClient.END_CAPTURE_FAILED) presenter.notify("The screen capture stopped unexpectedly.")
        reply(s.tab, "ended:$reason")
        cleanup(s)
    }

    override fun onUnavailable(reason: String) {
        val s = session ?: return
        Log.i(TAG, "unavailable: $reason")
        if (s.flow.onUnavailable() == ShareFlow.Next.FALLBACK) { fallBack(s, "MackDex is not available."); return }
        presenter.notify(reason)
        reply(s.tab, "denied:9")
        cleanup(s)
    }

    private fun end(notifyPage: Boolean) {
        val s = session ?: return
        if (s.asking) presenter.dismissConsent()
        s.source?.close()                 // MackDex: MSG_CLOSE and it closes its end of the pipe; standalone: stops the projection service
        if (notifyPage) reply(s.tab, if (s.asking) "denied:0" else "stop")
        cleanup(s)
    }

    private fun cleanup(s: Session) {
        if (session === s) session = null
        s.flow.end()
        s.source?.close()
        s.reader?.stop()
        try { s.pipe?.close() } catch (_: Exception) {}
        s.pipe = null
        presenter.hideBanner()
    }

    private fun reply(tab: EngineTab, text: String) = tab.postToPage(BRIDGE, text)

    private fun denyText(reason: Int) = when (reason) {
        FrameClient.DENY_CALLER -> "MackDex does not trust this browser (signing key mismatch)."
        FrameClient.DENY_SWITCH_OFF -> "Screen sharing is off. Turn on \"Let MackDex Browser share the screen\" in MackDex, Settings > Work Mode."
        FrameClient.DENY_HELPER -> "MackDex's screen helper is not available. Check it in MackDex."
        FrameClient.DENY_BUSY -> "Another screen share is already running."
        0 -> "Screen sharing was cancelled."
        else -> "The screen share request was rejected."
    }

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
            // Normally MackDex's MSG_ENDED arrives first; if it never does, do not leave the banner up forever.
            main.postDelayed({ if (session === s) end(notifyPage = true) }, 1500)
        }

        /** A static screen sends nothing, so a finished frame must not wait for the next one to be released. */
        private fun idleLoop() {
            while (running) {
                try { Thread.sleep(20) } catch (_: InterruptedException) { return }
                if (System.nanoTime() - lastReadNs > 40_000_000L) synchronized(lock) { if (parser.hasBufferedData) parser.flushIdle() }
            }
        }
    }

    companion object {
        private const val TAG = "MackDexShare"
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
            documentStartScript = ScreenShareShim.SCRIPT,
            acceptOrigin = ::originAllowed,
        )
    }
}
