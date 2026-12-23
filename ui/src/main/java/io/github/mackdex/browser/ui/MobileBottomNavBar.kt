package io.github.mackdex.browser.ui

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
import io.github.mackdex.browser.engine.MobileNavItem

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
    private val countText = TextView(context).apply { gravity = Gravity.CENTER; textSize = 12f; setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)) }
    private var count = 0
    private var insetBottom = 0; private var insetLeft = 0; private var insetRight = 0
    private var extraBottom = 0
    private fun pad() = bar.setPadding(insetLeft, 0, insetRight, insetBottom + extraBottom)
    /** Space kept free under the buttons (the MackDex dock); the bar's own surface is painted behind it. */
    fun setExtraBottom(px: Int) { if (extraBottom != px) { extraBottom = px; pad() } }
    private var imeVisible = false
    private var gridOpen = false
    private var bookmarked = false

    /** Hidden (zero height, so nothing floats above the keyboard) while the IME or the tab grid is up. */
    private fun applyVisibility() {
        val show = io.github.mackdex.browser.engine.NavBarPolicy.visible(imeVisible, gridOpen)
        val lp = bar.layoutParams ?: return
        val want = if (show) ViewGroup.LayoutParams.WRAP_CONTENT else 0
        if (lp.height != want) { lp.height = want; bar.layoutParams = lp }
    }
    fun setImeVisible(v: Boolean) { if (imeVisible != v) { imeVisible = v; applyVisibility() } }
    fun setTabGridOpen(open: Boolean) { if (gridOpen != open) { gridOpen = open; applyVisibility() } }
    fun setBookmarked(b: Boolean) { if (bookmarked != b) { bookmarked = b; restyle() } }

    val bar = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

    init {
        for (item in MobileNavItem.entries) {
            val cell = FrameLayout(context).apply {
                contentDescription = item.label; isClickable = true; isFocusable = true; background = pressFeedback(context)
                setOnClickListener { fire(item, it) }
                if (item.longPress != null) setOnLongClickListener { longFire(item, it); true }
            }
            if (item == MobileNavItem.TABS) cell.addView(countText, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
            else cell.addView(ImageView(context).also { icons[item] = it }, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
            bar.addView(cell, LinearLayout.LayoutParams(0, dp(54), 1f))
        }
        // Gesture-nav and display-cutout insets lift the buttons off the system bar; without insets this adds nothing.
        ViewCompat.setOnApplyWindowInsetsListener(bar) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.displayCutout())
            insetBottom = b.bottom; insetLeft = b.left; insetRight = b.right; pad()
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
        // A 22 dp rounded square (4 dp corners) inside the 30 dp cell.
        countText.background = InsetDrawable(GradientDrawable().apply { cornerRadius = dp(5).toFloat(); setStroke(dp(2), ink()); setColor(Color.TRANSPARENT) }, dp(4))
    }

    /** Flat, solid, edge-to-edge: matte graphite in Dark, soft off-white in Light. The bar's bottom padding (system insets) is painted by the same background. */
    private fun surface() = Color.parseColor(if (kit.dark) "#FF202226" else "#FFF6F7F9")
    private fun ink() = Color.parseColor(if (kit.dark) "#FFE4E6EB" else "#FF1F2124")

    /** The filled ribbon of the Bookmarks slot, 24 x 24 grid. */
    private fun ribbon(color: Int): android.graphics.drawable.Drawable = object : android.graphics.drawable.Drawable() {
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = android.graphics.Paint.Style.FILL; pathEffect = android.graphics.CornerPathEffect(1.2f) }
        private val path = androidx.core.graphics.PathParser.createPathFromPathData("M6.5 3.5h11v17l-5.5-4.3-5.5 4.3z")
        override fun draw(c: android.graphics.Canvas) { val b = bounds; val n = c.save(); c.translate(b.left.toFloat(), b.top.toFloat()); c.scale(b.width() / 24f, b.height() / 24f); c.drawPath(path, p); c.restoreToCount(n) }
        override fun setAlpha(a: Int) { p.alpha = a }
        override fun setColorFilter(cf: android.graphics.ColorFilter?) { p.colorFilter = cf }
        @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    /** Three solid dots, bigger than the stroke icon's, as in the reference. */
    private fun dots(color: Int): android.graphics.drawable.Drawable = object : android.graphics.drawable.Drawable() {
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        override fun draw(c: android.graphics.Canvas) { val b = bounds; val u = b.width() / 24f; for (y in intArrayOf(5, 12, 19)) c.drawCircle(b.left + 12 * u, b.top + y * u, 2.1f * u, p) }
        override fun setAlpha(a: Int) { p.alpha = a }
        override fun setColorFilter(cf: android.graphics.ColorFilter?) { p.colorFilter = cf }
        @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    fun restyle() {
        for ((item, v) in icons) v.setImageDrawable(when (item) { MobileNavItem.BOOKMARKS -> ribbon(io.github.mackdex.browser.engine.NavBarPolicy.ribbonColor(kit.accent, kit.dark)).also { it.alpha = (io.github.mackdex.browser.engine.NavBarPolicy.ribbonAlpha(bookmarked) * 255).toInt() }; MobileNavItem.MENU -> dots(ink()); else -> Icons.get(item.icon, ink()) })
        countText.setTextColor(ink()); countText.fontFeatureSettings = "tnum"
        bar.background = if (kit.dark) android.graphics.drawable.ColorDrawable(surface()) else android.graphics.drawable.LayerDrawable(arrayOf(android.graphics.drawable.ColorDrawable(surface()), android.graphics.drawable.ColorDrawable(kit.line))).also { it.setLayerGravity(1, Gravity.TOP); it.setLayerHeight(1, dp(1).coerceAtLeast(1) / 2 + 1) }
        bar.elevation = 0f
        setTabCount(count)
    }
}
