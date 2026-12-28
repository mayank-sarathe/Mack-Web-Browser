package io.github.mackweb.browser.engine.webview

import android.os.SystemClock
import android.util.Log
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import io.github.mackweb.browser.engine.FrameAudio
import io.github.mackweb.browser.engine.FrameBeats

/**
 * The WebView side of [FrameAudio] for one tab. A frame's message can only set the time it was last heard: it reaches nothing else
 * of the browser. All calls, the message callback included, are on the main thread.
 */
internal class FrameAudioBridge {
    private val port = "__mka" + java.util.UUID.randomUUID().toString().replace("-", "")
    private val beats = FrameBeats<JavaScriptReplyProxy>()

    val audible get() = beats.audible(SystemClock.elapsedRealtime())

    /** Into a new WebView, before it loads. Does nothing on a WebView too old for it: frames are then not heard, as before. */
    fun install(view: WebView) {
        beats.clear()
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) || !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        try {
            WebViewCompat.addWebMessageListener(view, port, setOf("*")) { _, message, _, isMainFrame, reply ->
                if (!isMainFrame && message.type == WebMessageCompat.TYPE_STRING) beats.message(reply, message.data.orEmpty(), SystemClock.elapsedRealtime())
            }
            WebViewCompat.addDocumentStartJavaScript(view, FrameAudio.script(port), setOf("*"))
        } catch (e: IllegalArgumentException) {
            Log.w("MackDexTab", "frame audio not installed: ${e.javaClass.simpleName}")
        }
    }

    fun pause() { tell(FrameAudio.PAUSE); beats.silence() }
    fun resume() = tell(FrameAudio.PLAY)
    /** The page is gone, and its frames with it. */
    fun clear() = beats.clear()

    private fun tell(word: String) = beats.frames().forEach {
        try { it.postMessage(word) } catch (e: Exception) { Log.w("MackDexTab", "frame audio: ${e.javaClass.simpleName}") }
    }
}
