package io.github.mackdex.browser.ui

import android.app.NotificationManager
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
import io.github.mackdex.browser.engine.BannerStack
import io.github.mackdex.browser.engine.DesktopBannerPolicy
import io.github.mackdex.browser.engine.DownloadBannerText

/**
 * Floating pills under the address bar: "Desktop sites requested by default" with its own switch, and "Downloading file..." with Details.
 * They are popup windows that are not focusable and only touchable inside the pill, so page clicks around them still work. They stack
 * (the desktop pill above the download pill) and never overlap.
 */
class TopBanners(
    private val context: Context, private val theme: ChromeTheme, private val ui: Handler, private val root: () -> View?,
    private val topInset: () -> Int, private val defaults: () -> PageDefaults, private val openDownloads: () -> Unit,
) {
    private val kit get() = theme.kit
    private class Pill(val popup: PopupWindow, val key: String, val hide: Runnable, var title: TextView? = null)
    private val pills = ArrayList<Pill>()
    private val dismissed = HashSet<DesktopBannerPolicy.Reason>()

    /** True when the system lets this app post notifications (so the download pill can point at the notification). */
    fun notificationsAllowed(): Boolean = runCatching { context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() ?: true }.getOrDefault(true)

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
        setPadding(kit.dp(16), kit.dp(8), kit.dp(12), kit.dp(8))
    }

    // ---- desktop site ----

    /** Shows the pill when [DesktopBannerPolicy] says so. [toggled] runs after the switch turned the desktop site on. */
    fun maybeShowDesktop(reason: DesktopBannerPolicy.Reason?, desktopOn: Boolean) {
        if (reason == null) { remove("desktop"); return }
        if (!DesktopBannerPolicy.shouldShow(reason, desktopOn, reason in dismissed)) { if (desktopOn) remove("desktop"); return }
        if (pills.any { it.key == "desktop" }) return
        val row = card()
        row.addView(kit.icon("monitor", kit.ink, 22), LinearLayout.LayoutParams(kit.dp(24), kit.dp(24)).apply { marginEnd = kit.dp(12) })
        row.addView(kit.text(reason.text, 14f, kit.ink, false, 2).apply { maxWidth = kit.dp(300) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val sw = Switch(context).apply {
            isChecked = false; contentDescription = "Request desktop sites"
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = android.content.res.ColorStateList(states, intArrayOf(kit.accent, kit.faint))
            trackTintList = android.content.res.ColorStateList(states, intArrayOf((kit.accent and 0x00FFFFFF) or 0x66000000, kit.surfacePill))
            setOnCheckedChangeListener { _, on ->
                if (on) { defaults().setDesktopMode(true); ui.postDelayed({ remove("desktop") }, 350) } // reloads the tab with the desktop user agent
            }
        }
        row.addView(sw, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = kit.dp(14) })
        row.addView(kit.icon("close", kit.mute, 18).apply {
            contentDescription = "Dismiss"; setPadding(kit.dp(6), kit.dp(6), kit.dp(6), kit.dp(6))
            setOnClickListener { dismissed += reason; remove("desktop") }
        }, LinearLayout.LayoutParams(kit.dp(34), kit.dp(34)).apply { marginStart = kit.dp(6) })
        add("desktop", row, null)
    }

    fun hideDesktop() = remove("desktop")

    // ---- download started ----

    /** The "Downloading file..." pill. Returns an updater that swaps in the file name once it is known. */
    fun showDownload(name: String?): (String) -> Unit {
        val row = card()
        row.addView(kit.icon("download", kit.ink, 22), LinearLayout.LayoutParams(kit.dp(24), kit.dp(24)).apply { marginEnd = kit.dp(12) })
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val title = kit.text(DownloadBannerText.title(name), 14f, kit.ink, true, 1).apply { maxWidth = kit.dp(280); ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }
        col.addView(title)
        col.addView(kit.text(DownloadBannerText.subtitle(notificationsAllowed()), 12f, kit.mute, false, 1))
        row.addView(col, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        row.addView(kit.smallButton("Details", primary = false) { remove("download"); openDownloads() }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, kit.dp(34)).apply { marginStart = kit.dp(14) })
        add("download", row, DownloadBannerText.AUTO_DISMISS_MS)
        return { n -> title.text = DownloadBannerText.title(n) }
    }

    fun dismissAll() { pills.toList().forEach { remove(it.key) } }
}
