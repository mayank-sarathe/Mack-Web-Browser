package io.github.mackweb.browser.ui

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.ScrollView
import android.widget.TextView
import io.github.mackweb.browser.engine.DefaultBrowserPrompt
import io.github.mackweb.browser.engine.MobileTile
import io.github.mackweb.browser.engine.MobileUtility
import io.github.mackweb.browser.engine.SheetActions

/**
 * The phone ⋮ menu: a rounded bottom sheet in thumb reach (Touch chrome only; the desktop layout keeps its dropdown). A top row of
 * utilities, a grid of [MobileTile]s, then zoom and theme. It closes on a tap outside, a drag down on the handle, or Back.
 * What each button does is the one `when` per enum below, so a new tile cannot exist without an action.
 */
class MobileMenuSheet(
    private val context: Context, private val theme: ChromeTheme, private val model: TabsModel, private val tabs: TabController, private val session: ProfileSession,
    private val defaults: PageDefaults, private val overlays: OverlayHost, private val panels: SitePanels, private val find: FindBar, private val capture: CaptureController,
    private val shell: () -> ShellOps, private val actions: MainMenu.MenuActions, private val downloadsActive: () -> Int,
) {
    private val kit get() = theme.kit
    private fun dp(v: Int) = context.dpPx(v)
    private var dialog: Dialog? = null
    /** The Downloads tile: the Edge-style flyout on the phone layout (set by the chrome); the full list when nothing is set. */
    var openDownloads: (() -> Unit)? = null
    private fun openDownloadsFlyout() { openDownloads?.invoke() ?: shell().showPanel("downloads") }
    /** The Help row under the tiles: the same Help sheet as the desktop menu (setup guide, keyboard shortcuts, what is new). Set by the chrome. */
    var openHelp: (() -> Unit)? = null
    /** Private-tab actions, shown while a private page is in front. */
    var privateRows: () -> List<PrivateMenuRow> = { emptyList() }
    /** Show QR and Add to Home screen, for a web page. */
    var pageRows: () -> List<PageMenuRow> = { emptyList() }
    /** Space kept free under the sheet (the MackDex dock). */
    var extraBottomPx = 0

    fun show() {
        dismiss()
        val d = Dialog(context)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val sheet = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, dp(16), dp(12) + extraBottomPx)
            background = GradientDrawable().apply { setColor(kit.surfacePopover); cornerRadii = floatArrayOf(dp(24).toFloat(), dp(24).toFloat(), dp(24).toFloat(), dp(24).toFloat(), 0f, 0f, 0f, 0f) }
        }
        sheet.addView(handle(d, sheet), LayoutParams(LayoutParams.MATCH_PARENT, dp(28)))
        sheet.addView(utilityRow(d), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        sheet.addView(divider())
        if (privateRows().isNotEmpty()) sheet.addView(kit.section(context.getString(R.string.private_tabs)).apply { setPadding(dp(4), dp(4), dp(4), dp(8)); isAccessibilityHeading = true })
        privateRows().forEach { r -> sheet.addView(wideRow(d, r.icon, r.label, r.action), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) }) }
        MobileTile.rows.forEach { row -> sheet.addView(LinearLayout(context).apply { row.forEach { addView(tile(d, it), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)) }; repeat(MobileTile.COLUMNS - row.size) { addView(View(context), LayoutParams(0, 1, 1f)) } }) }
        sheet.addView(divider())
        sheet.addView(controls(d))
        pageRows().forEach { r -> sheet.addView(wideRow(d, r.icon, r.label, r.action).apply { isEnabled = r.enabled; alpha = if (r.enabled) 1f else .38f }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }) }
        if (overlays.canBecomeDefault()) sheet.addView(wideRow(d, "external", context.said(DefaultBrowserPrompt.MENU_ITEM)) { overlays.setAsDefaultBrowser() }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        openHelp?.let { help -> sheet.addView(wideRow(d, "help", context.said(io.github.mackweb.browser.engine.GuideText.HELP_PHONE_ROW), help), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }) }
        val scroll = ScrollView(context).apply { isVerticalScrollBarEnabled = false; addView(sheet) }
        d.setContentView(scroll)
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM); addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND); setDimAmount(.45f)
            setWindowAnimations(android.R.style.Animation_InputMethod)
        }
        d.setCanceledOnTouchOutside(true)
        d.setOnDismissListener { if (dialog === d) dialog = null }
        dialog = d; d.show()
    }

    /** A full-width row under the tiles: an icon, a label and a chevron. */
    private fun wideRow(d: Dialog, icon: String, label: String, action: () -> Unit) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(48); setPadding(dp(12), 0, dp(12), 0); isClickable = true; isFocusable = true; contentDescription = label
        background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(kit.surfacePill) }
        addView(kit.icon(icon, kit.ink, 22), LayoutParams(dp(22), dp(22)))
        addView(kit.text(label, 14f, kit.ink, bold = true).apply { setPaddingRelative(dp(10), 0, 0, 0) }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(kit.icon("chevron", kit.faint, 18), LayoutParams(dp(18), dp(18)))
        setOnClickListener { d.dismiss(); action() }; announceAs()
    }

    fun dismiss() { dialog?.dismiss(); dialog = null }
    val isShowing get() = dialog?.isShowing == true

    private fun divider() = View(context).apply { setBackgroundColor(kit.line); layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 1).apply { topMargin = dp(8); bottomMargin = dp(8) } }

    /** The grab handle; dragging it down past 80 dp closes the sheet, anything less springs back. */
    private fun handle(d: Dialog, sheet: View) = FrameLayoutHandle(context).apply {
        bar.background = GradientDrawable().apply { cornerRadius = dp(2).toFloat(); setColor(kit.faint) }
        var downY = 0f
        setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downY = ev.rawY; true }
                MotionEvent.ACTION_MOVE -> { sheet.translationY = (ev.rawY - downY).coerceAtLeast(0f); true }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (sheet.translationY > dp(80)) d.dismiss() else sheet.animate().translationY(0f).setDuration(140).start()
                    true
                }
                else -> false
            }
        }
    }

    private class FrameLayoutHandle(context: Context) : android.widget.FrameLayout(context) {
        val bar = View(context)
        init { addView(bar, LayoutParams(context.dpPx(36), context.dpPx(4), Gravity.CENTER)) }
    }

    private fun utilityRow(d: Dialog) = LinearLayout(context).apply {
        val tab = model.current
        val url = tab?.url
        val real = tab != null && SheetActions.canBookmarkOrShare(url, tab.isErrorPage)
        val bookmarked = real && session.store.isBookmarked(url!!)
        MobileUtility.entries.forEach { u ->
            val enabled = when (u) {
                MobileUtility.BACK -> tab?.canGoBack == true
                MobileUtility.FORWARD -> tab?.canGoForward == true
                MobileUtility.RELOAD -> tab != null
                MobileUtility.BOOKMARK, MobileUtility.SHARE -> real
                MobileUtility.SUPPORT -> true
            }
            val tint = when { u == MobileUtility.SUPPORT -> SUPPORT_RED; u == MobileUtility.BOOKMARK && bookmarked -> kit.accent; else -> kit.ink }
            val loading = tab != null && tab.progress in 1..99
            val icon = if (u == MobileUtility.RELOAD && loading) "close" else u.icon
            addView(cell(icon, if (u == MobileUtility.RELOAD && loading) context.getString(R.string.stop) else if (u == MobileUtility.BOOKMARK && bookmarked) context.getString(R.string.bookmarked) else u.words(context), tint, enabled, filled = u == MobileUtility.BOOKMARK && bookmarked, badge = u == MobileUtility.SUPPORT) {
                d.dismiss()
                when (u) {
                    MobileUtility.BACK -> actions.navigate { it.goBack() }
                    MobileUtility.FORWARD -> actions.navigate { it.goForward() }
                    MobileUtility.RELOAD -> tab?.let { if (loading) it.stop() else it.reload() }
                    MobileUtility.BOOKMARK -> actions.toggleBookmark()
                    MobileUtility.SHARE -> sharePage(context, url!!, tab?.title)
                    MobileUtility.SUPPORT -> overlays.openAbout()
                }
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    private fun tile(d: Dialog, t: MobileTile): View {
        val tab = model.current
        val desktop = defaults.desktopMode
        val active = downloadsActive()
        val checked = t == MobileTile.DESKTOP_SITE && desktop
        val label = t.words(context)
        return cell(t.icon, label, if (checked) kit.accent else kit.ink, enabled = true, filled = checked, toggled = if (t == MobileTile.DESKTOP_SITE) checked else null) {
            d.dismiss()
            when (t) {
                MobileTile.NEW_TAB -> tabs.openTab(null)
                MobileTile.GUEST -> session.browseAsGuest()
                MobileTile.HISTORY -> shell().showPanel("history")
                MobileTile.DOWNLOADS -> openDownloadsFlyout()
                MobileTile.BOOKMARKS -> shell().showPanel("bookmarks")
                MobileTile.FIND -> find.open()
                MobileTile.DESKTOP_SITE -> defaults.setDesktopMode(!defaults.desktopMode)
                MobileTile.SCREENSHOT -> capture.screenshot()
                MobileTile.PRINT -> capture.print()
                MobileTile.SHIELDS -> panels.showShields()
                MobileTile.CUSTOMIZE -> overlays.openSettings(SettingsPage.Section.APPEARANCE)
                MobileTile.SETTINGS -> overlays.openSettings(null)
                MobileTile.READER -> actions.readerMode()
                MobileTile.SCRIPTS -> shell().showPanel("scripts")
                MobileTile.DEVICES -> shell().showPanel("devices")
            }
        }.also { v -> if (t == MobileTile.PRINT || t == MobileTile.SCREENSHOT || t == MobileTile.FIND || t == MobileTile.SHIELDS || t == MobileTile.READER) { v.isEnabled = tab != null; v.alpha = if (tab != null) 1f else .38f } }
    }

    /** One icon over a label; [filled] puts a tinted rounded square behind the icon (an active toggle). */
    private fun cell(icon: String, label: String, tint: Int, enabled: Boolean, filled: Boolean, badge: Boolean = false, toggled: Boolean? = null, onClick: () -> Unit) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(2), dp(8), dp(2), dp(8))
        isClickable = true; isFocusable = true; contentDescription = label; background = pressFeedback(context)
        alpha = if (enabled) 1f else .38f; isEnabled = enabled
        val box = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat(); setColor(if (badge) Color.WHITE else if (filled) kit.accentSoft else kit.surfacePill)
                if (filled) setStroke(dp(2), kit.accent) else if (badge) setStroke(1, 0x1F000000)
            }
            addView(kit.icon(icon, tint, 24))
        }
        addView(box, LayoutParams(dp(52), dp(52)))
        addView(kit.text(label, 11f, kit.ink, lines = 1).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(0, dp(6), 0, 0) }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        setOnClickListener { if (isEnabled) onClick() }
        if (toggled == null) announceAs() else announceAs(android.widget.Switch::class.java, checked = { toggled })
    }

    /** Zoom (- 100 % +) and Theme (System / Light / Dark) side by side, without closing the sheet. */
    private fun controls(d: Dialog): View {
        val zoomLabel = kit.text("${defaults.zoom}%", 14f, kit.ink, bold = true).apply { gravity = Gravity.CENTER; minWidth = dp(56); isClickable = true }
        val steps = ArrayList<Pair<TextView, Int>>()
        fun sync() { zoomLabel.text = "${defaults.zoom}%"; zoomLabel.contentDescription = context.getString(R.string.zoom_reset, defaults.zoom); steps.forEach { (v, dir) -> val ok = if (dir < 0) defaults.zoom > 50 else defaults.zoom < 200; v.isEnabled = ok; v.alpha = if (ok) 1f else .38f } }
        fun step(sym: String, dir: Int) = kit.text(sym, 20f, kit.ink, bold = true).apply {
            gravity = Gravity.CENTER; isClickable = true; isFocusable = true; contentDescription = if (dir < 0) context.getString(R.string.zoom_out) else context.getString(R.string.zoom_in); background = pressFeedback(context)
            setOnClickListener { if (isEnabled) { defaults.stepZoom(dir); sync() } }; announceAs()
        }.also { steps += it to dir }
        val zoom = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(kit.surfacePill) }
            addView(step("−", -1), LayoutParams(dp(48), dp(48))); addView(zoomLabel, LayoutParams(LayoutParams.WRAP_CONTENT, dp(48))); addView(step("+", 1), LayoutParams(dp(48), dp(48)))
        }
        zoomLabel.setOnClickListener { defaults.setZoom(100); sync() }
        zoomLabel.minHeight = dp(48); zoomLabel.announceAs(); zoomLabel.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        sync()
        // One button that cycles System, Light, Dark; the sheet redraws itself in the new theme, so reopen it to keep it on screen.
        val themeRow = LinearLayout(context).apply {
            gravity = Gravity.CENTER; isClickable = true; isFocusable = true; contentDescription = context.getString(R.string.theme_tap_to_change, theme.choice.words(context)); background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(kit.surfacePill) }
            addView(kit.icon("contrast", kit.ink, 22), LayoutParams(dp(22), dp(22)))
            addView(kit.text(context.getString(R.string.theme_value, theme.choice.words(context)), 14f, kit.ink, bold = true).apply { setPaddingRelative(dp(10), 0, 0, 0) })
            setOnClickListener { d.dismiss(); theme.setChoice(ThemeChoice.entries[(theme.choice.ordinal + 1) % ThemeChoice.entries.size]); show() }; announceAs()
        }
        return LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(zoom, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            addView(themeRow, LayoutParams(0, dp(48), 1f).apply { marginStart = dp(12) })
        }
    }

    private companion object { const val SUPPORT_RED = 0xFFE53935.toInt() }
}
