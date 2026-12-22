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
import io.github.mackdex.browser.engine.Profiles
import io.github.mackdex.browser.screenshare.ScreenShareController
import io.github.mackdex.browser.shields.ShieldsMode
import io.github.mackdex.browser.shields.ShieldsRequestFilter
import io.github.mackdex.browser.userscripts.UserscriptStore
import android.net.Uri as AndroidUri
import android.widget.CheckBox
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.AdapterView
import android.widget.Switch
import android.os.Handler
import android.os.Looper
import org.json.JSONObject

/**
 * Desktop-style browser chrome: tab strip, toolbar with omnibox, find bar, sharing banner, page area and a side panel.
 * Plain views on purpose (small APK, no Compose runtime).
 */
class BrowserView(
    context: Context,
    private val engine: BrowserEngine,
    private val host: BrowserHost,
    private val shields: ShieldsRequestFilter,
    private val scripts: UserscriptStore,
) : LinearLayout(context), TabListener, ScreenShareController.Presenter {
    private val prefs = context.getSharedPreferences("browser", Context.MODE_PRIVATE)
    private val store = BrowserStore(context)
    private val shareController = ScreenShareController(context, this)
    private val sites = SiteStore(context)
    private val ui = Handler(Looper.getMainLooper())
    private var customView: View? = null
    private lateinit var toolbarView: View
    private val customHost = FrameLayout(context).apply { setBackgroundColor(Color.BLACK); isVisible = false }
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
    private val shieldBadge = TextView(context).apply { textSize = 9f; setTextColor(Color.WHITE); setBackgroundColor(Color.parseColor("#FF3D7BFF")); setPadding(dp(3), 0, dp(3), 0); isVisible = false }
    private val shieldButton = toolButton(R.drawable.ic_shield, "Shields") { showShieldsDialog() }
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
    private enum class PanelMode { BOOKMARKS, HISTORY, DOWNLOADS, SCRIPTS }

    init {
        orientation = VERTICAL
        security.setOnClickListener { showSitePanel() }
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
            addView(FrameLayout(context).apply {
                addView(shieldButton, FrameLayout.LayoutParams(dp(40), dp(40)))
                addView(shieldBadge, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.TOP).apply { topMargin = dp(2) })
            }, LayoutParams(dp(40), dp(40)))
            addView(desktopChip); addView(menu)
        }
        toolbarView = toolbar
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
        body.addView(customHost, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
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
    fun openTab(url: String?, select: Boolean = true, private: Boolean = false): EngineTab? {
        if (tabs.size >= MAX_TABS) { toast("Tab limit reached ($MAX_TABS)"); return null }
        val tab = engine.createTab(TabRequest(profile = if (private) Profiles.PRIVATE else Profiles.DEFAULT, desktopMode = desktopMode, zoomPercent = zoom), this)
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
        tabs.removeAt(i); loadingRequested -= tab.id; scriptsRan.remove(tab.id)
        pages.removeView(tab.view)
        tab.destroy()
        if (tab.isPrivate && tabs.none { it.isPrivate }) engine.deletePrivateData().also { ui.postDelayed({ if (tabs.none { it.isPrivate }) engine.deletePrivateData() }, 1500) }
        if (tabs.isEmpty()) { current = null; openTab(null) }
        else if (current === tab) select(tabs[minOf(i, tabs.lastIndex)]) else refreshStrip()
    }

    private fun closeOverlays(): Boolean {
        if (customView != null) { leaveFullscreen(callEngine = true); return true }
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
            KeyEvent.KEYCODE_N -> { if (event.isShiftPressed) { openTab(null, private = true); true } else false }
            KeyEvent.KEYCODE_K -> { showShieldsDialog(); true }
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
        ui.removeCallbacks(ticker)
        current?.onPause()
        prefs.edit {
            putString(PREF_SESSION, tabs.filter { !it.isPrivate }.map { it.url }.filter { UrlPolicy.isNavigable(it) && it != UrlPolicy.BLANK }.joinToString("\n"))
            putInt(PREF_INDEX, tabs.filter { !it.isPrivate }.indexOf(current).coerceAtLeast(0))
        }
    }

    fun onResume() { current?.onResume(); ui.removeCallbacks(ticker); ui.postDelayed(ticker, 1500) }

    /** Keeps the shield badge live while requests (not page loads) are blocked. */
    private val ticker = object : Runnable { override fun run() { current?.let { t -> val n = shields.blockedCount(t.id); if (n.toString() != shieldBadge.text.toString() || shieldBadge.isVisible != (n > 0)) refreshToolbar() }; ui.postDelayed(this, 1500) } }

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
        val n = shields.blockedCount(tab.id)
        shieldBadge.isVisible = n > 0 && !tab.isErrorPage
        shieldBadge.text = if (n > 99) "99+" else n.toString()
        val hostNow = hostOf(tab.url)
        shieldButton.alpha = if (hostNow != null && shields.sites.modeFor(hostNow) == ShieldsMode.OFF) .35f else 1f
        tabStrip.parent?.let { (it as View).setBackgroundColor(Color.parseColor(if (tab.isPrivate) "#FF2B2F3E" else "#FFE4E7EF")) }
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
            text = (if (tab.isPrivate) "\uD83D\uDD76 " else "") + tab.title.ifBlank { if (tab.url == UrlPolicy.BLANK) "New tab" else tab.url }
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; textSize = 13f
            setTextColor(Color.parseColor(if (tab.isPrivate && !selected) "#FFC8CCDA" else if (selected) "#FF1F2430" else "#FF55596B"))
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
            item(13, "New private tab")
            if (minimal) { item(20, "Back").isEnabled = current?.canGoBack == true; item(21, "Forward").isEnabled = current?.canGoForward == true; item(22, "Home") }
            if (minimal || narrow) item(23, if (store.isBookmarked(current?.url.orEmpty())) "Remove bookmark" else "Bookmark this page")
            item(2, "Desktop site").apply { isCheckable = true; isChecked = desktopMode }
            item(3, "Find in page")
            item(4, "Zoom in"); item(5, "Zoom out"); item(6, "Reset zoom ($zoom%)")
            item(7, "Bookmarks"); item(8, "History"); item(9, "Downloads"); item(14, "Userscripts")
            item(15, "Shields for this site"); item(16, "Site settings")
            item(10, "Clear browsing data...")
            item(11, "Open in external browser")
            item(12, "Close tab")
            item(99, engine.name).isEnabled = false
            setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> openTab(null)
                    13 -> openTab(null, private = true)
                    14 -> showPanel(PanelMode.SCRIPTS)
                    15 -> showShieldsDialog()
                    16 -> showSitePanel()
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
        for ((label, mode) in listOf("Bookmarks" to PanelMode.BOOKMARKS, "History" to PanelMode.HISTORY, "Downloads" to PanelMode.DOWNLOADS, "Scripts" to PanelMode.SCRIPTS))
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
                var active = false
                list.forEach { d -> if (downloadRow(dm, d)) active = true }
                if (active) ui.postDelayed({ if (panel.isVisible && panelMode == PanelMode.DOWNLOADS) renderPanel() }, 1000) // live progress
            }
            PanelMode.SCRIPTS -> renderScripts()
        }
    }

    /** One downloads row with progress, Open and Delete. Returns true while the download is still running. */
    private fun downloadRow(dm: DownloadManager, d: BrowserStore.Download): Boolean {
        var status = -1; var done = 0L; var total = 0L
        try {
            dm.query(DownloadManager.Query().setFilterById(d.id)).use { c ->
                if (c.moveToFirst()) {
                    status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                    done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                    total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                }
            }
        } catch (_: Exception) {}
        val running = status == DownloadManager.STATUS_RUNNING || status == DownloadManager.STATUS_PENDING || status == DownloadManager.STATUS_PAUSED
        val text = when (status) {
            DownloadManager.STATUS_SUCCESSFUL -> "Saved to Downloads"
            DownloadManager.STATUS_FAILED -> "Failed"
            DownloadManager.STATUS_PAUSED -> "Paused"
            -1 -> "Removed"
            else -> if (total > 0) "Downloading ${done * 100 / total}% (${done / 1024} of ${total / 1024} KB)" else "Downloading..."
        }
        val row = LinearLayout(context).apply { orientation = VERTICAL; setPadding(dp(14), dp(8), dp(8), dp(8)) }
        row.addView(TextView(context).apply { this.text = d.name; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; textSize = 14f; setTextColor(Color.parseColor("#FF1F2430")) })
        row.addView(TextView(context).apply { this.text = text; textSize = 12f; setTextColor(Color.parseColor("#FF667085")) })
        if (running && total > 0) row.addView(ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; progress = (done * 100 / total).toInt() },
            LayoutParams(LayoutParams.MATCH_PARENT, dp(6)))
        val actions = LinearLayout(context)
        if (status == DownloadManager.STATUS_SUCCESSFUL) actions.addView(smallButton("Open") { openDownload(dm, d) })
        actions.addView(smallButton(if (running) "Cancel" else "Delete") { dm.remove(d.id); store.removeDownload(d.id); renderPanel() })
        row.addView(actions)
        panelBody.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        return running
    }

    private fun smallButton(label: String, onClick: () -> Unit) = Button(context).apply {
        text = label; isAllCaps = false; textSize = 12f; background = null; minWidth = 0; minimumWidth = 0
        setTextColor(Color.parseColor("#FF2F6BFF")); setOnClickListener { onClick() }
        layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, dp(36))
    }

    private fun openDownload(dm: DownloadManager, d: BrowserStore.Download) {
        val uri = dm.getUriForDownloadedFile(d.id) ?: run { toast("The file is gone"); return }
        val mime = dm.getMimeTypeForDownloadedFile(d.id)
        try { context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime ?: "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
        catch (_: Exception) { toast("No app can open this file") }
    }

    private fun renderScripts() {
        panelBody.addView(TextView(context).apply {
            text = "Userscripts run in the page after it loads. Chrome extensions (.crx) cannot run in this browser."
            textSize = 12f; setPadding(dp(14), dp(10), dp(14), dp(4)); setTextColor(Color.parseColor("#FF667085"))
        })
        panelBody.addView(smallButton("+ Add userscript") { showAddScript() })
        val list = scripts.all()
        if (list.isEmpty()) panelNote("No userscripts yet.")
        list.forEach { sc ->
            val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(6), dp(8), dp(6)) }
            val texts = LinearLayout(context).apply { orientation = VERTICAL }
            texts.addView(TextView(context).apply { text = sc.name; textSize = 14f; maxLines = 1; setTextColor(Color.parseColor("#FF1F2430")) })
            texts.addView(TextView(context).apply { text = sc.matches.joinToString(", "); textSize = 11f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setTextColor(Color.parseColor("#FF667085")) })
            row.addView(texts, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            row.addView(Switch(context).apply { isChecked = sc.enabled; setOnCheckedChangeListener { _, on -> scripts.setEnabled(sc.id, on) } })
            row.addView(smallButton("Delete") { scripts.remove(sc.id); renderPanel() })
            panelBody.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
    }

    private fun showAddScript() {
        val form = LinearLayout(context).apply { orientation = VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val name = EditText(context).apply { hint = "Name" ; setSingleLine() }
        val pats = EditText(context).apply { hint = "URL patterns, e.g. https://example.com/*"; setSingleLine() }
        val code = EditText(context).apply { hint = "JavaScript (max 20 KB)"; minLines = 5; gravity = Gravity.TOP; textSize = 12f; typeface = android.graphics.Typeface.MONOSPACE }
        form.addView(name); form.addView(pats); form.addView(code)
        val dialog = AlertDialog.Builder(context).setTitle("Add userscript").setView(form)
            .setNegativeButton("Cancel", null).setPositiveButton("Save", null).create()
        dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val err = scripts.add(name.text.toString(), pats.text.toString(), code.text.toString())
            if (err != null) toast(err) else { dialog.dismiss(); renderPanel() }
        } }
        dialog.show()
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
        if (progress in 20..100 && !tab.isErrorPage && UrlPolicy.isNavigable(tab.url)) shields.cosmeticScript(tab.url)?.let { tab.runScript(it) }
        if (progress == 100 && !tab.isErrorPage && tab.url != UrlPolicy.BLANK && UrlPolicy.isNavigable(tab.url)) {
            if (!tab.isPrivate) store.addHistory(tab.title, tab.url)
            runUserscripts(tab)
        }
        if (progress in 1..99 || progress == 100) ui.removeCallbacks(badgeTick).also { if (progress < 100 && tab === current) ui.postDelayed(badgeTick, 800) }
        if (tab === current) refreshToolbar()
    }

    private val badgeTick = object : Runnable { override fun run() { refreshToolbar(); if ((current?.progress ?: 100) < 100) ui.postDelayed(this, 800) } }

    private val scriptsRan = HashSet<Int>() // tabs whose current page already got its userscripts (progress hits 100 more than once)

    private fun runUserscripts(tab: EngineTab) {
        if (!scriptsRan.add(tab.id)) return
        for (sc in scripts.scriptsFor(tab.url)) {
            val js = "(function(){try{\n" + sc.source + "\n}catch(e){console.error('userscript \"" + sc.name.replace("\\", "").replace("\"", "") + "\" failed',e)}})();"
            tab.runScript(js)
        }
    }

    /** Applies the site's saved choices (desktop site, popups, shield level) as a page starts. */
    private fun applySiteSettings(tab: EngineTab, url: String) {
        val h = hostOf(url) ?: return
        tab.setPopupsAllowed(sites.perm(h, SiteStore.POPUPS, Perm.BLOCK, tab.isPrivate) == Perm.ALLOW)
        tab.setThirdPartyCookies(shields.sites.modeFor(h) != ShieldsMode.STRICT)
        val want = sites.desktop(h, tab.isPrivate) ?: desktopMode
        if (want != tab.desktopMode) { tab.setDesktopMode(want); ui.post { tab.reload() } }
    }

    override fun onPageStarted(tab: EngineTab, url: String) {
        if (url.startsWith("data:")) return
        scriptsRan.remove(tab.id)
        applySiteSettings(tab, url)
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

    override fun onCreateTab(opener: EngineTab): EngineTab? = openTab(null, private = opener.isPrivate)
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
        val h = hostOf(origin) ?: ""
        val cache = mediaChoices.getOrPut(origin) { HashMap() }
        for (k in kinds) {
            val key = if (k == MediaKind.CAMERA) SiteStore.CAMERA else SiteStore.MIC
            when (sites.perm(h, key, Perm.ASK, tab.isPrivate)) { Perm.ALLOW -> cache[k] = true; Perm.BLOCK -> cache[k] = false; Perm.ASK -> {} }
        }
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
                    if (!tab.isPrivate) store.addDownload(id, name, url)
                    toast("Downloading $name")
                } catch (e: Exception) { toast("Could not start the download") }
            }.show()
    }

    override fun onFileChooser(tab: EngineTab, acceptTypes: List<String>, multiple: Boolean, result: (List<String>?) -> Unit) =
        host.pickFiles(acceptTypes, multiple, result)

    override fun onShowCustomView(tab: EngineTab, view: View, onHidden: () -> Unit) {
        customView?.let { customHost.removeView(it) }
        customView = view
        customHost.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        customHost.isVisible = true
        tabScroll.isVisible = false; toolbarView.isVisible = false; progressBar.isVisible = false; findBar.isVisible = false
        host.setFullscreen(true)
        fullscreenDone = onHidden
    }

    override fun onHideCustomView(tab: EngineTab) = leaveFullscreen(callEngine = false)

    private var fullscreenDone: (() -> Unit)? = null

    private fun leaveFullscreen(callEngine: Boolean) {
        customView?.let { customHost.removeView(it) }
        customView = null
        customHost.isVisible = false
        tabScroll.isVisible = true; toolbarView.isVisible = true
        host.setFullscreen(false)
        refreshToolbar()
        val done = fullscreenDone; fullscreenDone = null
        if (callEngine) done?.invoke()
    }

    override fun onGeolocationRequest(tab: EngineTab, origin: String, decision: (Boolean) -> Unit) {
        val h = hostOf(origin) ?: return decision(false)
        fun grant() {
            val perms = arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
            if (perms.any { host.hasPermission(it) }) decision(true)
            else host.requestPermissions(perms) { decision(perms.any { p -> host.hasPermission(p) }) } // Android's own dialog: the user answers
        }
        when (sites.perm(h, SiteStore.LOCATION, Perm.BLOCK, tab.isPrivate)) {
            Perm.BLOCK -> decision(false)
            Perm.ALLOW -> grant()
            Perm.ASK -> {
                var answered = false
                AlertDialog.Builder(context).setTitle("Share your location?")
                    .setMessage("$origin wants to know where you are.")
                    .setNegativeButton("Block") { _, _ -> if (!answered) { answered = true; decision(false) } }
                    .setPositiveButton("Allow once") { _, _ -> if (!answered) { answered = true; grant() } }
                    .setOnCancelListener { if (!answered) { answered = true; decision(false) } }.show()
            }
        }
    }

    override fun onPopupBlocked(tab: EngineTab) { toast("Popup blocked. Allow popups for this site in Site settings.") }

    // ---- shields and site panels ----

    private fun hostOf(url: String): String? = ShieldsRequestFilter.hostOf(url)

    private fun showShieldsDialog() {
        val tab = current ?: return
        val h = hostOf(tab.url)
        if (h == null) { toast("Shields apply to websites"); return }
        val form = LinearLayout(context).apply { orientation = VERTICAL; setPadding(dp(22), dp(8), dp(22), 0) }
        form.addView(TextView(context).apply { text = h; textSize = 15f; setTextColor(Color.parseColor("#FF1F2430")) })
        form.addView(TextView(context).apply {
            text = "${shields.blockedCount(tab.id)} blocked on this page, ${shields.strippedTotal()} tracking parameters removed this session. Filter engine: ${shields.engineName}."
            textSize = 12f; setPadding(0, dp(4), 0, dp(10)); setTextColor(Color.parseColor("#FF667085"))
        })
        val group = RadioGroup(context)
        val current = shields.sites.modeFor(h)
        val notes = mapOf(ShieldsMode.STANDARD to "Blocks known ads and trackers (third-party).", ShieldsMode.STRICT to "Also blocks social widgets, session replay and tag managers, and third-party cookies. Some sites may break.", ShieldsMode.OFF to "No blocking and no URL cleaning for this site.")
        for (m in ShieldsMode.values()) group.addView(RadioButton(context).apply {
            id = View.generateViewId(); text = "${m.label}: ${notes[m]}"; textSize = 13f; isChecked = m == current; tag = m
        })
        form.addView(group)
        AlertDialog.Builder(context).setTitle("Shields").setView(form)
            .setNegativeButton("Close", null)
            .setPositiveButton("Apply") { _, _ ->
                val chosen = group.findViewById<RadioButton>(group.checkedRadioButtonId)?.tag as? ShieldsMode ?: return@setPositiveButton
                if (chosen != current) { shields.sites.setMode(h, chosen); tab.setThirdPartyCookies(chosen != ShieldsMode.STRICT); tab.reload(); refreshToolbar() }
            }.show()
    }

    private fun showSitePanel() {
        val tab = current ?: return
        val h = hostOf(tab.url)
        if (h == null) { toast("Site settings apply to websites"); return }
        val priv = tab.isPrivate
        val form = LinearLayout(context).apply { orientation = VERTICAL; setPadding(dp(22), dp(8), dp(22), 0) }
        form.addView(TextView(context).apply {
            text = (if (UrlPolicy.isSecure(tab.url)) "Secure connection (HTTPS)\n" else "Not secure\n") + h + if (priv) "\nPrivate tab: choices here are forgotten when it closes." else ""
            textSize = 13f; setPadding(0, 0, 0, dp(8)); setTextColor(Color.parseColor("#FF1F2430"))
        })
        fun row(label: String, options: List<String>, selected: Int, onPick: (Int) -> Unit) {
            val line = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            line.addView(TextView(context).apply { text = label; textSize = 14f }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            line.addView(Spinner(context).apply {
                adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, options); setSelection(selected, false)
                onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { if (pos != selected) onPick(pos) }
                    override fun onNothingSelected(p: AdapterView<*>?) {}
                }
            })
            form.addView(line)
        }
        val permNames = Perm.values().map { it.label }
        fun permRow(label: String, key: String, def: Perm, after: () -> Unit = {}) =
            row(label, permNames, sites.perm(h, key, def, priv).ordinal) { sites.setPerm(h, key, Perm.values()[it], priv); after() }
        permRow("Camera", SiteStore.CAMERA, Perm.ASK) { mediaChoices.keys.filter { hostOf(it) == h }.forEach { mediaChoices.remove(it) } }
        permRow("Microphone", SiteStore.MIC, Perm.ASK) { mediaChoices.keys.filter { hostOf(it) == h }.forEach { mediaChoices.remove(it) } }
        permRow("Location", SiteStore.LOCATION, Perm.BLOCK)
        permRow("Popups", SiteStore.POPUPS, Perm.BLOCK) { tab.setPopupsAllowed(sites.perm(h, SiteStore.POPUPS, Perm.BLOCK, priv) == Perm.ALLOW) }
        val d = sites.desktop(h, priv)
        row("Desktop site", listOf("Default (${if (desktopMode) "on" else "off"})", "On", "Off"), when (d) { null -> 0; true -> 1; false -> 2 }) {
            sites.setDesktop(h, when (it) { 1 -> true; 2 -> false; else -> null }, priv)
            val want = sites.desktop(h, priv) ?: desktopMode
            if (want != tab.desktopMode) { tab.setDesktopMode(want); tab.reload() }
            refreshToolbar()
        }
        row("Shields", ShieldsMode.values().map { it.label }, shields.sites.modeFor(h).ordinal) {
            shields.sites.setMode(h, ShieldsMode.values()[it]); tab.setThirdPartyCookies(ShieldsMode.values()[it] != ShieldsMode.STRICT); tab.reload(); refreshToolbar()
        }
        AlertDialog.Builder(context).setTitle("Site settings").setView(form).setPositiveButton("Done", null).show()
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
                val age = android.os.SystemClock.uptimeMillis() - shownAt
                if (age < CONSENT_GUARD_MS) { android.util.Log.i("MackDexShare", "consent tap ignored by guard at ${age} ms"); return@setOnClickListener } // ignore taps that were meant for the page
                android.util.Log.i("MackDexShare", "consent tap accepted at ${age} ms")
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
        (shieldButton.parent as View).isVisible = !minimal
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
