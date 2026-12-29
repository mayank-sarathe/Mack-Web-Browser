package io.github.mackweb.browser.screenshare

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import io.github.mackweb.browser.engine.TaskRemoval

/**
 * Foreground service (type mediaProjection) that mirrors the screen into a hardware H.264 encoder and hands on its
 * Annex-B output. Lives only while a share is running.
 */
class ProjectionService : Service() {
    interface Callback {
        fun onReady(width: Int, height: Int)
        fun onData(bytes: ByteArray)
        fun onHidden()
        fun onStopped(reason: Int)
        fun onFailed(reason: String)
    }

    private val main = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var codec: MediaCodec? = null
    private var width = 0
    private var height = 0
    private var limit = Triple(1280, 800, 3_000_000)
    private val screen = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) { if (Build.VERSION.SDK_INT < 34 && id == android.view.Display.DEFAULT_DISPLAY) screenBounds().let { resize(it.width(), it.height()) } }
    }
    @Volatile private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() { super.onCreate(); instance = this }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { // the notification's "Stop sharing"
            onStopRequested?.invoke() ?: teardown(null)
            return START_NOT_STICKY
        }
        val code = intent?.getIntExtra(EXTRA_CODE, 0) ?: 0
        @Suppress("DEPRECATION") val data = intent?.getParcelableExtra<Intent>(EXTRA_DATA)
        if (intent == null || data == null) { fail("No screen-capture permission"); return START_NOT_STICKY }
        try {
            startForeground(NOTE_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            release() // a share being replaced: let the old capture go, keep the service
            capture(code, data, intent.getIntExtra(EXTRA_W, 1280), intent.getIntExtra(EXTRA_H, 800), intent.getIntExtra(EXTRA_BR, 3_000_000))
        } catch (e: Exception) {
            Log.w(TAG, "projection failed: ${e.javaClass.simpleName}")
            fail("Could not start screen capture")
        }
        return START_NOT_STICKY
    }

    private fun capture(code: Int, data: Intent, maxW: Int, maxH: Int, bitrate: Int) {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val mp = mpm.getMediaProjection(code, data) ?: throw IllegalStateException("no projection")
        projection = mp
        limit = Triple(maxW, maxH, bitrate)
        mp.registerCallback(object : MediaProjection.Callback() { // required before createVirtualDisplay on Android 14+
            override fun onStop() { if (projection === mp) teardown(FrameSource.END_CLOSED) }
            // Rotation, or a single shared app that is not the shape of the screen.
            override fun onCapturedContentResize(width: Int, height: Int) { Log.i(TAG, "captured size ${width}x$height"); if (projection === mp) resize(width, height) }
            override fun onCapturedContentVisibilityChanged(isVisible: Boolean) { // only one shared app goes out of view while the screen is on
                Log.i(TAG, "captured content visible=$isVisible")
                if (!isVisible && projection === mp && getSystemService(android.os.PowerManager::class.java).isInteractive) current?.onHidden()
            }
        }, main)
        val bounds = screenBounds()
        val (w, h) = size(bounds.width(), bounds.height())
        val enc = encoder(w, h)
        display = mp.createVirtualDisplay("mackdex-share", w, h, resources.displayMetrics.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, codecSurface, null, null)
        getSystemService(DisplayManager::class.java).registerDisplayListener(screen, main)
        width = w; height = h
        running = true
        current?.onReady(w, h)
        startDraining(enc)
    }

    private fun screenBounds() = getSystemService(android.view.WindowManager::class.java).maximumWindowMetrics.bounds

    private fun size(w: Int, h: Int): Pair<Int, Int> {
        val (maxW, maxH) = limit
        val upright = h > w // the limit is given for a screen on its side: turn it with the screen
        return fit(w, h, if (upright) maxH else maxW, if (upright) maxW else maxH)
    }

    private var codecSurface: android.view.Surface? = null

    private fun encoder(w: Int, h: Int): MediaCodec {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, limit.third.coerceIn(500_000, 8_000_000))
            setInteger(MediaFormat.KEY_FRAME_RATE, 15)
            setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, 15f) // a surface input otherwise encodes at the screen's 60 fps or more
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 200_000L) // a still screen keeps producing frames
        }
        val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        codec = enc
        enc.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codecSurface = enc.createInputSurface()
        enc.start()
        return enc
    }

    /** A new encoder on the same VirtualDisplay: a projection allows only one display. */
    private fun resize(screenW: Int, screenH: Int) {
        val d = display ?: return
        if (screenW <= 0 || screenH <= 0) return
        val (w, h) = size(screenW, screenH)
        if (w == width && h == height) return
        try {
            val enc = encoder(w, h) // the old encoder's thread sees it was replaced, and releases it
            d.resize(w, h, resources.displayMetrics.densityDpi)
            d.surface = codecSurface
            width = w; height = h
            startDraining(enc)
        } catch (e: Exception) {
            Log.w(TAG, "resize failed: ${e.javaClass.simpleName}")
            teardown(FrameSource.END_CAPTURE_FAILED)
        }
    }

    private fun startDraining(enc: MediaCodec) {
        val sink = current
        Thread({ drain(enc, sink) }, "mdx-projection").apply { isDaemon = true }.start()
    }

    /** Owns [enc] from here on: it alone releases it, so a release never races a buffer in use. */
    private fun drain(enc: MediaCodec, sink: Callback?) {
        val info = MediaCodec.BufferInfo()
        var reason = FrameSource.END_CLOSED
        try {
            while (running && codec === enc) {
                val i = enc.dequeueOutputBuffer(info, 100_000L)
                if (i < 0) continue
                val buf = enc.getOutputBuffer(i)
                if (buf != null && info.size > 0) {
                    val bytes = ByteArray(info.size)
                    buf.position(info.offset); buf.get(bytes)
                    sink?.onData(bytes) // SPS/PPS arrive as the first (codec-config) buffer; the parser prefixes them to key frames
                }
                enc.releaseOutputBuffer(i, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        } catch (e: Exception) { reason = FrameSource.END_CAPTURE_FAILED; Log.w(TAG, "encoder stopped: ${e.javaClass.simpleName}") }
        try { enc.stop() } catch (_: Exception) {}
        try { enc.release() } catch (_: Exception) {}
        main.post { if (codec === enc) teardown(reason) } // not an encoder that was replaced
    }

    private fun fail(why: String) { current?.onFailed(why); teardown(null) }

    /** Releases the display, encoder, projection and pipe, in that order. Idempotent. [reason] null: report nothing. */
    private fun teardown(reason: Int?) {
        val had = running || projection != null
        release()
        if (had && reason != null) current?.onStopped(reason)
        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
    }

    private fun release() {
        running = false
        val old = projection
        projection = null // before stop(), so its onStop callback is not taken for the user ending the share
        try { getSystemService(DisplayManager::class.java).unregisterDisplayListener(screen) } catch (_: Exception) {}
        try { display?.release() } catch (_: Exception) {}
        try { old?.stop() } catch (_: Exception) {}
        display = null; codec = null
    }

    /** Mack was swiped away from Recents: nothing is left to show that the screen is shared, or to stop it in. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!TaskRemoval.endsBrowser(rootIntent?.component?.className)) return
        onStopRequested?.invoke()
        teardown(null)
    }

    override fun onDestroy() { teardown(null); if (instance === this) instance = null; super.onDestroy() }

    /** The language chosen in Mack's Settings, which before Android 13 reaches only activities. */
    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(androidx.core.content.ContextCompat.getContextForLanguage(base))

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.share_channel), NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0, Intent(this, ProjectionService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle(getString(R.string.share_running)).setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.share_stop), stop).build()).build()
    }

    companion object {
        private const val TAG = "MackShare"
        private const val CHANNEL = "screen_share"
        private const val NOTE_ID = 4711
        private const val ACTION_STOP = "io.github.mackweb.browser.STOP_SHARING"
        /** Set while a share is allowed: ends it. */
        var onStopRequested: (() -> Unit)? = null
        private const val EXTRA_CODE = "code"; private const val EXTRA_DATA = "data"
        private const val EXTRA_W = "w"; private const val EXTRA_H = "h"; private const val EXTRA_BR = "br"
        @Volatile private var current: Callback? = null
        @Volatile private var instance: ProjectionService? = null

        fun start(context: Context, code: Int, data: Intent, w: Int, h: Int, bitrate: Int, cb: Callback) {
            current = cb
            val i = Intent(context, ProjectionService::class.java).putExtra(EXTRA_CODE, code).putExtra(EXTRA_DATA, data)
                .putExtra(EXTRA_W, w).putExtra(EXTRA_H, h).putExtra(EXTRA_BR, bitrate)
            context.startForegroundService(i)
        }

        fun requestKeyFrame() {
            try { instance?.codec?.setParameters(android.os.Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) } catch (_: Exception) {}
        }

        fun stop(context: Context) { current = null; context.stopService(Intent(context, ProjectionService::class.java)) }

        /** The largest even-sized rectangle with the screen's aspect that fits inside [maxW] x [maxH]. */
        fun fit(screenW: Int, screenH: Int, maxW: Int, maxH: Int): Pair<Int, Int> {
            val s = minOf(maxW.toFloat() / screenW, maxH.toFloat() / screenH, 1f)
            return Pair(((screenW * s).toInt() / 2 * 2).coerceAtLeast(2), ((screenH * s).toInt() / 2 * 2).coerceAtLeast(2))
        }
    }
}
