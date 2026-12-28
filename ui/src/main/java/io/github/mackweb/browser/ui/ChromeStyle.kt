package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.Contrast
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.View

/** How a tab is drawn. This is what makes the four layouts recognisable at a glance. */
enum class TabShape {
    /** macOS: a floating, fully rounded capsule inset from the strip. */
    CAPSULE,
    /** Windows 11: rounded top corners, merged into the toolbar, 2 dp accent bar along the bottom. */
    ATTACHED,
    /** Windows 10: square, flat, 1 dp accent stripe on top, 1 dp dividers between tabs. */
    STRIPE,
    /** ChromeOS: Material tonal tab with curved shoulders that flow into the toolbar. */
    SHOULDER,
}

/**
 * Colours and shapes for one MackDex layout in one theme. Every colour in the chrome comes from here (directly or through [Kit]),
 * so Light, Dark and System are one switch and no view needs a hex literal.
 */
class ChromeStyle(
    val kind: LayoutStyle,
    val dark: Boolean,
    val stripBg: Int, val privateStripBg: Int, val toolbarBg: Int, val toolbarBg2: Int,
    val canvas: Int, val card: Int, val popover: Int, val pill: Int,
    val ink: Int, mute: Int, faint: Int,
    accent: Int, val hairline: Int,
    val tabSelected: Int, val omniFill: Int, val omniFocusFill: Int, val omniStroke: Int,
    val tabShape: TabShape, val tabRadiusDp: Float, val tabHeightDp: Int, val tabBottomGapDp: Int, val tabGapDp: Int,
    val omniRadiusDp: Float, val omniStrokeDp: Float,
    val toolbarLine: Boolean, val elevationDp: Float,
    /** Cards, rows and popovers. */
    val cardRadiusDp: Int, val popRadiusDp: Int,
) {
    /** Every surface small text is written on. */
    private val surfaces = listOf(canvas, card, popover, pill, toolbarBg, toolbarBg2, stripBg, omniFill, omniFocusFill, tabSelected)
    /** The secondary and hint colours of the palette, moved only as far as WCAG AA needs on those surfaces; [mute] stays the stronger. */
    val mute: Int = Contrast.readable(mute, surfaces, 5.0)
    val faint: Int = Contrast.readable(faint, surfaces)
    /** The accent is also text (links, the picked segment) on cards and popovers, and a fill under [onAccent]. */
    val accent: Int = Contrast.readable(accent, listOf(canvas, card, popover))

    /** Text colours for a tab label; derived so they stay readable on every strip colour. */
    val tabText: Int get() = ink
    val tabTextDim: Int get() = mute
    val privateTabText: Int = Color.parseColor("#FFC8CCDA")
    /** Text and icons drawn on the accent colour: white where it reads, near-black on a pale accent. */
    val onAccent: Int get() = Contrast.on(accent)
    /** What the page area shows before a page paints: white in Light, the canvas in Dark. */
    val pageBg: Int get() = if (dark) Color.parseColor("#FF101216") else Color.WHITE

    private fun px(v: View, dp: Float) = dp * v.resources.displayMetrics.density
    private fun hair(v: View) = px(v, 1f).toInt().coerceAtLeast(1)

    /** The omnibox surface with an accent progress line along its bottom edge (level 0..10000) and an optional focus ring. */
    class OmniBackground(val drawable: Drawable, private val clip: android.graphics.drawable.ClipDrawable?) {
        fun setProgress(percent: Int) { clip?.level = if (percent in 1..99) percent * 100 else 0 }
    }

    fun omniBackground(v: View, focused: Boolean, radiusDp: Float? = null): OmniBackground {
        val r = px(v, radiusDp ?: omniRadiusDp)
        val base = GradientDrawable().apply {
            cornerRadius = r; setColor(if (focused) omniFocusFill else omniFill)
            if (focused) setStroke(px(v, 2f).toInt(), accent) else setStroke(hair(v), if (omniStrokeDp > 0f) omniStroke else hairline)
        }
        val bar = GradientDrawable().apply { setColor(accent); cornerRadius = px(v, 1f) }
        val clip = android.graphics.drawable.ClipDrawable(bar, Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL)
        val ld = LayerDrawable(arrayOf(base, clip))
        ld.setLayerGravity(1, Gravity.BOTTOM)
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

    /** Toolbar fill with a hairline on the edge that faces the page. ChromeOS has none: the tone change is the edge. */
    fun toolbar(v: View, hairlineOnTop: Boolean): Drawable {
        val fill = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(toolbarBg, toolbarBg2))
        if (!toolbarLine) return fill
        val line = GradientDrawable().apply { setColor(hairline) }
        val ld = LayerDrawable(arrayOf(fill, line))
        ld.setLayerGravity(1, if (hairlineOnTop) Gravity.TOP else Gravity.BOTTOM)
        ld.setLayerHeight(1, if (kind == LayoutStyle.WIN10) px(v, 1f).toInt().coerceAtLeast(2) else hair(v))
        return ld
    }

    /** The tab strip behind the tabs: Windows 10 gets a bold 1 dp line under it, the others a tonal step. */
    fun strip(v: View, priv: Boolean): Drawable {
        val fill = GradientDrawable().apply { setColor(if (priv) privateStripBg else stripBg) }
        if (kind != LayoutStyle.WIN10 && kind != LayoutStyle.MACOS) return fill
        val line = GradientDrawable().apply { setColor(hairline) }
        val ld = LayerDrawable(arrayOf(fill, line))
        ld.setLayerGravity(1, Gravity.BOTTOM); ld.setLayerHeight(1, hair(v))
        return ld
    }

    fun tab(v: View, selected: Boolean): Drawable {
        val r = px(v, tabRadiusDp)
        val one = hair(v)
        return when (tabShape) {
            TabShape.CAPSULE -> GradientDrawable().apply {
                cornerRadius = r; setColor(if (selected) tabSelected else Color.TRANSPARENT)
                if (selected) setStroke(one, hairline)
            }
            TabShape.ATTACHED -> {
                val body = GradientDrawable().apply {
                    cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                    setColor(if (selected) tabSelected else Color.TRANSPARENT)
                    if (selected) setStroke(one, hairline)
                }
                if (!selected) return body
                val bar = GradientDrawable().apply { setColor(accent); cornerRadius = px(v, 1f) }
                LayerDrawable(arrayOf(body, bar)).also {
                    it.setLayerGravity(1, Gravity.BOTTOM); it.setLayerHeight(1, px(v, 2f).toInt().coerceAtLeast(2)); it.setLayerInset(1, px(v, 8f).toInt(), 0, px(v, 8f).toInt(), 0)
                }
            }
            TabShape.STRIPE -> {
                val body = GradientDrawable().apply { setColor(if (selected) tabSelected else Color.TRANSPARENT) }
                val layers = ArrayList<Drawable>().apply { add(body) }
                if (selected) layers += GradientDrawable().apply { setColor(accent) } // the dividers between inactive tabs are drawn by TabStripView
                val ld = LayerDrawable(layers.toTypedArray())
                if (selected) { ld.setLayerGravity(1, Gravity.TOP); ld.setLayerHeight(1, px(v, 2f).toInt().coerceAtLeast(2)) }
                ld
            }
            TabShape.SHOULDER -> if (selected) ShoulderDrawable(tabSelected, px(v, tabRadiusDp), px(v, 8f)) else GradientDrawable().apply { setColor(Color.TRANSPARENT) }
        }
    }

    // ---- the side tab panel: its own row shape per look, never the horizontal tab's (no shoulders, no bottom bar, no overlap) ----

    /** Space between two side rows. Never negative: [tabGapDp] is -10 in ChromeOS so the strip's shoulders overlap, which made rows collide. */
    val sideGapDp: Int get() = if (kind == LayoutStyle.WIN10) 0 else 2
    /** macOS 10, Windows 11 6, Windows 10 square, ChromeOS a full pill. */
    val sideRowRadiusDp: Float get() = when (kind) { LayoutStyle.MACOS -> 10f; LayoutStyle.WIN11 -> 6f; LayoutStyle.WIN10 -> 0f; else -> 24f }
    /** The panel's fill: the strip tone, so the panel reads as chrome and the page stands clear of it. */
    val sidePanelBg: Int get() = stripBg
    /** ChromeOS has no line between panel and page: the tone change is the edge. */
    val sidePanelLine: Boolean get() = kind != LayoutStyle.CHROMEOS
    /** The selected side row carries a 3 dp accent bar on its start edge (Windows 11 and 10): a group's colour bar steps aside for it. */
    val sideAccentBar: Boolean get() = kind == LayoutStyle.WIN11 || kind == LayoutStyle.WIN10
    private val sideSelectedFill: Int get() = if (kind == LayoutStyle.CHROMEOS) androidx.core.graphics.ColorUtils.blendARGB(stripBg, accent, if (dark) .30f else .20f) else tabSelected
    private val sideHoverFill: Int get() = (ink and 0x00FFFFFF) or (if (dark) 0x14000000 else 0x0F000000)

    /**
     * One row of the side tab panel, with its hover, keyboard-focus (2 dp accent ring) and pressed states.
     * macOS: rounded fill with a hairline. Windows 11: fill plus a 3 dp accent bar on the start edge (its bottom bar turned on its side).
     * Windows 10: square, a 1 dp line under every row, accent stripe down the start edge. ChromeOS: a tonal pill, no outline.
     */
    fun sideTab(v: View, selected: Boolean): Drawable = sideSurface(v, if (selected) sideSelectedFill else Color.TRANSPARENT, sideRowRadiusDp,
        outline = selected && kind == LayoutStyle.MACOS, accentBar = selected && sideAccentBar, underline = kind == LayoutStyle.WIN10)

    /** A pinned tab's tile in the panel's grid: a tonal square, ringed in the accent when it is the tab in use. */
    fun sideTile(v: View, selected: Boolean): Drawable = sideSurface(v, if (selected) sideSelectedFill else pill, minOf(sideRowRadiusDp, 12f), ring = selected)

    /** A quiet control in the panel (New tab, the footer buttons, a group header): nothing until hovered, focused or pressed. */
    fun sideControl(v: View, radiusDp: Float = sideRowRadiusDp): Drawable = sideSurface(v, Color.TRANSPARENT, radiusDp)

    private fun sideSurface(v: View, fill: Int, radiusDp: Float, outline: Boolean = false, accentBar: Boolean = false, underline: Boolean = false, ring: Boolean = false): Drawable {
        val r = px(v, radiusDp)
        fun body(hover: Boolean, focus: Boolean): Drawable {
            val base = GradientDrawable().apply {
                cornerRadius = r
                setColor(if (hover && fill == Color.TRANSPARENT) sideHoverFill else if (hover) androidx.core.graphics.ColorUtils.compositeColors(sideHoverFill, fill) else fill)
                if (focus || ring) setStroke(px(v, 2f).toInt().coerceAtLeast(2), accent) else if (outline) setStroke(hair(v), hairline)
            }
            if (!accentBar && !underline) return base
            val layers = arrayListOf<Drawable>(base)
            if (underline) layers += GradientDrawable().apply { setColor(hairline) }
            if (accentBar) layers += GradientDrawable().apply { setColor(accent); cornerRadius = px(v, if (kind == LayoutStyle.WIN10) 0f else 2f) }
            return LayerDrawable(layers.toTypedArray()).also { ld ->
                var i = 1
                if (underline) { ld.setLayerGravity(i, Gravity.BOTTOM); ld.setLayerHeight(i, hair(v)); i++ }
                if (accentBar) { ld.setLayerGravity(i, Gravity.START); ld.setLayerWidth(i, px(v, 3f).toInt().coerceAtLeast(2)); if (kind != LayoutStyle.WIN10) ld.setLayerInset(i, 0, px(v, 8f).toInt(), 0, px(v, 8f).toInt()) }
            }
        }
        val states = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), body(hover = false, focus = true))
            addState(intArrayOf(android.R.attr.state_hovered), body(hover = true, focus = false))
            addState(intArrayOf(), body(hover = false, focus = false))
        }
        val mask = GradientDrawable().apply { cornerRadius = r; setColor(Color.WHITE) }
        return android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf((ink and 0x00FFFFFF) or 0x1F000000), states, mask)
    }

    /** Extra start padding a tab needs so its content clears the curved shoulders. */
    /**
     * This style in a chosen colour theme: the accent is replaced and the surfaces take a soft wash of the palette's tint, in Light and in
     * Dark alike. The shapes of the layout (tab shape, radii, elevation) stay exactly as they are. The default palette returns this style.
     */
    fun tinted(p: io.github.mackweb.browser.engine.Palette): ChromeStyle {
        val a = p.accent(dark); if (a == 0) return this
        val t = p.tint(dark)
        fun mix(base: Int, amount: Float) = androidx.core.graphics.ColorUtils.blendARGB(base, t, amount)
        val s = if (dark) 1.3f else 1f
        return ChromeStyle(kind, dark,
            stripBg = mix(stripBg, .20f * s), privateStripBg = privateStripBg, toolbarBg = mix(toolbarBg, .10f * s), toolbarBg2 = mix(toolbarBg2, .10f * s),
            canvas = mix(canvas, .08f * s), card = mix(card, .03f * s), popover = mix(popover, .05f * s), pill = mix(pill, .14f * s),
            ink = ink, mute = mute, faint = faint, accent = a, hairline = mix(hairline, .12f * s),
            tabSelected = mix(tabSelected, .10f * s), omniFill = mix(omniFill, .08f * s), omniFocusFill = omniFocusFill, omniStroke = if (omniStroke == 0) 0 else mix(omniStroke, .15f * s),
            tabShape = tabShape, tabRadiusDp = tabRadiusDp, tabHeightDp = tabHeightDp, tabBottomGapDp = tabBottomGapDp, tabGapDp = tabGapDp,
            omniRadiusDp = omniRadiusDp, omniStrokeDp = omniStrokeDp, toolbarLine = toolbarLine, elevationDp = elevationDp, cardRadiusDp = cardRadiusDp, popRadiusDp = popRadiusDp)
    }

    fun tabContentInsetDp(): Int = if (tabShape == TabShape.SHOULDER) 8 else 0

    companion object {
        private fun c(h: String) = Color.parseColor(h)

        private const val INK_L = "#FF1F2430"; private const val MUTE_L = "#FF667085"; private const val FAINT_L = "#FF98A0B3"
        private const val INK_D = "#FFEDEFF5"; private const val MUTE_D = "#FFA3AAB9"; private const val FAINT_D = "#FF7C8497"

        fun of(style: LayoutStyle, dark: Boolean = false): ChromeStyle {
            val ink = c(if (dark) INK_D else INK_L); val mute = c(if (dark) MUTE_D else MUTE_L); val faint = c(if (dark) FAINT_D else FAINT_L)
            val priv = c(if (dark) "#FF0B0C10" else "#FF2B2F3E")
            return when (style) {
                // macOS (bar_dock): neutral tonal depth, floating capsule tabs, 1 dp hairlines, a restrained coral accent.
                LayoutStyle.MACOS -> ChromeStyle(
                    LayoutStyle.MACOS, dark,
                    stripBg = c(if (dark) "#FF161619" else "#FFE3E3E8"), privateStripBg = priv,
                    toolbarBg = c(if (dark) "#FF232327" else "#FFF7F7F9"), toolbarBg2 = c(if (dark) "#FF202024" else "#FFF1F1F5"),
                    canvas = c(if (dark) "#FF121214" else "#FFF4F4F7"), card = c(if (dark) "#FF1E1E22" else "#FFFFFFFF"),
                    popover = c(if (dark) "#FF28282D" else "#FFFFFFFF"), pill = c(if (dark) "#FF2E2E34" else "#FFEAEAF0"),
                    ink = ink, mute = mute, faint = faint,
                    accent = c(if (dark) "#FFFF6B6B" else "#FFE5484D"), hairline = c(if (dark) "#FF3A3A41" else "#FFD6D6DE"),
                    tabSelected = c(if (dark) "#FF36363C" else "#FFFFFFFF"), omniFill = c(if (dark) "#FF2D2D33" else "#FFE9E9EF"),
                    omniFocusFill = c(if (dark) "#FF19191C" else "#FFFFFFFF"), omniStroke = c(if (dark) "#FF3A3A41" else "#FFD2D2DC"),
                    tabShape = TabShape.CAPSULE, tabRadiusDp = 15f, tabHeightDp = 30, tabBottomGapDp = 5, tabGapDp = 6,
                    omniRadiusDp = 20f, omniStrokeDp = 0f, toolbarLine = true, elevationDp = 0f, cardRadiusDp = 14, popRadiusDp = 18)
                // Windows 11 (centered): Fluent / Edge. Tabs are attached to the toolbar, 2 dp cobalt bar, bordered cards.
                LayoutStyle.WIN11 -> ChromeStyle(
                    LayoutStyle.WIN11, dark,
                    stripBg = c(if (dark) "#FF11151B" else "#FFDDE4F0"), privateStripBg = priv,
                    toolbarBg = c(if (dark) "#FF1F242E" else "#FFF9FAFD"), toolbarBg2 = c(if (dark) "#FF1F242E" else "#FFF9FAFD"),
                    canvas = c(if (dark) "#FF12151B" else "#FFF3F5FA"), card = c(if (dark) "#FF1A1F28" else "#FFFFFFFF"),
                    popover = c(if (dark) "#FF272D39" else "#FFFBFCFE"), pill = c(if (dark) "#FF2B3240" else "#FFEDF0F6"),
                    ink = ink, mute = mute, faint = faint,
                    accent = c(if (dark) "#FF5B8CFF" else "#FF0047AB"), hairline = c(if (dark) "#FF343C4C" else "#FFD3DAE8"),
                    tabSelected = c(if (dark) "#FF1F242E" else "#FFF9FAFD"), omniFill = c(if (dark) "#FF171B23" else "#FFFFFFFF"),
                    omniFocusFill = c(if (dark) "#FF12161D" else "#FFFFFFFF"), omniStroke = c(if (dark) "#FF3B4457" else "#FFC9D1E2"),
                    tabShape = TabShape.ATTACHED, tabRadiusDp = 9f, tabHeightDp = 34, tabBottomGapDp = 0, tabGapDp = 2,
                    omniRadiusDp = 8f, omniStrokeDp = 1f, toolbarLine = true, elevationDp = 1f, cardRadiusDp = 10, popRadiusDp = 12)
                // Windows 10 (classic): flat, square, high contrast, structural 1 dp lines, 1 dp accent stripe on the active tab.
                LayoutStyle.WIN10 -> ChromeStyle(
                    LayoutStyle.WIN10, dark,
                    stripBg = c(if (dark) "#FF1A1A1A" else "#FFCBCBCB"), privateStripBg = priv,
                    toolbarBg = c(if (dark) "#FF2B2B2B" else "#FFFFFFFF"), toolbarBg2 = c(if (dark) "#FF2B2B2B" else "#FFFFFFFF"),
                    canvas = c(if (dark) "#FF202020" else "#FFF0F0F0"), card = c(if (dark) "#FF2B2B2B" else "#FFFFFFFF"),
                    popover = c(if (dark) "#FF2B2B2B" else "#FFFFFFFF"), pill = c(if (dark) "#FF3A3A3A" else "#FFE3E3E3"),
                    ink = if (dark) c("#FFFFFFFF") else c("#FF111111"), mute = if (dark) c("#FFC8C8C8") else c("#FF4D4D4D"), faint = if (dark) c("#FF9A9A9A") else c("#FF767676"),
                    accent = c(if (dark) "#FF3AA0FF" else "#FF0078D7"), hairline = c(if (dark) "#FF6A6A6A" else "#FF8C8C8C"),
                    tabSelected = c(if (dark) "#FF2B2B2B" else "#FFFFFFFF"), omniFill = c(if (dark) "#FF1F1F1F" else "#FFFFFFFF"),
                    omniFocusFill = c(if (dark) "#FF1F1F1F" else "#FFFFFFFF"), omniStroke = c(if (dark) "#FF8A8A8A" else "#FF6E6E6E"),
                    tabShape = TabShape.STRIPE, tabRadiusDp = 0f, tabHeightDp = 34, tabBottomGapDp = 0, tabGapDp = 0,
                    omniRadiusDp = 0f, omniStrokeDp = 1f, toolbarLine = true, elevationDp = 0f, cardRadiusDp = 2, popRadiusDp = 0)
                // ChromeOS (shelf): Material 3 tonal layers, full pill omnibox, tabs with curved shoulders into a tinted bar.
                else -> ChromeStyle(
                    LayoutStyle.CHROMEOS, dark,
                    stripBg = c(if (dark) "#FF1A2027" else "#FFD6E0EE"), privateStripBg = priv,
                    toolbarBg = c(if (dark) "#FF272E39" else "#FFF4F8FE"), toolbarBg2 = c(if (dark) "#FF272E39" else "#FFF4F8FE"),
                    canvas = c(if (dark) "#FF11151B" else "#FFF1F4FA"), card = c(if (dark) "#FF1F252E" else "#FFFFFFFF"),
                    popover = c(if (dark) "#FF2C3440" else "#FFF7FAFF"), pill = c(if (dark) "#FF333B49" else "#FFE2E9F4"),
                    ink = ink, mute = mute, faint = faint,
                    accent = c(if (dark) "#FF8AB4F8" else "#FF1A73E8"), hairline = c(if (dark) "#FF3A4352" else "#FFD5DCE8"),
                    tabSelected = c(if (dark) "#FF272E39" else "#FFF4F8FE"), omniFill = c(if (dark) "#FF1B2129" else "#FFE4EBF6"),
                    omniFocusFill = c(if (dark) "#FF161B22" else "#FFFFFFFF"), omniStroke = 0,
                    tabShape = TabShape.SHOULDER, tabRadiusDp = 12f, tabHeightDp = 36, tabBottomGapDp = 0, tabGapDp = -10,
                    omniRadiusDp = 24f, omniStrokeDp = 0f, toolbarLine = false, elevationDp = 0f, cardRadiusDp = 16, popRadiusDp = 22)
            }
        }
    }
}

