package io.github.mackdex.browser.screenshare

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import androidx.core.os.BundleCompat

/**
 * Client for MackDex's screen-frame service, matching docs/BROWSER_IPC.md (v1).
 * Stub: nothing in the UI calls it yet, and the page-side getDisplayMedia shim does not exist yet.
 * The caller must ask the user, in the browser's own UI, before every [open].
 */
class FrameClient(context: Context, private val listener: Listener) {
    interface Listener {
        fun onOpened(pipe: ParcelFileDescriptor, width: Int, height: Int)
        fun onDenied(reason: Int)
        fun onEnded(reason: Int)
        fun onUnavailable(reason: String)
    }

    private val context = context.applicationContext
    private val replies = Messenger(Handler(Looper.getMainLooper()) { handleReply(it); true })
    private var service: Messenger? = null
    private var bound = false
    private var pendingOpen: Bundle? = null
    private val timeout = Handler(Looper.getMainLooper())

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            Log.i(TAG, "FrameService connected")
            timeout.removeCallbacksAndMessages(null)
            service = Messenger(binder)
            pendingOpen?.let { send(MSG_OPEN, it) }
            pendingOpen = null
        }
        override fun onServiceDisconnected(name: ComponentName) { service = null }
        // The service refused to hand out a binder (MackDex returns null when its own caller check fails).
        override fun onNullBinding(name: ComponentName) {
            Log.w(TAG, "FrameService returned a null binder")
            timeout.removeCallbacksAndMessages(null)
            release()
            listener.onUnavailable("MackDex did not accept the connection")
        }
    }

    fun open(width: Int = 1280, height: Int = 800, bitrate: Int = 3_000_000) {
        if (!isMackDexTrusted(context)) { listener.onUnavailable("MackDex is missing or not signed with the same key"); return }
        val data = Bundle().apply {
            putInt(KEY_WIDTH, width.coerceIn(320, 1920))
            putInt(KEY_HEIGHT, height.coerceIn(200, 1200))
            putInt(KEY_BITRATE, bitrate.coerceIn(500_000, 8_000_000))
        }
        if (service != null) { send(MSG_OPEN, data); return }
        pendingOpen = data
        if (bound) return
        val intent = Intent(ACTION).setComponent(ComponentName(MACKDEX_PACKAGE, SERVICE_CLASS))
        bound = try { context.bindService(intent, connection, Context.BIND_AUTO_CREATE) } catch (e: SecurityException) { false }
        if (!bound) { pendingOpen = null; listener.onUnavailable("Could not bind to MackDex (permission or service missing)"); return }
        timeout.postDelayed({
            if (service == null && bound) { Log.w(TAG, "bind timed out"); release(); listener.onUnavailable("MackDex did not respond") }
        }, BIND_TIMEOUT_MS)
    }

    fun close() {
        if (service != null) send(MSG_CLOSE, null)
        release()
    }

    private fun release() {
        timeout.removeCallbacksAndMessages(null)
        pendingOpen = null
        if (bound) { try { context.unbindService(connection) } catch (_: IllegalArgumentException) {} ; bound = false }
        service = null
    }

    private fun send(what: Int, data: Bundle?) {
        Log.i(TAG, "send what=$what")
        val m = Message.obtain(null, what).apply { replyTo = replies; if (data != null) this.data = data }
        try { service?.send(m) } catch (_: Exception) { listener.onUnavailable("MackDex service went away") ; release() }
    }

    private fun handleReply(m: Message) {
        // Only the real MackDex may answer: Messenger fills in the sender uid, so check it.
        Log.i(TAG, "reply what=${m.what} arg1=${m.arg1} uid=${m.sendingUid}")
        if (m.sendingUid != mackdexUid()) { Log.w(TAG, "ignored reply from uid ${m.sendingUid}, expected ${mackdexUid()}"); return }
        when (m.what) {
            MSG_OPENED -> {
                val d = m.data.apply { classLoader = ParcelFileDescriptor::class.java.classLoader }
                val pfd = BundleCompat.getParcelable(d, KEY_PFD, ParcelFileDescriptor::class.java)
                if (pfd == null) listener.onDenied(DENY_BAD_REQUEST)
                else listener.onOpened(pfd, d.getInt(KEY_WIDTH), d.getInt(KEY_HEIGHT))
            }
            MSG_DENIED -> { listener.onDenied(m.arg1); release() }
            MSG_ENDED -> { listener.onEnded(m.arg1); release() }
        }
    }

    private fun mackdexUid(): Int = try { context.packageManager.getPackageUid(MACKDEX_PACKAGE, 0) } catch (_: PackageManager.NameNotFoundException) { -1 }

    companion object {
        const val MACKDEX_PACKAGE = "io.github.mackdex"
        const val SERVICE_CLASS = "io.github.mackdex.workmode.FrameService"
        const val ACTION = "io.github.mackdex.action.SCREEN_FRAMES"
        const val PERMISSION = "io.github.mackdex.permission.SCREEN_FRAMES"

        const val MSG_OPEN = 1
        const val MSG_OPENED = 2
        const val MSG_DENIED = 3
        const val MSG_CLOSE = 4
        const val MSG_ENDED = 5

        const val DENY_CALLER = 1
        const val DENY_SWITCH_OFF = 2
        const val DENY_HELPER = 3
        const val DENY_BUSY = 4
        const val DENY_BAD_REQUEST = 5
        const val END_CLOSED = 1
        const val END_CAPTURE_FAILED = 2

        private const val TAG = "MackDexShare"
        private const val BIND_TIMEOUT_MS = 6000L
        private const val KEY_WIDTH = "width"
        private const val KEY_HEIGHT = "height"
        private const val KEY_BITRATE = "bitrate"
        private const val KEY_PFD = "pfd"

        fun isMackDexInstalled(context: Context): Boolean = try { context.packageManager.getPackageInfo(MACKDEX_PACKAGE, 0); true } catch (_: Exception) { false }

        /** True if MackDex is installed and signed with the same certificate as this app. */
        fun isMackDexTrusted(context: Context): Boolean = try {
            context.packageManager.checkSignatures(context.packageName, MACKDEX_PACKAGE) == PackageManager.SIGNATURE_MATCH
        } catch (_: Exception) { false }
    }
}
