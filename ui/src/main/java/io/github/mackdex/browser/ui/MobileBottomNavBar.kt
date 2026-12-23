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
    private val countText = TextView(context).apply { gravity = Gravity.CENTER; textSize = 12f; setTypeface(typeface, android.graphics.Typeface.BOLD) }
    private var count = 0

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
            bar.addView(cell, LinearLayout.LayoutParams(0, dp(56), 1f))
        }
        // Gesture-nav and display-cutout insets lift the buttons off the system bar; without insets this adds nothing.
        ViewCompat.setOnApplyWindowInsetsListener(bar) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(b.left, 0, b.right, b.bottom)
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
        countText.background = InsetDrawable(GradientDrawable().apply { cornerRadius = dp(6).toFloat(); setStroke(dp(2), kit.ink); setColor(Color.TRANSPARENT) }, dp(3))
    }

    fun restyle() {
        for ((item, v) in icons) v.setImageDrawable(Icons.get(item.icon, kit.ink)); countText.setTextColor(kit.ink)
        bar.background = style.toolbar(bar, hairlineOnTop = true)
        bar.elevation = dp(style.elevationDp.toInt()).toFloat()
        setTabCount(count)
    }
}
