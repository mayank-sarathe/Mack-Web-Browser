package io.github.mackweb.browser.ui

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.IBinder

/** What the notification shows. [title] is already safe to show outside Mack. */
data class Playback(val title: String, val playing: Boolean)

/** What the service needs from the running [PlaybackController] (a plain hook so the service never holds UI objects). */
interface PlaybackSource {
    fun current(): Playback?
    fun play()
    fun pause()
    fun stop()
}

object MediaHub {
    @Volatile var source: PlaybackSource? = null
}

/**
 * The foreground service of type mediaPlayback and its media notification, up while there is something in [MediaHub] to show.
 * It is never stopped from outside: it looks at the hub and ends itself, so a start is always answered with startForeground.
 */
class MediaPlaybackService : Service() {
    private var session: MediaSession? = null
    private var shown: Playback? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun attachBaseContext(base: Context) = super.attachBaseContext(base.inAppLanguage())

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel( // every time: an existing channel takes the new name, so it follows the language
            NotificationChannel(CHANNEL, this.getString(R.string.playback_channel), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        session = MediaSession(this, "mack-playback").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { MediaHub.source?.play() }
                override fun onPause() { MediaHub.source?.pause() }
                override fun onStop() { MediaHub.source?.stop() }
                override fun onCustomAction(action: String, extras: android.os.Bundle?) { if (action == ACTION_STOP) MediaHub.source?.stop() }
            })
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        running = this
        shown = null
        when (intent?.action) {
            ACTION_PLAY -> MediaHub.source?.play()
            ACTION_PAUSE -> MediaHub.source?.pause()
            ACTION_STOP -> MediaHub.source?.stop()
        }
        show()
        return START_NOT_STICKY
    }

    private fun show() {
        val now = MediaHub.source?.current()
        if (now != null && now == shown) return
        val s = session ?: return
        // With nothing left, the notification is still put up once: a started foreground service must do that before it ends.
        val p = now ?: Playback(getString(applicationInfo.labelRes), false)
        s.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, p.title).build())
        s.setPlaybackState(
            PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP)
                .addCustomAction(ACTION_STOP, this.getString(R.string.stop_word), android.R.drawable.ic_menu_close_clear_cancel)
                .setState(if (p.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                .build(),
        )
        s.isActive = now != null
        try { startForeground(ID, notification(p, s), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) } catch (_: Exception) { /* refused from the background: the sound goes on while the process does */ }
        shown = now
        if (now == null) {
            running = null
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun notification(p: Playback, s: MediaSession): Notification {
        fun action(icon: Int, label: String, what: String) = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, icon), label,
            PendingIntent.getService(this, what.hashCode(), Intent(this, MediaPlaybackService::class.java).setAction(what), PendingIntent.FLAG_IMMUTABLE),
        ).build()
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let { PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE) }
        return Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_media_play).setContentTitle(p.title)
            .setContentIntent(open).setOnlyAlertOnce(true).setOngoing(p.playing)
            .addAction(if (p.playing) action(android.R.drawable.ic_media_pause, this.getString(R.string.pause), ACTION_PAUSE) else action(android.R.drawable.ic_media_play, this.getString(R.string.play_word), ACTION_PLAY))
            .addAction(action(android.R.drawable.ic_menu_close_clear_cancel, this.getString(R.string.stop_word), ACTION_STOP))
            .setStyle(Notification.MediaStyle().setMediaSession(s.sessionToken).setShowActionsInCompactView(0, 1))
            .build()
    }

    /** Mack swiped away from Recents. */
    override fun onTaskRemoved(rootIntent: Intent?) { MediaHub.source?.stop(); super.onTaskRemoved(rootIntent) }

    override fun onDestroy() {
        if (running === this) running = null
        session?.release(); session = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "playback"
        private const val ID = 4207
        private const val ACTION_PLAY = "io.github.mackweb.browser.MEDIA_PLAY"
        private const val ACTION_PAUSE = "io.github.mackweb.browser.MEDIA_PAUSE"
        private const val ACTION_STOP = "io.github.mackweb.browser.MEDIA_STOP"
        private var running: MediaPlaybackService? = null

        /** Brings the notification in step with [MediaHub]. It is first started by something the user just did, with Mack in front. */
        fun update(c: Context) {
            running?.let { it.show(); return }
            if (MediaHub.source?.current() == null) return
            try { c.startForegroundService(Intent(c, MediaPlaybackService::class.java)) } catch (_: Exception) { /* background start refused */ }
        }
    }
}
