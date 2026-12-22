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
enum class ModeChoice(val label: String) { AUTO("Automatic"), TOUCH("Touch (portrait style)"), DESKTOP("Desktop") }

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
) {
    val aspect: Float get() = if (heightDp <= 0f) 1f else widthDp / heightDp

    val mode: ChromeMode
        get() = when (choice) {
            ModeChoice.TOUCH -> ChromeMode.TOUCH
            ModeChoice.DESKTOP -> ChromeMode.DESKTOP
            // Touch chrome only for a portrait window with nothing that says "desktop".
            ModeChoice.AUTO -> if (!isPortrait || hasPointer || hasKeyboard || fromMackDex || externalDisplay) ChromeMode.DESKTOP else ChromeMode.TOUCH
        }

    /** Two pages side by side: only in desktop chrome, wider than tall, and each pane keeps at least 3/4 of the window height in width. */
    val canSplit: Boolean get() = mode == ChromeMode.DESKTOP && aspect >= 1.2f && widthDp / 2f >= heightDp * 0.75f
}

object LayoutResolver {
    fun resolve(v: View, fromMackDex: Boolean, choice: ModeChoice): LayoutState {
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
            choice = choice,
        )
    }

    private fun activityOf(c: Context): Activity? {
        var x: Context? = c
        while (x is ContextWrapper) { if (x is Activity) return x; x = x.baseContext }
        return null
    }
}

/** Colours and shapes for one MackDex layout. Built in code, so there is one set of views for all four. */
class ChromeStyle(
    val stripBg: Int, val privateStripBg: Int, val toolbarBg: Int, val accent: Int,
    private val tabRadiusDp: Float, private val tabInset: Boolean, private val tabUnderline: Boolean, private val tabDivider: Boolean,
    private val omniRadiusDp: Float, private val omniFill: Int, private val omniStrokeDp: Float, private val omniStroke: Int,
    val tabGapDp: Int,
) {
    private fun px(v: View, dp: Float) = dp * v.resources.displayMetrics.density

    fun omnibox(v: View): Drawable = GradientDrawable().apply {
        cornerRadius = px(v, omniRadiusDp); setColor(omniFill)
        if (omniStrokeDp > 0f) setStroke(px(v, omniStrokeDp).toInt().coerceAtLeast(1), omniStroke)
    }

    fun tab(v: View, selected: Boolean): Drawable {
        val r = px(v, tabRadiusDp)
        val pill = tabInset // macOS: all corners rounded and inset; others: only top corners
        val radii = if (pill) FloatArray(8) { r } else floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        val base = GradientDrawable().apply {
            cornerRadii = radii
            setColor(if (selected) Color.WHITE else Color.TRANSPARENT)
            if (selected && pill) setStroke(px(v, 1f).toInt().coerceAtLeast(1), omniStroke)
            if (!selected && tabDivider) setColor(Color.TRANSPARENT)
        }
        val layers = ArrayList<Drawable>().apply { add(base) }
        if (selected && tabUnderline) {
            val bar = GradientDrawable().apply { setColor(accent) }
            layers += bar
        }
        if (!selected && tabDivider) layers += GradientDrawable().apply { setColor(omniStroke) }
        val ld = LayerDrawable(layers.toTypedArray())
        val line = px(v, if (tabUnderline && selected) 2f else 1f).toInt().coerceAtLeast(1)
        if (layers.size > 1) {
            ld.setLayerGravity(1, if (tabUnderline && selected) android.view.Gravity.BOTTOM else android.view.Gravity.END)
            if (tabUnderline && selected) ld.setLayerHeight(1, line) else { ld.setLayerWidth(1, line); ld.setLayerInset(1, 0, px(v, 8f).toInt(), 0, px(v, 8f).toInt()) }
        }
        return ld
    }

    companion object {
        fun of(style: LayoutStyle): ChromeStyle = when (style) {
            LayoutStyle.MACOS -> ChromeStyle(
                stripBg = Color.parseColor("#FFE9E9EE"), privateStripBg = Color.parseColor("#FF2B2F3E"), toolbarBg = Color.parseColor("#FFF6F6F9"), accent = Color.parseColor("#FFE5484D"),
                tabRadiusDp = 14f, tabInset = true, tabUnderline = false, tabDivider = false,
                omniRadiusDp = 18f, omniFill = Color.parseColor("#FFEDEDF2"), omniStrokeDp = 1f, omniStroke = Color.parseColor("#FFD0D0DA"), tabGapDp = 4,
            )
            LayoutStyle.WIN10 -> ChromeStyle(
                stripBg = Color.parseColor("#FFDADADA"), privateStripBg = Color.parseColor("#FF2B2F3E"), toolbarBg = Color.WHITE, accent = Color.parseColor("#FF0078D7"),
                tabRadiusDp = 0f, tabInset = false, tabUnderline = false, tabDivider = true,
                omniRadiusDp = 0f, omniFill = Color.WHITE, omniStrokeDp = 1f, omniStroke = Color.parseColor("#FF8A8A8A"), tabGapDp = 0,
            )
            LayoutStyle.CHROMEOS -> ChromeStyle(
                stripBg = Color.parseColor("#FFDEE1E6"), privateStripBg = Color.parseColor("#FF2B2F3E"), toolbarBg = Color.WHITE, accent = Color.parseColor("#FF1A73E8"),
                tabRadiusDp = 10f, tabInset = false, tabUnderline = false, tabDivider = false,
                omniRadiusDp = 20f, omniFill = Color.parseColor("#FFF1F3F4"), omniStrokeDp = 0f, omniStroke = 0, tabGapDp = 2,
            )
            else -> ChromeStyle( // WIN11 (also the Automatic default)
                stripBg = Color.parseColor("#FFE4E7EF"), privateStripBg = Color.parseColor("#FF2B2F3E"), toolbarBg = Color.WHITE, accent = Color.parseColor("#FF0F6CBD"),
                tabRadiusDp = 8f, tabInset = false, tabUnderline = true, tabDivider = false,
                omniRadiusDp = 8f, omniFill = Color.parseColor("#FFF3F4F8"), omniStrokeDp = 1f, omniStroke = Color.parseColor("#FFD7DAE3"), tabGapDp = 3,
            )
        }
    }
}