/** A tab with curved shoulders (Chrome / ChromeOS): rounded top corners and concave flares at the bottom that merge into the toolbar. */
private class ShoulderDrawable(private val color: Int, private val topR: Float, private val flare: Float) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = this@ShoulderDrawable.color }
    private val path = Path()
    override fun onBoundsChange(b: android.graphics.Rect) {
        val w = b.width().toFloat(); val h = b.height().toFloat(); val f = flare.coerceAtMost(h / 2); val r = topR.coerceAtMost((w - 2 * f) / 2)
        path.reset()
        path.moveTo(0f, h)
        path.arcTo(RectF(-f, h - 2 * f, f, h), 90f, -90f)
        path.lineTo(f, r)
        path.arcTo(RectF(f, 0f, f + 2 * r, 2 * r), 180f, 90f)
        path.lineTo(w - f - r, 0f)
        path.arcTo(RectF(w - f - 2 * r, 0f, w - f, 2 * r), 270f, 90f)
        path.lineTo(w - f, h - f)
        path.arcTo(RectF(w - f, h - 2 * f, w + f, h), 180f, -90f)
        path.close()
        path.offset(b.left.toFloat(), b.top.toFloat())
    }
    override fun draw(c: Canvas) { c.drawPath(path, paint) }
    override fun setAlpha(a: Int) { paint.alpha = a }
    override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
