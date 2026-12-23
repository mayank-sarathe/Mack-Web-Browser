package io.github.mackdex.browser.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.InputDevice
import android.view.View

/** Which chrome the window gets. Decided from live geometry and input state, never from a fixed width. */
enum class ChromeMode { TOUCH, DESKTOP }

/** User override of [ChromeMode]. */
enum class ModeChoice(val label: String) {
    AUTO("Automatic"), TOUCH("Touch (portrait style)"), DESKTOP("Desktop");
    val engine get() = when (this) { AUTO -> io.github.mackdex.browser.engine.InterfaceChoice.AUTO; TOUCH -> io.github.mackdex.browser.engine.InterfaceChoice.TOUCH; DESKTOP -> io.github.mackdex.browser.engine.InterfaceChoice.DESKTOP }
}

/** The four MackDex desktop layouts (`bar_dock`, `centered`, `classic`, `shelf`). */
enum class LayoutStyle(val label: String, val key: String) {
    AUTO("Automatic", ""), MACOS("macOS (bar_dock)", "bar_dock"), WIN11("Windows 11 (centered)", "centered"),
    WIN10("Windows 10 (classic)", "classic"), CHROMEOS("ChromeOS (shelf)", "shelf");

    companion object {
        fun parse(v: String?) = entries.firstOrNull { it.name == v || (it.key.isNotEmpty() && it.key == v) } ?: AUTO
    }
}

/** One reading of the window and the input devices. */
data class LayoutState(
    val widthDp: Float,
    val heightDp: Float,
    val isPortrait: Boolean,
    val multiWindow: Boolean,
    val hasPointer: Boolean,
    val hasKeyboard: Boolean,
    val fromMackDex: Boolean,
    val externalDisplay: Boolean,
    val choice: ModeChoice,
    /** Orientation the top-right switch asked for; [OrientationLock.AUTO] when the system decides. */
    val lock: io.github.mackdex.browser.engine.OrientationLock = io.github.mackdex.browser.engine.OrientationLock.AUTO,
) {
    val aspect: Float get() = if (heightDp <= 0f) 1f else widthDp / heightDp

    /** Automatic is MackDex-launch then Desktop, otherwise orientation based (see [io.github.mackdex.browser.engine.OrientationModePolicy]); Touch and Desktop are explicit overrides. */
    val mode: ChromeMode
        get() = if (io.github.mackdex.browser.engine.OrientationModePolicy.mobileChrome(choice.engine, widthDp, heightDp, lock, fromMackDex)) ChromeMode.TOUCH else ChromeMode.DESKTOP

    /** Two pages side by side: only in desktop chrome, wider than tall, and each pane keeps at least 3/4 of the window height in width. */
    val canSplit: Boolean get() = mode == ChromeMode.DESKTOP && aspect >= 1.2f && widthDp / 2f >= heightDp * 0.75f
}

object LayoutResolver {
    fun resolve(v: View, fromMackDex: Boolean, choice: ModeChoice, lock: io.github.mackdex.browser.engine.OrientationLock = io.github.mackdex.browser.engine.OrientationLock.AUTO): LayoutState {
        val d = v.resources.displayMetrics.density
        val w = v.width / d
        val h = v.height / d
        val act = activityOf(v.context)
        var pointer = false
        for (id in InputDevice.getDeviceIds()) {
            val dev = InputDevice.getDevice(id) ?: continue
            if (dev.isVirtual) continue
            val s = dev.sources
            if ((s and InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE || (s and InputDevice.SOURCE_TOUCHPAD) == InputDevice.SOURCE_TOUCHPAD) pointer = true
        }
        val cfg = v.resources.configuration
        val keyboard = cfg.keyboard != Configuration.KEYBOARD_NOKEYS || cfg.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO
        return LayoutState(
            widthDp = w, heightDp = h, isPortrait = h > w,
            multiWindow = act?.isInMultiWindowMode == true,
            hasPointer = pointer, hasKeyboard = keyboard,
            fromMackDex = fromMackDex,
            externalDisplay = (v.display?.displayId ?: 0) != 0,
            choice = choice, lock = lock,
        )
    }

    private fun activityOf(c: Context): Activity? {
        var x: Context? = c
        while (x is ContextWrapper) { if (x is Activity) return x; x = x.baseContext }
        return null
    }
}

