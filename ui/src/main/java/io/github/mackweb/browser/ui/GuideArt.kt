package io.github.mackweb.browser.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * The small pictures of the setup guide: the two Start Pages, tabs on top or on the side, the three phone bar positions and the shield
 * in the address bar. Each is drawn from the current [Kit] colours, so it follows the theme and the colour palette the moment they change,
 * and none is a screenshot, so it can never show anyone's pages. In a right-to-left layout the whole picture is mirrored.
 */
class GuideArt(private val kind: Kind, private val kit: Kit, private val rtl: Boolean) : Drawable() {
    enum class Kind { START_CLASSIC, START_MY, TABS_TOP, TABS_SIDE_START, TABS_SIDE_END, BAR_SPLIT, BAR_BOTTOM, BAR_TOP, SHIELD;
        /** Phone pictures are taller than wide; the others are a landscape window. */
        val portrait get() = this == BAR_SPLIT || this == BAR_BOTTOM || this == BAR_TOP
        /** Width over height of the picture. */
        val aspect get() = when { portrait -> 0.62f; this == SHIELD -> 4.6f; else -> 1.55f }
    }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private fun a(color: Int, alpha: Int) = (color and 0x00FFFFFF) or (alpha shl 24)

    override fun draw(c: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        c.save()
        c.translate(b.left.toFloat(), b.top.toFloat())
        if (rtl) c.scale(-1f, 1f, b.width() / 2f, 0f)
        val w = b.width().toFloat(); val h = b.height().toFloat()
        val u = minOf(w, h) / 100f // one unit: a hundredth of the short side, so strokes and radii scale with the picture
        when (kind) {
            Kind.START_CLASSIC -> { window(c, w, h, u, tabs = Tabs.TOP, tint = false); classicPage(c, 0f, chromeH(h), w, h, u) }
            Kind.START_MY -> { window(c, w, h, u, tabs = Tabs.TOP, tint = false); materialPage(c, 0f, chromeH(h), w, h, u) }
            Kind.TABS_TOP -> { window(c, w, h, u, tabs = Tabs.TOP, tint = true); classicPage(c, 0f, chromeH(h), w, h, u) }
            Kind.TABS_SIDE_START -> { val x = window(c, w, h, u, tabs = Tabs.START, tint = true); classicPage(c, x, toolbarOnlyH(h), w, h, u) }
            Kind.TABS_SIDE_END -> { val x = window(c, w, h, u, tabs = Tabs.END, tint = true); classicPage(c, 0f, toolbarOnlyH(h), w - x, h, u) }
            Kind.BAR_SPLIT -> phone(c, w, h, u, top = true, bottom = true, pill = true)
            Kind.BAR_BOTTOM -> phone(c, w, h, u, top = false, bottom = true, pill = false)
            Kind.BAR_TOP -> phone(c, w, h, u, top = true, bottom = false, pill = false)
            Kind.SHIELD -> shield(c, w, h)
        }
        c.restore()
    }

    private enum class Tabs { TOP, START, END }
    private fun chromeH(h: Float) = h * .26f
    private fun toolbarOnlyH(h: Float) = h * .15f

    private fun fill(c: Canvas, l: Float, t: Float, rr: Float, bb: Float, color: Int, radius: Float = 0f) {
        p.style = Paint.Style.FILL; p.color = color; r.set(l, t, rr, bb); c.drawRoundRect(r, radius, radius, p)
    }

    /** The browser window: page background, toolbar, and the tabs where [tabs] says. Returns the width a side panel takes. */
    private fun window(c: Canvas, w: Float, h: Float, u: Float, tabs: Tabs, tint: Boolean): Float {
        val rad = 6 * u
        fill(c, 0f, 0f, w, h, kit.canvas, rad)
        val tabFill = if (tint) kit.accent else a(kit.mute, 0x66)
        val tabSoft = if (tint) kit.accentSoft else 0
        var side = 0f
        if (tabs == Tabs.TOP) {
            val strip = h * .11f
            fill(c, 0f, 0f, w, strip + rad, kit.surfaceChrome, rad)
            if (tabSoft != 0) fill(c, 0f, 0f, w, strip, tabSoft, rad)
            fill(c, 3 * u, 3 * u, w * .24f, strip, tabFill, 2.5f * u)
            fill(c, w * .27f, 5 * u, w * .40f, strip - 2 * u, a(tabFill, 0x70), 2 * u)
            fill(c, w * .43f, 5 * u, w * .56f, strip - 2 * u, a(tabFill, 0x70), 2 * u)
            toolbar(c, 0f, strip, w, chromeH(h), u)
        } else {
            toolbar(c, 0f, 0f, w, toolbarOnlyH(h), u, rad)
            side = w * .24f
            val l = if (tabs == Tabs.START) 0f else w - side
            fill(c, l, toolbarOnlyH(h), l + side, h, kit.surfaceChrome)
            if (tabSoft != 0) fill(c, l, toolbarOnlyH(h), l + side, h, tabSoft)
            val rowH = h * .075f; var y = toolbarOnlyH(h) + 4 * u
            repeat(4) { i -> fill(c, l + 3 * u, y, l + side - 3 * u, y + rowH, if (i == 0) tabFill else a(tabFill, 0x70), 2 * u); y += rowH + 3 * u }
        }
        return side
    }

