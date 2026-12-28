package io.github.mackweb.browser.ui

import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.view.View
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.ScrollView
import io.github.mackweb.browser.engine.BrowserEngine
import io.github.mackweb.browser.engine.ClearDataText
import io.github.mackweb.browser.engine.ClearSelection
import io.github.mackweb.browser.engine.DefaultBrowserPrompt
import io.github.mackweb.browser.engine.GuideText
import io.github.mackweb.browser.engine.UrlPolicy

/** One private-tab action of the menu ([PrivateTabLock.menuRows]). */
class PrivateMenuRow(val icon: String, val label: String, val action: () -> Unit)

/** A page action of both menus ([PageEntryMenu.rows]). */
class PageMenuRow(val icon: String, val label: String, val enabled: Boolean, val action: () -> Unit)

/** Android's share sheet with the page's address. */
fun sharePage(context: Context, url: String, title: String?) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url).apply { if (!title.isNullOrBlank()) putExtra(Intent.EXTRA_SUBJECT, title) }
    try { context.startActivity(Intent.createChooser(send, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
}

/** Where the menu sits: the chrome tells it the window and toolbar geometry. */
interface MenuAnchor {
    val chromeRoot: View
    val isTouchChrome: Boolean
    val toolbarTop: Int
    val hiddenToolbarSlots: Set<String>
}

/** The ⋮ menu, the Help sheet (setup guide, keyboard shortcuts, what is new), Clear browsing data and "Open in another browser". */
class MainMenu(
    private val context: Context, private val theme: ChromeTheme, private val engine: BrowserEngine, private val model: TabsModel,
    private val tabs: TabController, private val session: ProfileSession, private val defaults: PageDefaults, private val overlays: OverlayHost,
    private val panels: SitePanels, private val find: FindBar, private val signals: UiSignals, private val anchorInfo: () -> MenuAnchor,
    private val shell: () -> ShellOps, private val actions: MenuActions, private val capture: CaptureController, private val media: MediaController,
) {
    /** The few page actions the menu triggers that live in the toolbar and omnibox. */
    interface MenuActions {
        fun navigate(go: (io.github.mackweb.browser.engine.EngineTab) -> Unit)
        fun goHome()
        fun toggleBookmark()
        fun chooseWorkspace(tab: io.github.mackweb.browser.engine.EngineTab)
        fun readerMode()
        fun openProfileCard(anchor: View)
    }
    private val kit get() = theme.kit
    private fun dp(v: Int) = context.dpPx(v)
    private val current get() = model.current

    fun show(anchor: View) {
        val info = anchorInfo()
        val hidden = info.hiddenToolbarSlots
        val m = MenuPopover(context, kit)
        val p = session.profiles.active
        // The toolbar avatar is the way in to profiles; the menu only repeats it when the toolbar has no room for that button.
        if ("profile" in hidden) m.header(kit.avatar(p.name, p.color, 32), p.name, if (session.profiles.isGuest) "Guest session" else "Local profile") { actions.openProfileCard(anchor) }
        val tab = current
        if (hidden.any { it in setOf("back", "forward", "home", "star", "reload") }) m.iconRow(listOf(
            Triple("back", "Back", Pair(tab?.canGoBack == true, { actions.navigate { it.goBack() } })),
            Triple("forward", "Forward", Pair(tab?.canGoForward == true, { actions.navigate { it.goForward() } })),
            Triple("reset", "Reload", Pair(tab != null, { tab?.reload(); Unit })),
            Triple("home", "Home", Pair(true, { actions.goHome() })),
            Triple("star", "Bookmark", Pair(tab != null && tab.url != UrlPolicy.BLANK && !tab.isErrorPage, { actions.toggleBookmark() })),
        ))
        m.item("tab", "New tab", "Ctrl+T") { tabs.openTab(null) }
        m.item("private", "New private tab", "Ctrl+Shift+N") { tabs.openTab(null, private = true) }
        privateRows().forEach { r -> m.item(r.icon, r.label) { r.action() } }
        m.divider()
        m.zoomRow(defaults.zoom, { dir -> defaults.stepZoom(dir); defaults.zoom }, { defaults.setZoom(100); defaults.zoom }) { shell().let { (it as? FullScreenToggle)?.setChromeFullscreen(true) } }
        m.divider()
        m.item("star", "Bookmarks", "Ctrl+B") { shell().showPanel("bookmarks") }
        m.item("history", "History", "Ctrl+H") { shell().showPanel("history") }
        m.item("download", "Downloads", "Ctrl+J") { shell().showPanel("downloads") }
        if (overlays.canBecomeDefault()) m.item("external", DefaultBrowserPrompt.MENU_ITEM) { overlays.setAsDefaultBrowser() }
        m.item("code", "Scripts") { shell().showPanel("scripts") }
        m.item("key", "Passwords & autofill") { overlays.openSettings(SettingsPage.Section.PASSWORDS) }
        m.divider()
        m.item("split", "Split view", "Ctrl+\\", enabled = shell().canSplit, checked = model.split != null) { shell().toggleSplit() }
        // One row, not three: left, right, compact and auto-hide are in the tab bar's own right-click menu and in Settings.
        m.item("tabsSide", "Tabs on the side", "Ctrl+Shift+,", checked = shell().tabsOnSide) { shell().toggleTabLayout() }
        m.item("find", "Find in page", "Ctrl+F") { find.open() }
        m.item("print", "Print / Save as PDF", "Ctrl+P") { capture.print() }
        m.item("share", "Share page", enabled = tab != null && io.github.mackweb.browser.engine.SheetActions.canBookmarkOrShare(tab.url, tab.isErrorPage)) { tab?.let { sharePage(context, it.url, it.title) } }
        m.item("camera", "Screenshot", "Ctrl+Shift+S") { capture.screenshot() }
        if (media.canEnterPip) m.item("pip", "Picture-in-picture", "Ctrl+Alt+P") { media.enterPip() }
        m.item("pin", "Copy coordinates", "Ctrl+Shift+L") { overlays.coordTool.quickCopy() }
        m.item("trash", "Clear browsing data", "Ctrl+Shift+Del") { confirmClearData() }
        m.divider()
        m.group("tools", "More tools") { mm ->
            mm.inner(this, "devtools", "Developer tools", "Ctrl+Shift+I") { overlays.toggleDevTools() }
            mm.inner(this, "tasks", "Task manager", "Shift+Esc") { overlays.toggleTaskManager() }
            mm.inner(this, "reader", "Reader mode") { actions.readerMode() }
            mm.inner(this, "layout", "Desktop site", checked = defaults.desktopMode) { defaults.setDesktopMode(!defaults.desktopMode) }
            mm.inner(this, "palette", "Layout & appearance") { overlays.openSettings(SettingsPage.Section.APPEARANCE) }
            mm.inner(this, "shield", "Shields for this site", "Ctrl+K") { panels.showShields() }
            mm.inner(this, "lock", "Site settings") { panels.showSitePanel() }
            mm.inner(this, "tab", "Workspace for this tab") { current?.let { actions.chooseWorkspace(it) } }
            pageRows().forEach { r -> mm.inner(this, r.icon, r.label, enabled = r.enabled) { r.action() } }
            mm.inner(this, "external", "Open in another browser") { openExternally() }
            mm.inner(this, "close", "Close tab", "Ctrl+W") { current?.let { tabs.closeTab(it) } }
        }
        m.pinned("heart", "About & Support") { overlays.openAbout() }
        m.pinned("settings", "Settings", "Ctrl+,") { overlays.openSettings(null) }
        m.pinned("help", "Help & shortcuts") { showHelp() }
        val root = info.chromeRoot
        val vis = Rect(); root.getWindowVisibleDisplayFrame(vis)
        val at = IntArray(2); anchor.getLocationOnScreen(at)
        val touch = info.isTouchChrome
        val room = if (touch) at[1] - vis.top - dp(12) else vis.bottom - (at[1] + anchor.height) - dp(48) // leaves room for a floating dock
        m.show(root, anchor, touch, room.coerceAtLeast(dp(240)), (root.height - info.toolbarTop).coerceAtLeast(0))
    }

    /** Help: the setup guide, the keyboard shortcuts and this version's notes. The same sheet on a tablet and on a phone. */
    fun showHelp() {
        var dialog: android.app.Dialog? = null
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        fun entry(icon: String, title: String, sub: String, action: () -> Unit) = col.addView(kit.row(kit.icon(icon, kit.accent), title, sub, kit.icon("chevron", kit.faint, 18)) { dialog?.dismiss(); action() })
        entry("play", GuideText.HELP_GUIDE, GuideText.HELP_GUIDE_SUB) { overlays.openGuide() }
        entry("key", GuideText.HELP_SHORTCUTS, GuideText.HELP_SHORTCUTS_SUB) { showShortcuts() }
        entry("star", GuideText.HELP_NEW, GuideText.HELP_NEW_SUB) { overlays.showWhatsNew() }
        dialog = StyledDialog.choices(context, kit, GuideText.HELP_TITLE, content = col, buttons = listOf(StyledDialog.Btn("Close")))
    }

    fun showShortcuts() {
        val rows = listOf("Ctrl+T" to "New tab", "Ctrl+Shift+N" to "New private tab", "Ctrl+W" to "Close tab", "Ctrl+Tab" to "Next tab", "Ctrl+L" to "Address bar",
            "Ctrl+F" to "Find in page", "Ctrl+P" to "Print / Save as PDF", "Ctrl+Shift+S" to "Screenshot", "Ctrl+Alt+P" to "Picture-in-picture", "Ctrl+D" to "Bookmark page", "Ctrl+B" to "Sidebar", "Ctrl+Shift+B" to "Bookmarks bar", "Ctrl+H" to "History", "Ctrl+J" to "Downloads", "Ctrl+K" to "Shields",
            "Ctrl+\\" to "Split view", "Ctrl+Shift+A" to "Tab switcher (side tabs: search tabs)", "Ctrl+Shift+," to "Tabs on top or on the side", "Ctrl+Alt+B" to "Side tab panel: expanded or compact",
            "F6" to "Move between address bar, tabs and page", "Ctrl+Plus / Minus / 0" to "Zoom", "Ctrl+Shift+I" to "Developer tools", "Shift+Esc" to "Task manager",
            "Ctrl+," to "Settings", "Alt+Left / Right" to "Back / Forward", "Alt+Home" to "Home", "F5, Ctrl+R" to "Reload", "Esc" to "Close panel or full screen") +
            listOf("Ctrl+Shift+PgUp / PgDn" to "Move the tab one place (or drag it)")
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(4)) }
        rows.forEach { (k, v) -> col.addView(LinearLayout(context).apply { setPadding(0, dp(5), 0, dp(5))
            addView(kit.text(v, 13.5f, kit.ink), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)); addView(kit.text(k, 12.5f, kit.mute).apply { typeface = android.graphics.Typeface.MONOSPACE }) }) }
        col.setPadding(0, 0, 0, 0)
        StyledDialog.choices(context, kit, "Keyboard shortcuts", content = col, buttons = listOf(StyledDialog.Btn("Done", StyledDialog.Btn.Kind.PRIMARY)))
    }

    var privateRows: () -> List<PrivateMenuRow> = { emptyList() }
    var pageRows: () -> List<PageMenuRow> = { emptyList() }
    /** Runs after all of history was cleared: the Shields history is browsing data too. */
    var onDataCleared: () -> Unit = {}
    /** Runs after cookies and site data were cleared: the locked private tabs go with them. */
    var onSiteDataCleared: () -> Unit = {}
    /** Takes the finished entries of the last [windowMs] (null = all time) off the download list. */
    var clearDownloads: (windowMs: Long?) -> Unit = {}
    /** What else clearing site data closes, said in the question. */
    var clearNote: () -> String = { "" }

    /** "Clear browsing data": the current profile only. */
    fun confirmClearData() {
        val profiles = session.profiles
        val scope = ClearDataText.scope(profiles.active.name, profiles.isGuest, sharedSiteData = !tabs.supportsProfiles)
        ClearDataDialog.show(context, theme.kit, scope, clearNote, ::clearData)
    }

    private fun clearData(choice: ClearSelection) {
        if (choice.history) session.store.clearHistorySince(choice.range.windowMs)
        if (choice.history || choice.siteData) tabs.cachedFilesCleared()
        if (choice.siteData) {
            // The profile's own store and the one its private tabs use (in Guest both are the Guest's).
            setOf(session.profiles.engineProfile(), tabs.privateProfile()).forEach(engine::clearProfileData)
            onSiteDataCleared()
        }
        if (choice.downloads) clearDownloads(choice.range.windowMs)
        if (choice.shieldsRecord) onDataCleared()
        signals.renderPanel()
        signals.toast("Browsing data cleared")
    }

    private fun openExternally() {
        val url = current?.url?.takeIf { UrlPolicy.isNavigable(it) && it != UrlPolicy.BLANK } ?: run { signals.toast("Nothing to open"); return }
        val chooser = Intent.createChooser(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE), "Open in")
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context.packageName, "${context.packageName}.MainActivity")))
        try { context.startActivity(chooser) } catch (_: Exception) { signals.toast("No other browser found") }
    }
}

/** Implemented by the chrome: the menu's Full screen button. */
interface FullScreenToggle { fun setChromeFullscreen(on: Boolean) }
