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
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.drawable.LayerDrawable
import android.view.PixelCopy
import android.util.LruCache
import android.animation.ValueAnimator
import android.view.ViewOutlineProvider
import android.graphics.Outline
import android.content.ContextWrapper
import android.app.Activity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.util.Log
import kotlin.math.abs
import android.view.ViewGroup
import android.widget.GridLayout
import android.hardware.input.InputManager
import android.graphics.drawable.GradientDrawable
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
    // layout state: decided from live window geometry and input devices (see LayoutResolver), never from a fixed width
    private var fromMackDex = false
    private var mackdexStyle = LayoutStyle.AUTO
    private var modeChoice = ModeChoice.entries.firstOrNull { it.name == prefs.getString(PREF_MODE, null) } ?: ModeChoice.AUTO
    private var styleChoice = LayoutStyle.parse(prefs.getString(PREF_STYLE, null))
    private var style = ChromeStyle.of(styleChoice)
    private var layout: LayoutState? = null
    private var appliedMode: ChromeMode? = null
    private var verticalTabs = prefs.getBoolean(PREF_VTABS, false)
    private var splitTab: EngineTab? = null
    private var currentOnRight = false
    private val hiddenSlots = HashSet<String>()
    private val tabGroup = HashMap<Int, String>()
    private var activeGroup: String? = null
    private var lastToolbarWidth = -1
    private var lastSidebarMode = PanelMode.BOOKMARKS
    private var omniBg: ChromeStyle.OmniBackground? = null
    private var omniFocused = false
    private var vtabCollapsed = prefs.getBoolean(PREF_VTAB_COLLAPSED, false)
    private var splitRatio = 0.5f
    /** Downscaled snapshots of tabs, taken while they are on screen. Evicted on memory pressure and when a tab closes. */
    private val thumbs = object : LruCache<Int, Bitmap>(6 * 1024 * 1024) { override fun sizeOf(key: Int, value: Bitmap) = value.byteCount }
    private class Slot(val id: String, val view: View, val wanted: () -> Boolean)
    private lateinit var slots: List<Slot>

    // ---- views ----
    private val tabStrip = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.BOTTOM }
    private val tabScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(tabStrip) }
    private val vtabs = LinearLayout(context).apply { orientation = VERTICAL }
    private val vtabScroll = ScrollView(context).apply { addView(vtabs); isVisible = false }
    private val tabsButton = TextView(context).apply {
        gravity = Gravity.CENTER; textSize = 12f; setTypeface(typeface, android.graphics.Typeface.BOLD); contentDescription = "Tabs"
        layoutParams = LayoutParams(dp(40), dp(40)); setOnClickListener { toggleSwitcher() }
    }
    private val sidebarButton = toolButton(R.drawable.ic_sidebar, "Sidebar") { toggleSidebar() }
    private val switcherBody = LinearLayout(context).apply { orientation = VERTICAL; setPadding(dp(10), dp(10), dp(10), dp(10)) }
    private val switcher = ScrollView(context).apply { setBackgroundColor(Color.parseColor("#FFF1F3F8")); isVisible = false; addView(switcherBody); elevation = dp(6).toFloat() }
    private val splitDivider = View(context).apply {
        val line = GradientDrawable().apply { setColor(Color.parseColor("#FFD3D8E4")) }
        val grab = GradientDrawable().apply { cornerRadius = dp(3).toFloat(); setColor(Color.parseColor("#FF9AA3B8")) }
        background = LayerDrawable(arrayOf(line, grab)).also { ld ->
            ld.setLayerGravity(0, Gravity.CENTER_HORIZONTAL); ld.setLayerWidth(0, 1)
            ld.setLayerGravity(1, Gravity.CENTER); ld.setLayerWidth(1, dp(4)); ld.setLayerHeight(1, dp(40))
        }
        isVisible = false
    }
    private val paneMarker = View(context).apply { isVisible = false }
    private val pullHint = TextView(context).apply {
        text = "Release to refresh"; gravity = Gravity.CENTER; textSize = 12f; setTextColor(Color.WHITE); setBackgroundColor(Color.parseColor("#CC1F2430")); isVisible = false
    }
    private val bodyRow = LinearLayout(context).apply { orientation = HORIZONTAL }
    private lateinit var omniWrap: LinearLayout
    private lateinit var toolbar: LinearLayout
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
    private val pages = PagesLayout(context).apply { setBackgroundColor(Color.WHITE) }
    private val panel = LinearLayout(context).apply {
        orientation = VERTICAL; setBackgroundColor(Color.WHITE); isVisible = false; elevation = dp(8).toFloat()
    }
    private val panelBody = LinearLayout(context).apply { orientation = VERTICAL }
    private var panelMode = PanelMode.BOOKMARKS
    private enum class PanelMode { MEETINGS, BOOKMARKS, HISTORY, DOWNLOADS, SCRIPTS, LAYOUT }

    init {
        orientation = VERTICAL
        security.setOnClickListener { showSitePanel() }
        setBackgroundColor(Color.parseColor("#FFE4E7EF"))
        omnibox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { if (!settingText) userEditing = true }
        })
        omnibox.setOnFocusChangeListener { _, focused -> if (!focused) userEditing = false; omniFocused = focused; if (::omniWrap.isInitialized) applyOmniBackground() }

        omniWrap = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; background = resources.getDrawable(R.drawable.bg_omnibox, null)
            addView(security, LayoutParams(dp(34), dp(40)))
            addView(omnibox, LayoutParams(0, dp(40), 1f))
            addView(star, LayoutParams(dp(36), dp(36)))
        }
        toolbar = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(Color.WHITE); setPadding(dp(8), dp(4), dp(8), dp(4))
            addView(back); addView(forward); addView(reload); addView(homeButton)
            addView(omniWrap, LayoutParams(0, dp(40), 1f).apply { marginStart = dp(6); marginEnd = dp(6) })
            addView(FrameLayout(context).apply {
                addView(shieldButton, FrameLayout.LayoutParams(dp(40), dp(40)))
                addView(shieldBadge, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.TOP).apply { topMargin = dp(2) })
            }, LayoutParams(dp(40), dp(40)))
            addView(desktopChip); addView(tabsButton); addView(sidebarButton); addView(menu)
        }
        toolbarView = toolbar
        slots = listOf(
            Slot("tabs", tabsButton) { appliedMode == ChromeMode.TOUCH },
            Slot("reload", reload) { true }, Slot("back", back) { true },
            Slot("shield", shieldButton.parent as View) { true }, Slot("star", star) { true },
            Slot("sidebar", sidebarButton) { appliedMode == ChromeMode.DESKTOP },
            Slot("forward", forward) { true }, Slot("home", homeButton) { true }, Slot("desktop", desktopChip) { true },
        )
        toolbar.addOnLayoutChangeListener { _, l, _, r, _, _, _, _, _ -> if (r - l != lastToolbarWidth) { lastToolbarWidth = r - l; post { applyLayout() } } }
        pages.onPaneTouch = { x -> onPaneTouch(x) }
        splitDivider.setOnTouchListener { v, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) v.parent.requestDisallowInterceptTouchEvent(true)
            if (ev.actionMasked == MotionEvent.ACTION_MOVE || ev.actionMasked == MotionEvent.ACTION_DOWN) {
                val l = IntArray(2); pages.getLocationOnScreen(l)
                if (pages.width > 0) { splitRatio = ((ev.rawX - l[0]) / pages.width).coerceIn(0.3f, 0.7f); layoutPanes() }
            }
            true
        }
        pages.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> post { layoutPanes() } }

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

        banner.addView(bannerText, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        banner.addView(Button(context).apply {
            text = "Stop sharing"; isAllCaps = false; setTextColor(Color.parseColor("#FFC62828")); setBackgroundColor(Color.WHITE)
            setOnClickListener { shareController.stop() }
        }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(36)))

        val body = FrameLayout(context)
        body.addView(pages, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        body.addView(splitDivider, FrameLayout.LayoutParams(dp(2), FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER_HORIZONTAL))
        body.addView(paneMarker, FrameLayout.LayoutParams(0, dp(3), Gravity.TOP))
        body.addView(pullHint, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(28), Gravity.TOP))
        body.addView(switcher, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        body.addView(panel, FrameLayout.LayoutParams(dp(360), FrameLayout.LayoutParams.MATCH_PARENT, Gravity.END))
        body.addView(customHost, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        bodyRow.addView(vtabScroll, LayoutParams(0, LayoutParams.MATCH_PARENT))
        bodyRow.addView(body, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        buildPanelChrome()
        applyStyleViews()
    }

    // ---- public API ----

    /** Restore the last session, or open a home tab. Call once. */
    fun start(launchIntent: Intent?) {
        val urls = prefs.getString(PREF_SESSION, "").orEmpty().split("\n")
        val gs = prefs.getString(PREF_GROUPS, "").orEmpty().split("\n")
        urls.forEachIndexed { i, u ->
            if (UrlPolicy.isNavigable(u) && u != UrlPolicy.BLANK) openTab(u, select = false)?.let { t -> gs.getOrNull(i)?.takeIf { it in GROUPS }?.let { g -> tabGroup[t.id] = g } }
        }
        if (tabs.isNotEmpty()) select(tabs[prefs.getInt(PREF_INDEX, 0).coerceIn(0, tabs.lastIndex)])
        if (!handleIntent(launchIntent) && tabs.isEmpty()) openTab(null)
        ui.postDelayed({ pruneThumbs() }, 3000)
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
        activeGroup?.let { tabGroup[tab.id] = it }
        if (url != null) { loadingRequested += tab.id; tab.loadUrl(url) } else tab.loadHomePage(homeHtml)
        if (select) select(tab) else refreshStrip()
        return tab
    }

    fun closeTab(tab: EngineTab) {
        val i = tabs.indexOf(tab).takeIf { it >= 0 } ?: return
        shareController.onTabGone(tab)
        tabs.removeAt(i); loadingRequested -= tab.id; scriptsRan.remove(tab.id); tabGroup.remove(tab.id); dropThumb(tab, tabs)
        if (splitTab === tab) { splitTab = null; layoutPanes() }
        if (!tab.isSleeping) pages.removeView(tab.view)
        tab.destroy()
        if (tab.isPrivate && tabs.none { it.isPrivate }) engine.deletePrivateData().also { ui.postDelayed({ if (tabs.none { it.isPrivate }) engine.deletePrivateData() }, 1500) }
        if (tabs.isEmpty()) { current = null; openTab(null) }
        else if (current === tab) select(tabs[minOf(i, tabs.lastIndex)]) else refreshStrip()
    }

    private fun closeOverlays(): Boolean {
        if (customView != null) { leaveFullscreen(callEngine = true); return true }
        if (switcher.isVisible) { switcher.isVisible = false; return true }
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
            KeyEvent.KEYCODE_A -> { if (event.isShiftPressed) { toggleSwitcher(); true } else false }
            KeyEvent.KEYCODE_B -> { toggleSidebar(); true }
            KeyEvent.KEYCODE_BACKSLASH -> { toggleSplit(); true }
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
        current?.let { captureThumb(it) }
        current?.onPause()
        prefs.edit {
            putString(PREF_SESSION, tabs.filter { !it.isPrivate }.map { it.url }.filter { UrlPolicy.isNavigable(it) && it != UrlPolicy.BLANK }.joinToString("\n"))
            putString(PREF_GROUPS, tabs.filter { !it.isPrivate && UrlPolicy.isNavigable(it.url) && it.url != UrlPolicy.BLANK }.joinToString("\n") { tabGroup[it.id].orEmpty() })
            putInt(PREF_INDEX, tabs.filter { !it.isPrivate }.indexOf(current).coerceAtLeast(0))
        }
    }

    fun onResume() { current?.onResume(); ui.removeCallbacks(ticker); ui.postDelayed(ticker, 1500) }

    /** Keeps the shield badge live while requests (not page loads) are blocked. */
    private val ticker = object : Runnable { override fun run() { current?.let { t -> val n = shields.blockedCount(t.id); if (n.toString() != shieldBadge.text.toString() || shieldBadge.isVisible != (n > 0)) refreshToolbar() }; ui.postDelayed(this, 1500) } }

    fun destroy() { shareController.stop(); tabs.toList().forEach { it.destroy() }; tabs.clear() }

    // ---- selection and chrome state ----

    private fun select(tab: EngineTab) {
        ensureAwake(tab)
        val old = current
        if (splitTab === tab) { splitTab = old; currentOnRight = !currentOnRight }
        old?.takeIf { it !== tab && it !== splitTab }?.let { it.onPause(); it.clearFind() }
        current = tab
        val g = tabGroup[tab.id]
        if (activeGroup != null && g != activeGroup) activeGroup = g
        layoutPanes()
        tab.onResume()
        if (findBar.isVisible) closeFind()
        if (switcher.isVisible) switcher.isVisible = false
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
        omniBg?.setProgress(tab.progress)
        val blank = tab.url == UrlPolicy.BLANK
        val secure = UrlPolicy.isSecure(tab.url) && !tab.isErrorPage
        security.isVisible = !blank
        security.setImageResource(if (secure) R.drawable.ic_lock else R.drawable.ic_lock_open)
        security.contentDescription = if (secure) "Secure connection (HTTPS)" else "Not secure or unavailable"
        security.setColorFilter(Color.parseColor(if (secure) "#FF1E8E3E" else "#FFC26A00"))
        star.setImageResource(if (store.isBookmarked(tab.url)) R.drawable.ic_star else R.drawable.ic_star_outline)
        star.isEnabled = !blank && !tab.isErrorPage; star.alpha = if (star.isEnabled) 1f else .35f
        desktopChip.alpha = if (desktopMode) 1f else .45f
        desktopChip.background = if (desktopMode) android.graphics.drawable.LayerDrawable(arrayOf(GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor((style.accent and 0x00FFFFFF) or 0x22000000) }, pressFeedback())) else pressFeedback()
        val n = shields.blockedCount(tab.id)
        shieldBadge.isVisible = n > 0 && !tab.isErrorPage
        shieldBadge.text = if (n > 99) "99+" else n.toString()
        val hostNow = hostOf(tab.url)
        shieldButton.alpha = if (hostNow != null && shields.sites.modeFor(hostNow) == ShieldsMode.OFF) .35f else 1f
        applyStripColour(tab.isPrivate)
        if (force || !userEditing) { settingText = true; omnibox.setText(if (blank) "" else tab.url); settingText = false; userEditing = false }
    }

    private fun visibleTabs(): List<EngineTab> = if (activeGroup == null) tabs else tabs.filter { tabGroup[it.id] == activeGroup }

    private fun refreshStrip() {
        val vis = visibleTabs()
        tabsButton.text = tabs.size.toString()
        tabsButton.background = GradientDrawable().apply { cornerRadius = dp(6).toFloat(); setStroke(dp(2), Color.parseColor("#FF444B5E")); setColor(Color.TRANSPARENT) }.let { g -> android.graphics.drawable.InsetDrawable(g, dp(9)) }
        tabStrip.removeAllViews(); vtabs.removeAllViews()
        if (verticalTabs && appliedMode == ChromeMode.DESKTOP) {
            val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            if (!vtabCollapsed) head.addView(groupChip(), LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(4) })
            head.addView(TextView(context).apply {
                text = if (vtabCollapsed) "\u203A" else "\u2039"; textSize = 22f; gravity = Gravity.CENTER; contentDescription = "Collapse tabs"
                setTextColor(Color.parseColor("#FF444B5E")); background = pressFeedback()
                setOnClickListener { toggleVtabCollapse() }
            }, LayoutParams(dp(40), dp(36)))
            vtabs.addView(head, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            for (tab in vis) vtabs.addView(tabChip(tab, vertical = true))
            vtabs.addView(toolButton(R.drawable.ic_add, "New tab") { openTab(null) }, LayoutParams(dp(40), dp(40)))
            return
        }
        tabStrip.addView(groupChip(), LayoutParams(LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(4) })
        val avail = (tabScroll.width.takeIf { it > 0 } ?: width) - dp(40) - dp(96)
        val tabW = (avail / vis.size.coerceAtLeast(1)).coerceIn(dp(80), dp(220)) // never narrower than a label chip plus its close target
        for (tab in vis) tabStrip.addView(tabChip(tab, false, tabW))
        tabStrip.addView(toolButton(R.drawable.ic_add, "New tab") { openTab(null) }, LayoutParams(dp(40), dp(40)))
        current?.let { c -> tabScroll.post { tabStrip.getChildAt(vis.indexOf(c) + 1)?.let { v -> tabScroll.smoothScrollTo(maxOf(0, v.left - dp(40)), 0) } } }
    }

    private fun groupChip(): View = TextView(context).apply {
        text = (activeGroup ?: "All tabs") + " \u25BE"; textSize = 12f; gravity = Gravity.CENTER; setPadding(dp(10), 0, dp(10), 0)
        setTextColor(Color.parseColor(GROUP_COLORS[activeGroup] ?: "#FF444B5E")); contentDescription = "Tab group"
        background = style.omnibox(this)
        setOnClickListener { v ->
            PopupMenu(context, v).apply {
                menu.add(0, 0, 0, "All tabs"); GROUPS.forEachIndexed { i, g -> menu.add(0, i + 1, i + 1, g) }
                setOnMenuItemClickListener { m ->
                    activeGroup = if (m.itemId == 0) null else GROUPS[m.itemId - 1]
                    val vis = visibleTabs()
                    if (current != null && current !in vis && vis.isNotEmpty()) select(vis.first()) else refreshStrip()
                    true
                }
            }.show()
        }
    }

    private fun iconColor(host: String): Int = intArrayOf(0xFF2F6BFF.toInt(), 0xFF8B5CF6.toInt(), 0xFFE0561F.toInt(), 0xFF0E9AA7.toInt(), 0xFFC2417A.toInt(), 0xFF5B8A1D.toInt())[(host.hashCode() and 0x7fffffff) % 6]

    /** The page's icon, or a coloured letter badge until it reports one. */
    private fun faviconView(tab: EngineTab, sizeDp: Int): View {
        val icon = tab.favicon
        val size = dp(sizeDp)
        if (icon != null) return ImageView(context).apply {
            setImageBitmap(icon); scaleType = ImageView.ScaleType.FIT_CENTER
            outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, v.width * 0.22f) } }
            clipToOutline = true
            layoutParams = LayoutParams(size, size)
        }
        val host = hostOf(tab.url) ?: ""
        return TextView(context).apply {
            text = if (tab.url == UrlPolicy.BLANK) "\u2726" else host.removePrefix("www.").take(1).uppercase().ifEmpty { "?" }
            gravity = Gravity.CENTER; setTextColor(Color.WHITE); textSize = sizeDp * 0.45f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            background = GradientDrawable().apply { cornerRadius = size * 0.28f; setColor(if (tab.url == UrlPolicy.BLANK) Color.parseColor("#FF6B7AA8") else iconColor(host)) }
            layoutParams = LayoutParams(size, size)
        }
    }

    private fun activityWindow(): android.view.Window? {
        var c: Context? = context
        while (c is ContextWrapper) { if (c is Activity) return c.window; c = c.baseContext }
        return null
    }

    // ---- persistent thumbnails: cacheDir/thumbs/<sha1(url)>.webp, so restored background tabs keep their last real picture ----
    private val thumbDir = java.io.File(context.cacheDir, "thumbs")
    private val diskIo = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "mdx-thumbs").apply { priority = Thread.MIN_PRIORITY } }

    private fun thumbFile(url: String): java.io.File? {
        if (!url.startsWith("http")) return null
        val h = java.security.MessageDigest.getInstance("SHA-1").digest(url.substringBefore('#').toByteArray()).joinToString("") { "%02x".format(it) }.take(20)
        return java.io.File(thumbDir, "$h.webp")
    }

    private fun saveThumb(tab: EngineTab, bmp: Bitmap) {
        if (tab.isPrivate) return // private tabs leave nothing on disk
        val f = thumbFile(tab.url) ?: return
        diskIo.execute {
            try {
                thumbDir.mkdirs()
                @Suppress("DEPRECATION")
                java.io.FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.WEBP, 60, it) }
            } catch (_: Exception) { f.delete() }
        }
    }

    /** Memory first, then disk. Safe to call on the main thread: files are a few KB. */
    private fun thumbFor(tab: EngineTab): Bitmap? {
        thumbs.get(tab.id)?.let { return it }
        if (tab.isPrivate) return null
        val f = thumbFile(tab.url)?.takeIf { it.isFile } ?: return null
        return try { android.graphics.BitmapFactory.decodeFile(f.path)?.also { thumbs.put(tab.id, it) } } catch (_: Exception) { null }
    }

    private fun dropThumb(tab: EngineTab, remaining: List<EngineTab>) {
        thumbs.remove(tab.id)
        val f = thumbFile(tab.url) ?: return
        if (remaining.none { it !== tab && !it.isPrivate && thumbFile(it.url)?.name == f.name }) diskIo.execute { f.delete() }
    }

    /** Deletes thumbnails that belong to no open tab. */
    fun pruneThumbs() {
        val keep = tabs.filter { !it.isPrivate }.mapNotNull { thumbFile(it.url)?.name }.toSet()
        diskIo.execute { thumbDir.listFiles()?.forEach { if (it.name !in keep) it.delete() } }
    }

    /** Copies what the tab shows on screen into a small bitmap. Only works while the tab is visible. */
    private fun captureThumb(tab: EngineTab, then: (() -> Unit)? = null) {
        val v = tab.view
        val win = activityWindow()
        if (win == null || tab.isSleeping || v.width == 0 || v.height == 0 || !v.isShown) { then?.invoke(); return }
        val loc = IntArray(2); v.getLocationInWindow(loc)
        val tw = 360; val th = (tw * v.height.toFloat() / v.width).toInt().coerceIn(120, 640)
        val bmp = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
        try {
            PixelCopy.request(win, Rect(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height), bmp, { r ->
                if (r == PixelCopy.SUCCESS) { thumbs.put(tab.id, bmp); saveThumb(tab, bmp) }
                then?.invoke()
            }, ui)
        } catch (e: IllegalArgumentException) { then?.invoke() }
    }

    /** Memory pressure: drop thumbnails first, then put background tabs to sleep. */
    fun onTrimMemory(level: Int) {
        if (level >= 10) thumbs.trimToSize(thumbs.size() / 2)
        if (level == 15 || level >= 40) { thumbs.evictAll(); sleepBackgroundTabs() } // disk copies stay; they are re-read when the switcher opens
    }

    override fun onFaviconChanged(tab: EngineTab) { ui.removeCallbacks(stripRefresh); ui.postDelayed(stripRefresh, 150) }
    private val stripRefresh = Runnable { refreshStrip() }

    private fun tabLabel(tab: EngineTab): String =
        (if (tab.isPrivate) "\uD83D\uDD76 " else "") + (if (tab.isSleeping) "\uD83D\uDCA4 " else "") +
            tab.title.ifBlank { if (tab.url == UrlPolicy.BLANK) "New tab" else tab.url }

    private fun tabChip(tab: EngineTab, vertical: Boolean, widthPx: Int = 0): View {
        val selected = tab === current || tab === splitTab
        val label = TextView(context).apply {
            text = tabLabel(tab)
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; textSize = 13f
            setTextColor(Color.parseColor(if (tab.isPrivate && !selected) "#FFC8CCDA" else if (selected) "#FF1F2430" else "#FF55596B"))
        }
        val dot = View(context).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor(GROUP_COLORS[tabGroup[tab.id]] ?: "#00000000")) }
            isVisible = tabGroup[tab.id] != null
        }
        val close = ImageButton(context).apply {
            setImageResource(R.drawable.ic_close); background = null; contentDescription = "Close tab"
            setPadding(dp(6), dp(6), dp(6), dp(6)); scaleType = ImageView.ScaleType.FIT_CENTER
            setOnClickListener { closeTab(tab) }
        }
        return LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(if (vertical && vtabCollapsed) 14 else 12), 0, dp(2), 0)
            background = style.tab(this, tab === current)
            if (tab === current) elevation = 0f
            addView(faviconView(tab, 18), LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) })
            if (!(vertical && vtabCollapsed)) {
                addView(label, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                addView(dot, LayoutParams(dp(7), dp(7)).apply { marginStart = dp(6) })
                addView(close, LayoutParams(dp(28), dp(28)).apply { marginStart = dp(4) })
            } else addView(dot, LayoutParams(dp(7), dp(7)))
            setOnClickListener { select(tab) }
            setOnLongClickListener { chooseGroup(tab); true }
            layoutParams = if (vertical) LayoutParams(LayoutParams.MATCH_PARENT, dp(36)).apply { bottomMargin = dp(style.tabGapDp) }
                else LayoutParams(widthPx, dp(34)).apply { marginEnd = dp(style.tabGapDp) }
        }
    }

    private fun chooseGroup(tab: EngineTab) {
        val names = listOf("None") + GROUPS
        AlertDialog.Builder(context).setTitle("Move tab to workspace").setItems(names.toTypedArray()) { _, i ->
            if (i == 0) tabGroup.remove(tab.id) else tabGroup[tab.id] = names[i]
            refreshStrip()
            if (panel.isVisible && panelMode == PanelMode.LAYOUT) renderPanel()
        }.show()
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
            if ("back" in hiddenSlots) item(20, "Back").isEnabled = current?.canGoBack == true
            if ("forward" in hiddenSlots) item(21, "Forward").isEnabled = current?.canGoForward == true
            if ("home" in hiddenSlots) item(22, "Home")
            if ("star" in hiddenSlots) item(23, if (store.isBookmarked(current?.url.orEmpty())) "Remove bookmark" else "Bookmark this page")
            if ("sidebar" in hiddenSlots) item(26, "Sidebar")
            if (layout?.canSplit == true) item(17, "Split view").apply { isCheckable = true; isChecked = splitTab != null }
            item(18, "Reader mode")
            item(24, "Workspace for this tab...")
            item(19, "Layout and sidebar...")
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
                    17 -> toggleSplit()
                    18 -> readerMode()
                    19 -> showPanel(PanelMode.LAYOUT)
                    24 -> current?.let { chooseGroup(it) }
                    26 -> toggleSidebar()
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
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        for ((label, mode) in listOf("Meetings" to PanelMode.MEETINGS, "Bookmarks" to PanelMode.BOOKMARKS, "History" to PanelMode.HISTORY, "Downloads" to PanelMode.DOWNLOADS, "Scripts" to PanelMode.SCRIPTS, "Layout" to PanelMode.LAYOUT))
            row.addView(Button(context).apply {
                text = label; isAllCaps = false; textSize = 12f; minWidth = 0; minimumWidth = 0; setPadding(dp(8), 0, dp(8), 0)
                background = null; setTextColor(Color.parseColor("#FF2F6BFF"))
                setOnClickListener { showPanel(mode) }
            }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(36)))
        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(6), dp(8), dp(6)); setBackgroundColor(Color.parseColor("#FFF1F3F8")) }
        header.addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(row) }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        header.addView(toolButton(R.drawable.ic_close, "Close panel") { panel.isVisible = false })
        panel.addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        panel.addView(ScrollView(context).apply { addView(panelBody) }, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    private fun showPanel(mode: PanelMode) {
        panelMode = mode; lastSidebarMode = mode
        switcher.isVisible = false
        panel.isVisible = true
        renderPanel()
    }

    private fun toggleSidebar() { if (panel.isVisible) panel.isVisible = false else showPanel(lastSidebarMode) }

    private fun renderPanel() {
        panelBody.removeAllViews()
        when (panelMode) {
            PanelMode.MEETINGS -> renderMeetings()
            PanelMode.LAYOUT -> renderLayoutPanel()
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
            ui.postDelayed({ if (tab === current && !tab.isSleeping) captureThumb(tab) }, 900)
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
                    .put("helper", helper)
                    .put("blockedToday", shields.blockedToday())
                    .put("bookmarks", org.json.JSONArray().also { a -> store.bookmarks().take(12).forEach { e -> a.put(JSONObject().put("t", e.title).put("u", e.url)) } })
                    .toString())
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
        val cur = shields.sites.modeFor(h)
        var chosen = cur
        val ink = Color.parseColor("#FF1F2430"); val mute = Color.parseColor("#FF667085")
        val card = LinearLayout(context).apply { orientation = VERTICAL; setPadding(dp(22), dp(20), dp(22), dp(4)) }
        // Header: site + big counter
        card.addView(TextView(context).apply { text = h; textSize = 13f; setTextColor(mute); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        val big = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, dp(2)) }
        val count = TextView(context).apply {
            text = shields.blockedCount(tab.id).toString(); textSize = 44f; setTextColor(if (cur == ShieldsMode.OFF) mute else style.accent)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        big.addView(count)
        big.addView(TextView(context).apply { text = "  trackers and ads\n  blocked on this page"; textSize = 13f; setTextColor(ink) })
        card.addView(big)
        card.addView(TextView(context).apply {
            text = "${shields.blockedToday()} blocked today  \u00B7  ${shields.strippedTotal()} tracking parameters removed"
            textSize = 12f; setTextColor(mute); setPadding(0, 0, 0, dp(14))
        })
        // Segmented control
        val seg = LinearLayout(context).apply {
            background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(Color.parseColor("#FFECEEF4")) }
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        val note = TextView(context).apply { textSize = 12f; setTextColor(mute); setPadding(dp(2), dp(10), dp(2), dp(4)) }
        val notes = mapOf(
            ShieldsMode.STANDARD to "Blocks known ads and third-party trackers.",
            ShieldsMode.STRICT to "Also blocks social widgets, session replay, tag managers and third-party cookies. Some sites may break.",
            ShieldsMode.OFF to "No blocking and no URL cleaning for this site.")
        val buttons = ArrayList<TextView>()
        fun paint() {
            buttons.forEach { t ->
                val on = t.tag == chosen
                t.background = if (on) GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(Color.WHITE); setStroke(1, Color.parseColor("#FFD5D9E3")) } else null
                t.elevation = if (on) dp(1).toFloat() else 0f
                t.setTextColor(if (on) style.accent else mute)
                t.setTypeface(null, if (on) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            }
            note.text = notes[chosen]
            count.setTextColor(if (chosen == ShieldsMode.OFF) mute else style.accent)
        }
        for (m in ShieldsMode.values()) {
            val t = TextView(context).apply { text = m.label; tag = m; gravity = Gravity.CENTER; textSize = 14f; setPadding(0, dp(9), 0, dp(9)); setOnClickListener { chosen = m; paint() } }
            buttons += t; seg.addView(t, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
        card.addView(seg); card.addView(note)
        // Per-site toggles
        fun toggle(label: String, sub: String, on: Boolean, change: (Boolean) -> Unit) {
            val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, dp(8)) }
            val col = LinearLayout(context).apply { orientation = VERTICAL }
            col.addView(TextView(context).apply { text = label; textSize = 14f; setTextColor(ink) })
            col.addView(TextView(context).apply { text = sub; textSize = 11f; setTextColor(mute) })
            row.addView(col, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            row.addView(Switch(context).apply { isChecked = on; setOnCheckedChangeListener { _, v -> change(v) } })
            card.addView(View(context).apply { setBackgroundColor(Color.parseColor("#FFECEEF4")) }, LayoutParams(LayoutParams.MATCH_PARENT, 1))
            card.addView(row)
        }
        val priv = tab.isPrivate
        toggle("Desktop site", "Ask this site for its desktop layout", sites.desktop(h, priv) ?: desktopMode) { v -> sites.setDesktop(h, v, priv); applySiteSettings(tab, tab.url); refreshToolbar() }
        toggle("Allow pop-ups", "Let this site open new windows", sites.perm(h, SiteStore.POPUPS, Perm.BLOCK, priv) == Perm.ALLOW) { v -> sites.setPerm(h, SiteStore.POPUPS, if (v) Perm.ALLOW else Perm.BLOCK, priv); tab.setPopupsAllowed(v) }
        card.addView(TextView(context).apply { text = "Filter engine: ${shields.engineName}"; textSize = 11f; setTextColor(mute); setPadding(0, dp(8), 0, 0) })
        card.addView(TextView(context).apply {
            text = "Known limit: Android System WebView adds an X-Requested-With header with this app's id to requests. This WebView version offers no switch to remove it."
            textSize = 11f; setTextColor(mute); setPadding(0, dp(6), 0, 0)
        })
        paint()
        AlertDialog.Builder(context).setView(card)
            .setNegativeButton("Close", null)
            .setPositiveButton("Apply") { _, _ ->
                if (chosen != cur) { shields.sites.setMode(h, chosen); tab.setThirdPartyCookies(chosen != ShieldsMode.STRICT); tab.reload(); refreshToolbar() }
            }.show().also { d -> d.window?.setBackgroundDrawable(GradientDrawable().apply { cornerRadius = dp(20).toFloat(); setColor(Color.WHITE) }) }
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

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { super.onSizeChanged(w, h, oldw, oldh); post { applyLayout() } }
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) { super.onConfigurationChanged(newConfig); post { applyLayout() } }

    private val inputListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) { post { applyLayout() } }
        override fun onInputDeviceRemoved(deviceId: Int) { post { applyLayout() } }
        override fun onInputDeviceChanged(deviceId: Int) { post { applyLayout() } }
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); (context.getSystemService(Context.INPUT_SERVICE) as InputManager).registerInputDeviceListener(inputListener, ui) }
    override fun onDetachedFromWindow() { (context.getSystemService(Context.INPUT_SERVICE) as InputManager).unregisterInputDeviceListener(inputListener); super.onDetachedFromWindow() }

    /** Tells the view how it was started: from MackDex (pins desktop chrome) and the optional MackDex layout name. */
    fun setLaunchContext(fromMackDex: Boolean, layoutKey: String?) {
        this.fromMackDex = fromMackDex
        mackdexStyle = LayoutStyle.parse(layoutKey)
        post { applyLayout() }
    }

    /** Frees the WebView of every background tab (called on low memory). They wake when selected. */
    fun sleepBackgroundTabs(): Int {
        var n = 0
        val sharing = shareController.sharingTab
        for (t in tabs) if (t !== current && t !== splitTab && t !== sharing && !t.isSleeping) { t.sleep(); n++ }
        if (n > 0) { Log.i(TAG, "slept $n background tabs"); refreshStrip() }
        return n
    }

    private fun applyLayout() {
        if (width == 0 || height == 0) return
        val st = LayoutResolver.resolve(this, fromMackDex, modeChoice)
        layout = st
        style = ChromeStyle.of(if (styleChoice != LayoutStyle.AUTO) styleChoice else mackdexStyle)
        if (st.mode != appliedMode) { appliedMode = st.mode; arrangeChrome(st.mode) }
        if (splitTab != null && !st.canSplit) splitTab = null
        budgetToolbar(st)
        applyStyleViews()
        val vw = vtabWidthPx(st)
        (vtabScroll.layoutParams as LinearLayout.LayoutParams).width = vw
        vtabScroll.isVisible = vw > 0
        tabScroll.isVisible = st.mode == ChromeMode.DESKTOP && !verticalTabs
        (panel.layoutParams as FrameLayout.LayoutParams).width = if (st.widthDp < 360f * 1.5f) FrameLayout.LayoutParams.MATCH_PARENT else dp(360)
        bodyRow.requestLayout(); panel.requestLayout()
        refreshStrip(); layoutPanes(); refreshToolbar()
        if (panel.isVisible && panelMode == PanelMode.LAYOUT) renderPanel()
    }

    private fun arrangeChrome(mode: ChromeMode) {
        removeAllViews()
        val mp = LayoutParams.MATCH_PARENT
        if (mode == ChromeMode.DESKTOP) {
            addView(tabScroll, LayoutParams(mp, dp(40)))
            addView(toolbar, LayoutParams(mp, dp(52)))
            addView(progressBar, LayoutParams(mp, dp(3)).apply { topMargin = -dp(2) })
            addView(findBar, LayoutParams(mp, dp(44)))
            addView(banner, LayoutParams(mp, dp(44)))
            addView(bodyRow, LayoutParams(mp, 0, 1f))
        } else {
            addView(findBar, LayoutParams(mp, dp(44)))
            addView(banner, LayoutParams(mp, dp(44)))
            addView(bodyRow, LayoutParams(mp, 0, 1f))
            addView(progressBar, LayoutParams(mp, dp(3)))
            addView(toolbar, LayoutParams(mp, dp(52)))
        }
    }

    /** Fits toolbar buttons into the measured width, most important first; what does not fit moves to the overflow menu. */
    private fun budgetToolbar(st: LayoutState) {
        val total = (toolbar.width.takeIf { it > 0 } ?: (width - paddingLeft - paddingRight))
        fun lpw(v: View) = ((v.layoutParams?.width ?: dp(40)).takeIf { it > 0 } ?: dp(40))
        val omniMin = (omnibox.paint.measureText("https://www.example.com/path") + lpw(security)).toInt() + dp(12)
        val avail = total - toolbar.paddingLeft - toolbar.paddingRight - lpw(menu) - omniMin
        val wanted = slots.filter { it.wanted() }
        val fit = ToolbarBudget.fit(avail, wanted.map { lpw(it.view) })
        hiddenSlots.clear()
        for (sl in slots) if (!sl.wanted()) sl.view.isVisible = false
        wanted.forEachIndexed { i, sl -> sl.view.isVisible = fit[i]; if (!fit[i]) hiddenSlots += sl.id }
    }

    private fun applyStyleViews() {
        applyOmniBackground()
        toolbar.background = style.toolbar(toolbar, hairlineOnTop = appliedMode == ChromeMode.TOUCH)
        toolbar.elevation = dp(style.elevationDp.toInt()).toFloat()
        progressBar.isVisible = false // progress is drawn along the omnibox edge
        shieldBadge.background = GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(style.accent) }
        shieldBadge.setPadding(dp(4), dp(1), dp(4), dp(1))
        applyStripColour(current?.isPrivate == true)
    }

    private fun applyOmniBackground() {
        val b = style.omniBackground(omniWrap, omniFocused)
        omniBg = b; omniWrap.background = b.drawable
        b.setProgress(current?.progress ?: 0)
    }

    private fun applyStripColour(priv: Boolean) {
        val c = if (priv) style.privateStripBg else style.stripBg
        setBackgroundColor(c); tabScroll.setBackgroundColor(c); vtabScroll.setBackgroundColor(c)
    }

    // ---- panes (split view), sleeping tabs, tab switcher ----

    private fun ensureAwake(tab: EngineTab) {
        if (!tab.isSleeping) return
        val blank = tab.url == UrlPolicy.BLANK
        tab.wake()
        tab.view.visibility = GONE
        pages.addView(tab.view)
        if (blank) tab.loadHomePage(homeHtml)
    }

    private fun layoutPanes() {
        val st = layout
        val split = splitTab?.takeIf { st?.canSplit == true && it !== current && !it.isSleeping }
        if (split == null && splitTab != null && st?.canSplit == true && splitTab === current) splitTab = null
        val pw = pages.width
        val grip = dp(10)
        val leftW = if (pw > 0) (pw * splitRatio).toInt() - grip / 2 else ViewGroup.LayoutParams.MATCH_PARENT
        val rightW = if (pw > 0) pw - (pw * splitRatio).toInt() - grip / 2 else ViewGroup.LayoutParams.MATCH_PARENT
        for (t in tabs) {
            if (t.isSleeping) continue
            val v = t.view
            val lp = (v.layoutParams as? FrameLayout.LayoutParams) ?: FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            lp.height = FrameLayout.LayoutParams.MATCH_PARENT
            lp.leftMargin = 0
            when {
                t === current || t === split -> {
                    val right = if (t === current) currentOnRight else !currentOnRight
                    if (split == null) { lp.width = FrameLayout.LayoutParams.MATCH_PARENT; lp.gravity = Gravity.START }
                    else { lp.width = if (right) rightW else leftW; lp.gravity = Gravity.START; lp.leftMargin = if (right) leftW + grip else 0 }
                    v.visibility = VISIBLE
                }
                else -> v.visibility = GONE
            }
            v.layoutParams = lp
        }
        splitDivider.isVisible = split != null
        paneMarker.isVisible = split != null
        if (split != null) {
            val dlp = splitDivider.layoutParams as FrameLayout.LayoutParams
            dlp.width = grip; dlp.gravity = Gravity.START; dlp.leftMargin = leftW; splitDivider.layoutParams = dlp
            val mlp = paneMarker.layoutParams as FrameLayout.LayoutParams
            mlp.width = (if (currentOnRight) rightW else leftW) - dp(24); mlp.height = dp(2); mlp.gravity = Gravity.TOP or Gravity.START
            mlp.leftMargin = (if (currentOnRight) leftW + grip else 0) + dp(12); mlp.topMargin = dp(1)
            paneMarker.background = GradientDrawable().apply { cornerRadius = dp(1).toFloat(); setColor(style.accent) }
            paneMarker.layoutParams = mlp
            splitDivider.bringToFront(); paneMarker.bringToFront()
        }
    }

    private fun onPaneTouch(x: Float) {
        val sp = splitTab ?: return
        if (layout?.canSplit != true) return
        val right = x > pages.width * splitRatio
        if (right != currentOnRight) {
            val old = current
            current = sp; splitTab = old; currentOnRight = right
            sp.onResume()
            refreshStrip(); refreshToolbar(force = true); layoutPanes()
        }
    }

    private fun toggleSplit() {
        if (splitTab != null) { splitTab = null; layoutPanes(); refreshStrip(); return }
        if (layout?.canSplit != true) { toast("Not enough room for two pages side by side"); return }
        val other = tabs.firstOrNull { it !== current } ?: openTab(null, select = false) ?: return
        ensureAwake(other)
        splitTab = other; currentOnRight = false
        other.onResume()
        layoutPanes(); refreshStrip()
    }

    private fun vtabWidthPx(st: LayoutState): Int =
        if (!(verticalTabs && st.mode == ChromeMode.DESKTOP)) 0
        else if (vtabCollapsed) dp(60) else ((st.widthDp * 0.18f).coerceIn(160f, 260f) * resources.displayMetrics.density).toInt()

    private fun toggleVtabCollapse() {
        val st = layout ?: return
        val from = vtabScroll.width
        vtabCollapsed = !vtabCollapsed
        prefs.edit { putBoolean(PREF_VTAB_COLLAPSED, vtabCollapsed) }
        val to = vtabWidthPx(st)
        refreshStrip()
        ValueAnimator.ofInt(from, to).apply {
            duration = 180
            addUpdateListener { a -> (vtabScroll.layoutParams as LinearLayout.LayoutParams).width = a.animatedValue as Int; vtabScroll.requestLayout() }
            start()
        }
    }

    private fun toggleSwitcher() {
        if (switcher.isVisible) { switcher.isVisible = false; return }
        panel.isVisible = false
        val c = current
        val show = { switcher.isVisible = true; renderSwitcher() }
        if (c != null) captureThumb(c, show) else show()
    }

    private fun renderSwitcher() {
        switcherBody.removeAllViews()
        val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        fun chip(label: String, onClick: () -> Unit) = Button(context).apply {
            text = label; isAllCaps = false; textSize = 13f; setOnClickListener { onClick() }
        }
        bar.addView(chip("+ New tab") { openTab(null) }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(40)).apply { marginEnd = dp(6) })
        bar.addView(chip("+ Private") { openTab(null, private = true) }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(40)).apply { marginEnd = dp(6) })
        bar.addView(groupChip(), LayoutParams(LayoutParams.WRAP_CONTENT, dp(40)))
        bar.addView(View(context), LayoutParams(0, 1, 1f))
        bar.addView(chip("Done") { switcher.isVisible = false }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(40)))
        switcherBody.addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        val cols = (width / dp(170)).coerceIn(2, 6)
        val cardW = (width - paddingLeft - paddingRight - dp(20) - dp(8) * cols) / cols
        val grid = GridLayout(context).apply { columnCount = cols }
        for (tab in visibleTabs()) {
            val sel = tab === current
            val dark = tab.isPrivate
            val card = LinearLayout(context).apply {
                orientation = VERTICAL; setPadding(dp(8), dp(8), dp(8), dp(8))
                background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(if (dark) Color.parseColor("#FF2B2F3E") else Color.WHITE); setStroke(if (sel) dp(2) else 1, if (sel) style.accent else Color.parseColor("#FFDDE1EA")) }
                elevation = dp(if (sel) 3 else 1).toFloat()
                setOnClickListener { select(tab) }
            }
            val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            top.addView(faviconView(tab, 18), LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) })
            top.addView(TextView(context).apply {
                text = tabLabel(tab); maxLines = 1; ellipsize = TextUtils.TruncateAt.END; textSize = 13f; setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(if (dark) Color.WHITE else Color.parseColor("#FF1F2430"))
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            tabGroup[tab.id]?.let { g -> top.addView(View(context).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor(GROUP_COLORS[g] ?: "#FF444B5E")) } }, LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(4) }) }
            top.addView(ImageButton(context).apply {
                setImageResource(R.drawable.ic_close); background = pressFeedback(); contentDescription = "Close tab"; setPadding(dp(7), dp(7), dp(7), dp(7))
                if (dark) setColorFilter(Color.WHITE)
                setOnClickListener { closeTab(tab); if (switcher.isVisible) renderSwitcher() }
            }, LayoutParams(dp(30), dp(30)))
            card.addView(top, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            val thumb = thumbFor(tab)
            val tv = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                if (thumb != null) setImageBitmap(thumb)
                else setImageDrawable(GradientDrawable().apply { setColor(if (dark) Color.parseColor("#FF3A3F52") else Color.parseColor("#FFF1F3F8")) })
                outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(9).toFloat()) } }
                clipToOutline = true
                if (tab.isSleeping && thumb != null) alpha = .55f
            }
            val holder = FrameLayout(context)
            holder.addView(tv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            if (thumb == null || tab.isSleeping) holder.addView(TextView(context).apply {
                text = if (tab.isSleeping) "\uD83D\uDCA4 Sleeping" else (hostOf(tab.url) ?: "New tab"); gravity = Gravity.CENTER; textSize = 12f
                setTextColor(Color.parseColor(if (dark) "#FFC8CCDA" else "#FF8A91A3"))
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            card.addView(holder, LayoutParams(LayoutParams.MATCH_PARENT, (cardW * 0.62f).toInt()).apply { topMargin = dp(8) })
            card.addView(TextView(context).apply {
                text = hostOf(tab.url) ?: "New tab"; textSize = 11f; maxLines = 1; setTextColor(Color.parseColor(if (dark) "#FFC8CCDA" else "#FF8A91A3")); setPadding(dp(2), dp(6), 0, 0)
            })
            grid.addView(card, GridLayout.LayoutParams().apply { width = cardW; height = ViewGroup.LayoutParams.WRAP_CONTENT; setMargins(dp(4), dp(8), dp(4), dp(4)) })
        }
        switcherBody.addView(grid)
    }

    // ---- sidebar pages ----

    private fun renderMeetings() {
        val form = LinearLayout(context).apply { orientation = VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(4)) }
        val input = EditText(context).apply { hint = "Paste a meeting link"; setSingleLine(); inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI }
        form.addView(input)
        form.addView(Button(context).apply {
            text = "Join"; isAllCaps = false
            setOnClickListener {
                val u = UrlPolicy.resolveInput(input.text.toString())
                if (UrlPolicy.isNavigable(u) && u != UrlPolicy.BLANK) { openTab(u); panel.isVisible = false } else toast("Not a valid link")
            }
        })
        val helper = FrameClient.isMackDexTrusted(context)
        form.addView(TextView(context).apply {
            text = if (helper) "Screen sharing: MackDex found. Pages ask you before sharing." else "Screen sharing: MackDex not found or not trusted."
            textSize = 12f; setTextColor(Color.parseColor("#FF667085")); setPadding(0, dp(6), 0, dp(6))
        })
        panelBody.addView(form)
        listOf("Google Meet" to "https://meet.google.com/", "Microsoft Teams" to "https://teams.microsoft.com/", "Zoom" to "https://zoom.us/join",
            "Webex" to "https://www.webex.com/", "Jitsi Meet" to "https://meet.jit.si/", "Zoho Meeting" to "https://meeting.zoho.in/")
            .forEach { (n, u) -> panelRow(n, u, "New tab") { openTab(u); panel.isVisible = false } }
    }

    private fun renderLayoutPanel() {
        val st = layout
        val f = LinearLayout(context).apply { orientation = VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(10)) }
        fun label(t: String) = TextView(context).apply { text = t; textSize = 12f; setTextColor(Color.parseColor("#FF667085")); setPadding(0, dp(10), 0, dp(2)) }
        if (st != null) f.addView(TextView(context).apply {
            textSize = 12f; setTextColor(Color.parseColor("#FF1F2430")); typeface = android.graphics.Typeface.MONOSPACE
            text = "window  %.0f x %.0f dp  aspect %.2f  %s\nmulti-window %s  external display %s\npointer %s  keyboard %s  from MackDex %s\nchrome %s  style %s  split %s\ntoolbar overflow: %s".format(
                st.widthDp, st.heightDp, st.aspect, if (st.isPortrait) "portrait" else "landscape", st.multiWindow, st.externalDisplay,
                st.hasPointer, st.hasKeyboard, st.fromMackDex, st.mode, (if (styleChoice != LayoutStyle.AUTO) styleChoice else mackdexStyle).let { if (it == LayoutStyle.AUTO) "WIN11" else it.name },
                if (st.canSplit) "possible" else "no room", if (hiddenSlots.isEmpty()) "none" else hiddenSlots.joinToString())
        })
        f.addView(Switch(context).apply {
            text = "Vertical tabs (desktop chrome)"; isChecked = verticalTabs
            setOnCheckedChangeListener { _, on -> verticalTabs = on; prefs.edit { putBoolean(PREF_VTABS, on) }; applyLayout() }
        })
        f.addView(Switch(context).apply {
            text = "Split view"; isChecked = splitTab != null; isEnabled = st?.canSplit == true
            setOnCheckedChangeListener { _, on -> if (on != (splitTab != null)) toggleSplit() }
        })
        f.addView(label("Chrome"))
        f.addView(RadioGroup(context).apply {
            ModeChoice.entries.forEach { m -> addView(RadioButton(context).apply { text = m.label; id = View.generateViewId(); isChecked = m == modeChoice; setOnClickListener { modeChoice = m; prefs.edit { putString(PREF_MODE, m.name) }; applyLayout() } }) }
        })
        f.addView(label("Layout style (MackDex layouts)"))
        f.addView(RadioGroup(context).apply {
            LayoutStyle.entries.forEach { m -> addView(RadioButton(context).apply { text = m.label; id = View.generateViewId(); isChecked = m == styleChoice; setOnClickListener { styleChoice = m; prefs.edit { putString(PREF_STYLE, m.name) }; applyLayout() } }) }
        })
        f.addView(Button(context).apply { text = "Workspace for this tab: " + (current?.let { tabGroup[it.id] } ?: "none"); isAllCaps = false; setOnClickListener { current?.let { chooseGroup(it) } } })
        panelBody.addView(f)
    }

    private fun readerMode() {
        current?.runScript(READER_JS)
    }

    // ---- touch gestures (touch chrome only): pull to refresh, swipe the bar to switch tabs ----

    private var downX = 0f
    private var downY = 0f
    private var pullEligible = false
    private var pullReady = false
    private var swipeOnBar = false

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (appliedMode == ChromeMode.TOUCH) touchGestures(ev)
        return super.dispatchTouchEvent(ev)
    }

    private fun touchGestures(ev: MotionEvent) {
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        fun inside(v: View): Boolean { val l = IntArray(2); v.getLocationOnScreen(l); return ev.rawX >= l[0] && ev.rawX <= l[0] + v.width && ev.rawY >= l[1] && ev.rawY <= l[1] + v.height }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX; downY = ev.rawY
                swipeOnBar = inside(toolbar) && !inside(omniWrap)
                pullEligible = inside(pages) && !panel.isVisible && !switcher.isVisible && customView == null && current?.view?.canScrollVertically(-1) == false
                pullReady = false
            }
            MotionEvent.ACTION_MOVE -> if (pullEligible) {
                val dy = ev.rawY - downY; val dx = abs(ev.rawX - downX)
                if (dy > slop * 3 && dy > dx * 2) {
                    pullReady = dy > pages.height / 6f
                    pullHint.text = if (pullReady) "Release to refresh" else "Pull to refresh"; pullHint.isVisible = true
                } else if (dy <= 0) { pullHint.isVisible = false; pullReady = false }
            }
            MotionEvent.ACTION_UP -> {
                pullHint.isVisible = false
                if (pullEligible && pullReady) current?.reload()
                if (swipeOnBar) { val dx = ev.rawX - downX; val dy = ev.rawY - downY; if (abs(dx) > slop * 8 && abs(dx) > abs(dy) * 2) cycleTab(if (dx < 0) 1 else -1) }
                pullEligible = false; swipeOnBar = false; pullReady = false
            }
            MotionEvent.ACTION_CANCEL -> { pullHint.isVisible = false; pullEligible = false; swipeOnBar = false; pullReady = false }
        }
    }

    // ---- helpers ----

    private fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    private fun toolButton(icon: Int, description: String, onClick: (View) -> Unit) = ImageButton(context).apply {
        setImageResource(icon); contentDescription = description; background = pressFeedback()
        setPadding(dp(8), dp(8), dp(8), dp(8)); scaleType = ImageView.ScaleType.FIT_CENTER
        layoutParams = LayoutParams(dp(40), dp(40))
        isFocusable = true
        setOnClickListener(onClick)
    }

    /** Round ripple for touch, hover and keyboard focus. */
    private fun pressFeedback(): android.graphics.drawable.Drawable {
        val tv = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
        return context.getDrawable(tv.resourceId)!!.mutate()
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private class PagesLayout(context: Context) : FrameLayout(context) {
        var onPaneTouch: ((Float) -> Unit)? = null
        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean { if (ev.actionMasked == MotionEvent.ACTION_DOWN) onPaneTouch?.invoke(ev.x); return false }
    }

    companion object {
        const val MAX_TABS = 12
        private const val TAG = "MackDexUI"
        private val READER_JS = """(function(){if(window.__mdxReader){location.reload();return}
var a=document.querySelector('article')||document.querySelector('main')||document.querySelector('[role=main]');
if(!a){var best=null,bl=0;document.querySelectorAll('div,section').forEach(function(e){var t=0;e.querySelectorAll(':scope>p').forEach(function(p){t+=p.textContent.length});if(t>bl){bl=t;best=e}});a=best}
if(!a)return;
var h=document.querySelector('h1');var title=h?h.textContent:document.title;var out='';
a.querySelectorAll('p,h2,h3,li,blockquote,img').forEach(function(n){var tg=n.tagName.toLowerCase();if(tg==='img'){if(n.src)out+='<img src="'+n.src.replace(/"/g,'')+'">'}else{var t=n.textContent.trim();if(t)out+='<'+tg+'>'+t.replace(/</g,'&lt;')+'</'+tg+'>'}});
document.body.innerHTML='<div id=mdxr><h1></h1>'+out+'</div>';document.querySelector('#mdxr h1').textContent=title;
var st=document.createElement('style');st.textContent='body{background:#faf7f0;color:#222;margin:0}#mdxr{max-width:42em;margin:0 auto;padding:24px;font:19px/1.6 Georgia,serif}#mdxr img{max-width:100%}';document.head.appendChild(st);window.__mdxReader=1})()"""
        private const val HOME_BRIDGE = "mackdexHome"
        private const val CONSENT_GUARD_MS = 700L
        private val ZOOM_STEPS = listOf(50, 75, 90, 100, 110, 125, 150, 175, 200)
        private const val PREF_DESKTOP = "desktop_mode"
        private const val PREF_ZOOM = "zoom"
        private const val PREF_SESSION = "session_urls"
        private const val PREF_INDEX = "session_index"
        private const val PREF_GROUPS = "session_groups"
        private const val PREF_MODE = "layout_mode"
        private const val PREF_STYLE = "layout_style"
        private const val PREF_VTABS = "vertical_tabs"
        private const val PREF_VTAB_COLLAPSED = "vertical_tabs_collapsed"
        val GROUPS = listOf("Work", "Meetings", "Personal")
        private val GROUP_COLORS = mapOf("Work" to "#FF2F6BFF", "Meetings" to "#FF1E9E6A", "Personal" to "#FFE08A00")

        /** The page bridges the engine must be created with: screen sharing and the Meetings home page. */
        fun bridges(): List<PageBridge> = listOf(
            ScreenShareController.pageBridge(),
            PageBridge(HOME_BRIDGE, setOf("https://browser.mackdex.invalid")) { it == "https://browser.mackdex.invalid" },
        )
    }
}
