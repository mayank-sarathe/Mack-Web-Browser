package io.github.mackweb.browser.screenshare

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log

/**
 * Android cuts an app's camera and microphone once it is off screen unless a foreground service of those types runs.
 * This one runs only while a page is capturing. It must be started while the browser is visible.
 */
class CaptureService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_END) { // the notification's "End call"; with no browser left to ask, only the notification goes
            onEndCall?.invoke() ?: stopSelf()
            return START_NOT_STICKY
        }
        fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
        var types = 0
        if (intent?.getBooleanExtra(EXTRA_CAMERA, false) == true && granted(Manifest.permission.CAMERA)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        if (intent?.getBooleanExtra(EXTRA_MIC, false) == true && granted(Manifest.permission.RECORD_AUDIO)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if (types == 0) { stopSelf(); return START_NOT_STICKY }
        try {
            startForeground(NOTE_ID, notification(), types)
        } catch (e: RuntimeException) { // started from the background: Android refuses, and the call simply loses capture there
            Log.w("MackShare", "call service refused: ${e.javaClass.simpleName}")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) { stopSelf() }

    /** The language chosen in Mack's Settings, which before Android 13 reaches only activities. */
    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(androidx.core.content.ContextCompat.getContextForLanguage(base))

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.calls_channel), NotificationManager.IMPORTANCE_LOW))
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let { PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE) }
        val end = PendingIntent.getService(this, 0, Intent(this, CaptureService::class.java).setAction(ACTION_END), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.presence_audio_online)
            .setContentTitle(getString(R.string.call_in_use)).setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.call_end), end).build()).build()
    }

    companion object {
        private const val CHANNEL = "call_capture"
        private const val NOTE_ID = 4712
        private const val ACTION_END = "io.github.mackweb.browser.END_CALL"
        /** Set while a page is capturing: ends every call. */
        var onEndCall: (() -> Unit)? = null
        private const val EXTRA_CAMERA = "camera"; private const val EXTRA_MIC = "mic"

        fun update(context: Context, camera: Boolean, mic: Boolean) {
            val i = Intent(context, CaptureService::class.java).putExtra(EXTRA_CAMERA, camera).putExtra(EXTRA_MIC, mic)
            try { if (camera || mic) context.startService(i) else context.stopService(i) } catch (e: RuntimeException) { Log.w("MackShare", "call service: ${e.javaClass.simpleName}") }
        }
    }
}
