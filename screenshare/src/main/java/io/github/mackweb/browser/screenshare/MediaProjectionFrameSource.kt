package io.github.mackweb.browser.screenshare

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor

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
    private var started = false

    override fun open(width: Int, height: Int, bitrate: Int) {
        val mpm = context.getSystemService(MediaProjectionManager::class.java)
        if (mpm == null) { listener.onUnavailable("This device cannot capture the screen"); return }
        // Android 14 offers "a single app" by default, which captures nothing while that app is not on screen: ask for the whole screen.
        val consent = if (Build.VERSION.SDK_INT >= 34) mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        else mpm.createScreenCaptureIntent()
        ask(consent) { code, data ->
            if (closed) return@ask
            if (code != Activity.RESULT_OK || data == null) { listener.onDenied(); return@ask } // the user dismissed Android's prompt
            started = true
            ProjectionService.start(context, code, data, width, height, bitrate, object : ProjectionService.Callback {
                override fun onReady(pipe: ParcelFileDescriptor, width: Int, height: Int) {
                    main.post { if (closed) try { pipe.close() } catch (_: Exception) {} else listener.onOpened(pipe, width, height) }
                }
                override fun onStopped(reason: Int) { main.post { if (!closed) listener.onEnded(reason) } }
                override fun onFailed(reason: String) { main.post { if (!closed) listener.onUnavailable(reason) } }
            })
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        if (started) ProjectionService.stop(context)
    }
}
