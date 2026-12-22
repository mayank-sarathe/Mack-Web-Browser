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
    val stripBg: Int, val privateStripBg: Int, val toolbarBg: Int, val toolbarBg2: Int, val accent: Int, val hairline: Int,
    private val tabRadiusDp: Float, private val tabInset: Boolean, private val tabUnderline: Boolean, private val tabDivider: Boolean,
    private val omniRadiusDp: Float, private val omniFill: Int, private val omniStrokeDp: Float, private val omniStroke: Int,
    val tabGapDp: Int, val elevationDp: Float, val kind: LayoutStyle = LayoutStyle.WIN11,
) {
    /** Corner radius shared by cards, popovers and rows: square on Windows 10, rounder on macOS and ChromeOS. */
    val cardRadiusDp: Float get() = if (omniRadiusDp == 0f) 0f else (omniRadiusDp * 0.7f).coerceIn(8f, 16f)

    private fun px(v: View, dp: Float) = dp * v.resources.displayMetrics.density
    private fun hair(v: View) = px(v, 1f).toInt().coerceAtLeast(1)

    /** The omnibox surface with an accent progress line along its bottom edge (level 0..10000) and an optional focus ring. */
    class OmniBackground(val drawable: Drawable, private val clip: android.graphics.drawable.ClipDrawable?) {
        fun setProgress(percent: Int) { clip?.level = if (percent in 1..99) percent * 100 else 0 }
    }

    fun omniBackground(v: View, focused: Boolean): OmniBackground {
        val r = px(v, omniRadiusDp)
        val base = GradientDrawable().apply {
            cornerRadius = r; setColor(if (focused) Color.WHITE else omniFill)
            if (focused) setStroke(px(v, 2f).toInt(), accent) else setStroke(hair(v), if (omniStrokeDp > 0f) omniStroke else hairline)
        }
        val bar = GradientDrawable().apply { setColor(accent); cornerRadius = px(v, 1f) }
        val clip = android.graphics.drawable.ClipDrawable(bar, android.view.Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL)
        val ld = LayerDrawable(arrayOf(base, clip))
        ld.setLayerGravity(1, android.view.Gravity.BOTTOM)
        ld.setLayerHeight(1, px(v, 2f).toInt())
        val inset = (r * 0.7f).toInt()
        ld.setLayerInset(1, inset, 0, inset, px(v, 1f).toInt())
        return OmniBackground(ld, clip)
    }

    /** Plain rounded surface (chips, buttons) in this style's omnibox shape. */
    fun omnibox(v: View): Drawable = GradientDrawable().apply {
        cornerRadius = px(v, omniRadiusDp); setColor(omniFill)
        setStroke(hair(v), if (omniStrokeDp > 0f) omniStroke else hairline)
    }

    /** Toolbar fill with a hairline on the edge that faces the page. */
    fun toolbar(v: View, hairlineOnTop: Boolean): Drawable {
        val fill = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(toolbarBg, toolbarBg2))
        val line = GradientDrawable().apply { setColor(hairline) }
        val ld = LayerDrawable(arrayOf(fill, line))
        ld.setLayerGravity(1, if (hairlineOnTop) android.view.Gravity.TOP else android.view.Gravity.BOTTOM)
        ld.setLayerHeight(1, hair(v))
        return ld
    }

    fun tab(v: View, selected: Boolean): Drawable {
        val r = px(v, tabRadiusDp)
        val pill = tabInset // macOS: all corners rounded and inset; others: only top corners
        val radii = if (pill) FloatArray(8) { r } else floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        val base = GradientDrawable().apply {
            cornerRadii = radii
            setColor(if (selected) Color.WHITE else Color.TRANSPARENT)
            if (selected && pill) setStroke(hair(v), omniStroke)
        }
        val layers = ArrayList<Drawable>().apply { add(base) }
        if (selected && tabUnderline) layers += GradientDrawable().apply { setColor(accent) }
        if (!selected && tabDivider) layers += GradientDrawable().apply { setColor(hairline) }
        val ld = LayerDrawable(layers.toTypedArray())
        if (layers.size > 1) {
            if (tabUnderline && selected) { ld.setLayerGravity(1, android.view.Gravity.BOTTOM); ld.setLayerHeight(1, px(v, 2f).toInt().coerceAtLeast(2)); ld.setLayerInset(1, px(v, 6f).toInt(), 0, px(v, 6f).toInt(), 0) }
            else { ld.setLayerGravity(1, android.view.Gravity.END); ld.setLayerWidth(1, hair(v)); ld.setLayerInset(1, 0, px(v, 8f).toInt(), 0, px(v, 8f).toInt()) }
        }
        return ld
    }

    companion object {
        private fun c(h: String) = Color.parseColor(h)
        fun of(style: LayoutStyle): ChromeStyle = when (style) {
            // Safari/Arc: soft surfaces, continuous pills, hairlines, refined red accent.
            LayoutStyle.MACOS -> ChromeStyle(
                stripBg = c("#FFE7E7EC"), privateStripBg = c("#FF2B2F3E"), toolbarBg = c("#FFF8F8FB"), toolbarBg2 = c("#FFF1F1F6"), accent = c("#FFE5484D"), hairline = c("#FFD9D9E1"),
                tabRadiusDp = 15f, tabInset = true, tabUnderline = false, tabDivider = false,
                omniRadiusDp = 19f, omniFill = c("#FFEAEAF0"), omniStrokeDp = 0f, omniStroke = c("#FFD2D2DC"), tabGapDp = 5, elevationDp = 1f, kind = LayoutStyle.MACOS,
            )
            // Windows 10: flat, high contrast, square, 1 px structural dividers.
            LayoutStyle.WIN10 -> ChromeStyle(
                stripBg = c("#FFD7D7D7"), privateStripBg = c("#FF2B2F3E"), toolbarBg = Color.WHITE, toolbarBg2 = Color.WHITE, accent = c("#FF0078D7"), hairline = c("#FFA6A6A6"),
                tabRadiusDp = 0f, tabInset = false, tabUnderline = false, tabDivider = true,
                omniRadiusDp = 0f, omniFill = Color.WHITE, omniStrokeDp = 1f, omniStroke = c("#FF7A7A7A"), tabGapDp = 0, elevationDp = 0f, kind = LayoutStyle.WIN10,
            )
            // Chrome / Material tonal containers.
            LayoutStyle.CHROMEOS -> ChromeStyle(
                stripBg = c("#FFDDE1E8"), privateStripBg = c("#FF2B2F3E"), toolbarBg = c("#FFFAFBFD"), toolbarBg2 = c("#FFF6F8FB"), accent = c("#FF1A73E8"), hairline = c("#FFDADEE6"),
                tabRadiusDp = 11f, tabInset = false, tabUnderline = false, tabDivider = false,
                omniRadiusDp = 22f, omniFill = c("#FFEEF1F6"), omniStrokeDp = 0f, omniStroke = 0, tabGapDp = 2, elevationDp = 1f, kind = LayoutStyle.CHROMEOS,
            )
            // Edge / Windows 11: tonal Mica-like layers, medium corners, blue accent, underline on the active tab.
            else -> ChromeStyle(
                stripBg = c("#FFE3E8F2"), privateStripBg = c("#FF2B2F3E"), toolbarBg = c("#FFF8FAFE"), toolbarBg2 = c("#FFF3F6FC"), accent = c("#FF0F6CBD"), hairline = c("#FFD9DFEB"),
                tabRadiusDp = 9f, tabInset = false, tabUnderline = true, tabDivider = false,
                omniRadiusDp = 9f, omniFill = c("#FFFFFFFF"), omniStrokeDp = 1f, omniStroke = c("#FFCFD6E4"), tabGapDp = 3, elevationDp = 1f,
            )
        }
    }
}
