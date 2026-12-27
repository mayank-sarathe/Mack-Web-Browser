package io.github.mackweb.browser.screenshare

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Looper

/**
 * Android's own screen-capture prompt, then [ProjectionService] encodes the screen to H.264 into a pipe.
 * Needs no other app. [ask] launches the system consent intent from the activity and returns its result.
 */
class MediaProjectionFrameSource(
    context: Context,
    private val ask: (Intent, (Int, Intent?) -> Unit) -> Unit,
    private val listener: FrameSource.Listener,
) : FrameSource {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var closed = false
    override var started = false
        private set

    override fun open(width: Int, height: Int, bitrate: Int) {
        if (closed) return
        val mpm = context.getSystemService(MediaProjectionManager::class.java)
        if (mpm == null) { listener.onUnavailable("This device cannot capture the screen"); return }
        // Android's own prompt, unrestricted: on Android 14 and newer it offers both a single app and the entire screen.
        ask(mpm.createScreenCaptureIntent()) { code, data ->
            if (closed) return@ask
            if (code != Activity.RESULT_OK || data == null) { listener.onDenied(); return@ask } // the user dismissed Android's prompt
            started = true
            listener.onGranted()
            ProjectionService.start(context, code, data, width, height, bitrate, object : ProjectionService.Callback {
                override fun onReady(width: Int, height: Int) { main.post { if (!closed) listener.onOpened(width, height) } }
                override fun onHidden() { main.post { if (!closed) listener.onContentHidden() } }
                override fun onData(bytes: ByteArray) { if (!closed) listener.onData(bytes) }
                override fun onStopped(reason: Int) { main.post { if (!closed) listener.onEnded(reason) } }
                override fun onFailed(reason: String) { main.post { if (!closed) listener.onUnavailable(reason) } }
            })
        }
    }

    override fun detach() { closed = true }
    override fun requestKeyFrame() { if (started && !closed) ProjectionService.requestKeyFrame() }

    override fun close() {
        if (closed) return
        closed = true
        if (started) ProjectionService.stop(context)
    }
}
