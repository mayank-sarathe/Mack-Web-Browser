package io.github.mackweb.browser.screenshare

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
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
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.OutputStream

/**
 * Foreground service (type mediaProjection) that mirrors the screen into a hardware H.264 encoder and writes the raw
 * Annex-B stream to a pipe, the same bytes MackDex's frame service sends. Lives only while a share is running.
 */
class ProjectionService : Service() {
    interface Callback {
        fun onReady(pipe: ParcelFileDescriptor, width: Int, height: Int)
        fun onStopped(reason: Int)
        fun onFailed(reason: String)
    }

    private val main = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var codec: MediaCodec? = null
    private var out: OutputStream? = null
    @Volatile private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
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
        mp.registerCallback(object : MediaProjection.Callback() { override fun onStop() { if (projection === mp) teardown(FrameSource.END_CLOSED) } }, main) // required before createVirtualDisplay on Android 14+
        val bounds = getSystemService(android.view.WindowManager::class.java).maximumWindowMetrics.bounds
        val upright = bounds.height() > bounds.width() // the limit is given for a screen on its side: turn it with the screen
        val (w, h) = fit(bounds.width(), bounds.height(), if (upright) maxH else maxW, if (upright) maxW else maxH)
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate.coerceIn(500_000, 8_000_000))
            setInteger(MediaFormat.KEY_FRAME_RATE, 15)
            setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, 15f) // a surface input otherwise encodes at the screen's 60 fps or more
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 200_000L) // a still screen keeps producing frames
        }
        val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        codec = enc
        enc.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = enc.createInputSurface()
        enc.start()
        display = mp.createVirtualDisplay("mackdex-share", w, h, resources.displayMetrics.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null)
        val pipe = ParcelFileDescriptor.createPipe()
        out = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
        running = true
        Thread({ drain(enc) }, "mdx-projection").apply { isDaemon = true }.start()
        current?.onReady(pipe[0], w, h)
    }

    private fun drain(enc: MediaCodec) {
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
                    out?.write(bytes) // SPS/PPS arrive as the first (codec-config) buffer; the page-side parser prefixes them to key frames
                }
                enc.releaseOutputBuffer(i, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        } catch (_: java.io.IOException) { // the reader closed its end: the share is over
        } catch (e: Exception) { reason = FrameSource.END_CAPTURE_FAILED; Log.w(TAG, "encoder stopped: ${e.javaClass.simpleName}") }
        main.post { if (codec === enc) teardown(reason) } // not the encoder that replaced this one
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
        try { display?.release() } catch (_: Exception) {}
        try { codec?.stop() } catch (_: Exception) {}
        try { codec?.release() } catch (_: Exception) {}
        try { out?.close() } catch (_: Exception) {}
        try { old?.stop() } catch (_: Exception) {}
        display = null; codec = null; out = null
    }

    override fun onDestroy() { teardown(null); if (instance === this) instance = null; super.onDestroy() }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Screen sharing", NotificationManager.IMPORTANCE_LOW))
        return Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle("Mack is sharing your screen").setOngoing(true).build()
    }

    companion object {
        private const val TAG = "MackShare"
        private const val CHANNEL = "screen_share"
        private const val NOTE_ID = 4711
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

        fun stop(context: Context) { current = null; context.stopService(Intent(context, ProjectionService::class.java)) }

        /** The largest even-sized rectangle with the screen's aspect that fits inside [maxW] x [maxH]. */
        fun fit(screenW: Int, screenH: Int, maxW: Int, maxH: Int): Pair<Int, Int> {
            val s = minOf(maxW.toFloat() / screenW, maxH.toFloat() / screenH, 1f)
            return Pair(((screenW * s).toInt() / 2 * 2).coerceAtLeast(2), ((screenH * s).toInt() / 2 * 2).coerceAtLeast(2))
        }
    }
}
