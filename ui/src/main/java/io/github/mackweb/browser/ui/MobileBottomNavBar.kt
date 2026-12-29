package io.github.mackweb.browser.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import io.github.mackweb.browser.engine.MobileNavItem

/** What the five bottom buttons do. Implemented by the chrome. */
interface MobileNavActions {
    fun home()
    fun bookmarks()
    fun bookmarkPage()
    fun search()
    fun tabs()
    fun tabsQuickMenu(anchor: View)
    fun menu(anchor: View)
}

/**
 * The phone bottom navigation bar: Home, Bookmarks, Search, the tab count and the menu, five equal thumb targets.
 * It only draws and forwards taps ([MobileNavActions]); hiding it while a page scrolls is [MobileChrome]'s job.
 */
class MobileBottomNavBar(private val context: Context, private val theme: ChromeTheme, private val actions: MobileNavActions) {
    private val kit get() = theme.kit
    private val style get() = theme.style
    private fun dp(v: Int) = context.dpPx(v)
    private val icons = HashMap<MobileNavItem, ImageView>()
    private val cells = HashMap<MobileNavItem, View>()
    private val countText = TextView(context).apply { gravity = Gravity.CENTER; textSize = 12f; setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)) }
    private var count = 0
    private var insetBottom = 0; private var insetLeft = 0; private var insetRight = 0
    private var extraBottom = 0
    private fun pad() = bar.setPadding(insetLeft, 0, insetRight, insetBottom + extraBottom)
    /** Space kept free under the buttons (the MackDex dock); the bar's own surface is painted behind it. */
    fun setExtraBottom(px: Int) { if (extraBottom != px) { extraBottom = px; pad() } }
    private var suppressed = false
    private var bookmarked = false

    /** Hidden (zero height, so nothing floats above the keyboard) while the IME or the tab grid is up. */
    private fun applyVisibility() {
        val show = !suppressed
        val lp = bar.layoutParams ?: return
        val want = if (show) ViewGroup.LayoutParams.WRAP_CONTENT else 0
        if (lp.height != want) { lp.height = want; bar.layoutParams = lp }
    }
    /** The one switch [BrowserView.syncBottomNavVisibility] drives: true while the keyboard, the tab grid or full-screen content owns the screen. */
    fun setSuppressed(v: Boolean) { if (suppressed != v) { suppressed = v; applyVisibility() } }
    fun setBookmarked(b: Boolean) {
        if (bookmarked == b) return
        bookmarked = b
        restyle()
    }

    val bar = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    /** The live download ring around the menu dots (the phone layout has no toolbar Download button). */
    private val menuRing = DownloadRingView(context)

    init {
        for (item in MobileNavItem.entries) {
            val cell = FrameLayout(context).apply {
                localized { contentDescription = item.words(context) }; isClickable = true; isFocusable = true; background = pressFeedback(context)
                setOnClickListener { fire(item, it) }
                if (item.longPress != null) setOnLongClickListener { longFire(item, it); true }
                announceAs()
            }
            cells[item] = cell
            if (item == MobileNavItem.TABS) cell.addView(countText, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
            else cell.addView(ImageView(context).also { icons[item] = it }, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
            if (item == MobileNavItem.MENU) cell.addView(menuRing, FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER))
            bar.addView(cell, LinearLayout.LayoutParams(0, dp(54), 1f))
        }
        // Gesture-nav and display-cutout insets lift the buttons off the system bar; without insets this adds nothing.
        ViewCompat.setOnApplyWindowInsetsListener(bar) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.displayCutout())
            insetBottom = b.bottom
            insetLeft = io.github.mackweb.browser.engine.NavBarPolicy.horizontalPad(b.left, parentPads = true); insetRight = io.github.mackweb.browser.engine.NavBarPolicy.horizontalPad(b.right, parentPads = true); pad()
            insets
        }
        restyle()
    }

    private fun fire(item: MobileNavItem, v: View) = when (item) {
        MobileNavItem.HOME -> actions.home()
        MobileNavItem.BOOKMARKS -> actions.bookmarks()
        MobileNavItem.SEARCH -> actions.search()
        MobileNavItem.TABS -> actions.tabs()
        MobileNavItem.MENU -> actions.menu(v)
    }

    private fun longFire(item: MobileNavItem, v: View) {
        when (item) { MobileNavItem.BOOKMARKS -> actions.bookmarkPage(); MobileNavItem.TABS -> actions.tabsQuickMenu(v); else -> {} }
    }

    fun setTabCount(n: Int) {
        count = n; countText.text = n.toString()
        countText.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        cells[MobileNavItem.TABS]?.contentDescription = context.resources.getQuantityString(R.plurals.tabs_open, n, n)
        // A 22 dp rounded square (4 dp corners) inside the 30 dp cell.
        countText.background = InsetDrawable(GradientDrawable().apply { cornerRadius = dp(5).toFloat(); setStroke(dp(2), ink()); setColor(Color.TRANSPARENT) }, dp(4))
    }

    /** Flat, solid, edge-to-edge matte surface; one ink for every icon (see [io.github.mackweb.browser.engine.NavBarPolicy]). */
    private fun surface() = io.github.mackweb.browser.engine.NavBarPolicy.surface(kit.dark)
    private fun ink() = io.github.mackweb.browser.engine.NavBarPolicy.ink(kit.dark)

    /** A 24 x 24 outlined glyph drawn with one stroke weight; [fill] fills the first path (the bookmarked state). */
    private fun outline(color: Int, fill: Boolean, draw: (android.graphics.Canvas, android.graphics.Paint) -> Unit): android.graphics.drawable.Drawable = object : android.graphics.drawable.Drawable() {
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = android.graphics.Paint.Style.STROKE; strokeWidth = 1.9f; strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND }
        override fun draw(c: android.graphics.Canvas) { val b = bounds; val n = c.save(); c.translate(b.left.toFloat(), b.top.toFloat()); c.scale(b.width() / 24f, b.height() / 24f); if (fill) { p.style = android.graphics.Paint.Style.FILL_AND_STROKE; draw(c, p); p.style = android.graphics.Paint.Style.STROKE } else draw(c, p); c.restoreToCount(n) }
        override fun setAlpha(a: Int) { p.alpha = a }
        override fun setColorFilter(cf: android.graphics.ColorFilter?) { p.colorFilter = cf }
        @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }
    private fun path(d: String) = androidx.core.graphics.PathParser.createPathFromPathData(d)
    private fun home(color: Int) = outline(color, false) { c, p -> c.drawPath(path("M4 11 12 4l8 7v9H4z"), p); c.drawPath(path("M10 20v-5.5h4V20"), p) }
    /** Hollow ribbon with the inverted-V notch; filled with the ink while the page is bookmarked. */
    private fun bookmark(color: Int, filled: Boolean) = outline(color, filled) { c, p -> c.drawPath(path("M7 4h10v16l-5-3.8L7 20z"), p) }
    private fun search(color: Int) = outline(color, false) { c, p -> c.drawCircle(10.5f, 10.5f, 6f, p); c.drawLine(15f, 15f, 20f, 20f, p) }

    /** Three solid vertical dots. */
    private fun dots(color: Int): android.graphics.drawable.Drawable = object : android.graphics.drawable.Drawable() {
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        override fun draw(c: android.graphics.Canvas) { val b = bounds; val u = b.width() / 24f; for (y in intArrayOf(5, 12, 19)) c.drawCircle(b.left + 12 * u, b.top + y * u, 2.0f * u, p) }
        override fun setAlpha(a: Int) { p.alpha = a }
        override fun setColorFilter(cf: android.graphics.ColorFilter?) { p.colorFilter = cf }
        @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    fun restyle() {
        val ink = ink()
        for ((item, v) in icons) v.setImageDrawable(when (item) {
            MobileNavItem.HOME -> home(ink)
            MobileNavItem.BOOKMARKS -> bookmark(ink, io.github.mackweb.browser.engine.NavBarPolicy.bookmarkFilled(bookmarked))
            MobileNavItem.SEARCH -> search(ink)
            MobileNavItem.MENU -> dots(ink)
            else -> Icons.get(item.icon, ink)
        })
        menuRing.setColor(kit.accent)
        countText.setTextColor(ink); countText.fontFeatureSettings = "tnum"
        val line = io.github.mackweb.browser.engine.NavBarPolicy.hairline(kit.dark)
        bar.background = android.graphics.drawable.LayerDrawable(arrayOf(android.graphics.drawable.ColorDrawable(surface()), android.graphics.drawable.ColorDrawable(line))).also { it.setLayerGravity(1, Gravity.TOP); it.setLayerHeight(1, dp(1).coerceAtLeast(1)) }
        bar.elevation = 0f
        setTabCount(count)
        cells[MobileNavItem.BOOKMARKS]?.contentDescription = if (bookmarked) context.getString(R.string.nav_bookmarks_marked) else MobileNavItem.BOOKMARKS.words(context)
    }

    fun setDownloads(info: DownloadIconInfo, finished: Boolean) { menuRing.set(info.state, info.fraction, info.count); if (finished) menuRing.pulse() }
}
