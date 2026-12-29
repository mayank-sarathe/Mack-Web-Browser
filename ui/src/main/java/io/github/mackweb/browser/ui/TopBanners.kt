package io.github.mackweb.browser.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.Switch
import android.widget.TextView
import io.github.mackweb.browser.engine.BannerStack
import io.github.mackweb.browser.engine.DesktopBannerPolicy

/**
 * The floating "Desktop sites requested by default" pill under the address bar, with its own switch. A popup window that is not
 * focusable and only touchable inside the pill, so page clicks around it still work. (Downloads have their own flyout, [DownloadsFlyout].)
 */
class TopBanners(
    private val context: Context, private val theme: ChromeTheme, private val ui: Handler, private val root: () -> View?,
    private val topInset: () -> Int, private val defaults: () -> PageDefaults,
) {
    private val kit get() = theme.kit
    private class Pill(val popup: PopupWindow, val key: String, val hide: Runnable, var title: TextView? = null)
    private val pills = ArrayList<Pill>()
    private val dismissed = HashSet<DesktopBannerPolicy.Reason>()

    private fun relayout() {
        val anchor = root() ?: return
        pills.forEachIndexed { i, p ->
            val y = topInset() + kit.dp(BannerStack.offsetDp(i))
            runCatching { p.popup.update(0, y, -1, -1) }
        }
    }

    private fun remove(key: String) {
        val p = pills.firstOrNull { it.key == key } ?: return
        ui.removeCallbacks(p.hide); pills.remove(p); runCatching { p.popup.dismiss() }; relayout()
    }

    private fun add(key: String, content: View, millis: Long?) {
        val anchor = root() ?: return
        remove(key)
        val hide = Runnable { remove(key) }
        val popup = PopupWindow(content, LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, false).apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); isOutsideTouchable = false; isTouchable = true; elevation = kit.dp(8).toFloat()
        }
        val order = if (key == "desktop") 0 else pills.size
        pills.add(minOf(order, pills.size), Pill(popup, key, hide))
        val index = pills.indexOfFirst { it.key == key }
        val y = topInset() + kit.dp(BannerStack.offsetDp(index))
        runCatching { popup.showAtLocation(anchor, Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, y) }
        relayout()
        if (millis != null) ui.postDelayed(hide, millis)
        pills.firstOrNull { it.key == key }?.let { it }
    }

    private fun card(): LinearLayout = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; background = kit.popover(); minimumHeight = kit.dp(56)
        setPaddingRelative(kit.dp(16), kit.dp(8), kit.dp(12), kit.dp(8))
    }

    // ---- desktop site ----

    /** Shows the pill when [DesktopBannerPolicy] says so. [toggled] runs after the switch turned the desktop site on. */
    fun maybeShowDesktop(reason: DesktopBannerPolicy.Reason?, desktopOn: Boolean) {
        if (reason == null) { remove("desktop"); return }
        if (!DesktopBannerPolicy.shouldShow(reason, desktopOn, reason in dismissed)) { if (desktopOn) remove("desktop"); return }
        if (pills.any { it.key == "desktop" }) return
        val row = card()
        row.addView(kit.icon("monitor", kit.ink, 22), LinearLayout.LayoutParams(kit.dp(24), kit.dp(24)).apply { marginEnd = kit.dp(12) })
        row.addView(kit.text(reason.words(context), 14f, kit.ink, false, 2).apply { maxWidth = kit.dp(300) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val sw = Switch(context).apply {
            isChecked = false; contentDescription = context.getString(R.string.request_desktop)
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = android.content.res.ColorStateList(states, intArrayOf(kit.accent, kit.faint))
            trackTintList = android.content.res.ColorStateList(states, intArrayOf((kit.accent and 0x00FFFFFF) or 0x66000000, kit.surfacePill))
            setOnCheckedChangeListener { _, on ->
                if (on) { defaults().setDesktopMode(true); ui.postDelayed({ remove("desktop") }, 350) } // reloads the tab with the desktop user agent
            }
        }
        row.addView(sw, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = kit.dp(14) })
        row.addView(kit.icon("close", kit.mute, 18).apply {
            contentDescription = context.getString(R.string.dismiss_word); setPadding(kit.dp(15), kit.dp(15), kit.dp(15), kit.dp(15))
            setOnClickListener { dismissed += reason; remove("desktop") }; announceAs()
        }, LinearLayout.LayoutParams(kit.dp(48), kit.dp(48)).apply { marginStart = kit.dp(6) })
        add("desktop", row, null)
    }

    fun hideDesktop() = remove("desktop")

    fun dismissAll() { pills.toList().forEach { remove(it.key) } }
}
