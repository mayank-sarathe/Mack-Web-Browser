package io.github.mackweb.browser.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import io.github.mackweb.browser.engine.OrientationLock
import io.github.mackweb.browser.engine.OrientationLockState
import io.github.mackweb.browser.engine.OrientationModePolicy

/**
 * Connects [OrientationModePolicy] to Android: the top-right Portrait Mobile / Landscape Desktop switch, the lock it sets on the activity,
 * and the system Auto-rotate setting. With the lock at [OrientationLock.AUTO] the activity asks for UNSPECIFIED, so the system's own
 * Auto-rotate tile decides; the lock is dropped when that tile changes and on every cold start (it is never saved).
 */
class OrientationController(
    private val context: Context, private val layout: LayoutPrefs, private val defaults: PageDefaults, private val signals: UiSignals,
) {
    private val state = OrientationLockState()
    val lock: OrientationLock get() = state.lock

    private val activity: Activity? get() { var c: Context? = context; while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }; return null }

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) { clearLock(announce = false) }
    }

    /** Starts watching the system Auto-rotate setting and clears any stale lock. */
    fun start() {
        clearLock(announce = false)
        runCatching { context.contentResolver.registerContentObserver(Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION), false, observer) }
    }

    fun stop() { runCatching { context.contentResolver.unregisterContentObserver(observer) } }

    /** True when the system Auto-rotate tile is on. */
    fun autoRotateOn() = runCatching { Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1) == 1 }.getOrDefault(true)

    /** Tap on the switch: [mobileNow] is the chrome that is showing, the other one is applied. */
    fun switchMode(mobileNow: Boolean) {
        val plan = OrientationModePolicy.toggle(mobileNow)
        state.apply(plan)
        activity?.requestedOrientation = requested(plan.lock)
        defaults.setDesktopMode(plan.desktopSite)
        signals.applyLayout()
    }

    /** A full-screen video turned the screen: it is turned back when the video leaves. */
    private var turned = false

    /**
     * A video has taken the whole screen. A wide one turns it to landscape, as the video apps do, also with Auto-rotate off;
     * a tall one stays as it is.
     */
    fun videoShown(width: Int, height: Int) {
        if (width <= height) return
        turned = true
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    fun videoHidden() {
        if (!turned) return
        turned = false
        activity?.requestedOrientation = requested(lock)
    }

    /** Long press on the switch: hand orientation back to the system. */
    fun restoreAutomatic() { clearLock(announce = true) }

    private fun clearLock(announce: Boolean) {
        val changed = state.reset()
        if (activity?.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        if (announce) signals.toast(context.getString(R.string.auto_rotate_back))
        if (changed || announce) signals.applyLayout()
    }

    companion object {
        fun requested(lock: OrientationLock) = when (lock) {
            OrientationLock.AUTO -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            OrientationLock.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            OrientationLock.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }
}