    private fun toolbar(c: Canvas, l: Float, t: Float, rr: Float, bb: Float, u: Float, topRadius: Float = 0f) {
        fill(c, l, t, rr, bb, kit.surfaceChrome, topRadius)
        if (topRadius > 0f) fill(c, l, t + topRadius, rr, bb, kit.surfaceChrome)
        val mid = (t + bb) / 2f; val hh = (bb - t) * .30f
        p.color = a(kit.mute, 0x99); c.drawCircle(l + 6 * u, mid, 1.6f * u, p); c.drawCircle(l + 12 * u, mid, 1.6f * u, p)
        fill(c, l + 18 * u, mid - hh, rr - 16 * u, mid + hh, kit.surfacePill, hh)
        p.color = kit.accent; c.drawCircle(rr - 7 * u, mid, 2.6f * u, p)
    }

    /** Classic: a wallpaper band, the search pill in the middle and a row of site tiles. */
    private fun classicPage(c: Canvas, l: Float, t: Float, rr: Float, h: Float, u: Float) {
        val w = rr - l; val cx = l + w / 2f
        fill(c, l, t, rr, t + (h - t) * .46f, a(kit.accent, if (kit.dark) 0x30 else 0x24))
        val py = t + (h - t) * .40f; val ph = (h - t) * .09f
        fill(c, cx - w * .30f, py - ph, cx + w * .30f, py + ph, kit.surfaceCard, ph)
        p.style = Paint.Style.STROKE; p.strokeWidth = maxOf(1f, .6f * u); p.color = kit.line; r.set(cx - w * .30f, py - ph, cx + w * .30f, py + ph); c.drawRoundRect(r, ph, ph, p); p.style = Paint.Style.FILL
        val tile = w * .075f; val gap = w * .035f; val total = 5 * tile + 4 * gap; var x = cx - total / 2f; val ty = t + (h - t) * .64f
        repeat(5) { fill(c, x, ty, x + tile, ty + tile, kit.surfacePill, 2 * u); x += tile + gap }
    }

