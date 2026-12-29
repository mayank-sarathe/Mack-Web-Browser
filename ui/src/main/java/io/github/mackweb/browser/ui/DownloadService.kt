package io.github.mackweb.browser.ui

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import io.github.mackweb.browser.engine.ByteFormat
import io.github.mackweb.browser.engine.DownloadNotifier

/** What the service needs from the running [DownloadController] (a plain hook so the service never holds UI objects). */
object DownloadHub {
    @Volatile var controller: DownloadController? = null
}

/**
 * Keeps the process alive while transfers run (foreground service of type dataSync) and shows one throttled notification:
 * speed, connections, percent, time left, with Pause all / Cancel all. Android limits dataSync services to a few hours a day;
 * when it calls [onTimeout] the downloads are paused (their byte maps are already saved) and the service ends cleanly, never crashing.
 */
class DownloadService : Service() {
    private val ui = Handler(Looper.getMainLooper())
    private var started = false
    private var idleSince = 0L

    private val tick = object : Runnable {
        override fun run() {
            val c = DownloadHub.controller
            val snap = c?.liveSummary()
            if (c == null || snap == null || snap.active == 0) {
                if (idleSince == 0L) idleSince = System.currentTimeMillis()
                if (System.currentTimeMillis() - idleSince > 2500) { stopForegroundCompat(); stopSelf(); return }
            } else {
                idleSince = 0L
                val n = build(this@DownloadService, snap)
                if (!started) { startFg(n); started = true } else nm().notify(ID, n)
            }
            ui.postDelayed(this, 1000)
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun attachBaseContext(base: Context) = super.attachBaseContext(base.inAppLanguage())

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        channel(this)
        when (intent?.action) {
            ACTION_PAUSE -> DownloadHub.controller?.pauseAll()
            ACTION_CANCEL -> DownloadHub.controller?.cancelAll()
        }
        // Android requires startForeground soon after startForegroundService, even when there is nothing to show yet.
        if (!started) { startFg(build(this, DownloadNotifier.Summary(1, 0, 0, -1, 0.0, 0, 0))); started = true }
        ui.removeCallbacks(tick); ui.post(tick)
        return START_NOT_STICKY
    }

    private fun startFg(n: Notification) {
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(ID, n)
    }

    @Suppress("DEPRECATION")
    private fun stopForegroundCompat() { if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else stopForeground(true) }

    /** Android 15+: the dataSync time budget ran out. Pause everything (byte maps are saved) and stop; the user can resume from Downloads. */
    override fun onTimeout(startId: Int, fgsType: Int) { handleTimeout() }
    override fun onTimeout(startId: Int) { handleTimeout() }

    private fun handleTimeout() {
        DownloadHub.controller?.pauseAll()
        ui.removeCallbacks(tick)
        stopForegroundCompat()
        runCatching {
            nm().notify(ID + 1, Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle(this.getString(R.string.downloads_paused))
                .setContentText(this.getString(R.string.background_limit)).setContentIntent(openIntent(this)).setAutoCancel(true).build())
        }
        stopSelf()
    }

    override fun onDestroy() { ui.removeCallbacks(tick); super.onDestroy() }

    private fun nm() = getSystemService(NotificationManager::class.java)

    companion object {
        const val CHANNEL = "downloads"
        const val ID = 4107
        const val ACTION_PAUSE = "io.github.mackweb.browser.DL_PAUSE"
        const val ACTION_CANCEL = "io.github.mackweb.browser.DL_CANCEL"

        fun channel(c: Context) {
            val nm = c.getSystemService(NotificationManager::class.java)
            // Creating a channel that exists only renames it, so the name follows the language.
            nm.createNotificationChannel(NotificationChannel(CHANNEL, c.getString(R.string.downloads), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        }

        /** Starts (or keeps) the service. Called from the foreground UI when a download begins, so Android allows it. */
        fun ensure(c: Context) {
            try { c.startForegroundService(Intent(c, DownloadService::class.java)) } catch (_: Exception) { /* background start refused: the download still runs while the app is open */ }
        }

        private fun openIntent(c: Context) = PendingIntent.getActivity(c, 0, c.packageManager.getLaunchIntentForPackage(c.packageName)?.apply { putExtra("open", "mackdex://downloads") }, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        private fun action(c: Context, a: String, code: Int) = PendingIntent.getService(c, code, Intent(c, DownloadService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        fun build(c: Context, s: DownloadNotifier.Summary): Notification {
            val b = Notification.Builder(c, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download).setOnlyAlertOnce(true).setOngoing(true).setContentIntent(openIntent(c))
                .setContentTitle(c.notificationTitle(s)).setContentText(c.notificationLine(s))
                .addAction(Notification.Action.Builder(null, c.getString(R.string.pause), action(c, ACTION_PAUSE, 1)).build())
                .addAction(Notification.Action.Builder(null, c.getString(R.string.cancel), action(c, ACTION_CANCEL, 2)).build())
            if (s.total > 0) b.setProgress(1000, (s.done * 1000 / s.total).toInt().coerceIn(0, 1000), false) else b.setProgress(0, 0, true)
            return b.build()
        }
    }
}
