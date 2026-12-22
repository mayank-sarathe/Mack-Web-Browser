package io.github.mackdex.browser.ui

import android.Manifest
import android.app.DownloadManager
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Environment
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.URLUtil
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.edit
import androidx.core.view.isVisible
import io.github.mackdex.browser.engine.BrowserEngine
import io.github.mackdex.browser.engine.EngineTab
import io.github.mackdex.browser.engine.LoadError
import io.github.mackdex.browser.engine.MediaKind
import io.github.mackdex.browser.engine.PageBridge
import io.github.mackdex.browser.engine.TabListener
import io.github.mackdex.browser.engine.TabRequest
import io.github.mackdex.browser.engine.UrlPolicy
import io.github.mackdex.browser.screenshare.FrameClient
import io.github.mackdex.browser.screenshare.ScreenShareController
import org.json.JSONObject

/**
 * Desktop-style browser chrome: tab strip, toolbar with omnibox, find bar, sharing banner, page area and a side panel.
 * Plain views on purpose (small APK, no Compose runtime).
 */
class BrowserView(
    context: Context,
    private val engine: BrowserEngine,
    private val host: BrowserHost,
) : LinearLayout(context), TabListener, ScreenShareController.Presenter {
    private val prefs = context.getSharedPreferences("browser", Context.MODE_PRIVATE)
    private val store = BrowserStore(context)
    private val shareController = ScreenShareController(context, this)
    private val homeHtml: String = resources.openRawResource(R.raw.home).bufferedReader().use { it.readText() }
    private val tabs = mutableListOf<EngineTab>()
    private var current: EngineTab? = null
    private var desktopMode = prefs.getBoolean(PREF_DESKTOP, true)
    private var zoom = prefs.getInt(PREF_ZOOM, 100)
    private var userEditing = false     // true once the user types in the omnibox; page updates then leave the text alone
    private var settingText = false
    private val loadingRequested = mutableSetOf<Int>() // tabs given a URL that has not reported it yet
    private val mediaChoices = HashMap<String, HashMap<MediaKind, Boolean>>() // per origin, this session only
    private var narrow = false
    private var minimal = false

    // ---- views ----
    private val tabStrip = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.BOTTOM }
    private val tabScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(tabStrip) }
    private val back = toolButton(R.drawable.ic_back, "Back") { current?.goBack() }
    private val forward = toolButton(R.drawable.ic_forward, "Forward") { current?.goForward() }
    private val reload = toolButton(R.drawable.ic_refresh, "Reload") { current?.let { if (it.progress in 1..99) it.stop() else it.reload() } }
    private val homeButton = toolButton(R.drawable.ic_home, "Home") { goHome() }
    private val security = ImageView(context).apply { setPadding(dp(10), 0, dp(4), 0) }
    private val omnibox = EditText(context).apply {
        setSingleLine(); background = null; hint = "Search or enter address"; textSize = 15f
        inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI
        imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setSelectAllOnFocus(true); setTextColor(Color.parseColor("#FF1F2430")); setHintTextColor(Color.parseColor("#FF8A91A3"))
        setOnEditorActionListener { _, action, event ->
            if (action == EditorInfo.IME_ACTION_GO || event?.keyCode == KeyEvent.KEYCODE_ENTER) { submitOmnibox(); true } else false
        }
    }
    private val star = toolButton(R.drawable.ic_star_outline, "Bookmark this page") { toggleBookmark() }
    private val desktopChip = toolButton(R.drawable.ic_desktop, "Desktop site") { setDesktopMode(!desktopMode); toast(if (desktopMode) "Desktop site on" else "Desktop site off") }
    private val menu = toolButton(R.drawable.ic_more, "Menu") { showMenu(it) }
    private val progressBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100; isVisible = false; progressTintList = ColorStateList.valueOf(Color.parseColor("#FF3D7BFF"))
    }
    private val findInput = EditText(context).apply {
        setSingleLine(); hint = "Find in page"; textSize = 14f; imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setOnEditorActionListener { _, _, _ -> current?.findNext(true); true }
    }
    private val findCount = TextView(context).apply { textSize = 13f; setPadding(dp(8), 0, dp(8), 0) }
    private val findBar = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(Color.parseColor("#FFF1F3F8")); setPadding(dp(8), dp(2), dp(8), dp(2)); isVisible = false
    }
    private val bannerText = TextView(context).apply { setTextColor(Color.WHITE); textSize = 14f; setTypeface(typeface, android.graphics.Typeface.BOLD) }
    private val banner = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(Color.parseColor("#FFC62828")); setPadding(dp(14), dp(4), dp(8), dp(4)); isVisible = false
    }
    private val pages = FrameLayout(context).apply { setBackgroundColor(Color.WHITE) }
    private val panel = LinearLayout(context).apply {
        orientation = VERTICAL; setBackgroundColor(Color.WHITE); isVisible = false; elevation = dp(8).toFloat()
    }
    private val panelBody = LinearLayout(context).apply { orientation = VERTICAL }
    private var panelMode = PanelMode.BOOKMARKS
    private enum class PanelMode { BOOKMARKS, HISTORY, DOWNLOADS }

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.parseColor("#FFE4E7EF"))
        omnibox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { if (!settingText) userEditing = true }
        })
        omnibox.setOnFocusChangeListener { _, focused -> if (!focused) userEditing = false }

        addView(tabScroll, LayoutParams(LayoutParams.MATCH_PARENT, dp(40)))
        val omniWrap = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; background = resources.getDrawable(R.drawable.bg_omnibox, null)
            addView(security, LayoutParams(dp(34), dp(40)))
            addView(omnibox, LayoutParams(0, dp(40), 1f))
            addView(star, LayoutParams(dp(36), dp(36)))
        }
        val toolbar = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(Color.WHITE); setPadding(dp(8), dp(4), dp(8), dp(4))
            addView(back); addView(forward); addView(reload); addView(homeButton)
            addView(omniWrap, LayoutParams(0, dp(40), 1f).apply { marginStart = dp(6); marginEnd = dp(6) })
            addView(desktopChip); addView(menu)
        }
        addView(toolbar, LayoutParams(LayoutParams.MATCH_PARENT, dp(52)))
        addView(progressBar, LayoutParams(LayoutParams.MATCH_PARENT, dp(3)).apply { topMargin = -dp(2) })

        findBar.addView(findInput, LayoutParams(0, dp(40), 1f))
        findBar.addView(findCount)
        findBar.addView(toolButton(R.drawable.ic_up, "Previous match") { current?.findNext(false) })
        findBar.addView(toolButton(R.drawable.ic_down, "Next match") { current?.findNext(true) })
        findBar.addView(toolButton(R.drawable.ic_close, "Close find") { closeFind() })
        findInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) { current?.find(s.toString()); if (s.isNullOrEmpty()) findCount.text = "" }
            override fun afterTextChanged(s: Editable?) {}
        })
        addView(findBar, LayoutParams(LayoutParams.MATCH_PARENT, dp(44)))

        banner.addView(bannerText, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        banner.addView(Button(context).apply {
            text = "Stop sharing"; isAllCaps = false; setTextColor(Color.parseColor("#FFC62828")); setBackgroundColor(Color.WHITE)
            setOnClickListener { shareController.stop() }
        }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(36)))
        addView(banner, LayoutParams(LayoutParams.MATCH_PARENT, dp(44)))

        val body = FrameLayout(context)
        body.addView(pages, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        body.addView(panel, FrameLayout.LayoutParams(dp(360), FrameLayout.LayoutParams.MATCH_PARENT, Gravity.END))
        addView(body, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        buildPanelChrome()
    }

    // ---- public API ----

    /** Restore the last session, or open a home tab. Call once. */
    fun start(launchIntent: Intent?) {
        val saved = prefs.getString(PREF_SESSION, "").orEmpty().lines().filter { UrlPolicy.isNavigable(it) && it != UrlPolicy.BLANK }
        saved.forEach { openTab(it, select = false) }
        if (tabs.isNotEmpty()) select(tabs[prefs.getInt(PREF_INDEX, 0).coerceIn(0, tabs.lastIndex)])
        if (!handleIntent(launchIntent) && tabs.isEmpty()) openTab(null)
    }

    /** ACTION_VIEW with an http(s) URL opens a tab. Anything else is ignored. */
    fun handleIntent(intent: Intent?): Boolean {
        val uri = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.dataString ?: return false
        if (!UrlPolicy.isNavigable(uri) || uri == UrlPolicy.BLANK) return false
        openTab(uri)
        return true
    }

    /** Opens a tab (the home page when [url] is null), or returns null with a toast at the [MAX_TABS] limit. */
    fun openTab(url: String?, select: Boolean = true): EngineTab? {
        if (tabs.size >= MAX_TABS) { toast("Tab limit reached ($MAX_TABS)"); return null }
        val tab = engine.createTab(TabRequest(desktopMode = desktopMode, zoomPercent = zoom), this)
        tab.view.visibility = GONE
        pages.addView(tab.view)
        tabs += tab
        if (url != null) { loadingRequested += tab.id; tab.loadUrl(url) } else tab.loadHomePage(homeHtml)
        if (select) select(tab) else refreshStrip()
        return tab
    }

    fun closeTab(tab: EngineTab) {
        val i = tabs.indexOf(tab).takeIf { it >= 0 } ?: return
        shareController.onTabGone(tab)
        tabs.removeAt(i); loadingRequested -= tab.id
        pages.removeView(tab.view)
        tab.destroy()
        if (tabs.isEmpty()) { current = null; openTab(null) }
        else if (current === tab) select(tabs[minOf(i, tabs.lastIndex)]) else refreshStrip()
    }

    private fun closeOverlays(): Boolean {
        if (panel.isVisible) { panel.isVisible = false; return true }
        if (findBar.isVisible) { closeFind(); return true }
        return false
    }

    /** Returns true if the back press was consumed (panel, find bar, page history or tab close). */
    fun handleBack(): Boolean {
        if (closeOverlays()) return true
        val tab = current ?: return false
        if (tab.canGoBack) { tab.goBack(); return true }
        if (tabs.size > 1) { closeTab(tab); return true }
        return false
    }

    fun handleKey(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return false
        val tab = current
        if (event.keyCode == KeyEvent.KEYCODE_ESCAPE) return closeOverlays()
        if (event.keyCode == KeyEvent.KEYCODE_F5) { tab?.reload(); return true }
        if (event.isCtrlPressed) return when (event.keyCode) {
            KeyEvent.KEYCODE_T -> { openTab(null); true }
            KeyEvent.KEYCODE_W -> { tab?.let { closeTab(it) }; true }
            KeyEvent.KEYCODE_L -> { omnibox.requestFocus(); true }
            KeyEvent.KEYCODE_R -> { tab?.reload(); true }
            KeyEvent.KEYCODE_F -> { openFind(); true }
            KeyEvent.KEYCODE_D -> { toggleBookmark(); true }
            KeyEvent.KEYCODE_H -> { showPanel(PanelMode.HISTORY); true }
            KeyEvent.KEYCODE_J -> { showPanel(PanelMode.DOWNLOADS); true }
            KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_NUMPAD_ADD -> { stepZoom(+1); true }
            KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> { stepZoom(-1); true }
            KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_NUMPAD_0 -> { setZoom(100); true }
            KeyEvent.KEYCODE_TAB -> { cycleTab(if (event.isShiftPressed) -1 else 1); true }
            else -> false
        }
        if (event.isAltPressed && event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) { tab?.goBack(); return true }
        if (event.isAltPressed && event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) { tab?.goForward(); return true }
        if (event.isAltPressed && event.keyCode == KeyEvent.KEYCODE_HOME) { goHome(); return true }
        return false
    }

    fun onPause() {
        current?.onPause()
        prefs.edit {
            putString(PREF_SESSION, tabs.map { it.url }.filter { UrlPolicy.isNavigable(it) && it != UrlPolicy.BLANK }.joinToString("\n"))
            putInt(PREF_INDEX, tabs.indexOf(current).coerceAtLeast(0))
        }
    }

    fun onResume() { current?.onResume() }

    fun destroy() { shareController.stop(); tabs.toList().forEach { it.destroy() }; tabs.clear() }

    // ---- selection and chrome state ----

    private fun select(tab: EngineTab) {
        current?.takeIf { it !== tab }?.let { it.view.visibility = GONE; it.onPause(); it.clearFind() }
        current = tab
        tab.view.visibility = VISIBLE
        tab.onResume()
        if (findBar.isVisible) closeFind()
        refreshStrip(); refreshToolbar(force = true)
        // An empty tab that is not loading anything gets the address bar; otherwise the page gets the keyboard.
        if (tab.url == UrlPolicy.BLANK && tab.progress == 0 && !loadingRequested.contains(tab.id)) omnibox.requestFocus()
        else { omnibox.clearFocus(); tab.view.requestFocus() }
    }

    private fun cycleTab(step: Int) {
        if (tabs.size < 2) return
        select(tabs[(tabs.indexOf(current) + step + tabs.size) % tabs.size])
    }

    private fun refreshToolbar(force: Boolean = false) {
        val tab = current ?: return
        back.isEnabled = tab.canGoBack; back.alpha = if (tab.canGoBack) 1f else .35f
        forward.isEnabled = tab.canGoForward; forward.alpha = if (tab.canGoForward) 1f else .35f
        reload.setImageResource(if (tab.progress in 1..99) R.drawable.ic_close else R.drawable.ic_refresh)
        progressBar.isVisible = tab.progress in 1..99
        progressBar.progress = tab.progress
        val blank = tab.url == UrlPolicy.BLANK
        val secure = UrlPolicy.isSecure(tab.url) && !tab.isErrorPage
        security.isVisible = !blank
        security.setImageResource(if (secure) R.drawable.ic_lock else R.drawable.ic_lock_open)
        security.contentDescription = if (secure) "Secure connection (HTTPS)" else "Not secure or unavailable"
        star.setImageResource(if (store.isBookmarked(tab.url)) R.drawable.ic_star else R.drawable.ic_star_outline)
        star.isEnabled = !blank && !tab.isErrorPage; star.alpha = if (star.isEnabled) 1f else .35f
        desktopChip.alpha = if (desktopMode) 1f else .4f
        if (force || !userEditing) { settingText = true; omnibox.setText(if (blank) "" else tab.url); settingText = false; userEditing = false }
    }

    private fun refreshStrip() {
        tabStrip.removeAllViews()
        for (tab in tabs) tabStrip.addView(tabChip(tab))
        tabStrip.addView(toolButton(R.drawable.ic_add, "New tab") { openTab(null) }, LayoutParams(dp(40), dp(40)))
        current?.let { c -> tabScroll.post { tabStrip.getChildAt(tabs.indexOf(c))?.let { v -> tabScroll.smoothScrollTo(maxOf(0, v.left - dp(40)), 0) } } }
    }

    private fun tabChip(tab: EngineTab): View {
        val selected = tab === current
        val label = TextView(context).apply {
            text = tab.title.ifBlank { if (tab.url == UrlPolicy.BLANK) "New tab" else tab.url }
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; textSize = 13f
            setTextColor(Color.parseColor(if (selected) "#FF1F2430" else "#FF55596B"))
        }
        val close = ImageButton(context).apply {
            setImageResource(R.drawable.ic_close); background = null; contentDescription = "Close tab"
            setPadding(dp(6), dp(6), dp(6), dp(6)); scaleType = ImageView.ScaleType.FIT_CENTER
            setOnClickListener { closeTab(tab) }
        }
        return LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), 0, dp(2), 0)
            background = resources.getDrawable(if (selected) R.drawable.bg_tab_selected else R.drawable.bg_tab, null)
            addView(label, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(close, LayoutParams(dp(28), dp(28)).apply { marginStart = dp(4) })
            setOnClickListener { select(tab) }
            layoutParams = LayoutParams(dp(200), dp(34)).apply { marginEnd = dp(3) }
        }
    }

    // ---- omnibox, navigation ----

    private fun submitOmnibox() {
        val tab = current ?: openTab(null) ?: return
        tab.loadUrl(UrlPolicy.resolveInput(omnibox.text.toString()))
        userEditing = false
        omnibox.clearFocus()
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(omnibox.windowToken, 0)
        tab.view.requestFocus()
    }

    private fun goHome() { current?.loadHomePage(homeHtml) }

    private fun toggleBookmark() {
        val tab = current ?: return
        if (tab.url == UrlPolicy.BLANK || tab.isErrorPage) return
        toast(if (store.toggleBookmark(tab.title, tab.url)) "Bookmarked" else "Bookmark removed")
        refreshToolbar()
        if (panel.isVisible) renderPanel()
    }

    private fun setDesktopMode(enabled: Boolean) {
        desktopMode = enabled
        prefs.edit { putBoolean(PREF_DESKTOP, enabled) }
        tabs.forEach { it.setDesktopMode(enabled) }
        current?.reload()
        refreshToolbar()
    }

    // ---- zoom ----

    private fun stepZoom(dir: Int) {
        val i = ZOOM_STEPS.indexOfFirst { it >= zoom }.let { if (it < 0) ZOOM_STEPS.lastIndex else it }
        val next = if (dir > 0) ZOOM_STEPS.getOrElse(if (ZOOM_STEPS[i] > zoom) i else i + 1) { ZOOM_STEPS.last() }
        else ZOOM_STEPS.getOrElse(if (ZOOM_STEPS[i] < zoom) i else i - 1) { ZOOM_STEPS.first() }
        setZoom(next)
    }

    private fun setZoom(percent: Int) {
        zoom = percent.coerceIn(50, 200)
        prefs.edit { putInt(PREF_ZOOM, zoom) }
        tabs.forEach { it.setZoomPercent(zoom) }
        toast("Zoom $zoom%")
    }

    // ---- find in page ----

    private fun openFind() {
        findBar.isVisible = true
        findInput.requestFocus()
        findInput.selectAll()
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(findInput, 0)
    }

    private fun closeFind() {
        findBar.isVisible = false
        findCount.text = ""
        current?.clearFind()
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(findInput.windowToken, 0)
        current?.view?.requestFocus()
    }

    // ---- menu ----

    private fun showMenu(anchor: View) {
        PopupMenu(context, anchor).apply {
            var order = 0
            fun item(id: Int, title: String) = menu.add(0, id, order++, title)
            item(1, "New tab")
            if (minimal) { item(20, "Back").isEnabled = current?.canGoBack == true; item(21, "Forward").isEnabled = current?.canGoForward == true; item(22, "Home") }
            if (minimal || narrow) item(23, if (store.isBookmarked(current?.url.orEmpty())) "Remove bookmark" else "Bookmark this page")
            item(2, "Desktop site").apply { isCheckable = true; isChecked = desktopMode }
            item(3, "Find in page")
            item(4, "Zoom in"); item(5, "Zoom out"); item(6, "Reset zoom ($zoom%)")
            item(7, "Bookmarks"); item(8, "History"); item(9, "Downloads")
            item(10, "Clear browsing data...")
            item(11, "Open in external browser")
            item(12, "Close tab")
            item(99, engine.name).isEnabled = false
            setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> openTab(null)
                    2 -> setDesktopMode(!desktopMode)
                    3 -> openFind()
                    4 -> stepZoom(+1); 5 -> stepZoom(-1); 6 -> setZoom(100)
                    7 -> showPanel(PanelMode.BOOKMARKS); 8 -> showPanel(PanelMode.HISTORY); 9 -> showPanel(PanelMode.DOWNLOADS)
                    10 -> confirmClearData()
                    11 -> openExternally()
                    12 -> current?.let { t -> closeTab(t) }
                    20 -> current?.goBack(); 21 -> current?.goForward(); 22 -> goHome()
                    23 -> toggleBookmark()
                }
                true
            }
        }.show()
    }

    private fun confirmClearData() {
        AlertDialog.Builder(context)
            .setTitle("Clear browsing data?")
            .setMessage("Cookies, site data, cache and history will be deleted. Bookmarks are kept. You will be signed out of sites.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Clear") { _, _ ->
                engine.clearBrowsingData(); store.clearHistory()
                if (panel.isVisible) renderPanel()
                toast("Browsing data cleared")
            }.show()
    }

    private fun openExternally() {
        val url = current?.url?.takeIf { UrlPolicy.isNavigable(it) && it != UrlPolicy.BLANK } ?: run { toast("Nothing to open"); return }
        val chooser = Intent.createChooser(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE), "Open in")
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context.packageName, "${context.packageName}.MainActivity")))
        try { context.startActivity(chooser) } catch (_: Exception) { toast("No other browser found") }
    }

    // ---- side panel ----

    private fun buildPanelChrome() {
        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(6), dp(8), dp(6)); setBackgroundColor(Color.parseColor("#FFF1F3F8")) }
        for ((label, mode) in listOf("Bookmarks" to PanelMode.BOOKMARKS, "History" to PanelMode.HISTORY, "Downloads" to PanelMode.DOWNLOADS))
            header.addView(Button(context).apply {
                text = label; isAllCaps = false; textSize = 12f; minWidth = 0; minimumWidth = 0; setPadding(dp(8), 0, dp(8), 0)
                background = null; setTextColor(Color.parseColor("#FF2F6BFF"))
                setOnClickListener { showPanel(mode) }
            }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(36)))
        header.addView(View(context), LayoutParams(0, 1, 1f))
        header.addView(toolButton(R.drawable.ic_close, "Close panel") { panel.isVisible = false })
        panel.addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        panel.addView(ScrollView(context).apply { addView(panelBody) }, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    private fun showPanel(mode: PanelMode) {
        panelMode = mode
        panel.isVisible = true
        renderPanel()
    }

    private fun renderPanel() {
        panelBody.removeAllViews()
        when (panelMode) {
            PanelMode.BOOKMARKS -> {
                val list = store.bookmarks()
                if (list.isEmpty()) panelNote("No bookmarks yet. Tap the star in the address bar.")
                list.forEach { e -> panelRow(e.title, e.url, "Remove") { store.removeBookmark(e.url); renderPanel(); refreshToolbar() } }
            }
            PanelMode.HISTORY -> {
                val list = store.history()
                if (list.isEmpty()) panelNote("History is empty.") else panelBody.addView(Button(context).apply {
                    text = "Clear history"; isAllCaps = false; setOnClickListener { store.clearHistory(); renderPanel() }
                })
                list.forEach { e -> panelRow(e.title, e.url, null, null) }
            }
            PanelMode.DOWNLOADS -> {
                val list = store.downloads()
                if (list.isEmpty()) panelNote("No downloads yet.")
                val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                list.forEach { d -> panelRow(d.name, downloadStatus(dm, d.id), null, null) }
            }
        }
    }

    private fun downloadStatus(dm: DownloadManager, id: Long): String = try {
        dm.query(DownloadManager.Query().setFilterById(id)).use { c ->
            if (!c.moveToFirst()) "Removed" else when (c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))) {
                DownloadManager.STATUS_SUCCESSFUL -> "Saved to Downloads"
                DownloadManager.STATUS_FAILED -> "Failed"
                DownloadManager.STATUS_PAUSED -> "Paused"
                else -> "Downloading..."
            }
        }
    } catch (_: Exception) { "Unknown" }

    private fun panelNote(text: String) = panelBody.addView(TextView(context).apply { this.text = text; setPadding(dp(16), dp(16), dp(16), dp(16)); setTextColor(Color.parseColor("#FF667085")) })

    private fun panelRow(title: String, sub: String, action: String?, onAction: (() -> Unit)?) {
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(8), dp(8), dp(8)) }
        val texts = LinearLayout(context).apply { orientation = VERTICAL }
        texts.addView(TextView(context).apply { text = title; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; textSize = 14f; setTextColor(Color.parseColor("#FF1F2430")) })
        texts.addView(TextView(context).apply { text = sub; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; textSize = 12f; setTextColor(Color.parseColor("#FF667085")) })
        row.addView(texts, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        if (action != null) row.addView(Button(context).apply {
            text = action; isAllCaps = false; textSize = 12f; background = null; setTextColor(Color.parseColor("#FFB3261E")); setOnClickListener { onAction?.invoke() }
        }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(36)))
        if (UrlPolicy.isNavigable(sub)) row.setOnClickListener { current?.loadUrl(sub); panel.isVisible = false }
        panelBody.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    // ---- TabListener ----

    override fun onUrlChanged(tab: EngineTab, url: String) { loadingRequested -= tab.id; if (tab === current) refreshToolbar() }
    override fun onTitleChanged(tab: EngineTab, title: String) = refreshStrip()

    override fun onProgressChanged(tab: EngineTab, progress: Int) {
        if (progress == 100 && !tab.isErrorPage && tab.url != UrlPolicy.BLANK && UrlPolicy.isNavigable(tab.url)) store.addHistory(tab.title, tab.url)
        if (tab === current) refreshToolbar()
    }

    override fun onPageStarted(tab: EngineTab, url: String) {
        if (url.startsWith("data:")) return
        shareController.onTabNavigated(tab) // a new page load ends a share: the shim lived in the old page
    }

    override fun onNavigationStateChanged(tab: EngineTab) { if (tab === current) refreshToolbar() }

    override fun onLoadError(tab: EngineTab, failingUrl: String?, error: LoadError) {
        if (error == LoadError.CRASHED) {
            val url = tab.url
            closeTab(tab)
            if (UrlPolicy.isNavigable(url) && url != UrlPolicy.BLANK) openTab(url)
        }
    }

    override fun onCreateTab(opener: EngineTab): EngineTab? = openTab(null)
    override fun onCloseRequested(tab: EngineTab) = closeTab(tab)
    override fun onHttpsUpgrade(tab: EngineTab, from: String, to: String) { toast("Upgraded to https") }

    override fun onPageMessage(tab: EngineTab, bridge: String, origin: String, message: String) {
        when (bridge) {
            ScreenShareController.BRIDGE -> shareController.onPageMessage(tab, origin, message)
            HOME_BRIDGE -> onHomeMessage(tab, message)
        }
    }

    private fun onHomeMessage(tab: EngineTab, message: String) {
        when {
            message.startsWith("open:") -> tab.loadUrl(UrlPolicy.resolveInput(message.removePrefix("open:")))
            message == "paste" -> {
                val text = (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
                    ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty().take(2000)
                tab.postToPage(HOME_BRIDGE, JSONObject().put("type", "paste").put("text", text).toString())
            }
            message == "status" -> {
                val helper = when {
                    !FrameClient.isMackDexInstalled(context) -> "missing"
                    !FrameClient.isMackDexTrusted(context) -> "untrusted"
                    else -> "ready"
                }
                tab.postToPage(HOME_BRIDGE, JSONObject().put("type", "status")
                    .put("camera", host.hasPermission(Manifest.permission.CAMERA))
                    .put("mic", host.hasPermission(Manifest.permission.RECORD_AUDIO))
                    .put("helper", helper).toString())
            }
        }
    }

    override fun onFindResult(tab: EngineTab, activeIndex: Int, total: Int) {
        if (tab === current && findBar.isVisible) findCount.text = if (findInput.text.isNullOrEmpty()) "" else if (total == 0) "No matches" else "$activeIndex of $total"
    }

    override fun onMediaPermissionRequest(tab: EngineTab, origin: String, kinds: Set<MediaKind>, decision: (Set<MediaKind>) -> Unit) {
        val cache = mediaChoices.getOrPut(origin) { HashMap() }
        val undecided = kinds.filter { it !in cache }
        if (undecided.isEmpty()) { finishMedia(kinds.filter { cache[it] == true }.toSet(), decision); return }
        val what = undecided.joinToString(" and ") { if (it == MediaKind.CAMERA) "camera" else "microphone" }
        var answered = false
        fun answer(allow: Boolean) {
            if (answered) return
            answered = true
            undecided.forEach { cache[it] = allow }
            finishMedia(kinds.filter { cache[it] == true }.toSet(), decision)
        }
        AlertDialog.Builder(context)
            .setTitle("Use your $what?")
            .setMessage("$origin wants to use your $what. Your choice is remembered for this site until you close the browser.")
            .setNegativeButton("Block") { _, _ -> answer(false) }
            .setPositiveButton("Allow") { _, _ -> answer(true) }
            .setOnCancelListener { answer(false) }
            .show()
    }

    /** Keeps only the kinds Android itself lets us use, asking the system once if needed (the user answers that dialog). */
    private fun finishMedia(wanted: Set<MediaKind>, decision: (Set<MediaKind>) -> Unit) {
        fun perm(k: MediaKind) = if (k == MediaKind.CAMERA) Manifest.permission.CAMERA else Manifest.permission.RECORD_AUDIO
        val missing = wanted.filter { !host.hasPermission(perm(it)) }
        if (missing.isEmpty()) { decision(wanted); return }
        host.requestPermissions(missing.map { perm(it) }.toTypedArray()) {
            decision(wanted.filter { host.hasPermission(perm(it)) }.toSet())
        }
    }

    override fun onDownloadRequested(tab: EngineTab, url: String, userAgent: String?, contentDisposition: String?, mimeType: String?, contentLength: Long) {
        if (!UrlPolicy.isNavigable(url)) { toast("This download type is not supported"); return }
        val name = URLUtil.guessFileName(url, contentDisposition, mimeType).replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_").trimStart('.').take(120).ifBlank { "download" }
        val size = if (contentLength > 0) " (${contentLength / 1024} KB)" else ""
        AlertDialog.Builder(context)
            .setTitle("Download file?")
            .setMessage("$name$size\nfrom ${Uri.parse(url).host.orEmpty()}")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Download") { _, _ ->
                try {
                    val req = DownloadManager.Request(Uri.parse(url)).setTitle(name).setMimeType(mimeType)
                        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                        .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                    userAgent?.let { req.addRequestHeader("User-Agent", it) }
                    engine.cookiesFor(url)?.let { req.addRequestHeader("Cookie", it) }
                    val id = (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
                    store.addDownload(id, name, url)
                    toast("Downloading $name")
                } catch (e: Exception) { toast("Could not start the download") }
            }.show()
    }

    // ---- ScreenShareController.Presenter ----

    private var consentDialog: AlertDialog? = null

    override fun dismissConsent() { consentDialog?.let { consentDialog = null; if (it.isShowing) it.dismiss() } }

    override fun askConsent(origin: String, decision: (Boolean) -> Unit) {
        dismissConsent()
        var answered = false
        fun answer(v: Boolean) { if (!answered) { answered = true; decision(v) } }
        val dialog = AlertDialog.Builder(context)
            .setTitle("Share your screen?")
            .setMessage("$origin wants to show your whole screen to the meeting, through MackDex. Everything visible, including notifications, can be seen until you stop sharing.")
            .setNegativeButton("Not now") { _, _ -> answer(false) }
            .setPositiveButton("Share screen", null) // wired below so early taps can be ignored
            .setOnCancelListener { answer(false) }
            .setOnDismissListener { consentDialog = null; answer(false) }
            .create()
        dialog.setCanceledOnTouchOutside(false) // a stray tap must not decide for the user
        dialog.setOnShowListener {
            val shownAt = android.os.SystemClock.uptimeMillis()
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus()   // default focus on "Not now"
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (android.os.SystemClock.uptimeMillis() - shownAt < CONSENT_GUARD_MS) return@setOnClickListener // ignore taps that were meant for the page
                answer(true); dialog.dismiss()
            }
        }
        consentDialog = dialog
        dialog.show()
    }

    override fun showBanner(origin: String) {
        bannerText.text = "Sharing your screen with ${Uri.parse(origin).host ?: origin}"
        banner.isVisible = true
    }

    override fun hideBanner() { banner.isVisible = false }
    override fun notify(message: String) { Toast.makeText(context, message, Toast.LENGTH_LONG).show() }

    // ---- responsive layout ----

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val dpWidth = w / resources.displayMetrics.density
        narrow = dpWidth < 640
        minimal = dpWidth < 480
        forward.isVisible = !narrow
        homeButton.isVisible = !narrow
        desktopChip.isVisible = !narrow
        back.isVisible = !minimal
        star.isVisible = !minimal
        (panel.layoutParams as FrameLayout.LayoutParams).width = if (dpWidth < 760) FrameLayout.LayoutParams.MATCH_PARENT else dp(360)
        panel.requestLayout()
    }

    // ---- helpers ----

    private fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    private fun toolButton(icon: Int, description: String, onClick: (View) -> Unit) = ImageButton(context).apply {
        setImageResource(icon); contentDescription = description; background = null
        setPadding(dp(8), dp(8), dp(8), dp(8)); scaleType = ImageView.ScaleType.FIT_CENTER
        layoutParams = LayoutParams(dp(40), dp(40))
        setOnClickListener(onClick)
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    companion object {
        const val MAX_TABS = 12
        private const val HOME_BRIDGE = "mackdexHome"
        private const val CONSENT_GUARD_MS = 700L
        private val ZOOM_STEPS = listOf(50, 75, 90, 100, 110, 125, 150, 175, 200)
        private const val PREF_DESKTOP = "desktop_mode"
        private const val PREF_ZOOM = "zoom"
        private const val PREF_SESSION = "session_urls"
        private const val PREF_INDEX = "session_index"

        /** The page bridges the engine must be created with: screen sharing and the Meetings home page. */
        fun bridges(): List<PageBridge> = listOf(
            ScreenShareController.pageBridge(),
            PageBridge(HOME_BRIDGE, setOf("https://browser.mackdex.invalid")) { it == "https://browser.mackdex.invalid" },
        )
    }
}