    /** Material You: the clock on one side, a card on the other, tools in the corners. */
    private fun materialPage(c: Canvas, l: Float, t: Float, rr: Float, h: Float, u: Float) {
        val w = rr - l; val ph = h - t
        val cy = t + ph * .48f; val rad = ph * .24f; val cx = l + w * .27f
        p.style = Paint.Style.FILL; p.color = kit.accentSoft; c.drawCircle(cx, cy, rad, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = maxOf(1.5f, 1.4f * u); p.strokeCap = Paint.Cap.ROUND; p.color = kit.accent
        c.drawLine(cx, cy, cx + rad * .55f, cy - rad * .30f, p); c.drawLine(cx, cy, cx, cy - rad * .62f, p); p.style = Paint.Style.FILL
        fill(c, l + w * .52f, t + ph * .22f, rr - w * .08f, t + ph * .50f, kit.surfaceCard, 3 * u)
        fill(c, l + w * .52f, t + ph * .58f, rr - w * .08f, t + ph * .72f, kit.surfacePill, ph * .07f)
        fill(c, rr - w * .22f, t + ph * .60f, rr - w * .10f, t + ph * .70f, kit.accent, ph * .05f)
        p.color = a(kit.mute, 0x99)
        c.drawCircle(l + 6 * u, t + 6 * u, 2.2f * u, p); c.drawCircle(rr - 6 * u, t + 6 * u, 2.2f * u, p); c.drawCircle(l + 6 * u, h - 6 * u, 2.2f * u, p); c.drawCircle(rr - 6 * u, h - 6 * u, 2.2f * u, p)
    }

    /** A phone held upright with its bars tinted: [pill] is the Split layout's address pill over a five-button bottom bar. */
    private fun phone(c: Canvas, w: Float, h: Float, u: Float, top: Boolean, bottom: Boolean, pill: Boolean) {
        val rad = 9 * u; val bar = h * .13f
        fill(c, 0f, 0f, w, h, kit.canvas, rad)
        p.style = Paint.Style.STROKE; p.strokeWidth = maxOf(1f, 1.2f * u); p.color = kit.line; r.set(0f, 0f, w, h); c.drawRoundRect(r, rad, rad, p); p.style = Paint.Style.FILL
        if (top) {
            fill(c, 0f, 0f, w, bar, kit.accentSoft, rad); fill(c, 0f, rad, w, bar, kit.accentSoft)
            fill(c, w * .10f, bar * .28f, w * .90f, bar * .72f, kit.accent, bar * .22f)
        }
        if (bottom) {
            fill(c, 0f, h - bar, w, h, kit.accentSoft, rad); fill(c, 0f, h - bar, w, h - rad, kit.accentSoft)
            if (pill) { p.color = kit.accent; for (i in 0 until 5) c.drawCircle(w * (.14f + i * .18f), h - bar / 2f, bar * .14f, p) }
            else fill(c, w * .10f, h - bar * .72f, w * .90f, h - bar * .28f, kit.accent, bar * .22f)
        }
        val t = if (top) bar else 0f; val bb = if (bottom) h - bar else h; val ph = bb - t
        fill(c, w * .16f, t + ph * .20f, w * .84f, t + ph * .28f, kit.surfacePill, 2 * u)
        fill(c, w * .16f, t + ph * .36f, w * .66f, t + ph * .42f, kit.surfacePill, 2 * u)
        fill(c, w * .16f, t + ph * .50f, w * .74f, t + ph * .56f, kit.surfacePill, 2 * u)
    }

    /** The address bar with the shield marked by a ring. */
    private fun shield(c: Canvas, w: Float, h: Float) {
        val rad = h * .28f
        fill(c, 0f, 0f, w, h, kit.surfaceChrome, rad)
        val mid = h / 2f; val pillH = h * .30f
        fill(c, h * .35f, mid - pillH, w - h * 1.25f, mid + pillH, kit.surfacePill, pillH)
        fill(c, h * .70f, mid - h * .05f, w * .46f, mid + h * .05f, a(kit.mute, 0x99), h * .05f)
        val cx = w - h * .68f
        p.style = Paint.Style.STROKE; p.strokeWidth = maxOf(2f, h * .05f); p.color = kit.accent; c.drawCircle(cx, mid, h * .36f, p); p.style = Paint.Style.FILL
        // the shield glyph is not mirrored: an icon reads the same in both directions
        c.save(); if (rtl) c.scale(-1f, 1f, cx, mid)
        val icon = Icons.get("shield", kit.ink); val s = (h * .22f).toInt()
        icon.setBounds((cx - s).toInt(), (mid - s).toInt(), (cx + s).toInt(), (mid + s).toInt()); icon.draw(c)
        c.restore()
    }

    override fun setAlpha(alpha: Int) { p.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { p.colorFilter = cf }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT

    companion object {
        /** The picture for one option of a card choice, or null for a choice that has none. */
        fun kindFor(setting: io.github.mackweb.browser.engine.GuideSetting, value: String): Kind? = when (setting) {
            io.github.mackweb.browser.engine.GuideSetting.START_PAGE -> if (value == io.github.mackweb.browser.engine.SetupGuide.START_MY) Kind.START_MY else Kind.START_CLASSIC
            io.github.mackweb.browser.engine.GuideSetting.TAB_LAYOUT -> when (value) { "SIDE_START" -> Kind.TABS_SIDE_START; "SIDE_END" -> Kind.TABS_SIDE_END; else -> Kind.TABS_TOP }
            io.github.mackweb.browser.engine.GuideSetting.ADDRESS_BAR -> when (value) { "BOTTOM" -> Kind.BAR_BOTTOM; "TOP" -> Kind.BAR_TOP; else -> Kind.BAR_SPLIT }
            else -> null
        }
    }
}
